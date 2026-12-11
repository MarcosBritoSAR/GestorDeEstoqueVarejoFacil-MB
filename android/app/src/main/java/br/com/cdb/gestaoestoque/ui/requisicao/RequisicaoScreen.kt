package br.com.cdb.gestaoestoque.ui.requisicao

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import br.com.cdb.gestaoestoque.Dependencias
import br.com.cdb.gestaoestoque.data.Formatos
import br.com.cdb.gestaoestoque.data.ProdutoIdentificado
import br.com.cdb.gestaoestoque.ui.Aviso
import br.com.cdb.gestaoestoque.ui.BotaoGrande
import br.com.cdb.gestaoestoque.ui.CampoCodigo
import br.com.cdb.gestaoestoque.ui.Carga
import br.com.cdb.gestaoestoque.ui.LinhaInfo
import br.com.cdb.gestaoestoque.ui.Secao
import br.com.cdb.gestaoestoque.ui.Seletor
import br.com.cdb.gestaoestoque.ui.TelaCarregando
import br.com.cdb.gestaoestoque.ui.TelaErro
import br.com.cdb.gestaoestoque.ui.TipoAviso
import br.com.cdb.gestaoestoque.ui.Verde
import br.com.cdb.gestaoestoque.ui.Vermelho
import br.com.cdb.gestaoestoque.ui.coresBarraTopo

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RequisicaoScreen(
    dep: Dependencias,
    codigoLido: String?,
    onCodigoConsumido: () -> Unit,
    onCamera: () -> Unit,
    onVoltar: () -> Unit,
    onEntrar: () -> Unit,
) {
    val vm: RequisicaoViewModel = viewModel { RequisicaoViewModel(dep) }
    LaunchedEffect(codigoLido) {
        if (codigoLido != null) { vm.buscar(codigoLido); onCodigoConsumido() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = coresBarraTopo(),
                title = { Text("Avarias e Trocas", maxLines = 1) },
                navigationIcon = { IconButton(onClick = onVoltar) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") } },
            )
        },
    ) { padding ->
        when (val o = vm.opcoes) {
            Carga.Carregando -> TelaCarregando("Carregando destinos e motivos…", Modifier.padding(padding))
            is Carga.Erro -> TelaErro(o, { vm.carregarOpcoes() }, onEntrar, Modifier.padding(padding))
            is Carga.Pronto -> Column(
                Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Secao("Requisição de mercadoria") {
                    LinhaInfo("Loja", dep.sessao.lojaId.toString())
                    LinhaInfo("Modelo / tipo", "DIRETA / TRANSFERÊNCIA")
                    LinhaInfo("Origem", o.dado.origem)
                    Seletor("Destino", o.dado.destinos.map { it.id to "${it.id} - ${it.descricao}" }, vm.destino?.id) { id ->
                        vm.destino = o.dado.destinos.firstOrNull { it.id == id }; vm.alterouCabecalho()
                    }
                    Seletor("Motivo", o.dado.motivos.lista.map { it.id to (it.descricao ?: it.id.toString()) }, vm.motivo?.id) { id ->
                        vm.motivo = o.dado.motivos.lista.firstOrNull { it.id == id }; vm.alterouCabecalho()
                    }
                    if (!o.dado.motivos.doVarejo) Text(
                        "Os motivos do Varejo Fácil não puderam ser carregados; o motivo escolhido irá na observação.",
                        style = MaterialTheme.typography.bodySmall, color = Vermelho,
                    )
                    OutlinedTextField(
                        value = vm.observacao,
                        onValueChange = { vm.observacao = it.take(400); vm.alterouCabecalho() },
                        label = { Text("Observações") },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp).padding(top = 6.dp),
                    )
                }

                Secao("Adicionar produto") {
                    CampoCodigo(vm.codigo, { vm.codigo = it }, { vm.buscar() }, onCamera, habilitado = !vm.buscando)
                    if (vm.buscando) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.padding(end = 8.dp)); Text("Consultando…")
                    }
                }
                vm.erro?.let {
                    Aviso(it, TipoAviso.ERRO)
                    if (vm.sessaoExpirada) OutlinedButton(onClick = onEntrar, modifier = Modifier.fillMaxWidth()) { Text("Entrar novamente") }
                }

                Secao("Itens (${vm.itens.size})") {
                    if (vm.itens.isEmpty()) Text("Nenhum produto adicionado.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    vm.itens.forEachIndexed { i, item ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).clickable { vm.editar(i) }) {
                                Text("${item.produto.id} - ${item.produto.descricao}", fontWeight = FontWeight.SemiBold)
                                Text("Qtd: ${Formatos.numero(item.quantidade)} ${item.produto.unidade.orEmpty()}  (toque para alterar)", style = MaterialTheme.typography.bodyMedium)
                            }
                            TextButton(onClick = { vm.remover(i) }) { Text("Remover", color = Vermelho) }
                        }
                        HorizontalDivider()
                    }
                }
                BotaoGrande("Revisar e enviar", { vm.revisar() }, habilitado = vm.itens.isNotEmpty(), destaque = true)
            }
        }
    }

    vm.adicionando?.let { (p, indice) ->
        DialogoQuantidade(p, indice?.let { vm.itens[it].quantidade }, onConfirmar = { vm.confirmarQuantidade(it) }, onCancelar = { vm.cancelarQuantidade() })
    }
    if (vm.escolher.isNotEmpty()) AlertDialog(
        onDismissRequest = { vm.cancelarEscolha() },
        title = { Text("Escolha o produto") },
        text = {
            Column {
                vm.escolher.forEach { p ->
                    Text("${p.id} - ${p.descricao}", modifier = Modifier.fillMaxWidth().clickable { vm.escolherProduto(p) }.padding(vertical = 12.dp))
                    HorizontalDivider()
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.cancelarEscolha() }) { Text("Cancelar") } },
    )
    vm.envio?.let { DialogoEnvio(vm, it, onEntrar) }
}

