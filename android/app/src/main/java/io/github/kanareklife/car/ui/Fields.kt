// What each kind of record consists of, as in web/src/fields.ts.
package io.github.kanareklife.car.ui

import io.github.kanareklife.car.core.CATEGORY
import io.github.kanareklife.car.core.CarInfo
import io.github.kanareklife.car.core.FUEL_CATEGORIES
import io.github.kanareklife.car.core.Kind
import io.github.kanareklife.car.core.Rec
import io.github.kanareklife.car.core.day
import io.github.kanareklife.car.core.num
import io.github.kanareklife.car.core.now
import io.github.kanareklife.car.core.parse
import io.github.kanareklife.car.core.today
import io.github.kanareklife.car.core.volumeName
import io.github.kanareklife.car.data.Car
import java.math.BigDecimal
import kotlin.math.roundToLong
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

enum class FieldType { TEXT, NOTE, DATE, MOMENT, TIME, INT, MONEY, VOLUME, DECIMAL, SELECT, CHECK, LIST, FILES }

/** What is typed: texts, Booleans, lists of drafts, and attachments as JSON. Never null. */
typealias Draft = Map<String, Any>

fun Draft.text(key: String) = this[key] as? String ?: ""
fun Draft.on(key: String) = this[key] == true

class Field(
    val key: String,
    val label: String,
    val type: FieldType,
    val required: Boolean = false,
    val options: List<Pair<String, String>> = emptyList(),
    val suggest: List<String> = emptyList(),
    val hint: String = "",
    val fields: List<Field> = emptyList(),
    val item: String = "",
    val more: Boolean = false,
    val show: (Draft) -> Boolean = { true },
)

val NAMES = mapOf(
    Kind.CAR to "Car", Kind.REFUELING to "Refueling", Kind.COST to "Cost", Kind.SERVICE to "Service", Kind.TIRES to "Tyres", Kind.REMINDER to "Deadline",
    Kind.TRIP to "Trip", Kind.ODOMETER to "Odometer reading",
)

fun Rec.text(key: String) = (data[key] as? JsonPrimitive)?.contentOrNull ?: ""

/** Values used before, the most used first. */
fun Car.used(kind: String, field: String) = of(kind).map { it.text(field) }.filter { it != "" }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }

private fun options(vararg keys: String) = keys.map { it to CATEGORY.getValue(it) }
private val FUELS = options(*FUEL_CATEGORIES.toTypedArray())

