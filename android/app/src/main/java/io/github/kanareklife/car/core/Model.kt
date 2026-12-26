// The records kept about a car, as in internal/car/types.go. Money is in minor units, volumes
// in thousandths, dates are YYYY-MM-DD.
package io.github.kanareklife.car.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

object Kind {
    const val CAR = "car"
    const val REFUELING = "refueling"
    const val COST = "cost"
    const val SERVICE = "service"
    const val TIRES = "tires"
    const val REMINDER = "reminder"
    const val TRIP = "trip"
    const val ODOMETER = "odometer"
}

@Serializable
data class Rec(val id: String, @SerialName("car_id") val carId: String, val kind: String, val data: JsonObject)

@Serializable
data class Tank(val id: String, val name: String = "", val category: String, val capacity: Long = 0)

@Serializable
data class CarInfo(
    val name: String = "",
    val make: String = "",
    val model: String = "",
    val year: Int = 0,
    val plate: String = "",
    val vin: String = "",
    val color: String = "",
    val currency: String = "PLN",
    @SerialName("distance_unit") val distanceUnit: String = "km",
    @SerialName("volume_unit") val volumeUnit: String = "l",
    @SerialName("initial_odometer") val initialOdometer: Long = 0,
    @SerialName("purchase_date") val purchaseDate: String = "",
    @SerialName("purchase_price") val purchasePrice: Long = 0,
    @SerialName("amortization_months") val amortizationMonths: Int = 0,
    @SerialName("current_value") val currentValue: Long = 0,
    @SerialName("current_value_date") val currentValueDate: String = "",
    @SerialName("sold_date") val soldDate: String = "",
    @SerialName("sale_price") val salePrice: Long = 0,
    @SerialName("num_tires") val numTires: Int = 0,
    val tanks: List<Tank> = emptyList(),
    val note: String = "",
)

@Serializable
data class Attachment(val id: String, val name: String)

@Serializable
data class Refueling(
    val date: String,
    val odometer: Long,
    val volume: Long,
    val total: Long = 0,
    val partial: Boolean = false,
    val fuel: String = "",
    val category: String,
    @SerialName("tank_id") val tankId: String = "",
    @SerialName("start_level") val startLevel: Int? = null,
    @SerialName("end_level") val endLevel: Int? = null,
    val station: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
)

@Serializable
data class Cost(
    val title: String,
    val date: String,
    val odometer: Long? = null,
    val amount: Long = 0,
    val category: String,
    val recurrence: String = "",
    val every: Int = 0,
    @SerialName("end_date") val endDate: String = "",
    val split: Boolean = false,
)

@Serializable
data class Part(val name: String, val number: String = "", val quantity: Int = 0, val price: Long = 0)

@Serializable
data class Service(
    val title: String,
    val date: String,
    val odometer: Long? = null,
    val amount: Long = 0,
    val workshop: String = "",
    val parts: List<Part> = emptyList(),
    @SerialName("warranty_until") val warrantyUntil: String = "",
    @SerialName("warranty_odometer") val warrantyOdometer: Long? = null,
    @SerialName("reminder_id") val reminderId: String = "",
    val note: String = "",
    val attachments: List<Attachment> = emptyList(),
)

@Serializable
data class Mount(
    val date: String,
    val odometer: Long,
    @SerialName("off_date") val offDate: String = "",
    @SerialName("off_odometer") val offOdometer: Long? = null,
)

@Serializable
data class Tires(
    val manufacturer: String,
    val model: String = "",
    val season: String = "",
    val size: String = "",
    val dot: String = "",
    val quantity: Int,
    @SerialName("bought_date") val boughtDate: String,
    val price: Long = 0,
    @SerialName("trashed_date") val trashedDate: String = "",
    val mounts: List<Mount> = emptyList(),
    val note: String = "",
) {
    val name get() = "$manufacturer $model".trim()
}

@Serializable
data class Reminder(
    val title: String,
    val type: String = "",
    @SerialName("after_count") val afterCount: Int = 0,
    @SerialName("after_unit") val afterUnit: String = "",
    @SerialName("after_distance") val afterDistance: Long = 0,
    @SerialName("due_date") val dueDate: String = "",
    @SerialName("start_date") val startDate: String,
    @SerialName("start_odometer") val startOdometer: Long = 0,
    @SerialName("snoozed_until") val snoozedUntil: String = "",
    val dismissed: Boolean = false,
    @SerialName("done_date") val doneDate: String = "",
    val note: String = "",
) {
    /** The reminder after it was dealt with: a repeating one starts over, a one-off one is over. */
    fun done(date: String, odometer: Long): Reminder {
        val r = copy(snoozedUntil = "", dismissed = false)
        if (afterCount == 0 && afterDistance == 0L) return r.copy(doneDate = date)
        return r.copy(startDate = date, startOdometer = odometer, dueDate = "")
    }
}

@Serializable
data class Trip(
    val date: String,
    @SerialName("date_end") val dateEnd: String = "",
    @SerialName("time_start") val timeStart: String = "",
    @SerialName("time_end") val timeEnd: String = "",
    val route: String,
    val purpose: String = "",
    val companies: String = "",
    val driver: String = "",
    @SerialName("odometer_start") val odometerStart: Long,
    @SerialName("odometer_end") val odometerEnd: Long? = null,
    val business: Long = 0,
    val private: Long = 0,
    val commute: Long = 0,
    @SerialName("fuel_cost") val fuelCost: Long = 0,
    @SerialName("other_cost") val otherCost: Long = 0,
)

@Serializable
data class OdometerReading(val date: String, val odometer: Long, val note: String = "")
