package br.com.cdb.gestaoestoque.inventario

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.Instant

/**
 * Fila local das contagens do inventário (banco SQLite no próprio celular).
 *
 * Cada contagem é gravada AQUI primeiro (antes de qualquer envio), com um uuid único.
 * Se o app fechar, o celular reiniciar ou a rede cair, nada se perde: a fila é reenviada
 * quando a conexão volta, e o servidor ignora uuids que já recebeu (sem duplicidade).
 *
 * Estados: IDENTIFICAR (lido sem internet; produto será identificado depois) -> PENDENTE ->
 * SINCRONIZADO; ERRO (precisa de atenção) ou RECUSADO (inventário já encerrado).
 */
class FilaLocal(context: Context) : SQLiteOpenHelper(context, "inventario_local.db", null, 1) {

    enum class Estado { IDENTIFICAR, PENDENTE, SINCRONIZADO, ERRO, RECUSADO }

    data class Registro(
        val uuid: String,
        val inventarioId: Long,
        val tipo: String,
        val estornaUuid: String?,
        val codigoLido: String,
        val produtoId: Long?,
        val descricao: String?,
        val codigoInterno: String?,
        val unidade: String?,
        val eanExportacao: String?,
        val codigosJson: String?,
        val fator: Double,
        val quantidadeLida: Double,
        val estado: Estado,
        val mensagem: String?,
        val totalProduto: Double?,
        val criadoEm: String,
        val sincronizadoEm: String?,
        val tentativas: Int,
    ) {
        val quantidadeUnidades: Double get() = quantidadeLida * fator
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE fila (
                uuid TEXT PRIMARY KEY,
                inventario_id INTEGER NOT NULL,
                tipo TEXT NOT NULL,
                estorna_uuid TEXT,
                codigo_lido TEXT NOT NULL,
                produto_id INTEGER,
                descricao TEXT,
                codigo_interno TEXT,
                unidade TEXT,
                ean_exportacao TEXT,
                codigos_json TEXT,
                fator REAL NOT NULL DEFAULT 1,
                quantidade_lida REAL NOT NULL,
                estado TEXT NOT NULL,
                mensagem TEXT,
                total_produto REAL,
                criado_em TEXT NOT NULL,
                sincronizado_em TEXT,
                tentativas INTEGER NOT NULL DEFAULT 0
            )""",
        )
        db.execSQL("CREATE INDEX ix_fila_estado ON fila(inventario_id, estado)")
        db.execSQL("CREATE TABLE produtos_cache (codigo TEXT PRIMARY KEY, dados_json TEXT NOT NULL, atualizado_em TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    override fun onConfigure(db: SQLiteDatabase) {
        db.enableWriteAheadLogging()
        db.execSQL("PRAGMA synchronous = FULL")
    }

    fun inserir(r: Registro) {
        val v = ContentValues().apply {
            put("uuid", r.uuid)
            put("inventario_id", r.inventarioId)
            put("tipo", r.tipo)
            put("estorna_uuid", r.estornaUuid)
            put("codigo_lido", r.codigoLido)
            put("produto_id", r.produtoId)
            put("descricao", r.descricao)
            put("codigo_interno", r.codigoInterno)
            put("unidade", r.unidade)
            put("ean_exportacao", r.eanExportacao)
            put("codigos_json", r.codigosJson)
            put("fator", r.fator)
            put("quantidade_lida", r.quantidadeLida)
            put("estado", r.estado.name)
            put("mensagem", r.mensagem)
            put("criado_em", r.criadoEm)
        }
        writableDatabase.insertOrThrow("fila", null, v)
    }

    fun identificar(uuid: String, produtoId: Long, descricao: String, codigoInterno: String?, unidade: String?, eanExportacao: String?, codigosJson: String?, fator: Double) {
        val v = ContentValues().apply {
            put("produto_id", produtoId)
            put("descricao", descricao)
            put("codigo_interno", codigoInterno)
            put("unidade", unidade)
            put("ean_exportacao", eanExportacao)
            put("codigos_json", codigosJson)
            put("fator", fator)
            put("estado", Estado.PENDENTE.name)
            putNull("mensagem")
        }
        writableDatabase.update("fila", v, "uuid = ? AND estado = ?", arrayOf(uuid, Estado.IDENTIFICAR.name))
    }

    fun marcar(uuid: String, estado: Estado, mensagem: String? = null, total: Double? = null) {
        val v = ContentValues().apply {
            put("estado", estado.name)
            put("mensagem", mensagem)
            if (total != null) put("total_produto", total)
            if (estado == Estado.SINCRONIZADO) put("sincronizado_em", Instant.now().toString())
        }
        writableDatabase.update("fila", v, "uuid = ?", arrayOf(uuid))
    }

    fun anotarFalha(uuids: List<String>, mensagem: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (u in uuids) db.execSQL("UPDATE fila SET tentativas = tentativas + 1, mensagem = ? WHERE uuid = ?", arrayOf(mensagem, u))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Volta registros com erro para a fila (o usuário pediu "tentar de novo"). */
    fun reenfileirarErros(inventarioId: Long) {
        writableDatabase.execSQL(
            "UPDATE fila SET estado = CASE WHEN produto_id IS NULL AND tipo = 'CONTAGEM' THEN 'IDENTIFICAR' ELSE 'PENDENTE' END, mensagem = NULL WHERE inventario_id = ? AND estado = 'ERRO'",
            arrayOf(inventarioId),
        )
    }

    /** Descarta um registro que NUNCA chegou ao servidor (ex.: código não cadastrado). */
    fun descartar(uuid: String): Boolean =
        writableDatabase.delete("fila", "uuid = ? AND estado IN ('ERRO','IDENTIFICAR','PENDENTE')", arrayOf(uuid)) > 0

    fun paraEnviar(inventarioId: Long, limite: Int = 50): List<Registro> =
        consultar("inventario_id = ? AND estado = 'PENDENTE'", arrayOf(inventarioId.toString()), "criado_em", limite)

    fun paraIdentificar(inventarioId: Long): List<Registro> =
        consultar("inventario_id = ? AND estado = 'IDENTIFICAR'", arrayOf(inventarioId.toString()), "criado_em", 100)

    fun recentes(inventarioId: Long, limite: Int = 200): List<Registro> =
        consultar("inventario_id = ?", arrayOf(inventarioId.toString()), "criado_em DESC", limite)

    fun porUuid(uuid: String): Registro? = consultar("uuid = ?", arrayOf(uuid), null, 1).firstOrNull()

    fun jaEstornado(uuid: String): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM fila WHERE estorna_uuid = ? AND estado <> 'ERRO' LIMIT 1", arrayOf(uuid)).use { it.moveToFirst() }

    data class Contagem(val identificar: Int, val pendentes: Int, val sincronizados: Int, val erros: Int, val recusados: Int) {
        val naoEnviados: Int get() = identificar + pendentes
    }

    fun contagem(inventarioId: Long): Contagem {
        val mapa = mutableMapOf<String, Int>()
        readableDatabase.rawQuery("SELECT estado, COUNT(*) FROM fila WHERE inventario_id = ? GROUP BY estado", arrayOf(inventarioId.toString())).use { c ->
            while (c.moveToNext()) mapa[c.getString(0)] = c.getInt(1)
        }
        return Contagem(mapa["IDENTIFICAR"] ?: 0, mapa["PENDENTE"] ?: 0, mapa["SINCRONIZADO"] ?: 0, mapa["ERRO"] ?: 0, mapa["RECUSADO"] ?: 0)
    }

    /** Inventários com registros ainda não enviados (para sincronizar ao abrir o app). */
    fun inventariosComPendencias(): List<Long> =
        readableDatabase.rawQuery("SELECT DISTINCT inventario_id FROM fila WHERE estado IN ('PENDENTE','IDENTIFICAR')", null).use { c ->
            buildList { while (c.moveToNext()) add(c.getLong(0)) }
        }

    // ---- cache de produtos (permite contar sem internet produtos já lidos antes) ----

    fun guardarProduto(codigos: Collection<String>, dadosJson: String) {
        val db = writableDatabase
        val agora = Instant.now().toString()
        db.beginTransaction()
        try {
            for (c in codigos.filter { it.isNotBlank() }) {
                db.insertWithOnConflict("produtos_cache", null, ContentValues().apply {
                    put("codigo", c); put("dados_json", dadosJson); put("atualizado_em", agora)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun produtoEmCache(codigo: String): String? =
        readableDatabase.rawQuery("SELECT dados_json FROM produtos_cache WHERE codigo = ?", arrayOf(codigo)).use { if (it.moveToFirst()) it.getString(0) else null }

    private fun consultar(where: String, args: Array<String>, ordem: String?, limite: Int): List<Registro> =
        readableDatabase.query("fila", null, where, args, null, null, ordem, limite.toString()).use { c -> buildList { while (c.moveToNext()) add(ler(c)) } }

    private fun ler(c: Cursor): Registro {
        fun s(n: String) = c.getColumnIndexOrThrow(n).let { if (c.isNull(it)) null else c.getString(it) }
        fun l(n: String) = c.getColumnIndexOrThrow(n).let { if (c.isNull(it)) null else c.getLong(it) }
        fun d(n: String) = c.getColumnIndexOrThrow(n).let { if (c.isNull(it)) null else c.getDouble(it) }
        return Registro(
            uuid = s("uuid")!!,
            inventarioId = l("inventario_id")!!,
            tipo = s("tipo")!!,
            estornaUuid = s("estorna_uuid"),
            codigoLido = s("codigo_lido")!!,
            produtoId = l("produto_id"),
            descricao = s("descricao"),
            codigoInterno = s("codigo_interno"),
            unidade = s("unidade"),
            eanExportacao = s("ean_exportacao"),
            codigosJson = s("codigos_json"),
            fator = d("fator") ?: 1.0,
            quantidadeLida = d("quantidade_lida") ?: 0.0,
            estado = Estado.valueOf(s("estado")!!),
            mensagem = s("mensagem"),
            totalProduto = d("total_produto"),
            criadoEm = s("criado_em")!!,
            sincronizadoEm = s("sincronizado_em"),
            tentativas = l("tentativas")?.toInt() ?: 0,
        )
    }
}
