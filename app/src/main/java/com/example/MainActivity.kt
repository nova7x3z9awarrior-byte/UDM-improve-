package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.MainScreen
import com.example.ui.theme.UdmTheme
import com.example.viewmodel.MainTab
import com.example.viewmodel.UdmViewModel

class MainActivity : ComponentActivity() {

  private val viewModel: UdmViewModel by viewModels()

  private val notificationPermissionLauncher =
    registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    requestNotificationsIfNeeded()
    handleIncomingIntent(intent)

    setContent {
      val settings by viewModel.settings.collectAsStateWithLifecycle()
      val app = application as UdmApplication
      LaunchedEffect(Unit) {
        app.httpDownloadEngine.closeWhenDoneEvents.collect {
          finishAndRemoveTask()
        }
      }
      UdmTheme(
        themeMode = settings.themeMode,
        accentPreset = settings.accentPreset,
        fontStylePreset = settings.fontStylePreset
      ) {
        MainScreen(
          viewModel = viewModel,
          onExitApp = { finish() }
        )
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    handleIncomingIntent(intent)
  }

  override fun onResume() {
    super.onResume()
    viewModel.refreshSystemWarnings()
    viewModel.checkClipboardForLink()
    viewModel.resumeActiveBrowserWebView()
  }

  override fun onPause() {
    viewModel.pauseAllWebViews()
    super.onPause()
  }

  override fun onTrimMemory(level: Int) {
    super.onTrimMemory(level)
    viewModel.trimWebViewMemory(level)
  }

  private fun requestNotificationsIfNeeded() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      val granted =
        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
          PackageManager.PERMISSION_GRANTED
      if (!granted) {
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
      }
    }
  }

  private fun handleIncomingIntent(intent: Intent?) {
    if (intent == null) return
    when (intent.action) {
      Intent.ACTION_SEND -> {
        val shared = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()
        if (!shared.isNullOrBlank()) {
          val urlMatch = Regex("(https?://\\S+|magnet:\\?\\S+)").find(shared)?.value ?: shared
          viewModel.selectMainTab(MainTab.TRANSFERS)
          viewModel.addLinkFromInput(urlMatch)
        }
      }
      Intent.ACTION_VIEW -> {
        val data = intent.data ?: return
        val str = data.toString()
        viewModel.selectMainTab(MainTab.TRANSFERS)
        if (str.startsWith("content://")) {
          viewModel.openTorrentDocument(data)
        } else {
          viewModel.addLinkFromInput(str)
        }
      }
    }
  }
}
