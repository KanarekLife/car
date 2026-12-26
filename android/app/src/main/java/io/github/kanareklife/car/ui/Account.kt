// The car's own page, its change history, and the settings. Parts of these need a connection.
package io.github.kanareklife.car.ui

import android.content.ClipData
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kanareklife.car.App
import io.github.kanareklife.car.BuildConfig
import io.github.kanareklife.car.Updates
import io.github.kanareklife.car.core.CATEGORY
import io.github.kanareklife.car.core.CONSUMPTION_UNITS
import io.github.kanareklife.car.core.Kind
import io.github.kanareklife.car.core.num
import io.github.kanareklife.car.core.showDate
import io.github.kanareklife.car.core.today
import io.github.kanareklife.car.core.volumeUnit
import io.github.kanareklife.car.data.Car
import io.github.kanareklife.car.data.Change
import io.github.kanareklife.car.data.DeletedCar
import io.github.kanareklife.car.data.Device
import io.github.kanareklife.car.data.Invite
import io.github.kanareklife.car.data.Member
import io.github.kanareklife.car.data.Mutation
import io.github.kanareklife.car.data.Preview
import io.github.kanareklife.car.data.Repo
import io.github.kanareklife.car.data.State
import io.github.kanareklife.car.core.json
import io.github.kanareklife.car.data.newId
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

private val ROLE = listOf("owner" to "Owner", "editor" to "Can edit", "viewer" to "Can view")
private val STAMP = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ENGLISH)
private fun stamp(at: String) = Instant.parse(at).atZone(ZoneId.systemDefault()).format(STAMP)

private fun copy(context: Context, text: String) =
    context.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Car", text))

/** Runs one request at a time and shows why it failed. */
private class Runner(private val scope: CoroutineScope, private val message: (String, (suspend () -> Unit)?) -> Unit) {
    var busy by mutableStateOf(false)
    operator fun invoke(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                action()
            } catch (e: Exception) {
                message(e.message ?: "That didn't work", null)
            } finally {
                busy = false
            }
        }
    }
}

@Composable
fun CarScreen(n: Nav) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val run = remember { Runner(scope, n.message) }
    val car = n.car
    val c = car.info
    val state by n.repo.state.collectAsStateWithLifecycle()
    val me = state.me.user
    var members by remember { mutableStateOf<List<Member>?>(null) }
    var failed by remember { mutableStateOf("") }
    var again by remember { mutableIntStateOf(0) }
    var role by remember { mutableStateOf("editor") }
    var invite by remember { mutableStateOf("") }
    var asking by remember { mutableStateOf(false) }
    val owner = car.role == "owner"
    LaunchedEffect(again) { try { members = n.repo.api.get("/cars/${car.id}/members"); failed = "" } catch (e: Exception) { failed = e.message.orEmpty() } }
    Page(c.name, n.back) {
        fun fact(vararg parts: String?) = parts.filter { !it.isNullOrEmpty() }.joinToString(", ")
        listOf(
            "Make and model" to c.fullName,
            "Year" to if (c.year > 0) c.year.toString() else "",
            "Registration" to c.plate,
            "VIN" to c.vin,
            "Bought" to fact(c.purchaseDate.takeIf { it != "" }?.let(::showDate), if (c.purchasePrice > 0) n.cash(c.purchasePrice) else null, if (c.initialOdometer > 0) "at ${num(c.initialOdometer)} ${n.unit}" else null),
            "Sold" to if (c.soldDate != "") fact(showDate(c.soldDate), if (c.salePrice > 0) n.cash(c.salePrice) else null) else "",
            "Tanks" to c.tanks.joinToString { it.name.ifEmpty { CATEGORY.getValue(it.category) } + if (it.capacity > 0) " ${num(it.capacity / 1000.0)} ${volumeUnit(c, it.category)}" else "" },
            "Note" to c.note,
        ).filter { it.second != "" }.forEach { (k, v) ->
            Line {
                Text(k, Modifier.weight(.7f), color = colors.muted)
                Text(v, Modifier.weight(1f))
            }
        }
        Buttons {
            if (car.canEdit) Button("Edit car") { n.edit(Kind.CAR, car.find(car.id), null) }
            Button("Change history") { n.go("history") }
            Button("Report for a buyer") { n.go("sale") }
        }
        Heading("People")
        if (failed != "") Lead(failed)
        members?.forEach { m ->
            Line {
                Text(m.name + if (m.userId == me.id) " (you)" else "", Modifier.weight(1f))
                if (owner && m.userId != me.id) {
                    Choice(m.role, ROLE) { run { n.repo.api.text("PUT", "/cars/${car.id}/members/${m.userId}", """{"role":"$it"}"""); again++ } }
                    Link("Remove") { run { n.repo.api.text("DELETE", "/cars/${car.id}/members/${m.userId}"); again++ } }
                } else Text(ROLE.first { it.first == m.role }.second)
            }
        }
        if (owner && members != null) Line {
            Choice(role, ROLE.drop(1), Modifier.weight(1f)) { role = it }
            Button("Make an invitation link", enabled = !run.busy) { run { invite = n.repo.api.text("POST", "/cars/${car.id}/invites", """{"role":"$role"}""").let { json.decodeFromString<Invite>(it).url } } }
        }
        if (invite != "") Card {
            Text(invite, style = Type.small)
            Text("Works once, for 7 days. Whoever opens it first gets access.", style = Type.small, color = colors.muted)
            Link("Copy") { copy(context, invite) }
        }
        Heading("Remove")
        Button(if (owner) "Delete this car" else "Leave this car", look = Look.DANGER) { asking = true }
    }
    if (asking) Ask("${if (owner) "Delete" else "Leave"} ${c.name}?", if (owner) "Delete car" else "Leave", { asking = false }, danger = true, onConfirm = {
        asking = false
        run {
            if (owner) n.repo.apply(listOf(Mutation(newId(), car.id, car.id, Kind.CAR, delete = true)))
            else {
                n.repo.api.text("DELETE", "/cars/${car.id}/members/${me.id}")
                n.repo.sync()
            }
            n.go("road")
        }
    }) { Text(if (owner) "It disappears with all its records for everyone you share it with. You can restore it in Settings." else "You need a new invitation to see this car again.") }
}

