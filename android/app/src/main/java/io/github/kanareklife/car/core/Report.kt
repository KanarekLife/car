// The calculations of internal/car/report.go, so that reports work offline. Both are tested
// against testdata/reports (docs/adr/0002): change them together.
package io.github.kanareklife.car.core

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.truncate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class Report(
    val today: String,
    val odometer: Long,
    @SerialName("distance_per_day") val perDay: Double,
    val deadlines: List<Deadline>,
    val consumption: List<FuelSeries>,
    val months: List<Month>,
    val totals: Totals,
    val year: Totals,
    val trips: TripReport,
    val tires: List<TireUse>,
    val insights: Insights,
    val problems: List<OdometerProblem>,
)

@Serializable
data class FuelPoint(
    val id: String,
    val date: String,
    val odometer: Long,
    val distance: Long = 0,
    val volume: Long,
    val total: Long,
    @SerialName("unit_price") val unitPrice: Double,
    val consumption: Double? = null,
    val guessed: Boolean = false,
)

@Serializable
data class FuelSeries(
    val category: String,
    val points: List<FuelPoint>,
    val average: Double? = null,
    val lowest: Double? = null,
    val highest: Double? = null,
    val last: Double? = null,
)

data class Expense(val id: String, val date: String, val category: String, val title: String, val amount: Long)

@Serializable
data class Month(val month: String, val distance: Long, val costs: Map<String, Long>, val total: Long)

@Serializable
data class Totals(
    val from: String,
    val to: String,
    val distance: Long,
    val costs: Map<String, Long>,
    val gross: Long,
    val income: Long,
    val net: Long,
    val running: Long,
    @SerialName("per_distance") val perDistance: Double,
    @SerialName("per_month") val perMonth: Long,
    @SerialName("per_day") val perDay: Long,
)

@Serializable
data class Deadline(
    val id: String,
    val title: String,
    val type: String,
    @SerialName("due_date") val dueDate: String = "",
    @SerialName("due_odometer") val dueOdometer: Long? = null,
    @SerialName("days_left") val daysLeft: Int? = null,
    @SerialName("distance_left") val distanceLeft: Long? = null,
    val expected: String = "",
    val state: String,
    val repeats: Boolean,
    val dismissed: Boolean = false,
)

@Serializable
data class TripSum(val key: String, val count: Int, val distance: Long)

@Serializable
data class TripReport(
    val count: Int,
    val open: Int,
    val distance: Long,
    val business: Long,
    val private: Long,
    val commute: Long,
    val costs: Long,
    @SerialName("by_purpose") val byPurpose: List<TripSum>,
    @SerialName("by_month") val byMonth: List<TripSum>,
)

@Serializable
data class TireUse(val id: String, val name: String, val season: String, val state: String, val distance: Long, val days: Int)

@Serializable
data class Insights(val unusual: List<Unusual>, val forecast: Forecast, val value: Value? = null)

@Serializable
data class Unusual(@SerialName("refueling_id") val refuelingId: String, val date: String, val consumption: Double, val usual: Double, val percent: Int)

@Serializable
data class Forecast(val distance: Long = 0, val fuel: Long = 0, val recurring: Long = 0, val service: Long = 0, val total: Long = 0)

@Serializable
data class Value(
    val paid: Long,
    val now: Long,
    val estimated: Boolean,
    @SerialName("per_distance") val perDistance: Double = 0.0,
    @SerialName("true_distance") val trueDistance: Double = 0.0,
)

@Serializable
data class OdometerProblem(val date: String, val odometer: Long, val earlier: Long)

val FUEL_CATEGORIES = listOf("gasoline", "diesel", "gas", "electricity", "additives")

/** Rounds halves away from zero, as Go does. */
private fun round(f: Double): Double {
    val t = truncate(f)
    return if (abs(f - t) >= 0.5) t + (if (f < 0) -1 else 1) else t
}
private fun round2(f: Double) = round(f * 100) / 100
private fun roundLong(f: Double) = round(f).toLong()