fun fieldsOf(kind: String, car: Car): List<Field> {
    val c = car.info
    val unit = c.distanceUnit
    return when (kind) {
        Kind.REFUELING -> listOf(
            Field("odometer", "Odometer, $unit", FieldType.INT, true),
            Field("volume", volumeName(c), FieldType.VOLUME, true),
            Field("\$price", "Price per unit", FieldType.DECIMAL),
            Field("total", "Total", FieldType.MONEY, true),
            Field("partial", "Not filled up", FieldType.CHECK, hint = "Consumption is then calculated at the next full tank"),
            Field("station", "Station", FieldType.TEXT, suggest = car.used(kind, "station")),
            Field("category", "Energy", FieldType.SELECT, true, FUELS),
            Field("fuel", "Fuel name", FieldType.TEXT, suggest = car.used(kind, "fuel")),
            Field("start_level", "Level before, %", FieldType.INT) { it.text("category") == "electricity" },
            Field("end_level", "Level after, %", FieldType.INT) { it.text("category") == "electricity" },
            Field("tank_id", "Tank", FieldType.SELECT, options = listOf("" to "Not set") + c.tanks.map { it.id to it.name.ifEmpty { CATEGORY.getValue(it.category) } }) { c.tanks.size > 1 },
            Field("date", "Date", FieldType.MOMENT, true),
            Field("note", "Note", FieldType.NOTE),
            Field("attachments", "Receipts", FieldType.FILES),
        )
        Kind.COST -> listOf(
            Field("title", "What for", FieldType.TEXT, true, suggest = car.used(kind, "title")),
            Field("amount", "Amount", FieldType.MONEY, true, hint = "Below zero for income"),
            Field("category", "Category", FieldType.SELECT, true, options("insurance", "tax", "inspection", "parking", "toll", "wash", "fine", "accessories", "other")),
            Field("date", "Date", FieldType.DATE, true),
            Field("odometer", "Odometer, $unit", FieldType.INT),
            Field("recurrence", "Repeats", FieldType.SELECT, options = listOf("" to "Never", "day" to "Daily", "month" to "Monthly", "quarter" to "Quarterly", "year" to "Yearly")),
            Field("every", "Every how many", FieldType.INT, hint = "2 with Monthly means every other month") { it.text("recurrence") != "" },
            Field("end_date", "Until", FieldType.DATE) { it.text("recurrence") != "" },
            Field("split", "Spread over the months it covers", FieldType.CHECK) { it.text("recurrence") !in listOf("", "day") },
            Field("note", "Note", FieldType.NOTE),
            Field("attachments", "Documents", FieldType.FILES),
        )
        Kind.SERVICE -> listOf(
            Field("title", "What was done", FieldType.TEXT, true, suggest = car.used(kind, "title")),
            Field("date", "Date", FieldType.DATE, true),
            Field("odometer", "Odometer, $unit", FieldType.INT),
            Field("amount", "Total price", FieldType.MONEY),
            Field("workshop", "Workshop", FieldType.TEXT, suggest = car.used(kind, "workshop")),
            Field("reminder_id", "Deadline this deals with", FieldType.SELECT, hint = "It starts over from this date and odometer",
                options = listOf("" to "None") + car.of(Kind.REMINDER).filter { it.text("done_date") == "" }.map { it.id to it.text("title") }),
            Field("parts", "Parts", FieldType.LIST, item = "part", fields = listOf(
                Field("name", "Part", FieldType.TEXT, true), Field("number", "Part number", FieldType.TEXT), Field("quantity", "Quantity", FieldType.INT), Field("price", "Price", FieldType.MONEY))),
            Field("warranty_until", "Warranty until", FieldType.DATE),
            Field("warranty_odometer", "Warranty until, $unit", FieldType.INT),
            Field("note", "Note", FieldType.NOTE),
            Field("attachments", "Invoices and photos", FieldType.FILES),
        )
        Kind.TIRES -> listOf(
            Field("manufacturer", "Manufacturer", FieldType.TEXT, true),
            Field("model", "Model", FieldType.TEXT),
            Field("season", "Season", FieldType.SELECT, options = listOf("" to "Not set", "summer" to "Summer", "winter" to "Winter", "all" to "All seasons")),
            Field("quantity", "Number of tyres", FieldType.INT, true),
            Field("size", "Size", FieldType.TEXT, hint = "Such as 225/50 R17"),
            Field("dot", "DOT code", FieldType.TEXT, hint = "The last four digits: week and year made"),
            Field("bought_date", "Bought", FieldType.DATE, true),
            Field("price", "Price of the set", FieldType.MONEY),
            Field("trashed_date", "Disposed of", FieldType.DATE),
            Field("mounts", "Times on the car", FieldType.LIST, item = "period", fields = listOf(
                Field("date", "Put on", FieldType.DATE, true), Field("odometer", "At, $unit", FieldType.INT, true), Field("off_date", "Taken off", FieldType.DATE), Field("off_odometer", "At, $unit", FieldType.INT))),
            Field("note", "Note", FieldType.NOTE),
        )
        Kind.REMINDER -> listOf(
            Field("title", "What is due", FieldType.TEXT, true, suggest = listOf("Oil change", "Inspection", "Insurance", "Timing belt", "Brake fluid")),
            Field("type", "Kind", FieldType.SELECT, options = listOf("" to "Other", "service" to "Service", "inspection" to "Inspection", "insurance" to "Insurance", "tax" to "Tax")),
            Field("due_date", "On a date", FieldType.DATE, hint = "Or repeat it with the fields below. When both are set, the repeat starts after this date"),
            Field("after_count", "Every", FieldType.INT),
            Field("after_unit", "Unit", FieldType.SELECT, options = listOf("" to "Not by time", "day" to "Days", "month" to "Months", "year" to "Years")),
            Field("after_distance", "Every, $unit", FieldType.INT, hint = "With a time as well, whichever comes first counts"),
            Field("start_date", "Counted from", FieldType.DATE, true),
            Field("start_odometer", "Counted from, $unit", FieldType.INT, true),
            Field("note", "Note", FieldType.NOTE),
        )
        Kind.TRIP -> {
            val mixed = { d: Draft -> d.text("\$type") == "mixed" }
            listOf(
                Field("route", "Route", FieldType.TEXT, true, suggest = car.used(kind, "route")),
                Field("purpose", "Purpose", FieldType.TEXT, suggest = car.used(kind, "purpose")),
                Field("\$type", "Kind of trip", FieldType.SELECT, options = listOf("private" to "Private", "business" to "Business", "commute" to "Commute", "mixed" to "Mixed")),
                Field("odometer_start", "Start, $unit", FieldType.INT, true),
                Field("odometer_end", "End, $unit", FieldType.INT, hint = "Leave empty while on the way"),
                Field("business", "Business, $unit", FieldType.INT, show = mixed),
                Field("private", "Private, $unit", FieldType.INT, show = mixed),
                Field("commute", "Commute, $unit", FieldType.INT, show = mixed),
                Field("date", "Date", FieldType.DATE, true),
                Field("time_start", "Left at", FieldType.TIME),
                Field("time_end", "Arrived at", FieldType.TIME),
                Field("date_end", "Arrived on", FieldType.DATE, hint = "If not the same day", more = true),
                Field("driver", "Driver", FieldType.TEXT, suggest = car.used(kind, "driver"), more = true),
                Field("occupants", "People in the car", FieldType.INT, more = true),
                Field("companies", "Companies visited", FieldType.TEXT, suggest = car.used(kind, "companies"), more = true),
                Field("cargo", "Cargo", FieldType.TEXT, suggest = car.used(kind, "cargo"), more = true),
                Field("fuel_volume", "Fuel, ${volumeName(c).lowercase()}", FieldType.VOLUME, more = true),
                Field("fuel_cost", "Fuel cost", FieldType.MONEY, more = true),
                Field("other_cost", "Other costs", FieldType.MONEY, more = true),
                Field("other_cost_note", "What for", FieldType.TEXT, more = true),
                Field("refueling_id", "Refueling on this trip", FieldType.SELECT, more = true,
                    options = listOf("" to "None") + car.data.refuelings.takeLast(30).reversed().map { it.id to "${day(it.v.date)}, ${num(it.v.odometer)} $unit" }),
                Field("note", "Note", FieldType.NOTE, more = true),
            )
        }
        Kind.ODOMETER -> listOf(Field("odometer", "Odometer, $unit", FieldType.INT, true), Field("date", "Date", FieldType.DATE, true), Field("note", "Note", FieldType.NOTE))
        else -> listOf(
            Field("name", "Name", FieldType.TEXT, true),
            Field("make", "Make", FieldType.TEXT),
            Field("model", "Model", FieldType.TEXT),
            Field("year", "Year", FieldType.INT),
            Field("plate", "Registration", FieldType.TEXT),
            Field("vin", "VIN", FieldType.TEXT),
            Field("color", "Colour", FieldType.SELECT, options = COLORS),
            Field("currency", "Currency", FieldType.TEXT, true, suggest = listOf("PLN", "EUR", "USD", "GBP", "CHF", "CZK")),
            Field("distance_unit", "Distance", FieldType.SELECT, true, listOf("km" to "Kilometres", "mi" to "Miles")),
            Field("volume_unit", "Volume", FieldType.SELECT, true, listOf("l" to "Litres", "gal_us" to "Gallons (US)", "gal_uk" to "Gallons (UK)")),
            Field("initial_odometer", "Odometer when you got it", FieldType.INT, true),
            Field("purchase_date", "Bought on", FieldType.DATE),
            Field("purchase_price", "Price paid", FieldType.MONEY),
            Field("amortization_months", "Spread the price over, months", FieldType.INT, hint = "In cost reports; empty counts it all at once"),
            Field("num_tires", "Number of wheels", FieldType.INT),
            Field("current_value", "Worth now", FieldType.MONEY, hint = "Estimated when empty"),
            Field("current_value_date", "Valued on", FieldType.DATE),
            Field("sold_date", "Sold on", FieldType.DATE, hint = "Ends the car's reports on that day"),
            Field("sale_price", "Sold for", FieldType.MONEY),
            Field("tanks", "Tanks and batteries", FieldType.LIST, item = "tank", fields = listOf(
                Field("category", "Energy", FieldType.SELECT, true, FUELS.take(4)), Field("name", "Name", FieldType.TEXT), Field("capacity", "Capacity", FieldType.VOLUME))),
            Field("note", "Note", FieldType.NOTE),
        )
    }
}

