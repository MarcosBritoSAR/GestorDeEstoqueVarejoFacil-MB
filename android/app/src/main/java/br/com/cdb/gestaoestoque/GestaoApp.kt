package br.com.cdb.gestaoestoque

import android.app.Application
import br.com.cdb.gestaoestoque.data.AjusteRepository
import br.com.cdb.gestaoestoque.data.ContaRepository
import br.com.cdb.gestaoestoque.data.ProdutoRepository
import br.com.cdb.gestaoestoque.data.RequisicaoRepository
import br.com.cdb.gestaoestoque.data.SessaoStore
import br.com.cdb.gestaoestoque.data.VarejoApi
import br.com.cdb.gestaoestoque.inventario.Coletor
import br.com.cdb.gestaoestoque.inventario.FilaLocal
import br.com.cdb.gestaoestoque.inventario.ServidorApi
import br.com.cdb.gestaoestoque.recebimento.NotaRepository
import br.com.cdb.gestaoestoque.recebimento.RecebimentoLocal
import br.com.cdb.gestaoestoque.recebimento.RecebimentoRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

/** Monta as dependências do app uma única vez. */
class GestaoApp : Application() {
    val dependencias: Dependencias by lazy { Dependencias(this) }

    override fun onCreate() {
        super.onCreate()
        // A fila do inventário começa a sincronizar assim que o app abre (inclusive após um travamento).
        dependencias.coletor.iniciar()
        // Recebimento: quantidades confirmadas sem rede são enviadas assim que a conexão volta.
        dependencias.recebimento.iniciar()
    }
}

class Dependencias(app: Application) {
    /** Escopo do app inteiro: o envio da fila continua mesmo trocando de tela. */
    val escopo = CoroutineScope(SupervisorJob())
    val sessao = SessaoStore(app)
    val api = VarejoApi(sessao)
    val conta = ContaRepository(api, sessao)
    val produtos = ProdutoRepository(api, sessao)
    val ajustes = AjusteRepository(api, sessao)
    val requisicoes = RequisicaoRepository(api, sessao)
    val servidor = ServidorApi(sessao, api)
    val fila = FilaLocal(app)
    val coletor = Coletor(fila, servidor, produtos, escopo)
    val notas = NotaRepository(api)
    val recebimentoLocal = RecebimentoLocal(app)
    val recebimento = RecebimentoRepository(servidor, notas, recebimentoLocal, escopo)
}
