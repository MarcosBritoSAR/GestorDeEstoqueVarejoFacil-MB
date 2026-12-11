package br.com.cdb.gestaoestoque.ui.inventario

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import br.com.cdb.gestaoestoque.Dependencias
import br.com.cdb.gestaoestoque.data.Formatos
import br.com.cdb.gestaoestoque.inventario.Painel
import br.com.cdb.gestaoestoque.ui.Aviso
import br.com.cdb.gestaoestoque.ui.Secao
import br.com.cdb.gestaoestoque.ui.TelaCarregando
import br.com.cdb.gestaoestoque.ui.TipoAviso
import br.com.cdb.gestaoestoque.ui.Vermelho
import br.com.cdb.gestaoestoque.ui.coresBarraTopo
import br.com.cdb.gestaoestoque.ui.mensagemUsuario
import kotlinx.coroutines.delay

/** Painel do administrador, atualizado a cada 3 segundos. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PainelScreen(dep: Dependencias, inventarioId: Long, onProduto: (Long) -> Unit, onVoltar: () -> Unit) {
    var painel by remember { mutableStateOf<Painel?>(null) }
    var erro by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(inventarioId) {
        while (true) {
            try { painel = dep.servidor.painel(inventarioId); erro = null } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                erro = e.mensagemUsuario()
            }
            delay(3_000)
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                colors = coresBarraTopo(),
                title = { Text("Painel do inventário") },
                navigationIcon = { IconButton(onClick = onVoltar) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") } },
            )
        },
    ) { padding ->
        val p = painel
        if (p == null) {
            if (erro != null) Aviso(erro!!, TipoAviso.ERRO, Modifier.padding(padding).padding(16.dp)) else TelaCarregando("Carregando painel…", Modifier.padding(padding))
            return@Scaffold
        }
        val inv = p.inventario
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            erro?.let { Aviso("Sem atualização: $it", TipoAviso.ATENCAO) }
            Text("${inv.nome} • ${inv.status}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Indicador("Produtos", inv.produtosContados.toString(), Modifier.weight(1f))
                Indicador("Unidades", Formatos.numero(inv.unidadesContadas), Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Indicador("Registros", inv.registros.toString(), Modifier.weight(1f))
                Indicador("Celulares", inv.celulares.toString(), Modifier.weight(1f))
                Indicador("Pessoas", inv.participantes.toString(), Modifier.weight(1f))
            }
            Text("Última sincronização: ${Formatos.dataHora(inv.ultimaSincronizacao)}", style = MaterialTheme.typography.bodyMedium)
            if (p.recusadas > 0) Aviso("${p.recusadas} contagem(ns) chegaram depois do encerramento e foram recusadas (ficam registradas).", TipoAviso.ATENCAO)

            Secao("Celulares e funcionários") {
                if (p.participantes.isEmpty()) Text("Ninguém participando ainda.")
                p.participantes.forEach { c ->
                    Column(Modifier.padding(vertical = 4.dp)) {
                        Text("${c.usuario} • ${c.dispositivo ?: c.dispositivoId.take(8)}", fontWeight = FontWeight.SemiBold)
                        Text(
                            "${c.registros} registros • último envio ${Formatos.horario(c.ultimoEnvioEm)} • visto ${Formatos.horario(c.ultimoContatoEm)}" +
                                if (c.pendentes > 0) " • ${c.pendentes} na fila" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (c.pendentes > 0) Vermelho else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    HorizontalDivider()
                }
            }
            Secao("Últimas movimentações") {
                p.ultimasMovimentacoes.take(30).forEach { m ->
                    Row(Modifier.fillMaxWidth().clickable { onProduto(m.produtoId) }.padding(vertical = 4.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text((if (m.tipo == "ESTORNO") "ESTORNO • " else "") + (m.descricao ?: m.produtoId.toString()), fontWeight = FontWeight.SemiBold)
                            Text("${Formatos.horario(m.recebidoEm)} • ${m.usuario ?: "?"} • ${m.dispositivo ?: ""}", style = MaterialTheme.typography.bodySmall)
                        }
                        Text((if (m.quantidade > 0) "+" else "") + Formatos.numero(m.quantidade), fontWeight = FontWeight.Bold)
                    }
                }
            }
            Secao("Produtos contados recentemente") {
                p.produtosRecentes.take(30).forEach { r ->
                    Row(Modifier.fillMaxWidth().clickable { onProduto(r.produtoId) }.padding(vertical = 4.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(r.descricao ?: r.produtoId.toString(), fontWeight = FontWeight.SemiBold)
                            Text("${r.produtoId} • ${r.ean ?: "sem EAN"} • ${r.registros} registro(s)", style = MaterialTheme.typography.bodySmall)
                        }
                        Text(Formatos.numero(r.quantidade), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun Indicador(rotulo: String, valor: String, modifier: Modifier) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(12.dp)) {
            Text(valor, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(rotulo, style = MaterialTheme.typography.bodySmall)
        }
    }
}
