package br.com.cdb.gestaoestoque.ui.requisicao

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import br.com.cdb.gestaoestoque.Dependencias
import br.com.cdb.gestaoestoque.data.ApiException
import br.com.cdb.gestaoestoque.data.LocalEstoque
import br.com.cdb.gestaoestoque.data.MotivoRequisicao
import br.com.cdb.gestaoestoque.data.ProdutoIdentificado
import br.com.cdb.gestaoestoque.data.RequisicaoRepository
import br.com.cdb.gestaoestoque.data.ResultadoBusca
import br.com.cdb.gestaoestoque.ui.Carga
import br.com.cdb.gestaoestoque.ui.carregar
import br.com.cdb.gestaoestoque.ui.mensagemUsuario
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class RequisicaoViewModel(private val dep: Dependencias) : ViewModel() {

    data class Opcoes(val destinos: List<LocalEstoque>, val motivos: RequisicaoRepository.Motivos, val origem: String)

    sealed interface Envio {
        data class Resumo(val pedido: RequisicaoRepository.Pedido) : Envio
        data object Enviando : Envio
        data class Sucesso(val pedido: RequisicaoRepository.Pedido, val id: Long?, val status: String?, val jaExistia: Boolean) : Envio
        data class Falha(val pedido: RequisicaoRepository.Pedido, val mensagem: String, val incerta: Boolean, val diagnostico: String? = null) : Envio
    }

    var opcoes by mutableStateOf<Carga<Opcoes>>(Carga.Carregando)
        private set
    var destino by mutableStateOf<LocalEstoque?>(null)
    var motivo by mutableStateOf<MotivoRequisicao?>(null)
    var observacao by mutableStateOf("")
    val itens = mutableStateListOf<RequisicaoRepository.Item>()

    var codigo by mutableStateOf("")
    var buscando by mutableStateOf(false)
        private set
    var erro by mutableStateOf<String?>(null)
        private set
    var sessaoExpirada by mutableStateOf(false)
        private set
    /** Produto identificado aguardando a quantidade (ou item existente sendo alterado). */
    var adicionando by mutableStateOf<Pair<ProdutoIdentificado, Int?>?>(null)
        private set
    var escolher by mutableStateOf<List<ProdutoIdentificado>>(emptyList())
        private set
    var envio by mutableStateOf<Envio?>(null)
        private set

    /** Pedido em andamento: mantido entre tentativas para nunca gravar duas vezes. */
    private var pedidoAtual: RequisicaoRepository.Pedido? = null

    init { carregarOpcoes() }

    fun carregarOpcoes() {
        opcoes = Carga.Carregando
        viewModelScope.launch {
            opcoes = carregar {
                val destinos = dep.requisicoes.locaisDestino()
                val motivos = dep.requisicoes.motivos()
                val origem = dep.requisicoes.nomeLocal(dep.sessao.localOrigemRequisicaoId) ?: "GERAL"
                Opcoes(destinos, motivos, "${dep.sessao.localOrigemRequisicaoId} - $origem")
            }
            (opcoes as? Carga.Erro)?.let { sessaoExpirada = it.sessaoExpirada }
        }
    }

    fun buscar(entrada: String = codigo) {
        val c = entrada.trim()
        if (c.isEmpty() || buscando) return
        codigo = c
        erro = null
        buscando = true
        viewModelScope.launch {
            try {
                when (val r = dep.produtos.identificar(c)) {
                    is ResultadoBusca.Encontrado -> adicionando = r.produto to null
                    is ResultadoBusca.Varios -> escolher = r.produtos
                    is ResultadoBusca.NaoEncontrado -> erro = r.mensagem
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                sessaoExpirada = e is ApiException && e.sessaoExpirada
                erro = e.mensagemUsuario()
            } finally {
                buscando = false
            }
        }
    }

    fun escolherProduto(p: ProdutoIdentificado) { escolher = emptyList(); adicionando = p to null }
    fun cancelarEscolha() { escolher = emptyList() }

    fun editar(indice: Int) { adicionando = itens[indice].produto to indice }
    fun cancelarQuantidade() { adicionando = null }

    fun confirmarQuantidade(quantidade: Double) {
        val (produto, indice) = adicionando ?: return
        if (indice != null) itens[indice] = itens[indice].copy(quantidade = quantidade)
        else {
            val existente = itens.indexOfFirst { it.produto.id == produto.id }
            if (existente >= 0) itens[existente] = itens[existente].copy(quantidade = itens[existente].quantidade + quantidade)
            else itens.add(0, RequisicaoRepository.Item(produto, quantidade))
        }
        adicionando = null
        codigo = ""
        pedidoAtual = null // mudou o conteúdo: é uma nova requisição
    }

    fun remover(indice: Int) { itens.removeAt(indice); pedidoAtual = null }

    fun alterouCabecalho() { pedidoAtual = null }

    fun revisar() {
        val d = destino ?: run { erro = "Escolha o destino."; return }
        val m = motivo ?: run { erro = "Escolha o motivo."; return }
        if (itens.isEmpty()) { erro = "Adicione pelo menos um produto."; return }
        erro = null
        val pedido = pedidoAtual ?: RequisicaoRepository.Pedido(
            marcador = dep.requisicoes.novoMarcador(),
            destino = d,
            motivo = m,
            motivoTexto = m.descricao.orEmpty(),
            observacao = observacao,
            itens = itens.toList(),
        ).also { pedidoAtual = it }
        envio = Envio.Resumo(pedido)
    }

    fun enviar(pedido: RequisicaoRepository.Pedido) {
        envio = Envio.Enviando
        viewModelScope.launch {
            envio = try {
                when (val r = dep.requisicoes.enviar(pedido)) {
                    is RequisicaoRepository.Resultado.Gravada -> Envio.Sucesso(pedido, r.requisicaoId, r.status, r.jaExistia)
                    is RequisicaoRepository.Resultado.Falhou -> Envio.Falha(pedido, r.mensagem, r.incerta, r.diagnostico)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                sessaoExpirada = e is ApiException && e.sessaoExpirada
                Envio.Falha(pedido, e.mensagemUsuario(), incerta = true)
            }
        }
    }

    fun fecharEnvio() {
        if (envio is Envio.Sucesso) {
            itens.clear()
            observacao = ""
            pedidoAtual = null
        }
        envio = null
    }
}
