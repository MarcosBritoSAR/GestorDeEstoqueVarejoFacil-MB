package br.com.cdb.gestaoestoque.data

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Ajuste manual de estoque, gravado de verdade no Varejo Fácil (POST /v1/estoque/ajustes).
 * - ENTRADA usa o tipo de ajuste de entrada (1 = POSITIVO (+)); SAIDA, o de saída (2 = NEGATIVO (-)).
 * - Sem duplicidade: cada ajuste tem um idExterno único ("APPAJ-..."), conferido ANTES de gravar
 *   e DEPOIS de qualquer falha de conexão. Uma nova tentativa nunca lança duas vezes.
 * - Permissões: quem decide é o próprio Varejo Fácil. Se o usuário não puder ajustar estoque,
 *   a API recusa (HTTP 403) e o app mostra a mensagem; não há permissão paralela no app.
 */
class AjusteRepository(private val api: VarejoApi, private val sessao: SessaoStore) {

    enum class Operacao(val api: String, val rotulo: String) { ENTRADA("ENTRADA", "Entrada (+)"), SAIDA("SAIDA", "Saída (−)") }

    data class Pedido(
        val idExterno: String,
        val produto: ProdutoIdentificado,
        val operacao: Operacao,
        val quantidade: Double,
        val localId: Long,
        val saldoAntes: Double,
    ) {
        val saldoEstimado: Double get() = if (operacao == Operacao.ENTRADA) saldoAntes + quantidade else saldoAntes - quantidade
    }

    sealed interface Resultado {
        data class Gravado(val ajusteId: Long?, val jaExistia: Boolean) : Resultado
        data class Falhou(val mensagem: String, val incerto: Boolean) : Resultado
    }

    suspend fun locais(): List<LocalEstoque> =
        api.lista("/v1/estoque/locais", mapOf("start" to "0", "count" to "100"), "locais de estoque")

    suspend fun tiposAjuste(): List<TipoAjusteEstoque> =
        api.lista("/v1/estoque/tipos-ajuste", mapOf("start" to "0", "count" to "100"), "tipos de ajuste")

    fun novoIdExterno(): String {
        val quando = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyMMddHHmmss"))
        val sufixo = (1..6).map { "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".random() }.joinToString("")
        return "$PREFIXO$quando-$sufixo" // 25 caracteres (limite da API: 36)
    }

    suspend fun executar(p: Pedido): Resultado {
        try {
            buscarPorIdExterno(p.idExterno)?.let { return Resultado.Gravado(it.id, jaExistia = true) }
        } catch (e: ApiException) {
            if (e.sessaoExpirada) throw e
            return Resultado.Falhou("Não foi possível conferir se o ajuste já existia: ${e.message}", incerto = false)
        }
        val ajuste = AjusteEstoque(
            lojaId = sessao.lojaId,
            localId = p.localId,
            dataDaMovimentacao = LocalDate.now().toString(),
            observacao = observacao(p),
            funcionarioId = sessao.funcionarioId,
            tipoDeOperacao = p.operacao.api,
            tipoDeAjusteId = if (p.operacao == Operacao.ENTRADA) sessao.tipoAjusteEntradaId else sessao.tipoAjusteSaidaId,
            idExterno = p.idExterno,
            itens = listOf(ItemAjusteEstoque(produtoId = p.produto.id, quantidade = p.quantidade)),
        )
        return try {
            val corpo = api.post("/v1/estoque/ajustes", api.json.encodeToString(AjusteEstoque.serializer(), ajuste), "fazer ajuste de estoque")
            val idCriado = runCatching { api.json.decodeFromString(AjusteEstoque.serializer(), corpo).id }.getOrNull()
            val confirmado = runCatching { buscarPorIdExterno(p.idExterno) }.getOrNull()
            when {
                confirmado != null -> Resultado.Gravado(confirmado.id ?: idCriado, jaExistia = false)
                idCriado != null -> Resultado.Gravado(idCriado, jaExistia = false)
                else -> Resultado.Falhou("O Varejo Fácil aceitou o envio, mas o ajuste não apareceu na conferência. Confira no sistema antes de tentar de novo.", incerto = true)
            }
        } catch (e: ApiException) {
            if (e.sessaoExpirada) throw e
            if (e.semResposta) {
                val conferido = runCatching { buscarPorIdExterno(p.idExterno) }.getOrNull()
                if (conferido != null) return Resultado.Gravado(conferido.id, jaExistia = false)
                return Resultado.Falhou(e.message ?: "Sem resposta do Varejo Fácil.", incerto = true)
            }
            Resultado.Falhou(e.message ?: "O Varejo Fácil recusou o ajuste.", incerto = false)
        }
    }

    private fun observacao(p: Pedido): String {
        val q = Formatos.numero(p.quantidade)
        return ("AJUSTE MANUAL (app Gestao de Estoque) - ${p.operacao.api} de $q - ${p.produto.id} ${p.produto.descricao}" +
            " - usuario: ${sessao.usuarioNome ?: sessao.usuario.orEmpty()}").take(255)
    }

    suspend fun buscarPorIdExterno(idExterno: String): AjusteEstoque? =
        api.lista<AjusteEstoque>(
            "/v1/estoque/ajustes",
            mapOf("q" to "idExterno==\"$idExterno\"", "start" to "0", "count" to "1"),
            "conferência do ajuste",
        ).firstOrNull { it.idExterno == idExterno }

    /** Últimos ajustes feitos por este app (para conferência). */
    suspend fun ultimosDoApp(): List<AjusteEstoque> =
        api.lista<AjusteEstoque>("/v1/estoque/ajustes", mapOf("sort" to "-id", "start" to "0", "count" to "200"), "últimos ajustes")
            .filter { it.idExterno?.startsWith(PREFIXO) == true }

    companion object {
        const val PREFIXO = "APPAJ-"
    }
}
