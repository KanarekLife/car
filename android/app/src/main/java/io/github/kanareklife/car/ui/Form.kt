// The form that adds and edits every kind of record.
package io.github.kanareklife.car.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.CancellationSignal
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kanareklife.car.core.CarInfo
import io.github.kanareklife.car.core.Kind
import io.github.kanareklife.car.core.Rec
import io.github.kanareklife.car.core.Reminder
import io.github.kanareklife.car.core.consumptionIn
import io.github.kanareklife.car.core.consumptionUnit
import io.github.kanareklife.car.core.json
import io.github.kanareklife.car.core.num
import io.github.kanareklife.car.core.now
import io.github.kanareklife.car.core.parse
import io.github.kanareklife.car.core.showDate
import io.github.kanareklife.car.core.symbol
import io.github.kanareklife.car.core.today
import io.github.kanareklife.car.core.volumeName
import io.github.kanareklife.car.core.volumeUnit
import io.github.kanareklife.car.data.Car
import io.github.kanareklife.car.data.Mutation
import io.github.kanareklife.car.data.Repo
import io.github.kanareklife.car.data.diff
import io.github.kanareklife.car.data.newId
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToLong
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

fun Reminder.toJson() = json.encodeToJsonElement(this) as JsonObject

// ---------- inputs ----------

@Composable
private fun Row2(label: String, hint: String, error: String, content: @Composable () -> Unit) {
    val rule = if (error != "") colors.danger else colors.rule
    Column {
        Row(Modifier.fillMaxWidth().drawBehind { drawLine(rule, Offset(0f, size.height), Offset(size.width, size.height), 2.dp.toPx()) }.heightIn(min = 56.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Text(label, Modifier.weight(.8f), color = colors.muted)
            Row(Modifier.weight(1f), Arrangement.End) { content() }
        }
        if (error != "" || hint != "") Text(error.ifEmpty { hint }, Modifier.padding(top = 4.dp), Type.small, if (error != "") colors.danger else colors.muted)
    }
}

@Composable
fun TextRow(label: String, value: String, hint: String = "", error: String = "", number: Boolean = false, suggest: List<String> = emptyList(), onChange: (String) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Column {
        Row2(label, hint, error) {
            BasicTextField(
                value, onChange,
                Modifier.fillMaxWidth().padding(vertical = 12.dp).onFocusChanged { focused = it.isFocused }.semantics { contentDescription = label },
                textStyle = (if (number) Type.field else Type.field.copy(fontSize = Type.heading.fontSize)).copy(color = colors.text, textAlign = TextAlign.End),
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences.takeIf { !number } ?: KeyboardCapitalization.None, keyboardType = if (number) KeyboardType.Decimal else KeyboardType.Text, imeAction = ImeAction.Next),
                cursorBrush = SolidColor(colors.mark), singleLine = true,
            )
        }
        val fitting = if (focused) suggest.filter { it != value && it.contains(value, true) }.take(4) else emptyList()
        if (fitting.isNotEmpty()) Column(Modifier.padding(top = 6.dp)) { Buttons { fitting.forEach { s -> Button(s) { onChange(s) } } } }
    }
}

@Composable
fun DateRow(label: String, value: String, hint: String = "", error: String = "", withTime: Boolean = false, required: Boolean = true, onChange: (String) -> Unit) {
    var picking by remember { mutableStateOf("") }
    Row2(label, hint, error) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (value == "") "Not set" else showDate(value), Modifier.clickable { picking = "date" }.padding(vertical = 14.dp), Type.heading, if (value == "") colors.muted else colors.text)
            if (withTime && value.length > 10) Text(value.drop(11), Modifier.clickable { picking = "time" }.padding(vertical = 14.dp), Type.heading)
            if (!required && value != "") Text("✕", Modifier.clickable(onClickLabel = "Clear") { onChange("") }.padding(12.dp, 14.dp), color = colors.muted)
        }
    }
    if (picking == "date") {
        val s = rememberDatePickerState((if (value == "") LocalDate.now() else LocalDate.parse(value.take(10))).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        DatePickerDialog({ picking = "" }, {
            Button("OK", look = Look.ACTION) {
                s.selectedDateMillis?.let { onChange(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString() + value.drop(10)) }
                picking = ""
            }
        }, dismissButton = { Button("Cancel") { picking = "" } }) { DatePicker(s) }
    }
    if (picking == "time") TimeDialog(value.drop(11), { picking = "" }) { onChange(value.take(11) + it); picking = "" }
}

