package br.com.cdb.gestaoestoque.ui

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import br.com.cdb.gestaoestoque.Dependencias
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InicioScreen(
    dep: Dependencias,
    onAjuste: () -> Unit,
    onRequisicao: () -> Unit,
    onInventario: () -> Unit,
    onRecebimento: () -> Unit,
    onConfiguracoes: () -> Unit,
    onSair: () -> Unit,
) {
    val estadoColetor by dep.coletor.estado.collectAsState()
    var naoEnviados by remember { mutableStateOf(0) }
    LaunchedEffect(estadoColetor.versao) {
        naoEnviados = withContext(Dispatchers.IO) {
            runCatching { dep.fila.inventariosComPendencias().sumOf { dep.fila.contagem(it).naoEnviados } }.getOrDefault(0)
        }
    }
    LaunchedEffect(Unit) { runCatching { dep.conta.identificar() } }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = coresBarraTopo(),
                title = { Text("Gestão de Estoque") },
                actions = {
                    androidx.compose.material3.IconButton(onClick = onConfiguracoes) {
                        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Settings, "Configurações", tint = Branco)
                    }
                    TextButton(onClick = onSair, colors = coresBotaoBarra()) { Text("Sair") }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                "Olá, ${dep.sessao.usuarioNome ?: dep.sessao.usuario.orEmpty()}",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text("Loja ${dep.sessao.lojaId} • ${dep.sessao.dispositivoNome}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            CartaoModulo("Ajuste manual de estoque", "Entrada ou saída de quantidade no estoque, com conferência do saldo antes de gravar.", Azul, onAjuste)
            CartaoModulo("Avarias, Almoxarifado e Trocas", "Requisição de mercadoria do estoque Geral para Avarias, Almoxarifado, Trocas, Doações…", Azul, onRequisicao)
            CartaoModulo(
                "Inventário",
                if (naoEnviados > 0) "$naoEnviados contagem(ns) aguardando envio ao servidor." else "Contagem com vários celulares ao mesmo tempo, painel do administrador e arquivo do coletor.",
                Amarelo,
                onInventario,
            )
            CartaoModulo(
                "Recebimento de Mercadorias",
                "Conferência das notas fiscais de entrada: leitor de código de barras, divergências e relatório em PDF.",
                Azul,
                onRecebimento,
            )
        }
    }
}

@Composable
private fun CartaoModulo(titulo: String, descricao: String, cor: Color, onClick: () -> Unit) {
    val texto = if (cor == Amarelo) Color(0xFF2B2100) else Branco
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = cor),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
    ) {
        Row(Modifier.padding(20.dp).heightIn(min = 96.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(titulo, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = texto)
                Spacer(Modifier.height(6.dp))
                Text(descricao, style = MaterialTheme.typography.bodyMedium, color = texto)
            }
            Spacer(Modifier.width(8.dp))
            Text("›", style = MaterialTheme.typography.displaySmall, color = texto)
        }
    }
}
