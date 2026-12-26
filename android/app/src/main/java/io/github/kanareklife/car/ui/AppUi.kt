package io.github.kanareklife.car.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kanareklife.car.core.Kind
import io.github.kanareklife.car.core.Rec
import io.github.kanareklife.car.core.num
import io.github.kanareklife.car.core.report
import io.github.kanareklife.car.core.today
import io.github.kanareklife.car.data.Car
import io.github.kanareklife.car.data.Repo
import io.github.kanareklife.car.data.State
import io.github.kanareklife.car.data.newId
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

private sealed interface Where
private data class At(val page: String) : Where
private class Editing(val car: Car, val kind: String, val rec: Rec?, val start: JsonObject?) : Where

private class Note(val text: String, val undo: (suspend () -> Unit)?)

/** What was asked for from outside: a notification, the widget or a shortcut. */
data class Request(val page: String, val car: String?, val nr: Long)

private val TABS = listOf("road" to "Road", "reports" to "Reports", "service" to "Service", "trips" to "Trips", "more" to "More")

@Composable
fun AppUi(repo: Repo, request: Request?, signInError: String, server: String) {
    val state by repo.state.collectAsStateWithLifecycle()
    CarTheme(state.prefs.theme) {
        Box(Modifier.fillMaxSize().background(colors.page)) {
            when {
                !state.signedIn -> SignIn(repo, signInError.ifEmpty { state.error }, server)
                state.loaded -> Main(repo, state, request)
            }
        }
    }
}

@Composable
private fun SignIn(repo: Repo, error: String, linked: String) {
    val context = LocalContext.current
    var server by remember(linked) { mutableStateOf(linked.ifEmpty { repo.session.server }) }
    var failed by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().road(colors.asphalt, colors.onAsphalt).statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(48.dp, 40.dp, 20.dp, 24.dp), Arrangement.spacedBy(16.dp)) {
        Sign { Text("Car", style = Type.title, color = colors.onSign); Text("Fuel, service, trips and what is due next, also without a connection.", color = colors.onSign) }
        val problem = failed.ifEmpty { error }
        if (problem != "") Card { Text(problem) }
        Card {
            TextRow("Server", server) { server = it }
            Text("The address where you open Car in a browser", style = Type.small, color = colors.muted)
        }
        Button("Sign in", Modifier.fillMaxWidth(), Look.ACTION, enabled = server.isNotBlank()) {
            repo.session.server = server
            failed = runCatching { repo.session.signIn(context) }.fold({ "" }, { "The sign-in page can't be opened. Install a web browser." })
        }
    }
}

@Composable
private fun Main(repo: Repo, state: State, request: Request?) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val stack = remember { mutableStateListOf<Where>(At("road")) }
    var chosen by remember { mutableStateOf(state.prefs.defaultCar) }
    var note by remember { mutableStateOf<Note?>(null) }
    val message = { text: String, undo: (suspend () -> Unit)? -> note = Note(text, undo) }
    val pages = rememberSaveableStateHolder() // where each page below the current one was scrolled to
    fun place() = "${stack.size} ${(stack.last() as? At)?.page}"
    val back: () -> Unit = {
        if (stack.size > 1) {
            pages.removeState(place())
            stack.removeAt(stack.lastIndex)
        }
    }
    fun go(page: String) {
        if (TABS.any { it.first == page }) { pages.removeState(place()); stack.apply { clear(); add(At("road")) } }
        if (page != "road") stack.add(At(page))
    }
    fun addCar() { newId().let { id -> stack.add(Editing(Car(id, "owner", emptyList()), Kind.CAR, null, null)) } }

    LaunchedEffect(request) {
        if (request != null) {
            request.car?.let { c -> if (state.cars.any { it.id == c }) chosen = c }
            val car = state.cars.find { it.id == chosen } ?: state.cars.firstOrNull()
            go("road")
            if (request.page == "refueling") { if (car?.canEdit == true) stack.add(Editing(car, Kind.REFUELING, null, null)) } else go(request.page)
        }
    }
    LaunchedEffect(note) { if (note != null) { delay(if (note?.undo != null) 8000 else 5000); note = null } }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) scope.launch { repo.load() } }
    val hasDeadlines = state.cars.any { it.data.reminders.isNotEmpty() }
    LaunchedEffect(hasDeadlines) {
        // Ask once, when there is something to remind of.
        if (hasDeadlines && android.os.Build.VERSION.SDK_INT >= 33 && !repo.session.store.getBoolean("asked", false)) {
            repo.session.store.edit { putBoolean("asked", true) }
            ask.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val at = stack.last()
    BackHandler(stack.size > 1, back)
    val car = state.cars.find { it.id == chosen } ?: state.cars.firstOrNull()
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            pages.SaveableStateProvider(place()) {
                when {
                    at is Editing -> FormScreen(repo, at.car, at.kind, at.rec, at.start, { saved -> back(); if (saved != null && at.kind == Kind.CAR) chosen = saved }, message)
                    at == At("settings") -> SettingsScreen(repo, state, back, { chosen = it; go("road") }, ::addCar, message)
                    car == null -> NoCars(repo, state, ::addCar) { go("settings") }
                    else -> {
                        val day = today()
                        val report = remember(car, state.prefs.guess, day) { car.data.report(day, state.prefs.guess) }
                        val nav = Nav(repo, car, state.prefs, report, ::go, back, { kind, rec, start -> stack.add(Editing(car, kind, rec, start)) }, message)
                        when ((at as At).page) {
                            "log" -> LogScreen(nav)
                            "reports" -> ReportsScreen(nav)
                            "service" -> ServiceScreen(nav)
                            "sale" -> SaleScreen(nav)
                            "trips" -> TripsScreen(nav)
                            "tires" -> TiresScreen(nav)
                            "deadlines" -> DeadlinesScreen(nav)
                            "calculator" -> CalculatorScreen(nav)
                            "car" -> CarScreen(nav)
                            "history" -> HistoryScreen(nav)
                            "more" -> More(nav, ::addCar)
                            else -> RoadScreen(nav) { Top(repo, state, car, { chosen = it }, ::addCar) }
                        }
                    }
                }
            }
            note?.let { n ->
                Row(Modifier.align(Alignment.BottomCenter).padding(16.dp).fillMaxWidth().background(colors.text, RoundedCornerShape(8.dp)).padding(16.dp, 4.dp).heightIn(min = 48.dp).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Text(n.text, Modifier.weight(1f), color = colors.page)
                    if (n.undo != null) Text("Undo", Modifier.clickable { note = null; scope.launch { n.undo.invoke() } }.padding(8.dp, 12.dp), Type.strong, colors.page)
                }
            }
        }
        if (at is At && at.page in TABS.map { it.first } && car != null) Row(Modifier.fillMaxWidth().background(colors.surface).navigationBarsPadding()) {
            TABS.forEach { (page, name) ->
                val on = at.page == page
                Box(Modifier.weight(1f).clickable(role = Role.Tab) { go(page) }.semantics { selected = on }.heightIn(min = 60.dp).padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                    Text(name, (if (on) Modifier.background(colors.sign, RoundedCornerShape(8.dp)) else Modifier).padding(8.dp, 6.dp), Type.small.copy(fontWeight = Type.strong.fontWeight), if (on) colors.onSign else colors.text, TextAlign.Center, 1)
                }
            }
        }
    }
}

