package br.com.cdb.gestaoestoque.data

import java.time.LocalDate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Requisição de mercadoria (POST /v1/estoque/requisicoes-mercadorias), usada para levar
 * mercadoria do estoque Geral para Avarias, Almoxarifado, Doações, Vencidos para troca etc.
 *
 * Configuração fixa pedida: modelo DIRETA, tipo TRANSFERENCIA, origem = estoque Geral,
 * loja = loja configurada. Destinos e motivos vêm do próprio Varejo Fácil.
 *
 * Sem duplicidade: a API não tem "idExterno" para requisições. Por isso cada requisição leva
 * na observação um marcador único ("[APP-REQ XXXXXXXX]") e o app anota o último número de
 * requisição existente ANTES do envio. Depois de qualquer falha de conexão (ou numa nova
 * tentativa), o app procura entre as requisições criadas depois daquele número uma com o
 * mesmo marcador ou com o mesmo conteúdo, antes de enviar de novo.
 */
class RequisicaoRepository(private val api: VarejoApi, private val sessao: SessaoStore) {

    data class Item(val produto: ProdutoIdentificado, val quantidade: Double)

    data class Pedido(
        val marcador: String,
        val destino: LocalEstoque,
        val motivo: MotivoRequisicao?,
        val motivoTexto: String,
        val observacao: String,
        val itens: List<Item>,
        /** Maior número de requisição existente antes do 1º envio (base da conferência). */
        var ultimoIdAntes: Long? = null,
    )

    sealed interface Resultado {
        data class Gravada(val requisicaoId: Long?, val jaExistia: Boolean, val status: String?) : Resultado
        data class Falhou(val mensagem: String, val incerta: Boolean, val diagnostico: String? = null) : Resultado
    }

    data class Motivos(val lista: List<MotivoRequisicao>, val doVarejo: Boolean)

    suspend fun locaisDestino(): List<LocalEstoque> =
        api.lista<LocalEstoque>("/v1/estoque/locais", mapOf("start" to "0", "count" to "100"), "locais de estoque")
            // Só tira a própria origem. Locais de avaria/troca costumam ser "bloqueados" para venda,
            // mas são justamente destinos válidos: quem decide se aceita é o Varejo Fácil.
            .filter { it.id != sessao.localOrigemRequisicaoId }
            .sortedBy { it.descricao.orEmpty() }

    suspend fun nomeLocal(id: Long): String? =
        runCatching { api.objeto<LocalEstoque>("/v1/estoque/locais/$id", "local de estoque").descricao }.getOrNull()

    /**
     * Motivos cadastrados no Varejo Fácil (Estoque > Motivo de requisição). Este endpoint não está
     * no Swagger, mas é o que a própria tela do Varejo Fácil usa. Se não responder, o app usa a
     * lista padrão abaixo e grava o motivo escolhido na observação (sem motivoRequisicaoId).
     */
    suspend fun motivos(): Motivos =
        try {
            val lista = api.lista<MotivoRequisicao>(
                "/v1/estoque/motivos-requisicao",
                mapOf("start" to "0", "count" to "200", "sort" to "id"),
                "motivos de requisição",
            ).filter { it.ativo != false }
            if (lista.isEmpty()) Motivos(PADRAO, false) else Motivos(lista, true)
        } catch (e: ApiException) {
            if (e.sessaoExpirada) throw e
            Motivos(PADRAO, false)
        }

    fun novoMarcador(): String = (1..8).map { "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".random() }.joinToString("")

    private fun observacaoGeral(p: Pedido): String {
        val partes = mutableListOf<String>()
        if (p.motivo == null || p.motivo.id <= 0) partes += "MOTIVO: ${p.motivoTexto}"
        if (p.observacao.isNotBlank()) partes += p.observacao.trim()
        partes += "app Gestao de Estoque - ${sessao.usuarioNome ?: sessao.usuario.orEmpty()}"
        partes += "[APP-REQ ${p.marcador}]"
        // O marcador fica sempre no fim, mesmo se o texto for cortado.
        val marcador = "[APP-REQ ${p.marcador}]"
        val texto = partes.joinToString(" | ")
        return if (texto.length <= 500) texto else texto.take(500 - marcador.length - 3) + "...$marcador"
    }

    private suspend fun ultimoId(): Long? {
        val texto = api.get("/v1/estoque/requisicoes-mercadorias", mapOf("sort" to "-id", "start" to "0", "count" to "1"), "última requisição")
        android.util.Log.i("GestaoEstoque", "última requisição: ${texto.take(300)}")
        val obj = runCatching { api.json.parseToJsonElement(texto) as? JsonObject }.getOrNull()
        val itens = obj?.get("items") as? kotlinx.serialization.json.JsonArray
        return (itens?.firstOrNull() as? JsonObject)?.get("id")?.jsonPrimitive?.longOrNull ?: 0L
    }

