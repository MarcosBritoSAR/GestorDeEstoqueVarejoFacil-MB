package br.com.cdb.gestaoestoque.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.util.UUID

/**
 * Configuração e sessão do usuário, guardadas CRIPTOGRAFADAS no aparelho
 * (chave no Android Keystore). Nada disso fica no código-fonte.
 */
class SessaoStore(context: Context) {

    private val prefs: SharedPreferences = abrir(context)

    var urlApi: String
        get() = prefs.getString(K_URL, URL_PADRAO) ?: URL_PADRAO
        set(value) { prefs.edit().putString(K_URL, value).apply() }

    var lojaId: Long
        get() = prefs.getLong(K_LOJA, 1L)
        set(value) { prefs.edit().putLong(K_LOJA, value).apply() }

    var usuario: String?
        get() = prefs.getString(K_USUARIO, null)
        set(value) { prefs.edit().putString(K_USUARIO, value).apply() }

    /** Só é guardada se o usuário marcar "Lembrar senha"; permite reconectar sozinho. */
    var senha: String?
        get() = prefs.getString(K_SENHA, null)
        set(value) { prefs.edit().putString(K_SENHA, value).apply() }

    var accessToken: String?
        get() = prefs.getString(K_ACCESS, null)
        set(value) { prefs.edit().putString(K_ACCESS, value).apply() }

    var refreshToken: String?
        get() = prefs.getString(K_REFRESH, null)
        set(value) { prefs.edit().putString(K_REFRESH, value).apply() }

    var cookie: String?
        get() = prefs.getString(K_COOKIE, null)
        set(value) { prefs.edit().putString(K_COOKIE, value).apply() }

    // ---- Usuário identificado no Varejo Fácil (GET /v1/eumesmo e /v1/pessoa/usuarios/{id}) ----

    var usuarioId: Long?
        get() = prefs.getLong(K_USUARIO_ID, -1L).takeIf { it > 0 }
        set(value) { prefs.edit().putLong(K_USUARIO_ID, value ?: -1L).apply() }

    var usuarioNome: String?
        get() = prefs.getString(K_USUARIO_NOME, null)
        set(value) { prefs.edit().putString(K_USUARIO_NOME, value).apply() }

    /** Funcionário vinculado ao usuário (ajustes: funcionarioId; requisições: solicitanteId). */
    var funcionarioId: Long?
        get() = prefs.getLong(K_FUNCIONARIO, -1L).takeIf { it > 0 }
        set(value) { prefs.edit().putLong(K_FUNCIONARIO, value ?: -1L).apply() }

    // ---- Ajuste manual ----

    var localAjusteId: Long
        get() = prefs.getLong(K_LOCAL_AJUSTE, 1L)
        set(value) { prefs.edit().putLong(K_LOCAL_AJUSTE, value).apply() }

    var tipoAjusteEntradaId: Long
        get() = prefs.getLong(K_TIPO_ENTRADA, 1L)
        set(value) { prefs.edit().putLong(K_TIPO_ENTRADA, value).apply() }

    var tipoAjusteSaidaId: Long
        get() = prefs.getLong(K_TIPO_SAIDA, 2L)
        set(value) { prefs.edit().putLong(K_TIPO_SAIDA, value).apply() }

    // ---- Requisição de mercadoria ----

    /** Local de origem das requisições: sempre o estoque Geral (id 1 no Varejo Fácil da loja). */
    var localOrigemRequisicaoId: Long
        get() = prefs.getLong(K_LOCAL_ORIGEM_REQ, 1L)
        set(value) { prefs.edit().putLong(K_LOCAL_ORIGEM_REQ, value).apply() }

    // ---- Servidor central do inventário ----

    var servidorUrl: String?
        get() = prefs.getString(K_SERVIDOR, null)
        set(value) { prefs.edit().putString(K_SERVIDOR, value).apply() }

    var servidorToken: String?
        get() = prefs.getString(K_SERVIDOR_TOKEN, null)
        set(value) { prefs.edit().putString(K_SERVIDOR_TOKEN, value).apply() }

    var servidorAdmin: Boolean
        get() = prefs.getBoolean(K_SERVIDOR_ADMIN, false)
        set(value) { prefs.edit().putBoolean(K_SERVIDOR_ADMIN, value).apply() }

    /** Identificador fixo deste aparelho (gerado uma vez). */
    val dispositivoId: String
        get() = prefs.getString(K_DISPOSITIVO, null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString(K_DISPOSITIVO, it).commit()
        }

    var dispositivoNome: String
        get() = prefs.getString(K_DISPOSITIVO_NOME, null) ?: android.os.Build.MODEL ?: "Celular"
        set(value) { prefs.edit().putString(K_DISPOSITIVO_NOME, value).apply() }

    val temSessao: Boolean
        get() = !accessToken.isNullOrBlank() || !cookie.isNullOrBlank()

    /** Sessão expirada: descarta os tokens, mantém URL, loja e usuário. */
    fun limparTokens() {
        prefs.edit().remove(K_ACCESS).remove(K_REFRESH).remove(K_COOKIE).remove(K_SERVIDOR_TOKEN).apply()
    }

    /** Botão "Sair": descarta tokens, senha guardada e a sessão do servidor. */
    fun sair() {
        prefs.edit().remove(K_ACCESS).remove(K_REFRESH).remove(K_COOKIE).remove(K_SENHA)
            .remove(K_SERVIDOR_TOKEN).remove(K_USUARIO_ID).remove(K_USUARIO_NOME).remove(K_FUNCIONARIO)
            .putBoolean(K_SERVIDOR_ADMIN, false).apply()
    }

    companion object {
        const val URL_PADRAO = "https://supermercadocarnaubais.varejofacil.com/api"
        private const val ARQUIVO = "sessao_gestao_estoque"
        private const val K_URL = "url_api"
        private const val K_LOJA = "loja_id"
        private const val K_USUARIO = "usuario"
        private const val K_SENHA = "senha"
        private const val K_ACCESS = "access_token"
        private const val K_REFRESH = "refresh_token"
        private const val K_COOKIE = "cookie"
        private const val K_USUARIO_ID = "usuario_id"
        private const val K_USUARIO_NOME = "usuario_nome"
        private const val K_FUNCIONARIO = "funcionario_id"
        private const val K_LOCAL_AJUSTE = "local_ajuste_id"
        private const val K_TIPO_ENTRADA = "tipo_ajuste_entrada_id"
        private const val K_TIPO_SAIDA = "tipo_ajuste_saida_id"
        private const val K_LOCAL_ORIGEM_REQ = "local_origem_requisicao_id"
        private const val K_SERVIDOR = "servidor_url"
        private const val K_SERVIDOR_TOKEN = "servidor_token"
        private const val K_SERVIDOR_ADMIN = "servidor_admin"
        private const val K_DISPOSITIVO = "dispositivo_id"
        private const val K_DISPOSITIVO_NOME = "dispositivo_nome"

        private fun criar(context: Context): SharedPreferences {
            val chave = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                context,
                ARQUIVO,
                chave,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }

        private fun abrir(context: Context): SharedPreferences =
            try {
                criar(context)
            } catch (e: Exception) {
                // Chave do Keystore perdida/corrompida (raro): recomeça do zero.
                context.deleteSharedPreferences(ARQUIVO)
                criar(context)
            }
    }
}
