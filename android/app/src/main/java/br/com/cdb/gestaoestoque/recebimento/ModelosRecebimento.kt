package br.com.cdb.gestaoestoque.recebimento

import kotlinx.serialization.Serializable

// ---------------------------------------------------------------------------------------------
// Varejo Fácil — GET /v1/compra/notas-fiscais (lista, já com os itens) e /v1/compra/notas-fiscais/{id}.
// Só os campos usados. Conferido na API da loja em 12/12/2026:
//  - itens NÃO cadastrados (nota INCONSISTENTE) vêm sem produtoId, sem descrição e sem EAN;
//  - quantidade = embalagens; quantidadeDeItensNaUnidade = itens por embalagem (0 se não vinculado);
//  - notas ainda não lançadas (PENDENTE_ENTREGA, INCONSISTENTE) não têm dataOperacao (entrada).
// ---------------------------------------------------------------------------------------------

@Serializable
data class NotaFiscalVf(
    val id: Long,
    val lojaId: Long? = null,
    val fornecedorId: Long? = null,
    val numeroNota: String? = null,
    val serie: String? = null,
    val chaveDaNfe: String? = null,
    val descricaoDaPessoa: String? = null,
    val documentoDaPessoa: String? = null,
    val dataEmissao: String? = null,
    val dataOperacao: String? = null,
    val situacao: String? = null,
    val tipoDeOperacao: String? = null,
    val atualizaEstoque: Boolean? = null,
    val valorDoDocumento: Double? = null,
    val valorTotalDosItens: Double? = null,
    val itens: List<ItemNotaFiscalVf> = emptyList(),
)

@Serializable
data class ItemNotaFiscalVf(
    val id: Long? = null,
    val produtoId: Long? = null,
    val produtoDescricao: String? = null,
    val sequencial: Int? = null,
    val unidadeDeMedida: String? = null,
    val quantidadeDeItensNaUnidade: Double? = null,
    val quantidade: Double? = null,
    val quantidadeCompleta: Double? = null,
    val valorDaEmbalagem: Double? = null,
    val valorTotalDoItem: Double? = null,
    val ncm: String? = null,
)

// ---------------------------------------------------------------------------------------------
// Servidor central — /api/conferencias
// ---------------------------------------------------------------------------------------------

@Serializable
data class NotaEnvio(
    val id: Long,
    val numeroNota: String,
    val serie: String? = null,
    val chave: String? = null,
    val fornecedorId: Long? = null,
    val fornecedor: String? = null,
    val cnpj: String? = null,
    val dataEmissao: String? = null,
    val dataEntrada: String? = null,
    val situacao: String? = null,
    val valorTotal: Double? = null,
)

@Serializable
data class ItemEnvioConferencia(
    val sequencial: Int,
    val itemVfId: Long? = null,
    val produtoId: Long? = null,
    val descricao: String? = null,
    val codigoInterno: String? = null,
    val ean: String? = null,
    val eans: List<String> = emptyList(),
    val unidade: String? = null,
    val ncm: String? = null,
    val qtdEmbalagens: Double = 0.0,
    val itensPorEmbalagem: Double = 1.0,
    val previsto: Double,
    val valorUnitario: Double? = null,
    val cadastrado: Boolean = true,
)

@Serializable
data class PedidoIniciar(val nota: NotaEnvio, val itens: List<ItemEnvioConferencia>, val assumir: Boolean = false)

@Serializable
data class Trava(
    val usuarioId: Long? = null,
    val usuario: String? = null,
    val dispositivoId: String? = null,
    val dispositivo: String? = null,
    val ate: String? = null,
)

@Serializable
data class CabecalhoConferencia(
    val id: Long,
    val notaId: Long,
    val numeroNota: String,
    val serie: String? = null,
    val chave: String? = null,
    val fornecedorId: Long? = null,
    val fornecedor: String? = null,
    val cnpj: String? = null,
    val dataEmissao: String? = null,
    val dataEntrada: String? = null,
    val situacaoVf: String? = null,
    val valorTotal: Double? = null,
    val status: String,
    val versao: Long = 0,
    val iniciadaEm: String? = null,
    val iniciadaPor: String? = null,
    val finalizadaEm: String? = null,
    val finalizadaPor: String? = null,
    val reaberturas: Int = 0,
    val atualizadaEm: String? = null,
    val trava: Trava? = null,
) {
    val finalizada: Boolean get() = status == "FINALIZADA"
}

@Serializable
data class ItemConferencia(
    val sequencial: Int,
    val itemVfId: Long? = null,
    val produtoId: Long? = null,
    val descricao: String? = null,
    val descricaoXml: String? = null,
    val codigoInterno: String? = null,
    val ean: String? = null,
    val eans: List<String> = emptyList(),
    val eanXml: String? = null,
    val codigoFornecedor: String? = null,
    val unidade: String? = null,
    val unidadeXml: String? = null,
    val ncm: String? = null,
    val qtdEmbalagens: Double = 0.0,
    val itensPorEmbalagem: Double = 1.0,
    val previsto: Double = 0.0,
    val valorUnitario: Double? = null,
    val cadastrado: Boolean = true,
    val foraDaNota: Boolean = false,
    val conferido: Double = 0.0,
    val registros: Int = 0,
    val ultimaEm: String? = null,
    val status: String? = null,
) {
    /** Descrição para mostrar: a do Varejo Fácil; se o item não está cadastrado, a do XML. */
    val nome: String
        get() = descricao?.takeIf { it.isNotBlank() }
            ?: descricaoXml?.takeIf { it.isNotBlank() }?.let { "$it (XML)" }
            ?: "Item $sequencial não cadastrado no Varejo Fácil${ncm?.let { " • NCM $it" } ?: ""}"

    /** Todos os códigos que identificam o item na leitura (EANs do produto e do XML). */
    val codigos: List<String> get() = (eans + listOfNotNull(ean, eanXml)).filter { it.isNotBlank() }.distinct()
}

