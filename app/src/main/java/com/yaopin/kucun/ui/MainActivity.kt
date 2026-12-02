package com.yaopin.kucun.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.IntentCompat
import kotlinx.coroutines.flow.MutableStateFlow

/** Content shared into the app (from WeChat, the gallery, etc.), waiting for the stock-out screen. */
data class SharedInput(val text: String, val images: List<Uri>, val id: Long = System.nanoTime())

object ShareInbox {
    val pending = MutableStateFlow<SharedInput?>(null)
    /** Set when a notification asks to open a specific screen. */
    val openRoute = MutableStateFlow<String?>(null)
}

class MainActivity : ComponentActivity() {

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)
        if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        setContent { AppRoot() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        intent.getStringExtra(EXTRA_OPEN)?.let { ShareInbox.openRoute.value = it }
        intent.getStringArrayListExtra(EXTRA_CAPTURE)?.let { list ->
            ShareInbox.pending.value = SharedInput("", list.map(Uri::parse).take(MAX_IMAGES))
        }
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
                val img = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                if (text.isNotBlank() || img != null) {
                    ShareInbox.pending.value = SharedInput(text, listOfNotNull(img))
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val imgs = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
                if (imgs.isNotEmpty() || text.isNotBlank()) ShareInbox.pending.value = SharedInput(text, imgs.take(MAX_IMAGES))
            }
        }
    }

    companion object {
        const val EXTRA_OPEN = "open"
        /** Screenshots taken by the floating button, as file:// URIs. */
        const val EXTRA_CAPTURE = "capture"
        const val MAX_IMAGES = 5
    }
}
