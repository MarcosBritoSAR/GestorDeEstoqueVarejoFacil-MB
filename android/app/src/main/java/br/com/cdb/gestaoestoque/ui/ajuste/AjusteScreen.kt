package br.com.cdb.gestaoestoque.ui.ajuste

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import br.com.cdb.gestaoestoque.Dependencias
import br.com.cdb.gestaoestoque.data.AjusteRepository.Operacao
import br.com.cdb.gestaoestoque.data.Formatos
import br.com.cdb.gestaoestoque.ui.Aviso
import br.com.cdb.gestaoestoque.ui.BotaoGrande
import br.com.cdb.gestaoestoque.ui.CampoCodigo
import br.com.cdb.gestaoestoque.ui.LinhaInfo
import br.com.cdb.gestaoestoque.ui.Secao
import br.com.cdb.gestaoestoque.ui.TelaCarregando
import br.com.cdb.gestaoestoque.ui.TextoBotao
import androidx.compose.foundation.layout.heightIn
import br.com.cdb.gestaoestoque.ui.TipoAviso
import br.com.cdb.gestaoestoque.ui.Verde
import br.com.cdb.gestaoestoque.ui.Vermelho
import br.com.cdb.gestaoestoque.ui.coresBarraTopo

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AjusteScreen(
    dep: Dependencias,
    codigoLido: String?,
    onCodigoConsumido: () -> Unit,
    onCamera: () -> Unit,
    onVoltar: () -> Unit,
    onEntrar: () -> Unit,
) {
    val vm: AjusteViewModel = viewModel { AjusteViewModel(dep) }
    LaunchedEffect(codigoLido) {
        if (codigoLido != null) { vm.buscar(codigoLido); onCodigoConsumido() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = coresBarraTopo(),
                title = { Text("Ajuste de estoque", maxLines = 1) },
                navigationIcon = { IconButton(onClick = onVoltar) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Local: ${dep.sessao.localAjusteId} - ${vm.localNome ?: "…"}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            vm.erro?.let {
                Aviso(it, TipoAviso.ERRO)
                if (vm.sessaoExpirada) OutlinedButton(onClick = onEntrar, modifier = Modifier.fillMaxWidth()) { Text("Entrar novamente") }
            }
            when (val e = vm.etapa) {
                AjusteViewModel.Etapa.Codigo -> CampoCodigo(vm.codigo, { vm.codigo = it }, { vm.buscar() }, onCamera, focoAutomatico = true)
                AjusteViewModel.Etapa.Buscando -> TelaCarregando("Consultando o Varejo Fácil…", Modifier.height(200.dp))
                is AjusteViewModel.Etapa.Escolher -> Secao("Este código pertence a mais de um produto. Escolha:") {
                    e.produtos.forEach { p ->
                        Text("${p.id} - ${p.descricao}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.fillMaxWidth().clickable { vm.escolher(p) }.padding(vertical = 12.dp))
                        HorizontalDivider()
                    }
                    TextButton(onClick = { vm.novoProduto() }) { Text("Cancelar") }
                }
                is AjusteViewModel.Etapa.Produto -> FormularioAjuste(vm, e)
            }
        }
    }

    vm.confirmacao?.let { DialogoConfirmacao(vm, it, onEntrar) }
}

@Composable
private fun FormularioAjuste(vm: AjusteViewModel, e: AjusteViewModel.Etapa.Produto) {
    val p = e.produto
    Secao(p.descricao) {
        LinhaInfo("Código do produto", p.id.toString())
        p.codigoInterno?.let { LinhaInfo("Código interno", it) }
        LinhaInfo("Código de barras", p.codigoBarras ?: "—")
        if (p.fator != 1.0) Aviso("O código lido é de uma embalagem com ${Formatos.numero(p.fator)} unidades. Informe a quantidade em ${p.unidade ?: "unidades"}.", TipoAviso.ATENCAO, Modifier.padding(vertical = 6.dp))
        LinhaInfo("Estoque atual", "${Formatos.numero(e.saldo)} ${p.unidade.orEmpty()}", destaque = true)
        TextButton(onClick = { vm.atualizarSaldo() }) { Text("Atualizar estoque") }
    }
    OutlinedTextField(
        value = vm.quantidadeTexto,
        onValueChange = { vm.quantidadeTexto = it.filter { c -> c.isDigit() || c == ',' || c == '.' }.take(12) },
        label = { Text("Quantidade do ajuste") },
        singleLine = true,
        textStyle = MaterialTheme.typography.headlineSmall,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        BotaoOperacao("ENTRADA\n(+)", vm.operacao == Operacao.ENTRADA, Verde, Modifier.weight(1f)) { vm.operacao = Operacao.ENTRADA }
        BotaoOperacao("SAÍDA\n(−)", vm.operacao == Operacao.SAIDA, Vermelho, Modifier.weight(1f)) { vm.operacao = Operacao.SAIDA }
    }
    vm.saldoEstimado()?.let { est ->
        Secao(null) {
            LinhaInfo("Estoque estimado após o ajuste", "${Formatos.numero(est)} ${p.unidade.orEmpty()}", destaque = true, cor = if (est < 0) Vermelho else androidx.compose.ui.graphics.Color.Unspecified)
            if (est < 0) Text("Atenção: o estoque ficará negativo.", color = Vermelho)
        }
    }
    BotaoGrande("Revisar e confirmar", { vm.revisar() }, habilitado = vm.quantidade != null && vm.operacao != null, destaque = true)
    OutlinedButton(onClick = { vm.novoProduto() }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { TextoBotao("Outro produto") }
}

@Composable
private fun BotaoOperacao(texto: String, selecionado: Boolean, cor: androidx.compose.ui.graphics.Color, modifier: Modifier, onClick: () -> Unit) {
    if (selecionado) {
        Button(onClick = onClick, colors = ButtonDefaults.buttonColors(containerColor = cor), modifier = modifier.heightIn(min = 64.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
            TextoBotao(texto, negrito = true)
        }
    } else {
        OutlinedButton(onClick = onClick, modifier = modifier.heightIn(min = 64.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 6.dp)) { TextoBotao(texto, cor = cor) }
    }
}

@Composable
private fun DialogoConfirmacao(vm: AjusteViewModel, c: AjusteViewModel.Confirmacao, onEntrar: () -> Unit) {
    when (c) {
        AjusteViewModel.Confirmacao.Conferindo, AjusteViewModel.Confirmacao.Gravando -> AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            title = { Text(if (c is AjusteViewModel.Confirmacao.Gravando) "Gravando no Varejo Fácil…" else "Conferindo o estoque…") },
            text = { CircularProgressIndicator() },
        )
        is AjusteViewModel.Confirmacao.Pronta -> {
            val p = c.pedido
            AlertDialog(
                onDismissRequest = { vm.fecharConfirmacao() },
                title = { Text("Confirmar ajuste?") },
                text = {
                    Column {
                        if (c.saldoMudou) Aviso("O estoque mudou desde a consulta. Valores atualizados abaixo.", TipoAviso.ATENCAO, Modifier.padding(bottom = 8.dp))
                        Text("${p.produto.id} - ${p.produto.descricao}", fontWeight = FontWeight.Bold)
                        LinhaInfo("Operação", p.operacao.rotulo)
                        LinhaInfo("Quantidade", Formatos.numero(p.quantidade))
                        LinhaInfo("Estoque atual (conferido agora)", Formatos.numero(p.saldoAntes))
                        LinhaInfo("Estoque após o ajuste", Formatos.numero(p.saldoEstimado), destaque = true)
                    }
                },
                confirmButton = { Button(onClick = { vm.confirmar(p) }) { Text("Confirmar") } },
                dismissButton = { TextButton(onClick = { vm.fecharConfirmacao() }) { Text("Cancelar") } },
            )
        }
        is AjusteViewModel.Confirmacao.Sucesso -> AlertDialog(
            onDismissRequest = { vm.fecharConfirmacao() },
            title = { Text("Ajuste gravado", color = Verde) },
            text = {
                Column {
                    Text("${c.pedido.produto.id} - ${c.pedido.produto.descricao}", fontWeight = FontWeight.Bold)
                    LinhaInfo("Nº do ajuste", c.ajusteId?.toString() ?: "—")
                    LinhaInfo("Operação", "${c.pedido.operacao.rotulo} de ${Formatos.numero(c.pedido.quantidade)}")
                    LinhaInfo("Estoque atualizado", c.saldoDepois?.let { Formatos.numero(it) } ?: "não consultado", destaque = true)
                    if (c.jaExistia) Text("Este ajuste já tinha sido gravado na tentativa anterior; não foi lançado de novo.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { Button(onClick = { vm.fecharConfirmacao() }) { Text("Próximo produto") } },
        )
        is AjusteViewModel.Confirmacao.Falha -> AlertDialog(
            onDismissRequest = { vm.fecharConfirmacao() },
            title = { Text(if (c.incerta) "Não foi possível confirmar" else "Ajuste não gravado", color = Vermelho) },
            text = {
                Column {
                    Text(c.mensagem)
                    if (c.incerta) Text(
                        "\nO app vai conferir pelo identificador do ajuste antes de enviar de novo, então tentar novamente não duplica o lançamento.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {
                when {
                    vm.sessaoExpirada -> Button(onClick = { vm.fecharConfirmacao(); onEntrar() }) { Text("Entrar novamente") }
                    c.pedido != null && c.incerta -> Button(onClick = { vm.confirmar(c.pedido) }) { Text("Conferir e tentar de novo") }
                    else -> Button(onClick = { vm.fecharConfirmacao() }) { Text("Fechar") }
                }
            },
            dismissButton = { TextButton(onClick = { vm.fecharConfirmacao() }) { Text("Fechar") } },
        )
    }
}
