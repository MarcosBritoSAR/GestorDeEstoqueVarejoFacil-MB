package br.com.cdb.gestaoestoque.ui.inventario

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import br.com.cdb.gestaoestoque.Dependencias
import br.com.cdb.gestaoestoque.data.Formatos
import br.com.cdb.gestaoestoque.data.ProdutoIdentificado
import br.com.cdb.gestaoestoque.inventario.Coletor
import br.com.cdb.gestaoestoque.inventario.FilaLocal
import br.com.cdb.gestaoestoque.ui.Aviso
import br.com.cdb.gestaoestoque.ui.AmareloSuave
import br.com.cdb.gestaoestoque.ui.CampoCodigo
import br.com.cdb.gestaoestoque.ui.TipoAviso
import br.com.cdb.gestaoestoque.ui.Verde
import br.com.cdb.gestaoestoque.ui.VerdeClaro
import br.com.cdb.gestaoestoque.ui.Vermelho
import br.com.cdb.gestaoestoque.ui.VermelhoClaro
import br.com.cdb.gestaoestoque.ui.coresBarraTopo
import br.com.cdb.gestaoestoque.ui.coresBotaoDestaque
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Coletor: lê o código, informa a quantidade e grava na fila do celular. O envio ao servidor é
 * automático (somatório no servidor: 10 + 5 + 20 = 35). Funciona sem conexão.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ColetorScreen(
    dep: Dependencias,
    inventarioId: Long,
    codigoLido: String?,
    onCodigoConsumido: () -> Unit,
    onCamera: () -> Unit,
    onVoltar: () -> Unit,
) {
    val escopo = rememberCoroutineScope()
    val estado by dep.coletor.estado.collectAsState()
    var codigo by rememberSaveable { mutableStateOf("") }
    var identificando by remember { mutableStateOf(false) }
    var produto by remember { mutableStateOf<Pair<String, ProdutoIdentificado?>?>(null) } // código + produto (null = sem conexão)
    var varios by remember { mutableStateOf<Pair<String, List<ProdutoIdentificado>>?>(null) }
    var semConexao by remember { mutableStateOf<String?>(null) }
    var aviso by remember { mutableStateOf<Pair<String, TipoAviso>?>(null) }
    var cameraContinua by rememberSaveable { mutableStateOf(false) }
    var recentes by remember { mutableStateOf<List<FilaLocal.Registro>>(emptyList()) }
    var resumo by remember { mutableStateOf<FilaLocal.Contagem?>(null) }
    var desfazer by remember { mutableStateOf<FilaLocal.Registro?>(null) }
    var focoCodigo by remember { mutableStateOf(0) }

    LaunchedEffect(estado.versao) {
        withContext(Dispatchers.IO) {
            recentes = runCatching { dep.fila.recentes(inventarioId, 300) }.getOrDefault(emptyList())
            resumo = runCatching { dep.fila.contagem(inventarioId) }.getOrNull()
        }
    }

    fun identificar(c: String) {
        val cod = c.trim()
        if (cod.isEmpty() || identificando) return
        codigo = cod
        aviso = null
        identificando = true
        escopo.launch {
            when (val r = dep.coletor.identificar(cod)) {
                is Coletor.Identificacao.Ok -> produto = cod to r.produto
                is Coletor.Identificacao.Varios -> varios = cod to r.produtos
                is Coletor.Identificacao.NaoCadastrado -> aviso = r.mensagem to TipoAviso.ERRO
                is Coletor.Identificacao.SemConexao -> semConexao = cod
                is Coletor.Identificacao.SessaoExpirada -> aviso = "Sessão do Varejo Fácil expirada: saia e entre de novo. ${r.mensagem}" to TipoAviso.ERRO
            }
            identificando = false
        }
    }

    LaunchedEffect(codigoLido) {
        if (codigoLido != null) { identificar(codigoLido); onCodigoConsumido() }
    }

    fun registrar(cod: String, p: ProdutoIdentificado?, q: Double) {
        escopo.launch {
            dep.coletor.registrar(inventarioId, cod, p, q)
            aviso = "${p?.descricao ?: "Código $cod"}: +${Formatos.numero(q)}${if (p != null && p.fator != 1.0) " (× ${Formatos.numero(p.fator)} = ${Formatos.numero(q * p.fator)} un.)" else ""}" to TipoAviso.SUCESSO
            produto = null
            codigo = ""
            focoCodigo++
            if (cameraContinua) onCamera()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = coresBarraTopo(),
                title = { Text("Contagem") },
                navigationIcon = { IconButton(onClick = onVoltar) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") } },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            FaixaSincronizacao(estado, resumo) { escopo.launch { withContext(Dispatchers.IO) { dep.fila.reenfileirarErros(inventarioId) }; dep.coletor.acordar() } }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                key(focoCodigo) {
                    CampoCodigo(codigo, { codigo = it }, { identificar(codigo) }, onCamera, focoAutomatico = true, habilitado = !identificando)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(cameraContinua, { cameraContinua = it })
                    Text("Abrir a câmera de novo após cada contagem", style = MaterialTheme.typography.bodyMedium)
                }
                if (identificando) Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.padding(end = 8.dp)); Text("Identificando…") }
                aviso?.let { (t, tipo) -> Aviso(t, tipo) }
            }
            Text("Últimas contagens deste celular (toque para desfazer)", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 16.dp))
            LazyColumn(Modifier.fillMaxSize()) {
                items(recentes, key = { it.uuid }) { r -> LinhaRegistro(r) { if (r.tipo == "CONTAGEM") desfazer = r } }
            }
        }
    }

    produto?.let { (cod, p) ->
        DialogoQuantidade(cod, p, onCancelar = { produto = null; focoCodigo++ }) { q -> registrar(cod, p, q) }
    }
    varios?.let { (cod, lista) ->
        AlertDialog(
            onDismissRequest = { varios = null },
            title = { Text("Código em mais de um produto") },
            text = {
                Column {
                    lista.forEach { p ->
                        Text("${p.id} - ${p.descricao}", Modifier.fillMaxWidth().clickable { varios = null; produto = cod to p }.padding(vertical = 12.dp))
                        HorizontalDivider()
                    }
                }
            },
            confirmButton = { TextButton(onClick = { varios = null }) { Text("Cancelar") } },
        )
    }
    semConexao?.let { cod ->
        AlertDialog(
            onDismissRequest = { semConexao = null },
            title = { Text("Sem conexão com o Varejo Fácil") },
            text = { Text("Não foi possível identificar o código $cod agora. Você pode registrar a contagem mesmo assim: ela fica guardada no celular e o produto é identificado quando a internet voltar.") },
            confirmButton = { Button(onClick = { semConexao = null; produto = cod to null }) { Text("Registrar mesmo assim") } },
            dismissButton = { TextButton(onClick = { semConexao = null }) { Text("Cancelar") } },
        )
    }
    desfazer?.let { r ->
        AlertDialog(
            onDismissRequest = { desfazer = null },
            title = { Text("Desfazer esta contagem?") },
            text = {
                Text(
                    "${r.descricao ?: r.codigoLido}: ${Formatos.numero(r.quantidadeLida)}\n\n" +
                        if (r.estado == FilaLocal.Estado.SINCRONIZADO) "Ela já foi somada no servidor: será lançado um estorno (o histórico fica registrado)."
                        else "Ela ainda não foi enviada: será descartada deste celular.",
                )
            },
            confirmButton = {
                Button(onClick = {
                    desfazer = null
                    escopo.launch {
                        aviso = when (val d = dep.coletor.desfazer(r)) {
                            Coletor.Desfazer.Descartado -> "Contagem descartada." to TipoAviso.INFO
                            Coletor.Desfazer.EstornoEnfileirado -> "Estorno registrado; será enviado ao servidor." to TipoAviso.INFO
                            is Coletor.Desfazer.NaoPermitido -> d.motivo to TipoAviso.ERRO
                        }
                    }
                }) { Text("Desfazer") }
            },
            dismissButton = { TextButton(onClick = { desfazer = null }) { Text("Voltar") } },
        )
    }
}