@Serializable
data class ResumoConferencia(
    val itens: Int = 0,
    val ok: Int = 0,
    val pendentes: Int = 0,
    val parciais: Int = 0,
    val excesso: Int = 0,
    val foraDaNota: Int = 0,
    val naoCadastrados: Int = 0,
    val unidadesPrevistas: Double = 0.0,
    val unidadesConferidas: Double = 0.0,
    val faltante: Double = 0.0,
    val excedente: Double = 0.0,
    val valorFaltante: Double = 0.0,
    val valorExcedente: Double = 0.0,
    val itensComFalta: Int = 0,
    val itensComExcesso: Int = 0,
    val divergencias: Int = 0,
    val confere: Boolean = true,
)

@Serializable
data class ResumoFinalizacao(
    val id: Long,
    val numero: Int,
    val finalizadaEm: String? = null,
    val finalizadaPor: String? = null,
    val observacao: String? = null,
    val comDivergencia: Boolean = false,
)

@Serializable
data class DetalheConferencia(
    val conferencia: CabecalhoConferencia,
    val souDono: Boolean = false,
    val criada: Boolean? = null,
    val itens: List<ItemConferencia> = emptyList(),
    val resumo: ResumoConferencia = ResumoConferencia(),
    val participantes: List<String> = emptyList(),
    val finalizacoes: List<ResumoFinalizacao> = emptyList(),
    val finalizacao: Finalizacao? = null,
)

@Serializable
data class Finalizacao(
    val conferencia: CabecalhoConferencia,
    val numero: Int,
    val finalizadaEm: String? = null,
    val finalizadaPor: String? = null,
    val observacao: String? = null,
    val comDivergencia: Boolean = false,
    val resumo: ResumoConferencia = ResumoConferencia(),
    val itens: List<ItemConferencia> = emptyList(),
    val participantes: List<String> = emptyList(),
)

@Serializable
data class EventoEnvio(
    val uuid: String,
    val sequencial: Int? = null,
    val tipo: String = "SOMA",
    val quantidade: Double,
    val codigoLido: String? = null,
    val lidoEm: String? = null,
    val extra: ItemExtra? = null,
)

@Serializable
data class ItemExtra(
    val produtoId: Long? = null,
    val descricao: String? = null,
    val ean: String? = null,
    val codigoInterno: String? = null,
    val unidade: String? = null,
)

@Serializable
data class LoteEventos(val eventos: List<EventoEnvio>)

@Serializable
data class ResultadoEvento(
    val uuid: String,
    val status: String,
    val sequencial: Int? = null,
    val conferido: Double? = null,
    val motivo: String? = null,
)

@Serializable
data class RespostaEventos(val resultados: List<ResultadoEvento> = emptyList(), val conferencia: CabecalhoConferencia? = null)

@Serializable
data class SituacaoNota(
    val notaId: Long,
    val conferenciaId: Long,
    val status: String,
    val trava: Trava? = null,
    val finalizadaPor: String? = null,
    val finalizadaEm: String? = null,
    val comDivergencia: Boolean? = null,
    val itens: Int = 0,
    val itensIniciados: Int = 0,
)

@Serializable
data class ListaSituacao(val notas: List<SituacaoNota> = emptyList())

@Serializable
data class ItemHistorico(
    val conferencia: CabecalhoConferencia,
    val resumo: ResumoConferencia = ResumoConferencia(),
    val ultimaFinalizacaoComDivergencia: Boolean? = null,
)

@Serializable
data class ListaConferencias(val total: Int = 0, val conferencias: List<CabecalhoConferenciaComResumo> = emptyList())

/** Linha do histórico: o servidor devolve o cabeçalho "achatado" com o resumo. */
@Serializable
data class CabecalhoConferenciaComResumo(
    val id: Long,
    val notaId: Long,
    val numeroNota: String,
    val serie: String? = null,
    val fornecedor: String? = null,
    val cnpj: String? = null,
    val dataEmissao: String? = null,
    val status: String,
    val iniciadaPor: String? = null,
    val finalizadaEm: String? = null,
    val finalizadaPor: String? = null,
    val reaberturas: Int = 0,
    val atualizadaEm: String? = null,
    val trava: Trava? = null,
    val resumo: ResumoConferencia = ResumoConferencia(),
    val ultimaFinalizacaoComDivergencia: Boolean? = null,
)

@Serializable
data class ItemXmlEnvio(val sequencial: Int, val descricao: String? = null, val ean: String? = null, val unidade: String? = null, val codigoFornecedor: String? = null)

@Serializable
data class PedidoXml(val chave: String? = null, val itens: List<ItemXmlEnvio>)

@Serializable
data class EventoHistorico(
    val uuid: String,
    val tipo: String,
    val quantidade: Double = 0.0,
    val delta: Double = 0.0,
    val totalApos: Double = 0.0,
    val codigoLido: String? = null,
    val usuario: String? = null,
    val dispositivo: String? = null,
    val lidoEm: String? = null,
    val recebidoEm: String? = null,
)

@Serializable
data class HistoricoItem(val item: ItemConferencia, val eventos: List<EventoHistorico> = emptyList())

@Serializable
data class ErroConferencia(
    val erro: String? = null,
    val codigo: String? = null,
    val trava: Trava? = null,
    val conferenciaId: Long? = null,
    val resumo: ResumoConferencia? = null,
    val versao: Long? = null,
)