private val COLORS = listOf("" to "Not set", "#f4f4f2" to "White", "#1c1f1e" to "Black", "#8d9391" to "Silver", "#4d5553" to "Grey", "#1f4e8c" to "Blue", "#a5231c" to "Red",
    "#1e5b3a" to "Green", "#e2b13c" to "Yellow", "#d2691e" to "Orange", "#6b4a32" to "Brown", "#cdbf9f" to "Beige")

/** The values a new record starts with. */
fun initial(kind: String, car: Car): JsonObject {
    val o = JsonPrimitive(car.data.odometer)
    fun s(v: String) = JsonPrimitive(v)
    val values: Map<String, JsonElement> = when (kind) {
        Kind.REFUELING -> {
            val last = car.data.refuelings.lastOrNull()?.v
            mapOf("date" to s(now()), "category" to s(last?.category ?: car.info.tanks.firstOrNull()?.category ?: "gasoline"), "fuel" to s(last?.fuel ?: ""), "station" to s(last?.station ?: ""), "tank_id" to s(last?.tankId ?: ""))
        }
        Kind.COST -> mapOf("date" to s(today()), "category" to s("other"))
        Kind.SERVICE -> mapOf("date" to s(today()), "odometer" to o)
        Kind.TIRES -> mapOf("bought_date" to s(today()), "quantity" to JsonPrimitive(car.info.numTires.takeIf { it > 0 } ?: 4))
        Kind.REMINDER -> mapOf("start_date" to s(today()), "start_odometer" to o)
        Kind.TRIP -> mapOf("date" to s(today()), "time_start" to s(now().drop(11)), "odometer_start" to o, "driver" to s(car.used(kind, "driver").firstOrNull() ?: ""))
        Kind.ODOMETER -> mapOf("date" to s(today()), "odometer" to o)
        else -> mapOf("currency" to s("PLN"), "distance_unit" to s("km"), "volume_unit" to s("l"), "num_tires" to JsonPrimitive(4))
    }
    return JsonObject(values)
}

