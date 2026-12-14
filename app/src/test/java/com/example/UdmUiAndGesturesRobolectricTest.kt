package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.DownloadEntity
import com.example.data.TransferKind
import com.example.data.TransferStatus
import com.example.engine.DetectedMediaItem
import com.example.ui.MainScreen
import com.example.ui.browser.BrowserScreen
import com.example.ui.browser.ContextTargetType
import com.example.ui.browser.DetectedMediaDownloadsDialog
import com.example.ui.browser.LeftTabDrawerOverlay
import com.example.ui.browser.WebViewContextMenuDialog
import com.example.ui.browser.WebViewContextTarget
import com.example.ui.settings.BrowserUserScriptsSubScreen
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.UdmTheme
import com.example.ui.transfers.RemoveTransferConfirmDialog
import com.example.ui.transfers.TransfersScreen
import com.example.viewmodel.BrowserTabState
import com.example.viewmodel.MainTab
import com.example.viewmodel.UdmViewModel
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import com.example.ui.settings.buildBatteryUsageSettingsIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UdmUiAndGesturesRobolectricTest {

  @get:Rule val composeRule = createComposeRule()

  @Test
  fun detectedFilesModal_filtersCategoriesTogglesSmallFilesDismissesAndRescans() {
    val dismissedUrls = mutableListOf<String>()
    val cleared = AtomicBoolean(false)
    val rescanned = AtomicInteger(0)

    val items =
      listOf(
        DetectedMediaItem(
          url = "https://cdn.example.com/big_video.mp4",
          title = "big_video.mp4",
          mimeType = "video/mp4",
          extension = "mp4",
          sizeBytes = 12_000_000L,
          qualityHint = "1080p"
        ),
        DetectedMediaItem(
          url = "https://cdn.example.com/tiny_clip.mp4",
          title = "tiny_clip.mp4",
          mimeType = "video/mp4",
          extension = "mp4",
          sizeBytes = 120_000L,
          qualityHint = "360p"
        ),
        DetectedMediaItem(
          url = "https://cdn.example.com/photo.jpg",
          title = "photo.jpg",
          mimeType = "image/jpeg",
          extension = "jpg",
          sizeBytes = 250_000L,
          isImage = true
        ),
        DetectedMediaItem(
          url = "https://cdn.example.com/song.mp3",
          title = "song.mp3",
          mimeType = "audio/mpeg",
          extension = "mp3",
          sizeBytes = 4_000_000L,
          isAudio = true
        )
      )

    composeRule.setContent {
      UdmTheme {
        val mutableItems = remember { mutableStateListOf(*items.toTypedArray()) }
        var hideSmall by remember { mutableStateOf(true) }
        DetectedMediaDownloadsDialog(
          mediaItems = mutableItems.toList(),
          defaultFilesFilter = "Video",
          hideSmallFiles = hideSmall,
          isScanning = false,
          canScan = true,
          onToggleHideSmallFiles = { hideSmall = it },
          onDismissItem = { m ->
            dismissedUrls.add(m.url)
            mutableItems.removeAll { it.url == m.url }
          },
          onClearAll = {
            cleared.set(true)
            mutableItems.clear()
          },
          onRescan = { rescanned.incrementAndGet() },
          onDismiss = {},
          onDownloadMedia = {}
        )
      }
    }
    composeRule.waitForIdle()

    // Default Video filter + Hide small files ON -> only big_video.mp4 shown
    composeRule.onNodeWithText("big_video.mp4").assertIsDisplayed()
    assertEquals(1, composeRule.onAllNodesWithTag("detected_media_popup_item").fetchSemanticsNodes().size)

    // Turn off Hide small files -> tiny_clip.mp4 also shows under Video
    composeRule.onNodeWithTag("files_hide_small_toggle").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithText("tiny_clip.mp4").assertIsDisplayed()
    assertEquals(2, composeRule.onAllNodesWithTag("detected_media_popup_item").fetchSemanticsNodes().size)

    // Switch to Image and Audio filters
    composeRule.onNodeWithTag("files_filter_image").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithText("photo.jpg").assertIsDisplayed()

    composeRule.onNodeWithTag("files_filter_audio").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithText("song.mp3").assertIsDisplayed()

    // Switch back to All and dismiss first item via X
    composeRule.onNodeWithTag("files_filter_all").performClick()
    composeRule.waitForIdle()
    assertTrue(composeRule.onAllNodesWithTag("detected_media_popup_item").fetchSemanticsNodes().size >= 2)
    composeRule.onNodeWithText("big_video.mp4").assertIsDisplayed()
    composeRule.onNodeWithTag("detected_media_dismiss_0").performClick()
    composeRule.waitForIdle()
    assertEquals(1, dismissedUrls.size)

    // Scan again and Clear
    composeRule.onNodeWithTag("files_scan_again_button").assertIsDisplayed().performClick()
    composeRule.onNodeWithTag("files_clear_button").performClick()
    composeRule.waitForIdle()
    assertEquals(1, rescanned.get())
    assertTrue(cleared.get())
    composeRule.onNodeWithText("No files detected yet").assertIsDisplayed()
  }

  @Test
  fun webViewContextMenuDialog_handlesLinkImageAndStandaloneImageTargets() {
    val downloaded = AtomicReference<String?>(null)
    val openedNewTab = AtomicReference<String?>(null)
    var currentTarget by
      mutableStateOf(
        WebViewContextTarget(
          type = ContextTargetType.LINK_IMAGE,
          linkUrl = "https://example.com/article",
          mediaUrl = "https://cdn.example.com/poster.jpg"
        )
      )

    composeRule.setContent {
      UdmTheme {
        WebViewContextMenuDialog(
          target = currentTarget,
          onDismiss = {},
          onOpenNewTab = { openedNewTab.set(it) },
          onOpenBackgroundTab = {},
          onCopyLink = {},
          onDownloadUrl = { u, _ -> downloaded.set(u) },
          onShareLink = {}
        )
      }
    }
    composeRule.waitForIdle()

    // LINK_IMAGE exposes both link actions and "Download image"
    composeRule.onNodeWithTag("ctx_open_new_tab").assertIsDisplayed()
    composeRule.onNodeWithTag("ctx_download_link").assertIsDisplayed()
    composeRule.onNodeWithTag("ctx_download_image").performClick()
    composeRule.waitForIdle()
    assertEquals("https://cdn.example.com/poster.jpg", downloaded.get())

    // Switch to standalone IMAGE target
    currentTarget =
      WebViewContextTarget(
        type = ContextTargetType.IMAGE,
        mediaUrl = "https://cdn.example.com/photo.png"
      )
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("ctx_open_new_tab").performClick()
    composeRule.waitForIdle()
    assertEquals("https://cdn.example.com/photo.png", openedNewTab.get())
  }

  @Test
  fun transfersSwipeDoesNotRemoveAndThreeDotRequiresConfirmation() = runBlocking {
    val app = ApplicationProvider.getApplicationContext<UdmApplication>()
    val item =
      DownloadEntity(
        id = "t_safe_1",
        title = "sample-archive.zip",
        url = "https://example.com/sample-archive.zip",
        filePath = "",
        kind = TransferKind.DIRECT,
        status = TransferStatus.PAUSED,
        totalBytes = 10_000L,
        downloadedBytes = 2_500L
      )
    app.database.downloadDao().upsert(item)
    val vm = UdmViewModel(app)

    composeRule.setContent {
      UdmTheme {
        TransfersScreen(viewModel = vm, onNavigateTab = {})
      }
    }
    composeRule.waitUntil(timeoutMillis = 4_000L) {
      composeRule.onAllNodesWithTag("transfer_item_t_safe_1").fetchSemanticsNodes().isNotEmpty()
    }
    composeRule.waitForIdle()

    // Right-to-left swipe must NOT delete or open confirm dialog
    composeRule.onNodeWithTag("transfer_item_t_safe_1").performTouchInput { swipeLeft() }
    composeRule.waitForIdle()
    assertTrue(app.database.downloadDao().getById("t_safe_1") != null)
    assertEquals(0, composeRule.onAllNodesWithTag("remove_transfer_dialog").fetchSemanticsNodes().size)

    // 3-dot -> Remove opens confirmation dialog; cancel keeps item
    composeRule.onNodeWithTag("transfer_more_button_t_safe_1").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("transfer_menu_remove_t_safe_1").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("remove_transfer_dialog").assertIsDisplayed()

    composeRule.onNodeWithTag("remove_transfer_cancel_button").performClick()
    composeRule.waitForIdle()
    assertTrue(app.database.downloadDao().getById("t_safe_1") != null)

    // 3-dot -> Remove -> Confirm actually removes item
    composeRule.onNodeWithTag("transfer_more_button_t_safe_1").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("transfer_menu_remove_t_safe_1").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("remove_transfer_confirm_button").performClick()
    composeRule.waitForIdle()

    withTimeout(3_000L) {
      while (app.database.downloadDao().getById("t_safe_1") != null) delay(20)
    }
    assertTrue(app.database.downloadDao().getById("t_safe_1") == null)
  }

  @Test
  fun removeTransferConfirmDialog_togglesDeleteCheckboxState() {
    val confirmedDeleteFlag = AtomicBoolean(false)
    val item =
      DownloadEntity(
        id = "dlg_1",
        title = "clip.mp4",
        url = "https://example.com/clip.mp4",
        filePath = "/tmp/clip.mp4",
        status = TransferStatus.FINISHED
      )

    composeRule.setContent {
      UdmTheme {
        RemoveTransferConfirmDialog(
          item = item,
          initialDeleteFile = false,
          onDismiss = {},
          onConfirm = { del -> confirmedDeleteFlag.set(del) }
        )
      }
    }
    composeRule.waitForIdle()

    composeRule.onNodeWithTag("remove_transfer_delete_checkbox").performClick()
    composeRule.onNodeWithTag("remove_transfer_confirm_button").performClick()
    composeRule.waitForIdle()
    assertTrue(confirmedDeleteFlag.get())
  }

  @Test
  fun rightEdgeTabDrawer_rendersTabsAndSelectsTab() {
    val selectedId = AtomicReference<String?>(null)
    val tabs =
      listOf(
        BrowserTabState(id = "tab_a", title = "Example Home", url = "https://example.com"),
        BrowserTabState(id = "tab_b", title = "Media Stream", url = "https://media.example.org")
      )

    composeRule.setContent {
      UdmTheme {
        LeftTabDrawerOverlay(
          drawerFraction = 1f,
          tabs = tabs,
          activeTabId = "tab_a",
          isReordering = false,
          onSetReordering = {},
          onDragDelta = {},
          onDragRelease = {},
          onDismiss = {},
          onSelectTab = { selectedId.set(it) },
          onCloseTab = {},
          onNewTab = {},
          onCloseOtherTabs = {},
          onCloseAllTabs = {},
          onReorder = { _, _ -> }
        )
      }
    }
    composeRule.waitForIdle()

    composeRule.onNodeWithTag("browser_left_tab_drawer").assertIsDisplayed()
    composeRule.onNodeWithText("Tabs (2)").assertIsDisplayed()
    composeRule.onNodeWithText("Media Stream").performClick()
    composeRule.waitForIdle()
    assertEquals("tab_b", selectedId.get())
  }

  @Test
  fun leftTabDrawer_anchoredOnLeft_dismissesOnScrimTapAndSwipeLeft() {
    val dismissCount = AtomicInteger(0)
    val tabs =
      listOf(
        BrowserTabState(id = "tab_1", title = "Home", url = "https://example.com"),
        BrowserTabState(id = "tab_2", title = "Videos", url = "https://video.example.com")
      )

    composeRule.setContent {
      UdmTheme {
        LeftTabDrawerOverlay(
          drawerFractionProvider = { 1f },
          tabs = tabs,
          activeTabId = "tab_1",
          isReordering = false,
          onSetReordering = {},
          onDragDelta = {},
          onDragRelease = {},
          onDismiss = { dismissCount.incrementAndGet() },
          onSelectTab = {},
          onCloseTab = {},
          onNewTab = {},
          onCloseOtherTabs = {},
          onCloseAllTabs = {},
          onReorder = { _, _ -> }
        )
      }
    }
    composeRule.waitForIdle()

    val drawerBounds = composeRule.onNodeWithTag("browser_left_tab_drawer").fetchSemanticsNode().boundsInRoot
    assertEquals(0f, drawerBounds.left, 2f)

    composeRule.onNodeWithTag("tab_drawer_scrim").performClick()
    composeRule.waitForIdle()
    assertEquals(1, dismissCount.get())

    composeRule.onNodeWithTag("browser_left_tab_drawer").performTouchInput { swipeLeft() }
    composeRule.waitForIdle()
    assertTrue(dismissCount.get() >= 2)
  }

  @Test
  fun settingsScreen_scrollsThroughLazyRowsSmoothly() {
    val app = ApplicationProvider.getApplicationContext<UdmApplication>()
    val vm = UdmViewModel(app)

    composeRule.setContent {
      UdmTheme {
        SettingsScreen(viewModel = vm)
      }
    }
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("settings_list").assertIsDisplayed()
    composeRule.onNodeWithTag("settings_list").performScrollToNode(
      androidx.compose.ui.test.hasText("Power")
    )
    composeRule.onNodeWithText("Power").assertIsDisplayed()
  }

  @Test
  fun browserUserScriptsSubScreen_validatesAndPersistsApprovedScripts() = runBlocking {
    val app = ApplicationProvider.getApplicationContext<UdmApplication>()
    val vm = UdmViewModel(app)

    composeRule.setContent {
      UdmTheme {
        BrowserUserScriptsSubScreen(viewModel = vm, onBack = {})
      }
    }
    composeRule.waitForIdle()

    composeRule.onNodeWithTag("add_user_script_button").performClick()
    composeRule.waitForIdle()

    // Try invalid domain pattern first
    composeRule.onNodeWithTag("user_script_name_input").performTextInput("TestScript")
    composeRule.onNodeWithTag("user_script_pattern_input").performTextInput("invalid_domain")
    composeRule.onNodeWithTag("user_script_code_input").performTextInput("console.log(1);")
    composeRule.onNodeWithTag("user_script_save_button").performClick()
    composeRule.waitForIdle()
    assertFalse(app.database.userScriptDao().getEnabledApproved().any { it.name == "TestScript" })

    // Append valid suffix so host becomes invalid_domain.example.org/* and save
    composeRule.onNodeWithTag("user_script_pattern_input").performTextInput(".example.org/*")
    composeRule.onNodeWithTag("user_script_save_button").performClick()
    composeRule.waitForIdle()

    withTimeout(3_000L) {
      while (app.database.userScriptDao().getEnabledApproved().none { it.name == "TestScript" }) {
        delay(20)
      }
    }
    assertTrue(app.database.userScriptDao().getEnabledApproved().any { it.name == "TestScript" })
  }

  @Test
  fun settingsScreen_allowBackgroundHidesWhenBatteryOptimizationIsDisabledAndBuildsDirectIntent() {
    val app = ApplicationProvider.getApplicationContext<UdmApplication>()
    val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
    val shadowPm = Shadows.shadowOf(pm)
    shadowPm.setIgnoringBatteryOptimizations(app.packageName, false)

    val intent = buildBatteryUsageSettingsIntent(app)
    assertTrue(
      intent.action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS ||
        intent.action == Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS
    )

    val vm = UdmViewModel(app)
    vm.refreshSystemWarnings()
    assertTrue(vm.isBatteryOptimized.value)

    composeRule.setContent {
      UdmTheme {
        SettingsScreen(viewModel = vm)
      }
    }
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("settings_allow_background_button").assertIsDisplayed()

    // Simulate user enabling Unrestricted / Allow background usage in Android Settings
    shadowPm.setIgnoringBatteryOptimizations(app.packageName, true)
    vm.refreshSystemWarnings()
    composeRule.waitForIdle()

    assertFalse(vm.isBatteryOptimized.value)
    assertEquals(
      0,
      composeRule.onAllNodesWithTag("settings_allow_background_button").fetchSemanticsNodes().size
    )
  }

  @Test
  fun viewModel_defaultFoldersTargetPublicDownloadsUdmAndAllSixCategories() {
    val app = ApplicationProvider.getApplicationContext<UdmApplication>()
    val vm = UdmViewModel(app)

    assertTrue(vm.settings.value.sortByTypeSubfolders)
    assertEquals("Download/UDM", vm.settings.value.storageDisplayPath)

    val videoPath = vm.getDefaultDownloadFolderPath("clip.mp4", "video/mp4")
    val imgPath = vm.getDefaultDownloadFolderPath("photo.png", "image/png")
    val compPath = vm.getDefaultDownloadFolderPath("archive.7z", "application/x-7z-compressed")
    val docPath = vm.getDefaultDownloadFolderPath("guide.pdf", "application/pdf")
    val audioPath = vm.getDefaultDownloadFolderPath("song.m4a", "audio/mp4")
    val otherPath = vm.getDefaultDownloadFolderPath("data.bin", "application/octet-stream")

    assertTrue(videoPath.endsWith("/UDM/Video"))
    assertTrue(imgPath.endsWith("/UDM/Images"))
    assertTrue(compPath.endsWith("/UDM/Compressed"))
    assertTrue(docPath.endsWith("/UDM/Documents"))
    assertTrue(audioPath.endsWith("/UDM/Audio"))
    assertTrue(otherPath.endsWith("/UDM/Other"))

    val presets = vm.getSaveFolderPresets()
    assertTrue(presets.any { it.endsWith("/UDM/Video") })
    assertTrue(presets.any { it.endsWith("/UDM/Audio") })
    assertTrue(presets.any { it.endsWith("/UDM/Images") })
    assertTrue(presets.any { it.endsWith("/UDM/Compressed") })
    assertTrue(presets.any { it.endsWith("/UDM/Documents") })
    assertTrue(presets.any { it.endsWith("/UDM/Other") })
  }

  @Test
  fun browserScreen_shortLeftToRightEdgeSwipeOpensDrawerFullyAndShortSwipeLeftCloses() {
    val app = ApplicationProvider.getApplicationContext<UdmApplication>()
    val vm = UdmViewModel(app)

    composeRule.setContent {
      UdmTheme {
        BrowserScreen(viewModel = vm, onNavigateTab = {}, onExitApp = {})
      }
    }
    composeRule.waitForIdle()

    // A short ~22dp left-to-right swipe from the left edge must open the tab drawer completely
    composeRule.onNodeWithTag("browser_left_edge_tab_strip").performTouchInput {
      swipeRight(startX = left + 4f, endX = left + 65f, durationMillis = 70)
    }
    composeRule.waitForIdle()

    composeRule.onNodeWithTag("browser_left_tab_drawer").assertIsDisplayed()
    val openBounds = composeRule.onNodeWithTag("browser_left_tab_drawer").fetchSemanticsNode().boundsInRoot
    assertEquals(0f, openBounds.left, 2f)

    // A short right-to-left swipe on the open drawer must close it completely
    composeRule.onNodeWithTag("browser_left_tab_drawer").performTouchInput {
      swipeLeft(startX = right - 24f, endX = right - 100f, durationMillis = 70)
    }
    composeRule.waitForIdle()

    assertEquals(
      0,
      composeRule.onAllNodesWithTag("browser_left_tab_drawer").fetchSemanticsNodes().size
    )
  }

  @Test
  fun browserScreen_rightMenuOpensAndScrollsToBottomOptions() {
    val app = ApplicationProvider.getApplicationContext<UdmApplication>()
    val vm = UdmViewModel(app)

    composeRule.setContent {
      UdmTheme {
        BrowserScreen(viewModel = vm, onNavigateTab = {}, onExitApp = {})
      }
    }
    composeRule.waitForIdle()

    composeRule.onNodeWithTag("browser_right_menu_button").performClick()
    composeRule.waitForIdle()

    composeRule.onNodeWithTag("browser_right_menu").assertIsDisplayed()
    composeRule.onNodeWithTag("browser_right_menu_list").performScrollToNode(
      androidx.compose.ui.test.hasText("Exit Browser/App")
    )
    composeRule.onNodeWithText("Exit Browser/App").assertIsDisplayed()
  }

  @Test
  fun settingsSubScreens_scrollThroughOptimizedSectionsAndPreserveOuterScrollPosition() {
    val app = ApplicationProvider.getApplicationContext<UdmApplication>()
    val vm = UdmViewModel(app)

    composeRule.setContent {
      UdmTheme {
        SettingsScreen(viewModel = vm)
      }
    }
    composeRule.waitForIdle()

    // Scroll down outer Settings, open Video sites, scroll to bottom item, then navigate Back
    composeRule.onNodeWithTag("settings_row_VIDEO_SITES").performScrollTo().performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("settings_sub_scroll").assertIsDisplayed()
    composeRule.onNodeWithText("Video site helper").performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithTag("settings_sub_back").performClick()
    composeRule.waitForIdle()

    // Outer Settings must retain scroll position where Video sites row is visible
    composeRule.onNodeWithTag("settings_row_VIDEO_SITES").assertIsDisplayed()

    // Open Appearance and scroll to bottom sections
    composeRule.onNodeWithTag("settings_row_APPEARANCE").performScrollTo().performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("settings_sub_scroll").assertIsDisplayed()
    composeRule.onNodeWithText("App icon").performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithTag("settings_sub_back").performClick()
    composeRule.waitForIdle()

    // Open Search sources and scroll to bottom indexer card
    composeRule.onNodeWithTag("settings_row_SEARCH_SOURCES").performScrollTo().performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("settings_sub_scroll").assertIsDisplayed()
    composeRule.onNodeWithText("Connect Jackett or Prowlarr").performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithTag("settings_sub_back").performClick()
    composeRule.waitForIdle()

    // Open Browser -> Ads and pop-ups -> Filter lists and scroll to Update now
    composeRule.onNodeWithTag("settings_row_BROWSER").performScrollTo().performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Ads and pop-ups").performScrollTo().performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Filter lists").performScrollTo().performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Update now").performScrollTo().assertIsDisplayed()
  }

  @Test
  fun detectedFilesModal_sortsLargestSizeFirstThenQualityAndRespectsCustomMinSize() {
    val items =
      listOf(
        DetectedMediaItem(
          url = "https://cdn.example.com/tiny_sub1mb.mp4",
          title = "tiny_sub1mb.mp4",
          mimeType = "video/mp4",
          extension = "mp4",
          sizeBytes = 600_000L, // < 1 MB -> hidden by default
          qualityHint = "1080p"
        ),
        DetectedMediaItem(
          url = "https://cdn.example.com/small_2mb.mp4",
          title = "small_2mb.mp4",
          mimeType = "video/mp4",
          extension = "mp4",
          sizeBytes = 2_200_000L,
          qualityHint = "1080p"
        ),
        DetectedMediaItem(
          url = "https://cdn.example.com/medium_12mb.mp4",
          title = "medium_12mb.mp4",
          mimeType = "video/mp4",
          extension = "mp4",
          sizeBytes = 12_000_000L,
          qualityHint = "720p"
        ),
        DetectedMediaItem(
          url = "https://cdn.example.com/biggest_50mb.mp4",
          title = "biggest_50mb.mp4",
          mimeType = "video/mp4",
          extension = "mp4",
          sizeBytes = 50_000_000L,
          qualityHint = "480p"
        ),
        DetectedMediaItem(
          url = "https://cdn.example.com/stream_720p.m3u8",
          title = "stream_720p.m3u8",
          mimeType = "application/x-mpegURL",
          extension = "m3u8",
          sizeBytes = -1L,
          qualityHint = "720p",
          isStream = true
        ),
        DetectedMediaItem(
          url = "https://cdn.example.com/stream_1080p.m3u8",
          title = "stream_1080p.m3u8",
          mimeType = "application/x-mpegURL",
          extension = "m3u8",
          sizeBytes = -1L,
          qualityHint = "1080p",
          isStream = true
        )
      )

    var minKb by mutableStateOf(1024)
    composeRule.setContent {
      UdmTheme {
        DetectedMediaDownloadsDialog(
          mediaItems = items,
          defaultFilesFilter = "Video",
          hideSmallFiles = true,
          minDetectedMediaSizeKb = minKb,
          isScanning = false,
          canScan = true,
          onRescan = {},
          onDismiss = {},
          onDownloadMedia = {}
        )
      }
    }
    composeRule.waitForIdle()

    // Under 1 MB default: tiny_sub1mb.mp4 is hidden; 5 visible items sorted largest size first, then quality
    composeRule.onNodeWithText("5 found on this page").assertIsDisplayed()
    assertEquals(0, composeRule.onAllNodes(hasText("tiny_sub1mb.mp4")).fetchSemanticsNodes().size)

    fun topOf(label: String): Float = composeRule.onNodeWithText(label).fetchSemanticsNode().boundsInRoot.top
    assertTrue(topOf("biggest_50mb.mp4") < topOf("medium_12mb.mp4"))
    assertTrue(topOf("medium_12mb.mp4") < topOf("small_2mb.mp4"))
    composeRule.onNodeWithText("stream_720p.m3u8", useUnmergedTree = true).performScrollTo()
    composeRule.waitForIdle()
    assertTrue(topOf("stream_1080p.m3u8") < topOf("stream_720p.m3u8"))

    // Customize threshold to 5 MB -> small_2mb.mp4 (2.2 MB) is also hidden
    minKb = 5120
    composeRule.waitForIdle()
    composeRule.onNodeWithText("4 found on this page").assertIsDisplayed()
    assertEquals(0, composeRule.onAllNodes(hasText("small_2mb.mp4")).fetchSemanticsNodes().size)
  }

  @Test
  fun browserRightMenu_placesCloudflareDnsDirectlyBelowHistoryAndTogglesState() {
    val app = ApplicationProvider.getApplicationContext<UdmApplication>()
    val vm = UdmViewModel(app)

    composeRule.setContent {
      UdmTheme {
        BrowserScreen(viewModel = vm, onNavigateTab = {}, onExitApp = {})
      }
    }
    composeRule.waitForIdle()

    composeRule.onNodeWithTag("browser_right_menu_button").performClick()
    composeRule.waitForIdle()

    composeRule.onNodeWithTag("browser_menu_cloudflare_dns").assertIsDisplayed()
    val historyBounds = composeRule.onNodeWithText("History").fetchSemanticsNode().boundsInRoot
    val dnsBounds = composeRule.onNodeWithTag("browser_menu_cloudflare_dns").fetchSemanticsNode().boundsInRoot
    val passwordBounds = composeRule.onNodeWithText("Password Manager").fetchSemanticsNode().boundsInRoot

    assertTrue(historyBounds.bottom <= dnsBounds.top + 2f)
    assertTrue(dnsBounds.bottom <= passwordBounds.top + 2f)

    val initialDns = vm.settings.value.cloudflareDnsEnabled
    vm.toggleCloudflareDns()
    composeRule.waitUntil(timeoutMillis = 3000) {
      vm.settings.value.cloudflareDnsEnabled == !initialDns
    }
    assertEquals(!initialDns, vm.settings.value.cloudflareDnsEnabled)

    // Restore toggle state cleanly after test
    if (vm.settings.value.cloudflareDnsEnabled != initialDns) {
      vm.toggleCloudflareDns()
      composeRule.waitUntil(timeoutMillis = 3000) {
        vm.settings.value.cloudflareDnsEnabled == initialDns
      }
    }
  }

  @Test
  fun settingsBrowserMore_customizesMinimumDetectedMediaSize() {
    val app = ApplicationProvider.getApplicationContext<UdmApplication>()
    val vm = UdmViewModel(app)

    composeRule.setContent {
      UdmTheme {
        SettingsScreen(viewModel = vm)
      }
    }
    composeRule.waitForIdle()

    composeRule.onNodeWithTag("settings_row_BROWSER").performScrollTo().performClick()
    composeRule.waitForIdle()
    composeRule.onAllNodesWithText("More")[1].performScrollTo().performClick()
    composeRule.waitForIdle()

    composeRule.onNodeWithTag("min_size_preset_5120").performScrollTo().performClick()
    composeRule.waitUntil(timeoutMillis = 3000) {
      vm.settings.value.minDetectedMediaSizeKb == 5120
    }
    assertEquals(5120, vm.settings.value.minDetectedMediaSizeKb)
    assertTrue(vm.settings.value.hideSmallDetectedFiles)

    composeRule.onNodeWithTag("min_size_custom_button").performScrollTo().performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("custom_min_size_input").performTextReplacement("15")
    composeRule.onNodeWithTag("custom_min_size_save").performClick()
    composeRule.waitUntil(timeoutMillis = 3000) {
      vm.settings.value.minDetectedMediaSizeKb == 15 * 1024
    }
    assertEquals(15 * 1024, vm.settings.value.minDetectedMediaSizeKb)
  }

  @Test
  fun addressBar_firstTapFocusesWithCollapsedCursorAtEnd() {
    val app = ApplicationProvider.getApplicationContext<UdmApplication>()
    val vm = UdmViewModel(app)
    vm.newBrowserTab(url = "https://example.com/watch?v=123")

    composeRule.setContent {
      UdmTheme {
        BrowserScreen(viewModel = vm, onNavigateTab = {}, onExitApp = {})
      }
    }
    composeRule.waitForIdle()

    // First tap on the address input must focus it and keep selection collapsed so cursor renders immediately
    composeRule.onNodeWithTag("browser_address_input").performClick()
    composeRule.mainClock.advanceTimeBy(250)
    composeRule.waitForIdle()

    val node = composeRule.onNodeWithTag("browser_address_input").fetchSemanticsNode()
    assertTrue("Address bar must be focused on first tap", node.config[SemanticsProperties.Focused])
    val selRange = node.config[SemanticsProperties.TextSelectionRange]
    assertTrue("Selection must stay collapsed so cursor is visible on first tap, was $selRange", selRange.collapsed)
    assertEquals("https://example.com/watch?v=123", node.config[SemanticsProperties.EditableText].text)
    val clearBounds = composeRule.onNodeWithTag("browser_address_clear_button").fetchSemanticsNode().boundsInRoot
    assertTrue("Clear button should have non-zero bounds, was $clearBounds", clearBounds.width > 0f && clearBounds.height > 0f)
    composeRule.onNodeWithTag("browser_address_clear_button").assertIsDisplayed()
  }

  @Test
  fun tabDrawer_opensScrolledToActiveTabAtBottom() {
    val manyTabs =
      (1..15).map { idx ->
        BrowserTabState(
          id = "tab_$idx",
          url = "https://site$idx.example.com",
          title = "Tab $idx"
        )
      }

    composeRule.setContent {
      UdmTheme {
        Box(modifier = Modifier.height(360.dp)) {
          LeftTabDrawerOverlay(
            drawerFractionProvider = { 1f },
            tabs = manyTabs,
            activeTabId = "tab_15",
            isReordering = false,
            onSetReordering = {},
            onDragDelta = {},
            onDragRelease = {},
            onDismiss = {},
            onSelectTab = {},
            onCloseTab = {},
            onNewTab = {},
            onCloseOtherTabs = {},
            onCloseAllTabs = {},
            onReorder = { _, _ -> }
          )
        }
      }
    }
    composeRule.waitForIdle()

    // Active tab #15 at the end of a long list must automatically scroll into view when drawer opens
    composeRule.onNodeWithTag("tab_drawer_item_tab_15").assertIsDisplayed()
  }

  @Test
  fun popupPermissionCard_isCompactAndAlignedNearBottom() {
    val app = ApplicationProvider.getApplicationContext<UdmApplication>()
    val vm = UdmViewModel(app)
    vm.newBrowserTab(url = "https://video.example.com/watch")

    composeRule.setContent {
      UdmTheme {
        BrowserScreen(viewModel = vm, onNavigateTab = {}, onExitApp = {})
      }
    }
    composeRule.waitForIdle()
    composeRule.runOnIdle {
      vm.showPopupPrompt(
        vm.activeBrowserTabId.value,
        "video.example.com",
        "https://redirect.example.net"
      )
    }
    composeRule.waitForIdle()

    composeRule.onNodeWithTag("popup_permission_card").assertIsDisplayed()
    composeRule.onNodeWithTag("popup_always_allow_button").assertIsDisplayed()
    composeRule.onNodeWithTag("popup_allow_once_button").assertIsDisplayed()
    composeRule.onNodeWithTag("popup_block_button").assertIsDisplayed()

    val density = app.resources.displayMetrics.density
    val cardBounds = composeRule.onNodeWithTag("popup_permission_card").fetchSemanticsNode().boundsInRoot
    val alwaysBounds = composeRule.onNodeWithTag("popup_always_allow_button").fetchSemanticsNode().boundsInRoot
    val onceBounds = composeRule.onNodeWithTag("popup_allow_once_button").fetchSemanticsNode().boundsInRoot
    val blockBounds = composeRule.onNodeWithTag("popup_block_button").fetchSemanticsNode().boundsInRoot

    val cardHeightDp = cardBounds.height / density
    assertTrue("Popup card should be compact (<= 140dp), was ${cardHeightDp}dp", cardHeightDp <= 140f)
    assertTrue(
      "All 3 popup buttons must sit on a single compact row",
      kotlin.math.abs(alwaysBounds.top - onceBounds.top) < 12f * density &&
        kotlin.math.abs(onceBounds.top - blockBounds.top) < 12f * density
    )
  }

  @Test
  fun redirectConfirmationCard_rendersRedirectCopyWhenPromptIsRedirect() {
    val app = ApplicationProvider.getApplicationContext<UdmApplication>()
    val vm = UdmViewModel(app)
    vm.newBrowserTab(url = "https://video.example.com/watch")

    composeRule.setContent {
      UdmTheme {
        BrowserScreen(viewModel = vm, onNavigateTab = {}, onExitApp = {})
      }
    }
    composeRule.waitForIdle()
    composeRule.runOnIdle {
      vm.showPopupPrompt(
        tabId = vm.activeBrowserTabId.value,
        sourceHost = "video.example.com",
        targetUrl = "https://promo.redirect.net/landing",
        isRedirect = true
      )
    }
    composeRule.waitForIdle()

    composeRule.onNodeWithTag("popup_permission_card").assertIsDisplayed()
    composeRule.onNodeWithText("Cross-site redirect").assertIsDisplayed()
    composeRule.onNodeWithText("video.example.com").assertIsDisplayed()
    composeRule.onNodeWithTag("popup_allow_once_button").assertIsDisplayed()
  }

  @Test
  fun mainScreen_tabSwitchingPreservesStateAndIsolatesInactiveSemantics() {
    val app = ApplicationProvider.getApplicationContext<UdmApplication>()
    val vm = UdmViewModel(app)

    composeRule.setContent {
      UdmTheme {
        MainScreen(viewModel = vm, onExitApp = {})
      }
    }
    composeRule.waitForIdle()

    // Initial tab is Transfers
    assertEquals(MainTab.TRANSFERS, vm.currentTab.value)
    composeRule.onNodeWithTag("transfers_fab_add").assertIsDisplayed()

    // Switch to Search -> enter query
    composeRule.onNodeWithTag("bottom_nav_search").performClick()
    composeRule.waitForIdle()
    assertEquals(MainTab.SEARCH, vm.currentTab.value)
    composeRule.onNodeWithTag("search_query_input").assertIsDisplayed()
    composeRule.onNodeWithTag("search_query_input").performTextInput("ubuntu iso")
    composeRule.waitForIdle()
    // Transfers nodes must be semantics-isolated while Search is active
    assertEquals(0, composeRule.onAllNodesWithTag("transfers_fab_add").fetchSemanticsNodes().size)

    // Switch to Browser -> verify browser top bar and Search semantics hidden
    composeRule.onNodeWithTag("bottom_nav_browser").performClick()
    composeRule.waitForIdle()
    assertEquals(MainTab.BROWSER, vm.currentTab.value)
    composeRule.onNodeWithTag("browser_address_input").assertIsDisplayed()
    assertEquals(0, composeRule.onAllNodesWithTag("search_query_input").fetchSemanticsNodes().size)

    // Switch to Settings -> verify settings list and Browser semantics hidden
    composeRule.onNodeWithTag("bottom_nav_settings").performClick()
    composeRule.waitForIdle()
    assertEquals(MainTab.SETTINGS, vm.currentTab.value)
    composeRule.onNodeWithTag("settings_list").assertIsDisplayed()
    assertEquals(0, composeRule.onAllNodesWithTag("browser_address_input").fetchSemanticsNodes().size)

    // Switch back to Search -> query preserved and visible immediately
    composeRule.onNodeWithTag("bottom_nav_search").performClick()
    composeRule.waitForIdle()
    assertEquals(MainTab.SEARCH, vm.currentTab.value)
    composeRule.onNodeWithTag("search_query_input").assertIsDisplayed()
    assertEquals("ubuntu iso", vm.searchState.value.query)

    // Switch back to Transfers
    composeRule.onNodeWithTag("bottom_nav_transfers").performClick()
    composeRule.waitForIdle()
    assertEquals(MainTab.TRANSFERS, vm.currentTab.value)
    composeRule.onNodeWithTag("transfers_fab_add").assertIsDisplayed()
  }
}