    /** Procura a requisição deste pedido entre as criadas depois do número anotado. */
    suspend fun procurar(p: Pedido): RequisicaoMercadoria? {
        val base = p.ultimoIdAntes ?: return null
        val recentes = api.lista<RequisicaoMercadoria>(
            "/v1/estoque/requisicoes-mercadorias",
            mapOf("sort" to "-id", "start" to "0", "count" to "50"),
            "conferência da requisição",
        ).filter { (it.id ?: 0) > base }
        recentes.firstOrNull { it.observacaoGeral?.contains("[APP-REQ ${p.marcador}]") == true }?.let { return it }
        // Se a observação não vier na consulta, compara o conteúdo.
        val esperado = p.itens.groupBy { it.produto.id }.mapValues { (_, v) -> v.sumOf { it.quantidade } }
        return recentes.firstOrNull { r ->
            r.localDestinoId == p.destino.id && r.localOrigemId == sessao.localOrigemRequisicaoId &&
                r.solicitanteId == sessao.funcionarioId &&
                r.itens.groupBy { it.produtoId }.mapValues { (_, v) -> v.sumOf { it.quantidadeTransferida ?: 0.0 } }
                    .let { real -> real.keys == esperado.keys && esperado.all { (k, q) -> kotlin.math.abs((real[k] ?: 0.0) - q) < 0.0005 } }
        }
    }

    suspend fun enviar(p: Pedido): Resultado {
        val solicitante = sessao.funcionarioId
            ?: return Resultado.Falhou("Seu usuário do Varejo Fácil não tem funcionário vinculado (exigido como solicitante). Ajuste em Configurações.", incerta = false)
        try {
            if (p.ultimoIdAntes == null) {
                p.ultimoIdAntes = ultimoId()
            } else {
                // Nova tentativa: confere se a anterior já tinha gravado.
                procurar(p)?.let { return Resultado.Gravada(it.id, jaExistia = true, status = it.status) }
            }
        } catch (e: ApiException) {
            if (e.sessaoExpirada) throw e
            return Resultado.Falhou("Não foi possível consultar as requisições antes do envio: ${e.message}", incerta = false)
        }

        val itensAgrupados = try {
            p.itens.groupBy { it.produto.id }.map { (id, v) ->
                val qtd = v.sumOf { it.quantidade }
                val c = custos(id)
                val medio = c?.custoMedio ?: 0.0
                ItemRequisicao(
                    produtoId = id,
                    quantidadeTransferida = qtd,
                    custoMedio = medio,
                    custoReposicao = c?.custoReposicao ?: 0.0,
                    custoFiscal = c?.custoFiscal ?: 0.0,
                    custo = arredondar(qtd * medio),
                )
            }
        } catch (e: ApiException) {
            if (e.sessaoExpirada) throw e
            return Resultado.Falhou("Não foi possível consultar o custo dos produtos: ${e.message}", incerta = false)
        }
        val requisicao = RequisicaoMercadoria(
            dataTransferencia = LocalDate.now().toString(),
            dataRegistro = LocalDate.now().toString(),
            tipo = "TRANSFERENCIA",
            modelo = "DIRETA",
            // Toda requisição DIRETA gravada pelo Varejo Fácil fica com status RECEBIDA (conferido no
            // histórico, ex.: nº 195, 197 e 201). Sem status a API responde HTTP 500.
            status = "RECEBIDA",
            lojaId = sessao.lojaId,
            localOrigemId = sessao.localOrigemRequisicaoId,
            localDestinoId = p.destino.id,
            solicitanteId = solicitante,
            motivoRequisicaoId = p.motivo?.id?.takeIf { it > 0 },
            observacaoGeral = observacaoGeral(p),
            total = arredondar(itensAgrupados.sumOf { it.custo ?: 0.0 }),
            itens = itensAgrupados,
        )
        // A API exige o "id" (o próprio Varejo Fácil reserva o número antes de gravar pela tela).
        // O app usa o próximo número livre: só envia depois de confirmar (GET) que ele não existe,
        // e se mesmo assim a API acusar conflito (409), passa para o seguinte. Nunca sobrescreve.
        var candidato = (try { ultimoId() } catch (e: ApiException) { if (e.sessaoExpirada) throw e; p.ultimoIdAntes } ?: 0L) + 1
        var ultimaFalha: ApiException? = null
        var enviada = requisicao
        repeat(5) {
            try {
                if (existe(candidato)) { candidato++; return@repeat }
            } catch (e: ApiException) {
                if (e.sessaoExpirada) throw e
                return Resultado.Falhou("Não foi possível conferir o número da requisição: ${e.message}", incerta = false)
            }
            enviada = requisicao.copy(id = candidato)
            val json = api.json.encodeToString(RequisicaoMercadoria.serializer(), enviada)
            android.util.Log.i("GestaoEstoque", "requisição enviada: $json")
            try {
                val corpo = api.post("/v1/estoque/requisicoes-mercadorias", json, "criar requisição de mercadoria")
                val criada = runCatching { api.json.decodeFromString(RequisicaoMercadoria.serializer(), corpo) }.getOrNull()
                val conferida = runCatching { api.objeto<RequisicaoMercadoria>("/v1/estoque/requisicoes-mercadorias/$candidato", "conferência da requisição") }.getOrNull()
                    ?: runCatching { procurar(p) }.getOrNull()
                return when {
                    conferida != null -> Resultado.Gravada(conferida.id, jaExistia = false, status = conferida.status)
                    else -> Resultado.Gravada(criada?.id ?: candidato, jaExistia = false, status = criada?.status)
                }
            } catch (e: ApiException) {
                if (e.sessaoExpirada) throw e
                if (e.semResposta) {
                    val conferida = runCatching { procurar(p) }.getOrNull()
                    if (conferida != null) return Resultado.Gravada(conferida.id, jaExistia = false, status = conferida.status)
                    return Resultado.Falhou(e.message ?: "Sem resposta do Varejo Fácil.", incerta = true)
                }
                if (e.httpStatus == 409) { ultimaFalha = e; candidato++; return@repeat }
                return Resultado.Falhou(e.message ?: "O Varejo Fácil recusou a requisição.", incerta = false, diagnostico = diagnostico(enviada, e, p.ultimoIdAntes))
            }
        }
        val e = ultimaFalha ?: ApiException("Não foi encontrado um número livre para a requisição.")
        return Resultado.Falhou(e.message ?: "Conflito de número.", incerta = false, diagnostico = diagnostico(enviada, e, p.ultimoIdAntes))
    }