@Composable
private fun key(valor: Any, conteudo: @Composable () -> Unit) = androidx.compose.runtime.key(valor) { conteudo() }

@Composable
private fun FaixaSincronizacao(estado: Coletor.Estado, resumo: FilaLocal.Contagem?, onReenviar: () -> Unit) {
    val pend = resumo?.naoEnviados ?: 0
    val erros = resumo?.erros ?: 0
    val (fundo, texto) = when {
        erros > 0 -> VermelhoClaro to "$erros com erro • $pend aguardando envio"
        estado.online == false && pend > 0 -> AmareloSuave to "Sem conexão com o servidor • $pend guardada(s) no celular"
        pend > 0 -> AmareloSuave to "Enviando… $pend aguardando"
        else -> VerdeClaro to "Tudo enviado • ${resumo?.sincronizados ?: 0} contagem(ns) • ${estado.ultimaSincronizacao?.let { Formatos.horario(it.toString()) } ?: "—"}"
    }
    Row(Modifier.fillMaxWidth().background(fundo).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(texto, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        if (erros > 0) TextButton(onClick = onReenviar) { Text("Reenviar") }
    }
}

@Composable
private fun LinhaRegistro(r: FilaLocal.Registro, onClick: () -> Unit) {
    val (rotulo, cor) = when (r.estado) {
        FilaLocal.Estado.SINCRONIZADO -> "Enviada" to Verde
        FilaLocal.Estado.PENDENTE -> "Pendente" to Color(0xFF8A6500)
        FilaLocal.Estado.IDENTIFICAR -> "A identificar" to Color(0xFF8A6500)
        FilaLocal.Estado.ERRO -> "Erro" to Vermelho
        FilaLocal.Estado.RECUSADO -> "Recusada" to Vermelho
    }
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                (if (r.tipo == "ESTORNO") "ESTORNO • " else "") + (r.descricao ?: "Código ${r.codigoLido}"),
                Modifier.weight(1f), fontWeight = FontWeight.SemiBold,
            )
            Text(
                (if (r.quantidadeLida > 0) "+" else "") + Formatos.numero(r.quantidadeLida),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${r.produtoId ?: "?"} • ${Formatos.horario(r.criadoEm)}" +
                    (if (r.fator != 1.0) " • emb. ×${Formatos.numero(r.fator)}" else "") +
                    (r.totalProduto?.let { " • total no inventário: ${Formatos.numero(it)}" } ?: ""),
                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
            )
            Text(rotulo, color = Color.White, style = MaterialTheme.typography.labelMedium, modifier = Modifier.background(cor, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp))
        }
        r.mensagem?.takeIf { r.estado != FilaLocal.Estado.SINCRONIZADO }?.let { Text(it, color = Vermelho, style = MaterialTheme.typography.bodySmall) }
    }
    HorizontalDivider()
}

