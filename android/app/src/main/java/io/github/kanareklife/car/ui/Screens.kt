// The pages of a car.
package io.github.kanareklife.car.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import io.github.kanareklife.car.core.CATEGORY
import io.github.kanareklife.car.core.FuelPoint
import io.github.kanareklife.car.core.Kind
import io.github.kanareklife.car.core.Rec
import io.github.kanareklife.car.core.Report
import io.github.kanareklife.car.core.Tires
import io.github.kanareklife.car.core.Totals
import io.github.kanareklife.car.core.With
import io.github.kanareklife.car.core.addDays
import io.github.kanareklife.car.core.consumptionIn
import io.github.kanareklife.car.core.consumptionUnit
import io.github.kanareklife.car.core.day
import io.github.kanareklife.car.core.json
import io.github.kanareklife.car.core.left
import io.github.kanareklife.car.core.leftFirst
import io.github.kanareklife.car.core.money
import io.github.kanareklife.car.core.month
import io.github.kanareklife.car.core.num
import io.github.kanareklife.car.core.parse
import io.github.kanareklife.car.core.parseDay
import io.github.kanareklife.car.core.showDate
import io.github.kanareklife.car.core.showMonth
import io.github.kanareklife.car.core.symbol
import io.github.kanareklife.car.core.today
import io.github.kanareklife.car.core.volumeUnit
import io.github.kanareklife.car.data.Car
import io.github.kanareklife.car.data.Mutation
import io.github.kanareklife.car.data.Prefs
import io.github.kanareklife.car.data.Repo
import io.github.kanareklife.car.data.newId
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

/** What a page needs to know and may do. */
class Nav(
    val repo: Repo,
    val car: Car,
    val prefs: Prefs,
    val report: Report,
    val go: (String) -> Unit,
    val back: () -> Unit,
    val edit: (kind: String, record: Rec?, start: JsonObject?) -> Unit,
    val message: (String, (suspend () -> Unit)?) -> Unit,
) {
    val unit get() = car.info.distanceUnit
    fun cash(n: Long, digits: Int = 0) = money(n, car.info.currency, digits)
    fun add(kind: String) = edit(kind, null, null)
}

