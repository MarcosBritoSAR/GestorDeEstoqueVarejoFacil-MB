package br.com.cdb.gestaoestoque.recebimento

import br.com.cdb.gestaoestoque.data.ProdutoRepository
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.time.LocalDate
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs
import kotlin.math.roundToLong

/** Situação de um item na conferência (cores: verde, laranja, vermelho). */
enum class StatusItem { OK, PENDENTE, PARCIAL, EXCESSO }

/** Item lido do XML da NF-e (fonte principal para itens não cadastrados no Varejo Fácil). */
data class ItemXml(
    val nItem: Int,
    val codigoFornecedor: String?,
    val ean: String?,
    val descricao: String?,
    val unidade: String?,
    val quantidade: Double?,
    val eanTributavel: String?,
    val unidadeTributavel: String?,
    val quantidadeTributavel: Double?,
)

data class NotaXml(val chave: String?, val numero: String?, val cnpjEmitente: String?, val emitente: String?, val itens: List<ItemXml>)

/**
 * Regras puras do Recebimento (sem Android): testadas em RegrasRecebimentoTest.
 * As mesmas regras de status/resumo existem no servidor (servidor/src/conferencia.mjs).
 */
object RegrasRecebimento {

    private const val TOL = 0.00005

    fun arred(v: Double): Double = (v * 10000).roundToLong() / 10000.0

    fun status(previsto: Double, conferido: Double): StatusItem = when {
        abs(conferido - previsto) <= TOL -> StatusItem.OK
        conferido > previsto -> StatusItem.EXCESSO
        conferido <= TOL -> StatusItem.PENDENTE
        else -> StatusItem.PARCIAL
    }

    fun status(i: ItemConferencia): StatusItem = status(i.previsto, i.conferido)

    fun resumir(itens: List<ItemConferencia>): ResumoConferencia {
        var ok = 0; var pend = 0; var parc = 0; var exc = 0; var fora = 0; var naoCad = 0
        var prev = 0.0; var conf = 0.0; var falt = 0.0; var exce = 0.0; var vFalt = 0.0; var vExc = 0.0
        var itFalta = 0; var itExc = 0
        for (i in itens) {
            when (status(i)) {
                StatusItem.OK -> ok++
                StatusItem.PENDENTE -> pend++
                StatusItem.PARCIAL -> parc++
                StatusItem.EXCESSO -> exc++
            }
            if (i.foraDaNota) fora++
            if (!i.cadastrado) naoCad++
            prev += i.previsto
            conf += i.conferido
            val dif = i.conferido - i.previsto
            val porEmb = i.itensPorEmbalagem.takeIf { it > 0 } ?: 1.0
            val valorUn = (i.valorUnitario ?: 0.0).takeIf { it > 0 }?.div(porEmb) ?: 0.0
            if (dif < -TOL) { falt += -dif; vFalt += -dif * valorUn; itFalta++ }
            if (dif > TOL) { exce += dif; vExc += dif * valorUn; itExc++ }
        }
        return ResumoConferencia(
            itens = itens.size, ok = ok, pendentes = pend, parciais = parc, excesso = exc, foraDaNota = fora, naoCadastrados = naoCad,
            unidadesPrevistas = arred(prev), unidadesConferidas = arred(conf), faltante = arred(falt), excedente = arred(exce),
            valorFaltante = Math.round(vFalt * 100) / 100.0, valorExcedente = Math.round(vExc * 100) / 100.0,
            itensComFalta = itFalta, itensComExcesso = itExc, divergencias = itFalta + itExc, confere = itFalta + itExc == 0,
        )
    }

    // ------------------------------------------------------------------ busca de notas (FIQL)

    /**
     * Palavras da busca sem os caracteres que têm significado na consulta FIQL da API.
     * A API não aceita curinga no meio ("*ATACADAO*S.A*" não acha nada; testado em 12/12/2026),
     * então cada palavra vira uma condição própria: descricaoDaPessoa==*A*;descricaoDaPessoa==*B*.
     */
    private fun palavrasFiql(texto: String): List<String> =
        texto.replace(Regex("[;,()'\"=!~<>*\\\\]"), " ").trim().split(Regex("\\s+")).filter { it.length >= 2 }.take(4)

