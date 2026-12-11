package br.com.cdb.gestaoestoque.data

import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Formatação e leitura de números/datas no padrão brasileiro. */
object Formatos {
    private val ptBR: Locale = Locale.forLanguageTag("pt-BR")

    fun numero(valor: Double?, casas: Int = 3): String {
        if (valor == null) return "—"
        val nf = NumberFormat.getNumberInstance(ptBR)
        nf.maximumFractionDigits = casas
        return nf.format(valor)
    }

    /** "1,5" ou "1.5" -> 1.5 ; inválido -> null. */
    fun lerQuantidade(texto: String): Double? {
        val limpo = texto.trim().replace(" ", "")
        if (limpo.isEmpty()) return null
        val normalizado = if (limpo.contains(',')) limpo.replace(".", "").replace(',', '.') else limpo
        return normalizado.toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    /** "2026-12-10T03:26:38Z" -> "10/12 00:26" (fuso do aparelho). */
    fun dataHora(iso: String?): String {
        if (iso.isNullOrBlank()) return "—"
        return try {
            DateTimeFormatter.ofPattern("dd/MM HH:mm").withZone(ZoneId.systemDefault()).format(Instant.parse(iso))
        } catch (e: Exception) {
            data(iso)
        }
    }

    fun horario(iso: String?): String {
        if (iso.isNullOrBlank()) return "—"
        return try {
            DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault()).format(Instant.parse(iso))
        } catch (e: Exception) {
            iso
        }
    }

    /** "2026-11-05" -> "05/11/2026". */
    fun data(iso: String?): String {
        if (iso == null || iso.length < 10) return "—"
        val partes = iso.substring(0, 10).split("-")
        return if (partes.size == 3) "${partes[2]}/${partes[1]}/${partes[0]}" else iso
    }
}
