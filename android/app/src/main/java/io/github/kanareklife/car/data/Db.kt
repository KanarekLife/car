package io.github.kanareklife.car.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import io.github.kanareklife.car.core.Rec
import io.github.kanareklife.car.core.json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

data class StoredCar(val id: String, val role: String, val counter: Long)

/** A change that the server hasn't confirmed yet, or refused ([error]). */
data class Pending(val seq: Long, val mutation: Mutation, val error: String?)

data class PendingFile(val carId: String, val id: String, val name: String)

/** The server's records as last seen, and the changes made here since (docs/adr/0001). */
class Db(context: Context, name: String? = "car.db") : SQLiteOpenHelper(context, name, null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE cars (id TEXT PRIMARY KEY, role TEXT NOT NULL, counter INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE records (car_id TEXT NOT NULL, id TEXT NOT NULL, kind TEXT NOT NULL, data TEXT NOT NULL, PRIMARY KEY (car_id, id))")
        db.execSQL("CREATE TABLE outbox (seq INTEGER PRIMARY KEY AUTOINCREMENT, mutation TEXT NOT NULL, error TEXT)")
        db.execSQL("CREATE TABLE files (id TEXT PRIMARY KEY, car_id TEXT NOT NULL, name TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = Unit

    private fun <T> query(sql: String, read: (Cursor) -> T): List<T> =
        readableDatabase.rawQuery(sql, null).use { c -> buildList { while (c.moveToNext()) add(read(c)) } }

    fun <T> transaction(run: () -> T): T = writableDatabase.run {
        beginTransaction()
        try {
            run().also { setTransactionSuccessful() }
        } finally {
            endTransaction()
        }
    }

    fun cars() = query("SELECT id, role, counter FROM cars ORDER BY rowid") { StoredCar(it.getString(0), it.getString(1), it.getLong(2)) }

    fun records() = query("SELECT car_id, id, kind, data FROM records") {
        Rec(it.getString(1), it.getString(0), it.getString(2), json.parseToJsonElement(it.getString(3)).jsonObject)
    }

    fun outbox() = query("SELECT seq, mutation, error FROM outbox ORDER BY seq") {
        Pending(it.getLong(0), json.decodeFromString(it.getString(1)), it.getString(2))
    }

    fun files() = query("SELECT car_id, id, name FROM files ORDER BY rowid") { PendingFile(it.getString(0), it.getString(1), it.getString(2)) }

    fun enqueue(m: Mutation) {
        writableDatabase.insertOrThrow("outbox", null, ContentValues().apply { put("mutation", json.encodeToString(m)) })
    }

    fun dequeue(mutationId: String) = outbox().filter { it.mutation.id == mutationId }.forEach { drop(it.seq) }

    fun drop(seq: Long) {
        writableDatabase.delete("outbox", "seq = ?", arrayOf(seq.toString()))
    }

    fun refuse(mutationId: String, error: String) = outbox().filter { it.mutation.id == mutationId }.forEach {
        writableDatabase.update("outbox", ContentValues().apply { put("error", error) }, "seq = ?", arrayOf(it.seq.toString()))
    }

    fun addFile(f: PendingFile) {
        writableDatabase.insertOrThrow("files", null, ContentValues().apply { put("id", f.id); put("car_id", f.carId); put("name", f.name) })
    }

    fun dropFile(id: String) {
        writableDatabase.delete("files", "id = ?", arrayOf(id))
    }

    /** Takes over the server's answer. Cars missing from it are gone. */
    fun merge(cars: List<SyncCar>) {
        val db = writableDatabase
        val known = cars().map { it.id }.toSet()
        for (id in known - cars.map { it.id }.toSet()) {
            db.delete("cars", "id = ?", arrayOf(id))
            db.delete("records", "car_id = ?", arrayOf(id))
        }
        for (c in cars) {
            if (c.reset) db.delete("records", "car_id = ?", arrayOf(c.id))
            val row = ContentValues().apply { put("id", c.id); put("role", c.role); put("counter", c.counter) }
            if (c.id in known) db.update("cars", row, "id = ?", arrayOf(c.id)) else db.insertOrThrow("cars", null, row)
            for (r in c.records) {
                if (r.deleted) db.delete("records", "car_id = ? AND id = ?", arrayOf(c.id, r.id))
                else db.insertWithOnConflict("records", null, ContentValues().apply {
                    put("car_id", c.id); put("id", r.id); put("kind", r.kind); put("data", json.encodeToString(JsonObject.serializer(), r.data))
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
        }
    }

    fun clear() = transaction {
        for (t in listOf("cars", "records", "outbox", "files")) writableDatabase.delete(t, null, null)
    }
}