    /** true se já existe requisição com este número (404 = livre). */
    private suspend fun existe(id: Long): Boolean =
        try {
            api.get("/v1/estoque/requisicoes-mercadorias/$id", operacao = "conferência do número")
            true
        } catch (e: ApiException) {
            if (e.httpStatus == 404) false else throw e
        }

    /**
     * Texto técnico para comparar o que o app enviou com uma requisição que o próprio Varejo Fácil
     * gravou (a mais recente). Só leitura. Aparece na tela de erro para copiar e no Logcat.
     */
    private suspend fun diagnostico(enviada: RequisicaoMercadoria, e: ApiException, ultimoId: Long?): String {
        val referencia = ultimoId?.takeIf { it > 0 }?.let { id ->
            runCatching { api.get("/v1/estoque/requisicoes-mercadorias/$id", operacao = "requisição de referência") }
                .getOrElse { "(não foi possível ler a requisição $id: ${it.message})" }
        } ?: "(sem requisição de referência)"
        val texto = buildString {
            appendLine("ERRO: ${e.message}")
            appendLine("ENVIADO: ${api.json.encodeToString(RequisicaoMercadoria.serializer(), enviada)}")
            appendLine("REFERENCIA ($ultimoId): ${referencia.take(3000)}")
        }
        android.util.Log.w("GestaoEstoque", "DIAGNOSTICO REQUISICAO\n$texto")
        return texto
    }

    /** Custos do produto na loja (os mesmos que a tela do Varejo Fácil usa na requisição). */
    private suspend fun custos(produtoId: Long): CustoProduto? =
        api.lista<CustoProduto>("/v1/produto/produtos/$produtoId/custos", operacao = "custo do produto")
            .let { l -> l.firstOrNull { it.lojaId == sessao.lojaId } ?: l.firstOrNull { it.lojaId == null } }

    private fun arredondar(v: Double): Double = Math.round(v * 1000.0) / 1000.0

    companion object {
        /** Lista usada só se o Varejo Fácil não informar os motivos cadastrados. */
        val PADRAO = listOf(
            "Avaria", "Almoxarifado", "Balinhas", "Iogurtes vencidos para troca",
            "Outros produtos vencidos para troca", "Doações", "Outros",
        ).mapIndexed { i, d -> MotivoRequisicao(id = -(i + 1).toLong(), descricao = d, ativo = true) }
    }
}
