package io.github.kanareklife.car

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import io.github.kanareklife.car.data.address
import io.github.kanareklife.car.ui.AppUi
import io.github.kanareklife.car.ui.Request
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var request by mutableStateOf<Request?>(null)
    private var signInError by mutableStateOf("")
    private var server by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Every page starts with dark asphalt, so the status bar always has light icons.
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT))
        if (savedInstanceState == null) handle(intent)
        setContent { AppUi(repo, request, signInError, server) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    override fun onStart() {
        super.onStart()
        lifecycleScope.launch {
            repo.load()
            repo.sync()
        }
    }

    private fun handle(intent: Intent) {
        val uri = intent.data ?: return
        if (uri.scheme != "carapp") return
        when (uri.host) {
            "open" -> request = Request(uri.lastPathSegment?.takeIf { it in PAGES } ?: return, uri.getQueryParameter("car"), System.nanoTime())
            // From the server's settings page. Only fills in the address: people see it before they sign in.
            "server" -> server = address(uri.getQueryParameter("url").orEmpty())
            "auth" -> lifecycleScope.launch {
                signInError = try {
                    repo.session.finish(uri, repo.api)
                    repo.signedIn()
                    ""
                } catch (e: Exception) {
                    e.message ?: "The sign-in didn't work. Try again."
                }
            }
        }
    }

    private companion object {
        val PAGES = setOf("deadlines", "refueling")
    }
}