private fun scale(t: FieldType) = when (t) { FieldType.MONEY -> 100L; FieldType.VOLUME -> 1000L; else -> 1L }

fun toDraft(fields: List<Field>, v: JsonObject): Draft = buildMap {
    for (f in fields) {
        val x = v[f.key]
        put(f.key, when (f.type) {
            FieldType.LIST -> (x as? JsonArray).orEmpty().map { e -> toDraft(f.fields, e.jsonObject) + ("\$id" to (e.jsonObject["id"]?.jsonPrimitive?.content ?: "")) }
            FieldType.FILES -> (x as? JsonArray).orEmpty().toList()
            FieldType.CHECK -> x?.jsonPrimitive?.content == "true"
            FieldType.MONEY -> x?.let { BigDecimal(it.jsonPrimitive.content).movePointLeft(2).setScale(2).toPlainString() } ?: ""
            FieldType.VOLUME -> x?.let { BigDecimal(it.jsonPrimitive.content).movePointLeft(3).stripTrailingZeros().toPlainString() } ?: ""
            else -> x?.jsonPrimitive?.contentOrNull ?: ""
        })
    }
}

/** The record's values and what is wrong, by field. Empty fields are left out. */
fun fromDraft(fields: List<Field>, d: Draft): Pair<MutableMap<String, JsonElement>, MutableMap<String, String>> {
    val values = mutableMapOf<String, JsonElement>()
    val errors = mutableMapOf<String, String>()
    for (f in fields) {
        if (!f.show(d)) continue
        when (f.type) {
            FieldType.LIST -> {
                @Suppress("UNCHECKED_CAST") val list = (d[f.key] as List<Draft>).mapIndexed { i, e ->
                    val (v, bad) = fromDraft(f.fields, e)
                    bad.forEach { (k, m) -> errors["${f.key}.$i.$k"] = m }
                    if (e.text("\$id") != "") v["id"] = JsonPrimitive(e.text("\$id"))
                    JsonObject(v)
                }
                if (list.isNotEmpty()) values[f.key] = JsonArray(list)
            }
            FieldType.FILES -> {
                @Suppress("UNCHECKED_CAST") val list = d[f.key] as List<JsonElement>
                if (list.isNotEmpty()) values[f.key] = JsonArray(list)
            }
            FieldType.CHECK -> if (d.on(f.key)) values[f.key] = JsonPrimitive(true)
            else -> {
                val s = d.text(f.key).let { if (f.type == FieldType.NOTE) it else it.trim() }
                if (s.isBlank()) {
                    if (f.required) errors[f.key] = "Fill this in"
                } else if (f.type in listOf(FieldType.INT, FieldType.MONEY, FieldType.VOLUME, FieldType.DECIMAL)) {
                    val n = parse(s)
                    if (n == null) errors[f.key] = "This is not a number"
                    else values[f.key] = if (f.type == FieldType.DECIMAL) JsonPrimitive(n) else JsonPrimitive((n * scale(f.type)).roundToLong())
                } else values[f.key] = JsonPrimitive(s)
            }
        }
    }
    return values to errors
}

val CarInfo.fullName get() = listOf(make, model).filter { it != "" }.joinToString(" ")
fun JsonElement?.attachmentId() = this!!.jsonObject.getValue("id").jsonPrimitive.content
fun JsonElement?.attachmentName() = this!!.jsonObject.getValue("name").jsonPrimitive.content
fun Rec.attachments(): List<JsonElement> = data["attachments"]?.jsonArray.orEmpty().toList()
