package io.github.kanareklife.car

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35])
class UpdatesTest {
    private val server = MockWebServer()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun start() = server.start()

    @After
    fun stop() = server.close()

    private fun updates(installed: Long) = Updates(context, OkHttpClient(), server.url("/latest/update.json").toString(), installed)
    private fun release(code: Int, sha256: String = "") = """{"version":"0.2.0","version_code":$code,"apk":"car.apk","sha256":"$sha256"}"""

    @Test
    fun onlyNewerReleases() = runBlocking {
        repeat(3) { server.enqueue(MockResponse(body = release(200))) }
        assertEquals("0.2.0", updates(100).check()?.version)
        assertNull(updates(200).check())
        assertNull(updates(300).check())
    }

    @Test
    fun downloadsAndChecksTheFile() = runBlocking {
        val sum = MessageDigest.getInstance("SHA-256").digest("apk".toByteArray()).joinToString("") { "%02x".format(it) }
        repeat(2) { server.enqueue(MockResponse(body = "apk")) }
        val updates = updates(100)
        assertEquals("apk", updates.download(Release("0.2.0", 200, "car.apk", sum)).readText())
        assertEquals("/latest/car.apk", server.takeRequest().url.encodedPath)
        assertThrows(IOException::class.java) { runBlocking { updates.download(Release("0.2.0", 200, "car.apk", "other")) } }
        assertFalse(context.cacheDir.resolve("update.apk").exists())
    }

    @Test
    fun saysWhyItFailed() {
        server.enqueue(MockResponse(code = 404))
        val updates = updates(100)
        assertThrows(IOException::class.java) { runBlocking { updates.update() } }
        assertEquals("The update server answered 404. Try again later.", updates.state.value.note)
        assertFalse(updates.state.value.busy)
    }
}
