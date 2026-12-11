package br.com.cdb.gestaoestoque.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import br.com.cdb.gestaoestoque.Dependencias
import br.com.cdb.gestaoestoque.ui.ajuste.AjusteScreen
import br.com.cdb.gestaoestoque.ui.inventario.ArquivoScreen
import br.com.cdb.gestaoestoque.ui.inventario.ColetorScreen
import br.com.cdb.gestaoestoque.ui.inventario.InventarioScreen
import br.com.cdb.gestaoestoque.ui.inventario.PainelScreen
import br.com.cdb.gestaoestoque.ui.inventario.ProdutoContadoScreen
import br.com.cdb.gestaoestoque.ui.inventario.ProdutosInventarioScreen
import br.com.cdb.gestaoestoque.ui.requisicao.RequisicaoScreen

private const val CODIGO = "codigo_lido"

/** Código lido na câmera, devolvido para a tela que abriu o leitor. */
@Composable
private fun codigoLido(entrada: NavBackStackEntry): Pair<String?, () -> Unit> {
    val codigo by entrada.savedStateHandle.getStateFlow<String?>(CODIGO, null).collectAsState()
    return codigo to { entrada.savedStateHandle[CODIGO] = null }
}

private fun NavHostController.entrarDeNovo() = navigate("login")

@Composable
fun Navegacao(dep: Dependencias) {
    val nav = rememberNavController()
    val inicio = if (dep.sessao.temSessao) "inicio" else "login"
    NavHost(navController = nav, startDestination = inicio) {
        composable("login") {
            LoginScreen(dep, "Gestão de Estoque") {
                dep.coletor.acordar()
                if (!nav.popBackStack()) nav.navigate("inicio") { popUpTo("login") { inclusive = true } }
                else if (nav.currentDestination?.route == null) nav.navigate("inicio")
            }
        }
        composable("inicio") {
            InicioScreen(
                dep,
                onAjuste = { nav.navigate("ajuste") },
                onRequisicao = { nav.navigate("requisicao") },
                onInventario = { nav.navigate("inventario") },
                onConfiguracoes = { nav.navigate("configuracoes") },
                onSair = {
                    dep.sessao.sair()
                    nav.navigate("login") { popUpTo(0) { inclusive = true } }
                },
            )
        }
        composable("configuracoes") { ConfiguracoesScreen(dep) { nav.popBackStack() } }
        composable("scanner") {
            ScannerScreen(
                onCodigo = { codigo ->
                    nav.previousBackStackEntry?.savedStateHandle?.set(CODIGO, codigo)
                    nav.popBackStack()
                },
                onVoltar = { nav.popBackStack() },
            )
        }
        composable("ajuste") { e ->
            val (codigo, consumir) = codigoLido(e)
            AjusteScreen(dep, codigo, consumir, { nav.navigate("scanner") }, { nav.popBackStack() }, { nav.entrarDeNovo() })
        }
        composable("requisicao") { e ->
            val (codigo, consumir) = codigoLido(e)
            RequisicaoScreen(dep, codigo, consumir, { nav.navigate("scanner") }, { nav.popBackStack() }, { nav.entrarDeNovo() })
        }
        composable("inventario") {
            InventarioScreen(
                dep,
                onColetor = { nav.navigate("coletor/$it") },
                onPainel = { nav.navigate("painel/$it") },
                onProdutos = { nav.navigate("produtos/$it") },
                onArquivos = { nav.navigate("arquivos/$it") },
                onConfiguracoes = { nav.navigate("configuracoes") },
                onVoltar = { nav.popBackStack() },
                onEntrar = { nav.entrarDeNovo() },
            )
        }
        val argId = listOf(navArgument("id") { type = NavType.LongType })
        composable("coletor/{id}", argId) { e ->
            val (codigo, consumir) = codigoLido(e)
            ColetorScreen(dep, e.arguments!!.getLong("id"), codigo, consumir, { nav.navigate("scanner") }, { nav.popBackStack() })
        }
        composable("painel/{id}", argId) { e ->
            val id = e.arguments!!.getLong("id")
            PainelScreen(dep, id, onProduto = { nav.navigate("produto/$id/$it") }, onVoltar = { nav.popBackStack() })
        }
        composable("produtos/{id}", argId) { e ->
            val id = e.arguments!!.getLong("id")
            ProdutosInventarioScreen(dep, id, onProduto = { nav.navigate("produto/$id/$it") }, onVoltar = { nav.popBackStack() })
        }
        composable("produto/{id}/{produtoId}", argId + navArgument("produtoId") { type = NavType.LongType }) { e ->
            ProdutoContadoScreen(dep, e.arguments!!.getLong("id"), e.arguments!!.getLong("produtoId")) { nav.popBackStack() }
        }
        composable("arquivos/{id}", argId) { e ->
            ArquivoScreen(dep, e.arguments!!.getLong("id")) { nav.popBackStack() }
        }
    }
}