@Composable
private fun TimeDialog(value: String, onClose: () -> Unit, onPick: (String) -> Unit) {
    val (h, m) = value.ifEmpty { now().drop(11) }.split(":").map { it.toInt() }
    val s = rememberTimePickerState(h, m, true)
    Ask("Time", "OK", onClose, onConfirm = { onPick(String.format(Locale.ROOT, "%02d:%02d", s.hour, s.minute)) }) { TimePicker(s) }
}

@Composable
private fun TimeRow(label: String, value: String, error: String, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row2(label, "", error) {
        Text(value.ifEmpty { "Not set" }, Modifier.clickable { open = true }.padding(vertical = 14.dp), Type.heading, if (value == "") colors.muted else colors.text)
        if (value != "") Text("✕", Modifier.clickable(onClickLabel = "Clear") { onChange("") }.padding(12.dp, 14.dp), color = colors.muted)
    }
    if (open) TimeDialog(value, { open = false }) { onChange(it); open = false }
}

@Composable
private fun FieldInput(f: Field, label: String, hint: String, value: Any, error: String, car: Car, onChange: (Any) -> Unit) {
    val s = value as? String ?: ""
    val number = f.type in listOf(FieldType.INT, FieldType.MONEY, FieldType.VOLUME, FieldType.DECIMAL)
    when (f.type) {
        FieldType.CHECK -> Check(label, value == true, hint, onChange)
        FieldType.SELECT -> Row2(label, hint, error) { Choice(s, f.options, style = Type.heading, onChange = onChange) }
        FieldType.DATE, FieldType.MOMENT -> DateRow(label, s, hint, error, f.type == FieldType.MOMENT, f.required, onChange)
        FieldType.TIME -> TimeRow(label, s, error, onChange)
        else -> TextRow(if (f.type == FieldType.MONEY) "$label, ${symbol(car.info.currency)}" else label, s, hint, error, number, f.suggest) { onChange(if (f.key == "currency") it.uppercase() else it) }
    }
}

// ---------- the form ----------

private fun tripType(v: Map<String, JsonElement>) = listOf("business", "private", "commute").filter { v[it] != null && v[it].toString() != "0" }.let { if (it.size == 1) it[0] else if (it.isEmpty()) "private" else "mixed" }

private fun plain(n: Double, digits: Int) = if (n.isFinite()) String.format(Locale.ROOT, "%.${digits}f", n) else ""

/** Fills in the third of volume, price and total. */
internal fun balance(d: Draft, changed: String): Draft {
    val (volume, price, total) = listOf("volume", "\$price", "total").map { parse(d.text(it)) }
    val v = volume?.takeIf { it > 0 }
    val p = price?.takeIf { it > 0 }
    return when (changed) {
        "total" -> if (total == null) d else if (v != null) d + ("\$price" to plain(total / v, 3)) else if (p != null) d + ("volume" to plain(total / p, 2)) else d
        "volume" -> if (v == null) d else if (p != null) d + ("total" to plain(v * p, 2)) else if (total != null) d + ("\$price" to plain(total / v, 3)) else d
        "\$price" -> if (p == null) d else if (v != null) d + ("total" to plain(v * p, 2)) else if (total != null) d + ("volume" to plain(total / p, 2)) else d
        else -> d
    }
}