/** Hands a file to another app. */
fun openFile(context: Context, file: File, name: String, send: Boolean = false) {
    val shown = File(context.cacheDir, "shared/${name.replace(Regex("""[/\\:*?"<>|]"""), "_")}")
    shown.parentFile!!.mkdirs()
    file.copyTo(shown, true)
    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", shown)
    val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(shown.extension.lowercase()) ?: "application/octet-stream"
    val intent = if (send) Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri) else Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
    context.startActivity(Intent.createChooser(intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
}

// ---------- entries ----------

class Entry(val rec: Rec, val date: String, val title: String, val detail: String, val amount: Long, val odometer: Long?)

private fun join(vararg parts: String?) = parts.filter { !it.isNullOrEmpty() }.joinToString(", ")

fun entries(car: Car): List<Entry> {
    val c = car.info
    val by = car.records.associateBy { it.id }
    fun rec(w: With<*>) = by.getValue(w.id)
    val d = car.data
    return (d.refuelings.map { w ->
        val v = w.v
        Entry(rec(w), v.date, when (v.category) { "electricity" -> "Charging"; "additives" -> v.fuel.ifEmpty { "Additives" }; else -> "Fuel" },
            join("${num(v.volume / 1000.0, if (v.volume % 100 != 0L) 2 else 1)} ${volumeUnit(c, v.category)} at ${num(v.total * 10.0 / v.volume, 2)}", v.endLevel?.let { "to $it%" } ?: if (v.partial) "not full" else "full tank", v.station), v.total, v.odometer)
    } + d.services.map { w -> Entry(rec(w), w.v.date, w.v.title, join(w.v.workshop, w.v.warrantyUntil.takeIf { it != "" }?.let { "warranty until ${showDate(it)}" }).ifEmpty { "Service" }, w.v.amount, w.v.odometer) }
        + d.costs.map { w ->
        val v = w.v
        val repeat = mapOf("day" to "daily", "month" to "monthly", "quarter" to "quarterly", "year" to "yearly")[v.recurrence]?.let { if (v.every > 1) "every ${v.every} ${v.recurrence}s" else it }
        Entry(rec(w), v.date, v.title, join(CATEGORY[v.category], repeat, v.endDate.takeIf { it != "" }?.let { "until ${showDate(it)}" }), v.amount, v.odometer)
    } + d.tires.map { w -> Entry(rec(w), w.v.boughtDate, w.v.name, join("Tyres bought", "${w.v.quantity} pieces", w.v.season), w.v.price, null) }
        + d.trips.map { w -> Entry(rec(w), w.v.date, w.v.route, join("Trip", w.v.purpose, w.v.odometerEnd?.let { "${num(it - w.v.odometerStart)} ${c.distanceUnit}" } ?: "on the way"), 0, w.v.odometerEnd ?: w.v.odometerStart) }
        + d.readings.map { w -> Entry(rec(w), w.v.date, "Odometer reading", w.v.note, 0, w.v.odometer) })
        .sortedWith(compareByDescending<Entry> { day(it.date) }.thenByDescending { it.odometer ?: 0 })
}

@Composable
private fun EntryPost(n: Nav, e: Entry) = Post(e.title, join(showDate(e.date), e.detail), if (e.amount != 0L) n.cash(e.amount, 2) else "", e.odometer?.let { num(it) } ?: "",
    if (n.car.canEdit) ({ n.edit(e.rec.kind, e.rec, null) }) else null)

// ---------- road ----------

@Composable
fun RoadScreen(n: Nav, top: @Composable () -> Unit) {
    val r = n.report
    val list = remember(n.car) { entries(n.car) }
    val due = r.deadlines.filter { it.state != "snoozed" }.take(4)
    LazyColumn(Modifier.fillMaxSize().road(colors.asphalt, colors.onAsphalt).statusBarsPadding(), contentPadding = androidx.compose.foundation.layout.PaddingValues(48.dp, 0.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { top() }
        item {
            if (due.isNotEmpty()) Sign(Modifier.clickable { n.go("deadlines") }) {
                due.forEach { d -> leftFirst(d, n.unit).let { (v, u) -> SignLine(d.title, v, u, if (d.state == "overdue") "!" else "↑", d.state == "overdue") } }
            } else if (n.car.canEdit) Button("Add the first deadline") { n.add(Kind.REMINDER) }
        }
        item {
            Column(Modifier.padding(vertical = 8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                    Text(num(n.car.data.odometer), style = Type.odometer, color = colors.onAsphalt)
                    Text("${n.unit} today", Modifier.padding(bottom = 6.dp), color = colors.onAsphalt)
                }
                if (r.year.distance > 0) Text("${num(r.year.distance)} ${n.unit} this year at ${num(r.year.perDistance / 100, 2)} ${symbol(n.car.info.currency)} per ${n.unit}", style = Type.small, color = colors.onAsphalt)
            }
        }
        if (n.car.canEdit) item { Button("Add refueling", Modifier.fillMaxWidth(), Look.ACTION) { n.add(Kind.REFUELING) } }
        r.insights.unusual.lastOrNull { it.date >= addDays(today(), -60) }?.let { u ->
            item { Card { Text("The refueling on ${showDate(u.date)} used ${abs(u.percent)}% ${if (u.percent > 0) "more" else "less"} than usual.") } }
        }
        items(list.take(20), key = { it.rec.id }) { EntryPost(n, it) }
        if (list.isEmpty()) item { Card { Text("Add a refueling at your next stop. Consumption shows after the second full tank.") } }
        if (list.size > 20) item { Button("All ${num(list.size)} entries", Modifier.fillMaxWidth()) { n.go("log") } }
    }
}

// ---------- log ----------

@Composable
fun LogScreen(n: Nav) {
    var kind by rememberSaveable { mutableStateOf("") }
    var text by rememberSaveable { mutableStateOf("") }
    val all = remember(n.car) { entries(n.car) }
    val words = text.lowercase().split(' ').filter { it != "" }
    val list = all.filter { e -> (kind == "" || e.rec.kind == kind) && "${e.date} ${showDate(e.date)} ${e.title} ${e.detail} ${e.rec.text("note")}".lowercase().let { h -> words.all { it in h } } }
    Column(Modifier.fillMaxSize().background(colors.page)) {
        Header("Log", n.back)
        LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp, 8.dp, 20.dp, 40.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { TextRow("Search", text) { text = it } }
            item {
                Line {
                    Choice(kind, listOf("" to "Everything", Kind.REFUELING to "Refuelings", Kind.SERVICE to "Service", Kind.COST to "Costs", Kind.TIRES to "Tyres", Kind.TRIP to "Trips", Kind.ODOMETER to "Odometer readings"), Modifier.weight(1f)) { kind = it }
                    Text("${num(list.size)} entries, ${n.cash(list.sumOf { it.amount })}", style = Type.small, color = colors.muted)
                }
            }
            items(list, key = { it.rec.id }) { EntryPost(n, it) }
            if (list.isEmpty()) item { Lead(if (all.isEmpty()) "Nothing here yet." else "Nothing matches.") }
        }
    }
}

// ---------- reports ----------

private val ORDER = listOf("totals", "consumption", "costs", "categories", "price", "distance", "odometer", "forecast", "value")
private val TITLES = mapOf("totals" to "Totals", "consumption" to "Consumption", "costs" to "Costs by month", "categories" to "Costs by category", "price" to "Fuel prices",
    "distance" to "Distance by month", "odometer" to "Odometer", "forecast" to "Forecast", "value" to "What the car really costs")

@Composable
fun ReportsScreen(n: Nav) {
    var years by rememberSaveable { mutableIntStateOf(1) }
    var arranging by remember { mutableStateOf(false) }
    val saved = n.prefs.reports.filter { it in ORDER }
    val order = saved + ORDER.filter { it !in saved }
    Page("Reports", null, action = { Text(if (arranging) "Done" else "Arrange", Modifier.clickable { arranging = !arranging }.padding(vertical = 14.dp), Type.strong, colors.onAsphalt) }) {
        if (arranging) order.forEachIndexed { i, k ->
            fun move(by: Int) = n.repo.setPrefs(n.prefs.copy(reports = order.toMutableList().apply { this[i] = order[i + by]; this[i + by] = k }))
            Line {
                Text(TITLES.getValue(k), Modifier.weight(1f), Type.strong)
                Button("↑", enabled = i > 0) { move(-1) }
                Button("↓", enabled = i < order.lastIndex) { move(1) }
            }
        } else {
            Choice(years.toString(), listOf("1" to "Last 12 months", "3" to "Last 3 years", "0" to "Everything")) { years = it.toInt() }
            order.forEach { Section(n, it, years) }
        }
    }
}

private fun x(date: String) = parseDay(date).toEpochDay().toFloat()

@Composable
private fun FuelLine(n: Nav, points: List<FuelPoint>, digits: Int, value: (FuelPoint) -> Double) {
    if (points.size < 2) return
    LineChart(points.map { p -> ChartPoint(x(p.date), value(p), "${num(value(p), digits)}, ${showDate(p.date)}, ${num(p.odometer)} ${n.unit}") }, showMonth(month(points.first().date)), showMonth(month(points.last().date))) { num(it, digits) }
}

@Composable
private fun Section(n: Nav, id: String, years: Int) {
    val r = n.report
    val c = n.car.info
    val unit = n.unit
    val sym = symbol(c.currency)
    val months = if (years > 0) r.months.takeLast(12 * years) else r.months
    val from = if (years > 0) months.firstOrNull()?.month ?: "" else ""
    when (id) {
        "totals" -> {
            Heading("Totals")
            fun rows(f: (Totals) -> List<String>) = f(r.year).zip(f(r.totals))
            val names = listOf("Distance", "Spent", "Income", "Spent less income", "Running costs", "Running, per $unit", "Running, per month", "Running, per day")
            val values = rows { t -> listOf("${num(t.distance)} $unit", n.cash(t.gross), n.cash(t.income), n.cash(t.net), n.cash(t.running), "${num(t.perDistance / 100, 2)} $sym", n.cash(t.perMonth), n.cash(t.perDay, 2)) }
            DataTable(Table(listOf("", "This year", "Since ${showDate(r.totals.from)}"), names.zip(values).map { (k, v) -> listOf(k, v.first, v.second) }))
            Lead("Running costs leave out the purchase price.")
        }
        "consumption" -> r.consumption.filter { it.category != "additives" && it.average != null }.forEach { s ->
            val points = s.points.filter { it.consumption != null && it.date >= from }
            fun f(v: Double) = consumptionIn(v, c, s.category, n.prefs.consumption)
            if (points.isNotEmpty()) Figure("${CATEGORY[s.category]} consumption, ${consumptionUnit(c, s.category, n.prefs.consumption)}",
                "Average ${num(f(s.average!!), 1)}, from ${num(f(s.lowest!!), 1)} to ${num(f(s.highest!!), 1)}, last ${num(f(s.last!!), 1)}." + s.points.count { it.guessed }.let { if (it > 0) " $it missing refuelings are estimated." else "" },
                Table(listOf("Date", "Odometer", "Consumption"), points.reversed().map { listOf(showDate(it.date), num(it.odometer), num(f(it.consumption!!), 1)) })) { FuelLine(n, points, 1) { f(it.consumption!!) } }
        }
        "price" -> r.consumption.forEach { s ->
            val points = s.points.filter { !it.guessed && it.total > 0 && it.date >= from }
            if (points.size > 1) Figure("${CATEGORY[s.category]} price, $sym per ${volumeUnit(c, s.category)}", table = Table(listOf("Date", "Price"), points.reversed().map { listOf(showDate(it.date), num(it.unitPrice, 2)) })) { FuelLine(n, points, 2) { it.unitPrice } }
        }
        "costs" -> if (months.any { it.total != 0L }) Figure("Costs by month, $sym", "The purchase price is left out unless it is spread over months.",
            Table(listOf("Month", "Made up of", "Total"), months.reversed().map { m -> listOf(showMonth(m.month), m.costs.filter { it.value != 0L }.entries.sortedByDescending { it.value }.joinToString { "${CATEGORY[it.key]} ${num(it.value / 100.0)}" }, num(m.total / 100.0)) })) {
            ColumnChart(months.map { m ->
                val v = m.total - if (c.amortizationMonths > 0) 0 else m.costs["purchase"] ?: 0
                Column(showMonth(m.month).take(3), v / 100.0, "${showMonth(m.month)}, ${n.cash(v)}")
            })
        }
        "categories" -> {
            val sums = months.flatMap { it.costs.entries }.groupBy({ it.key }, { it.value }).mapValues { it.value.sum() }
            val rows = sums.filter { it.key != "income" && it.value > 0 }.entries.sortedByDescending { it.value }
            if (rows.isNotEmpty()) {
                Heading("Costs by category: ${n.cash(rows.sumOf { it.value })}")
                Bars(rows.map { Triple(CATEGORY.getValue(it.key), it.value, n.cash(it.value)) })
                sums["income"]?.let { if (it < 0) Lead("Income in this period: ${n.cash(-it)}") }
            }
        }
        "distance" -> if (months.any { it.distance != 0L }) Figure("Distance by month, $unit", "About ${num(r.perDay)} $unit a day over the last year.", Table(listOf("Month", "Distance"), months.reversed().map { listOf(showMonth(it.month), num(it.distance)) })) {
            ColumnChart(months.map { Column(showMonth(it.month).take(3), it.distance.toDouble(), "${showMonth(it.month)}, ${num(it.distance)} $unit") })
        }
        "odometer" -> {
            val points = n.car.data.rising.filter { it.date >= from }
            if (points.size > 1) Figure("Odometer, $unit", table = Table(listOf("Date", "Odometer"), points.reversed().map { listOf(showDate(it.date), num(it.odometer)) })) {
                LineChart(points.map { ChartPoint(x(it.date), it.odometer.toDouble(), "${num(it.odometer)} $unit, ${showDate(it.date)}") }, showMonth(month(points.first().date)), showMonth(month(points.last().date))) { num(it) }
            }
            if (r.problems.isNotEmpty()) {
                Heading("Readings that don't fit")
                DataTable(Table(listOf("Date", "Reading", "Reached before"), r.problems.map { listOf(showDate(it.date), num(it.odometer), num(it.earlier)) }))
            }
        }
        "forecast" -> r.insights.forecast.let { f ->
            if (f.total > 0) {
                Heading("Next 12 months: about ${n.cash(f.total)}")
                Bars(listOf(Triple("Fuel", f.fuel, n.cash(f.fuel)), Triple("Payments", f.recurring, n.cash(f.recurring)), Triple("Service, tyres", f.service, n.cash(f.service))))
                Lead("For ${num(f.distance)} $unit at last year's fuel cost, your repeating costs, and the last two years of service.")
            }
        }
        "value" -> {
            Heading("What the car really costs")
            val v = r.insights.value
            if (v == null) Lead("Enter the date and price you bought the car for, to see its loss in value.")
            else DataTable(Table(listOf("", ""), listOf(
                listOf("Price paid", n.cash(v.paid)),
                listOf(if (v.estimated) "Worth now, estimated at 15% loss a year" else if (c.soldDate != "") "Sold for" else "Worth now", n.cash(v.now)),
                listOf("Loss in value per $unit", "${num(v.perDistance / 100, 2)} $sym"),
                listOf("Everything per $unit", "${num(v.trueDistance / 100, 2)} $sym"),
            )))
        }
    }
}

// ---------- service book ----------

@Composable
fun ServiceScreen(n: Nav) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = n.car.info
    Page("Service book", null) {
        Buttons {
            if (n.car.canEdit) Button("Add service", look = Look.ACTION) { n.add(Kind.SERVICE) }
            Button("Report for a buyer") { n.go("sale") }
        }
        if (n.car.data.services.isEmpty()) Lead("No services yet. Add the last one you remember to start the book.")
        n.car.data.services.reversed().forEach { (id, v) ->
            Card(onClick = if (n.car.canEdit) ({ n.edit(Kind.SERVICE, n.car.find(id), null) }) else null) {
                Text(v.title, style = Type.heading)
                Text(join(showDate(v.date), v.odometer?.let { "${num(it)} ${n.unit}" }, v.workshop, if (v.amount > 0) n.cash(v.amount, 2) else null))
                v.parts.forEach { p -> Text("• " + join(if (p.quantity > 1) "${p.quantity} × ${p.name}" else p.name, p.number, if (p.price > 0) n.cash(p.price, 2) else null), style = Type.small) }
                if (v.warrantyUntil != "" || v.warrantyOdometer != null) {
                    val over = v.warrantyUntil != "" && v.warrantyUntil < today() || v.warrantyOdometer != null && v.warrantyOdometer < n.car.data.odometer
                    Text((if (over) "Warranty ended: " else "Warranty until ") + listOfNotNull(v.warrantyUntil.takeIf { it != "" }?.let(::showDate), v.warrantyOdometer?.let { "${num(it)} ${c.distanceUnit}" }).joinToString(" or "), style = Type.small, color = colors.muted)
                }
                if (v.note != "") Text(v.note, style = Type.small)
                v.attachments.forEach { a ->
                    Link(a.name) {
                        scope.launch {
                            try {
                                openFile(context, n.repo.open(n.car.id, a.id), a.name)
                            } catch (e: ActivityNotFoundException) {
                                n.message("No app can open this file", null)
                            } catch (e: Exception) {
                                n.message(e.message ?: "This file can't be opened", null)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SaleScreen(n: Nav) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var fuel by remember { mutableStateOf(true) }
    var costs by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    Page("Report for a buyer", n.back) {
        Text("A PDF with the service book, tyres and the odometer for every month. Warnings about odometer readings are included.")
        Check("List every refueling", fuel) { fuel = it }
        Check("Show prices", costs) { costs = it }
        Button(if (busy) "Making the PDF" else "Make PDF", Modifier.fillMaxWidth(), Look.ACTION, !busy) {
            busy = true
            scope.launch {
                try {
                    n.repo.sync() // so that it has what was entered just now
                    val to = File(context.cacheDir, "report.pdf")
                    n.repo.api.download("/cars/${n.car.id}/history.pdf", to, "today" to today(), "fuel" to if (fuel) "1" else "0", "costs" to if (costs) "1" else "0")
                    openFile(context, to, "${n.car.info.name} history.pdf", send = true)
                } catch (e: Exception) {
                    n.message(e.message ?: "The PDF can't be made", null)
                }
                busy = false
            }
        }
        Lead("Needs a connection.")
    }
}

// ---------- trips ----------

@Composable
fun TripsScreen(n: Nav) {
    var period by rememberSaveable { mutableStateOf("") }
    val all = n.car.data.trips.reversed()
    val list = all.filter { it.v.odometerEnd != null && it.v.date.startsWith(period) }
    fun rec(id: String) = n.car.find(id)
    Page("Trips", null) {
        if (n.car.canEdit) Button("Add trip", look = Look.ACTION) { n.add(Kind.TRIP) }
        all.filter { it.v.odometerEnd == null }.forEach { (id, v) ->
            Post("On the way: ${v.route}", join("Since ${showDate(v.date)}", v.timeStart, "from ${num(v.odometerStart)} ${n.unit}"), if (n.car.canEdit) "Finish" else "", onClick = if (n.car.canEdit) ({ n.edit(Kind.TRIP, rec(id), null) }) else null)
        }
        if (all.isEmpty()) return@Page Lead("No trips yet. The journal keeps business and private distance apart.")
        val periods = all.map { it.v.date.take(4) }.distinct().map { it to it } + all.map { month(it.v.date) }.distinct().map { it to showMonth(it) }
        Choice(period, listOf("" to "All trips") + periods) { period = it }
        val costs = list.sumOf { it.v.fuelCost + it.v.otherCost }
        Text(join("${num(list.size)} trips", "${num(list.sumOf { it.v.odometerEnd!! - it.v.odometerStart })} ${n.unit}", if (costs > 0) n.cash(costs) else null), style = Type.strong)
        Bars(listOf("Business" to list.sumOf { it.v.business }, "Private" to list.sumOf { it.v.private }, "Commute" to list.sumOf { it.v.commute }).map { (k, v) -> Triple(k, v, "${num(v)} ${n.unit}") })
        list.forEach { (id, v) ->
            Post(v.route, join(showDate(v.date), v.timeStart, v.purpose), "${num(v.odometerEnd!! - v.odometerStart)} ${n.unit}", num(v.odometerEnd), if (n.car.canEdit) ({ n.edit(Kind.TRIP, rec(id), null) }) else null)
        }
        if (list.isNotEmpty()) {
            Heading("By purpose")
            DataTable(Table(listOf("Purpose", "Trips", n.unit), list.groupBy { it.v.purpose.ifEmpty { "No purpose given" } }.map { (k, l) -> Triple(k, l.size, l.sumOf { it.v.odometerEnd!! - it.v.odometerStart }) }.sortedByDescending { it.third }.map { listOf(it.first, num(it.second), num(it.third)) }))
        }
    }
}

// ---------- tyres ----------

@Composable
fun TiresScreen(n: Nav) {
    var on by remember { mutableStateOf<With<Tires>?>(null) }
    var off by remember { mutableStateOf<With<Tires>?>(null) }
    var split by remember { mutableStateOf<With<Tires>?>(null) }
    val scope = rememberCoroutineScope()
    fun mounted(t: With<Tires>) = t.v.mounts.find { it.offOdometer == null }
    fun patch(id: String, v: Tires) = Repo.change(n.car.id, n.car.find(id)!!, json.encodeToJsonElement(v) as JsonObject)
    val list = n.car.data.tires.sortedWith(compareBy<With<Tires>> { mounted(it) == null }.thenByDescending { it.v.boughtDate })
    Page("Tyres", n.back) {
        if (n.car.canEdit) Button("Add tyres", look = Look.ACTION) { n.add(Kind.TIRES) }
        if (list.isEmpty()) Lead("No tyres yet. Add a set to see how far each one has been driven.")
        list.forEach { t ->
            val v = t.v
            val use = n.report.tires.find { it.id == t.id }
            Card(Modifier.alpha(if (v.trashedDate != "") .7f else 1f), if (n.car.canEdit) ({ n.edit(Kind.TIRES, n.car.find(t.id), null) }) else null) {
                Text(v.name, style = Type.heading)
                Text((mounted(t)?.let { "On the car since ${showDate(it.date)}" } ?: if (v.trashedDate != "") "Disposed of on ${showDate(v.trashedDate)}" else "Stored") + (use?.let { ", driven ${num(it.distance)} ${n.unit}" } ?: ""))
                Text(join("${v.quantity} pieces", mapOf("summer" to "summer", "winter" to "winter", "all" to "all seasons")[v.season], v.size, if (v.dot != "") "DOT ${v.dot}" else null, "bought ${showDate(v.boughtDate)}", if (v.price > 0) n.cash(v.price) else null), style = Type.small, color = colors.muted)
                if (n.car.canEdit && v.trashedDate == "") Buttons {
                    if (mounted(t) != null) Button("Take off") { off = t } else Button("Put on") { on = t }
                    if (v.quantity > 1) Button("Split set") { split = t }
                }
            }
        }
    }
    (on ?: off)?.let { t ->
        val others = if (on != null) list.filter { mounted(it) != null && it.id != t.id } else emptyList()
        var date by remember { mutableStateOf(today()) }
        var at by remember { mutableStateOf(n.car.data.odometer.toString()) }
        var swap by remember { mutableStateOf(others.isNotEmpty() && others.sumOf { it.v.quantity } + t.v.quantity > (n.car.info.numTires.takeIf { it > 0 } ?: 4)) }
        val o = parse(at)?.roundToLong()
        fun close() { on = null; off = null }
        Ask("${if (on != null) "Put on" else "Take off"} ${t.v.name}", "Save", ::close, o != null, onConfirm = {
            fun takeOff(x: With<Tires>) = patch(x.id, x.v.copy(mounts = x.v.mounts.map { if (it.offOdometer == null) it.copy(offDate = date, offOdometer = o) else it }))
            val changes = if (off != null) listOf(takeOff(t)) else (if (swap) others.map(::takeOff) else emptyList()) + patch(t.id, t.v.copy(mounts = t.v.mounts + io.github.kanareklife.car.core.Mount(date, o!!)))
            scope.launch { n.repo.apply(changes) }
            close()
        }) {
            DateRow("Date", date) { date = it }
            TextRow("Odometer, ${n.unit}", at, number = true) { at = it }
            if (others.isNotEmpty()) Check("Take off ${others.joinToString(" and ") { it.v.name }}", swap) { swap = it }
        }
    }
    split?.let { t ->
        var count by remember { mutableStateOf((t.v.quantity / 2).toString()) }
        val k = count.toIntOrNull()?.takeIf { it in 1 until t.v.quantity }
        Ask("Split set", "Split", { split = null }, k != null, onConfirm = {
            val price = t.v.price * k!! / t.v.quantity
            val part = json.encodeToJsonElement(t.v.copy(quantity = k, price = price)) as JsonObject
            scope.launch { n.repo.apply(listOf(patch(t.id, t.v.copy(quantity = t.v.quantity - k, price = t.v.price - price)), Mutation(newId(), n.car.id, newId(), Kind.TIRES, part))) }
            split = null
        }) {
            Text("The tyres you split off become a set of their own with the same history, so you can take them off or dispose of them alone.")
            TextRow("How many of ${t.v.quantity}", count, number = true) { count = it }
        }
    }
}

// ---------- deadlines ----------

@Composable
fun DeadlinesScreen(n: Nav) {
    val scope = rememberCoroutineScope()
    var finishing by remember { mutableStateOf<String?>(null) }
    val days = n.prefs.snoozeDays
    fun patch(id: String, vararg fields: Pair<String, kotlinx.serialization.json.JsonElement>) = scope.launch { n.repo.apply(listOf(Mutation(newId(), n.car.id, id, Kind.REMINDER, mapOf(*fields)))) }
    Page("Deadlines", n.back) {
        if (n.car.canEdit) Button("Add deadline", look = Look.ACTION) { n.add(Kind.REMINDER) }
        if (n.report.deadlines.isEmpty()) Lead("Nothing is due. Add inspection, insurance or the next oil change to be reminded.")
        n.report.deadlines.forEach { d ->
            val v = n.car.data.reminders.first { it.id == d.id }.v
            Card(onClick = if (n.car.canEdit) ({ n.edit(Kind.REMINDER, n.car.find(d.id), null) }) else null) {
                Text(d.title, style = Type.heading)
                Text(left(d, n.unit).joinToString { (a, u) -> "$a $u" + if (u.endsWith("late")) "" else " left" }, style = Type.strong, color = if (d.state == "overdue") colors.danger else colors.text)
                Text("Due " + listOfNotNull(d.dueDate.takeIf { it != "" }?.let(::showDate), d.dueOdometer?.let { "at ${num(it)} ${n.unit}" }).joinToString(" or ")
                    + (if (d.expected != "" && d.expected != d.dueDate && (d.distanceLeft ?: 0) > 0) ", around ${showDate(d.expected)} at your usual distance" else "")
                    + (if (d.state == "snoozed") ". Snoozed until ${showDate(v.snoozedUntil)}" else "") + if (d.dismissed) ". No more reminders" else "", style = Type.small, color = colors.muted)
                if (v.note != "") Text(v.note, style = Type.small)
                if (n.car.canEdit) Buttons {
                    Button("Done") { finishing = d.id }
                    if (d.type == "service") Button("Done, add service") { n.edit(Kind.SERVICE, null, buildJsonObject { put("title", v.title); put("reminder_id", d.id) }) }
                    if (d.state == "snoozed") Button("Stop snoozing") { patch(d.id, "snoozed_until" to JsonNull) }
                    else Button("Snooze $days ${if (days == 1) "day" else "days"}") { patch(d.id, "snoozed_until" to JsonPrimitive(addDays(today(), days))) }
                    Button(if (d.dismissed) "Remind again" else "Stop reminding") { patch(d.id, "dismissed" to if (d.dismissed) JsonNull else JsonPrimitive(true)) }
                }
            }
        }
        val over = n.car.data.reminders.filter { it.v.doneDate != "" }.sortedByDescending { it.v.doneDate }
        if (over.isNotEmpty()) Heading("Finished")
        over.forEach { r ->
            Line {
                Text("${r.v.title}, ${showDate(r.v.doneDate)}", Modifier.weight(1f))
                if (n.car.canEdit) Link("Bring back") { patch(r.id, "done_date" to JsonNull) }
            }
        }
    }
    finishing?.let { id ->
        val r = n.car.data.reminders.first { it.id == id }.v
        val repeats = r.afterCount > 0 || r.afterDistance > 0
        var date by remember { mutableStateOf(today()) }
        var at by remember { mutableStateOf(n.car.data.odometer.toString()) }
        val o = parse(at)?.roundToLong()
        Ask(r.title, "Done", { finishing = null }, o != null, onConfirm = {
            scope.launch { n.repo.apply(listOf(Repo.change(n.car.id, n.car.find(id)!!, r.done(date, o!!).toJson()))) }
            finishing = null
        }) {
            Text(if (repeats) "The next one is counted from here." else "This deadline ends.")
            DateRow("Done on", date) { date = it }
            if (repeats) TextRow("Odometer, ${n.unit}", at, number = true) { at = it }
        }
    }
}

// ---------- calculator ----------

@Composable
fun CalculatorScreen(n: Nav) {
    val c = n.car.info
    val series = n.report.consumption.filter { it.category != "additives" }
    var category by remember { mutableStateOf(series.maxByOrNull { it.points.size }?.category ?: "gasoline") }
    val s = series.find { it.category == category }
    var distance by remember { mutableStateOf("") }
    var used by remember(category) { mutableStateOf(s?.average?.toString() ?: "") }
    var price by remember(category) { mutableStateOf(s?.points?.lastOrNull()?.unitPrice?.toString() ?: "") }
    var people by remember { mutableStateOf("1") }
    val unit = volumeUnit(c, category)
    Page("Trip cost calculator", n.back) {
        TextRow("Distance, ${n.unit}", distance, number = true) { distance = it }
        if (series.size > 1) Choice(category, series.map { it.category to CATEGORY.getValue(it.category) }) { category = it }
        TextRow("Consumption, $unit/100 ${n.unit}", used, number = true) { used = it }
        TextRow("Price per $unit, ${symbol(c.currency)}", price, number = true) { price = it }
        TextRow("People sharing the cost", people, number = true) { people = it }
        val volume = (parse(distance) ?: 0.0) * (parse(used) ?: 0.0) / 100
        if (volume > 0) Sign {
            SignLine("Needs", num(volume, 1), unit)
            parse(price)?.let { p ->
                SignLine("Costs", n.cash((volume * p * 100).roundToLong(), 2))
                parse(people)?.takeIf { it > 1 }?.let { SignLine("Each pays", n.cash((volume * p * 100 / it).roundToLong(), 2)) }
            }
        }
        Lead("Filled in with your average consumption and the last price you paid.")
    }
}
