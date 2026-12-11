package br.com.cdb.gestaoestoque.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import br.com.cdb.gestaoestoque.Dependencias
import br.com.cdb.gestaoestoque.data.LocalEstoque
import br.com.cdb.gestaoestoque.data.TipoAjusteEstoque
import br.com.cdb.gestaoestoque.inventario.ServidorApi
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfiguracoesScreen(dep: Dependencias, onVoltar: () -> Unit) {
    val s = dep.sessao
    val escopo = rememberCoroutineScope()
    var servidor by remember { mutableStateOf(s.servidorUrl.orEmpty()) }
    var nomeCelular by remember { mutableStateOf(s.dispositivoNome) }
    var teste by remember { mutableStateOf<Pair<String, TipoAviso>?>(null) }
    var testando by remember { mutableStateOf(false) }
    var locais by remember { mutableStateOf<List<LocalEstoque>>(emptyList()) }
    var tipos by remember { mutableStateOf<List<TipoAjusteEstoque>>(emptyList()) }
    var localAjuste by remember { mutableStateOf(s.localAjusteId) }
    var tipoEntrada by remember { mutableStateOf(s.tipoAjusteEntradaId) }
    var tipoSaida by remember { mutableStateOf(s.tipoAjusteSaidaId) }
    var funcionario by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        runCatching { dep.conta.identificar() }
        locais = runCatching { dep.ajustes.locais() }.getOrDefault(emptyList())
        tipos = runCatching { dep.ajustes.tiposAjuste() }.getOrDefault(emptyList())
        funcionario = s.funcionarioId?.let { id -> runCatching { dep.conta.funcionario(id)?.nome }.getOrNull()?.let { "$id - $it" } ?: id.toString() }
    }

    fun salvar() {
        s.servidorUrl = servidor.trim().takeIf { it.isNotEmpty() }?.let { runCatching { ServidorApi.normalizarUrl(it) }.getOrDefault(it) }
        if (s.servidorUrl != null) servidor = s.servidorUrl!!
        s.dispositivoNome = nomeCelular.trim().ifEmpty { s.dispositivoNome }
        s.localAjusteId = localAjuste
        s.tipoAjusteEntradaId = tipoEntrada
        s.tipoAjusteSaidaId = tipoSaida
        s.servidorToken = null // nova sessão no servidor com os dados atualizados
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = coresBarraTopo(),
                title = { Text("Configurações") },
                navigationIcon = { IconButton(onClick = { salvar(); onVoltar() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Secao("Usuário do Varejo Fácil") {
                LinhaInfo("Usuário", "${s.usuarioId ?: "—"} - ${s.usuarioNome ?: s.usuario.orEmpty()}")
                LinhaInfo("Funcionário (emissor/solicitante)", funcionario ?: "não vinculado")
                LinhaInfo("Loja", s.lojaId.toString())
                Text(
                    "As permissões são as do próprio Varejo Fácil: se o seu usuário não puder fazer uma operação, o sistema recusa e o app mostra o motivo.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Secao("Servidor do inventário") {
                OutlinedTextField(
                    value = servidor,
                    onValueChange = { servidor = it },
                    label = { Text("Endereço (ex.: 192.168.0.10:3010)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = nomeCelular,
                    onValueChange = { nomeCelular = it.take(40) },
                    label = { Text("Nome deste celular") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                OutlinedButton(
                    onClick = {
                        salvar()
                        testando = true
                        teste = null
                        escopo.launch {
                            teste = try {
                                val u = dep.servidor.entrar()
                                "Conectado como ${u.nome}${if (u.admin) " (administrador do inventário)" else ""}." to TipoAviso.SUCESSO
                            } catch (e: Exception) {
                                e.mensagemUsuario() to TipoAviso.ERRO
                            }
                            testando = false
                        }
                    },
                    enabled = !testando && servidor.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                ) { Text(if (testando) "Testando…" else "Salvar e testar conexão") }
                teste?.let { (t, tipo) -> Aviso(t, tipo, Modifier.padding(top = 8.dp)) }
            }

            Secao("Ajuste manual de estoque") {
                Seletor("Local do estoque", locais.map { it.id to "${it.id} - ${it.descricao}" }, localAjuste) { localAjuste = it }
                Seletor("Tipo de ajuste para ENTRADA", tipos.map { it.id to "${it.id} - ${it.descricao}" }, tipoEntrada) { tipoEntrada = it }
                Seletor("Tipo de ajuste para SAÍDA", tipos.map { it.id to "${it.id} - ${it.descricao}" }, tipoSaida) { tipoSaida = it }
            }

            Secao("Requisições (Avarias, Almoxarifado e Trocas)") {
                LinhaInfo("Origem", "${s.localOrigemRequisicaoId} - ${locais.firstOrNull { it.id == s.localOrigemRequisicaoId }?.descricao ?: "GERAL"}")
                LinhaInfo("Modelo / tipo", "DIRETA / TRANSFERÊNCIA")
            }

            BotaoGrande("Salvar", { salvar(); onVoltar() })
        }
    }
}

/** Lista de opções simples (menu suspenso). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Seletor(rotulo: String, opcoes: List<Pair<Long, String>>, selecionado: Long?, onSelecionar: (Long) -> Unit) {
    var aberto by remember { mutableStateOf(false) }
    val texto = opcoes.firstOrNull { it.first == selecionado }?.second ?: selecionado?.toString().orEmpty()
    androidx.compose.material3.ExposedDropdownMenuBox(expanded = aberto, onExpandedChange = { aberto = it }, modifier = Modifier.padding(vertical = 4.dp)) {
        OutlinedTextField(
            value = texto,
            onValueChange = {},
            readOnly = true,
            label = { Text(rotulo) },
            trailingIcon = { androidx.compose.material3.ExposedDropdownMenuDefaults.TrailingIcon(expanded = aberto) },
            modifier = Modifier.fillMaxWidth().menuAnchor(androidx.compose.material3.MenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = aberto, onDismissRequest = { aberto = false }) {
            opcoes.forEach { (id, nome) ->
                androidx.compose.material3.DropdownMenuItem(text = { Text(nome) }, onClick = { onSelecionar(id); aberto = false })
            }
        }
    }
}
