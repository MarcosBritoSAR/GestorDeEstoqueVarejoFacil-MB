package br.com.cdb.gestaoestoque.data

import kotlinx.serialization.Serializable

// Modelos da API do Varejo Fácil (somente os campos usados pelo app).
// Campos desconhecidos são ignorados na leitura do JSON.

@Serializable
data class Produto(
    val id: Long,
    val codigoInterno: String? = null,
    val descricao: String? = null,
    val descricaoReduzida: String? = null,
    val unidadeDeVenda: String? = null,
)

@Serializable
data class CodigoAuxiliar(
    val id: String? = null,
    val produtoId: Long? = null,
    val tipo: String? = null,
    /** Quantas unidades o código representa (ex.: caixa com 12 = 12). */
    val fator: Double? = null,
)

@Serializable
data class SaldoEstoque(
    val lojaId: Long? = null,
    val produtoId: Long? = null,
    val localId: Long? = null,
    val saldo: Double? = null,
)

@Serializable
data class LocalEstoque(
    val id: Long,
    val descricao: String? = null,
    val bloqueio: Boolean? = null,
    val avaria: Boolean? = null,
    val tipoDeEstoque: String? = null,
)

@Serializable
data class TipoAjusteEstoque(
    val id: Long,
    val descricao: String? = null,
    val tipo: String? = null,
    val tipoDeOperacao: String? = null,
)

@Serializable
data class AjusteEstoque(
    val id: Long? = null,
    val lojaId: Long? = null,
    val localId: Long? = null,
    val dataDaMovimentacao: String? = null,
    val observacao: String? = null,
    val funcionarioId: Long? = null,
    val tipoDeOperacao: String? = null,
    val tipoDeAjusteId: Long? = null,
    val idExterno: String? = null,
    val itens: List<ItemAjusteEstoque> = emptyList(),
)

@Serializable
data class ItemAjusteEstoque(
    val id: Long? = null,
    val produtoId: Long? = null,
    val quantidade: Double? = null,
)

/** Motivo de requisição cadastrado no Varejo Fácil (GET /v1/estoque/motivos-requisicao). */
@Serializable
data class MotivoRequisicao(
    val id: Long,
    val descricao: String? = null,
    val ativo: Boolean? = null,
)

@Serializable
data class RequisicaoMercadoria(
    val id: Long? = null,
    val dataTransferencia: String? = null,
    val dataRegistro: String? = null,
    val tipo: String? = null,
    val status: String? = null,
    val modelo: String? = null,
    val lojaId: Long? = null,
    val localOrigemId: Long? = null,
    val localDestinoId: Long? = null,
    val solicitanteId: Long? = null,
    val motivoRequisicaoId: Long? = null,
    val observacaoGeral: String? = null,
    val total: Double? = null,
    val itens: List<ItemRequisicao> = emptyList(),
)

@Serializable
data class ItemRequisicao(
    val id: Long? = null,
    val quantidadeTransferida: Double? = null,
    val produtoId: Long? = null,
    val observacao: String? = null,
    // Custos do item: o próprio Varejo Fácil envia estes campos ao gravar a requisição pela tela
    // (custo = quantidade × custo médio). Sem eles a API responde HTTP 500.
    val custoMedio: Double? = null,
    val custoReposicao: Double? = null,
    val custoFiscal: Double? = null,
    val custo: Double? = null,
)

/** GET /v1/produto/produtos/{id}/custos (um por loja). */
@Serializable
data class CustoProduto(
    val lojaId: Long? = null,
    val produtoId: Long? = null,
    val custoReposicao: Double? = null,
    val custoMedio: Double? = null,
    val custoFiscal: Double? = null,
)

/** Usuário logado (GET /v1/eumesmo — a mesma chamada que o sistema web do Varejo Fácil faz). */
@Serializable
data class EuMesmo(
    val id: Long,
    val nome: String? = null,
    val username: String? = null,
    val permissoes: List<String> = emptyList(),
)

@Serializable
data class UsuarioPessoa(
    val id: Long? = null,
    val funcionarioId: Long? = null,
    val nome: String? = null,
)

@Serializable
data class Funcionario(
    val id: Long,
    val nome: String? = null,
)

// ---------- Modelos usados pelas telas ----------

/** Produto identificado pelo código lido ou digitado. */
data class ProdutoIdentificado(
    val id: Long,
    val descricao: String,
    val codigoInterno: String?,
    val unidade: String?,
    /** Código lido/digitado (como veio). */
    val codigoLido: String,
    /** Código auxiliar correspondente ao lido (com o fator da embalagem). */
    val codigoCorrespondente: CodigoAuxiliar?,
    val codigos: List<CodigoAuxiliar>,
) {
    /** Fator da embalagem do código lido (1 = unidade). */
    val fator: Double get() = codigoCorrespondente?.fator?.takeIf { it > 0 } ?: 1.0

    /** Código de barras exibido (o lido, se for do produto; senão o principal). */
    val codigoBarras: String? get() = codigoCorrespondente?.id ?: eanUnitario

    /** EAN numérico de fator 1 (unidade): é o que vai no arquivo do coletor. */
    val eanUnitario: String?
        get() {
            val unitarios = codigos.filter { (it.fator ?: 1.0) == 1.0 && it.id?.all { c -> c.isDigit() } == true && (it.id.length in 8..14) }
            return (unitarios.firstOrNull { it.tipo == "EAN" } ?: unitarios.firstOrNull())?.id
        }
}

sealed interface ResultadoBusca {
    data class Encontrado(val produto: ProdutoIdentificado) : ResultadoBusca
    data class Varios(val produtos: List<ProdutoIdentificado>) : ResultadoBusca
    data class NaoEncontrado(val mensagem: String) : ResultadoBusca
}

/** Erro de comunicação com a API, já com mensagem para o usuário. */
class ApiException(
    message: String,
    val httpStatus: Int? = null,
    val sessaoExpirada: Boolean = false,
    /** Envio interrompido sem resposta: a operação pode ou não ter sido gravada. */
    val semResposta: Boolean = false,
) : Exception(message)
