package br.com.cdb.gestaoestoque.ui.recebimento

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import br.com.cdb.gestaoestoque.Dependencias
import br.com.cdb.gestaoestoque.data.Formatos
import br.com.cdb.gestaoestoque.data.ProdutoIdentificado
import br.com.cdb.gestaoestoque.data.ResultadoBusca
import br.com.cdb.gestaoestoque.inventario.ServidorException
import br.com.cdb.gestaoestoque.recebimento.DetalheConferencia
import br.com.cdb.gestaoestoque.recebimento.HistoricoItem
import br.com.cdb.gestaoestoque.recebimento.ItemConferencia
import br.com.cdb.gestaoestoque.recebimento.ItemExtra
import br.com.cdb.gestaoestoque.recebimento.RegrasRecebimento
import br.com.cdb.gestaoestoque.recebimento.StatusItem
import br.com.cdb.gestaoestoque.ui.Aviso
import br.com.cdb.gestaoestoque.ui.AmareloSuave
import br.com.cdb.gestaoestoque.ui.BotaoGrande
import br.com.cdb.gestaoestoque.ui.TelaCarregando
import br.com.cdb.gestaoestoque.ui.TelaMensagem
import br.com.cdb.gestaoestoque.ui.TipoAviso
import br.com.cdb.gestaoestoque.ui.VerdeClaro
import br.com.cdb.gestaoestoque.ui.VermelhoClaro
import br.com.cdb.gestaoestoque.ui.coresBarraTopo
import br.com.cdb.gestaoestoque.ui.coresBotaoDestaque
import br.com.cdb.gestaoestoque.ui.mensagemUsuario
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Pedido de confirmação de quantidade: item da nota ou produto fora da nota. */
private data class Confirmacao(val item: ItemConferencia?, val extra: ItemExtra?, val codigoLido: String?)