// ---------- change history ----------

private val SOURCE = mapOf("web" to "on the web", "android" to "on Android", "agent" to "by an AI agent", "import" to "from an import")
private val VERB = mapOf("create" to "added", "update" to "changed", "delete" to "deleted")

private fun shown(f: Field?, x: JsonElement?): String = when {
    x == null || x is JsonNull -> "empty"
    x is JsonArray -> "${x.size} ${if (x.size == 1) "item" else "items"}"
    else -> {
        val s = x.jsonPrimitive.contentOrNull ?: ""
        val n = if (x.jsonPrimitive.isString) null else x.jsonPrimitive.longOrNull
        when {
            s == "true" -> "yes"
            f?.type == FieldType.MONEY && n != null -> num(n / 100.0, 2)
            f?.type == FieldType.VOLUME && n != null -> num(n / 1000.0, 2)
            else -> f?.options?.find { it.first == s }?.second ?: n?.let { num(it) } ?: s.take(80)
        }
    }
}

@Composable
fun HistoryScreen(n: Nav) {
    val scope = rememberCoroutineScope()
    val run = remember { Runner(scope, n.message) }
    var list by remember { mutableStateOf(listOf<Change>()) }
    var more by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf("") }
    suspend fun load(before: Long) {
        val page = n.repo.api.get<List<Change>>("/cars/${n.car.id}/changes", "before" to before.toString())
        list = (if (before == 0L) emptyList() else list) + page
        more = page.size == 50
    }
    LaunchedEffect(Unit) { try { load(0) } catch (e: Exception) { failed = e.message.orEmpty() } }
    Page("Change history", n.back) {
        Lead(failed.ifEmpty { "Every change by you, the people you share with, and AI agents." })
        list.forEach { c ->
            val fields = remember(c.kind) { fieldsOf(c.kind, n.car) }
            Card(Modifier.alpha(if (c.undone) .6f else 1f)) {
                Text("${NAMES[c.kind]} ${c.label}".trim() + " ${VERB[c.op]}", style = Type.strong)
                Text(listOf(SOURCE[c.source] ?: c.source, c.user, stamp(c.at)).filter { it != "" }.joinToString(), style = Type.small, color = colors.muted)
                if (c.op == "update") c.after?.forEach { (k, v) ->
                    val f = fields.find { it.key == k }
                    Text("${f?.label ?: k.replace('_', ' ')}: ${shown(f, c.before?.get(k))} → ${shown(f, v)}", style = Type.small)
                }
                if (c.undone) Text("Undone", style = Type.small)
                else if (n.car.canEdit && (c.kind != Kind.CAR || c.op == "update")) Link("Undo") {
                    run {
                        n.repo.api.text("POST", "/cars/${n.car.id}/changes/${c.id}/undo")
                        n.repo.sync()
                        load(0)
                        n.message("Change undone", null)
                    }
                }
            }
        }
        if (more) Button("Show more", enabled = !run.busy) { run { load(list.last().id) } }
    }
}

