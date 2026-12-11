package br.com.cdb.gestaoestoque.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Ponto único de comunicação HTTP com a API do Varejo Fácil.
 * (Baseado na integração do app Consulta de Produtos, mesma loja e mesma API.)
 *
 * - Login: POST /auth  {username, password}
 * - Renovação: GET /auth/refresh  (header authorization = refresh token)
 * - Consultas: GET com header authorization = access token (e cookie, se houver)
 * Se a sessão expirar (HTTP 401), tenta renovar; se não der e houver senha
 * guardada, entra de novo; senão avisa que é preciso entrar novamente.
 */
class VarejoApi(private val sessao: SessaoStore) {

    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    private val travaRenovacao = Mutex()

    private data class Tokens(val access: String?, val refresh: String?, val cookie: String?)
    private data class Resposta(val codigo: Int, val corpo: String)

    // ------------------------------------------------------------------ login

    suspend fun entrar(url: String, lojaId: Long, usuario: String, senha: String, lembrarSenha: Boolean) =
        withContext(Dispatchers.IO) {
            val base = normalizarUrl(url)
            val tokens = autenticar(base, usuario, senha)
            sessao.urlApi = base
            sessao.lojaId = lojaId
            sessao.usuario = usuario
            sessao.senha = if (lembrarSenha) senha else null
            salvar(tokens)
        }

    private fun autenticar(base: String, usuario: String, senha: String): Tokens {
        val corpo = buildJsonObject {
            put("username", usuario)
            put("password", senha)
        }.toString().toRequestBody("application/json".toMediaType())
        val req = Request.Builder()
            .url("$base/auth")
            .post(corpo)
            .header("accept", "application/json")
            .build()
        executar(req).use { resp ->
            val texto = resp.body?.string().orEmpty()
            if (resp.code == 401 || resp.code == 403) {
                throw ApiException("Usuário ou senha recusados pelo Varejo Fácil.", resp.code)
            }
            if (!resp.isSuccessful) throw erroHttp(resp.code, "login")
            val tokens = lerTokens(resp, texto, anterior = null)
            if (tokens.access.isNullOrBlank() && tokens.cookie.isNullOrBlank()) {
                throw ApiException("Login aceito, mas a resposta não trouxe token de acesso reconhecido.")
            }
            return tokens
        }
    }

