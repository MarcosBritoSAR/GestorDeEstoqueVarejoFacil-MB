package br.com.cdb.gestaoestoque.ui.inventario

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import br.com.cdb.gestaoestoque.Dependencias
import br.com.cdb.gestaoestoque.data.Formatos
import br.com.cdb.gestaoestoque.inventario.ArquivoGerado
import br.com.cdb.gestaoestoque.inventario.Exportacao
import br.com.cdb.gestaoestoque.inventario.ListaFormatos
import br.com.cdb.gestaoestoque.inventario.ResumoInventario
import br.com.cdb.gestaoestoque.ui.Aviso
import br.com.cdb.gestaoestoque.ui.BotaoGrande
import br.com.cdb.gestaoestoque.ui.LinhaInfo
import br.com.cdb.gestaoestoque.ui.Secao
import br.com.cdb.gestaoestoque.ui.TipoAviso
import br.com.cdb.gestaoestoque.ui.coresBarraTopo
import br.com.cdb.gestaoestoque.ui.mensagemUsuario
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * Arquivo para importar no inventário do Varejo Fácil (Estoque > Inventário > Importar coletor,
 * tipo de importação SUBSTITUIR). Gerado pelo servidor, só com o inventário ENCERRADO.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArquivoScreen(dep: Dependencias, inventarioId: Long, onVoltar: () -> Unit) {
    val contexto = LocalContext.current
    val escopo = rememberCoroutineScope()
    var inventario by remember { mutableStateOf<ResumoInventario?>(null) }
    var formatos by remember { mutableStateOf<ListaFormatos?>(null) }
    var formato by remember { mutableStateOf<String?>(null) }
    var arquivos by remember { mutableStateOf<List<ArquivoGerado>>(emptyList()) }
    var gerado by remember { mutableStateOf<Exportacao?>(null) }
    var aviso by remember { mutableStateOf<Pair<String, TipoAviso>?>(null) }
    var ocupado by remember { mutableStateOf(false) }
    var recarregar by remember { mutableStateOf(0) }

    LaunchedEffect(recarregar) {
        try {
            inventario = dep.servidor.resumo(inventarioId)
            if (formatos == null) formatos = dep.servidor.formatos().also { formato = formato ?: it.padrao }
            arquivos = dep.servidor.arquivos(inventarioId)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            aviso = e.mensagemUsuario() to TipoAviso.ERRO
        }
    }

    fun tarefa(bloco: suspend () -> Unit) {
        ocupado = true
        aviso = null
        escopo.launch {
            try { bloco() } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                aviso = e.mensagemUsuario() to TipoAviso.ERRO
            }
            ocupado = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = coresBarraTopo(),
                title = { Text("Arquivo do coletor") },
                navigationIcon = { IconButton(onClick = onVoltar) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            aviso?.let { (t, tipo) -> Aviso(t, tipo) }
            inventario?.let { inv ->
                Secao("#${inv.id} ${inv.nome}") {
                    LinhaInfo("Situação", inv.status)
                    LinhaInfo("Encerrado em", Formatos.dataHora(inv.encerradoEm))
                    LinhaInfo("Produtos contados", inv.produtosContados.toString())
                }
                if (inv.status != "ENCERRADO") Aviso("O arquivo só pode ser gerado depois de encerrar o inventário.", TipoAviso.ATENCAO)
            }
            formatos?.let { f ->
                Secao("Formato (layout de importação do Varejo Fácil)") {
                    f.formatos.forEach { opc ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = formato == opc.id, onClick = { formato = opc.id })
                            Text(opc.descricao + if (opc.id == f.padrao) " (recomendado)" else "")
                        }
                    }
                    Text("Na importação do Varejo Fácil escolha o mesmo coletor e o tipo SUBSTITUIR.", style = MaterialTheme.typography.bodySmall)
                }
            }
            BotaoGrande("Gerar arquivo", {
                val fmt = formato ?: return@BotaoGrande
                tarefa {
                    gerado = dep.servidor.gerarArquivo(inventarioId, fmt)
                    recarregar++
                }
            }, habilitado = inventario?.status == "ENCERRADO" && formato != null, destaque = true, carregando = ocupado)

            gerado?.let { g ->
                Secao("Arquivo gerado", fundo = br.com.cdb.gestaoestoque.ui.VerdeClaro) {
                    LinhaInfo("Arquivo", g.nomeArquivo)
                    LinhaInfo("Formato", g.formatoDescricao)
                    LinhaInfo("Importação", g.tipoImportacao)
                    LinhaInfo("Produtos no arquivo", g.produtosExportados.toString(), destaque = true)
                    LinhaInfo("Gerado em", Formatos.dataHora(g.geradoEm))
                    if (g.naoExportados.isNotEmpty()) {
                        Text("${g.naoExportados.size} produto(s) NÃO foram para o arquivo:", fontWeight = FontWeight.Bold, color = br.com.cdb.gestaoestoque.ui.Vermelho)
                        g.naoExportados.take(50).forEach { Text("• ${it.produtoId} ${it.descricao.orEmpty()} (${Formatos.numero(it.quantidade)}): ${it.motivo}", style = MaterialTheme.typography.bodySmall) }
                        Text("Lance esses itens direto no inventário do Varejo Fácil (digitação).", style = MaterialTheme.typography.bodySmall)
                    }
                    Text("Para baixar no computador da loja: ${dep.servidor.linkCompleto(g.linkTemporario)} (vale até ${Formatos.dataHora(g.linkExpiraEm)})", style = MaterialTheme.typography.bodySmall)
                }
            }

            if (arquivos.isNotEmpty()) Secao("Arquivos deste inventário") {
                arquivos.forEach { a ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Text(a.nomeArquivo, fontWeight = FontWeight.SemiBold)
                        Text("${a.formato} • ${a.produtosExportados} produtos • ${a.naoExportados} fora • ${Formatos.dataHora(a.geradoEm)} • ${a.geradoPor ?: ""}", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { tarefa { aviso = salvarNoCelular(contexto, dep, a) to TipoAviso.SUCESSO } }, enabled = !ocupado, modifier = Modifier.weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(4.dp)) { br.com.cdb.gestaoestoque.ui.TextoBotao("Salvar", pequeno = true) }
                            OutlinedButton(onClick = { tarefa { compartilhar(contexto, dep, a) } }, enabled = !ocupado, modifier = Modifier.weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(4.dp)) { br.com.cdb.gestaoestoque.ui.TextoBotao("Enviar", pequeno = true) }
                            OutlinedButton(onClick = {
                                tarefa {
                                    val l = dep.servidor.novoLink(a.id)
                                    val url = dep.servidor.linkCompleto(l.linkTemporario)
                                    (contexto.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("link", url))
                                    aviso = "Link copiado (abra no navegador do computador da loja, vale até ${Formatos.dataHora(l.linkExpiraEm)}):\n$url" to TipoAviso.INFO
                                }
                            }, enabled = !ocupado, modifier = Modifier.weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(4.dp)) { br.com.cdb.gestaoestoque.ui.TextoBotao("Link PC", pequeno = true) }
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

/** Baixa e confere a integridade (SHA-256 informado pelo servidor). */
private suspend fun baixarConferido(dep: Dependencias, a: ArquivoGerado): ByteArray {
    val (bytes, sha) = dep.servidor.baixar(a.id)
    val calculado = withContext(Dispatchers.Default) { MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) } }
    val esperado = sha ?: a.sha256
    if (!calculado.equals(esperado, ignoreCase = true)) throw IllegalStateException("O arquivo chegou diferente do gerado (conferência SHA-256). Tente de novo.")
    return bytes
}

private suspend fun salvarNoCelular(contexto: Context, dep: Dependencias, a: ArquivoGerado): String {
    val bytes = baixarConferido(dep, a)
    return withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val valores = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, a.nomeArquivo)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/GestaoEstoque")
            }
            val uri = contexto.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, valores) ?: throw IllegalStateException("Não foi possível criar o arquivo em Downloads.")
            contexto.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: throw IllegalStateException("Não foi possível gravar o arquivo.")
            "Salvo em Downloads/GestaoEstoque/${a.nomeArquivo} (${a.produtosExportados} produtos)."
        } else {
            val pasta = contexto.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: contexto.filesDir
            val f = File(pasta, a.nomeArquivo)
            f.writeBytes(bytes)
            "Salvo em ${f.absolutePath}. Use \"Enviar\" para mandar ao computador."
        }
    }
}

private suspend fun compartilhar(contexto: Context, dep: Dependencias, a: ArquivoGerado) {
    val bytes = baixarConferido(dep, a)
    val arquivo = withContext(Dispatchers.IO) {
        val pasta = File(contexto.cacheDir, "exportacoes").apply { mkdirs() }
        File(pasta, a.nomeArquivo).apply { writeBytes(bytes) }
    }
    val uri = FileProvider.getUriForFile(contexto, contexto.packageName + ".arquivos", arquivo)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, a.nomeArquivo)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    contexto.startActivity(Intent.createChooser(intent, "Enviar arquivo do coletor").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