// ---------- settings ----------

@Composable
fun SettingsScreen(repo: Repo, state: State, back: (() -> Unit)?, openCar: (String) -> Unit, addCar: () -> Unit, message: (String, (suspend () -> Unit)?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val run = remember { Runner(scope, message) }
    val prefs = state.prefs
    var devices by remember { mutableStateOf(listOf<Device>()) }
    var deleted by remember { mutableStateOf(listOf<DeletedCar>()) }
    var again by remember { mutableIntStateOf(0) }
    var leaving by remember { mutableStateOf(false) }
    LaunchedEffect(again, state.cars.size, state.waiting) {
        try {
            devices = repo.api.get("/devices")
            deleted = repo.api.get("/cars/deleted")
        } catch (e: Exception) {
            // Offline: the lists stay empty.
        }
    }
    Page("Settings", back) {
        if (state.waiting > 0) Lead("${num(state.waiting)} ${if (state.waiting == 1) "change waits" else "changes wait"} for a connection.")
        @Composable
        fun pick(label: String, value: String, options: List<Pair<String, String>>, set: (String) -> Unit) = Line {
            Text(label, Modifier.weight(1f))
            Choice(value, options, onChange = set)
        }
        pick("Theme", prefs.theme, listOf("" to "Same as the system", "light" to "Light", "dark" to "Dark")) { repo.setPrefs(prefs.copy(theme = it)) }
        pick("Consumption", prefs.consumption, CONSUMPTION_UNITS) { repo.setPrefs(prefs.copy(consumption = it)) }
        pick("Snooze deadlines for", prefs.snoozeDays.toString(), listOf(1, 3, 7, 14, 30).map { "$it" to if (it == 1) "1 day" else "$it days" }) { repo.setPrefs(prefs.copy(snoozeDays = it.toInt())) }
        if (state.cars.size > 1) pick("Open first", prefs.defaultCar, listOf("" to "Any car") + state.cars.map { it.id to it.info.name }) { repo.setPrefs(prefs.copy(defaultCar = it)) }
        Check("Estimate refuelings you forgot to record", prefs.guess, "When a tank lasted much longer than usual, reports assume one refueling is missing") { repo.setPrefs(prefs.copy(guess = it)) }

        Heading("Cars")
        state.cars.forEach { c -> Link(c.info.name) { openCar(c.id) } }
        deleted.forEach { d ->
            Line {
                Text("${d.data["name"]?.jsonPrimitive?.contentOrNull}, deleted", Modifier.weight(1f))
                Link("Restore") { run { repo.api.text("POST", "/cars/${d.carId}/restore"); repo.sync(); again++ } }
            }
        }
        Button("Add a car", onClick = addCar)

        ImportSection(repo, state.cars, run, message)

        Heading("Backup")
        Lead("One file with all your cars and their attachments, plus CSV files for spreadsheets.")
        Button("Save a backup", enabled = !run.busy) {
            run {
                repo.sync()
                val to = File(context.cacheDir, "backup.zip")
                repo.api.download("/backup.zip", to, "today" to today())
                openFile(context, to, "car-backup-${today()}.zip", send = true)
            }
        }

        Heading("Phones")
        devices.forEach { d ->
            Line {
                Column(Modifier.weight(1f)) {
                    Text(d.name)
                    Text("Version ${d.appVersion.ifEmpty { "unknown" }}, last used ${stamp(d.lastUsedAt)}", style = Type.small, color = colors.muted)
                }
                Link("Sign out") { run { repo.api.text("DELETE", "/devices/${d.id}"); again++; repo.sync() } }
            }
        }

        val updates = (context.applicationContext as App).updates
        if (updates.available) UpdateSection(updates, scope)

        val mcp = state.me.url + "/mcp"
        Heading("AI agents")
        Lead("Connect an agent such as Claude to this MCP address. It can read your cars and add or change records, but it can't delete any. You can undo all it does in a car's change history.")
        Line {
            Text(mcp, Modifier.weight(1f), Type.small)
            Link("Copy") { copy(context, mcp) }
        }

        Heading("Account")
        Line {
            Column(Modifier.weight(1f)) {
                Text(state.me.user.name)
                Text("Version ${BuildConfig.VERSION_NAME}, ${repo.session.server}", style = Type.small, color = colors.muted)
            }
            Link("Sign out") { leaving = true }
        }
    }
    if (leaving) Ask("Sign out?", "Sign out", { leaving = false }, danger = state.waiting > 0, onConfirm = { leaving = false; run { repo.signOut() } }) {
        Text(if (state.waiting > 0) "${num(state.waiting)} ${if (state.waiting == 1) "change was" else "changes were"} not sent yet and will be lost. Connect to the internet first to keep them." else "Your cars are removed from this phone and stay on the server.")
    }
}

@Composable
private fun UpdateSection(updates: Updates, scope: CoroutineScope) {
    val state by updates.state.collectAsStateWithLifecycle()
    var automatic by remember { mutableStateOf(updates.automatic) }
    var allowed by remember { mutableStateOf(updates.allowed) }
    LifecycleResumeEffect(Unit) {
        allowed = updates.allowed
        onPauseOrDispose { }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { allowed = updates.allowed }
    Heading("App updates")
    if (!allowed) {
        Lead("Allow this app to install its own updates. Android asks for this once.")
        Button("Allow updates") { permission.launch(updates.permission()) }
        return
    }
    Check("Update automatically", automatic, "Once a day, while you aren't using the app") {
        automatic = it
        updates.automatic = it
    }
    if (state.note != "") Lead(state.note)
    Button(if (state.busy) "Updating" else state.release?.let { "Update to ${it.version}" } ?: "Check for updates", enabled = !state.busy) {
        scope.launch {
            try {
                updates.update()
            } catch (e: Exception) {
                // The note says why.
            }
        }
    }
}

@Composable
private fun ImportSection(repo: Repo, cars: List<Car>, run: Runner, message: (String, (suspend () -> Unit)?) -> Unit) {
    val context = LocalContext.current
    var file by remember { mutableStateOf<Pair<File, String>?>(null) }
    var car by remember { mutableStateOf("") }
    var currency by remember { mutableStateOf("PLN") }
    var preview by remember { mutableStateOf<Preview?>(null) }
    val csv = file?.second?.lowercase()?.endsWith(".csv") == true
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) run {
            withContext(Dispatchers.IO) {
                val to = File(context.cacheDir, "import")
                context.contentResolver.openInputStream(uri)!!.use { i -> to.outputStream().use { i.copyTo(it) } }
                file = to to displayName(context, uri)
            }
        }
    }
    suspend fun send(apply: Boolean): Preview {
        val query = buildList {
            add("currency" to currency)
            add("zone" to ZoneId.systemDefault().id)
            if (csv) add("car" to car)
            if (apply) add("apply" to "1")
        }
        return json.decodeFromString(repo.api.send("POST", "/import", file!!.first, *query.toTypedArray()))
    }
    Heading("Import")
    Lead("Reads Autu Mandu (its .db backup, or the CSV folder as a zip), CarBudget, trip journals as CSV, and backups of this app.")
    Button(file?.second ?: "Choose a file") { pick.launch(arrayOf("*/*")) }
    if (file != null) {
        if (csv) Choice(car, cars.filter { it.canEdit }.map { it.id to it.info.name }) { car = it }
        else TextRow("Currency", currency) { currency = it.uppercase().take(3) }
        Button("Look inside", enabled = !run.busy && currency.length == 3 && (!csv || car != "")) { run { preview = send(false) } }
    }
    preview?.let { p ->
        val counts = p.counts.orEmpty().filterKeys { it != "duplicates" }
        Ask("Import from ${p.format}", "Import", { preview = null }, counts.isNotEmpty() && !run.busy, onConfirm = {
            run {
                send(true)
                repo.sync()
                preview = null
                file = null
                message("Imported", null)
            }
        }) {
            p.cars?.takeIf { it.isNotEmpty() }?.let { Text("New ${if (it.size == 1) "car" else "cars"}: ${it.joinToString()}") }
            counts.forEach { (k, v) -> Text("${NAMES[k]}: ${num(v)}") }
            p.counts?.get("duplicates")?.takeIf { it > 0 }?.let { Text("${num(it)} trips are in the journal already.") }
            p.skipped?.takeIf { it.isNotEmpty() }?.let { s ->
                Text("${num(s.size)} records can't be imported:", style = Type.strong)
                s.take(20).forEach { Text(it, style = Type.small) }
            }
        }
    }
}
