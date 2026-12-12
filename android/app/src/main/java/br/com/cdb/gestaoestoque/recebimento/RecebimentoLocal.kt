package br.com.cdb.gestaoestoque.recebimento

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.Instant

/**
 * Banco local do Recebimento (SQLite no celular, WAL + synchronous FULL).
 *
 * - `conferencias`: última fotografia de cada conferência recebida do servidor (itens e totais).
 *   Permite reabrir a tela sem rede e depois de fechar o app.
 * - `eventos`: cada quantidade confirmada, gravada AQUI antes de qualquer envio, com uuid único.
 *   Estados: PENDENTE -> ENVIADO; RECUSADO (conferência já finalizada) ou ERRO (dado inválido).
 *   O servidor ignora uuids repetidos, então reenviar nunca duplica.
 */
class RecebimentoLocal(context: Context) : SQLiteOpenHelper(context, "recebimento_local.db", null, 1) {

    enum class Estado { PENDENTE, ENVIADO, RECUSADO, ERRO }

    data class Evento(
        val uuid: String,
        val conferenciaId: Long,
        val sequencial: Int?,
        val tipo: String,
        val quantidade: Double,
        val codigoLido: String?,
        val extraJson: String?,
        val descricao: String?,
        val estado: Estado,
        val mensagem: String?,
        val criadoEm: String,
        val enviadoEm: String?,
    )

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE conferencias (
                id INTEGER PRIMARY KEY,
                nota_id INTEGER NOT NULL,
                numero_nota TEXT,
                fornecedor TEXT,
                status TEXT,
                detalhe_json TEXT NOT NULL,
                atualizado_em TEXT NOT NULL,
                aberta_aqui INTEGER NOT NULL DEFAULT 1
            )""",
        )
        db.execSQL(
            """CREATE TABLE eventos (
                uuid TEXT PRIMARY KEY,
                conferencia_id INTEGER NOT NULL,
                sequencial INTEGER,
                tipo TEXT NOT NULL,
                quantidade REAL NOT NULL,
                codigo_lido TEXT,
                extra_json TEXT,
                descricao TEXT,
                estado TEXT NOT NULL,
                mensagem TEXT,
                criado_em TEXT NOT NULL,
                enviado_em TEXT,
                tentativas INTEGER NOT NULL DEFAULT 0
            )""",
        )
        db.execSQL("CREATE INDEX ix_eventos_conf ON eventos(conferencia_id, estado)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    override fun onConfigure(db: SQLiteDatabase) {
        db.enableWriteAheadLogging()
        db.execSQL("PRAGMA synchronous = FULL")
    }

    // ------------------------------------------------------------------ fotografias

    fun guardar(id: Long, notaId: Long, numero: String?, fornecedor: String?, status: String, json: String) {
        writableDatabase.insertWithOnConflict("conferencias", null, ContentValues().apply {
            put("id", id); put("nota_id", notaId); put("numero_nota", numero); put("fornecedor", fornecedor)
            put("status", status); put("detalhe_json", json); put("atualizado_em", Instant.now().toString()); put("aberta_aqui", 1)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun fotografia(id: Long): String? =
        readableDatabase.rawQuery("SELECT detalhe_json FROM conferencias WHERE id = ?", arrayOf(id.toString())).use { if (it.moveToFirst()) it.getString(0) else null }

    data class ConferenciaLocal(val id: Long, val notaId: Long, val numero: String?, val fornecedor: String?, val status: String?, val atualizadoEm: String, val naoEnviados: Int)

    /** Conferências abertas neste celular (para continuar de onde parou). */
    fun abertasAqui(): List<ConferenciaLocal> =
        readableDatabase.rawQuery(
            """SELECT c.id, c.nota_id, c.numero_nota, c.fornecedor, c.status, c.atualizado_em,
                 (SELECT COUNT(*) FROM eventos e WHERE e.conferencia_id = c.id AND e.estado = 'PENDENTE')
               FROM conferencias c WHERE c.status = 'ABERTA' AND c.aberta_aqui = 1 ORDER BY c.atualizado_em DESC""",
            null,
        ).use { c -> buildList { while (c.moveToNext()) add(ConferenciaLocal(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5), c.getInt(6))) } }

    fun marcarFechadaAqui(id: Long) {
        writableDatabase.execSQL("UPDATE conferencias SET aberta_aqui = 0 WHERE id = ?", arrayOf(id))
    }

    // ------------------------------------------------------------------ eventos

    fun inserir(e: Evento) {
        writableDatabase.insertOrThrow("eventos", null, ContentValues().apply {
            put("uuid", e.uuid); put("conferencia_id", e.conferenciaId); put("sequencial", e.sequencial); put("tipo", e.tipo)
            put("quantidade", e.quantidade); put("codigo_lido", e.codigoLido); put("extra_json", e.extraJson); put("descricao", e.descricao)
            put("estado", e.estado.name); put("mensagem", e.mensagem); put("criado_em", e.criadoEm)
        })
    }

    fun marcar(uuid: String, estado: Estado, mensagem: String? = null) {
        writableDatabase.update("eventos", ContentValues().apply {
            put("estado", estado.name); put("mensagem", mensagem)
            if (estado == Estado.ENVIADO) put("enviado_em", Instant.now().toString())
        }, "uuid = ?", arrayOf(uuid))
    }

    fun anotarFalha(uuids: List<String>, mensagem: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (u in uuids) db.execSQL("UPDATE eventos SET tentativas = tentativas + 1, mensagem = ? WHERE uuid = ?", arrayOf(mensagem, u))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun pendentes(conferenciaId: Long? = null, limite: Int = 100): List<Evento> =
        if (conferenciaId == null) consultar("estado = 'PENDENTE'", emptyArray(), "criado_em", limite)
        else consultar("estado = 'PENDENTE' AND conferencia_id = ?", arrayOf(conferenciaId.toString()), "criado_em", limite)

    fun conferenciasComPendencias(): List<Long> =
        readableDatabase.rawQuery("SELECT DISTINCT conferencia_id FROM eventos WHERE estado = 'PENDENTE'", null).use { c ->
            buildList { while (c.moveToNext()) add(c.getLong(0)) }
        }

    fun contarPendentes(conferenciaId: Long): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM eventos WHERE conferencia_id = ? AND estado = 'PENDENTE'", arrayOf(conferenciaId.toString())).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun comProblema(conferenciaId: Long): List<Evento> =
        consultar("conferencia_id = ? AND estado IN ('RECUSADO','ERRO')", arrayOf(conferenciaId.toString()), "criado_em DESC", 50)

    fun recentes(conferenciaId: Long, limite: Int = 30): List<Evento> =
        consultar("conferencia_id = ?", arrayOf(conferenciaId.toString()), "criado_em DESC", limite)

    private fun consultar(where: String, args: Array<String>, ordem: String, limite: Int): List<Evento> =
        readableDatabase.query("eventos", null, where, args, null, null, ordem, limite.toString()).use { c -> buildList { while (c.moveToNext()) add(ler(c)) } }

    private fun ler(c: Cursor): Evento {
        fun s(n: String) = c.getColumnIndexOrThrow(n).let { if (c.isNull(it)) null else c.getString(it) }
        fun i(n: String) = c.getColumnIndexOrThrow(n).let { if (c.isNull(it)) null else c.getInt(it) }
        return Evento(
            uuid = s("uuid")!!,
            conferenciaId = c.getLong(c.getColumnIndexOrThrow("conferencia_id")),
            sequencial = i("sequencial"),
            tipo = s("tipo")!!,
            quantidade = c.getDouble(c.getColumnIndexOrThrow("quantidade")),
            codigoLido = s("codigo_lido"),
            extraJson = s("extra_json"),
            descricao = s("descricao"),
            estado = Estado.valueOf(s("estado")!!),
            mensagem = s("mensagem"),
            criadoEm = s("criado_em")!!,
            enviadoEm = s("enviado_em"),
        )
    }
}
