package br.com.cdb.gestaoestoque.ui.inventario

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import br.com.cdb.gestaoestoque.Dependencias
import br.com.cdb.gestaoestoque.data.Formatos
import br.com.cdb.gestaoestoque.inventario.DetalheProdutoContado
import br.com.cdb.gestaoestoque.inventario.ListaProdutosContados
import br.com.cdb.gestaoestoque.ui.Carga
import br.com.cdb.gestaoestoque.ui.LinhaInfo
import br.com.cdb.gestaoestoque.ui.Secao
import br.com.cdb.gestaoestoque.ui.TelaCarregando
import br.com.cdb.gestaoestoque.ui.TelaErro
import br.com.cdb.gestaoestoque.ui.carregar
import br.com.cdb.gestaoestoque.ui.coresBarraTopo
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProdutosInventarioScreen(dep: Dependencias, inventarioId: Long, onProduto: (Long) -> Unit, onVoltar: () -> Unit) {
    var busca by rememberSaveable { mutableStateOf("") }
    var carga by remember { mutableStateOf<Carga<ListaProdutosContados>>(Carga.Carregando) }
    var tentativa by remember { mutableStateOf(0) }
    LaunchedEffect(busca, tentativa) {
        delay(300)
        carga = carregar { dep.servidor.produtos(inventarioId, busca.trim()) }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                colors = coresBarraTopo(),
                title = { Text("Produtos contados") },
                navigationIcon = { IconButton(onClick = onVoltar) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") } },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(busca, { busca = it }, label = { Text("Buscar por código, EAN ou descrição") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(16.dp))
            when (val c = carga) {
                Carga.Carregando -> TelaCarregando("Carregando…")
                is Carga.Erro -> TelaErro(c, { tentativa++ }, {})
                is Carga.Pronto -> {
                    Text("${c.dado.total} produto(s)", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 16.dp))
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(c.dado.itens, key = { it.produtoId }) { p ->
                            Row(Modifier.fillMaxWidth().clickable { onProduto(p.produtoId) }.padding(horizontal = 16.dp, vertical = 10.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text(p.descricao ?: p.produtoId.toString(), fontWeight = FontWeight.SemiBold)
                                    Text("${p.produtoId} • ${p.ean ?: "sem EAN"} • ${p.registros} registro(s) • ${Formatos.dataHora(p.ultimaEm)}", style = MaterialTheme.typography.bodySmall)
                                }
                                Text(Formatos.numero(p.quantidade), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
}

/** Histórico completo de um produto: cada contagem, quem contou e em qual celular. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProdutoContadoScreen(dep: Dependencias, inventarioId: Long, produtoId: Long, onVoltar: () -> Unit) {
    var carga by remember { mutableStateOf<Carga<DetalheProdutoContado>>(Carga.Carregando) }
    var tentativa by remember { mutableStateOf(0) }
    LaunchedEffect(tentativa) { carga = carregar { dep.servidor.produto(inventarioId, produtoId) } }
    Scaffold(
        topBar = {
            TopAppBar(
                colors = coresBarraTopo(),
                title = { Text("Produto $produtoId") },
                navigationIcon = { IconButton(onClick = onVoltar) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") } },
            )
        },
    ) { padding ->
        when (val c = carga) {
            Carga.Carregando -> TelaCarregando("Carregando…", Modifier.padding(padding))
            is Carga.Erro -> TelaErro(c, { tentativa++ }, {}, Modifier.padding(padding))
            is Carga.Pronto -> {
                val d = c.dado
                LazyColumn(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Secao(d.descricao ?: d.produtoId.toString(), Modifier.padding(top = 16.dp)) {
                            LinhaInfo("Código", d.produtoId.toString())
                            d.codigoInterno?.let { LinhaInfo("Código interno", it) }
                            LinhaInfo("EAN exportado", d.ean ?: "sem EAN de unidade")
                            LinhaInfo("Total contado", "${Formatos.numero(d.quantidade)} ${d.unidade.orEmpty()}", destaque = true)
                            LinhaInfo("Funcionários", d.funcionarios.joinToString().ifEmpty { "—" })
                            LinhaInfo("Celulares", d.dispositivos.joinToString().ifEmpty { "—" })
                        }
                    }
                    item { Text("Histórico (${d.historico.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
                    items(d.historico, key = { it.uuid }) { h ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "${Formatos.dataHora(h.recebidoEm)} • ${h.usuario ?: "?"} • ${h.dispositivo ?: ""}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    textDecoration = if (h.desfeita) TextDecoration.LineThrough else null,
                                )
                                Text(
                                    (if (h.tipo == "ESTORNO") "Estorno" else "Lido ${h.eanLido ?: ""}") +
                                        (if (h.fator != 1.0) " • ${Formatos.numero(h.quantidadeLida)} × ${Formatos.numero(h.fator)}" else "") +
                                        (if (h.desfeita) " • desfeita" else ""),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Text((if (h.quantidade > 0) "+" else "") + Formatos.numero(h.quantidade), fontWeight = FontWeight.Bold)
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}