@Composable
fun FormScreen(repo: Repo, car: Car, kind: String, record: Rec?, start: JsonObject?, onClose: (saved: String?) -> Unit, message: (String, (suspend () -> Unit)?) -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val state by repo.state.collectAsStateWithLifecycle()
    val prefs = state.prefs
    val fields = remember { fieldsOf(kind, car) }
    val source = remember { record?.data ?: JsonObject(initial(kind, car) + start.orEmpty()) }
    var draft by remember {
        mutableStateOf(toDraft(fields, source) + buildMap {
            val v = parse(source["volume"]?.toString() ?: "")
            if (kind == Kind.REFUELING && v != null && v > 0) put("\$price", plain(source["total"].toString().toDouble() * 10 / v, 3))
            if (kind == Kind.TRIP) put("\$type", tripType(source))
        })
    }
    var errors by remember { mutableStateOf(mapOf<String, String>()) }
    var more by remember { mutableStateOf(record != null) }
    var byTrip by remember { mutableStateOf(kind == Kind.REFUELING && record == null && prefs.odometerMode == "trip") }
    var place by remember { mutableStateOf(source["lat"]?.let { it.toString().toDouble() to source["lon"].toString().toDouble() }) }
    var busy by remember { mutableStateOf(false) }

    val c = car.info
    val category = draft.text("category")
    val before = if (kind == Kind.REFUELING) car.data.refuelings.lastOrNull { it.id != record?.id && it.v.category == category && it.v.date <= draft.text("date").ifEmpty { "9999" } }?.v else null
    val typed = parse(draft.text("odometer"))
    val reading = typed?.let { if (byTrip) it + (before?.odometer ?: 0) else it }
    val distance = if (reading != null && before != null) reading - before.odometer else null
    val volume = parse(draft.text("volume"))

    fun change(f: Field, x: Any) {
        var d = draft + (f.key to x)
        if (kind == Kind.REFUELING) d = balance(d, f.key)
        if (kind == Kind.TRIP && f.key == "route" && record == null) {
            car.of(kind).filter { it.text("route") == x }.maxByOrNull { it.text("date") }?.let { same ->
                d = d + mapOf("purpose" to d.text("purpose").ifEmpty { same.text("purpose") }, "companies" to d.text("companies").ifEmpty { same.text("companies") }, "\$type" to tripType(same.data))
            }
        }
        draft = d
    }

    fun locate() = scope.launch {
        val at = position(context)
        if (at == null) return@launch message("Your location isn't available right now.", null)
        place = at
        nearestStation(car, at)?.let { draft = draft + ("station" to it) }
    }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { if (it.values.any { ok -> ok }) locate() }
    if (kind == Kind.REFUELING && record == null) LaunchedEffect(Unit) { if (mayLocate(context)) locate() }

    fun save() {
        val (values, bad) = fromDraft(fields, draft)
        fun keep(vararg keys: String) = keys.forEach { k -> record?.data?.get(k)?.let { values[k] = it } }
        when (kind) {
            Kind.REFUELING -> {
                values.remove("\$price")
                if ("odometer" in values) values["odometer"] = JsonPrimitive(reading!!.roundToLong())
                place?.let { (lat, lon) -> values["lat"] = JsonPrimitive(lat); values["lon"] = JsonPrimitive(lon) }
                if (volume != null && volume <= 0) bad["volume"] = "This must be more than zero"
            }
            Kind.TRIP -> {
                val type = draft.text("\$type")
                values.remove("\$type")
                val driven = values["odometer_end"]?.let { it.toString().toLong() - (values["odometer_start"]?.toString()?.toLong() ?: 0) }
                if (driven != null && driven < 0) bad["odometer_end"] = "This is before the start"
                if (type != "mixed" && driven != null && driven > 0) values[type] = JsonPrimitive(driven)
                keep("start_lat", "start_lon", "end_lat", "end_lon")
            }
            Kind.REMINDER -> {
                if (("after_count" in values) != ("after_unit" in values)) bad["after_count"] = "Give both a number and a unit"
                if (listOf("after_count", "after_distance", "due_date").none { it in values }) bad["due_date"] = "Give a date, a time or a distance"
                keep("snoozed_until", "dismissed", "done_date")
            }
            Kind.CAR -> values["tanks"]?.let { t -> values["tanks"] = JsonElementList(t) }
        }
        errors = bad
        if (bad.isNotEmpty()) {
            more = true
            return message("Something is missing. Look for the red lines.", null)
        }
        busy = true
        scope.launch {
            val id = record?.id ?: if (kind == Kind.CAR) car.id else newId()
            val list = mutableListOf(Mutation(newId(), car.id, id, kind, diff(record?.data ?: JsonObject(emptyMap()), JsonObject(values))))
            val reminder = draft.text("reminder_id").takeIf { kind == Kind.SERVICE && it != "" && it != record?.text("reminder_id") }?.let(car::find)
            if (reminder != null) {
                val r = json.decodeFromJsonElement<Reminder>(reminder.data)
                list += Repo.change(car.id, reminder, r.done(draft.text("date").take(10), values["odometer"]?.toString()?.toLong() ?: r.startOdometer).toJson())
            }
            repo.apply(list)
            onClose(id)
        }
    }

    Page(
        if (record != null) NAMES.getValue(kind) else "Add ${NAMES.getValue(kind).lowercase()}", { onClose(null) },
        action = if (record != null && kind != Kind.CAR) ({
            Text("Delete", Modifier.clickable {
                scope.launch {
                    repo.apply(listOf(Mutation(newId(), car.id, record.id, kind, delete = true)))
                    onClose(null)
                    message("${NAMES[kind]} deleted") { repo.apply(listOf(Mutation(newId(), car.id, record.id, kind, record.data))) }
                }
            }.padding(vertical = 14.dp), Type.strong, colors.onAsphalt)
        }) else null,
        below = if (kind == Kind.REFUELING) ({
            Text(if (reading != null) "${num(reading)} ${c.distanceUnit}" else "${num(car.data.odometer)} ${c.distanceUnit}", style = Type.odometer, color = colors.onAsphalt)
            Text(when {
                before == null -> "The first refueling"
                distance == null || distance <= 0 -> "Last one at ${num(before.odometer)} ${c.distanceUnit}"
                else -> "${num(distance)} ${c.distanceUnit} since the last one"
            }, color = colors.onAsphalt)
        }) else null,
        footer = {
            Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(20.dp, 8.dp), Arrangement.spacedBy(8.dp)) {
                Button("Save ${NAMES.getValue(kind).lowercase()}", Modifier.fillMaxWidth(), Look.ACTION, !busy) { save() }
            }
        },
    ) {
        val shown = fields.filter { it.show(draft) }
        for (f in shown) {
            if (f.more && !more) {
                if (f == shown.first { it.more }) Button("More details") { more = true }
                continue
            }
            when (f.type) {
                FieldType.LIST -> ListInput(f, draft, errors, car) { change(f, it) }
                FieldType.FILES -> FilesInput(f, repo, car, draft, message) { edit ->
                    @Suppress("UNCHECKED_CAST") run { draft = draft + (f.key to edit(draft[f.key] as List<JsonElement>)) }
                }
                FieldType.NOTE -> Column {
                    Text(f.label, color = colors.muted)
                    val rule = colors.rule
                    BasicTextField(draft.text(f.key), { change(f, it) },
                        Modifier.fillMaxWidth().drawBehind { drawLine(rule, Offset(0f, size.height), Offset(size.width, size.height), 2.dp.toPx()) }.heightIn(min = 56.dp).padding(vertical = 8.dp).semantics { contentDescription = f.label },
                        textStyle = Type.body.copy(color = colors.text), keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences), cursorBrush = SolidColor(colors.mark))
                }
                else -> FieldInput(f, refuelingLabel(kind, f, c, category, byTrip), f.hint, draft[f.key] ?: "", errors[f.key] ?: "", car) { change(f, it) }
            }
            if (kind == Kind.REFUELING) when (f.key) {
                "odometer" -> if (before != null && record == null) Link(if (byTrip) "Enter the odometer instead" else "Enter the trip meter instead") {
                    byTrip = !byTrip
                    draft = draft + ("odometer" to "")
                    repo.setPrefs(prefs.copy(odometerMode = if (byTrip) "trip" else "total"))
                }
                "partial" -> if (category !in listOf("additives", "electricity") && !draft.on("partial") && before?.partial == false && distance != null && distance > 0 && volume != null && volume > 0) Sign {
                    SignLine("This tank", num(consumptionIn(volume / distance * 100, c, category, prefs.consumption), 1), consumptionUnit(c, category, prefs.consumption))
                }
                "station" -> if (place == null) Link("Find the station by location") { askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }
            }
        }
    }
}

