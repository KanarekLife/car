package io.github.kanareklife.car

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.kanareklife.car.core.Kind
import io.github.kanareklife.car.core.json
import io.github.kanareklife.car.data.Api
import io.github.kanareklife.car.data.Db
import io.github.kanareklife.car.data.Mutation
import io.github.kanareklife.car.data.Repo
import io.github.kanareklife.car.data.Session
import io.github.kanareklife.car.data.SyncRequest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35])
class RepoTest {
    private val server = MockWebServer()
    private lateinit var session: Session
    private lateinit var repo: Repo

    @Before
    fun start() {
        server.start()
        val context = ApplicationProvider.getApplicationContext<Context>()
        session = Session(context)
        session.server = server.url("/").toString()
        session.token = "car_x"
        repo = Repo(context, session, Api(session), Db(context, null))
    }

    @After
    fun stop() = server.close()

    private fun answer(body: String, code: Int = 200) = server.enqueue(MockResponse.Builder().code(code).body(body).build())
    private fun me(id: String = "u") = answer("""{"user":{"id":"$id","name":"Ann","prefs":{"guess":true}},"url":"https://x"}""")
    private fun synced(results: String = "", cars: String = "") = answer("""{"results":[$results],"cars":[$cars]}""")
    private fun sent(): SyncRequest {
        while (true) server.takeRequest().let { if (it.url.encodedPath == "/api/sync") return json.decodeFromString(it.body!!.utf8()) }
    }

    private val car = """{"id":"c","role":"owner","counter":2,"records":[{"id":"c","kind":"car","data":{"name":"V60","initial_odometer":5}},
        {"id":"x","kind":"cost","data":{"title":"Wash","date":"2026-01-01","amount":100,"category":"wash"}}]}"""

    @Test
    fun changesWorkOfflineAndAreSentLater() = runBlocking {
        me(); synced(cars = car)
        assertTrue(repo.sync())
        assertEquals("V60", repo.state.value.cars.single().info.name)
        assertTrue(repo.state.value.prefs.guess)
        assertEquals(emptyMap<String, Long>(), sent().cursors)

        repo.apply(listOf(Mutation("m1", "c", "x", Kind.COST, mapOf("amount" to JsonPrimitive(200), "note" to JsonPrimitive("hi")))))
        assertEquals(200, repo.state.value.cars[0].data.costs[0].v.amount)
        assertEquals(1, repo.state.value.waiting)

        answer("{}", 503)
        assertFalse(repo.sync())
        assertEquals(1, repo.state.value.waiting)

        // Meanwhile another device changed the title: both changes stay.
        me()
        synced("""{"id":"m1"}""", """{"id":"c","role":"owner","counter":4,"records":[{"id":"x","kind":"cost","data":{"title":"Big wash","date":"2026-01-01","amount":200,"category":"wash"}}]}""")
        assertTrue(repo.sync())
        val s = sent()
        assertEquals(mapOf("c" to 2L), s.cursors)
        assertEquals("m1", s.mutations.single().id)
        assertEquals("Big wash" to 200L, repo.state.value.cars[0].data.costs[0].v.let { it.title to it.amount })
        assertEquals(0, repo.state.value.waiting)
    }

    @Test
    fun refusedChangesAreKeptApart() = runBlocking {
        me(); synced(cars = car)
        repo.sync()
        repo.apply(listOf(Mutation("bad", "c", "x", Kind.COST, mapOf("title" to JsonNull)), Mutation("ok", "c", "x", Kind.COST, delete = true)))
        me(); synced("""{"id":"bad","error":"title is missing"},{"id":"ok"}""", """{"id":"c","role":"owner","counter":3,"records":[{"id":"x","kind":"cost","data":{},"deleted":true}]}""")
        repo.sync()
        val refused = repo.state.value.refused.single()
        assertEquals("title is missing", refused.error)
        assertTrue(repo.state.value.cars[0].data.costs.isEmpty())
        repo.drop(refused)
        assertTrue(repo.state.value.refused.isEmpty())
    }

    @Test
    fun filesGoBeforeTheRecordThatNamesThem() = runBlocking {
        me(); synced(cars = car)
        repo.sync()
        val id = repo.attach("c", "invoice.pdf") { it.writeText("pdf") }
        repo.apply(listOf(Mutation("m", "c", "s", Kind.SERVICE, mapOf("title" to JsonPrimitive("Oil"), "date" to JsonPrimitive("2026-01-01"),
            "attachments" to buildJsonArray { add(buildJsonObject { put("id", id); put("name", "invoice.pdf") }) }))))
        me(); answer("", 204); synced("""{"id":"m"}""", """{"id":"c","role":"owner","counter":2}""")
        assertTrue(repo.sync())
        val paths = List(5) { server.takeRequest().url.encodedPath }
        assertEquals(listOf("/api/me", "/api/cars/c/files/$id", "/api/sync"), paths.drop(2))
        assertEquals("pdf", repo.open("c", id).readText())
    }

    @Test
    fun revokedPhoneKeepsChangesButNotForAnotherAccount() = runBlocking {
        me(); synced(cars = car)
        repo.sync()
        repo.apply(listOf(Mutation("m", "c", "x", Kind.COST, delete = true)))
        answer("""{"error":"Sign in first"}""", 401)
        assertTrue(repo.sync())
        assertFalse(repo.state.value.signedIn)
        assertNull(session.token)
        assertEquals(1, repo.state.value.waiting)
        session.token = "car_y"
        me("someone else"); synced()
        repo.signedIn()
        assertEquals(0, repo.state.value.waiting)
        assertTrue(repo.state.value.cars.isEmpty())
    }
}
