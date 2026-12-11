package br.com.cdb.gestaoestoque.data

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.serializer

/** Lista da API: {start, count, total, items:[...]} ou [...] direto. */
fun <T> VarejoApi.decodificarLista(texto: String, item: KSerializer<T>, operacao: String): List<T> {
    if (texto.isBlank()) return emptyList()
    return try {
        val array = when (val raiz = json.parseToJsonElement(texto)) {
            is JsonArray -> raiz
            is JsonObject -> raiz["items"] as? JsonArray ?: return emptyList()
            else -> return emptyList()
        }
        json.decodeFromJsonElement(ListSerializer(item), array)
    } catch (e: Exception) {
        throw ApiException("Resposta inesperada da API em $operacao.")
    }
}

suspend inline fun <reified T> VarejoApi.lista(caminho: String, parametros: Map<String, String> = emptyMap(), operacao: String): List<T> =
    decodificarLista(get(caminho, parametros, operacao), serializer<T>(), operacao)

suspend inline fun <reified T> VarejoApi.objeto(caminho: String, operacao: String): T {
    val texto = get(caminho, operacao = operacao)
    return try {
        json.decodeFromString(serializer<T>(), texto)
    } catch (e: Exception) {
        throw ApiException("Resposta inesperada da API em $operacao.")
    }
}

/**
 * Identificação de produtos e consulta de estoque no Varejo Fácil.
 * Endpoints (GET, documentados no Swagger): /v1/produto/codigos-auxiliares,
 * /v1/produto/produtos/{id}, /v1/produto/produtos/{id}/codigos-auxiliares,
 * /v1/produto/produtos/consulta/{id}, /v1/estoque/saldos.
 */
class ProdutoRepository(private val api: VarejoApi, private val sessao: SessaoStore) {

    /**
     * Código lido pela câmera ou digitado. Códigos curtos (até 7 dígitos) são o código
     * do produto (ID, como a loja usa); os demais, código de barras.
     */
    suspend fun identificar(entrada: String): ResultadoBusca {
        val codigo = entrada.trim().replace("\"", "").replace(Regex("\\s+"), "")
        if (codigo.isEmpty()) return ResultadoBusca.NaoEncontrado("Informe um código.")
        val soDigitos = codigo.all { it.isDigit() }

        if (soDigitos && codigo.length <= 7) {
            porId(codigo.toLong(), codigo)?.let { return ResultadoBusca.Encontrado(it) }
        }
        val porBarras = porCodigoBarras(codigo)
        if (porBarras !is ResultadoBusca.NaoEncontrado) return porBarras
        if (soDigitos && codigo.length in 8..12) {
            porId(codigo.toLong(), codigo)?.let { return ResultadoBusca.Encontrado(it) }
        }
        return ResultadoBusca.NaoEncontrado("Nenhum produto com o código $codigo.")
    }

    private suspend fun porCodigoBarras(bruto: String): ResultadoBusca {
        for (codigo in variacoesCodigoBarras(bruto)) {
            val ids = api.lista<CodigoAuxiliar>(
                "/v1/produto/codigos-auxiliares",
                mapOf("q" to "id==\"$codigo\"", "start" to "0", "count" to "10"),
                "busca do código de barras",
            ).filter { it.id == codigo && it.produtoId != null }.mapNotNull { it.produtoId }.distinct()
            if (ids.size == 1) return porId(ids[0], bruto)?.let { ResultadoBusca.Encontrado(it) } ?: continue
            if (ids.size > 1) return ResultadoBusca.Varios(ids.mapNotNull { porId(it, bruto) })
        }
        // Último recurso: "Buscar Produtos por Id ou EAN".
        try {
            val p = api.objeto<Produto>("/v1/produto/produtos/consulta/$bruto", "consulta por código de barras")
            return ResultadoBusca.Encontrado(montar(p, bruto))
        } catch (e: ApiException) {
            if (e.httpStatus != 404 && e.httpStatus != 400) throw e
        }
        return ResultadoBusca.NaoEncontrado("O código $bruto não está cadastrado no Varejo Fácil.")
    }

    private suspend fun porId(id: Long, lido: String): ProdutoIdentificado? =
        try {
            montar(api.objeto("/v1/produto/produtos/$id", "consulta do produto"), lido)
        } catch (e: ApiException) {
            if (e.httpStatus != 404 && e.httpStatus != 400) throw e
            null
        }

    private suspend fun montar(p: Produto, lido: String): ProdutoIdentificado {
        val codigos = opcional {
            api.lista<CodigoAuxiliar>("/v1/produto/produtos/${p.id}/codigos-auxiliares", operacao = "códigos de barras")
        }.orEmpty()
        val variacoes = variacoesCodigoBarras(lido).toSet()
        val correspondente = codigos.firstOrNull { it.id != null && it.id in variacoes }
        return ProdutoIdentificado(
            id = p.id,
            descricao = (p.descricao ?: p.descricaoReduzida ?: "Produto ${p.id}").trim(),
            codigoInterno = p.codigoInterno?.takeIf { it.isNotBlank() },
            unidade = p.unidadeDeVenda,
            codigoLido = lido,
            codigoCorrespondente = correspondente,
            codigos = codigos,
        )
    }

    /** Saldos do produto por local de estoque, na loja configurada. */
    suspend fun saldos(produtoId: Long): List<SaldoEstoque> {
        val loja = sessao.lojaId
        return api.lista<SaldoEstoque>(
            "/v1/estoque/saldos",
            mapOf("q" to "produtoId==$produtoId;lojaId==$loja", "start" to "0", "count" to "100"),
            "estoque",
        ).filter { (it.lojaId == null || it.lojaId == loja) && (it.produtoId == null || it.produtoId == produtoId) }
    }

    private suspend fun <T> opcional(bloco: suspend () -> T): T? =
        try {
            bloco()
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            if (e.sessaoExpirada) throw e
            null
        }

    companion object {
        /**
         * O Varejo Fácil costuma gravar o EAN-13 com zero à esquerda (14 dígitos),
         * mas cadastros antigos podem estar sem ele. Testa as variações nessa ordem.
         */
        fun variacoesCodigoBarras(bruto: String): List<String> {
            val codigo = bruto.replace(Regex("\\s+"), "")
            if (codigo.isEmpty()) return emptyList()
            if (!codigo.all { it.isDigit() }) return listOf(codigo)
            val preferido = if (codigo.length == 13) "0$codigo" else codigo
            return listOf(preferido, codigo, codigo.trimStart('0'), codigo.padStart(14, '0'))
                .filter { it.length >= 8 }
                .distinct()
        }
    }
}
