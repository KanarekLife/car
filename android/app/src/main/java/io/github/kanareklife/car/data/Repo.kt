package io.github.kanareklife.car.data

import android.content.Context
import androidx.core.content.edit
import io.github.kanareklife.car.core.CarData
import io.github.kanareklife.car.core.Kind
import io.github.kanareklife.car.core.Rec
import io.github.kanareklife.car.core.json
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

class Car(val id: String, val role: String, val records: List<Rec>) {
    val data by lazy { CarData(records) }
    val info get() = data.car
    val canEdit get() = role != "viewer"
    fun of(kind: String) = records.filter { it.kind == kind }
    fun find(id: String) = records.find { it.id == id }
}

data class State(
    val signedIn: Boolean,
    val loaded: Boolean = false,
    val cars: List<Car> = emptyList(),
    val me: Me = Me(),
    val waiting: Int = 0,
    val refused: List<Pending> = emptyList(),
    val syncing: Boolean = false,
    val offline: Boolean = false,
    val error: String = "",
) {
    val prefs get() = me.user.prefs
}

fun newId(): String = UUID.randomUUID().toString()

/** Applies changes to records the way the server does (internal/store/records.go). */
fun overlay(records: List<Rec>, changes: List<Mutation>): List<Rec> {
    if (changes.isEmpty()) return records
    val out = records.associateByTo(LinkedHashMap()) { it.carId to it.id }
    for (m in changes) {
        val key = m.carId to m.recordId
        if (m.delete) {
            out.remove(key)
            continue
        }
        val data = (out[key]?.data ?: JsonObject(emptyMap())).toMutableMap()
        m.patch.orEmpty().forEach { (k, v) -> if (v is JsonNull) data.remove(k) else data[k] = v }
        out[key] = Rec(m.recordId, m.carId, m.kind, JsonObject(data))
    }
    return out.values.toList()
}

/** The fields that differ; a field that is gone becomes null. */
fun diff(from: JsonObject, to: JsonObject) = buildMap {
    to.forEach { (k, v) -> if (from[k] != v) put(k, v) }
    from.keys.forEach { if (it !in to) put(it, JsonNull) }
}

/** The app's data. All of it is here, so everything but sharing and the change history works offline. */
class Repo(private val context: Context, val session: Session, val api: Api, private val db: Db, private val onChange: () -> Unit = {}, private val requestSync: () -> Unit = {}) {
    private val syncing = Mutex()
    private val writing = Mutex()
    private val current = MutableStateFlow(State(session.token != null, me = readMe()))
    val state: StateFlow<State> = current
    private val attachments = File(context.filesDir, "attachments")

    private fun readMe(): Me = session.store.getString("me", null)?.let { json.decodeFromString(it) } ?: Me()
    private fun writeMe(me: Me) = session.store.edit { putString("me", json.encodeToString(me)) }

    suspend fun load() = withContext(Dispatchers.IO) { writing.withLock { reload() } }

    private fun reload() {
        val outbox = db.outbox()
        val changes = outbox.filter { it.error == null }.map { it.mutation }
        val records = overlay(db.records(), changes).groupBy { it.carId }
        val stored = db.cars().associateBy { it.id }
        val cars = records.filterValues { l -> l.any { it.kind == Kind.CAR } }.map { (id, l) -> Car(id, stored[id]?.role ?: "owner", l) }
        val order = stored.keys.toList()
        current.update { s ->
            s.copy(loaded = true, cars = cars.sortedBy { order.indexOf(it.id).let { i -> if (i < 0) Int.MAX_VALUE else i } }, waiting = changes.size, refused = outbox.filter { it.error != null })
        }
        onChange()
    }

    /** Stores changes on the phone at once and sends them when there is a connection. */
    suspend fun apply(changes: List<Mutation>) {
        withContext(Dispatchers.IO) {
            writing.withLock {
                db.transaction { changes.forEach(db::enqueue) }
                reload()
            }
        }
        requestSync()
    }

    suspend fun patch(car: Car, record: Rec, to: JsonObject) = apply(listOf(change(car.id, record, to)))

    suspend fun drop(p: Pending) = withContext(Dispatchers.IO) { writing.withLock { db.drop(p.seq); reload() } }

