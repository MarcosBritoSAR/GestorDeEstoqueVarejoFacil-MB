package br.com.cdb.gestaoestoque.data

/**
 * Login e identificação do usuário no Varejo Fácil.
 * Depois do POST /auth, o app pergunta "quem sou eu" (GET /v1/eumesmo, a mesma chamada que o
 * sistema web do Varejo Fácil faz) e busca o funcionário vinculado ao usuário
 * (GET /v1/pessoa/usuarios/{id} -> funcionarioId), usado como emissor dos ajustes e
 * solicitante das requisições. Nada é digitado à mão.
 */
class ContaRepository(private val api: VarejoApi, private val sessao: SessaoStore) {

    suspend fun entrar(url: String, lojaId: Long, usuario: String, senha: String, lembrarSenha: Boolean) {
        api.entrar(url, lojaId, usuario, senha, lembrarSenha)
        sessao.servidorToken = null
        identificar()
    }

    /** Atualiza id, nome e funcionário do usuário logado. Falhas aqui não impedem o uso. */
    suspend fun identificar(): EuMesmo? {
        val eu = try {
            api.objeto<EuMesmo>("/v1/eumesmo", "identificação do usuário")
        } catch (e: ApiException) {
            if (e.sessaoExpirada) throw e
            return null
        }
        sessao.usuarioId = eu.id
        sessao.usuarioNome = eu.nome?.takeIf { it.isNotBlank() } ?: eu.username ?: sessao.usuario
        val pessoa = try {
            api.objeto<UsuarioPessoa>("/v1/pessoa/usuarios/${eu.id}", "funcionário do usuário")
        } catch (e: ApiException) {
            if (e.sessaoExpirada) throw e
            null
        }
        if (pessoa?.funcionarioId != null && pessoa.funcionarioId > 0) sessao.funcionarioId = pessoa.funcionarioId
        return eu
    }

    suspend fun funcionario(id: Long): Funcionario? =
        try {
            api.objeto<Funcionario>("/v1/pessoa/funcionarios/$id", "funcionário")
        } catch (e: ApiException) {
            if (e.sessaoExpirada) throw e
            null
        }
}