/**
 * Tela de conferência: pendentes x conferidos, busca/leitor de código de barras e confirmação
 * MANUAL da quantidade (nunca confirma sozinho). O progresso fica salvo no celular e é enviado
 * ao servidor central em segundo plano.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConferenciaScreen(
    dep: Dependencias,
    conferenciaId: Long,
    codigoLido: String?,
    onCodigoConsumido: () -> Unit,
    onCamera: () -> Unit,
    onResumo: () -> Unit,
    onRelatorio: () -> Unit,
    onVoltar: () -> Unit,
) {
    val escopo = rememberCoroutineScope()
    val contexto = LocalContext.current
    val sync by dep.recebimento.estado.collectAsState()
    var visao by remember { mutableStateOf<DetalheConferencia?>(null) }
    var carregou by remember { mutableStateOf(false) }
    var pendentesEnvio by remember { mutableStateOf(0) }
    var problemas by remember { mutableStateOf(0) }
    var aba by rememberSaveable { mutableStateOf(0) }
    var filtro by rememberSaveable { mutableStateOf("") }
    var aviso by remember { mutableStateOf<Pair<String, TipoAviso>?>(null) }
    var confirmar by remember { mutableStateOf<Confirmacao?>(null) }
    var escolher by remember { mutableStateOf<Pair<String, List<ItemConferencia>>?>(null) }
    var foraDaNota by remember { mutableStateOf<Pair<String, ProdutoIdentificado?>?>(null) }
    var identificando by remember { mutableStateOf(false) }
    var travaPerdida by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var importandoXml by remember { mutableStateOf(false) }
    var cameraContinua by rememberSaveable { mutableStateOf(false) }
    var versaoLocal by remember { mutableStateOf(0) }

    suspend fun recarregarLocal() {
        visao = dep.recebimento.visao(conferenciaId)
        withContext(Dispatchers.IO) {
            pendentesEnvio = dep.recebimento.pendentes(conferenciaId)
            problemas = dep.recebimento.comProblema(conferenciaId).size
        }
    }

    // Abre com a fotografia local (funciona sem rede) e busca a mais nova no servidor.
    LaunchedEffect(conferenciaId) {
        recarregarLocal()
        carregou = true
        try {
            dep.recebimento.atualizar(conferenciaId)
            recarregarLocal()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (visao == null) aviso = "Sem conexão com o servidor central: ${e.mensagemUsuario()}" to TipoAviso.ERRO
        }
    }
    LaunchedEffect(sync.versao, versaoLocal) { if (carregou) recarregarLocal() }

    // Mantém a trava enquanto a tela está aberta (expira sozinha se o celular for esquecido).
    LaunchedEffect(conferenciaId) {
        while (true) {
            delay(120_000)
            try {
                dep.recebimento.renovarTrava(conferenciaId)
                travaPerdida = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: ServidorException) {
                if (e.codigo == "TRAVADA") travaPerdida = dep.recebimento.erroDe(e)?.trava?.usuario ?: "outra pessoa"
            } catch (_: Exception) { /* sem rede: segue offline */ }
        }
    }

    val lerXml = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        importandoXml = true
        escopo.launch {
            try {
                val bytes = withContext(Dispatchers.IO) { contexto.contentResolver.openInputStream(uri)?.use { it.readBytes() } } ?: error("Não foi possível ler o arquivo.")
                val xml = withContext(Dispatchers.Default) { RegrasRecebimento.lerXml(bytes) }
                val chaveNota = visao?.conferencia?.chave
                if (xml.chave != null && chaveNota != null && xml.chave != chaveNota) {
                    aviso = "Este XML é de outra nota (chave ${RegrasRecebimento.chave(xml.chave)})." to TipoAviso.ERRO
                } else {
                    val d = dep.recebimento.importarXml(conferenciaId, xml)
                    recarregarLocal()
                    aviso = "XML importado: ${xml.itens.size} itens. Descrição e EAN do fornecedor completados (${d.itens.count { !it.cadastrado }} não cadastrado(s) no VF)." to TipoAviso.SUCESSO
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                aviso = (e.message ?: "XML inválido.") to TipoAviso.ERRO
            } catch (e: Exception) {
                aviso = e.mensagemUsuario() to TipoAviso.ERRO
            } finally {
                importandoXml = false
            }
        }
    }

    fun procurar(codigoBruto: String) {
        val cod = codigoBruto.trim()
        val v = visao ?: return
        if (cod.isEmpty()) return
        val achados = RegrasRecebimento.itensDoCodigo(v.itens, cod)
        when {
            achados.size == 1 -> { confirmar = Confirmacao(achados[0], null, cod); filtro = "" }
            achados.size > 1 -> { escolher = cod to achados; filtro = "" }
            cod.all { it.isDigit() } && cod.length >= 4 -> {
                // Não está na nota: identifica no Varejo Fácil para registrar como "fora da nota".
                identificando = true
                escopo.launch {
                    try {
                        when (val r = dep.produtos.identificar(cod)) {
                            is ResultadoBusca.Encontrado -> {
                                val naNota = v.itens.filter { !it.foraDaNota && it.produtoId == r.produto.id }
                                if (naNota.size == 1) confirmar = Confirmacao(naNota[0], null, cod) else foraDaNota = cod to r.produto
                            }
                            is ResultadoBusca.Varios -> foraDaNota = cod to r.produtos.firstOrNull()
                            is ResultadoBusca.NaoEncontrado -> foraDaNota = cod to null
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        foraDaNota = cod to null
                    } finally {
                        identificando = false
                        filtro = ""
                    }
                }
            }
            else -> aviso = "Nenhum item da nota com \"$cod\". Use a lista abaixo." to TipoAviso.ATENCAO
        }
    }

    LaunchedEffect(codigoLido, visao != null) {
        if (codigoLido != null && visao != null) { procurar(codigoLido); onCodigoConsumido() }
    }

    fun registrar(c: Confirmacao, quantidade: Double, corrigir: Boolean) {
        escopo.launch {
            dep.recebimento.confirmar(conferenciaId, c.item, c.extra, quantidade, corrigir, c.codigoLido)
            versaoLocal++
            val nome = c.item?.nome ?: c.extra?.descricao ?: "Produto"
            aviso = (if (corrigir) "$nome: total corrigido para ${Formatos.numero(quantidade)}" else "$nome: +${Formatos.numero(quantidade)} confirmado") to TipoAviso.SUCESSO
            confirmar = null
            if (cameraContinua) onCamera()
        }
    }

    val v = visao
    Scaffold(
        topBar = {
            TopAppBar(
                colors = coresBarraTopo(),
                title = { Text(v?.let { "NF ${it.conferencia.numeroNota}" } ?: "Conferência") },
                navigationIcon = { IconButton(onClick = onVoltar) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") } },
                actions = {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Mais opções") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text("Importar XML da NF-e") }, onClick = { menu = false; lerXml.launch(arrayOf("text/xml", "application/xml", "*/*")) })
                        DropdownMenuItem(text = { Text("Atualizar do servidor") }, onClick = {
                            menu = false
                            escopo.launch {
                                aviso = try { dep.recebimento.sincronizar(); dep.recebimento.atualizar(conferenciaId); recarregarLocal(); "Atualizado." to TipoAviso.INFO }
                                catch (e: CancellationException) { throw e } catch (e: Exception) { e.mensagemUsuario() to TipoAviso.ERRO }
                            }
                        })
                        DropdownMenuItem(text = { Text("Sair e liberar a nota") }, onClick = {
                            menu = false
                            escopo.launch { dep.recebimento.sincronizar(); dep.recebimento.liberar(conferenciaId); onVoltar() }
                        })
                    }
                },
            )
        },
    ) { padding ->
        when {
            v == null && !carregou -> TelaCarregando("Abrindo a conferência…", Modifier.padding(padding))
            v == null -> TelaMensagem("Conferência indisponível", aviso?.first ?: "Não foi possível abrir a conferência.", Modifier.padding(padding), acaoPrincipal = "Voltar" to onVoltar)
            v.conferencia.finalizada -> TelaMensagem(
                "Conferência finalizada",
                "A conferência da NF ${v.conferencia.numeroNota} foi finalizada por ${v.conferencia.finalizadaPor}. Ela não pode mais ser alterada (só reaberta, com motivo).",
                Modifier.padding(padding), acaoPrincipal = "Ver relatório" to onRelatorio, acaoSecundaria = "Voltar" to onVoltar,
            )
            else -> Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
                FaixaEnvio(sync.online, pendentesEnvio, problemas, sync.mensagem)
                travaPerdida?.let {
                    Column(Modifier.fillMaxWidth().background(AmareloSuave).padding(horizontal = 12.dp, vertical = 6.dp)) {
                        Text("$it assumiu esta nota em outro celular. O que você confirmar ainda será enviado, mas combine com a pessoa para não conferir em dobro.", style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { escopo.launch { runCatching { dep.recebimento.renovarTrava(conferenciaId, assumir = true) }.onSuccess { travaPerdida = null } } }) { Text("Assumir de novo") }
                    }
                }
                Cabecalho(v)
                Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    CampoBusca(filtro, { filtro = it }, { procurar(filtro) }, onCamera, !identificando)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(cameraContinua, { cameraContinua = it })
                        Spacer(Modifier.width(8.dp))
                        Text("Abrir a câmera de novo após confirmar", style = MaterialTheme.typography.bodySmall)
                        if (identificando || importandoXml) { Spacer(Modifier.width(8.dp)); CircularProgressIndicator(Modifier.width(18.dp).heightIn(max = 18.dp), strokeWidth = 2.dp) }
                    }
                    aviso?.let { (t, tipo) -> Aviso(t, tipo, Modifier.clickable { aviso = null }) }
                }
                val pend = v.itens.filter { it.conferido < it.previsto - 0.00005 }
                val conf = v.itens.filter { it.conferido >= it.previsto - 0.00005 }
                TabRow(selectedTabIndex = aba) {
                    Tab(aba == 0, { aba = 0 }, text = { Text("Pendentes (${pend.size})") })
                    Tab(aba == 1, { aba = 1 }, text = { Text("Conferidos (${conf.size})") })
                    Tab(aba == 2, { aba = 2 }, text = { Text("Todos") })
                }
                val lista = when (aba) { 0 -> pend; 1 -> conf; else -> v.itens }.filter { RegrasRecebimento.combina(it, filtro) }
                LazyColumn(Modifier.weight(1f)) {
                    if (lista.isEmpty()) item {
                        Text(
                            if (aba == 0 && filtro.isBlank()) "Nenhum item pendente. Toque em RESUMO E FINALIZAR." else "Nenhum item.",
                            Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    items(lista, key = { it.sequencial }) { i -> LinhaItem(i) { confirmar = Confirmacao(i, null, null) } }
                }
                BotaoGrande("RESUMO E FINALIZAR", onResumo, Modifier.padding(12.dp), destaque = true)
            }
        }
    }

    confirmar?.let { c ->
        DialogoConfirmar(dep, conferenciaId, c, onCancelar = { confirmar = null }) { q, corrigir -> registrar(c, q, corrigir) }
    }
    escolher?.let { (cod, lista) ->
        AlertDialog(
            onDismissRequest = { escolher = null },
            title = { Text("Código em mais de um item") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    lista.forEach { i ->
                        Text("${i.sequencial}. ${i.nome} (${textoPrevisto(i)})", Modifier.fillMaxWidth().clickable { escolher = null; confirmar = Confirmacao(i, null, cod) }.padding(vertical = 12.dp))
                        HorizontalDivider()
                    }
                }
            },
            confirmButton = { TextButton(onClick = { escolher = null }) { Text("Cancelar") } },
        )
    }
    foraDaNota?.let { (cod, p) ->
        AlertDialog(
            onDismissRequest = { foraDaNota = null },
            title = { Text("Produto não está na nota") },
            text = {
                Text(
                    (p?.let { "${it.descricao} (cód. ${it.id})" } ?: "Código $cod (não cadastrado no Varejo Fácil)") +
                        "\n\nNenhum item desta nota tem esse código. Se o produto chegou junto com a mercadoria, registre como FORA DA NOTA (aparece como excesso no relatório). " +
                        "Se for um item da nota sem código cadastrado, cancele e toque no item na lista.",
                )
            },
            confirmButton = {
                Button(onClick = {
                    foraDaNota = null
                    confirmar = Confirmacao(null, ItemExtra(p?.id, p?.descricao ?: "Código $cod", p?.eanUnitario ?: cod, p?.codigoInterno ?: p?.id?.toString(), p?.unidade), cod)
                }) { Text("Registrar fora da nota") }
            },
            dismissButton = { TextButton(onClick = { foraDaNota = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun FaixaEnvio(online: Boolean?, pendentes: Int, problemas: Int, mensagem: String?) {
    val (fundo, texto) = when {
        problemas > 0 -> VermelhoClaro to "$problemas quantidade(s) recusada(s) pelo servidor • $pendentes aguardando envio"
        pendentes > 0 && online == false -> AmareloSuave to "Sem conexão com o servidor • $pendentes guardada(s) no celular"
        pendentes > 0 -> AmareloSuave to "Enviando… $pendentes aguardando"
        else -> VerdeClaro to "Tudo salvo no servidor"
    }
    Column(Modifier.fillMaxWidth().background(fundo).padding(horizontal = 12.dp, vertical = 6.dp)) {
        Text(texto, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
        if (pendentes > 0 && online == false && mensagem != null) Text(mensagem, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Cabecalho(v: DetalheConferencia) {
    val r = v.resumo
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(v.conferencia.fornecedor ?: "—", fontWeight = FontWeight.Bold, maxLines = 1)
        Text(
            "${r.ok} de ${r.itens} itens conferem • ${r.pendentes + r.parciais} pendente(s)" + (if (r.excesso > 0) " • ${r.excesso} com excesso" else ""),
            style = MaterialTheme.typography.bodySmall,
        )
        LinearProgressIndicator(
            progress = { if (r.itens == 0) 0f else r.ok.toFloat() / r.itens },
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            color = VerdeStatus,
        )
    }
}

@Composable
private fun CampoBusca(valor: String, onValor: (String) -> Unit, onConfirmar: () -> Unit, onCamera: () -> Unit, habilitado: Boolean) {
    val foco = remember { FocusRequester() }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = valor,
            onValueChange = { onValor(it.replace("\n", "").replace("\r", "")) },
            label = { Text("Código de barras ou descrição") },
            singleLine = true,
            enabled = habilitado,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onConfirmar() }),
            modifier = Modifier.weight(1f).focusRequester(foco).onPreviewKeyEvent { e ->
                // Leitor físico (Bluetooth/USB) "digita" o código e manda Enter.
                if (e.type == KeyEventType.KeyUp && (e.key == Key.Enter || e.key == Key.NumPadEnter)) { onConfirmar(); true } else false
            },
        )
        Button(onClick = onCamera, enabled = habilitado, colors = coresBotaoDestaque(), modifier = Modifier.heightIn(min = 56.dp)) { Text("Câmera") }
    }
}

@Composable
private fun LinhaItem(i: ItemConferencia, onClick: () -> Unit) {
    val vs = visual(i)
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).background(vs.fundo.copy(alpha = 0.45f))) {
        Box(Modifier.width(6.dp).heightIn(min = 64.dp).fillMaxHeight().background(vs.cor))
        Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    (if (i.foraDaNota) "" else "${i.sequencial}. ") + i.nome,
                    Modifier.weight(1f), fontWeight = FontWeight.SemiBold,
                    color = if (!i.cadastrado && i.descricaoXml == null) Laranja else MaterialTheme.colorScheme.onSurface,
                )
                Etiqueta(vs.rotulo, vs.cor)
            }
            Text(
                listOfNotNull(
                    i.produtoId?.let { "Cód. $it" },
                    (i.ean ?: i.eanXml)?.let { "EAN $it" },
                    i.codigoFornecedor?.let { "Ref. $it" },
                ).joinToString(" • ").ifEmpty { "Sem código" },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "Previsto ${textoPrevisto(i)} • Conferido ${Formatos.numero(i.conferido)}",
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
            )
        }
    }
    HorizontalDivider()
}

@Composable
private fun DialogoConfirmar(
    dep: Dependencias,
    conferenciaId: Long,
    c: Confirmacao,
    onCancelar: () -> Unit,
    onConfirmar: (Double, Boolean) -> Unit,
) {
    val escopo = rememberCoroutineScope()
    val item = c.item
    val previsto = item?.previsto ?: 0.0
    val conferido = item?.conferido ?: 0.0
    val restante = (previsto - conferido).coerceAtLeast(0.0)
    var texto by remember { mutableStateOf("") }
    var corrigir by remember { mutableStateOf(false) }
    var historico by remember { mutableStateOf<HistoricoItem?>(null) }
    var erroHist by remember { mutableStateOf<String?>(null) }
    val q = Formatos.lerQuantidade(texto)?.takeIf { (if (corrigir) it >= 0 else it > 0) && it < 1_000_000 }
    val foco = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { foco.requestFocus() } }

    val depois = q?.let { if (corrigir) it else conferido + it }
    AlertDialog(
        onDismissRequest = onCancelar,
        title = { Text(item?.nome ?: c.extra?.descricao ?: "Produto", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (item != null) {
                    Text(
                        listOfNotNull(item.produtoId?.let { "Cód. $it" }, (item.ean ?: item.eanXml)?.let { "EAN $it" }, c.codigoLido?.let { "lido $it" }).joinToString(" • "),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (!item.cadastrado) Aviso("Item não cadastrado no Varejo Fácil. Confira pela descrição${if (item.descricaoXml == null) " (importe o XML da NF-e para ver a descrição do fornecedor)" else ""}.", TipoAviso.ATENCAO)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Numero("Previsto", textoPrevisto(item), Modifier.weight(1.3f))
                        Numero("Já conferido", Formatos.numero(conferido), Modifier.weight(1f))
                        Numero("Restante", Formatos.numero(restante), Modifier.weight(1f))
                    }
                } else {
                    Aviso("Produto FORA DA NOTA: será registrado como excesso.", TipoAviso.ATENCAO)
                }
                OutlinedTextField(
                    value = texto,
                    onValueChange = { texto = it.filter { ch -> ch.isDigit() || ch == ',' || ch == '.' }.take(10) },
                    label = { Text(if (corrigir) "Total conferido do item (substitui)" else "Quantidade recebida agora (unidades)") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.headlineMedium,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth().focusRequester(foco),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (item != null && restante > 0 && !corrigir) {
                        OutlinedButton(onClick = { texto = Formatos.numero(restante).replace(".", "") }, modifier = Modifier.weight(1f)) { Text("Restante ${Formatos.numero(restante)}") }
                    }
                    if (item != null && item.itensPorEmbalagem > 1 && !corrigir) {
                        OutlinedButton(onClick = {
                            val atual = Formatos.lerQuantidade(texto) ?: 0.0
                            texto = Formatos.numero(atual + item.itensPorEmbalagem).replace(".", "")
                        }, modifier = Modifier.weight(1f)) { Text("+1 emb. (${Formatos.numero(item.itensPorEmbalagem)})") }
                    }
                }
                if (item != null && conferido > 0) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(corrigir, { corrigir = it; texto = "" })
                        Spacer(Modifier.width(8.dp))
                        Text("Corrigir o total (em vez de somar)", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (depois != null && item != null) {
                    val st = RegrasRecebimento.status(previsto, depois)
                    val (cor, txt) = when (st) {
                        StatusItem.OK -> VerdeStatus to "Depois de confirmar: ${Formatos.numero(depois)} — CONFERE"
                        StatusItem.EXCESSO -> VermelhoStatus to "Depois de confirmar: ${Formatos.numero(depois)} — EXCESSO de ${Formatos.numero(depois - previsto)}"
                        else -> Laranja to "Depois de confirmar: ${Formatos.numero(depois)} — faltam ${Formatos.numero(previsto - depois)}"
                    }
                    Text(txt, color = cor, fontWeight = FontWeight.Bold)
                }
                if (item != null && item.sequencial < 100_000 && item.registros > 0) {
                    TextButton(onClick = {
                        escopo.launch {
                            try { historico = dep.recebimento.historicoItem(conferenciaId, item.sequencial) } catch (e: CancellationException) { throw e } catch (e: Exception) { erroHist = e.mensagemUsuario() }
                        }
                    }) { Text("Ver quem conferiu este item") }
                }
                erroHist?.let { Text(it, color = VermelhoStatus, style = MaterialTheme.typography.bodySmall) }
                historico?.let { h ->
                    h.eventos.forEach { e ->
                        Text(
                            "${Formatos.dataHora(e.recebidoEm)} • ${e.usuario}: " + (if (e.tipo == "DEFINIR") "corrigiu para ${Formatos.numero(e.quantidade)}" else (if (e.delta > 0) "+" else "") + Formatos.numero(e.delta)) + " → ${Formatos.numero(e.totalApos)}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { q?.let { onConfirmar(it, corrigir) } }, enabled = q != null, colors = coresBotaoDestaque(), modifier = Modifier.heightIn(min = 52.dp)) {
                Text("CONFIRMAR QUANTIDADE", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { TextButton(onClick = onCancelar) { Text("Cancelar") } },
    )
}

@Composable
private fun Numero(rotulo: String, valor: String, modifier: Modifier = Modifier) {
    Column(modifier.background(MaterialTheme.colorScheme.surfaceVariant).padding(6.dp)) {
        Text(rotulo, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(valor, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}