fun CarData.report(today: String, guess: Boolean): Report {
    val consumption = consumption(guess)
    val expenses = expenses(today, consumption)
    val totals = totals(firstDay(today), lastDay(today), expenses)
    return Report(
        today = today,
        odometer = odometer,
        perDay = round2(distancePerDay(today)),
        deadlines = deadlines(today),
        consumption = consumption,
        months = months(today, expenses),
        totals = totals,
        year = totals(maxOf(firstDay(today), today.take(4) + "-01-01"), lastDay(today), expenses),
        trips = tripReport(),
        tires = tireUse(today),
        insights = insights(today, consumption, totals),
        problems = problems(),
    )
}

/** When the records start. */
private fun CarData.firstDay(today: String): String {
    var first = car.purchaseDate.ifEmpty { today }
    points.forEach { first = minOf(first, it.date) }
    costs.forEach { first = minOf(first, day(it.v.date)) }
    services.forEach { first = minOf(first, day(it.v.date)) }
    tires.forEach { first = minOf(first, it.v.boughtDate) }
    return first
}

/** Today, or when the car was sold. */
private fun CarData.lastDay(today: String) = if (car.soldDate != "") minOf(car.soldDate, today) else today

// ---------- consumption ----------

private const val MISSING_BELOW = 0.75 // of the usual consumption: a refueling was probably not recorded

private class Interval(val end: Int, val from: Long, val to: Long, var used: Double) {
    val consumption get() = used / 10 / (to - from).toDouble()
}

private fun point(r: With<Refueling>) =
    FuelPoint(r.id, r.v.date, r.v.odometer, 0, r.v.volume, r.v.total, round(r.v.total.toDouble() * 10_000 / r.v.volume) / 1000)

private fun CarData.consumption(guess: Boolean): List<FuelSeries> = FUEL_CATEGORIES.mapNotNull { category ->
    val list = refuelings.filter { it.v.category == category }
    when {
        list.isEmpty() -> null
        category == "additives" -> FuelSeries(category, list.map(::point)) // bought, not burned: prices only
        else -> measure(category, list, guess)
    }
}

private fun CarData.measure(category: String, list: List<With<Refueling>>, guess: Boolean): FuelSeries {
    fun capacity(r: Refueling) = car.tanks.find { it.id == r.tankId || r.tankId == "" && it.category == r.category }?.capacity?.toDouble() ?: 0.0

    // What was not in the tank after a refueling: 0 when full, unknown (-1) for a partial one
    // unless its end level and the tank's capacity are recorded.
    fun missing(r: Refueling): Double {
        val c = capacity(r)
        return when {
            r.endLevel != null && c > 0 -> c * (100 - r.endLevel) / 100
            !r.partial -> 0.0
            else -> -1.0
        }
    }
    val intervals = mutableListOf<Interval>()
    var known = -1
    var before = 0.0
    var volume = 0.0
    list.forEachIndexed { i, r ->
        volume += r.v.volume
        val m = missing(r.v)
        if (m < 0) return@forEachIndexed
        if (known >= 0 && r.v.odometer > list[known].v.odometer) {
            val used = volume + m - before // what was added, plus the drop in the tank's content
            if (used > 0) intervals += Interval(i, list[known].v.odometer, r.v.odometer, used)
        }
        known = i
        before = m
        volume = 0.0
    }
    val usual = median(intervals.map { it.consumption })
    val guessed = mutableMapOf<Int, Double>() // what was really used, by the end refueling
    if (guess && intervals.size >= 4) {
        for (v in intervals) if (v.consumption < usual * MISSING_BELOW) {
            guessed[v.end] = v.used
            v.used = usual * 10 * (v.to - v.from)
        }
    }
    val values = intervals.associate { it.end to round2(it.consumption) }
    val distance = intervals.sumOf { (it.to - it.from).toDouble() }
    var used = 0.0
    intervals.forEach { used += it.used }
    val points = mutableListOf<FuelPoint>()
    list.forEachIndexed { i, r ->
        val p = point(r)
        guessed[i]?.let { really ->
            val v = intervals.first { it.end == i }
            points += estimate(v, really, usual, list[i - 1].v, r.v, p.unitPrice)
        }
        points += p.copy(distance = points.lastOrNull()?.let { p.odometer - it.odometer } ?: 0, consumption = values[i])
    }
    val c = intervals.map { values.getValue(it.end) }
    return FuelSeries(category, points, if (distance > 0) round2(used / 10 / distance) else null, c.minOrNull(), c.maxOrNull(), c.lastOrNull())
}