    /**
     * Monta o filtro "q" de GET /v1/compra/notas-fiscais a partir do que o usuário digitou:
     *  - 44 dígitos: chave de acesso (pode ser lida no código de barras do DANFE);
     *  - 14 ou 11 dígitos: CNPJ/CPF do fornecedor;
     *  - outros números: número da nota (contém);
     *  - texto: nome do fornecedor (contém, sem diferenciar maiúsculas).
     * Sem busca: notas emitidas nos últimos [dias] dias.
     */
    fun consultaNotas(busca: String, hoje: LocalDate = LocalDate.now(), dias: Long = 30): String {
        val b = busca.trim()
        val digitos = b.filter { it.isDigit() }
        val soNumero = b.isNotEmpty() && b.all { it.isDigit() || it in " .-/" }
        val filtro = when {
            b.isEmpty() -> "dataEmissao=ge=${hoje.minusDays(dias)}"
            soNumero && digitos.length == 44 -> "chaveDaNfe==$digitos"
            soNumero && digitos.length == 14 -> "documentoDaPessoa==$digitos"
            soNumero && digitos.length == 11 && b.any { it in ".-" } -> "documentoDaPessoa==$digitos"
            soNumero && digitos.isNotEmpty() -> "numeroNota==*${digitos.trimStart('0').ifEmpty { "0" }}*"
            else -> palavrasFiql(b).let { p ->
                if (p.isEmpty()) "dataEmissao=ge=${hoje.minusDays(dias)}" else p.joinToString(";") { "descricaoDaPessoa==*$it*" }
            }
        }
        return "tipoDeOperacao==ENTRADA;$filtro"
    }

    // ------------------------------------------------------------------ itens da nota

    /** Itens da nota no formato da conferência. Quantidade prevista em UNIDADES (embalagens × itens por embalagem). */
    fun itensParaConferencia(nota: NotaFiscalVf, eansPorProduto: Map<Long, List<String>>): List<ItemEnvioConferencia> =
        nota.itens.mapIndexed { indice, i ->
            val porEmb = i.quantidadeDeItensNaUnidade?.takeIf { it > 0 } ?: 1.0
            val qtdEmb = i.quantidade ?: 0.0
            val eans = i.produtoId?.let { eansPorProduto[it] }.orEmpty()
            ItemEnvioConferencia(
                sequencial = i.sequencial?.takeIf { it > 0 } ?: (indice + 1),
                itemVfId = i.id,
                produtoId = i.produtoId,
                descricao = i.produtoDescricao?.trim(),
                codigoInterno = i.produtoId?.toString(),
                ean = eans.firstOrNull(),
                eans = eans,
                unidade = i.unidadeDeMedida,
                ncm = i.ncm,
                qtdEmbalagens = qtdEmb,
                itensPorEmbalagem = porEmb,
                previsto = arred(qtdEmb * porEmb),
                valorUnitario = i.valorDaEmbalagem,
                cadastrado = i.produtoId != null,
            )
        }

    fun notaParaEnvio(n: NotaFiscalVf) = NotaEnvio(
        id = n.id,
        numeroNota = n.numeroNota ?: n.id.toString(),
        serie = n.serie,
        chave = n.chaveDaNfe,
        fornecedorId = n.fornecedorId,
        fornecedor = n.descricaoDaPessoa,
        cnpj = n.documentoDaPessoa,
        dataEmissao = n.dataEmissao,
        dataEntrada = n.dataOperacao,
        situacao = n.situacao,
        valorTotal = n.valorDoDocumento ?: n.valorTotalDosItens,
    )

    /** A nota já foi lançada no Varejo Fácil (o ERP já movimentou o estoque)? */
    fun jaLancadaNoErp(situacao: String?): Boolean = situacao == "EFETIVADA" || situacao == "PRE_EFETIVADA"

