package br.com.cdb.gestaoestoque.recebimento

import br.com.cdb.gestaoestoque.inventario.ServidorApi
import br.com.cdb.gestaoestoque.inventario.ServidorException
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
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonObject
import java.net.URLEncoder
import java.time.Instant
import java.util.UUID

/**
 * Recebimento de mercadorias: une a leitura das notas no Varejo Fácil (NotaRepository, só GET),
 * o servidor central (conferência compartilhada, trava e histórico) e o banco local do celular
 * (progresso salvo mesmo sem rede). Envia as quantidades em segundo plano, como o coletor do inventário.
 */
class RecebimentoRepository(
    private val servidor: ServidorApi,
    val notas: NotaRepository,
    private val local: RecebimentoLocal,
    private val escopo: CoroutineScope,
) {
    data class EstadoSync(val online: Boolean? = null, val ultimaSincronizacao: Instant? = null, val mensagem: String? = null, val versao: Long = 0)

    private val _estado = MutableStateFlow(EstadoSync())
    val estado: StateFlow<EstadoSync> = _estado
    private val gatilho = Channel<Unit>(Channel.CONFLATED)
    private val trava = Mutex()
    private var laco: Job? = null
    private val json get() = servidor.json

    // ------------------------------------------------------------------ sincronização

    fun iniciar() {
        if (laco?.isActive == true) return
        laco = escopo.launch(Dispatchers.IO) {
            while (true) {
                val temPendencia = runCatching { local.conferenciasComPendencias().isNotEmpty() }.getOrDefault(false)
                if (temPendencia && servidor.configurado) runCatching { sincronizar() }
                withTimeoutOrNull(if (temPendencia) 5_000L else 30_000L) { gatilho.receive() }
            }
        }
    }

    fun acordar() { gatilho.trySend(Unit) }

    private fun avisar(online: Boolean?, mensagem: String? = null, sincronizou: Boolean = false) {
        _estado.value = _estado.value.let { it.copy(online = online, mensagem = mensagem, ultimaSincronizacao = if (sincronizou) Instant.now() else it.ultimaSincronizacao, versao = it.versao + 1) }
    }

    /** Envia ao servidor todas as quantidades pendentes. Devolve quantas ainda ficaram pendentes. */
    suspend fun sincronizar(): Int = withContext(Dispatchers.IO) {
        trava.withLock {
            for (id in local.conferenciasComPendencias()) {
                while (true) {
                    val lote = local.pendentes(id, 100)
                    if (lote.isEmpty()) break
                    val envio = LoteEventos(lote.map { e ->
                        EventoEnvio(
                            uuid = e.uuid, sequencial = e.sequencial, tipo = e.tipo, quantidade = e.quantidade, codigoLido = e.codigoLido, lidoEm = e.criadoEm,
                            extra = e.extraJson?.let { runCatching { json.decodeFromString(ItemExtra.serializer(), it) }.getOrNull() },
                        )
                    })
                    val resp = try {
                        servidor.chamar("POST", "/api/conferencias/$id/eventos", json.encodeToString(LoteEventos.serializer(), envio), RespostaEventos.serializer())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: ServidorException) {
                        local.anotarFalha(lote.map { it.uuid }, e.message ?: "Falha no envio")
                        if (e.status == 404) lote.forEach { local.marcar(it.uuid, RecebimentoLocal.Estado.ERRO, "Conferência não existe mais no servidor.") }
                        avisar(online = !e.semConexao && e.status != null, mensagem = e.message)
                        return@withLock local.conferenciasComPendencias().sumOf { local.contarPendentes(it) }
                    }
                    for (r in resp.resultados) {
                        when (r.status) {
                            "gravada", "duplicada" -> local.marcar(r.uuid, RecebimentoLocal.Estado.ENVIADO)
                            "recusada" -> local.marcar(r.uuid, RecebimentoLocal.Estado.RECUSADO, r.motivo)
                            else -> local.marcar(r.uuid, RecebimentoLocal.Estado.ERRO, r.motivo ?: "Recusado pelo servidor")
                        }
                    }
                }
                runCatching { atualizar(id) }
            }
            avisar(online = true, sincronizou = true)
            0
        }
    }

    // ------------------------------------------------------------------ servidor

    fun erroDe(e: ServidorException): ErroConferencia? =
        e.corpo?.let { runCatching { json.decodeFromString(ErroConferencia.serializer(), it) }.getOrNull() }

    private fun guardar(d: DetalheConferencia) {
        local.guardar(d.conferencia.id, d.conferencia.notaId, d.conferencia.numeroNota, d.conferencia.fornecedor, d.conferencia.status,
            json.encodeToString(DetalheConferencia.serializer(), d.copy(finalizacao = null)))
    }

    /**
     * Inicia (ou continua) a conferência da nota. Lê os EANs dos produtos no Varejo Fácil e manda a
     * nota ao servidor, que trava a nota para este celular. Lança ServidorException com código
     * TRAVADA (outra pessoa conferindo) ou FINALIZADA (nota já conferida).
     */
    suspend fun iniciar(nota: NotaFiscalVf, assumir: Boolean = false): DetalheConferencia = withContext(Dispatchers.IO) {
        val completa = if (nota.itens.isEmpty()) notas.nota(nota.id) else nota
        val eans = notas.codigosDosProdutos(completa.itens.mapNotNull { it.produtoId })
        val pedido = PedidoIniciar(RegrasRecebimento.notaParaEnvio(completa), RegrasRecebimento.itensParaConferencia(completa, eans), assumir)
        val d = servidor.chamar("POST", "/api/conferencias", json.encodeToString(PedidoIniciar.serializer(), pedido), DetalheConferencia.serializer())
        guardar(d)
        d
    }

    /** Busca a fotografia mais nova no servidor e guarda no celular. */
    suspend fun atualizar(id: Long): DetalheConferencia = withContext(Dispatchers.IO) {
        val d = servidor.chamar("GET", "/api/conferencias/$id", null, DetalheConferencia.serializer())
        guardar(d)
        d
    }

    /** Conferência como o usuário deve vê-la: fotografia do servidor + o que ainda não foi enviado. */
    suspend fun visao(id: Long): DetalheConferencia? = withContext(Dispatchers.IO) {
        val base = local.fotografia(id)?.let { runCatching { json.decodeFromString(DetalheConferencia.serializer(), it) }.getOrNull() } ?: return@withContext null
        aplicarPendentes(base, local.pendentes(id, 5000))
    }

    fun aplicarPendentes(base: DetalheConferencia, pendentes: List<RecebimentoLocal.Evento>): DetalheConferencia {
        if (pendentes.isEmpty()) return base
        val itens = base.itens.toMutableList()
        var temp = 100_000
        for (e in pendentes.sortedBy { it.criadoEm }) {
            val extra = e.extraJson?.let { runCatching { json.decodeFromString(ItemExtra.serializer(), it) }.getOrNull() }
            var idx = if (e.sequencial != null) itens.indexOfFirst { it.sequencial == e.sequencial } else -1
            if (idx < 0 && extra != null) {
                idx = itens.indexOfFirst { !it.foraDaNota && extra.produtoId != null && it.produtoId == extra.produtoId }
                if (idx < 0) idx = itens.indexOfFirst { it.foraDaNota && ((extra.produtoId != null && it.produtoId == extra.produtoId) || (extra.ean != null && it.ean == extra.ean)) }
                if (idx < 0) {
                    itens.add(ItemConferencia(sequencial = temp++, produtoId = extra.produtoId, descricao = extra.descricao ?: "Código ${extra.ean}", ean = extra.ean,
                        codigoInterno = extra.codigoInterno, unidade = extra.unidade, previsto = 0.0, cadastrado = extra.produtoId != null, foraDaNota = true))
                    idx = itens.lastIndex
                }
            }
            if (idx < 0) continue
            val i = itens[idx]
            val novo = if (e.tipo == "DEFINIR") e.quantidade else (i.conferido + e.quantidade).coerceAtLeast(0.0)
            itens[idx] = i.copy(conferido = RegrasRecebimento.arred(novo), status = RegrasRecebimento.status(i.previsto, novo).name)
        }
        return base.copy(itens = itens, resumo = RegrasRecebimento.resumir(itens))
    }

    /** Grava a quantidade CONFIRMADA pelo usuário no celular (envio automático depois). */
    suspend fun confirmar(conferenciaId: Long, item: ItemConferencia?, extra: ItemExtra?, quantidade: Double, corrigirTotal: Boolean, codigoLido: String?) =
        withContext(Dispatchers.IO) {
            local.inserir(
                RecebimentoLocal.Evento(
                    uuid = "RC-" + UUID.randomUUID().toString().replace("-", ""),
                    conferenciaId = conferenciaId,
                    sequencial = item?.sequencial?.takeIf { it < 100_000 },
                    tipo = if (corrigirTotal) "DEFINIR" else "SOMA",
                    quantidade = quantidade,
                    codigoLido = codigoLido,
                    extraJson = (extra ?: item?.takeIf { it.sequencial >= 100_000 }?.let { ItemExtra(it.produtoId, it.descricao, it.ean, it.codigoInterno, it.unidade) })
                        ?.let { json.encodeToString(ItemExtra.serializer(), it) },
                    descricao = item?.nome ?: extra?.descricao,
                    estado = RecebimentoLocal.Estado.PENDENTE,
                    mensagem = null,
                    criadoEm = Instant.now().toString(),
                    enviadoEm = null,
                ),
            )
            avisar(_estado.value.online, _estado.value.mensagem)
            acordar()
        }

    fun pendentes(id: Long) = local.contarPendentes(id)
    fun comProblema(id: Long) = local.comProblema(id)
    fun recentes(id: Long) = local.recentes(id)
    fun abertasAqui() = local.abertasAqui()

    suspend fun renovarTrava(id: Long, assumir: Boolean = false) {
        servidor.chamar("POST", "/api/conferencias/$id/trava", if (assumir) "{\"assumir\":true}" else "{}", JsonObject.serializer())
    }

    suspend fun liberar(id: Long) = withContext(Dispatchers.IO) {
        runCatching { servidor.chamar("POST", "/api/conferencias/$id/liberar", "{}", JsonObject.serializer()) }
        if (local.contarPendentes(id) == 0) local.marcarFechadaAqui(id)
    }

    suspend fun importarXml(id: Long, xml: NotaXml): DetalheConferencia = withContext(Dispatchers.IO) {
        val corpo = json.encodeToString(PedidoXml.serializer(), PedidoXml(xml.chave, RegrasRecebimento.itensXmlParaEnvio(xml)))
        val d = servidor.chamar("POST", "/api/conferencias/$id/xml", corpo, DetalheConferencia.serializer())
        guardar(d)
        d
    }

    suspend fun historicoItem(id: Long, sequencial: Int): HistoricoItem =
        servidor.chamar("GET", "/api/conferencias/$id/itens/$sequencial", null, HistoricoItem.serializer())

    suspend fun finalizar(id: Long, versao: Long, observacao: String?, confirmarDivergencias: Boolean): DetalheConferencia = withContext(Dispatchers.IO) {
        val corpo = buildString {
            append("{\"versao\":").append(versao).append(",\"confirmarDivergencias\":").append(confirmarDivergencias)
            if (!observacao.isNullOrBlank()) append(",\"observacao\":").append(json.encodeToString(String.serializer(), observacao.trim()))
            append('}')
        }
        val d = servidor.chamar("POST", "/api/conferencias/$id/finalizar", corpo, DetalheConferencia.serializer())
        guardar(d)
        local.marcarFechadaAqui(id)
        d
    }

    suspend fun reabrir(id: Long, motivo: String): DetalheConferencia = withContext(Dispatchers.IO) {
        val d = servidor.chamar("POST", "/api/conferencias/$id/reabrir", "{\"motivo\":${json.encodeToString(String.serializer(), motivo.trim())}}", DetalheConferencia.serializer())
        guardar(d)
        d
    }

    suspend fun finalizacao(id: Long, numero: Int? = null): Finalizacao =
        servidor.chamar("GET", "/api/conferencias/$id/finalizacao" + (numero?.let { "?numero=$it" } ?: ""), null, Finalizacao.serializer())

    suspend fun detalheServidor(id: Long): DetalheConferencia = atualizar(id)

    suspend fun situacao(notaIds: List<Long>): Map<Long, SituacaoNota> {
        if (notaIds.isEmpty() || !servidor.configurado) return emptyMap()
        return servidor.chamar("GET", "/api/conferencias/situacao?notas=${notaIds.joinToString(",")}", null, ListaSituacao.serializer())
            .notas.associateBy { it.notaId }
    }

    suspend fun historico(busca: String, status: String?, inicio: Int = 0): ListaConferencias =
        servidor.chamar(
            "GET",
            "/api/conferencias?busca=${URLEncoder.encode(busca, "UTF-8")}&start=$inicio&count=50" + (status?.let { "&status=$it" } ?: ""),
            null,
            ListaConferencias.serializer(),
        )
}
