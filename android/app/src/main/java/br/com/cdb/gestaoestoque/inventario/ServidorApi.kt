package br.com.cdb.gestaoestoque.inventario

import br.com.cdb.gestaoestoque.data.ApiException
import br.com.cdb.gestaoestoque.data.SessaoStore
import br.com.cdb.gestaoestoque.data.VarejoApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Comunicação com o servidor central do inventário (rede da loja).
 * Entrada: o app manda ao servidor o token do Varejo Fácil; o servidor confere no próprio
 * Varejo Fácil quem é o usuário e devolve uma sessão. Senhas nunca vão para o servidor.
 */
class ServidorApi(private val sessao: SessaoStore, private val varejo: VarejoApi) {

    val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true; encodeDefaults = false; explicitNulls = false }

    private val http = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(40, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    private val trava = Mutex()

    val configurado: Boolean get() = !sessao.servidorUrl.isNullOrBlank()

    private fun base(): String = sessao.servidorUrl?.takeIf { it.isNotBlank() }
        ?: throw ServidorException("Configure o endereço do servidor do inventário em Configurações.")

    // ---------------------------------------------------------------- sessão

    private suspend fun garantirSessao(forcar: Boolean = false): String = trava.withLock {
        val atual = sessao.servidorToken
        if (!forcar && !atual.isNullOrBlank()) return@withLock atual
        val tokenVarejo = try {
            varejo.tokenConferido()
        } catch (e: ApiException) {
            throw ServidorException(e.message ?: "Entre novamente no Varejo Fácil.", e.httpStatus, if (e.sessaoExpirada) "VAREJO" else null, semConexao = !e.sessaoExpirada)
        }
        val corpo = buildJsonObject {
            put("tokenVarejo", tokenVarejo)
            put("dispositivoId", sessao.dispositivoId)
            put("dispositivoNome", sessao.dispositivoNome)
        }.toString()
        val texto = executar("POST", "/api/sessao", corpo, null)
        val s = json.decodeFromString(SessaoServidor.serializer(), texto)
        sessao.servidorToken = s.token
        sessao.servidorAdmin = s.usuario.admin
        s.token
    }

    // ---------------------------------------------------------------- HTTP

    /** Chamada autenticada genérica (usada também pelo módulo de Recebimento). */
    internal suspend fun <T> chamar(metodo: String, caminho: String, corpo: String?, tipo: KSerializer<T>): T = withContext(Dispatchers.IO) {
        var token = garantirSessao()
        val texto = try {
            executar(metodo, caminho, corpo, token)
        } catch (e: ServidorException) {
            if (e.status != 401) throw e
            token = garantirSessao(forcar = true)
            executar(metodo, caminho, corpo, token)
        }
        try {
            json.decodeFromString(tipo, texto)
        } catch (e: Exception) {
            throw ServidorException("Resposta inesperada do servidor do inventário.")
        }
    }

    private fun executar(metodo: String, caminho: String, corpo: String?, token: String?): String {
        val url = (base() + caminho).toHttpUrlOrNull() ?: throw ServidorException("Endereço do servidor inválido: ${base()}")
        val req = Request.Builder().url(url).header("accept", "application/json").apply {
            if (token != null) header("authorization", "Bearer $token")
            when (metodo) {
                "POST" -> post((corpo ?: "{}").toRequestBody("application/json".toMediaType()))
                else -> get()
            }
        }.build()
        val resp = try {
            http.newCall(req).execute()
        } catch (e: IOException) {
            throw ServidorException("Sem conexão com o servidor do inventário (${base()}). Confira o Wi-Fi da loja.", semConexao = true)
        }
        resp.use { r ->
            val texto = r.body?.string().orEmpty()
            if (r.isSuccessful) return texto
            val erro = runCatching { json.decodeFromString(ErroServidor.serializer(), texto) }.getOrNull()
            throw ServidorException(erro?.erro ?: "O servidor respondeu HTTP ${r.code}.", r.code, erro?.codigo, erro?.celulares.orEmpty(), semConexao = r.code >= 500, corpo = texto)
        }
    }

    private fun bytes(caminho: String, token: String): Pair<ByteArray, String?> {
        val url = (base() + caminho).toHttpUrlOrNull() ?: throw ServidorException("Endereço do servidor inválido.")
        val req = Request.Builder().url(url).header("authorization", "Bearer $token").build()
        val resp = try { http.newCall(req).execute() } catch (e: IOException) {
            throw ServidorException("Sem conexão com o servidor do inventário.", semConexao = true)
        }
        resp.use { r ->
            if (!r.isSuccessful) throw ServidorException("Não foi possível baixar o arquivo (HTTP ${r.code}).", r.code)
            return (r.body?.bytes() ?: ByteArray(0)) to r.header("x-sha256")
        }
    }

    // ---------------------------------------------------------------- operações

    suspend fun saude(): Boolean = withContext(Dispatchers.IO) {
        runCatching { executar("GET", "/api/saude", null, null) }.isSuccess
    }

    /** Força uma nova sessão (após trocar de usuário ou de servidor). */
    suspend fun entrar(): UsuarioServidor = withContext(Dispatchers.IO) {
        garantirSessao(forcar = true)
        UsuarioServidor(sessao.usuarioId ?: 0, sessao.usuarioNome.orEmpty(), sessao.servidorAdmin)
    }

    suspend fun atual(): InventarioAtual = chamar("GET", "/api/inventarios/atual", null, InventarioAtual.serializer()).also {
        sessao.servidorAdmin = it.admin
    }

    suspend fun criar(nome: String, observacao: String?): ResumoInventario =
        chamar("POST", "/api/inventarios", buildJsonObject { put("nome", nome); if (!observacao.isNullOrBlank()) put("observacao", observacao) }.toString(), ResumoInventario.serializer())

    suspend fun participar(id: Long): ResumoInventario = chamar("POST", "/api/inventarios/$id/participar", "{}", ResumoInventario.serializer())

    suspend fun enviar(id: Long, itens: List<ItemEnvio>, pendentes: Int): RespostaEnvio =
        chamar("POST", "/api/inventarios/$id/contagens", json.encodeToString(LoteEnvio.serializer(), LoteEnvio(itens, pendentes)), RespostaEnvio.serializer())

    suspend fun informarPendentes(id: Long, pendentes: Int) {
        chamar("POST", "/api/inventarios/$id/pendentes", "{\"pendentes\":$pendentes}", kotlinx.serialization.json.JsonObject.serializer())
    }

    suspend fun painel(id: Long): Painel = chamar("GET", "/api/inventarios/$id/painel", null, Painel.serializer())

    suspend fun resumo(id: Long): ResumoInventario = chamar("GET", "/api/inventarios/$id", null, ResumoInventario.serializer())

    suspend fun produtos(id: Long, busca: String, inicio: Int = 0): ListaProdutosContados =
        chamar("GET", "/api/inventarios/$id/produtos?busca=${URLEncoder.encode(busca, "UTF-8")}&start=$inicio&count=100", null, ListaProdutosContados.serializer())

    suspend fun produto(id: Long, produtoId: Long): DetalheProdutoContado =
        chamar("GET", "/api/inventarios/$id/produtos/$produtoId", null, DetalheProdutoContado.serializer())

    suspend fun encerrar(id: Long, forcar: Boolean): RespostaEncerrar =
        chamar("POST", "/api/inventarios/$id/encerrar", "{\"forcar\":$forcar}", RespostaEncerrar.serializer())

    suspend fun cancelar(id: Long, motivo: String): ResumoInventario =
        chamar("POST", "/api/inventarios/$id/cancelar", buildJsonObject { put("motivo", motivo) }.toString(), ResumoInventario.serializer())

    suspend fun historico(): List<ResumoInventario> = chamar("GET", "/api/inventarios", null, ListaInventarios.serializer()).inventarios

    suspend fun formatos(): ListaFormatos = withContext(Dispatchers.IO) {
        json.decodeFromString(ListaFormatos.serializer(), executar("GET", "/api/formatos", null, null))
    }

    suspend fun gerarArquivo(id: Long, formato: String): Exportacao =
        chamar("POST", "/api/inventarios/$id/arquivo", buildJsonObject { put("formato", formato) }.toString(), Exportacao.serializer())

    suspend fun arquivos(id: Long): List<ArquivoGerado> = chamar("GET", "/api/inventarios/$id/arquivos", null, ListaArquivos.serializer()).arquivos

    suspend fun novoLink(exportacaoId: Long): LinkArquivo = chamar("POST", "/api/arquivos/$exportacaoId/link", "{}", LinkArquivo.serializer())

    suspend fun baixar(exportacaoId: Long): Pair<ByteArray, String?> = withContext(Dispatchers.IO) {
        val token = garantirSessao()
        try {
            bytes("/api/arquivos/$exportacaoId/download", token)
        } catch (e: ServidorException) {
            if (e.status != 401) throw e
            bytes("/api/arquivos/$exportacaoId/download", garantirSessao(forcar = true))
        }
    }

    fun linkCompleto(relativo: String): String = base() + relativo

    companion object {
        /** "192.168.0.10" -> "http://192.168.0.10:3010" ; mantém o que já vier completo. */
        fun normalizarUrl(entrada: String): String {
            var u = entrada.trim().trimEnd('/')
            if (u.isEmpty()) return u
            if (!u.startsWith("http://") && !u.startsWith("https://")) u = "http://$u"
            val url = u.toHttpUrlOrNull() ?: throw ServidorException("Endereço inválido.")
            val semPorta = !Regex("^https?://[^/]+:\\d+").containsMatchIn(u)
            return if (semPorta && url.scheme == "http") "http://${url.host}:3010" else u
        }
    }
}