/** Gives new tanks an id. */
private fun JsonElementList(tanks: JsonElement) = kotlinx.serialization.json.JsonArray((tanks as kotlinx.serialization.json.JsonArray).map { t ->
    JsonObject((t as JsonObject) + ("id" to (t["id"] ?: JsonPrimitive(newId()))))
})

private fun refuelingLabel(kind: String, f: Field, c: CarInfo, category: String, byTrip: Boolean) = when {
    kind != Kind.REFUELING -> f.label
    f.key == "volume" -> volumeName(c, category)
    f.key == "\$price" -> "Price per ${volumeUnit(c, category)}, ${symbol(c.currency)}"
    f.key == "odometer" && byTrip -> "Since the last one, ${c.distanceUnit}"
    else -> f.label
}

@Composable
private fun ListInput(f: Field, draft: Draft, errors: Map<String, String>, car: Car, onChange: (List<Draft>) -> Unit) {
    @Suppress("UNCHECKED_CAST") val list = draft[f.key] as List<Draft>
    Heading(f.label)
    list.forEachIndexed { i, e ->
        Card {
            f.fields.forEach { x -> FieldInput(x, x.label, x.hint, e[x.key] ?: "", errors["${f.key}.$i.${x.key}"] ?: "", car) { v -> onChange(list.mapIndexed { k, o -> if (k == i) o + (x.key to v) else o }) } }
            Link("Remove ${f.item}") { onChange(list.filterIndexed { k, _ -> k != i }) }
        }
    }
    Button("Add ${f.item}") { onChange(list + toDraft(f.fields, JsonObject(emptyMap()))) }
}