    private fun renovar(): Boolean {
        val refresh = sessao.refreshToken ?: return false
        return try {
            val req = Request.Builder()
                .url("${sessao.urlApi}/auth/refresh")
                .header("accept", "application/json")
                .header("authorization", refresh)
                .build()
            executar(req).use { resp ->
                val texto = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) return false
                val anterior = Tokens(sessao.accessToken, sessao.refreshToken, sessao.cookie)
                val tokens = lerTokens(resp, texto, anterior)
                if (tokens.access.isNullOrBlank() && tokens.cookie.isNullOrBlank()) return false
                salvar(tokens)
                true
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun entrarDeNovo(): Boolean {
        val usuario = sessao.usuario ?: return false
        val senha = sessao.senha ?: return false
        return try {
            salvar(autenticar(sessao.urlApi, usuario, senha))
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun salvar(t: Tokens) {
        sessao.accessToken = t.access
        sessao.refreshToken = t.refresh
        sessao.cookie = t.cookie
    }

    // -------------------------------------------------------------- consultas

    /** GET autenticado. Devolve o corpo da resposta (JSON) ou lança ApiException. */
    suspend fun get(caminho: String, parametros: Map<String, String> = emptyMap(), operacao: String): String =
        requisitar(caminho, parametros, null, operacao)

    /**
     * POST autenticado (operações que ALTERAM o Varejo Fácil). Só é repetido
     * automaticamente após HTTP 401 (a API não processou). Se a conexão cair no meio,
     * lança ApiException com semResposta = true: quem chamou deve conferir se gravou.
     */
    suspend fun post(caminho: String, corpoJson: String, operacao: String): String =
        requisitar(caminho, emptyMap(), corpoJson, operacao)

    private suspend fun requisitar(
        caminho: String,
        parametros: Map<String, String>,
        corpoJson: String?,
        operacao: String,
    ): String = withContext(Dispatchers.IO) {
        if (!sessao.temSessao && !travaRenovacao.withLock { entrarDeNovo() }) {
            throw sessaoExpirada()
        }
        var resp = tentar(caminho, parametros, corpoJson)
        if (resp.codigo == 401) {
            val recuperou = travaRenovacao.withLock { renovar() || entrarDeNovo() }
            if (!recuperou) {
                sessao.limparTokens()
                throw sessaoExpirada()
            }
            resp = tentar(caminho, parametros, corpoJson)
            if (resp.codigo == 401) {
                sessao.limparTokens()
                throw sessaoExpirada()
            }
        }
        if (resp.codigo !in 200..299) {
            // Aparece no Logcat do Android Studio (filtro: GestaoEstoque).
            android.util.Log.w("GestaoEstoque", "$operacao -> HTTP ${resp.codigo} em $caminho\nENVIADO: ${corpoJson ?: "-"}\nRESPOSTA: ${resp.corpo.take(2000)}")
            val erro = erroHttp(resp.codigo, operacao)
            val detalhe = detalheDoErro(resp.corpo)
                ?: resp.corpo.trim().take(300).takeIf { corpoJson != null && it.isNotEmpty() }
            throw if (detalhe != null) ApiException("${erro.message} Motivo (HTTP ${resp.codigo}): $detalhe", resp.codigo) else erro
        }
        resp.corpo
    }

    private fun tentar(caminho: String, parametros: Map<String, String>, corpoJson: String?): Resposta {
        val url = "${sessao.urlApi}$caminho".toHttpUrlOrNull()
            ?: throw ApiException("Endereço da API inválido: ${sessao.urlApi}")
        val completa = url.newBuilder().apply {
            parametros.forEach { (nome, valor) -> addQueryParameter(nome, valor) }
        }.build()
        val req = Request.Builder().url(completa).header("accept", "application/json").apply {
            sessao.accessToken?.takeIf { it.isNotBlank() }?.let { header("authorization", it) }
            sessao.cookie?.takeIf { it.isNotBlank() }?.let { header("cookie", it) }
            if (corpoJson != null) this.post(corpoJson.toRequestBody("application/json".toMediaType()))
        }.build()
        val resposta = if (corpoJson != null) executarEscrita(req) else executar(req)
        resposta.use { resp -> return Resposta(resp.code, resp.body?.string().orEmpty()) }
    }

    private fun executarEscrita(req: Request): Response =
        try {
            http.newCall(req).execute()
        } catch (e: IOException) {
            throw ApiException(
                "A conexão caiu durante o envio ao Varejo Fácil. Não dá para saber se a operação foi gravada.",
                semResposta = true,
            )
        }

    /** Mensagem de erro que a API devolve no corpo: {"message": "...", "reasons": ["..."]}. */
    private fun detalheDoErro(corpo: String): String? {
        val obj = runCatching { json.parseToJsonElement(corpo) as? JsonObject }.getOrNull() ?: return null
        val razoes = (obj["reasons"] as? kotlinx.serialization.json.JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.content }
            .orEmpty()
        val mensagem = listOf("message", "mensagem", "error", "erro", "detail")
            .firstNotNullOfOrNull { (obj[it] as? JsonPrimitive)?.content?.takeIf { t -> t.isNotBlank() } }
        return (razoes.ifEmpty { listOfNotNull(mensagem) }).joinToString("; ").ifBlank { null }
    }

    private fun executar(req: Request): Response =
        try {
            http.newCall(req).execute()
        } catch (e: IOException) {
            throw ApiException("Sem comunicação com o Varejo Fácil. Verifique a internet e tente de novo.")
        }

    /**
     * Token de acesso atual do Varejo Fácil, já conferido (renova se tiver expirado).
     * Usado para o servidor central do inventário confirmar quem é o usuário.
     */
    suspend fun tokenConferido(): String {
        get("/v1/eumesmo", operacao = "conferência do login")
        return sessao.accessToken?.takeIf { it.isNotBlank() }
            ?: throw ApiException("O Varejo Fácil não forneceu um token de acesso.", sessaoExpirada = true)
    }

    // ---------------------------------------------------------------- apoio

    private fun lerTokens(resp: Response, texto: String, anterior: Tokens?): Tokens {
        val obj = runCatching { json.parseToJsonElement(texto) as? JsonObject }.getOrNull()
        val access = resp.header("authorization")?.takeIf { it.isNotBlank() }
            ?: campo(obj, listOf("accessToken", "acessToken", "access_token", "token"))
        val refresh = resp.header("x-refresh-token")?.takeIf { it.isNotBlank() }
            ?: campo(obj, listOf("refreshToken", "refresh_token"))
            ?: anterior?.refresh
        val cookies = resp.headers("Set-Cookie")
            .map { it.substringBefore(';').trim() }
            .filter { it.isNotEmpty() }
            .joinToString("; ")
            .ifBlank { anterior?.cookie.orEmpty() }
        return Tokens(access, refresh, cookies.ifBlank { null })
    }

    private fun campo(obj: JsonObject?, nomes: List<String>): String? {
        if (obj == null) return null
        textoDe(obj, nomes)?.let { return it }
        for (aninhado in listOf("data", "tokens", "resultado")) {
            val interno = obj[aninhado] as? JsonObject ?: continue
            textoDe(interno, nomes)?.let { return it }
        }
        return null
    }

    private fun textoDe(obj: JsonObject, nomes: List<String>): String? {
        for (nome in nomes) {
            val valor: JsonElement? = obj[nome]
            if (valor is JsonPrimitive && valor.isString && valor.content.isNotBlank()) return valor.content
        }
        return null
    }

    private fun sessaoExpirada() =
        ApiException("Sua sessão expirou. Entre novamente.", 401, sessaoExpirada = true)

    private fun erroHttp(codigo: Int, operacao: String) = when (codigo) {
        404 -> ApiException("Não encontrado ($operacao).", 404)
        403 -> ApiException("Sua conta não tem permissão para $operacao.", 403)
        400 -> ApiException("A API recusou a consulta ($operacao).", 400)
        in 500..599 -> ApiException("O Varejo Fácil está com instabilidade (HTTP $codigo). Tente em instantes.", codigo)
        else -> ApiException("O Varejo Fácil respondeu com erro HTTP $codigo em $operacao.", codigo)
    }

    companion object {
        fun normalizarUrl(url: String): String {
            val limpa = url.trim().trimEnd('/')
            if (!limpa.startsWith("https://")) throw ApiException("O endereço da API precisa começar com https://")
            if (limpa.toHttpUrlOrNull() == null) throw ApiException("Endereço da API inválido.")
            return limpa
        }
    }
}
