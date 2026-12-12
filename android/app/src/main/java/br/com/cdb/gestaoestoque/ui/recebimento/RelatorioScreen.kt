package br.com.cdb.gestaoestoque.ui.recebimento

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import br.com.cdb.gestaoestoque.Dependencias
import br.com.cdb.gestaoestoque.data.Formatos
import br.com.cdb.gestaoestoque.recebimento.DetalheConferencia
import br.com.cdb.gestaoestoque.recebimento.Finalizacao
import br.com.cdb.gestaoestoque.recebimento.RegrasRecebimento
import br.com.cdb.gestaoestoque.recebimento.RelatorioPdf
import br.com.cdb.gestaoestoque.recebimento.StatusItem
import br.com.cdb.gestaoestoque.ui.Aviso
import br.com.cdb.gestaoestoque.ui.BotaoGrande
import br.com.cdb.gestaoestoque.ui.LinhaInfo
import br.com.cdb.gestaoestoque.ui.Secao
import br.com.cdb.gestaoestoque.ui.TelaCarregando
import br.com.cdb.gestaoestoque.ui.TelaMensagem
import br.com.cdb.gestaoestoque.ui.TipoAviso
import br.com.cdb.gestaoestoque.ui.coresBarraTopo
import br.com.cdb.gestaoestoque.ui.mensagemUsuario
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Conferência finalizada (histórico): itens e divergências, PDF para compartilhar (regerado a
 * qualquer momento a partir da fotografia imutável do servidor) e reabertura com motivo.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RelatorioScreen(dep: Dependencias, conferenciaId: Long, onContinuar: () -> Unit, onVoltar: () -> Unit) {
    val escopo = rememberCoroutineScope()
    val contexto = LocalContext.current
    var detalhe by remember { mutableStateOf<DetalheConferencia?>(null) }
    var numero by remember { mutableStateOf<Int?>(null) }
    var fin by remember { mutableStateOf<Finalizacao?>(null) }
    var erro by remember { mutableStateOf<String?>(null) }
    var tentativa by remember { mutableStateOf(0) }
    var gerando by remember { mutableStateOf(false) }
    var aviso by remember { mutableStateOf<Pair<String, TipoAviso>?>(null) }
    var reabrir by remember { mutableStateOf(false) }

    LaunchedEffect(tentativa, numero) {
        erro = null
        try {
            if (detalhe == null || numero == null) detalhe = dep.recebimento.detalheServidor(conferenciaId)
            val d = detalhe!!
            if (d.finalizacoes.isEmpty()) { fin = null; return@LaunchedEffect }
            fin = dep.recebimento.finalizacao(conferenciaId, numero ?: d.finalizacoes.last().numero)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            erro = e.mensagemUsuario()
        }
    }

    fun compartilhar(f: Finalizacao) {
        gerando = true
        escopo.launch {
            try {
                val arquivo = withContext(Dispatchers.IO) { RelatorioPdf.gerar(contexto, f, dep.sessao.usuarioNome) }
                RelatorioPdf.compartilhar(contexto, arquivo, f)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                aviso = "Não foi possível gerar o PDF: ${e.message ?: e.javaClass.simpleName}" to TipoAviso.ERRO
            } finally {
                gerando = false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = coresBarraTopo(),
                title = { Text("Conferência ${detalhe?.conferencia?.numeroNota?.let { "NF $it" } ?: ""}") },
                navigationIcon = { IconButton(onClick = onVoltar) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") } },
            )
        },
    ) { padding ->
        val d = detalhe
        val f = fin
        when {
            erro != null && d == null -> TelaMensagem("Não foi possível carregar", erro!!, Modifier.padding(padding), acaoPrincipal = "Tentar novamente" to { tentativa++ })
            d == null -> TelaCarregando("Carregando a conferência…", Modifier.padding(padding))
            d.finalizacoes.isEmpty() -> TelaMensagem("Conferência em andamento", "Esta nota ainda não teve a conferência finalizada.", Modifier.padding(padding), acaoPrincipal = "Continuar conferência" to onContinuar)
            f == null -> TelaCarregando("Carregando o relatório…", Modifier.padding(padding))
            else -> LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!d.conferencia.finalizada) item {
                    Aviso("Esta conferência foi REABERTA e está em andamento. Abaixo, a última finalização.", TipoAviso.ATENCAO)
                    OutlinedButton(onClick = onContinuar, modifier = Modifier.fillMaxWidth()) { Text("Continuar conferência") }
                }
                if (d.finalizacoes.size > 1) item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(d.finalizacoes, key = { it.numero }) { x ->
                            FilterChip(x.numero == f.numero, { numero = x.numero; fin = null }, label = { Text("Finalização ${x.numero} • ${Formatos.dataHora(x.finalizadaEm)}") })
                        }
                    }
                }
                item {
                    Secao("NF ${f.conferencia.numeroNota}${f.conferencia.serie?.let { " / $it" } ?: ""}") {
                        Text(f.conferencia.fornecedor ?: "—", fontWeight = FontWeight.Bold)
                        LinhaInfo("CNPJ", RegrasRecebimento.cnpj(f.conferencia.cnpj))
                        LinhaInfo("Emissão", Formatos.data(f.conferencia.dataEmissao))
                        LinhaInfo("Finalizada por", f.finalizadaPor ?: "—")
                        LinhaInfo("Em", Formatos.dataHora(f.finalizadaEm))
                        if (f.participantes.isNotEmpty()) LinhaInfo("Participantes", f.participantes.joinToString(", "))
                        f.observacao?.takeIf { it.isNotBlank() }?.let { Text("Observação: $it", style = MaterialTheme.typography.bodyMedium) }
                    }
                }
                item { Faixa(f.resumo) }
                item {
                    Secao("Resumo") {
                        LinhaInfo("Itens", "${f.resumo.itens}")
                        LinhaInfo("Conferem", "${f.resumo.ok}", cor = VerdeStatus)
                        LinhaInfo("Com falta", "${f.resumo.itensComFalta}", cor = if (f.resumo.itensComFalta > 0) VermelhoStatus else VerdeStatus)
                        LinhaInfo("Com excesso", "${f.resumo.itensComExcesso}", cor = if (f.resumo.itensComExcesso > 0) VermelhoStatus else VerdeStatus)
                        LinhaInfo("Total faltante", Formatos.numero(f.resumo.faltante))
                        LinhaInfo("Total excedente", Formatos.numero(f.resumo.excedente))
                        if (f.resumo.valorFaltante > 0) LinhaInfo("Valor estimado faltante", dinheiro(f.resumo.valorFaltante))
                    }
                }
                item {
                    BotaoGrande("COMPARTILHAR RELATÓRIO (PDF)", { compartilhar(f) }, destaque = true, carregando = gerando)
                    aviso?.let { (t, tipo) -> Aviso(t, tipo, Modifier.padding(top = 6.dp)) }
                }
                item { Text("Itens (divergências primeiro)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold) }
                val ordem = mapOf(StatusItem.EXCESSO to 0, StatusItem.PARCIAL to 1, StatusItem.PENDENTE to 2, StatusItem.OK to 3)
                items(f.itens.sortedWith(compareBy({ ordem[RegrasRecebimento.status(it)] }, { it.sequencial })), key = { it.sequencial }) { i ->
                    val vs = visual(i, finalizada = true)
                    Row(Modifier.fillMaxWidth().background(vs.fundo.copy(alpha = 0.5f)).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(i.nome, fontWeight = FontWeight.SemiBold)
                            Text("Previsto ${textoPrevisto(i)} • conferido ${Formatos.numero(i.conferido)}", style = MaterialTheme.typography.bodySmall)
                        }
                        Etiqueta(vs.rotulo, vs.cor)
                    }
                    HorizontalDivider()
                }
                if (d.conferencia.finalizada) item {
                    OutlinedButton(onClick = { reabrir = true }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) { Text("Reabrir conferência…") }
                }
            }
        }
    }

    if (reabrir) {
        var motivo by remember { mutableStateOf("") }
        var enviando by remember { mutableStateOf(false) }
        var erroReabrir by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { reabrir = false },
            title = { Text("Reabrir conferência") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("A finalização atual fica guardada no histórico (o relatório dela continua disponível). Só um administrador ou quem finalizou pode reabrir.")
                    OutlinedTextField(motivo, { motivo = it.take(500) }, label = { Text("Motivo (obrigatório)") }, modifier = Modifier.fillMaxWidth())
                    erroReabrir?.let { Text(it, color = VermelhoStatus) }
                }
            },
            confirmButton = {
                Button(enabled = motivo.trim().length >= 5 && !enviando, onClick = {
                    enviando = true
                    escopo.launch {
                        try {
                            dep.recebimento.reabrir(conferenciaId, motivo)
                            reabrir = false
                            onContinuar()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            erroReabrir = e.mensagemUsuario()
                        } finally {
                            enviando = false
                        }
                    }
                }) { Text("Reabrir") }
            },
            dismissButton = { TextButton(onClick = { reabrir = false }) { Text("Cancelar") } },
        )
    }
}