/** One refueling standing in for those missing before cur. */
private fun estimate(v: Interval, really: Double, usual: Double, prev: Refueling, cur: Refueling, unitPrice: Double): FuelPoint {
    val volume = usual * 10 * (v.to - v.from) - really
    return FuelPoint("", addDays(prev.date, daysBetween(prev.date, cur.date) / 2), (prev.odometer + cur.odometer) / 2, (cur.odometer - prev.odometer) / 2,
        roundLong(volume), roundLong(volume * unitPrice / 10), unitPrice, null, true)
}

private fun median(v: List<Double>): Double {
    if (v.isEmpty()) return 0.0
    val s = v.sorted()
    return if (s.size % 2 == 0) (s[s.size / 2 - 1] + s[s.size / 2]) / 2 else s[s.size / 2]
}

// ---------- money ----------

/** All money up to a day, repeating costs once per payment. */
fun CarData.expenses(today: String, fuel: List<FuelSeries>): List<Expense> {
    val until = lastDay(today)
    val out = mutableListOf<Expense>()
    fun add(id: String, date: String, category: String, title: String, amount: Long) {
        if (amount != 0L && day(date) <= until) out += Expense(id, day(date), category, title, amount)
    }
    for (s in fuel) for (p in s.points) add(p.id, p.date, "fuel", s.category, p.total)
    services.forEach { add(it.id, it.v.date, "service", it.v.title, it.v.amount) }
    tires.forEach { add(it.id, it.v.boughtDate, "tires", it.v.name, it.v.price) }
    costs.forEach { c ->
        val category = if (c.v.amount < 0) "income" else c.v.category
        c.v.payments(until).forEach { (date, amount) -> add(c.id, date, category, c.v.title, amount) }
    }
    if (car.purchasePrice > 0) {
        val date = car.purchaseDate.ifEmpty { firstDay(until) }
        val n = car.amortizationMonths
        if (n > 0) repeat(n) { add("", addMonths(date, it), "purchase", car.name, share(car.purchasePrice, n, it)) }
        else add("", date, "purchase", car.name, car.purchasePrice)
    }
    if (car.soldDate != "") add("", car.soldDate, "income", car.name, -car.salePrice)
    return out.sortedBy { it.date }
}

/** Part i of n of an amount, without losing a cent to rounding. */
private fun share(amount: Long, n: Int, i: Int) = amount * (i + 1) / n - amount * i / n

private const val MAX_PAYMENTS = 20_000

/** The dates a cost falls due on up to a day, spread over months when it is split. */
private fun Cost.payments(limit: String): List<Pair<String, Long>> {
    val until = if (endDate != "") minOf(limit, endDate) else limit
    val times = maxOf(every, 1)
    val months = (mapOf("month" to 1, "quarter" to 3, "year" to 12)[recurrence] ?: 0) * times
    val out = mutableListOf<Pair<String, Long>>()
    for (i in 0 until MAX_PAYMENTS) {
        val due = when {
            recurrence == "day" -> addDays(date, i * times)
            months > 0 -> addMonths(date, i * months)
            i > 0 -> return out
            else -> day(date)
        }
        if (due > until) return out
        if (split && months > 1) {
            repeat(months) { k ->
                val m = addMonths(date, i * months + k)
                if (m <= until) out += m to share(amount, months, k)
            }
        } else out += due to amount
    }
    return out
}

