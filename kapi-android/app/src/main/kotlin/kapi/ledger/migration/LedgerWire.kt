package kapi.ledger.migration

import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import android.database.Cursor
import java.io.*
import java.security.DigestOutputStream
import java.security.MessageDigest
import kapi.ledger.data.KapiDatabase

internal fun DataOutputStream.blob(bytes: ByteArray) {
    writeInt(bytes.size)
    write(bytes)
}
internal fun DataInputStream.blob(): ByteArray {
    val size = readInt()
    require(size in 0..33554432)
    return ByteArray(size).also { readFully(it) }
}

/** Schema-bound stream. Receiver supplies every SQL identifier, never the sender.
 * Include tombstones, local queues, pending drafts and sync metadata verbatim. */
internal object LedgerWire {
    private fun tables(db: SupportSQLiteDatabase) = buildList {
        db.query("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' " +
            "AND name NOT IN ('android_metadata','room_master_table') ORDER BY name").use { c ->
            while (c.moveToNext()) add(c.getString(0).also { require(it.matches(Regex("[a-z_]+"))) })
        }
        require(containsAll(listOf("txn","ledger","auto_draft","sync_document","sync_state")))
    }
    private fun summary(db: SupportSQLiteDatabase): String {
        fun stat(sql:String) = db.query(sql).use { check(it.moveToFirst()); it.getLong(0) }
        return "账本 " + stat("SELECT count(*) FROM ledger WHERE deleted=0") +
            " 个 · 流水 " + stat("SELECT count(*) FROM txn WHERE deleted=0") +
            " 笔 · 草稿 " + stat("SELECT count(*) FROM auto_draft") +
            " 条\n流水金额合计（不抵扣收支）¥" +
            java.math.BigDecimal.valueOf(stat("SELECT coalesce(sum(amountMinor),0) FROM txn WHERE deleted=0"),2).toPlainString()
    }
    private fun write(db: SupportSQLiteDatabase, stream: OutputStream,
                      wireOrder: Map<String, String> = emptyMap()): ByteArray {
        val hash = MessageDigest.getInstance("SHA-256")
        val out = DataOutputStream(DigestOutputStream(stream,hash))
        out.writeInt(db.version)
        for (table in tables(db)) {
            out.writeUTF(table)
            val projection = wireOrder[table] ?: "*"
            db.query("SELECT $projection FROM $table ORDER BY rowid").use { c ->
                out.writeUTF(c.columnNames.joinToString(","))
                while (c.moveToNext()) {
                    out.writeBoolean(true)
                    repeat(c.columnCount) { i ->
                        val type = c.getType(i)
                        out.writeByte(type)
                        when(type) {
                            Cursor.FIELD_TYPE_NULL -> Unit
                            Cursor.FIELD_TYPE_INTEGER -> out.writeLong(c.getLong(i))
                            Cursor.FIELD_TYPE_FLOAT -> out.writeDouble(c.getDouble(i))
                            Cursor.FIELD_TYPE_STRING -> out.blob(c.getString(i).toByteArray())
                            Cursor.FIELD_TYPE_BLOB -> out.blob(c.getBlob(i))
                            else -> error("column")
                        }
                    }
                }
                out.writeBoolean(false)
            }
        }
        out.writeUTF(summary(db))
        out.flush()
        return hash.digest()
    }
    suspend fun export(db: KapiDatabase, out: DataOutputStream) = db.withTransaction {
        out.blob(write(db.openHelper.writableDatabase,out))
    }
    suspend fun restore(db: KapiDatabase, input: DataInputStream): String = db.withTransaction {
        val sql = db.openHelper.writableDatabase
        require(sql.version == input.readInt())
        sql.execSQL("PRAGMA defer_foreign_keys=ON")
        val projections = mutableMapOf<String, String>()
        for (table in tables(sql)) {
            require(table == input.readUTF())
            val columns = sql.query("SELECT * FROM $table LIMIT 0").use { it.columnNames }
            // ALTER TABLE appends fields. A fresh Room schema can put them in
            // a different order. Only use identifiers from the local schema.
            val incoming = input.readUTF().split(',')
            require(incoming.size == columns.size && incoming.toSet() == columns.toSet()) {
                "migration_schema"
            }
            val projection = incoming.joinToString(",") { name ->
                val local = columns.single { it == name }
                "`" + local.replace("`", "``") + "`"
            }
            projections[table] = projection
            require(sql.query("SELECT 1 FROM $table LIMIT 1").use { !it.moveToFirst() })
            val placeholders = columns.joinToString(",") { "?" }
            sql.compileStatement("INSERT INTO $table ($projection) VALUES ($placeholders)").use { stmt ->
                while (input.readBoolean()) {
                    for(i in 1..columns.size) when(input.readUnsignedByte()) {
                        Cursor.FIELD_TYPE_NULL -> stmt.bindNull(i)
                        Cursor.FIELD_TYPE_INTEGER -> stmt.bindLong(i,input.readLong())
                        Cursor.FIELD_TYPE_FLOAT -> stmt.bindDouble(i,input.readDouble())
                        Cursor.FIELD_TYPE_STRING -> stmt.bindString(i,input.blob().decodeToString(throwOnInvalidSequence=true))
                        Cursor.FIELD_TYPE_BLOB -> stmt.bindBlob(i,input.blob())
                        else -> error("column")
                    }
                    stmt.executeInsert()
                }
            }
        }
        require(sql.query("PRAGMA foreign_key_check").use { !it.moveToFirst() })
        val report = summary(sql)
        require(report == input.readUTF())
        val discard = object : OutputStream() {
            override fun write(b: Int) {}
            override fun write(b: ByteArray, off:Int, len:Int) {}
        }
        require(MessageDigest.isEqual(input.blob(), write(sql,discard,projections))) { "migration_digest" }
        require(input.read() == -1)
        report
    }
}
