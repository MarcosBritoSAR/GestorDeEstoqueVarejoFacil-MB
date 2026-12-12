package br.com.cdb.gestaoestoque.ui.recebimento

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import br.com.cdb.gestaoestoque.Dependencias
import br.com.cdb.gestaoestoque.data.Formatos
import br.com.cdb.gestaoestoque.recebimento.CabecalhoConferenciaComResumo
import br.com.cdb.gestaoestoque.recebimento.NotaFiscalVf
import br.com.cdb.gestaoestoque.recebimento.RecebimentoLocal
import br.com.cdb.gestaoestoque.recebimento.RegrasRecebimento
import br.com.cdb.gestaoestoque.recebimento.SituacaoNota
import br.com.cdb.gestaoestoque.ui.Aviso
import br.com.cdb.gestaoestoque.ui.TipoAviso
import br.com.cdb.gestaoestoque.ui.coresBarraTopo
import br.com.cdb.gestaoestoque.ui.coresBotaoDestaque
import br.com.cdb.gestaoestoque.ui.mensagemUsuario
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Recebimento de Mercadorias: busca das notas de entrada no Varejo Fácil (número, fornecedor,
 * CNPJ ou chave lida no código de barras do DANFE) e histórico das conferências.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecebimentoScreen(
    dep: Dependencias,
    codigoLido: String?,
    onCodigoConsumido: () -> Unit,
    onCamera: () -> Unit,
    onNota: (Long) -> Unit,
    onConferencia: (Long) -> Unit,
    onRelatorio: (Long) -> Unit,
    onVoltar: () -> Unit,
    onEntrar: () -> Unit,
) {
    var aba by rememberSaveable { mutableStateOf(0) }
    Scaffold(
        topBar = {
            TopAppBar(
                colors = coresBarraTopo(),
                title = { Text("Recebimento de Mercadorias") },
                navigationIcon = { IconButton(onClick = onVoltar) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") } },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = aba) {
                Tab(aba == 0, { aba = 0 }, text = { Text("Notas fiscais") })
                Tab(aba == 1, { aba = 1 }, text = { Text("Histórico") })
            }
            if (aba == 0) AbaNotas(dep, codigoLido, onCodigoConsumido, onCamera, onNota, onConferencia, onEntrar)
            else AbaHistorico(dep, onConferencia, onRelatorio)
        }
    }
}

@Composable
private fun AbaNotas(
    dep: Dependencias,
    codigoLido: String?,
    onCodigoConsumido: () -> Unit,
    onCamera: () -> Unit,
    onNota: (Long) -> Unit,
    onConferencia: (Long) -> Unit,
    onEntrar: () -> Unit,
) {
    val escopo = rememberCoroutineScope()
    var busca by rememberSaveable { mutableStateOf("") }
    var mostrarConferidas by rememberSaveable { mutableStateOf(false) }
    var carregando by remember { mutableStateOf(false) }
    var erro by remember { mutableStateOf<String?>(null) }
    var sessaoExpirada by remember { mutableStateOf(false) }
    var notas by remember { mutableStateOf<List<NotaFiscalVf>>(emptyList()) }
    var total by remember { mutableStateOf(0) }
    var situacoes by remember { mutableStateOf<Map<Long, SituacaoNota>>(emptyMap()) }
    var avisoServidor by remember { mutableStateOf<String?>(null) }
    var abertas by remember { mutableStateOf<List<RecebimentoLocal.ConferenciaLocal>>(emptyList()) }

    fun carregar(inicio: Int = 0) {
        if (carregando) return
        carregando = true
        erro = null
        escopo.launch {
            try {
                val p = dep.notas.listar(busca, inicio)
                notas = if (inicio == 0) p.notas else notas + p.notas
                total = p.total
                avisoServidor = null
                situacoes = try {
                    situacoes + dep.recebimento.situacao(p.notas.map { it.id })
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    avisoServidor = if (dep.servidor.configurado) "Servidor central indisponível: não dá para saber quais notas já foram conferidas. ${e.mensagemUsuario()}"
                    else "Configure o endereço do servidor central em Configurações para conferir notas."
                    situacoes
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                erro = e.mensagemUsuario()
                sessaoExpirada = (e as? br.com.cdb.gestaoestoque.data.ApiException)?.sessaoExpirada == true
            } finally {
                carregando = false
            }
        }
    }

    LaunchedEffect(Unit) {
        abertas = withContext(Dispatchers.IO) { runCatching { dep.recebimento.abertasAqui() }.getOrDefault(emptyList()) }
        if (notas.isEmpty()) carregar()
    }
    LaunchedEffect(codigoLido) {
        if (codigoLido != null) {
            busca = codigoLido.filter { it.isDigit() }.ifEmpty { codigoLido }
            onCodigoConsumido()
            carregar()
        }
    }

    val visiveis = notas.filter { n -> mostrarConferidas || situacoes[n.id]?.status != "FINALIZADA" }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (abertas.isNotEmpty()) {
            item { Text("Continuar conferência deste celular", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold) }
            items(abertas, key = { "a" + it.id }) { a ->
                Card(Modifier.fillMaxWidth().clickable { onConferencia(a.id) }, colors = CardDefaults.cardColors(containerColor = LaranjaClaro)) {
                    Column(Modifier.padding(12.dp)) {
                        Text("NF ${a.numero} • ${a.fornecedor ?: ""}", fontWeight = FontWeight.Bold)
                        Text(if (a.naoEnviados > 0) "${a.naoEnviados} quantidade(s) ainda não enviada(s) ao servidor" else "Toque para continuar", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = busca,
                    onValueChange = { busca = it.replace("\n", "") },
                    label = { Text("Número da nota, fornecedor, CNPJ ou chave") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { carregar() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { carregar() }, modifier = Modifier.weight(1f).heightIn(min = 50.dp)) { Text("Buscar") }
                    Button(onClick = onCamera, colors = coresBotaoDestaque(), modifier = Modifier.weight(1f).heightIn(min = 50.dp)) { Text("Ler DANFE") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(mostrarConferidas, { mostrarConferidas = it })
                    Text("Mostrar notas já conferidas", style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    if (busca.isBlank()) "Notas de entrada emitidas nos últimos 30 dias (mais novas primeiro)." else "$total nota(s) encontrada(s) no Varejo Fácil.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                avisoServidor?.let { Aviso(it, TipoAviso.ATENCAO) }
                erro?.let {
                    Aviso(it, TipoAviso.ERRO)
                    if (sessaoExpirada) OutlinedButton(onClick = onEntrar, modifier = Modifier.fillMaxWidth()) { Text("Entrar novamente") }
                }
            }
        }
        items(visiveis, key = { it.id }) { n -> CartaoNota(n, situacoes[n.id]) { onNota(n.id) } }
        if (!carregando && notas.isNotEmpty() && visiveis.isEmpty()) item { Aviso("Todas as notas desta busca já foram conferidas. Marque \"Mostrar notas já conferidas\" para vê-las.", TipoAviso.INFO) }
        if (!carregando && notas.isEmpty() && erro == null) item { Aviso("Nenhuma nota encontrada.", TipoAviso.INFO) }
        item {
            if (carregando) Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.Center) { CircularProgressIndicator() }
            else if (notas.size < total) OutlinedButton(onClick = { carregar(notas.size) }, modifier = Modifier.fillMaxWidth()) { Text("Carregar mais (${notas.size} de $total)") }
        }
    }
}

@Composable
private fun CartaoNota(n: NotaFiscalVf, s: SituacaoNota?, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("NF ${n.numeroNota ?: "—"}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                when {
                    s == null -> Etiqueta("Nova", MaterialTheme.colorScheme.primary)
                    s.status == "FINALIZADA" && s.comDivergencia == true -> Etiqueta("Conferida c/ divergência", VermelhoStatus)
                    s.status == "FINALIZADA" -> Etiqueta("Conferida", VerdeStatus)
                    s.trava != null -> Etiqueta("Em conferência: ${s.trava.usuario}", Laranja)
                    else -> Etiqueta("Conferência iniciada", Laranja)
                }
            }
            Text(n.descricaoDaPessoa ?: "Fornecedor ${n.fornecedorId ?: ""}", fontWeight = FontWeight.SemiBold)
            Text(
                "Emissão ${Formatos.data(n.dataEmissao)} • ${n.itens.size} itens • ${dinheiro(n.valorDoDocumento ?: n.valorTotalDosItens)}",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("VF: ${RegrasRecebimento.descricaoSituacao(n.situacao)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                val semCadastro = n.itens.count { it.produtoId == null }
                if (semCadastro > 0) Text("$semCadastro não cadastrado(s)", style = MaterialTheme.typography.bodySmall, color = Laranja, fontWeight = FontWeight.Bold)
            }
            if (s?.status == "FINALIZADA") Text("Conferida por ${s.finalizadaPor} em ${Formatos.dataHora(s.finalizadaEm)}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun AbaHistorico(dep: Dependencias, onConferencia: (Long) -> Unit, onRelatorio: (Long) -> Unit) {
    val escopo = rememberCoroutineScope()
    var busca by rememberSaveable { mutableStateOf("") }
    var filtro by rememberSaveable { mutableStateOf<String?>(null) }
    var lista by remember { mutableStateOf<List<CabecalhoConferenciaComResumo>>(emptyList()) }
    var total by remember { mutableStateOf(0) }
    var carregando by remember { mutableStateOf(false) }
    var erro by remember { mutableStateOf<String?>(null) }

    fun carregar() {
        carregando = true
        erro = null
        escopo.launch {
            try {
                val r = dep.recebimento.historico(busca, filtro)
                lista = r.conferencias
                total = r.total
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                erro = e.mensagemUsuario()
            } finally {
                carregando = false
            }
        }
    }
    LaunchedEffect(filtro) { carregar() }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = busca, onValueChange = { busca = it.replace("\n", "") },
                    label = { Text("Pesquisar por nota ou fornecedor") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { carregar() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(filtro == null, { filtro = null }, label = { Text("Todas") })
                    FilterChip(filtro == "ABERTA", { filtro = "ABERTA" }, label = { Text("Em andamento") })
                    FilterChip(filtro == "FINALIZADA", { filtro = "FINALIZADA" }, label = { Text("Finalizadas") })
                    Spacer(Modifier.width(4.dp))
                    OutlinedButton(onClick = { carregar() }) { Text("Buscar") }
                }
                erro?.let { Aviso(it, TipoAviso.ERRO) }
                if (!carregando && erro == null) Text("$total conferência(s)", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (carregando) item { Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.Center) { CircularProgressIndicator() } }
        items(lista, key = { it.id }) { c ->
            val divergencia = c.status == "FINALIZADA" && c.ultimaFinalizacaoComDivergencia == true
            Card(
                Modifier.fillMaxWidth().clickable { if (c.status == "FINALIZADA") onRelatorio(c.id) else onConferencia(c.id) },
                colors = CardDefaults.cardColors(containerColor = when {
                    c.status != "FINALIZADA" -> LaranjaClaro
                    divergencia -> VermelhoStatusClaro
                    else -> VerdeStatusClaro
                }),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("NF ${c.numeroNota}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Etiqueta(
                            when { c.status != "FINALIZADA" -> "Em andamento"; divergencia -> "Divergência"; else -> "Confere" },
                            when { c.status != "FINALIZADA" -> Laranja; divergencia -> VermelhoStatus; else -> VerdeStatus },
                        )
                    }
                    Text(c.fornecedor ?: "—", fontWeight = FontWeight.SemiBold)
                    Text(
                        "${c.resumo.itens} itens • ${c.resumo.ok} conferem" +
                            (if (c.resumo.faltante > 0) " • falta ${Formatos.numero(c.resumo.faltante)}" else "") +
                            (if (c.resumo.excedente > 0) " • excesso ${Formatos.numero(c.resumo.excedente)}" else ""),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        if (c.status == "FINALIZADA") "Finalizada por ${c.finalizadaPor} em ${Formatos.dataHora(c.finalizadaEm)}" + (if (c.reaberturas > 0) " • reaberta ${c.reaberturas}x" else "")
                        else "Iniciada por ${c.iniciadaPor}" + (c.trava?.let { " • agora com ${it.usuario}" } ?: ""),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