@Composable
private fun DialogoQuantidade(codigo: String, p: ProdutoIdentificado?, onCancelar: () -> Unit, onConfirmar: (Double) -> Unit) {
    var texto by remember { mutableStateOf("") }
    val q = Formatos.lerQuantidade(texto)?.takeIf { it > 0 && it < 1_000_000 }
    val foco = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { foco.requestFocus() } }
    AlertDialog(
        onDismissRequest = onCancelar,
        title = { Text(p?.descricao ?: "Código $codigo", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (p != null) {
                    Text("Cód. ${p.id}${p.codigoInterno?.let { " • interno $it" } ?: ""} • ${p.codigoBarras ?: codigo}")
                    if (p.fator != 1.0) Aviso("Embalagem com ${Formatos.numero(p.fator)} unidades: informe quantas EMBALAGENS. O servidor converte para unidades.", TipoAviso.ATENCAO)
                } else {
                    Text("Produto será identificado quando a conexão voltar.", color = Vermelho)
                }
                OutlinedTextField(
                    value = texto,
                    onValueChange = { texto = it.filter { c -> c.isDigit() || c == ',' || c == '.' }.take(10) },
                    label = { Text("Quantidade contada") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.headlineMedium,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { q?.let(onConfirmar) }),
                    modifier = Modifier.fillMaxWidth().focusRequester(foco),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1, 6, 12, 24).forEach { n ->
                        OutlinedButton(onClick = { texto = n.toString() }, modifier = Modifier.weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(2.dp)) { Text("$n") }
                    }
                }
                if (p != null && q != null && p.fator != 1.0) Text("= ${Formatos.numero(q * p.fator)} unidades", fontWeight = FontWeight.Bold)
            }
        },
        confirmButton = {
            Button(onClick = { q?.let(onConfirmar) }, enabled = q != null, colors = coresBotaoDestaque(), modifier = Modifier.heightIn(min = 52.dp)) {
                Text("Registrar", style = MaterialTheme.typography.titleMedium)
            }
        },
        dismissButton = { TextButton(onClick = onCancelar) { Text("Cancelar") } },
    )
}
