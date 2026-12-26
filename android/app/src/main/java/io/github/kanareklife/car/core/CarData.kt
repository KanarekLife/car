// Everything about one car in date order, as in internal/car/data.go.
package io.github.kanareklife.car.core

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlinx.serialization.json.decodeFromJsonElement

data class With<T>(val id: String, val v: T)

data class OdometerPoint(val date: String, val odometer: Long)

fun day(s: String) = s.take(10)
fun month(s: String) = s.take(7)
fun parseDay(s: String): LocalDate = LocalDate.parse(day(s))
fun daysBetween(a: String, b: String) = ChronoUnit.DAYS.between(parseDay(a), parseDay(b)).toInt()
fun addDays(s: String, n: Int) = parseDay(s).plusDays(n.toLong()).toString()

/** Keeps the day of the month, or takes the last one: 31 January + 1 = 28 February. */
fun addMonths(s: String, n: Int): String {
    val d = parseDay(s)
    val m = YearMonth.from(d).plusMonths(n.toLong())
    return m.atDay(minOf(d.dayOfMonth, m.lengthOfMonth())).toString()
}

class CarData(records: List<Rec>) {
    val car: CarInfo = records.find { it.kind == Kind.CAR }?.let { json.decodeFromJsonElement(it.data) } ?: CarInfo()
    val refuelings = load<Refueling>(records, Kind.REFUELING).sortedWith(compareBy({ it.v.date }, { it.v.odometer }, { it.id }))
    val costs = load<Cost>(records, Kind.COST).sortedWith(compareBy({ it.v.date }, { it.id }))
    val services = load<Service>(records, Kind.SERVICE).sortedWith(compareBy({ it.v.date }, { it.id }))
    val tires = load<Tires>(records, Kind.TIRES).sortedWith(compareBy({ it.v.boughtDate }, { it.id }))
    val reminders = load<Reminder>(records, Kind.REMINDER).sortedBy { it.id }
    val trips = load<Trip>(records, Kind.TRIP).sortedWith(compareBy({ it.v.date }, { it.v.odometerStart }, { it.id }))
    val readings = load<OdometerReading>(records, Kind.ODOMETER).sortedWith(compareBy({ it.v.date }, { it.id }))

    private inline fun <reified T> load(records: List<Rec>, kind: String) =
        records.filter { it.kind == kind }.map { With(it.id, json.decodeFromJsonElement<T>(it.data)) }

    /** Every known odometer reading in date order. */
    val points: List<OdometerPoint> = buildList {
        fun add(date: String, odometer: Long) = add(OdometerPoint(day(date), odometer))
        if (car.purchaseDate != "") add(car.purchaseDate, car.initialOdometer)
        refuelings.forEach { add(it.v.date, it.v.odometer) }
        costs.forEach { r -> r.v.odometer?.let { add(r.v.date, it) } }
        services.forEach { r -> r.v.odometer?.let { add(r.v.date, it) } }
        tires.forEach { t ->
            t.v.mounts.forEach { m ->
                add(m.date, m.odometer)
                m.offOdometer?.let { add(m.offDate, it) }
            }
        }
        trips.forEach { t ->
            add(t.v.date, t.v.odometerStart)
            t.v.odometerEnd?.let { add(t.v.dateEnd.ifEmpty { t.v.date }, it) }
        }
        readings.forEach { add(it.v.date, it.v.odometer) }
    }.sortedWith(compareBy({ it.date }, { it.odometer }))

    val odometer: Long = maxOf(car.initialOdometer, points.maxOfOrNull { it.odometer } ?: 0)

    /** Without readings lower than an earlier one, and only the last of a day. */
    val rising: List<OdometerPoint> = buildList {
        for (p in points) {
            val last = lastOrNull()
            when {
                last == null -> add(p)
                p.odometer < last.odometer -> {}
                p.date == last.date -> set(lastIndex, p)
                else -> add(p)
            }
        }
    }

    /** Estimates the reading on a day, on a straight line between known ones. */
    fun odometerAt(date: String): Double {
        val p = rising
        if (p.isEmpty()) return 0.0
        if (date <= p[0].date) return p[0].odometer.toDouble()
        for (i in 1 until p.size) {
            val (a, b) = p[i - 1] to p[i]
            if (date <= b.date) {
                val f = daysBetween(a.date, date).toDouble() / daysBetween(a.date, b.date)
                return a.odometer + f * (b.odometer - a.odometer)
            }
        }
        return p.last().odometer.toDouble()
    }

    /** How much the car is driven, from the last year of readings. */
    fun distancePerDay(today: String): Double {
        val p = rising
        if (p.size < 2) return 0.0
        val last = p.last()
        var from = maxOf(p[0].date, addMonths(today, -12))
        if (from >= last.date) from = p[0].date
        return (last.odometer - odometerAt(from)) / daysBetween(from, last.date)
    }
}