@Composable
private fun Top(repo: Repo, state: State, car: Car, choose: (String) -> Unit, addCar: () -> Unit) {
    val scope = rememberCoroutineScope()
    Column(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
        Row(Modifier.heightIn(min = 48.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                if (state.cars.size > 1) CompositionOnAsphalt { Choice(car.id, state.cars.map { it.id to it.info.name }, style = Type.sign, onChange = choose) }
                else Text(car.info.name, style = Type.sign, color = colors.onAsphalt, lines = 1)
            }
            val status = when {
                state.syncing -> "Updating"
                state.waiting > 0 -> "${num(state.waiting)} to send"
                state.offline -> "Offline"
                else -> "Update"
            }
            Text(status, Modifier.clickable(!state.syncing, "Update now") { scope.launch { repo.sync() } }.padding(vertical = 14.dp), Type.small, colors.onAsphalt)
        }
        if (state.error != "") Card { Text(state.error) }
        state.refused.forEach { p ->
            Card {
                Text("${NAMES[p.mutation.kind]} could not be saved: ${p.error}", style = Type.strong)
                Link("Discard this change") { scope.launch { repo.drop(p) } }
            }
        }
    }
}

/** Material's text colours don't fit on asphalt. */
@Composable
private fun CompositionOnAsphalt(content: @Composable () -> Unit) =
    androidx.compose.runtime.CompositionLocalProvider(LocalColors provides colors.copy(text = colors.onAsphalt), content = content)

@Composable
private fun NoCars(repo: Repo, state: State, addCar: () -> Unit, settings: () -> Unit) {
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().road(colors.asphalt, colors.onAsphalt).statusBarsPadding().padding(48.dp, 40.dp, 20.dp, 24.dp), Arrangement.spacedBy(12.dp)) {
        Sign { Text("Add your car", style = Type.sign, color = colors.onSign); Text("Or import it from Autu Mandu in Settings.", color = colors.onSign) }
        if (state.error != "" || state.offline) Card { Text(state.error.ifEmpty { "The server can't be reached, so cars you added before are not shown yet." }) }
        Button("Add a car", Modifier.fillMaxWidth(), Look.ACTION, onClick = addCar)
        Button("Settings and import", Modifier.fillMaxWidth(), onClick = settings)
        Button(if (state.syncing) "Updating" else "Update", Modifier.fillMaxWidth(), enabled = !state.syncing) { scope.launch { repo.sync() } }
    }
}

@Composable
private fun More(n: Nav, addCar: () -> Unit) = Page("More", null) {
    if (n.car.canEdit) {
        Heading("Add")
        Buttons { listOf(Kind.REFUELING, Kind.COST, Kind.SERVICE, Kind.TRIP, Kind.REMINDER, Kind.TIRES, Kind.ODOMETER).forEach { k -> Button(NAMES.getValue(k)) { n.add(k) } } }
    }
    Column {
        Heading("Open")
        listOf("log" to "Log", "deadlines" to "Deadlines", "tires" to "Tyres", "calculator" to "Trip cost calculator", "car" to "This car", "settings" to "Settings").forEach { (page, name) ->
            Line(Modifier.clickable { n.go(page) }) { Text(name, Modifier.weight(1f), Type.strong); Text("→") }
        }
    }
    Button("Add another car", onClick = addCar)
}
