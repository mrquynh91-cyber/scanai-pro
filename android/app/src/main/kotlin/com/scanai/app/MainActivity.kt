package com.scanai.app

import android.content.Intent
import android.os.Bundle
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.scanai.app.ui.theme.ScanAITheme

class MainActivity : ComponentActivity() {
  private var pendingSharedLink by mutableStateOf<String?>(null)

  override fun onCreate(savedInstanceState: Bundle?) {
    // Enable full-document WebView drawing for direct Vector PDF export
    WebView.enableSlowWholeDocumentDraw()
    super.onCreate(savedInstanceState)
    handleShareIntent(intent)

    enableEdgeToEdge()
    setContent {
      ScanAITheme {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
          MainNavigation(
            sharedLinkText = pendingSharedLink,
            onSharedLinkConsumed = { pendingSharedLink = null },
          )
        }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    handleShareIntent(intent)
  }

  private fun handleShareIntent(intent: Intent?) {
    if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
      val shared = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()
      if (!shared.isNullOrBlank()) {
        pendingSharedLink = shared
      }
    }
  }
}