private fun CarData.months(today: String, expenses: List<Expense>): List<Month> {
    val byMonth = expenses.groupBy { month(it.date) }
    val last = month(lastDay(today))
    val out = mutableListOf<Month>()
    var m = month(firstDay(today))
    while (m <= last) {
        val next = addMonths("$m-01", 1)
        val list = byMonth[m].orEmpty()
        out += Month(m, roundLong(odometerAt(next)) - roundLong(odometerAt("$m-01")), list.groupBy { it.category }.mapValues { (_, l) -> l.sumOf { it.amount } },
            list.filter { it.category != "income" }.sumOf { it.amount })
        m = month(next)
    }
    return out
}

private const val DAYS_PER_MONTH = 30.4375

private fun CarData.totals(from: String, to: String, expenses: List<Expense>): Totals {
    val list = expenses.filter { it.date in from..to }
    val costs = list.groupBy { it.category }.mapValues { (_, l) -> l.sumOf { it.amount } }
    val distance = roundLong(odometerAt(to)) - roundLong(odometerAt(from))
    val income = -(costs["income"] ?: 0)
    val gross = costs.values.sum() + income
    val running = gross - (costs["purchase"] ?: 0)
    val days = maxOf(1, daysBetween(from, to) + 1).toDouble()
    return Totals(from, to, distance, costs, gross, income, gross - income, running, if (distance > 0) round2(running.toDouble() / distance) else 0.0,
        roundLong(running / days * DAYS_PER_MONTH), roundLong(running / days))
}

// ---------- deadlines ----------

private const val SOON_DAYS = 30
private const val SOON_DISTANCE = 1000

fun CarData.deadlines(today: String): List<Deadline> {
    val perDay = distancePerDay(today)
    return reminders.filter { it.v.doneDate == "" }.map { r ->
        val v = r.v
        val dueDate = when {
            v.dueDate != "" -> v.dueDate
            v.afterUnit == "day" -> addDays(v.startDate, v.afterCount)
            v.afterUnit == "month" -> addMonths(v.startDate, v.afterCount)
            v.afterUnit == "year" -> addMonths(v.startDate, 12 * v.afterCount)
            else -> ""
        }
        val daysLeft = if (dueDate != "") daysBetween(today, dueDate) else null
        var expected = dueDate
        var dueOdometer: Long? = null
        var distanceLeft: Long? = null
        if (v.afterDistance > 0) {
            dueOdometer = v.startOdometer + v.afterDistance
            distanceLeft = dueOdometer - odometer
            if (distanceLeft <= 0) expected = minOf(expected.ifEmpty { today }, today)
            else if (perDay > 0) {
                val n = ceil(distanceLeft / perDay)
                if (n < 36_500) addDays(today, n.toInt()).let { expected = minOf(expected.ifEmpty { it }, it) }
            }
        }
        val state = when {
            v.snoozedUntil > today -> "snoozed"
            daysLeft != null && daysLeft <= 0 || distanceLeft != null && distanceLeft <= 0 -> "overdue"
            daysLeft != null && daysLeft <= SOON_DAYS || distanceLeft != null && distanceLeft <= SOON_DISTANCE -> "soon"
            else -> "later"
        }
        Deadline(r.id, v.title, v.type.ifEmpty { "other" }, dueDate, dueOdometer, daysLeft, distanceLeft, expected, state, v.afterCount > 0 || v.afterDistance > 0, v.dismissed)
    }.sortedWith(compareBy({ it.expected.ifEmpty { "9999" } }, { it.title }))
}

// ---------- trips and tyres ----------

private fun CarData.tripReport(): TripReport {
    val ended = trips.filter { it.v.odometerEnd != null }.map { it.v }
    fun distance(t: Trip) = t.odometerEnd!! - t.odometerStart
    fun sums(key: (Trip) -> String) = ended.groupBy(key).map { (k, l) -> TripSum(k, l.size, l.sumOf(::distance)) }
    return TripReport(ended.size, trips.size - ended.size, ended.sumOf(::distance), ended.sumOf { it.business }, ended.sumOf { it.private }, ended.sumOf { it.commute },
        ended.sumOf { it.fuelCost + it.otherCost }, sums { it.purpose }.sortedWith(compareBy({ -it.distance }, { it.key })), sums { month(it.date) })
}

