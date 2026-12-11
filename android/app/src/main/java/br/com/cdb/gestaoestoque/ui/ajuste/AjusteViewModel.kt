package br.com.cdb.gestaoestoque.ui.ajuste

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import br.com.cdb.gestaoestoque.Dependencias
import br.com.cdb.gestaoestoque.data.AjusteRepository
import br.com.cdb.gestaoestoque.data.AjusteRepository.Operacao
import br.com.cdb.gestaoestoque.data.ApiException
import br.com.cdb.gestaoestoque.data.Formatos
import br.com.cdb.gestaoestoque.data.ProdutoIdentificado
import br.com.cdb.gestaoestoque.data.ResultadoBusca
import br.com.cdb.gestaoestoque.ui.mensagemUsuario
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class AjusteViewModel(private val dep: Dependencias) : ViewModel() {

    sealed interface Etapa {
        data object Codigo : Etapa
        data object Buscando : Etapa
        data class Escolher(val produtos: List<ProdutoIdentificado>) : Etapa
        data class Produto(val produto: ProdutoIdentificado, val saldo: Double) : Etapa
    }

    sealed interface Confirmacao {
        data object Conferindo : Confirmacao
        /** Saldo conferido de novo no Varejo Fácil; pronto para confirmar. */
        data class Pronta(val pedido: AjusteRepository.Pedido, val saldoMudou: Boolean) : Confirmacao
        data object Gravando : Confirmacao
        data class Sucesso(val pedido: AjusteRepository.Pedido, val ajusteId: Long?, val saldoDepois: Double?, val jaExistia: Boolean) : Confirmacao
        data class Falha(val pedido: AjusteRepository.Pedido?, val mensagem: String, val incerta: Boolean) : Confirmacao
    }

    var codigo by mutableStateOf("")
    var etapa by mutableStateOf<Etapa>(Etapa.Codigo)
        private set
    var erro by mutableStateOf<String?>(null)
        private set
    var sessaoExpirada by mutableStateOf(false)
        private set
    var quantidadeTexto by mutableStateOf("")
    var operacao by mutableStateOf<Operacao?>(null)
    var confirmacao by mutableStateOf<Confirmacao?>(null)
        private set
    var localNome by mutableStateOf<String?>(null)
        private set

    init {
        viewModelScope.launch {
            localNome = runCatching { dep.ajustes.locais().firstOrNull { it.id == dep.sessao.localAjusteId }?.descricao }.getOrNull()
        }
    }

    val quantidade: Double? get() = Formatos.lerQuantidade(quantidadeTexto)?.takeIf { it > 0 }

    fun saldoEstimado(): Double? {
        val p = etapa as? Etapa.Produto ?: return null
        val q = quantidade ?: return null
        return when (operacao) {
            Operacao.ENTRADA -> p.saldo + q
            Operacao.SAIDA -> p.saldo - q
            null -> null
        }
    }

    private suspend fun saldoAtual(produtoId: Long): Double =
        dep.produtos.saldos(produtoId).filter { it.localId == null || it.localId == dep.sessao.localAjusteId }.sumOf { it.saldo ?: 0.0 }

    private fun falhou(e: Throwable) {
        if (e is CancellationException) throw e
        sessaoExpirada = e is ApiException && e.sessaoExpirada
        erro = e.mensagemUsuario()
    }

    fun buscar(entrada: String = codigo) {
        val c = entrada.trim()
        if (c.isEmpty()) return
        codigo = c
        erro = null
        etapa = Etapa.Buscando
        viewModelScope.launch {
            try {
                when (val r = dep.produtos.identificar(c)) {
                    is ResultadoBusca.Encontrado -> escolher(r.produto)
                    is ResultadoBusca.Varios -> etapa = Etapa.Escolher(r.produtos)
                    is ResultadoBusca.NaoEncontrado -> { etapa = Etapa.Codigo; erro = r.mensagem }
                }
            } catch (e: Exception) {
                etapa = Etapa.Codigo
                falhou(e)
            }
        }
    }

    fun escolher(produto: ProdutoIdentificado) {
        etapa = Etapa.Buscando
        viewModelScope.launch {
            try {
                etapa = Etapa.Produto(produto, saldoAtual(produto.id))
                quantidadeTexto = ""
                operacao = null
            } catch (e: Exception) {
                etapa = Etapa.Codigo
                falhou(e)
            }
        }
    }

    fun atualizarSaldo() {
        val p = etapa as? Etapa.Produto ?: return
        viewModelScope.launch {
            try { etapa = p.copy(saldo = saldoAtual(p.produto.id)) } catch (e: Exception) { falhou(e) }
        }
    }

    /** Antes de confirmar: confere o saldo de novo no Varejo Fácil. */
    fun revisar() {
        val p = etapa as? Etapa.Produto ?: return
        val q = quantidade ?: run { erro = "Informe uma quantidade maior que zero."; return }
        val op = operacao ?: run { erro = "Escolha Entrada ou Saída."; return }
        erro = null
        confirmacao = Confirmacao.Conferindo
        viewModelScope.launch {
            try {
                val saldo = saldoAtual(p.produto.id)
                val mudou = kotlin.math.abs(saldo - p.saldo) > 0.0005
                etapa = p.copy(saldo = saldo)
                val pedido = AjusteRepository.Pedido(dep.ajustes.novoIdExterno(), p.produto, op, q, dep.sessao.localAjusteId, saldo)
                confirmacao = Confirmacao.Pronta(pedido, mudou)
            } catch (e: Exception) {
                confirmacao = Confirmacao.Falha(null, e.mensagemUsuario(), incerta = false)
            }
        }
    }

    /** Grava (ou, numa nova tentativa, confere pelo mesmo idExterno: nunca lança duas vezes). */
    fun confirmar(pedido: AjusteRepository.Pedido) {
        confirmacao = Confirmacao.Gravando
        viewModelScope.launch {
            confirmacao = try {
                when (val r = dep.ajustes.executar(pedido)) {
                    is AjusteRepository.Resultado.Gravado -> {
                        val depois = runCatching { saldoAtual(pedido.produto.id) }.getOrNull()
                        (etapa as? Etapa.Produto)?.let { atual -> if (depois != null) etapa = atual.copy(saldo = depois) }
                        Confirmacao.Sucesso(pedido, r.ajusteId, depois, r.jaExistia)
                    }
                    is AjusteRepository.Resultado.Falhou -> Confirmacao.Falha(pedido, r.mensagem, r.incerto)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                sessaoExpirada = e is ApiException && e.sessaoExpirada
                Confirmacao.Falha(pedido, e.mensagemUsuario(), incerta = true)
            }
        }
    }

    fun fecharConfirmacao() {
        val c = confirmacao
        confirmacao = null
        if (c is Confirmacao.Sucesso) novoProduto()
    }

    fun novoProduto() {
        codigo = ""
        quantidadeTexto = ""
        operacao = null
        erro = null
        etapa = Etapa.Codigo
    }
}
