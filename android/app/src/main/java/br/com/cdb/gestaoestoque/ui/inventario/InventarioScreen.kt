package br.com.cdb.gestaoestoque.ui.inventario

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import br.com.cdb.gestaoestoque.Dependencias
import br.com.cdb.gestaoestoque.data.Formatos
import br.com.cdb.gestaoestoque.inventario.FilaLocal
import br.com.cdb.gestaoestoque.inventario.InventarioAtual
import br.com.cdb.gestaoestoque.inventario.ResumoInventario
import br.com.cdb.gestaoestoque.inventario.ServidorException
import br.com.cdb.gestaoestoque.ui.Aviso
import br.com.cdb.gestaoestoque.ui.BotaoGrande
import br.com.cdb.gestaoestoque.ui.Carga
import br.com.cdb.gestaoestoque.ui.LinhaInfo
import br.com.cdb.gestaoestoque.ui.Secao
import br.com.cdb.gestaoestoque.ui.TelaCarregando
import br.com.cdb.gestaoestoque.ui.TelaErro
import br.com.cdb.gestaoestoque.ui.TelaMensagem
import br.com.cdb.gestaoestoque.ui.TipoAviso
import br.com.cdb.gestaoestoque.ui.Vermelho
import br.com.cdb.gestaoestoque.ui.carregar
import br.com.cdb.gestaoestoque.ui.coresBarraTopo
import br.com.cdb.gestaoestoque.ui.mensagemUsuario
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Tela do inventário: inventário aberto, participação e (para administradores) gestão. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InventarioScreen(
    dep: Dependencias,
    onColetor: (Long) -> Unit,
    onPainel: (Long) -> Unit,
    onProdutos: (Long) -> Unit,
    onArquivos: (Long) -> Unit,
    onConfiguracoes: () -> Unit,
    onVoltar: () -> Unit,
    onEntrar: () -> Unit,
) {
    val escopo = rememberCoroutineScope()
    var recarregar by remember { mutableIntStateOf(0) }
    var carga by remember { mutableStateOf<Carga<InventarioAtual>>(Carga.Carregando) }
    var historico by remember { mutableStateOf<List<ResumoInventario>>(emptyList()) }
    var aviso by remember { mutableStateOf<Pair<String, TipoAviso>?>(null) }
    var ocupado by remember { mutableStateOf(false) }
    var dialogo by remember { mutableStateOf<String?>(null) } // "criar" | "encerrar" | "cancelar"
    var pendentesEncerrar by remember { mutableStateOf<ServidorException?>(null) }
    val estado by dep.coletor.estado.collectAsState()
    var minhaFila by remember { mutableStateOf<FilaLocal.Contagem?>(null) }

    LaunchedEffect(recarregar) {
        if (!dep.servidor.configurado) return@LaunchedEffect
        carga = carregar { dep.servidor.atual() }
        val c = carga
        if (c is Carga.Pronto && c.dado.admin) historico = runCatching { dep.servidor.historico() }.getOrDefault(emptyList())
    }
    val atual = (carga as? Carga.Pronto)?.dado
    LaunchedEffect(estado.versao, atual?.inventario?.id) {
        val id = atual?.inventario?.id ?: return@LaunchedEffect
        minhaFila = withContext(Dispatchers.IO) { runCatching { dep.fila.contagem(id) }.getOrNull() }
    }

    fun acao(bloco: suspend () -> String?) {
        ocupado = true
        aviso = null
        escopo.launch {
            aviso = try { bloco()?.let { it to TipoAviso.SUCESSO } } catch (e: Exception) { e.mensagemUsuario() to TipoAviso.ERRO }
            ocupado = false
            recarregar++
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = coresBarraTopo(),
                title = { Text("Inventário") },
                navigationIcon = { IconButton(onClick = onVoltar) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") } },
                actions = { TextButton(onClick = { recarregar++ }, colors = br.com.cdb.gestaoestoque.ui.coresBotaoBarra()) { Text("Atualizar") } },
            )
        },
    ) { padding ->
        if (!dep.servidor.configurado) {
            TelaMensagem(
                "Servidor do inventário não configurado",
                "Informe o endereço do servidor central (o computador da loja onde ele está instalado) em Configurações.",
                Modifier.padding(padding),
                acaoPrincipal = "Abrir configurações" to onConfiguracoes,
            )
            return@Scaffold
        }
        when (val c = carga) {
            Carga.Carregando -> TelaCarregando("Consultando o servidor do inventário…", Modifier.padding(padding))
            is Carga.Erro -> TelaErro(c, { recarregar++ }, onEntrar, Modifier.padding(padding))
            is Carga.Pronto -> Column(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                aviso?.let { (t, tipo) -> Aviso(t, tipo) }
                val inv = c.dado.inventario
                if (inv == null) {
                    Secao("Nenhum inventário aberto") {
                        Text(if (c.dado.admin) "Crie um inventário para os celulares começarem a contar." else "Aguarde um administrador abrir o inventário.")
                    }
                    if (c.dado.admin) BotaoGrande("Criar inventário", { dialogo = "criar" }, destaque = true, carregando = ocupado)
                } else {
                    Secao(inv.nome) {
                        LinhaInfo("Situação", inv.status)
                        LinhaInfo("Aberto em", Formatos.dataHora(inv.abertoEm))
                        LinhaInfo("Aberto por", inv.abertoPor ?: "—")
                        LinhaInfo("Participantes", "${inv.participantes} (${inv.celulares} celulares)")
                        LinhaInfo("Produtos contados", inv.produtosContados.toString(), destaque = true)
                        LinhaInfo("Última sincronização", Formatos.dataHora(inv.ultimaSincronizacao))
                        inv.observacao?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    }
                    minhaFila?.let { f ->
                        Secao("Este celular") {
                            LinhaInfo("Enviadas ao servidor", f.sincronizados.toString())
                            LinhaInfo("Aguardando envio", f.naoEnviados.toString(), cor = if (f.naoEnviados > 0) Vermelho else androidx.compose.ui.graphics.Color.Unspecified)
                            if (f.erros > 0) LinhaInfo("Com erro", f.erros.toString(), cor = Vermelho)
                            Text(
                                when (estado.online) { true -> "Conectado ao servidor"; false -> "Sem conexão: as contagens ficam guardadas no celular"; null -> "" },
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    if (c.dado.participando) BotaoGrande("Continuar contagem", { onColetor(inv.id) }, destaque = true)
                    else BotaoGrande("Participar do inventário", {
                        acao { dep.servidor.participar(inv.id); onColetor(inv.id); null }
                    }, destaque = true, carregando = ocupado)

                    if (c.dado.admin) {
                        Text("Administrador", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                        BotaoGrande("Painel em tempo real", { onPainel(inv.id) })
                        BotaoGrande("Consultar produtos contados", { onProdutos(inv.id) })
                        Button(
                            onClick = { dialogo = "encerrar" },
                            enabled = !ocupado,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = br.com.cdb.gestaoestoque.ui.Verde),
                        ) { br.com.cdb.gestaoestoque.ui.TextoBotao("Encerrar inventário") }
                        OutlinedButton(onClick = { dialogo = "cancelar" }, enabled = !ocupado, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                            br.com.cdb.gestaoestoque.ui.TextoBotao("Cancelar inventário", cor = Vermelho)
                        }
                    }
                }
                if (c.dado.admin && historico.isNotEmpty()) {
                    Secao("Inventários anteriores") {
                        historico.filter { it.id != inv?.id }.take(20).forEach { h ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                Text("#${h.id} ${h.nome}", fontWeight = FontWeight.SemiBold)
                                Text("${h.status} • ${h.produtosContados} produtos • ${Formatos.dataHora(h.encerradoEm ?: h.canceladoEm ?: h.abertoEm)}", style = MaterialTheme.typography.bodySmall)
                                if (h.status == "ENCERRADO") TextButton(onClick = { onArquivos(h.id) }) { Text("Arquivo do coletor") }
                                else if (h.status == "CANCELADO") TextButton(onClick = { onProdutos(h.id) }) { Text("Ver contagens") }
                            }
                        }
                    }
                }
            }
        }
    }

    when (dialogo) {
        "criar" -> DialogoCriar(onCancelar = { dialogo = null }) { nome, obs ->
            dialogo = null
            acao { dep.servidor.criar(nome, obs); "Inventário \"$nome\" aberto." }
        }
        "encerrar" -> {
            val inv = atual?.inventario
            if (inv != null) AlertDialog(
                onDismissRequest = { dialogo = null },
                title = { Text("Encerrar \"${inv.nome}\"?") },
                text = { Text("Depois de encerrado, nenhum celular consegue lançar contagens. Os dados ficam guardados e o arquivo do coletor pode ser gerado.") },
                confirmButton = {
                    Button(onClick = {
                        dialogo = null
                        ocupado = true
                        escopo.launch {
                            dep.coletor.sincronizar()
                            dep.coletor.informarPendentes(inv.id)
                            try {
                                val r = dep.servidor.encerrar(inv.id, forcar = false)
                                aviso = "Inventário encerrado com ${r.inventario.produtosContados} produtos." to TipoAviso.SUCESSO
                                ocupado = false
                                onArquivos(inv.id)
                            } catch (e: ServidorException) {
                                if (e.codigo == "PENDENTES") pendentesEncerrar = e else aviso = e.mensagemUsuario() to TipoAviso.ERRO
                                ocupado = false
                            } catch (e: Exception) {
                                aviso = e.mensagemUsuario() to TipoAviso.ERRO
                                ocupado = false
                            }
                            recarregar++
                        }
                    }) { Text("Encerrar") }
                },
                dismissButton = { TextButton(onClick = { dialogo = null }) { Text("Voltar") } },
            )
        }
        "cancelar" -> {
            val inv = atual?.inventario
            if (inv != null) DialogoCancelar(inv.nome, onCancelar = { dialogo = null }) { motivo ->
                dialogo = null
                acao { dep.servidor.cancelar(inv.id, motivo); "Inventário cancelado. As contagens continuam guardadas no servidor." }
            }
        }
    }

    pendentesEncerrar?.let { e ->
        val inv = atual?.inventario
        AlertDialog(
            onDismissRequest = { pendentesEncerrar = null },
            title = { Text("Há contagens não enviadas") },
            text = {
                Column {
                    Text(e.message ?: "Alguns celulares ainda têm contagens na fila.")
                    e.celulares.forEach { Text("• ${it.usuario ?: "?"} (${it.dispositivo ?: "?"}): ${it.pendentes} pendente(s), visto ${Formatos.dataHora(it.ultimoContatoEm)}") }
                    Text("\nO ideal é esperar esses celulares conectarem. Encerrar mesmo assim recusa o que chegar depois (fica registrado, mas não soma).", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendentesEncerrar = null
                        if (inv != null) acao { dep.servidor.encerrar(inv.id, forcar = true); onArquivos(inv.id); "Inventário encerrado." }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Vermelho),
                ) { Text("Encerrar mesmo assim") }
            },
            dismissButton = { TextButton(onClick = { pendentesEncerrar = null }) { Text("Esperar") } },
        )
    }
    if (ocupado && dialogo == null) AlertDialog(onDismissRequest = {}, confirmButton = {}, text = { CircularProgressIndicator() })
}

@Composable
private fun DialogoCriar(onCancelar: () -> Unit, onCriar: (String, String?) -> Unit) {
    var nome by remember { mutableStateOf("") }
    var obs by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onCancelar,
        title = { Text("Novo inventário") },
        text = {
            Column {
                OutlinedTextField(nome, { nome = it.take(80) }, label = { Text("Nome (ex.: Inventário Bebidas Dez/26)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(obs, { obs = it.take(300) }, label = { Text("Observação (opcional)") }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        },
        confirmButton = { Button(onClick = { onCriar(nome.trim(), obs.trim().ifEmpty { null }) }, enabled = nome.isNotBlank()) { Text("Abrir inventário") } },
        dismissButton = { TextButton(onClick = onCancelar) { Text("Cancelar") } },
    )
}

@Composable
private fun DialogoCancelar(nome: String, onCancelar: () -> Unit, onConfirmar: (String) -> Unit) {
    var motivo by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onCancelar,
        title = { Text("Cancelar \"$nome\"?") },
        text = {
            Column {
                Text("O inventário deixa de aceitar contagens e não gera arquivo. Nada é apagado.")
                OutlinedTextField(motivo, { motivo = it.take(200) }, label = { Text("Motivo do cancelamento") }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        },
        confirmButton = {
            Button(onClick = { onConfirmar(motivo.trim()) }, enabled = motivo.isNotBlank(), colors = ButtonDefaults.buttonColors(containerColor = Vermelho)) { Text("Cancelar inventário") }
        },
        dismissButton = { TextButton(onClick = onCancelar) { Text("Voltar") } },
    )
}
