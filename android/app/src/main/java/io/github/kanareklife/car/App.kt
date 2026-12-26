package io.github.kanareklife.car

import android.app.Application
import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.kanareklife.car.data.Api
import io.github.kanareklife.car.data.Db
import io.github.kanareklife.car.data.Repo
import io.github.kanareklife.car.data.Session
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var repo: Repo
        private set
    lateinit var updates: Updates
        private set
    private val use = InUse()
    val visible get() = use.visible
    val inUse get() = use.recently

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(use)
        val session = Session(this)
        val api = Api(session)
        updates = Updates(this, api.http)
        repo = Repo(this, session, api, Db(this), { refreshOutside(this) }, { requestSync(this) })
        createChannel(this)
        val work = WorkManager.getInstance(this)
        // The first needs no connection: deadlines come closer offline too.
        work.enqueueUniquePeriodicWork("deadlines", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<DeadlineWorker>(8, TimeUnit.HOURS).build())
        work.enqueueUniquePeriodicWork("sync", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS).setConstraints(ONLINE).build())
        scheduleUpdates(this)
        scope.launch { repo.load() }
    }
}

val Context.repo get() = (applicationContext as App).repo

private val ONLINE = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

/** Sends changes as soon as there is a connection, even when the app is closed by then. */
fun requestSync(context: Context) {
    WorkManager.getInstance(context).enqueueUniqueWork(
        "sync-now", ExistingWorkPolicy.APPEND_OR_REPLACE,
        OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(ONLINE).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build(),
    )
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        applicationContext.repo.load()
        return if (applicationContext.repo.sync()) Result.success() else Result.retry()
    }
}

class DeadlineWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        applicationContext.repo.load() // which also looks for deadlines
        return Result.success()
    }
}
