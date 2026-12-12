package br.com.cdb.gestaoestoque.recebimento

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.FileProvider
import br.com.cdb.gestaoestoque.data.Formatos
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Relatório da conferência em PDF (android.graphics.pdf.PdfDocument, sem bibliotecas externas).
 * A4 retrato: cabeçalho CDB SUPERMERCADO, dados da nota, resumo, tabela de itens com cores
 * (verde confere, laranja pendente, vermelho falta/excesso) e assinaturas.
 */
object RelatorioPdf {

    private const val LARGURA = 595 // A4 em pontos (1/72")
    private const val ALTURA = 842
    private const val MARGEM = 32f
    const val LOJA = "CDB SUPERMERCADO"

    private val AZUL = Color.rgb(1, 109, 217)
    private val VERDE = Color.rgb(27, 127, 59)
    private val VERDE_CLARO = Color.rgb(227, 244, 232)
    private val LARANJA = Color.rgb(200, 110, 0)
    private val LARANJA_CLARO = Color.rgb(255, 240, 214)
    private val VERMELHO = Color.rgb(179, 38, 30)
    private val VERMELHO_CLARO = Color.rgb(252, 232, 230)
    private val CINZA = Color.rgb(85, 96, 109)
    private val LINHA = Color.rgb(205, 214, 224)

    private fun dataHora(iso: String?): String = try {
        DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(ZoneId.systemDefault()).format(Instant.parse(iso))
    } catch (e: Exception) {
        Formatos.data(iso)
    }

    private fun n(v: Double?) = Formatos.numero(v, 3)
    private fun dinheiro(v: Double) = "R$ " + Formatos.numero(v, 2).let { if (!it.contains(',')) "$it,00" else if (it.substringAfter(',').length == 1) "${it}0" else it }

    /** Colunas da tabela: título, largura, alinhamento à direita. */
    private val colunas = listOf(
        Triple("#", 22f, false),
        Triple("Produto", 190f, false),
        Triple("Cód.", 42f, false),
        Triple("EAN", 78f, false),
        Triple("Previsto", 50f, true),
        Triple("Conferido", 52f, true),
        Triple("Diferença", 50f, true),
        Triple("Situação", 47f, false),
    )

    fun nomeArquivo(f: Finalizacao): String {
        val forn = f.conferencia.fornecedor.orEmpty().replace(Regex("[^A-Za-z0-9]+"), "_").take(25).trim('_')
        return "Conferencia_NF${f.conferencia.numeroNota}_${forn}_${f.numero}.pdf"
    }

    fun gerar(context: Context, f: Finalizacao, geradoPor: String?): File {
        val doc = PdfDocument()
        val pasta = File(context.cacheDir, "relatorios").apply { mkdirs() }
        val arquivo = File(pasta, nomeArquivo(f))
        try {
            Desenho(doc, f, geradoPor).desenhar()
            arquivo.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
        return arquivo
    }

    fun compartilhar(context: Context, arquivo: File, f: Finalizacao) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".arquivos", arquivo)
        val assunto = "Conferência NF ${f.conferencia.numeroNota} - ${f.conferencia.fornecedor ?: ""}"
        val texto = buildString {
            append("$LOJA - Conferência de recebimento\n")
            append("NF ${f.conferencia.numeroNota} - ${f.conferencia.fornecedor ?: ""}\n")
            append(if (f.resumo.confere) "Resultado: CONFERE" else "Resultado: COM DIVERGÊNCIA (falta ${n(f.resumo.faltante)} / excesso ${n(f.resumo.excedente)})")
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, assunto)
            putExtra(Intent.EXTRA_TEXT, texto)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Compartilhar relatório").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private class Desenho(val doc: PdfDocument, val f: Finalizacao, val geradoPor: String?) {
        var pagina: PdfDocument.Page? = null
        lateinit var c: Canvas
        var y = 0f
        var numPagina = 0

