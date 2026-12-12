package br.com.cdb.gestaoestoque.ui.recebimento

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import br.com.cdb.gestaoestoque.Dependencias
import br.com.cdb.gestaoestoque.data.Formatos
import br.com.cdb.gestaoestoque.inventario.ServidorException
import br.com.cdb.gestaoestoque.recebimento.DetalheConferencia
import br.com.cdb.gestaoestoque.recebimento.ResumoConferencia
import br.com.cdb.gestaoestoque.recebimento.StatusItem
import br.com.cdb.gestaoestoque.recebimento.RegrasRecebimento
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
import kotlinx.coroutines.launch

/**
 * Resumo antes de finalizar. Envia antes tudo o que está no celular e usa os totais do servidor
 * (inclusive do que outros celulares confirmaram). Com divergência, avisa claramente e só
 * finaliza depois da confirmação do usuário.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResumoScreen(dep: Dependencias, conferenciaId: Long, onFinalizada: () -> Unit, onVoltar: () -> Unit) {
    val escopo = rememberCoroutineScope()
    var tentativa by remember { mutableStateOf(0) }
    var detalhe by remember { mutableStateOf<DetalheConferencia?>(null) }
    var erro by remember { mutableStateOf<String?>(null) }
    var naoEnviados by remember { mutableStateOf(0) }
    var observacao by rememberSaveable { mutableStateOf("") }
    var finalizando by remember { mutableStateOf(false) }
    var confirmarDivergencia by remember { mutableStateOf<ResumoConferencia?>(null) }
    var aviso by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(tentativa) {
        erro = null
        detalhe = null
        try {
            naoEnviados = dep.recebimento.sincronizar()
            detalhe = if (naoEnviados == 0) dep.recebimento.atualizar(conferenciaId) else dep.recebimento.visao(conferenciaId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            naoEnviados = dep.recebimento.pendentes(conferenciaId)
            detalhe = dep.recebimento.visao(conferenciaId)
            erro = "Sem conexão com o servidor central: ${e.mensagemUsuario()}"
        }
    }

    fun finalizar(confirmar: Boolean) {
        val d = detalhe ?: return
        finalizando = true
        aviso = null
        escopo.launch {
            try {
                dep.recebimento.finalizar(conferenciaId, d.conferencia.versao, observacao, confirmar)
                onFinalizada()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ServidorException) {
                val det = dep.recebimento.erroDe(e)
                when (e.codigo) {
                    "DIVERGENCIAS" -> confirmarDivergencia = det?.resumo ?: d.resumo
                    "VERSAO" -> { aviso = e.message; tentativa++ }
                    else -> aviso = e.message
                }
            } catch (e: Exception) {
                aviso = e.mensagemUsuario()
            } finally {
                finalizando = false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = coresBarraTopo(),
                title = { Text("Resumo da conferência") },
                navigationIcon = { IconButton(onClick = onVoltar) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") } },
            )
        },
    ) { padding ->
        val d = detalhe
        if (d == null && erro == null) {
            TelaCarregando("Enviando as quantidades e calculando o resumo…", Modifier.padding(padding))
            return@Scaffold
        }
        if (d == null) {
            TelaMensagem("Resumo indisponível", erro ?: "", Modifier.padding(padding), acaoPrincipal = "Tentar novamente" to { tentativa++ })
            return@Scaffold
        }
        val r = d.resumo
        val divergentes = d.itens.filter { RegrasRecebimento.status(it) != StatusItem.OK }
            .sortedWith(compareBy({ if (RegrasRecebimento.status(it) == StatusItem.EXCESSO) 0 else 1 }, { it.sequencial }))
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text("NF ${d.conferencia.numeroNota} • ${d.conferencia.fornecedor ?: ""}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Responsável: ${dep.sessao.usuarioNome ?: "—"}" + (if (d.participantes.isNotEmpty()) " • participaram: ${d.participantes.joinToString(", ")}" else ""), style = MaterialTheme.typography.bodySmall)
            }
            item {
                Faixa(r)
            }
            item {
                Secao("Resumo") {
                    LinhaInfo("Itens da nota", "${r.itens - r.foraDaNota}")
                    LinhaInfo("Conferem", "${r.ok}", cor = VerdeStatus)
                    LinhaInfo("Pendentes / com falta", "${r.pendentes + r.parciais}", cor = if (r.pendentes + r.parciais > 0) VermelhoStatus else VerdeStatus)
                    LinhaInfo("Com excesso", "${r.excesso}", cor = if (r.excesso > 0) VermelhoStatus else VerdeStatus)
                    if (r.foraDaNota > 0) LinhaInfo("Produtos fora da nota", "${r.foraDaNota}", cor = VermelhoStatus)
                    LinhaInfo("Unidades previstas", Formatos.numero(r.unidadesPrevistas))
                    LinhaInfo("Unidades conferidas", Formatos.numero(r.unidadesConferidas))
                    LinhaInfo("Total faltante", Formatos.numero(r.faltante), destaque = r.faltante > 0, cor = if (r.faltante > 0) VermelhoStatus else Color.Unspecified)
                    LinhaInfo("Total excedente", Formatos.numero(r.excedente), destaque = r.excedente > 0, cor = if (r.excedente > 0) VermelhoStatus else Color.Unspecified)
                    if (r.valorFaltante > 0) LinhaInfo("Valor estimado faltante", dinheiro(r.valorFaltante))
                    if (r.valorExcedente > 0) LinhaInfo("Valor estimado excedente", dinheiro(r.valorExcedente))
                }
            }
            if (naoEnviados > 0) item {
                Aviso("$naoEnviados quantidade(s) ainda não chegaram ao servidor (sem conexão). Para finalizar, conecte-se ao Wi-Fi da loja e toque em Tentar de novo.", TipoAviso.ERRO)
            }
            erro?.let { item { Aviso(it, TipoAviso.ERRO) } }
            aviso?.let { item { Aviso(it, TipoAviso.ATENCAO) } }
            if (divergentes.isNotEmpty()) {
                item { Text("Itens com divergência", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold) }
                items(divergentes, key = { it.sequencial }) { i ->
                    val vs = visual(i, finalizada = true)
                    Row(Modifier.fillMaxWidth().background(vs.fundo).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(i.nome, fontWeight = FontWeight.SemiBold)
                            Text("Previsto ${Formatos.numero(i.previsto)} • conferido ${Formatos.numero(i.conferido)}", style = MaterialTheme.typography.bodySmall)
                        }
                        Etiqueta(vs.rotulo, vs.cor)
                    }
                    HorizontalDivider()
                }
            }
            item {
                OutlinedTextField(
                    value = observacao, onValueChange = { observacao = it.take(1000) },
                    label = { Text("Observação (opcional): avarias, falta, combinado com o entregador…") },
                    modifier = Modifier.fillMaxWidth(), minLines = 2,
                )
            }
            item {
                if (naoEnviados > 0 || erro != null) {
                    BotaoGrande("TENTAR DE NOVO", { tentativa++ })
                } else {
                    BotaoGrande("FINALIZAR CONFERÊNCIA", { if (r.confere) finalizar(false) else confirmarDivergencia = r }, destaque = true, carregando = finalizando)
                }
                Text(
                    "Depois de finalizada, a conferência não pode ser alterada (só reaberta por um administrador ou por quem finalizou, informando o motivo). Ela não lança a nota nem movimenta estoque no Varejo Fácil.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }

    confirmarDivergencia?.let { r ->
        AlertDialog(
            onDismissRequest = { confirmarDivergencia = null },
            title = { Text("Finalizar COM DIVERGÊNCIA?", color = VermelhoStatus, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "A mercadoria recebida NÃO confere com a nota:\n\n" +
                        (if (r.itensComFalta > 0) "• ${r.itensComFalta} item(ns) com FALTA (total faltante: ${Formatos.numero(r.faltante)} un.)\n" else "") +
                        (if (r.itensComExcesso > 0) "• ${r.itensComExcesso} item(ns) com EXCESSO (total excedente: ${Formatos.numero(r.excedente)} un.)\n" else "") +
                        (if (r.pendentes > 0) "• ${r.pendentes} item(ns) sem nenhuma quantidade conferida\n" else "") +
                        "\nO relatório sairá marcado como COM DIVERGÊNCIA. Confirma a finalização?",
                )
            },
            confirmButton = {
                Button(onClick = { confirmarDivergencia = null; finalizar(true) }, colors = ButtonDefaults.buttonColors(containerColor = VermelhoStatus)) { Text("Finalizar com divergência") }
            },
            dismissButton = { TextButton(onClick = { confirmarDivergencia = null }) { Text("Voltar e conferir") } },
        )
    }
}

@Composable
fun Faixa(r: ResumoConferencia) {
    val (cor, texto) = when {
        r.confere -> VerdeStatus to "CONFERE: todos os itens batem com a nota"
        else -> VermelhoStatus to "DIVERGÊNCIA em ${r.divergencias} item(ns): falta ${Formatos.numero(r.faltante)} • excesso ${Formatos.numero(r.excedente)}"
    }
    Text(texto, color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth().background(cor).padding(12.dp))
}