@Composable
private fun FilesInput(f: Field, repo: Repo, car: Car, draft: Draft, message: (String, (suspend () -> Unit)?) -> Unit, edit: ((List<JsonElement>) -> List<JsonElement>) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var photo by remember { mutableStateOf<File?>(null) }
    fun add(uri: Uri, name: String) = scope.launch {
        try {
            val id = repo.attach(car.id, name) { to -> context.contentResolver.openInputStream(uri)!!.use { i -> to.outputStream().use { i.copyTo(it) } } }
            edit { it + buildJsonObject { put("id", id); put("name", name) } }
        } catch (e: Exception) {
            message(e.message ?: "This file can't be read", null)
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { it.forEach { u -> add(u, displayName(context, u)) } }
    val shoot = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) photo?.let { add(Uri.fromFile(it), "Photo ${now().replace('T', ' ').replace(':', '.')}.jpg") } }
    @Suppress("UNCHECKED_CAST") val list = draft[f.key] as List<JsonElement>
    Heading(f.label)
    list.forEach { a ->
        Line {
            Text(a.attachmentName(), Modifier.weight(1f))
            Link("Remove") { edit { l -> l.filter { it.attachmentId() != a.attachmentId() } } }
        }
    }
    Buttons {
        Button("Take a photo") {
            val to = File(context.cacheDir, "shared/${newId()}.jpg").also { it.parentFile!!.mkdirs(); photo = it }
            runCatching { shoot.launch(FileProvider.getUriForFile(context, context.packageName + ".files", to)) }.onFailure { message("There is no camera app", null) }
        }
        Button("Choose files") { pick.launch(arrayOf("image/*", "application/pdf")) }
    }
}

internal fun displayName(context: Context, uri: Uri): String = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "File"

// ---------- places ----------

private fun mayLocate(context: Context) = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

private suspend fun position(context: Context): Pair<Double, Double>? = withTimeoutOrNull(12_000) {
    val m = context.getSystemService(LocationManager::class.java)
    val provider = listOf("fused", LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).firstOrNull { it in m.allProviders && m.isProviderEnabled(it) } ?: return@withTimeoutOrNull null
    suspendCancellableCoroutine { k ->
        val stop = CancellationSignal()
        k.invokeOnCancellation { stop.cancel() }
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30) m.getCurrentLocation(provider, stop, context.mainExecutor) { l -> if (k.isActive) k.resume(l?.let { round(it.latitude) to round(it.longitude) }) }
            else k.resume(m.getLastKnownLocation(provider)?.takeIf { System.currentTimeMillis() - it.time < 300_000 }?.let { round(it.latitude) to round(it.longitude) })
        } catch (e: SecurityException) {
            k.resume(null)
        }
    }
}

private fun round(d: Double) = (d * 100_000).roundToLong() / 100_000.0

/** The station whose earlier refuelings were within 300 m. */
fun nearestStation(car: Car, at: Pair<Double, Double>): String? {
    val rad = Math.PI / 180
    return car.data.refuelings.map { it.v }.filter { it.lat != null && it.lon != null && it.station != "" }
        .map { it.station to hypot((it.lon!! - at.second) * rad * cos(at.first * rad), (it.lat!! - at.first) * rad) * 6_371_000 }
        .filter { it.second <= 300 }.minByOrNull { it.second }?.first
}