private fun CarData.tireUse(today: String) = tires.map { t ->
    val on = t.v.mounts.any { it.offOdometer == null }
    TireUse(t.id, t.v.name, t.v.season, if (t.v.trashedDate != "") "trashed" else if (on) "mounted" else "stored",
        t.v.mounts.sumOf { maxOf(0, (it.offOdometer ?: odometer) - it.odometer) },
        t.v.mounts.sumOf { maxOf(0, daysBetween(it.date, if (it.offOdometer != null) it.offDate else lastDay(today))) })
}

// ---------- insights ----------

private const val UNUSUAL_PERCENT = 15
private const val YEARLY_LOSS = 0.15

private fun CarData.insights(today: String, consumption: List<FuelSeries>, totals: Totals): Insights {
    val yearAgo = addMonths(today, -12)
    val unusual = consumption.flatMap { s ->
        val before = mutableListOf<Double>()
        s.points.mapNotNull { p ->
            val c = p.consumption ?: return@mapNotNull null
            val usual = if (before.size >= 5) median(before.takeLast(10)) else 0.0
            before += c
            if (usual == 0.0) return@mapNotNull null
            val percent = round((c / usual - 1) * 100).toInt()
            if (abs(percent) >= UNUSUAL_PERCENT && day(p.date) >= yearAgo) Unusual(p.id, day(p.date), c, round2(usual), percent) else null
        }
    }
    return Insights(unusual, if (car.soldDate == "") forecast(today, consumption) else Forecast(), value(today, totals))
}

private fun CarData.forecast(today: String, consumption: List<FuelSeries>): Forecast {
    val distance = roundLong(distancePerDay(today) * 365)
    val yearAgo = addMonths(today, -12)
    var spent = 0L
    var first = today
    for (s in consumption) s.points.forEachIndexed { i, p ->
        if (day(p.date) >= yearAgo && i > 0) { // the first fill-up paid for no distance yet
            spent += p.total
            first = minOf(first, day(s.points[i - 1].date))
        }
    }
    val driven = odometer - odometerAt(first)
    val fuel = if (driven > 0) roundLong(spent / driven * distance) else 0
    val next = addMonths(today, 12)
    val recurring = costs.filter { it.v.recurrence != "" && it.v.amount >= 0 }.sumOf { c -> c.v.payments(next).filter { it.first > today }.sumOf { it.second } }
    val from = maxOf(firstDay(today), addMonths(today, -24))
    val recent = services.filter { day(it.v.date) in from..today }.sumOf { it.v.amount } + tires.filter { it.v.boughtDate in from..today }.sumOf { it.v.price }
    val service = roundLong(recent.toDouble() * 365 / maxOf(365, daysBetween(from, today)))
    return Forecast(distance, fuel, recurring, service, fuel + recurring + service)
}

private fun CarData.value(today: String, totals: Totals): Value? {
    if (car.purchasePrice == 0L || car.purchaseDate == "" || car.purchaseDate > today) return null
    fun lose(value: Long, since: String) = roundLong(value * (1 - YEARLY_LOSS).pow(maxOf(0, daysBetween(since, today)) / 365.25))
    val (now, estimated) = when {
        car.soldDate != "" && car.salePrice > 0 -> car.salePrice to false
        car.currentValue > 0 -> car.currentValueDate.ifEmpty { today }.let { lose(car.currentValue, it) to (daysBetween(it, today) > 90) }
        else -> lose(car.purchasePrice, car.purchaseDate) to true
    }
    val driven = odometer - car.initialOdometer
    if (driven <= 0) return Value(car.purchasePrice, now, estimated)
    val loss = (car.purchasePrice - now).toDouble()
    return Value(car.purchasePrice, now, estimated, round2(loss / driven), round2((loss + totals.running) / driven))
}

private fun CarData.problems(): List<OdometerProblem> {
    var top = 0L
    return points.mapNotNull { p -> (if (p.odometer < top) OdometerProblem(p.date, p.odometer, top) else null).also { top = maxOf(top, p.odometer) } }
        .let { l -> l.filterIndexed { i, x -> i == 0 || l[i - 1] != x } }
}
