package app.ledgerline.android.ui.recurring

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The schedule arithmetic against the shared package's own (`packages/shared/src/recurring.ts`). The fixture
 * `schedule-parity.json` is built from that code by a unit test (`android-parity.test.ts`) that fails when the committed file
 * is out of date, so a change to the web's schedule reaches this suite.
 */
class ScheduleParityTest {
    private val fixture = Json.parseToJsonElement(javaClass.getResource("/schedule-parity.json")!!.readText()).jsonObject

    private fun cases(name: String): JsonArray = fixture[name]!!.jsonArray

    private fun JsonObject.schedule() = Schedule(this["frequency"]!!.jsonPrimitive.content, this["interval"]!!.jsonPrimitive.int, this["startDate"]!!.jsonPrimitive.content)

    private fun JsonObject.text(key: String): String? = this[key]!!.let { if (it is JsonNull) null else it.jsonPrimitive.content }

    private fun differences(name: String, read: (JsonObject) -> Pair<String, Pair<Any?, Any?>>) {
        val wrong = cases(name).mapNotNull { case ->
            val (label, answers) = read(case.jsonObject)
            if (answers.first == answers.second) null else "$label: web ${answers.first}, phone ${answers.second}"
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun theFixtureIsThere() {
        assertTrue(cases("occurrences").size >= 800)
        assertTrue(cases("first").size >= 800)
        assertTrue(cases("between").size >= 800)
    }

    @Test
    fun everyOccurrenceIsTheDateTheWebCalculates() {
        differences("occurrences") { c ->
            val schedule = c.schedule()
            val n = c["n"]!!.jsonPrimitive.int
            "${schedule.frequency}/${schedule.interval} from ${schedule.startDate}, #$n" to (c.text("date") to occurrence(schedule, n))
        }
    }

    @Test
    fun theFirstOccurrenceOnOrAfterADateIsTheOneTheWebFinds() {
        differences("first") { c ->
            val schedule = c.schedule()
            val from = c.text("from")!!
            val web = c["result"]!!.let { r -> if (r is JsonNull) null else Found(r.jsonObject["index"]!!.jsonPrimitive.int, r.jsonObject["date"]!!.jsonPrimitive.content) }
            "${schedule.frequency}/${schedule.interval} from ${schedule.startDate}, on or after $from" to (web to firstOccurrenceOnOrAfter(schedule, from))
        }
    }

    @Test
    fun theOccurrencesBetweenTwoDatesAreTheOnesTheWebLists() {
        differences("between") { c ->
            val schedule = c.schedule()
            val from = c.text("from")!!
            val to = c.text("to")!!
            val limit = c["limit"]!!.jsonPrimitive.int
            val web = c["dates"]!!.jsonArray.map { it.jsonPrimitive.content }
            "${schedule.frequency}/${schedule.interval} from ${schedule.startDate}, $from to $to" to (web to occurrencesBetween(schedule, from, to, limit))
        }
    }
}
