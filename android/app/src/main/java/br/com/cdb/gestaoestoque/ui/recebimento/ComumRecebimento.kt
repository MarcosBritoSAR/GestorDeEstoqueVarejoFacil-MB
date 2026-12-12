package br.com.cdb.gestaoestoque.ui.recebimento

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import br.com.cdb.gestaoestoque.data.Formatos
import br.com.cdb.gestaoestoque.recebimento.ItemConferencia
import br.com.cdb.gestaoestoque.recebimento.RegrasRecebimento
import br.com.cdb.gestaoestoque.recebimento.StatusItem

val Laranja = Color(0xFFC86E00)
val LaranjaClaro = Color(0xFFFFF0D6)
val VerdeStatus = Color(0xFF1B7F3B)
val VerdeStatusClaro = Color(0xFFE3F4E8)
val VermelhoStatus = Color(0xFFB3261E)
val VermelhoStatusClaro = Color(0xFFFCE8E6)

/** Cor, fundo e rótulo do item: verde confere, laranja pendente, vermelho divergência (falta/excesso). */
data class VisualStatus(val cor: Color, val fundo: Color, val rotulo: String)

fun visual(item: ItemConferencia, finalizada: Boolean = false): VisualStatus = when (RegrasRecebimento.status(item)) {
    StatusItem.OK -> VisualStatus(VerdeStatus, VerdeStatusClaro, "Confere")
    StatusItem.PENDENTE -> if (finalizada) VisualStatus(VermelhoStatus, VermelhoStatusClaro, "Falta") else VisualStatus(Laranja, LaranjaClaro, "Pendente")
    StatusItem.PARCIAL -> if (finalizada) VisualStatus(VermelhoStatus, VermelhoStatusClaro, "Falta ${Formatos.numero(item.previsto - item.conferido)}")
    else VisualStatus(Laranja, LaranjaClaro, "Faltam ${Formatos.numero(item.previsto - item.conferido)}")
    StatusItem.EXCESSO -> VisualStatus(VermelhoStatus, VermelhoStatusClaro, if (item.foraDaNota) "Fora da nota" else "Excesso +${Formatos.numero(item.conferido - item.previsto)}")
}

@Composable
fun Etiqueta(texto: String, cor: Color, modifier: Modifier = Modifier) {
    Text(
        texto,
        color = Color.White,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        modifier = modifier.background(cor, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/** "20 emb. × 20 = 400" ou "12". */
fun textoPrevisto(i: ItemConferencia): String =
    if (i.itensPorEmbalagem > 1.0) "${Formatos.numero(i.qtdEmbalagens)} emb. × ${Formatos.numero(i.itensPorEmbalagem)} = ${Formatos.numero(i.previsto)}"
    else Formatos.numero(i.previsto)

fun dinheiro(v: Double?): String {
    if (v == null) return "—"
    val t = Formatos.numero(v, 2)
    return "R$ " + when {
        !t.contains(',') -> "$t,00"
        t.substringAfter(',').length == 1 -> "${t}0"
        else -> t
    }
}
