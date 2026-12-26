// What the app shows outside its own screens: notifications about deadlines and the widget.
package io.github.kanareklife.car

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import io.github.kanareklife.car.core.Deadline
import io.github.kanareklife.car.core.Kind
import io.github.kanareklife.car.core.addDays
import io.github.kanareklife.car.core.deadlines
import io.github.kanareklife.car.core.left
import io.github.kanareklife.car.core.leftFirst
import io.github.kanareklife.car.core.today
import io.github.kanareklife.car.data.Mutation
import io.github.kanareklife.car.data.State
import io.github.kanareklife.car.data.newId
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive

private const val CHANNEL = "deadlines"
private const val UPDATES = "updates"

fun createChannel(context: Context) = context.getSystemService(NotificationManager::class.java).createNotificationChannels(
    listOf(
        NotificationChannel(CHANNEL, "Deadlines", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Service, inspection, insurance and other deadlines that are close or late" },
        NotificationChannel(UPDATES, "App updates", NotificationManager.IMPORTANCE_LOW).apply { description = "When Android wants you to confirm an update" },
    ),
)

/** Android wants a confirmation, but only an open app may show its question. */
@SuppressLint("MissingPermission") // checked first
fun notifyUpdate(context: Context, ask: Intent) {
    if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
    val open = PendingIntent.getActivity(context, 1, ask, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    NotificationManagerCompat.from(context).notify(
        UPDATES, 2,
        NotificationCompat.Builder(context, UPDATES).setSmallIcon(R.drawable.ic_notification).setColor(0xFF00603F.toInt())
            .setContentTitle("An update is ready").setContentText("Tap to install it").setContentIntent(open).setAutoCancel(true).build(),
    )
}

private fun open(context: Context, page: String, car: String?) = PendingIntent.getActivity(
    context, 0, Intent(Intent.ACTION_VIEW, Uri.parse("carapp://open/$page" + (car?.let { "?car=$it" } ?: "")), context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)

/** Brings notifications and widgets up to date with the data. */
fun refreshOutside(context: Context) {
    val state = context.repo.state.value
    if (!state.loaded && state.signedIn) return
    notifyDeadlines(context, state)
    val widgets = AppWidgetManager.getInstance(context)
    widgets.getAppWidgetIds(ComponentName(context, Widget::class.java)).forEach { widgets.updateAppWidget(it, widget(context, state)) }
}

/** Reminds once when a deadline comes close and once when it is reached. */
@SuppressLint("MissingPermission") // checked first
@Synchronized
private fun notifyDeadlines(context: Context, state: State) {
    val manager = NotificationManagerCompat.from(context)
    val store = context.getSharedPreferences("notified", Context.MODE_PRIVATE)
    val allowed = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    val current = mutableSetOf<String>()
    for (car in state.cars) {
        if (car.info.soldDate != "") continue
        for (d in car.data.deadlines(today())) {
            if (d.state !in listOf("soon", "overdue") || d.dismissed) continue
            current += d.id
            // A repeating deadline that started over has a new due date or odometer.
            val mark = "${d.state} ${d.dueDate} ${d.dueOdometer}"
            if (!allowed || store.getString(d.id, null) == mark) continue
            store.edit { putString(d.id, mark) }
            val snooze = PendingIntent.getBroadcast(context, 0, Intent(context, SnoozeReceiver::class.java).setData(Uri.parse("carapp://snooze/${car.id}/${d.id}")), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notification).setColor(0xFF00603F.toInt())
                .setContentTitle(d.title).setContentText(text(d, car.info.distanceUnit) + if (state.cars.size > 1) ", ${car.info.name}" else "")
                .setContentIntent(open(context, "deadlines", car.id)).setAutoCancel(true)
            if (car.canEdit) state.prefs.snoozeDays.let { n.addAction(0, "Snooze $it ${if (it == 1) "day" else "days"}", snooze) }
            manager.notify(d.id, 1, n.build())
        }
    }
    for (id in store.all.keys - current) { // dealt with, here or elsewhere
        manager.cancel(id, 1)
        store.edit { remove(id) }
    }
}

private fun text(d: Deadline, unit: String) = left(d, unit).joinToString { (a, u) -> "$a $u" + if (u.endsWith("late")) "" else " left" }

class SnoozeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val (car, id) = intent.data?.pathSegments?.takeIf { it.size == 2 } ?: return
        val app = context.applicationContext as App
        val done = goAsync()
        app.scope.launch {
            try {
                app.repo.load()
                val until = addDays(today(), app.repo.state.value.prefs.snoozeDays)
                app.repo.apply(listOf(Mutation(newId(), car, id, Kind.REMINDER, mapOf("snoozed_until" to JsonPrimitive(until)))))
            } finally {
                done.finish()
            }
        }
    }
}

class Widget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = ids.forEach { manager.updateAppWidget(it, widget(context, context.repo.state.value)) }
}

private fun widget(context: Context, state: State) = RemoteViews(context.packageName, R.layout.widget).apply {
    val car = state.cars.find { it.id == state.prefs.defaultCar } ?: state.cars.firstOrNull()
    val next = car?.data?.deadlines(today())?.filter { it.state != "snoozed" }.orEmpty().take(2)
    listOf(Triple(R.id.line1, R.id.name1, R.id.left1), Triple(R.id.line2, R.id.name2, R.id.left2)).forEachIndexed { i, (line, name, left) ->
        val d = next.getOrNull(i)
        setViewVisibility(line, if (d == null) View.GONE else View.VISIBLE)
        if (d != null) {
            setTextViewText(name, d.title)
            setTextViewText(left, leftFirst(d, car!!.info.distanceUnit).let { (a, u) -> "$a $u" })
        }
    }
    setViewVisibility(R.id.empty, if (next.isEmpty()) View.VISIBLE else View.GONE)
    setTextViewText(R.id.empty, if (state.signedIn) "Nothing is due" else "Sign in to see what is due")
    setOnClickPendingIntent(R.id.sign, open(context, "deadlines", car?.id))
    setOnClickPendingIntent(R.id.add, open(context, "refueling", car?.id))
}
