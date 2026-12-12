package br.com.cdb.gestaoestoque.recebimento

import br.com.cdb.gestaoestoque.data.ApiException
import br.com.cdb.gestaoestoque.data.CodigoAuxiliar
import br.com.cdb.gestaoestoque.data.VarejoApi
import br.com.cdb.gestaoestoque.data.lista
import br.com.cdb.gestaoestoque.data.objeto
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Leitura das notas fiscais de entrada no Varejo Fácil. SOMENTE GET:
 *  - GET /v1/compra/notas-fiscais?q=...&sort=-dataEmissao&start=&count=  (lista, já com os itens)
 *  - GET /v1/compra/notas-fiscais/{id}                                    (uma nota)
 *  - GET /v1/produto/codigos-auxiliares?q=produtoId=in=(...)              (EANs dos produtos da nota)
 * Nenhum POST/PUT/DELETE: conferir não lança a nota nem movimenta estoque no ERP.
 */
class NotaRepository(private val api: VarejoApi) {

    data class Pagina(val total: Int, val notas: List<NotaFiscalVf>)

    suspend fun listar(busca: String, inicio: Int = 0, quantidade: Int = 20): Pagina {
        val texto = api.get(
            "/v1/compra/notas-fiscais",
            mapOf(
                "q" to RegrasRecebimento.consultaNotas(busca),
                "sort" to "-dataEmissao",
                "start" to inicio.toString(),
                "count" to quantidade.toString(),
            ),
            "busca de notas fiscais",
        )
        return try {
            val raiz = api.json.parseToJsonElement(texto)
            val (total, itens) = when (raiz) {
                is JsonObject -> ((raiz["total"] as? JsonPrimitive)?.longOrNull?.toInt() ?: 0) to (raiz["items"] as? JsonArray ?: JsonArray(emptyList()))
                is JsonArray -> raiz.size to raiz
                else -> 0 to JsonArray(emptyList())
            }
            Pagina(total, api.json.decodeFromJsonElement(ListSerializer(NotaFiscalVf.serializer()), itens))
        } catch (e: Exception) {
            throw ApiException("Resposta inesperada da API ao buscar notas fiscais.")
        }
    }

    suspend fun nota(id: Long): NotaFiscalVf = api.objeto("/v1/compra/notas-fiscais/$id", "consulta da nota fiscal")

    /** Códigos de barras de cada produto da nota (unidade primeiro), em lotes de 40 produtos. */
    suspend fun codigosDosProdutos(produtoIds: Collection<Long>): Map<Long, List<String>> {
        val ids = produtoIds.distinct()
        val mapa = mutableMapOf<Long, MutableList<CodigoAuxiliar>>()
        for (lote in ids.chunked(40)) {
            val codigos = api.lista<CodigoAuxiliar>(
                "/v1/produto/codigos-auxiliares",
                mapOf("q" to "produtoId=in=(${lote.joinToString(",")})", "start" to "0", "count" to "500"),
                "códigos de barras dos produtos da nota",
            )
            for (c in codigos) {
                val p = c.produtoId ?: continue
                if (c.id.isNullOrBlank()) continue
                mapa.getOrPut(p) { mutableListOf() }.add(c)
            }
        }
        return mapa.mapValues { (_, l) -> l.sortedBy { if ((it.fator ?: 1.0) == 1.0) 0 else 1 }.mapNotNull { it.id }.distinct() }
    }
}
