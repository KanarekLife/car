package io.github.kanareklife.car

import io.github.kanareklife.car.core.CarInfo
import io.github.kanareklife.car.core.Kind
import io.github.kanareklife.car.core.Rec
import io.github.kanareklife.car.core.consumptionIn
import io.github.kanareklife.car.core.json
import io.github.kanareklife.car.core.money
import io.github.kanareklife.car.core.num
import io.github.kanareklife.car.core.parse
import io.github.kanareklife.car.data.Car
import io.github.kanareklife.car.data.diff
import io.github.kanareklife.car.ui.fieldsOf
import io.github.kanareklife.car.ui.fromDraft
import io.github.kanareklife.car.ui.ticks
import io.github.kanareklife.car.ui.toDraft
import java.io.File
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FieldsTest {
    /** Opening a record and saving it without a change must not change it. */
    @Test
    fun recordsSurviveTheForm() {
        for (name in listOf("petrol", "hybrid-sold")) {
            val records = json.decodeFromJsonElement<List<Rec>>(json.parseToJsonElement(File("../../testdata/reports/$name.json").readText()).jsonObject.getValue("records"))
            val car = Car("c", "owner", records)
            for (r in records) {
                val fields = fieldsOf(r.kind, car)
                val (values, errors) = fromDraft(fields, toDraft(fields, r.data) + ("\$type" to "mixed"))
                val shown = JsonObject(r.data.filterKeys { k -> fields.any { it.key == k } })
                assertEquals("$name ${r.id}", emptyMap<String, String>(), errors)
                assertEquals("$name ${r.id}", emptyMap<String, Any>(), diff(shown, JsonObject(values)).filterKeys { !it.startsWith("$") })
            }
        }
    }

    @Test
    fun missingAndWrongValues() {
        val fields = fieldsOf(Kind.COST, Car("c", "owner", emptyList()))
        val (_, errors) = fromDraft(fields, toDraft(fields, JsonObject(emptyMap())) + mapOf("amount" to "12x"))
        assertEquals(setOf("title", "amount", "category", "date"), errors.keys)
    }

    @Test
    fun numbers() {
        assertEquals("148\u00a0214", num(148214))
        assertEquals("\u22121\u00a0234.50", num(-1234.5, 2))
        assertEquals("267.95\u00a0zł", money(26795, "PLN"))
        assertEquals(1234.56, parse("1 234,56")!!, 0.0)
        assertNull(parse("12x"))
        assertEquals(23.52, consumptionIn(10.0, CarInfo(), "diesel", "mpg_us"), .01)
        assertEquals(listOf(2.0, 4.0, 6.0, 8.0, 10.0), ticks(3.2, 8.1))
    }
}
