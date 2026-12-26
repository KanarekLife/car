// Updates from the GitHub releases. Android installs one only when it is signed with the same key.
package io.github.kanareklife.car

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.kanareklife.car.core.json
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request

/** The release's update.json; [apk] is relative to it. */
@Serializable
data class Release(val version: String, @SerialName("version_code") val versionCode: Long, val apk: String, val sha256: String)

data class UpdateState(val release: Release? = null, val busy: Boolean = false, val note: String = "")

class Updates(private val context: Context, private val http: OkHttpClient, private val feed: String = BuildConfig.UPDATES, private val installed: Long = BuildConfig.VERSION_CODE.toLong()) {
    private val store = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(UpdateState())
    private val one = Mutex()
    val state: StateFlow<UpdateState> = mutable

    /** Builds made for development have no address to update from. */
    val available get() = feed != ""
    val allowed get() = context.packageManager.canRequestPackageInstalls()
    var automatic: Boolean
        get() = store.getBoolean("automatic", true)
        set(v) = store.edit { putBoolean("automatic", v) }

    /** Android's page where the app is allowed to install updates. */
    fun permission() = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))

    fun note(text: String) = mutable.value.let { mutable.value = it.copy(busy = false, note = text) }

    private fun <T> fetch(url: String, read: (okhttp3.Response) -> T): T = http.newCall(Request.Builder().url(url).build()).execute().use {
        if (!it.isSuccessful) throw IOException("The update server answered ${it.code}. Try again later.")
        read(it)
    }

    /** Looks for a newer release; null when this is the newest. */
    suspend fun check(): Release? = withContext(Dispatchers.IO) {
        val newest = json.decodeFromString<Release>(fetch(feed) { it.body.string() })
        newest.takeIf { it.versionCode > installed }.also { mutable.value = mutable.value.copy(release = it) }
    }

    /** Downloads [release] and checks that it arrived whole. */
    suspend fun download(release: Release): File = withContext(Dispatchers.IO) {
        val to = File(context.cacheDir, "update.apk")
        val hash = MessageDigest.getInstance("SHA-256")
        fetch(feed.substringBeforeLast('/') + "/" + release.apk) { answer ->
            to.outputStream().use { out ->
                answer.body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        hash.update(buffer, 0, n)
                        out.write(buffer, 0, n)
                    }
                }
            }
        }
        if (hash.digest().joinToString("") { "%02x".format(it) } != release.sha256) {
            to.delete()
            throw IOException("The update was damaged on the way. Try again.")
        }
        to
    }

    /** Checks, downloads and hands the update to Android, which then restarts the app. False when there is nothing newer. */
    suspend fun update(): Boolean = one.withLock {
        mutable.value = mutable.value.copy(busy = true, note = "")
        try {
            val release = check()
            if (release == null) {
                note("This is the newest version.")
                return false
            }
            val file = download(release)
            withContext(Dispatchers.IO) {
                try {
                    install(file)
                } finally {
                    file.delete()
                }
            }
            true
        } catch (e: Exception) {
            note(if (e is IOException) e.message ?: "The update didn't work. Try again." else "The update didn't work. Try again.")
            throw e
        }
    }

    private fun install(file: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            setSize(file.length())
            // Android still asks when it wants to, for example the first time.
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("app", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                // Android adds the outcome to this intent, so it has to be mutable.
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                session.commit(PendingIntent.getBroadcast(context, id, Intent(context, InstallReceiver::class.java), flags).intentSender)
            }
        } catch (e: Exception) {
            installer.abandonSession(id)
            throw e
        }
    }
}

/** Hears from Android how the installation went. After a success the app has been replaced, so that isn't heard here. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as App
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> app.updates.note("")
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val ask = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
                app.updates.note("Android asks you to confirm the update.")
                if (app.visible) context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) else notifyUpdate(context, ask)
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> app.updates.note("The update was cancelled.")
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE, PackageInstaller.STATUS_FAILURE_INVALID ->
                app.updates.note("Android refused the update. Download the app again from the website.")
            PackageInstaller.STATUS_FAILURE_STORAGE -> app.updates.note("There isn't enough free space for the update.")
            else -> app.updates.note("The update didn't work. Try again.")
        }
    }
}

/** Once a day, but never while the app is in use: installing closes it, and a form that is being filled in would be lost. */
class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        if (!app.updates.available || !app.updates.automatic) return Result.success()
        return try {
            when {
                !app.updates.allowed -> app.updates.check()
                app.inUse -> return if (app.updates.check() == null) Result.success() else Result.retry()
                else -> app.updates.update()
            }
            Result.success()
        } catch (e: Exception) {
            if (runAttemptCount < 5) Result.retry() else Result.success()
        }
    }
}

fun scheduleUpdates(context: Context) {
    WorkManager.getInstance(context).enqueueUniquePeriodicWork(
        "updates", ExistingPeriodicWorkPolicy.KEEP,
        PeriodicWorkRequestBuilder<UpdateWorker>(24, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build()).build(),
    )
}

/** Whether a screen of the app is open, or was a moment ago. */
class InUse : android.app.Application.ActivityLifecycleCallbacks {
    private var open = 0
    private var left = 0L
    val visible get() = open > 0
    val recently get() = visible || left != 0L && SystemClock.elapsedRealtime() - left < TimeUnit.MINUTES.toMillis(15)

    override fun onActivityStarted(activity: Activity) {
        open++
    }

    override fun onActivityStopped(activity: Activity) {
        open--
        left = SystemClock.elapsedRealtime()
    }

    override fun onActivityCreated(activity: Activity, state: android.os.Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: android.os.Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