    fun descricaoSituacao(situacao: String?): String = when (situacao) {
        "PENDENTE_ENTREGA" -> "Aguardando entrega"
        "INCONSISTENTE" -> "Pendente no VF (itens a cadastrar)"
        "EFETIVADA" -> "Já lançada no VF"
        "PENDENTE", "PENDENTE_CONFERENCIA", "PENDENTE_RECEPCAO", "PENDENTE_ATENDIMENTO", "PENDENTE_INCONFORME" -> "Pendente no VF"
        "CANCELADA", "EXCLUIDA", "ESTORNADA" -> "Cancelada/excluída no VF"
        null -> "—"
        else -> situacao.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

    // ------------------------------------------------------------------ código lido → item

    private fun semZeros(c: String) = c.trimStart('0')

    /**
     * Itens da conferência que correspondem ao código lido/digitado: EAN (com ou sem zeros à
     * esquerda), código do produto, código interno ou código do fornecedor.
     */
    fun itensDoCodigo(itens: List<ItemConferencia>, codigoBruto: String): List<ItemConferencia> {
        val codigo = codigoBruto.trim().replace(Regex("\\s+"), "")
        if (codigo.isEmpty()) return emptyList()
        val variacoes = ProdutoRepository.variacoesCodigoBarras(codigo).map(::semZeros).toSet() + semZeros(codigo)
        val porEan = itens.filter { i -> i.codigos.any { semZeros(it) in variacoes } }
        if (porEan.isNotEmpty()) return porEan
        if (codigo.all { it.isDigit() } && codigo.length <= 7) {
            val id = codigo.toLongOrNull()
            val porId = itens.filter { it.produtoId == id || it.codigoInterno == codigo }
            if (porId.isNotEmpty()) return porId
        }
        return itens.filter { !it.codigoFornecedor.isNullOrBlank() && it.codigoFornecedor.equals(codigo, ignoreCase = true) }
    }

    /** Filtro de texto da lista (descrição, EAN, código). */
    fun combina(i: ItemConferencia, filtro: String): Boolean {
        val f = filtro.trim()
        if (f.isEmpty()) return true
        if (itensDoCodigo(listOf(i), f).isNotEmpty()) return true
        val partes = f.lowercase().split(Regex("\\s+"))
        val alvo = listOfNotNull(i.descricao, i.descricaoXml, i.produtoId?.toString(), i.codigoFornecedor, i.ean, i.eanXml).joinToString(" ").lowercase()
        return partes.all { it in alvo }
    }

    // ------------------------------------------------------------------ XML da NF-e

    private fun ean(valor: String?): String? = valor?.trim()?.takeIf { it.isNotEmpty() && it.all { c -> c.isDigit() } && it.length in 8..14 }

    /** Lê o XML da NF-e (procNFe ou NFe). Não depende de rede: o arquivo vem do celular. */
    fun lerXml(bytes: ByteArray): NotaXml {
        val fabrica = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            // Segurança: sem DTD/entidades externas.
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            isExpandEntityReferences = false
        }
        val doc = try {
            fabrica.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
        } catch (e: Exception) {
            throw IllegalArgumentException("O arquivo não é um XML de NF-e válido.")
        }
        fun filhos(e: Element, nome: String): List<Element> {
            val l = e.getElementsByTagNameNS("*", nome)
            return (0 until l.length).map { l.item(it) as Element }
        }
        fun texto(e: Element, nome: String): String? = filhos(e, nome).firstOrNull()?.textContent?.trim()?.takeIf { it.isNotEmpty() }
        val inf = filhos(doc.documentElement, "infNFe").firstOrNull()
            ?: (doc.documentElement.takeIf { it.localName == "infNFe" })
            ?: throw IllegalArgumentException("O arquivo não tem os dados de uma NF-e (infNFe).")
        val chave = inf.getAttribute("Id").removePrefix("NFe").filter { it.isDigit() }.takeIf { it.length == 44 }
        val ide = filhos(inf, "ide").firstOrNull()
        val emit = filhos(inf, "emit").firstOrNull()
        val itens = filhos(inf, "det").mapNotNull { det ->
            val n = det.getAttribute("nItem").toIntOrNull() ?: return@mapNotNull null
            val prod = filhos(det, "prod").firstOrNull() ?: return@mapNotNull null
            ItemXml(
                nItem = n,
                codigoFornecedor = texto(prod, "cProd"),
                ean = ean(texto(prod, "cEAN")),
                descricao = texto(prod, "xProd"),
                unidade = texto(prod, "uCom"),
                quantidade = texto(prod, "qCom")?.toDoubleOrNull(),
                eanTributavel = ean(texto(prod, "cEANTrib")),
                unidadeTributavel = texto(prod, "uTrib"),
                quantidadeTributavel = texto(prod, "qTrib")?.toDoubleOrNull(),
            )
        }
        if (itens.isEmpty()) throw IllegalArgumentException("O XML não tem itens (det).")
        return NotaXml(chave, ide?.let { texto(it, "nNF") }, emit?.let { texto(it, "CNPJ") ?: texto(it, "CPF") }, emit?.let { texto(it, "xNome") }, itens)
    }

    /** Itens do XML para o servidor (EAN de unidade de preferência: o tributável costuma ser a unidade). */
    fun itensXmlParaEnvio(x: NotaXml): List<ItemXmlEnvio> = x.itens.map {
        ItemXmlEnvio(
            sequencial = it.nItem,
            descricao = it.descricao,
            ean = it.eanTributavel ?: it.ean,
            unidade = it.unidade,
            codigoFornecedor = it.codigoFornecedor,
        )
    }

    // ------------------------------------------------------------------ formatação

    fun cnpj(doc: String?): String {
        val d = doc?.filter { it.isDigit() } ?: return "—"
        return when (d.length) {
            14 -> "${d.substring(0, 2)}.${d.substring(2, 5)}.${d.substring(5, 8)}/${d.substring(8, 12)}-${d.substring(12)}"
            11 -> "${d.substring(0, 3)}.${d.substring(3, 6)}.${d.substring(6, 9)}-${d.substring(9)}"
            else -> doc
        }
    }

    fun chave(c: String?): String = c?.filter { it.isDigit() }?.chunked(4)?.joinToString(" ") ?: "—"
}
