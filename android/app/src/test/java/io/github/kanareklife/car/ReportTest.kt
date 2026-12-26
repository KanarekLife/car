package io.github.kanareklife.car

import io.github.kanareklife.car.core.CarData
import io.github.kanareklife.car.core.Rec
import io.github.kanareklife.car.core.Reminder
import io.github.kanareklife.car.core.report
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportTest {
    private val full = Json { encodeDefaults = true }

    /** The Go server and this app must come to the same results. */
    @Test
    fun sameAsServer() {
        val files = File("../../testdata/reports").listFiles()!!.filter { it.extension == "json" }
        assertTrue(files.size >= 4)
        for (f in files) {
            val g = full.parseToJsonElement(f.readText()).jsonObject
            val r = CarData(full.decodeFromJsonElement<List<Rec>>(g.getValue("records"))).report(g.getValue("today").jsonPrimitive.content, g.getValue("guess").jsonPrimitive.boolean)
            val wrong = mutableListOf<String>()
            compare("", g.getValue("want"), full.encodeToJsonElement(r), wrong)
            assertEquals(f.name, emptyList<String>(), wrong)
        }
    }

    // Go leaves empty fields out, so a missing one equals an empty one.
    private fun compare(path: String, want: JsonElement?, got: JsonElement?, wrong: MutableList<String>) {
        when {
            want is JsonObject && got is JsonObject -> (want.keys + got.keys).forEach { compare("$path.$it", want[it], got[it], wrong) }
            want is JsonArray && got is JsonArray && want.size == got.size -> want.indices.forEach { compare("$path[$it]", want[it], got[it], wrong) }
            want is JsonPrimitive && got is JsonPrimitive && want.doubleOrNull != null && want.doubleOrNull == got.doubleOrNull -> {}
            want == got || want == null && empty(got) || got == null && empty(want) -> {}
            else -> wrong += "$path: want $want, got $got"
        }
    }

    private fun empty(e: JsonElement?) = e == null || e is JsonNull || e is JsonPrimitive && (e.content == "" || e.content == "false" || e.doubleOrNull == 0.0)

    @Test
    fun reminderStartsOverOrEnds() {
        val r = Reminder("Oil", afterDistance = 100, dueDate = "2026-01-01", startDate = "2025-01-01", dismissed = true).done("2026-02-01", 500)
        assertEquals(Reminder("Oil", afterDistance = 100, startDate = "2026-02-01", startOdometer = 500), r)
        assertEquals("2026-02-01", Reminder("Tax", dueDate = "2026-01-01", startDate = "2025-01-01").done("2026-02-01", 0).doneDate)
    }
}