@Composable
private fun DialogoQuantidade(p: ProdutoIdentificado, atual: Double?, onConfirmar: (Double) -> Unit, onCancelar: () -> Unit) {
    var texto by remember { mutableStateOf(Formatos.numero(atual ?: p.fator)) }
    val q = Formatos.lerQuantidade(texto)?.takeIf { it > 0 }
    AlertDialog(
        onDismissRequest = onCancelar,
        title = { Text(p.descricao) },
        text = {
            Column {
                Text("Código ${p.id}${p.codigoBarras?.let { " • $it" } ?: ""}")
                if (p.fator != 1.0) Text("Código de embalagem com ${Formatos.numero(p.fator)} unidades.", color = Vermelho, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = texto,
                    onValueChange = { texto = it.filter { c -> c.isDigit() || c == ',' || c == '.' }.take(12) },
                    label = { Text("Quantidade (${p.unidade ?: "unidades"})") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.headlineSmall,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        },
        confirmButton = { Button(onClick = { q?.let(onConfirmar) }, enabled = q != null) { Text(if (atual == null) "Adicionar" else "Alterar") } },
        dismissButton = { TextButton(onClick = onCancelar) { Text("Cancelar") } },
    )
}

@Composable
private fun DialogoEnvio(vm: RequisicaoViewModel, e: RequisicaoViewModel.Envio, onEntrar: () -> Unit) {
    when (e) {
        is RequisicaoViewModel.Envio.Resumo -> {
            val p = e.pedido
            AlertDialog(
                onDismissRequest = { vm.fecharEnvio() },
                title = { Text("Enviar requisição?") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        LinhaInfo("Destino", "${p.destino.id} - ${p.destino.descricao}")
                        LinhaInfo("Motivo", p.motivoTexto)
                        if (p.observacao.isNotBlank()) Text("Obs.: ${p.observacao}", style = MaterialTheme.typography.bodyMedium)
                        HorizontalDivider(Modifier.padding(vertical = 6.dp))
                        p.itens.forEach { Text("• ${it.produto.id} ${it.produto.descricao}: ${Formatos.numero(it.quantidade)}", style = MaterialTheme.typography.bodyMedium) }
                        LinhaInfo("Total de itens", p.itens.size.toString(), destaque = true)
                    }
                },
                confirmButton = { Button(onClick = { vm.enviar(p) }) { Text("Enviar") } },
                dismissButton = { TextButton(onClick = { vm.fecharEnvio() }) { Text("Voltar") } },
            )
        }
        RequisicaoViewModel.Envio.Enviando -> AlertDialog(onDismissRequest = {}, confirmButton = {}, title = { Text("Enviando ao Varejo Fácil…") }, text = { CircularProgressIndicator() })
        is RequisicaoViewModel.Envio.Sucesso -> AlertDialog(
            onDismissRequest = { vm.fecharEnvio() },
            title = { Text("Requisição gravada", color = Verde) },
            text = {
                Column {
                    LinhaInfo("Nº da requisição", e.id?.toString() ?: "confira no Varejo Fácil", destaque = true)
                    e.status?.let { LinhaInfo("Situação", it) }
                    LinhaInfo("Destino", "${e.pedido.destino.descricao}")
                    LinhaInfo("Itens", e.pedido.itens.size.toString())
                    if (e.jaExistia) Text("Ela já tinha sido gravada na tentativa anterior; não foi enviada de novo.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { Button(onClick = { vm.fecharEnvio() }) { Text("Nova requisição") } },
        )
        is RequisicaoViewModel.Envio.Falha -> AlertDialog(
            onDismissRequest = { vm.fecharEnvio() },
            title = { Text(if (e.incerta) "Não foi possível confirmar" else "Requisição não gravada", color = Vermelho) },
            text = {
                Column {
                    Text(e.mensagem)
                    if (e.incerta) Text("\nAo tentar de novo, o app confere antes se ela já foi gravada (não duplica).", style = MaterialTheme.typography.bodySmall)
                    e.diagnostico?.let { d ->
                        val area = androidx.compose.ui.platform.LocalClipboardManager.current
                        Text("\nDetalhes técnicos (para o suporte):", style = MaterialTheme.typography.labelLarge)
                        androidx.compose.foundation.text.selection.SelectionContainer {
                            Text(d, style = MaterialTheme.typography.bodySmall, modifier = Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()))
                        }
                        TextButton(onClick = { area.setText(androidx.compose.ui.text.AnnotatedString(d)) }) { Text("Copiar detalhes") }
                    }
                }
            },
            confirmButton = {
                when {
                    vm.sessaoExpirada -> Button(onClick = { vm.fecharEnvio(); onEntrar() }) { Text("Entrar novamente") }
                    else -> Button(onClick = { vm.enviar(e.pedido) }) { Text("Tentar de novo") }
                }
            },
            dismissButton = { TextButton(onClick = { vm.fecharEnvio() }) { Text("Fechar") } },
        )
    }
}
