package br.com.cdb.gestaoestoque.ui.recebimento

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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import br.com.cdb.gestaoestoque.Dependencias
import br.com.cdb.gestaoestoque.data.Formatos
import br.com.cdb.gestaoestoque.inventario.ServidorException
import br.com.cdb.gestaoestoque.recebimento.NotaFiscalVf
import br.com.cdb.gestaoestoque.recebimento.RegrasRecebimento
import br.com.cdb.gestaoestoque.recebimento.SituacaoNota
import br.com.cdb.gestaoestoque.recebimento.Trava
import br.com.cdb.gestaoestoque.ui.Aviso
import br.com.cdb.gestaoestoque.ui.BotaoGrande
import br.com.cdb.gestaoestoque.ui.Carga
import br.com.cdb.gestaoestoque.ui.LinhaInfo
import br.com.cdb.gestaoestoque.ui.Secao
import br.com.cdb.gestaoestoque.ui.TelaCarregando
import br.com.cdb.gestaoestoque.ui.TelaErro
import br.com.cdb.gestaoestoque.ui.TipoAviso
import br.com.cdb.gestaoestoque.ui.carregar
import br.com.cdb.gestaoestoque.ui.coresBarraTopo
import br.com.cdb.gestaoestoque.ui.mensagemUsuario
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Detalhes da nota fiscal (lidos do Varejo Fácil) e botão INICIAR CONFERÊNCIA. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotaScreen(
    dep: Dependencias,
    notaId: Long,
    onConferencia: (Long) -> Unit,
    onRelatorio: (Long) -> Unit,
    onVoltar: () -> Unit,
    onEntrar: () -> Unit,
) {
    val escopo = rememberCoroutineScope()
    var tentativa by remember { mutableStateOf(0) }
    var carga by remember { mutableStateOf<Carga<NotaFiscalVf>>(Carga.Carregando) }
    var situacao by remember { mutableStateOf<SituacaoNota?>(null) }
    var iniciando by remember { mutableStateOf(false) }
    var erro by remember { mutableStateOf<String?>(null) }
    var travada by remember { mutableStateOf<Trava?>(null) }

    LaunchedEffect(tentativa) {
        carga = Carga.Carregando
        carga = carregar { dep.notas.nota(notaId) }
        situacao = runCatching { dep.recebimento.situacao(listOf(notaId))[notaId] }.getOrNull()
    }

    fun iniciar(nota: NotaFiscalVf, assumir: Boolean) {
        iniciando = true
        erro = null
        escopo.launch {
            try {
                val d = dep.recebimento.iniciar(nota, assumir)
                onConferencia(d.conferencia.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ServidorException) {
                val det = dep.recebimento.erroDe(e)
                when (e.codigo) {
                    "TRAVADA" -> travada = det?.trava ?: Trava(usuario = "outra pessoa")
                    "FINALIZADA" -> det?.conferenciaId?.let(onRelatorio) ?: run { erro = e.message }
                    else -> erro = e.message
                }
            } catch (e: Exception) {
                erro = e.mensagemUsuario()
            } finally {
                iniciando = false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = coresBarraTopo(),
                title = { Text("Nota fiscal") },
                navigationIcon = { IconButton(onClick = onVoltar) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") } },
            )
        },
    ) { padding ->
        when (val c = carga) {
            is Carga.Carregando -> TelaCarregando("Lendo a nota no Varejo Fácil…", Modifier.padding(padding))
            is Carga.Erro -> TelaErro(c, { tentativa++ }, onEntrar, Modifier.padding(padding))
            is Carga.Pronto -> {
                val n = c.dado
                LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        Secao("NF ${n.numeroNota ?: "—"}${n.serie?.let { " / série $it" } ?: ""}") {
                            Text(n.descricaoDaPessoa ?: "—", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            LinhaInfo("CNPJ", RegrasRecebimento.cnpj(n.documentoDaPessoa))
                            LinhaInfo("Emissão", Formatos.data(n.dataEmissao))
                            LinhaInfo("Entrada no VF", n.dataOperacao?.let { Formatos.data(it) } ?: "ainda não lançada")
                            LinhaInfo("Situação no VF", RegrasRecebimento.descricaoSituacao(n.situacao))
                            LinhaInfo("Valor", dinheiro(n.valorDoDocumento ?: n.valorTotalDosItens))
                            LinhaInfo("Itens", n.itens.size.toString())
                            Text("Chave: ${RegrasRecebimento.chave(n.chaveDaNfe)}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    item {
                        if (RegrasRecebimento.jaLancadaNoErp(n.situacao)) {
                            Aviso("Esta nota já foi lançada no Varejo Fácil (o estoque já entrou pelo ERP). A conferência registra o que chegou, mas não altera nada no Varejo Fácil.", TipoAviso.INFO)
                        } else {
                            Aviso("A conferência é separada do lançamento: ela NÃO dá entrada no estoque nem lança a nota no Varejo Fácil.", TipoAviso.INFO)
                        }
                    }
                    val semCadastro = n.itens.count { it.produtoId == null }
                    if (semCadastro > 0) item {
                        Aviso("$semCadastro item(ns) ainda não cadastrado(s) no Varejo Fácil: a API não informa descrição nem código de barras deles. Na conferência, use \"Importar XML da NF-e\" para ver a descrição e o EAN do fornecedor, ou confira tocando no item.", TipoAviso.ATENCAO)
                    }
                    item {
                        situacao?.let { s ->
                            when {
                                s.status == "FINALIZADA" -> Aviso("Já conferida por ${s.finalizadaPor} em ${Formatos.dataHora(s.finalizadaEm)}${if (s.comDivergencia == true) " — COM DIVERGÊNCIA" else " — confere"}.", if (s.comDivergencia == true) TipoAviso.ERRO else TipoAviso.SUCESSO)
                                s.trava != null -> Aviso("Em conferência por ${s.trava.usuario} (${s.trava.dispositivo ?: "outro celular"}). ${s.itensIniciados} de ${s.itens} itens com quantidade.", TipoAviso.ATENCAO)
                                else -> Aviso("Conferência iniciada (${s.itensIniciados} de ${s.itens} itens com quantidade). Toque em CONTINUAR.", TipoAviso.ATENCAO)
                            }
                        }
                        erro?.let { Aviso(it, TipoAviso.ERRO) }
                    }
                    item {
                        when {
                            situacao?.status == "FINALIZADA" -> BotaoGrande("VER CONFERÊNCIA E RELATÓRIO", { onRelatorio(situacao!!.conferenciaId) })
                            n.itens.isEmpty() -> Aviso("A nota não tem itens para conferir.", TipoAviso.ERRO)
                            else -> BotaoGrande(
                                if (situacao != null) "CONTINUAR CONFERÊNCIA" else "INICIAR CONFERÊNCIA",
                                { iniciar(n, false) }, destaque = true, carregando = iniciando,
                            )
                        }
                    }
                    item { Text("Itens da nota (quantidade em unidades)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold) }
                    items(n.itens, key = { "${it.sequencial}-${it.id}" }) { i ->
                        val porEmb = i.quantidadeDeItensNaUnidade?.takeIf { it > 0 } ?: 1.0
                        val prev = (i.quantidade ?: 0.0) * porEmb
                        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${i.sequencial ?: ""}. " + (i.produtoDescricao ?: "Não cadastrado no VF${i.ncm?.let { " (NCM $it)" } ?: ""}"),
                                    Modifier.weight(1f), fontWeight = FontWeight.SemiBold,
                                    color = if (i.produtoId == null) Laranja else MaterialTheme.colorScheme.onSurface,
                                )
                                Text(Formatos.numero(prev), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            }
                            Text(
                                (i.produtoId?.let { "Cód. $it • " } ?: "") +
                                    (if (porEmb > 1) "${Formatos.numero(i.quantidade)} ${i.unidadeDeMedida ?: "emb."} × ${Formatos.numero(porEmb)}" else "${Formatos.numero(i.quantidade)} ${i.unidadeDeMedida ?: ""}"),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    travada?.let { t ->
        val nota = (carga as? Carga.Pronto)?.dado
        AlertDialog(
            onDismissRequest = { travada = null },
            title = { Text("Nota em conferência") },
            text = {
                Text(
                    "${t.usuario ?: "Outra pessoa"} está conferindo esta nota (${t.dispositivo ?: "outro celular"}).\n\n" +
                        "Para evitar conferência em dobro, só uma pessoa confere por vez. Se ela parou ou o celular ficou sem bateria, você pode ASSUMIR: " +
                        "o que ela já confirmou continua valendo e fica registrado no histórico.",
                )
            },
            confirmButton = { Button(onClick = { travada = null; nota?.let { iniciar(it, true) } }) { Text("Assumir conferência") } },
            dismissButton = { TextButton(onClick = { travada = null }) { Text("Voltar") } },
        )
    }
}
