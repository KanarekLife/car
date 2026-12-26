package io.github.kanareklife.car.data

import android.content.Context
import android.net.Uri
import android.os.Build
import android.util.Base64
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.content.edit
import io.github.kanareklife.car.BuildConfig
import io.github.kanareklife.car.core.json
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** A server's address as people type it: https unless they say otherwise. */
fun address(s: String) = s.trim().trimEnd('/').let { if (it == "" || "://" in it) it else "https://$it" }

/** Where the app is signed in. The file is private to the app and left out of backups. */
class Session(context: Context) {
    val store = context.getSharedPreferences("session", Context.MODE_PRIVATE)

    var server: String
        get() = store.getString("server", null) ?: BuildConfig.SERVER
        set(v) = store.edit { putString("server", address(v)) }
    var token: String?
        get() = store.getString("token", null)
        set(v) = store.edit(commit = true) { putString("token", v) }

    fun clear() = store.edit(commit = true) { clear().putString("server", server) }

    private fun random(): String = Base64.encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) }, FLAGS)

    /** Opens the sign-in page. It comes back with carapp://auth?code&state. */
    fun signIn(context: Context) {
        val state = random()
        val verifier = random()
        store.edit(commit = true) { putString("state", state).putString("verifier", verifier) }
        val challenge = Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()), FLAGS)
        val uri = Uri.parse("$server/app-login").buildUpon().appendQueryParameter("state", state).appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("device_name", "${Build.MANUFACTURER} ${Build.MODEL}").build()
        CustomTabsIntent.Builder().build().launchUrl(context, uri)
    }

    /** Swaps the code of the answer for this phone's token. Throws when that fails. */
    suspend fun finish(uri: Uri, api: Api) {
        val state = store.getString("state", null)
        val verifier = store.getString("verifier", null)
        store.edit(commit = true) { remove("state").remove("verifier") }
        if (state == null || verifier == null || uri.getQueryParameter("state") != state) throw ApiException(400, "This sign-in has expired. Start again.")
        val code = uri.getQueryParameter("code") ?: throw ApiException(403, "You didn't allow the sign-in.")
        val answer = api.text("POST", "/app-tokens", buildJsonObject {
            put("code", code)
            put("code_verifier", verifier)
            put("app_version", BuildConfig.VERSION_NAME)
        }.toString())
        token = json.parseToJsonElement(answer).jsonObject.getValue("token").jsonPrimitive.content
    }

    private companion object {
        const val FLAGS = Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
    }
}