    /** Exchanges changes with the server. Returns false when it should be tried again later. */
    suspend fun sync(): Boolean = syncing.withLock {
        if (session.token == null) return true
        current.update { it.copy(syncing = true) }
        try {
            withContext(Dispatchers.IO) { exchange() }
            current.update { it.copy(syncing = false, offline = false, error = "") }
            true
        } catch (e: ApiException) {
            if (e.status == 401) {
                // Signed out from elsewhere. Unsent changes stay for the next sign-in.
                session.token = null
                current.update { it.copy(signedIn = false, syncing = false, error = "You were signed out. Sign in again; your changes are kept.") }
                return true
            }
            current.update { it.copy(syncing = false, offline = e.status == 0, error = if (e.status == 0) "" else e.message.orEmpty()) }
            false
        }
    }

    private suspend fun exchange() {
        val dirty = session.store.getBoolean("prefs_dirty", false)
        if (dirty) {
            api.text("PUT", "/me/prefs", json.encodeToString(current.value.prefs))
            session.store.edit { putBoolean("prefs_dirty", false) }
        }
        val me = api.get<Me>("/me")
        if (session.store.getBoolean("prefs_dirty", false)) return exchange() // changed meanwhile
        val before = session.store.getString("user", null)
        if (before != null && before != me.user.id) { // someone else signed in: nothing of the old account may be sent
            db.clear()
            attachments.deleteRecursively()
        }
        session.store.edit { putString("user", me.user.id) }
        writeMe(me)
        current.update { it.copy(me = me) }

        // A car made offline must exist before its files, and files before the records naming them.
        val uploads = db.files().toMutableList()
        while (true) {
            val outbox = db.outbox().filter { it.error == null }.map { it.mutation }
            val batch = mutableListOf<Mutation>()
            for (m in outbox) {
                if (batch.size == BATCH) break
                val needed = uploads.filter { f -> f.carId == m.carId && m.patch?.get("attachments")?.toString()?.contains(f.id) == true }
                if (needed.isNotEmpty() && batch.isNotEmpty()) break
                for (f in needed) {
                    upload(f)
                    uploads -= f
                }
                batch += m
            }
            val answer = api.sync(SyncRequest(db.cars().associate { it.id to it.counter }, batch))
            writing.withLock {
                db.transaction {
                    for (r in answer.results) if (r.error == "") db.dequeue(r.id) else db.refuse(r.id, r.error)
                    db.merge(answer.cars)
                }
                reload()
            }
            if (batch.isEmpty() || batch.size == outbox.size) break
        }
        uploads.forEach { upload(it) } // no longer named by anything here, but harmless
    }

    private suspend fun upload(f: PendingFile) {
        try {
            api.send("PUT", "/cars/${f.carId}/files/${f.id}", file(f.id), "name" to f.name)
        } catch (e: ApiException) {
            if (e.status !in 400..499 || e.status == 401) throw e // the record is refused then, with a reason
        }
        db.dropFile(f.id)
    }

    // ---------- files ----------

    fun file(id: String) = File(attachments, id)

    /** Keeps a file on the phone until it is uploaded, and afterwards for reading it offline. */
    suspend fun attach(carId: String, name: String, write: (File) -> Unit): String = withContext(Dispatchers.IO) {
        val id = newId()
        attachments.mkdirs()
        write(file(id))
        if (file(id).length() > MAX_FILE) {
            file(id).delete()
            throw ApiException(413, "Files can be at most 20 MB")
        }
        db.addFile(PendingFile(carId, id, name.take(200)))
        id
    }

    suspend fun open(carId: String, id: String): File {
        if (!file(id).exists()) api.download("/cars/$carId/files/$id", file(id))
        return file(id)
    }

    // ---------- account ----------

    fun setPrefs(prefs: Prefs) {
        val me = current.value.me.let { it.copy(user = it.user.copy(prefs = prefs)) }
        writeMe(me)
        session.store.edit { putBoolean("prefs_dirty", true) }
        current.update { it.copy(me = me) }
        onChange()
        requestSync()
    }

    suspend fun signedIn() {
        current.update { it.copy(signedIn = true, error = "") }
        sync()
    }

    /** Signs out and forgets everything, also changes that were not sent. */
    suspend fun signOut() = withContext(Dispatchers.IO) {
        try {
            val device = json.parseToJsonElement(api.text("GET", "/me")).let { (it as JsonObject)["device"].toString().trim('"') }
            api.text("DELETE", "/devices/$device")
        } catch (e: ApiException) {
            // Offline: the token stays listed on the web, where it can be removed.
        }
        writing.withLock {
            db.clear()
            attachments.deleteRecursively()
            session.clear()
            current.value = State(false)
        }
        onChange()
    }

    companion object {
        const val BATCH = 200
        const val MAX_FILE = 20L shl 20
        fun change(carId: String, record: Rec, to: JsonObject) = Mutation(newId(), carId, record.id, record.kind, diff(record.data, to))
    }
}
