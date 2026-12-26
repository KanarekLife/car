package io.github.kanareklife.car.data

import io.github.kanareklife.car.BuildConfig
import io.github.kanareklife.car.core.json
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody

/** Sets the fields of [patch]; null removes one. */
@Serializable
data class Mutation(
    val id: String,
    @SerialName("car_id") val carId: String,
    @SerialName("record_id") val recordId: String,
    val kind: String,
    val patch: Map<String, JsonElement>? = null,
    val delete: Boolean = false,
)

@Serializable
data class SyncRequest(val cursors: Map<String, Long>, val mutations: List<Mutation>)

@Serializable
data class SyncResult(val id: String, val error: String = "")

@Serializable
data class SyncRecord(val id: String, val kind: String, val data: JsonObject, val deleted: Boolean = false)

@Serializable
data class SyncCar(val id: String, val role: String, val counter: Long, val reset: Boolean = false, val records: List<SyncRecord> = emptyList())

@Serializable
data class SyncAnswer(val results: List<SyncResult>, val cars: List<SyncCar>)

@Serializable
data class User(val id: String = "", val name: String = "", val prefs: Prefs = Prefs())

@Serializable
data class Me(val user: User = User(), val url: String = "")

/** Shared with the web app. Fields this version doesn't know are not kept, so add new ones here too. */
@Serializable
data class Prefs(
    val theme: String = "",
    @SerialName("default_car") val defaultCar: String = "",
    val consumption: String = "",
    @SerialName("odometer_mode") val odometerMode: String = "",
    @SerialName("snooze_days") val snoozeDays: Int = 7,
    val guess: Boolean = false,
    val reports: List<String> = emptyList(),
)

@Serializable
data class Member(@SerialName("user_id") val userId: String, val name: String, val role: String)

@Serializable
data class Invite(val url: String)

@Serializable
data class Change(
    val id: Long,
    val kind: String,
    val op: String,
    val before: JsonObject? = null,
    val after: JsonObject? = null,
    val user: String = "",
    val source: String,
    val undone: Boolean = false,
    val at: String,
    val label: String = "",
)

@Serializable
data class Preview(val format: String, val cars: List<String>? = null, val counts: Map<String, Int>? = null, val skipped: List<String>? = null)

@Serializable
data class Device(val id: String, val name: String, @SerialName("app_version") val appVersion: String = "", @SerialName("last_used_at") val lastUsedAt: String)

@Serializable
data class DeletedCar(@SerialName("car_id") val carId: String, val data: JsonObject)

/** [status] 0 means that the server wasn't reached. */
class ApiException(val status: Int, message: String) : IOException(message)

class Api(private val session: Session) {
    val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(120, TimeUnit.SECONDS).build()

    fun url(path: String, vararg query: Pair<String, String>) =
        (session.server + "/api" + path).toHttpUrl().newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()

    private suspend fun <T> call(method: String, path: String, body: RequestBody?, query: Array<out Pair<String, String>>, read: (okhttp3.ResponseBody) -> T): T =
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url(path, *query)).method(method, body ?: if (method == "GET" || method == "DELETE") null else ByteArray(0).toRequestBody())
                .header("X-Client-Version", BuildConfig.VERSION_NAME)
            session.token?.let { request.header("Authorization", "Bearer $it") }
            val response = try {
                http.newCall(request.build()).execute()
            } catch (e: IOException) {
                throw ApiException(0, "The server can't be reached. Check your connection.")
            }
            response.use {
                if (!it.isSuccessful) {
                    val text = try {
                        json.parseToJsonElement(it.body.string()).jsonObject.getValue("error").jsonPrimitive.content
                    } catch (e: Exception) {
                        "The server can't answer right now. Try again."
                    }
                    throw ApiException(it.code, text)
                }
                read(it.body)
            }
        }

    /** The answer's text, "" when it has none. */
    suspend fun text(method: String, path: String, body: String? = null, vararg query: Pair<String, String>): String =
        call(method, path, body?.toRequestBody("application/json".toMediaType()), query) { it.string() }

    suspend inline fun <reified T> get(path: String, vararg query: Pair<String, String>): T = json.decodeFromString(text("GET", path, null, *query))

    suspend fun sync(r: SyncRequest): SyncAnswer = json.decodeFromString(text("POST", "/sync", json.encodeToString(r)))

    suspend fun send(method: String, path: String, file: File, vararg query: Pair<String, String>): String =
        call(method, path, file.asRequestBody("application/octet-stream".toMediaType()), query) { it.string() }

    suspend fun download(path: String, to: File, vararg query: Pair<String, String>) {
        call("GET", path, null, query) { body ->
            to.parentFile?.mkdirs()
            val part = File(to.path + ".part")
            part.outputStream().use { body.byteStream().copyTo(it) }
            part.renameTo(to)
        }
    }
}