        val texto = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 8.5f; color = Color.BLACK }
        val negrito = TextPaint(texto).apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
        val pequeno = TextPaint(texto).apply { textSize = 7.5f; color = CINZA }
        val preenchimento = Paint().apply { style = Paint.Style.FILL }
        val traco = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 0.6f; color = LINHA }

        fun desenhar() {
            novaPagina()
            dadosDaNota()
            resumo()
            tabela()
            observacoesEAssinaturas()
            fecharPagina()
        }

        fun novaPagina() {
            fecharPagina()
            numPagina++
            pagina = doc.startPage(PdfDocument.PageInfo.Builder(LARGURA, ALTURA, numPagina).create())
            c = pagina!!.canvas
            // Faixa do cabeçalho
            preenchimento.color = AZUL
            c.drawRect(0f, 0f, LARGURA.toFloat(), 58f, preenchimento)
            val titulo = TextPaint(negrito).apply { color = Color.WHITE; textSize = 16f }
            c.drawText(LOJA, MARGEM, 26f, titulo)
            val sub = TextPaint(texto).apply { color = Color.WHITE; textSize = 10f }
            c.drawText("Relatório de Conferência de Recebimento de Mercadorias", MARGEM, 44f, sub)
            val dir = TextPaint(sub).apply { textAlign = Paint.Align.RIGHT; textSize = 9f }
            c.drawText("NF ${f.conferencia.numeroNota}${f.conferencia.serie?.let { " / série $it" } ?: ""}", LARGURA - MARGEM, 26f, dir)
            c.drawText("Página $numPagina", LARGURA - MARGEM, 44f, dir)
            y = 74f
        }

        fun fecharPagina() {
            val p = pagina ?: return
            val rod = TextPaint(pequeno).apply { textAlign = Paint.Align.CENTER }
            c.drawText(
                "Gerado pelo app Gestão de Estoque em ${dataHora(Instant.now().toString())}${geradoPor?.let { " por $it" } ?: ""}. A conferência não movimenta estoque nem lança a nota no Varejo Fácil.",
                LARGURA / 2f, ALTURA - 16f, rod,
            )
            doc.finishPage(p)
            pagina = null
        }

        fun garantir(espaco: Float, cabecalhoTabela: Boolean = false) {
            if (y + espaco > ALTURA - 34f) {
                novaPagina()
                if (cabecalhoTabela) cabecalhoDaTabela()
            }
        }

        fun campo(rotulo: String, valor: String, x: Float, largura: Float) {
            c.drawText(rotulo.uppercase(), x, y, pequeno)
            val v = TextUtils.ellipsize(valor, negrito, largura - 4f, TextUtils.TruncateAt.END).toString()
            c.drawText(v, x, y + 11f, negrito)
        }

        fun dadosDaNota() {
            val cf = f.conferencia
            val l = (LARGURA - 2 * MARGEM)
            preenchimento.color = Color.rgb(240, 246, 253)
            c.drawRect(MARGEM - 6, y - 10, LARGURA - MARGEM + 6, y + 82, preenchimento)
            campo("Fornecedor", cf.fornecedor ?: "—", MARGEM, l * 0.62f)
            campo("CNPJ", RegrasRecebimento.cnpj(cf.cnpj), MARGEM + l * 0.64f, l * 0.36f)
            y += 26f
            campo("Nota fiscal", "${cf.numeroNota}${cf.serie?.let { " / $it" } ?: ""}", MARGEM, l * 0.2f)
            campo("Emissão", Formatos.data(cf.dataEmissao), MARGEM + l * 0.2f, l * 0.18f)
            campo("Entrada no VF", cf.dataEntrada?.let { Formatos.data(it) } ?: "não lançada", MARGEM + l * 0.38f, l * 0.2f)
            campo("Valor da nota", cf.valorTotal?.let { dinheiro(it) } ?: "—", MARGEM + l * 0.58f, l * 0.2f)
            campo("Situação no VF", RegrasRecebimento.descricaoSituacao(cf.situacaoVf), MARGEM + l * 0.78f, l * 0.22f)
            y += 26f
            campo("Chave de acesso", RegrasRecebimento.chave(cf.chave), MARGEM, l * 0.62f)
            campo("Conferência", "nº ${f.numero}${if (cf.reaberturas > 0) " (reaberta)" else ""} • ${dataHora(f.finalizadaEm)}", MARGEM + l * 0.64f, l * 0.36f)
            y += 26f
            campo("Responsável", f.finalizadaPor ?: "—", MARGEM, l * 0.4f)
            campo("Participantes", f.participantes.joinToString(", ").ifEmpty { "—" }, MARGEM + l * 0.42f, l * 0.58f)
            y += 30f
        }

        fun caixa(x: Float, largura: Float, titulo: String, valor: String, cor: Int, fundo: Int) {
            preenchimento.color = fundo
            c.drawRoundRect(x, y, x + largura, y + 40f, 4f, 4f, preenchimento)
            c.drawText(titulo.uppercase(), x + 6, y + 13f, pequeno)
            val v = TextPaint(negrito).apply { textSize = 13f; color = cor }
            c.drawText(TextUtils.ellipsize(valor, v, largura - 10, TextUtils.TruncateAt.END).toString(), x + 6, y + 32f, v)
        }

        fun resumo() {
            val r = f.resumo
            val faixaCor = if (r.confere) VERDE else VERMELHO
            preenchimento.color = faixaCor
            c.drawRect(MARGEM - 6, y, LARGURA - MARGEM + 6, y + 22f, preenchimento)
            val t = TextPaint(negrito).apply { color = Color.WHITE; textSize = 11f }
            c.drawText(
                if (r.confere) "RESULTADO: CONFERE — todos os itens recebidos conforme a nota"
                else "RESULTADO: COM DIVERGÊNCIA — ${r.divergencias} item(ns) (falta em ${r.itensComFalta}, excesso em ${r.itensComExcesso})",
                MARGEM, y + 15f, t,
            )
            y += 30f
            val l = (LARGURA - 2 * MARGEM + 12)
            val w = (l - 5 * 6) / 6
            var x = MARGEM - 6
            caixa(x, w, "Itens", "${r.itens}", Color.BLACK, Color.rgb(240, 246, 253)); x += w + 6
            caixa(x, w, "Conferem", "${r.ok}", VERDE, VERDE_CLARO); x += w + 6
            caixa(x, w, "Pendentes/falta", "${r.pendentes + r.parciais}", if (r.pendentes + r.parciais > 0) LARANJA else VERDE, LARANJA_CLARO); x += w + 6
            caixa(x, w, "Excesso", "${r.excesso}", if (r.excesso > 0) VERMELHO else VERDE, VERMELHO_CLARO); x += w + 6
            caixa(x, w, "Faltante (un.)", n(r.faltante), if (r.faltante > 0) VERMELHO else VERDE, VERMELHO_CLARO); x += w + 6
            caixa(x, w, "Excedente (un.)", n(r.excedente), if (r.excedente > 0) VERMELHO else VERDE, VERMELHO_CLARO)
            y += 48f
            c.drawText(
                "Unidades previstas: ${n(r.unidadesPrevistas)} • conferidas: ${n(r.unidadesConferidas)}" +
                    (if (r.valorFaltante > 0) " • valor estimado faltante: ${dinheiro(r.valorFaltante)}" else "") +
                    (if (r.valorExcedente > 0) " • valor estimado excedente: ${dinheiro(r.valorExcedente)}" else "") +
                    (if (r.foraDaNota > 0) " • ${r.foraDaNota} produto(s) recebido(s) fora da nota" else ""),
                MARGEM, y, pequeno,
            )
            y += 16f
        }

        fun cabecalhoDaTabela() {
            preenchimento.color = AZUL
            c.drawRect(MARGEM - 6, y - 10f, LARGURA - MARGEM + 6, y + 5f, preenchimento)
            val t = TextPaint(negrito).apply { color = Color.WHITE; textSize = 8f }
            var x = MARGEM
            for ((nome, larg, direita) in colunas) {
                if (direita) { t.textAlign = Paint.Align.RIGHT; c.drawText(nome, x + larg - 3, y, t) } else { t.textAlign = Paint.Align.LEFT; c.drawText(nome, x, y, t) }
                x += larg
            }
            y += 14f
        }

        fun tabela() {
            garantir(60f)
            c.drawText("ITENS DA NOTA (quantidades em unidades: embalagens × itens por embalagem)", MARGEM, y, negrito)
            y += 16f
            cabecalhoDaTabela()
            // Divergências primeiro, depois pendentes e os que conferem.
            val ordem = mapOf(StatusItem.EXCESSO to 0, StatusItem.PARCIAL to 1, StatusItem.PENDENTE to 2, StatusItem.OK to 3)
            val itens = f.itens.sortedWith(compareBy({ ordem[RegrasRecebimento.status(it)] }, { it.sequencial }))
            for ((i, item) in itens.withIndex()) linha(item, i)
        }

        fun linha(item: ItemConferencia, indice: Int) {
            val st = RegrasRecebimento.status(item)
            val dif = item.conferido - item.previsto
            val (cor, fundo, rotulo) = when (st) {
                StatusItem.OK -> Triple(VERDE, VERDE_CLARO, "CONFERE")
                StatusItem.PENDENTE -> Triple(VERMELHO, VERMELHO_CLARO, "FALTA")
                StatusItem.PARCIAL -> Triple(VERMELHO, VERMELHO_CLARO, "FALTA")
                StatusItem.EXCESSO -> Triple(VERMELHO, VERMELHO_CLARO, if (item.foraDaNota) "FORA NF" else "EXCESSO")
            }
            val nome = item.descricao?.takeIf { it.isNotBlank() } ?: item.descricaoXml?.let { "$it (XML)" } ?: "Item não cadastrado no VF"
            val detalhe = buildList {
                if (item.itensPorEmbalagem > 1) add("${n(item.qtdEmbalagens)} emb. × ${n(item.itensPorEmbalagem)}")
                if (!item.cadastrado) add("não cadastrado no VF")
                item.codigoFornecedor?.let { add("ref. forn. $it") }
            }.joinToString(" • ")
            val altura = if (detalhe.isNotEmpty()) 22f else 14f
            garantir(altura + 2f, cabecalhoTabela = true)
            if (indice % 2 == 1 || st != StatusItem.OK) {
                preenchimento.color = if (st == StatusItem.OK) Color.rgb(247, 250, 253) else fundo
                c.drawRect(MARGEM - 6, y - 9f, LARGURA - MARGEM + 6, y - 9f + altura, preenchimento)
            }
            val valores = listOf(
                if (item.foraDaNota) "—" else item.sequencial.toString(),
                nome,
                item.produtoId?.toString() ?: "—",
                item.ean ?: item.eanXml ?: "—",
                n(item.previsto),
                n(item.conferido),
                if (kotlin.math.abs(dif) < 0.00005) "0" else (if (dif > 0) "+" else "") + n(dif),
                rotulo,
            )
            var x = MARGEM
            for ((k, col) in colunas.withIndex()) {
                val (_, larg, direita) = col
                val p = when (k) {
                    6 -> TextPaint(negrito).apply { color = if (st == StatusItem.OK) VERDE else cor }
                    7 -> TextPaint(negrito).apply { color = cor; textSize = 7.5f }
                    1 -> texto
                    else -> TextPaint(texto)
                }
                val v = TextUtils.ellipsize(valores[k], p, larg - 4f, TextUtils.TruncateAt.END).toString()
                if (direita) { p.textAlign = Paint.Align.RIGHT; c.drawText(v, x + larg - 3, y, p) } else { p.textAlign = Paint.Align.LEFT; c.drawText(v, x, y, p) }
                x += larg
            }
            if (detalhe.isNotEmpty()) c.drawText(TextUtils.ellipsize(detalhe, pequeno, 300f, TextUtils.TruncateAt.END).toString(), MARGEM + 22f, y + 9f, pequeno)
            y += altura
            c.drawLine(MARGEM - 6, y - 9f, LARGURA - MARGEM + 6, y - 9f, traco)
        }

        fun observacoesEAssinaturas() {
            y += 6f
            f.observacao?.takeIf { it.isNotBlank() }?.let { obs ->
                garantir(40f)
                c.drawText("OBSERVAÇÕES", MARGEM, y, negrito)
                y += 12f
                // Quebra simples por largura
                val palavras = obs.replace("\n", " \n ").split(" ")
                var linha = ""
                val largura = LARGURA - 2 * MARGEM
                for (p in palavras) {
                    val tentativa = if (linha.isEmpty()) p else "$linha $p"
                    if (p == "\n" || texto.measureText(tentativa) > largura) {
                        garantir(12f); c.drawText(linha, MARGEM, y, texto); y += 11f
                        linha = if (p == "\n") "" else p
                    } else linha = tentativa
                }
                if (linha.isNotBlank()) { garantir(12f); c.drawText(linha, MARGEM, y, texto); y += 11f }
                y += 6f
            }
            garantir(70f)
            y += 34f
            val metade = (LARGURA - 2 * MARGEM - 30) / 2
            val tr = Paint().apply { strokeWidth = 0.8f; color = Color.BLACK }
            c.drawLine(MARGEM, y, MARGEM + metade, y, tr)
            c.drawLine(MARGEM + metade + 30, y, LARGURA - MARGEM, y, tr)
            val centro = TextPaint(pequeno).apply { textAlign = Paint.Align.CENTER }
            c.drawText("Conferente: ${f.finalizadaPor ?: ""}", MARGEM + metade / 2, y + 11f, centro)
            c.drawText("Entregador / transportadora", MARGEM + metade + 30 + metade / 2, y + 11f, centro)
            y += 20f
        }
    }
}
