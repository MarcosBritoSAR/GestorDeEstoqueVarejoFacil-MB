package br.com.cdb.gestaoestoque.inventario

import br.com.cdb.gestaoestoque.data.ApiException
import br.com.cdb.gestaoestoque.data.CodigoAuxiliar
import br.com.cdb.gestaoestoque.data.ProdutoIdentificado
import br.com.cdb.gestaoestoque.data.ProdutoRepository
import br.com.cdb.gestaoestoque.data.ResultadoBusca
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.time.Instant
import java.util.UUID

/**
 * Coletor do inventário no celular: grava cada contagem na fila local e sincroniza com o
 * servidor central em segundo plano (a cada poucos segundos e sempre que há algo novo).
 */
class Coletor(
    private val fila: FilaLocal,
    private val servidor: ServidorApi,
    private val produtos: ProdutoRepository,
    private val escopo: CoroutineScope,
) {
    data class Estado(
        val online: Boolean? = null,
        val ultimaSincronizacao: Instant? = null,
        val mensagem: String? = null,
        val versao: Long = 0,
    )

    @Serializable
    private data class ProdutoCache(
        val id: Long,
        val descricao: String,
        val codigoInterno: String? = null,
        val unidade: String? = null,
        val codigos: List<CodigoAuxiliar> = emptyList(),
    )

    private val _estado = MutableStateFlow(Estado())
    val estado: StateFlow<Estado> = _estado

    private val trava = Mutex()
    private val gatilho = Channel<Unit>(Channel.CONFLATED)
    private var laco: Job? = null

    fun iniciar() {
        if (laco?.isActive == true) return
        laco = escopo.launch(Dispatchers.IO) {
            while (true) {
                val haPendencias = runCatching { fila.inventariosComPendencias().isNotEmpty() }.getOrDefault(false)
                if (haPendencias && servidor.configurado) sincronizar()
                // Com pendências tenta a cada 5 s; sem pendências, espera um novo registro (ou 30 s).
                withTimeoutOrNull(if (haPendencias) 5_000L else 30_000L) { gatilho.receive() }
            }
        }
    }

    fun acordar() { gatilho.trySend(Unit) }

    private fun mudou(mensagem: String? = _estado.value.mensagem, online: Boolean? = _estado.value.online, sincronizou: Boolean = false) {
        val atual = _estado.value
        _estado.value = atual.copy(
            online = online,
            mensagem = mensagem,
            ultimaSincronizacao = if (sincronizou) Instant.now() else atual.ultimaSincronizacao,
            versao = atual.versao + 1,
        )
    }

    // ------------------------------------------------------------ identificação do produto

    sealed interface Identificacao {
        data class Ok(val produto: ProdutoIdentificado, val doCache: Boolean) : Identificacao
        data class Varios(val produtos: List<ProdutoIdentificado>) : Identificacao
        data class NaoCadastrado(val mensagem: String) : Identificacao
        /** Sem internet e produto nunca lido antes: a contagem fica para identificar depois. */
        data class SemConexao(val mensagem: String) : Identificacao
        data class SessaoExpirada(val mensagem: String) : Identificacao
    }

    suspend fun identificar(codigo: String): Identificacao = withContext(Dispatchers.IO) {
        try {
            when (val r = produtos.identificar(codigo)) {
                is ResultadoBusca.Encontrado -> { guardarCache(r.produto); Identificacao.Ok(r.produto, false) }
                is ResultadoBusca.Varios -> Identificacao.Varios(r.produtos)
                is ResultadoBusca.NaoEncontrado -> Identificacao.NaoCadastrado(r.mensagem)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            if (e.sessaoExpirada) return@withContext Identificacao.SessaoExpirada(e.message ?: "Entre novamente.")
            if (e.httpStatus != null && e.httpStatus < 500) return@withContext Identificacao.NaoCadastrado(e.message ?: "Falha na consulta.")
            doCache(codigo)?.let { Identificacao.Ok(it, true) } ?: Identificacao.SemConexao(e.message ?: "Sem conexão com o Varejo Fácil.")
        }
    }

    private fun guardarCache(p: ProdutoIdentificado) {
        val dados = servidor.json.encodeToString(ProdutoCache.serializer(), ProdutoCache(p.id, p.descricao, p.codigoInterno, p.unidade, p.codigos))
        val chaves = mutableSetOf(p.codigoLido, p.id.toString())
        p.codigos.mapNotNull { it.id }.forEach { chaves += ProdutoRepository.variacoesCodigoBarras(it) }
        runCatching { fila.guardarProduto(chaves, dados) }
    }

    private fun doCache(codigo: String): ProdutoIdentificado? {
        val chaves = listOf(codigo.trim()) + ProdutoRepository.variacoesCodigoBarras(codigo.trim())
        val texto = chaves.firstNotNullOfOrNull { fila.produtoEmCache(it) } ?: return null
        val c = runCatching { servidor.json.decodeFromString(ProdutoCache.serializer(), texto) }.getOrNull() ?: return null
        val variacoes = chaves.toSet()
        return ProdutoIdentificado(c.id, c.descricao, c.codigoInterno, c.unidade, codigo.trim(), c.codigos.firstOrNull { it.id != null && it.id in variacoes }, c.codigos)
    }

    // ------------------------------------------------------------ registro

    /** Grava a contagem na fila local (é isto que garante que não se perde) e acorda o envio. */
    suspend fun registrar(inventarioId: Long, codigoLido: String, produto: ProdutoIdentificado?, quantidadeLida: Double): FilaLocal.Registro =
        withContext(Dispatchers.IO) {
            val r = FilaLocal.Registro(
                uuid = UUID.randomUUID().toString(),
                inventarioId = inventarioId,
                tipo = "CONTAGEM",
                estornaUuid = null,
                codigoLido = codigoLido,
                produtoId = produto?.id,
                descricao = produto?.descricao,
                codigoInterno = produto?.codigoInterno,
                unidade = produto?.unidade,
                eanExportacao = produto?.eanUnitario,
                codigosJson = produto?.let { servidor.json.encodeToString(ListSerializer(CodigoAuxiliar.serializer()), it.codigos) },
                fator = produto?.fator ?: 1.0,
                quantidadeLida = quantidadeLida,
                estado = if (produto != null) FilaLocal.Estado.PENDENTE else FilaLocal.Estado.IDENTIFICAR,
                mensagem = if (produto == null) "Lido sem internet: o produto será identificado quando a conexão voltar." else null,
                totalProduto = null,
                criadoEm = Instant.now().toString(),
                sincronizadoEm = null,
                tentativas = 0,
            )
            fila.inserir(r)
            mudou()
            acordar()
            r
        }

    sealed interface Desfazer {
        data object Descartado : Desfazer
        data object EstornoEnfileirado : Desfazer
        data class NaoPermitido(val motivo: String) : Desfazer
    }

    /**
     * Desfaz uma contagem: se ainda não chegou ao servidor, é descartada; se já chegou,
     * envia um ESTORNO (quantidade negativa) — o histórico fica preservado no servidor.
     */
    suspend fun desfazer(registro: FilaLocal.Registro): Desfazer = withContext(Dispatchers.IO) {
        trava.withLock {
            val atual = fila.porUuid(registro.uuid) ?: return@withLock Desfazer.NaoPermitido("Registro não encontrado.")
            if (atual.tipo != "CONTAGEM") return@withLock Desfazer.NaoPermitido("Só contagens podem ser desfeitas.")
            when (atual.estado) {
                FilaLocal.Estado.SINCRONIZADO -> {
                    if (fila.jaEstornado(atual.uuid)) return@withLock Desfazer.NaoPermitido("Esta contagem já foi desfeita.")
                    fila.inserir(atual.copy(
                        uuid = UUID.randomUUID().toString(), tipo = "ESTORNO", estornaUuid = atual.uuid,
                        quantidadeLida = -atual.quantidadeLida, estado = FilaLocal.Estado.PENDENTE, mensagem = null,
                        totalProduto = null, criadoEm = Instant.now().toString(), sincronizadoEm = null, tentativas = 0,
                    ))
                    acordar()
                    Desfazer.EstornoEnfileirado
                }
                FilaLocal.Estado.RECUSADO -> Desfazer.NaoPermitido("O inventário já foi encerrado.")
                else -> if (fila.descartar(atual.uuid)) Desfazer.Descartado else Desfazer.NaoPermitido("Não foi possível desfazer.")
            }
        }.also { mudou() }
    }

    // ------------------------------------------------------------ sincronização

    suspend fun sincronizar() {
        trava.withLock {
            for (inv in fila.inventariosComPendencias()) {
                identificarPendentes(inv)
                enviarPendentes(inv)
            }
        }
    }

    private suspend fun identificarPendentes(inventarioId: Long) {
        for (r in fila.paraIdentificar(inventarioId)) {
            when (val id = identificar(r.codigoLido)) {
                is Identificacao.Ok -> fila.identificar(
                    r.uuid, id.produto.id, id.produto.descricao, id.produto.codigoInterno, id.produto.unidade, id.produto.eanUnitario,
                    servidor.json.encodeToString(ListSerializer(CodigoAuxiliar.serializer()), id.produto.codigos), id.produto.fator,
                )
                is Identificacao.NaoCadastrado -> fila.marcar(r.uuid, FilaLocal.Estado.ERRO, "Código ${r.codigoLido} não cadastrado no Varejo Fácil. Desfaça e conte pelo código do produto.")
                is Identificacao.Varios -> fila.marcar(r.uuid, FilaLocal.Estado.ERRO, "Código ${r.codigoLido} pertence a mais de um produto. Desfaça e conte pelo código do produto.")
                is Identificacao.SemConexao, is Identificacao.SessaoExpirada -> return // tenta depois
            }
        }
    }

    private suspend fun enviarPendentes(inventarioId: Long) {
        while (true) {
            val lote = fila.paraEnviar(inventarioId, 50)
            if (lote.isEmpty()) return
            val pendentesDepois = fila.contagem(inventarioId).naoEnviados
            val itens = lote.map { r ->
                ItemEnvio(
                    uuid = r.uuid,
                    tipo = r.tipo,
                    estornaUuid = r.estornaUuid,
                    produtoId = r.produtoId,
                    descricao = r.descricao,
                    codigoInterno = r.codigoInterno ?: r.produtoId?.toString(),
                    unidade = r.unidade,
                    eanLido = r.codigoLido,
                    eanExportacao = r.eanExportacao,
                    fator = r.fator,
                    quantidadeLida = if (r.tipo == "CONTAGEM") r.quantidadeLida else null,
                    codigos = r.codigosJson?.let { j ->
                        runCatching { servidor.json.decodeFromString(ListSerializer(CodigoAuxiliar.serializer()), j) }.getOrNull()
                            ?.map { CodigoEnvio(it.id, it.tipo, it.fator) }
                    },
                    lidoEm = r.criadoEm,
                )
            }
            val resposta = try {
                servidor.enviar(inventarioId, itens, pendentesDepois)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ServidorException) {
                fila.anotarFalha(lote.map { it.uuid }, e.message ?: "Falha no envio")
                if (e.status == 404) lote.forEach { fila.marcar(it.uuid, FilaLocal.Estado.ERRO, "Inventário não existe mais no servidor.") }
                mudou(mensagem = e.message, online = !e.semConexao && e.status != null)
                return
            } catch (e: Exception) {
                fila.anotarFalha(lote.map { it.uuid }, e.message ?: "Falha no envio")
                mudou(mensagem = e.message, online = false)
                return
            }
            for (res in resposta.resultados) {
                when (res.status) {
                    "gravada", "duplicada" -> fila.marcar(res.uuid, FilaLocal.Estado.SINCRONIZADO, null, res.totalProduto)
                    "recusada" -> fila.marcar(res.uuid, FilaLocal.Estado.RECUSADO, res.motivo)
                    else -> fila.marcar(res.uuid, FilaLocal.Estado.ERRO, res.motivo ?: "Registro recusado pelo servidor.")
                }
            }
            mudou(mensagem = null, online = true, sincronizou = true)
        }
    }

    /** Informa ao servidor quantos registros ainda estão na fila (usado no encerramento). */
    suspend fun informarPendentes(inventarioId: Long) {
        runCatching { servidor.informarPendentes(inventarioId, fila.contagem(inventarioId).naoEnviados) }
    }
}
