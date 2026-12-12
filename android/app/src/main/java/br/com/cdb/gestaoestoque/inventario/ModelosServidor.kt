package br.com.cdb.gestaoestoque.inventario

import kotlinx.serialization.Serializable

// Modelos da API do servidor central do inventário (pasta "servidor" do projeto).

@Serializable
data class ResumoInventario(
    val id: Long,
    val nome: String,
    val observacao: String? = null,
    val status: String,
    val abertoEm: String? = null,
    val abertoPor: String? = null,
    val encerradoEm: String? = null,
    val encerradoPor: String? = null,
    val canceladoEm: String? = null,
    val canceladoPor: String? = null,
    val motivoCancelamento: String? = null,
    val produtosContados: Int = 0,
    val unidadesContadas: Double = 0.0,
    val participantes: Int = 0,
    val celulares: Int = 0,
    val registros: Int = 0,
    val ultimaSincronizacao: String? = null,
)

@Serializable
data class InventarioAtual(
    val inventario: ResumoInventario? = null,
    val participando: Boolean = false,
    val admin: Boolean = false,
)

@Serializable
data class SessaoServidor(val token: String, val expiraEm: String? = null, val usuario: UsuarioServidor)

@Serializable
data class UsuarioServidor(val id: Long, val nome: String, val admin: Boolean = false)

@Serializable
data class CodigoEnvio(val id: String? = null, val tipo: String? = null, val fator: Double? = null)

@Serializable
data class ItemEnvio(
    val uuid: String,
    val tipo: String = "CONTAGEM",
    val estornaUuid: String? = null,
    val produtoId: Long? = null,
    val descricao: String? = null,
    val codigoInterno: String? = null,
    val unidade: String? = null,
    val eanLido: String? = null,
    val eanExportacao: String? = null,
    val fator: Double? = null,
    val quantidadeLida: Double? = null,
    val codigos: List<CodigoEnvio>? = null,
    val lidoEm: String? = null,
)

@Serializable
data class LoteEnvio(val itens: List<ItemEnvio>, val pendentes: Int)

@Serializable
data class ResultadoEnvio(
    val uuid: String,
    val status: String,
    val motivo: String? = null,
    val produtoId: Long? = null,
    val quantidade: Double? = null,
    val totalProduto: Double? = null,
)

@Serializable
data class RespostaEnvio(val inventario: ResumoInventario, val resultados: List<ResultadoEnvio>)

@Serializable
data class Movimentacao(
    val id: Long,
    val uuid: String,
    val tipo: String,
    val produtoId: Long,
    val descricao: String? = null,
    val eanLido: String? = null,
    val fator: Double = 1.0,
    val quantidadeLida: Double = 0.0,
    val quantidade: Double = 0.0,
    val usuario: String? = null,
    val dispositivo: String? = null,
    val recebidoEm: String? = null,
)

@Serializable
data class ProdutoRecente(
    val produtoId: Long,
    val descricao: String? = null,
    val ean: String? = null,
    val quantidade: Double = 0.0,
    val registros: Int = 0,
    val ultimaEm: String? = null,
)

@Serializable
data class Participante(
    val usuarioId: Long,
    val usuario: String,
    val dispositivoId: String,
    val dispositivo: String? = null,
    val entrouEm: String? = null,
    val ultimoContatoEm: String? = null,
    val ultimoEnvioEm: String? = null,
    val pendentes: Int = 0,
    val registros: Int = 0,
)

@Serializable
data class Painel(
    val inventario: ResumoInventario,
    val ultimasMovimentacoes: List<Movimentacao> = emptyList(),
    val produtosRecentes: List<ProdutoRecente> = emptyList(),
    val participantes: List<Participante> = emptyList(),
    val recusadas: Int = 0,
)

@Serializable
data class ProdutoContado(
    val produtoId: Long,
    val descricao: String? = null,
    val codigoInterno: String? = null,
    val ean: String? = null,
    val unidade: String? = null,
    val quantidade: Double = 0.0,
    val registros: Int = 0,
    val ultimaEm: String? = null,
)

@Serializable
data class ListaProdutosContados(val total: Int = 0, val itens: List<ProdutoContado> = emptyList())

@Serializable
data class RegistroHistorico(
    val id: Long,
    val uuid: String,
    val tipo: String,
    val estornaUuid: String? = null,
    val eanLido: String? = null,
    val fator: Double = 1.0,
    val quantidadeLida: Double = 0.0,
    val quantidade: Double = 0.0,
    val usuarioId: Long? = null,
    val usuario: String? = null,
    val dispositivoId: String? = null,
    val dispositivo: String? = null,
    val lidoEm: String? = null,
    val recebidoEm: String? = null,
    val desfeita: Boolean = false,
)

@Serializable
data class DetalheProdutoContado(
    val produtoId: Long,
    val descricao: String? = null,
    val codigoInterno: String? = null,
    val ean: String? = null,
    val codigos: List<CodigoEnvio> = emptyList(),
    val unidade: String? = null,
    val quantidade: Double = 0.0,
    val historico: List<RegistroHistorico> = emptyList(),
    val funcionarios: List<String> = emptyList(),
    val dispositivos: List<String> = emptyList(),
)

@Serializable
data class NaoExportado(val produtoId: Long, val descricao: String? = null, val quantidade: Double? = null, val motivo: String)

@Serializable
data class Exportacao(
    val exportacaoId: Long,
    val nomeArquivo: String,
    val formato: String,
    val formatoDescricao: String,
    val tipoImportacao: String,
    val geradoEm: String,
    val produtosExportados: Int,
    val naoExportados: List<NaoExportado> = emptyList(),
    val sha256: String,
    val linkTemporario: String,
    val linkExpiraEm: String,
)

@Serializable
data class ArquivoGerado(
    val id: Long,
    val formato: String,
    val nomeArquivo: String,
    val produtosExportados: Int,
    val naoExportados: Int,
    val sha256: String,
    val geradoEm: String,
    val geradoPor: String? = null,
)

@Serializable
data class ListaArquivos(val arquivos: List<ArquivoGerado> = emptyList())

@Serializable
data class LinkArquivo(val linkTemporario: String, val linkExpiraEm: String)

@Serializable
data class ListaInventarios(val inventarios: List<ResumoInventario> = emptyList())

@Serializable
data class FormatoColetor(val id: String, val descricao: String, val codigoVarejo: Int)

@Serializable
data class ListaFormatos(val padrao: String, val formatos: List<FormatoColetor>)

@Serializable
data class CelularPendente(val usuario: String? = null, val dispositivo: String? = null, val pendentes: Int = 0, val ultimoContatoEm: String? = null)

@Serializable
data class RespostaEncerrar(val inventario: ResumoInventario, val avisos: List<CelularPendente> = emptyList(), val totaisCorrigidos: Int = 0)

@Serializable
data class ErroServidor(val erro: String? = null, val codigo: String? = null, val celulares: List<CelularPendente> = emptyList())

class ServidorException(
    message: String,
    val status: Int? = null,
    val codigo: String? = null,
    val celulares: List<CelularPendente> = emptyList(),
    /** Sem conexão com o servidor (Wi-Fi, servidor desligado...): pode tentar de novo. */
    val semConexao: Boolean = false,
    /** Corpo JSON da resposta de erro (detalhes como trava e resumo da conferência). */
    val corpo: String? = null,
) : Exception(message)
