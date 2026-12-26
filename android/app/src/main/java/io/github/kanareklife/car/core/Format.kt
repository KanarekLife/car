package io.github.kanareklife.car.core

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Currency
import java.util.Locale
import kotlin.math.abs

private const val NBSP = "\u00a0"

/** 148214 as 148 214. */
fun num(n: Double, digits: Int = 0): String {
    val s = String.format(Locale.ROOT, "%.${digits}f", abs(n))
    val int = s.substringBefore('.').reversed().chunked(3).joinToString(NBSP).reversed()
    val out = if (digits > 0) int + "." + s.substringAfter('.') else int
    return if (n < 0 && s.any { it in '1'..'9' }) "\u2212$out" else out
}
fun num(n: Long) = num(n.toDouble())
fun num(n: Int) = num(n.toDouble())

private val symbols = mapOf("PLN" to "zł", "EUR" to "€", "USD" to "$", "GBP" to "£", "CZK" to "Kč", "UAH" to "₴")
fun symbol(currency: String) = symbols[currency] ?: runCatching { Currency.getInstance(currency).getSymbol(Locale.ENGLISH) }.getOrDefault(currency)

fun money(minor: Long, currency: String, digits: Int = 2) = num(minor / 100.0, digits) + NBSP + symbol(currency)

/** Reads what people type: "1 234,56" and "1234.56" alike. */
fun parse(s: String): Double? {
    val t = s.filterNot { it.isWhitespace() || it == '\u00a0' }.replace(',', '.')
    return if (Regex("""-?(\d+\.?\d*|\.\d+)""").matches(t)) t.toDouble() else null
}

fun today(): String = LocalDate.now().toString()
fun now(): String = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"))
private val DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private val MONTH = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)
fun showDate(s: String): String = parseDay(s).format(DATE)
fun showMonth(s: String): String = parseDay("$s-01").format(MONTH)

fun volumeUnit(car: CarInfo, category: String = "") = if (category == "electricity") "kWh" else if (car.volumeUnit == "l") "l" else "gal"
fun volumeName(car: CarInfo, category: String = "") = if (category == "electricity") "kWh" else if (car.volumeUnit == "l") "Litres" else "Gallons"

private const val KM = 1.609344
private val LITRES = mapOf("l" to 1.0, "gal_us" to 3.785411784, "gal_uk" to 4.54609)

/** Consumption in the unit the user prefers, from the car's volume per 100 of its distance. */
fun consumptionIn(value: Double, car: CarInfo, category: String, unit: String): Double {
    if (unit == "" || category == "electricity" || value <= 0) return value
    val l100 = value * LITRES.getValue(car.volumeUnit) / if (car.distanceUnit == "mi") KM else 1.0
    return when (unit) {
        "l100" -> l100
        "kml" -> 100 / l100
        else -> 100 / l100 / KM * LITRES.getValue(if (unit == "mpg_us") "gal_us" else "gal_uk")
    }
}

val CONSUMPTION_UNITS = listOf("" to "In the car's units", "l100" to "l/100 km", "kml" to "km/l", "mpg_us" to "mpg (US)", "mpg_uk" to "mpg (UK)")
fun consumptionUnit(car: CarInfo, category: String, unit: String) =
    if (unit == "" || category == "electricity") "${volumeUnit(car, category)}/100 ${car.distanceUnit}" else CONSUMPTION_UNITS.first { it.first == unit }.second

val CATEGORY = mapOf(
    "gasoline" to "Petrol", "diesel" to "Diesel", "gas" to "LPG or CNG", "electricity" to "Electricity", "additives" to "Additives",
    "fuel" to "Fuel", "service" to "Service", "tires" to "Tyres", "purchase" to "Purchase", "income" to "Income",
    "insurance" to "Insurance", "tax" to "Tax", "inspection" to "Inspection", "parking" to "Parking", "toll" to "Tolls", "wash" to "Washing",
    "fine" to "Fines", "accessories" to "Accessories", "other" to "Other",
)

/** What is left until a deadline, by distance and by time. */
fun left(d: Deadline, unit: String): List<Pair<String, String>> = buildList {
    fun late(n: Long) = if (n < 0) " late" else ""
    d.distanceLeft?.let { add(num(abs(it)) to unit + late(it)) }
    d.daysLeft?.let { add(num(abs(it)) to (if (abs(it) == 1) "day" else "days") + late(it.toLong())) }
}

/** What is left, by whichever comes first. */
fun leftFirst(d: Deadline, unit: String): Pair<String, String> {
    val parts = left(d, unit)
    if (parts.size < 2) return parts.firstOrNull() ?: ("" to "")
    return parts[if (d.distanceLeft!! <= 0 || d.expected != d.dueDate && d.daysLeft!! > 0) 0 else 1]
}
