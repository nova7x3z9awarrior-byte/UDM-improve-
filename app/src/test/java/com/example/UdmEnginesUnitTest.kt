package com.example

import com.example.data.FilterListDao
import com.example.data.FilterListEntity
import com.example.data.SiteRuleDao
import com.example.data.SiteRuleEntity
import com.example.data.UdmDatabase
import com.example.engine.AdBlockEngine
import com.example.engine.AdResourceType
import com.example.engine.FormatUtils
import com.example.engine.HlsDashEngine
import com.example.engine.HttpDownloadEngine
import com.example.engine.ItemDownloadOptions
import com.example.engine.MediaSniffer
import com.example.engine.NavigationAction
import com.example.engine.PublicSuffixHelper
import com.example.engine.TokenBucketRateLimiter
import com.example.engine.TorrentParser
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UdmEnginesUnitTest {

  private fun createStubAdBlockEngine(): AdBlockEngine {
    val filterDao =
      object : FilterListDao {
        override fun observeAll(): Flow<List<FilterListEntity>> = emptyFlow()
        override suspend fun getAllOnce(): List<FilterListEntity> = emptyList()
        override suspend fun upsertAll(items: List<FilterListEntity>) {}
        override suspend fun upsert(item: FilterListEntity) {}
        override suspend fun deleteCustom(id: String) {}
      }
    val siteDao =
      object : SiteRuleDao {
        override fun observeAll(): Flow<List<SiteRuleEntity>> = emptyFlow()
        override suspend fun getAllOnce(): List<SiteRuleEntity> = emptyList()
        override suspend fun getForHost(host: String): SiteRuleEntity? = null
        override suspend fun upsert(rule: SiteRuleEntity) {}
        override suspend fun deleteByHost(host: String) {}
      }
    return AdBlockEngine(OkHttpClient(), filterDao, siteDao)
  }

  @Test
  fun bencodeTorrentParser_decodesSingleFileAndInfoHash() {
    val raw =
      "d8:announce24:http://tracker.local/ann4:infod6:lengthi1024e4:name9:sample.ts12:piece lengthi16384e6:pieces20:12345678901234567890ee"
        .toByteArray(Charsets.ISO_8859_1)

    val parsed = TorrentParser.parseTorrentBytes(raw, "test.torrent")
    assertNotNull(parsed)
    assertEquals("sample.ts", parsed!!.name)
    assertEquals(1024L, parsed.totalBytes)
    assertEquals(1, parsed.files.size)
    assertEquals("http://tracker.local/ann", parsed.trackers.first())
    assertEquals(40, parsed.infoHash.length)
  }

  @Test
  fun mediaSniffer_filtersAdsAndDetectsVideoStreams() {
    val adUrl = "https://pagead2.googlesyndication.com/pagead/video.mp4"
    assertNull(MediaSniffer.classifyMediaCandidate(adUrl, "video/mp4", 1_000_000L))

    val pixelUrl = "https://tracker.example.com/pixel.gif"
    assertNull(MediaSniffer.classifyMediaCandidate(pixelUrl, "image/gif", 100L))

    val hlsUrl = "https://cdn.example.com/video/1080p/master.m3u8?token=abc"
    val detected = MediaSniffer.classifyMediaCandidate(hlsUrl, "application/x-mpegURL", -1L, "Demo Clip")
    assertNotNull(detected)
    assertTrue(detected!!.isStream)
    assertEquals("1080p", detected.qualityHint)
    assertEquals("cdn_video.mp4", detected.title)

    val hlsWithSlugUrl = "https://cdn.example.com/streams/awesome-match-highlights-2025/master.m3u8?token=abc"
    val detectedSlug = MediaSniffer.classifyMediaCandidate(hlsWithSlugUrl, "application/x-mpegURL", -1L, "Unrelated Site")
    assertNotNull(detectedSlug)
    assertEquals("Awesome Match Highlights 2025.mp4", detectedSlug!!.title)
  }

  @Test
  fun mediaSniffer_extractsCleanedTitlesStrictlyFromUrls() {
    assertTrue(MediaSniffer.isGenericOrOpaqueTitle("New Tab"))
    assertTrue(MediaSniffer.isGenericOrOpaqueTitle("master.m3u8"))
    assertTrue(MediaSniffer.isGenericOrOpaqueTitle("index_720p_v1.mp4"))
    assertTrue(MediaSniffer.isGenericOrOpaqueTitle("720p.mp4"))
    assertTrue(MediaSniffer.isGenericOrOpaqueTitle("9f8e7d6c5b4a3210.mp4"))
    assertFalse(MediaSniffer.isGenericOrOpaqueTitle("Football Highlights 2025.mp4"))

    // Ignores pageTitle / domTitle when neither media URL nor page URL has a descriptive slug
    val genericMp4 =
      MediaSniffer.classifyMediaCandidate(
        url = "https://cdn.videohost.org/files/720p.mp4",
        mimeType = "video/mp4",
        contentLength = 12_000_000L,
        pageTitle = "Best Goals Compilation | ExampleSite.com",
        referer = "https://examplesite.com/watch/123"
      )
    assertNotNull(genericMp4)
    assertEquals("examplesite_video.mp4", genericMp4!!.title)

    // Query parameter ?title=... on page URL is decoded and cleaned cleanly
    val queryTitleStream =
      MediaSniffer.classifyMediaCandidate(
        url = "https://stream.cdn.net/hls/a1b2c3d4e5f6a7b8/index.m3u8",
        mimeType = "application/x-mpegURL",
        contentLength = -1L,
        pageTitle = "Watch Movies Online",
        referer = "https://movies.example.org/player?title=my+cool+video",
        domTitle = "Inception Trailer HD"
      )
    assertNotNull(queryTitleStream)
    assertEquals("My Cool Video.mp4", queryTitleStream!!.title)

    // Explicit media filename is cleaned up (underscores/dots replaced with spaces, Title Cased)
    val explicitFile =
      MediaSniffer.classifyMediaCandidate(
        url = "https://downloads.example.org/clips/Lionel_Messi_Goals.mp4",
        mimeType = "video/mp4",
        contentLength = 8_000_000L,
        pageTitle = "Random Page Title",
        referer = "https://downloads.example.org/post"
      )
    assertNotNull(explicitFile)
    assertEquals("Lionel Messi Goals.mp4", explicitFile!!.title)

    val dottedFile =
      MediaSniffer.classifyMediaCandidate(
        url = "https://cdn.example.org/movies/the.batman.2022.mp4",
        mimeType = "video/mp4",
        contentLength = 50_000_000L
      )
    assertNotNull(dottedFile)
    assertEquals("The Batman 2022.mp4", dottedFile!!.title)

    // Opaque CDN filenames fall back cleanly to the opened page URL slug (with IDs/hashes stripped)
    assertEquals(
      "Super Hero Movie 2025",
      MediaSniffer.extractTitleFromPageUrl("https://movies.example.com/watch/123456/super-hero-movie-2025.html")
    )
    assertEquals(
      "Messi Top Goals HD",
      MediaSniffer.extractTitleFromPageUrl("https://clips.example.com/video/messi_top_goals_hd-8f9a2b1c")
    )
    assertEquals(
      "",
      MediaSniffer.extractTitleFromPageUrl("https://youtube.com/watch?v=dQw4w9WgXcQ")
    )

    val urlSlugFallback =
      MediaSniffer.classifyMediaCandidate(
        url = "https://cdn42.streamhost.net/vod/s8f2k9_hq_aac.mp4",
        mimeType = "video/mp4",
        contentLength = 25_000_000L,
        pageTitle = "Just a moment...",
        referer = "https://movies.example.com/watch/super-hero-movie-2025"
      )
    assertNotNull(urlSlugFallback)
    assertEquals("Super Hero Movie 2025.mp4", urlSlugFallback!!.title)

    val streamSlugFallback =
      MediaSniffer.classifyMediaCandidate(
        url = "https://edge9.cdn.org/hls/channel_main_v2/playlist.m3u8",
        mimeType = "application/x-mpegURL",
        contentLength = -1L,
        pageTitle = "Video Player",
        referer = "https://movies.example.com/video/194827/batman-begins-2005/"
      )
    assertNotNull(streamSlugFallback)
    assertEquals("Batman Begins 2005.mp4", streamSlugFallback!!.title)
  }

  @Test
  fun formatUtils_guessesFilenameFromContentDisposition() {
    val name =
      FormatUtils.guessFileName(
        url = "https://example.com/dl?id=42",
        contentDisposition = "attachment; filename=\"UDM_Release_1.5.zip\"",
        mimeType = "application/zip"
      )
    assertEquals("UDM_Release_1.5.zip", name)
  }

  @Test
  fun publicSuffixHelper_resolvesRegistrableDomainsAndLanHosts() {
    assertEquals("bbc.co.uk", PublicSuffixHelper.registrableDomain("cdn.media.bbc.co.uk"))
    assertEquals("alice.github.io", PublicSuffixHelper.registrableDomain("docs.alice.github.io"))
    assertTrue(PublicSuffixHelper.isSameSite("a.bbc.co.uk", "b.bbc.co.uk"))
    assertFalse(PublicSuffixHelper.isSameSite("alice.github.io", "bob.github.io"))
    assertTrue(PublicSuffixHelper.isPrivateOrLanHost("192.168.1.42"))
    assertTrue(PublicSuffixHelper.isPrivateOrLanHost("localhost"))
    assertFalse(PublicSuffixHelper.isPrivateOrLanHost("93.184.216.34"))
  }

  @Test
  fun adBlockEngine_handlesExceptionsImportantModifiersBadfilterAndRemoval() {
    val engine = createStubAdBlockEngine()
    val rules =
      """
      ||tracker.bad.test^${'$'}third-party
      @@||tracker.bad.test/allow.js^
      ||strict.bad.test^${'$'}important,script
      @@||strict.bad.test^
      ||retired.bad.test^
      ||retired.bad.test^${'$'}badfilter
      """.trimIndent()
    engine.loadRawSubscriptionForTest("custom_sub", rules)

    // Third-party tracker blocked, exception overrides normal rule
    assertTrue(
      engine.shouldBlockRequest(
        requestUrl = "https://tracker.bad.test/beacon.js",
        pageUrl = "https://example.com/article",
        globalAdBlockEnabled = true
      )
    )
    assertFalse(
      engine.shouldBlockRequest(
        requestUrl = "https://tracker.bad.test/allow.js",
        pageUrl = "https://example.com/article",
        globalAdBlockEnabled = true
      )
    )
    // $important script overrides @@ exception
    assertTrue(
      engine.shouldBlockRequest(
        requestUrl = "https://strict.bad.test/run.js",
        pageUrl = "https://example.com/article",
        globalAdBlockEnabled = true,
        resourceType = AdResourceType.SCRIPT
      )
    )
    // $badfilter neutralizes matching rule
    assertFalse(
      engine.shouldBlockRequest(
        requestUrl = "https://retired.bad.test/ok.js",
        pageUrl = "https://example.com/article",
        globalAdBlockEnabled = true
      )
    )
    // Removing subscription restores non-baseline custom domains cleanly
    engine.unloadSubscriptionForTest("custom_sub")
    assertFalse(
      engine.shouldBlockRequest(
        requestUrl = "https://strict.bad.test/run.js",
        pageUrl = "https://example.com/article",
        globalAdBlockEnabled = true,
        resourceType = AdResourceType.SCRIPT
      )
    )
  }

  @Test
  fun adBlockEngine_preventsBlankPageFromCspRemoveparamBroadRulesAndMainFrameBlocks() {
    val engine = createStubAdBlockEngine()
    val riskyRules =
      """
      |https://${'$'}csp=frame-ancestors 'none'
      *://*${'$'}removeparam=utm_source
      ||example.com^${'$'}removeparam=fbclid
      ||example.com^${'$'}redirect-rule=noopjs
      *://${'$'}permissions=interest-cohort=()
      /^https:\/\/.*$/
      ||doubleclick.net^
      example.com##body
      example.com###app
      example.com##+js(abort-on-property-read, ads)
      example.com##^script:has-text(ads)
      """.trimIndent()
    engine.loadRawSubscriptionForTest("extra_list_18", riskyRules)

    // Top-level main-frame documents must NEVER be blanked by non-blocking modifiers, broad regexes, or subresource rules
    assertFalse(
      engine.shouldBlockRequest(
        requestUrl = "https://example.com/page-2?utm_source=test",
        pageUrl = "https://example.com/page-2?utm_source=test",
        globalAdBlockEnabled = true,
        resourceType = AdResourceType.DOCUMENT,
        isMainFrame = true
      )
    )
    assertFalse(
      engine.shouldBlockRequest(
        requestUrl = "https://en.wikipedia.org/wiki/Lionel_Messi",
        pageUrl = "https://en.wikipedia.org/wiki/Lionel_Messi",
        globalAdBlockEnabled = true,
        resourceType = AdResourceType.DOCUMENT,
        isMainFrame = true
      )
    )
    // Subresources on normal pages must NOT be blocked by $csp / $removeparam / broad rules
    assertFalse(
      engine.shouldBlockRequest(
        requestUrl = "https://example.com/assets/app.js",
        pageUrl = "https://example.com/page-2",
        globalAdBlockEnabled = true,
        resourceType = AdResourceType.SCRIPT,
        isMainFrame = false
      )
    )
    // Actual ad subresource still blocked
    assertTrue(
      engine.shouldBlockRequest(
        requestUrl = "https://doubleclick.net/ad/banner.js",
        pageUrl = "https://example.com/page-2",
        globalAdBlockEnabled = true,
        resourceType = AdResourceType.SCRIPT,
        isMainFrame = false
      )
    )

    // Dangerous root selectors & uBO scriptlets/HTML filters must never enter cosmetic CSS
    val css = engine.buildCosmeticCssScript("example.com")
    assertFalse(css.contains("##body"))
    assertFalse(css.contains("#app {"))
    assertFalse(css.contains("body { display: none"))
    assertFalse(css.contains("+js("))
  }

  @Test
  fun adBlockEngine_evaluatesPopupsAndRedirectsIndependently() {
    val engine = createStubAdBlockEngine()

    // Redirect protection active even if popups are not blocked
    val redirectDecision =
      engine.evaluateNavigation(
        targetUrl = "https://click.other.test/out?aff=1&clickid=xyz",
        currentPageUrl = "https://video.example.com/watch",
        blockPopupAds = false,
        redirectProtection = true,
        globalPopupPolicy = "ALLOW",
        hasUserGesture = true,
        isRedirect = true
      )
    assertEquals(NavigationAction.BLOCK_REDIRECT, redirectDecision.action)

    // ASK policy asks user on clean new-window pop-up
    val askDecision =
      engine.evaluateNavigation(
        targetUrl = "https://partner.example.org/details",
        currentPageUrl = "https://video.example.com/watch",
        blockPopupAds = true,
        redirectProtection = true,
        globalPopupPolicy = "ASK",
        hasUserGesture = true,
        isRedirect = false,
        isNewWindowRequest = true
      )
    assertEquals(NavigationAction.ASK_POPUP, askDecision.action)

    // Trusted OAuth popup allowed even under BLOCK
    val authDecision =
      engine.evaluateNavigation(
        targetUrl = "https://accounts.google.com/o/oauth2/v2/auth",
        currentPageUrl = "https://video.example.com/watch",
        blockPopupAds = true,
        redirectProtection = true,
        globalPopupPolicy = "BLOCK",
        hasUserGesture = true,
        isRedirect = false,
        isNewWindowRequest = true
      )
    assertEquals(NavigationAction.ALLOW, authDecision.action)
  }

  @Test
  fun adBlockEngine_allowsUserTappedSameSiteNewWindowWhileBlockingAdAndCrossSitePopups() {
    val engine = createStubAdBlockEngine()

    // User taps a video thumbnail/card link on the same site that targets a new tab (_blank / window.open)
    val sameSiteAsk =
      engine.evaluateNavigation(
        targetUrl = "https://cdn.video.example.com/watch/episode-12",
        currentPageUrl = "https://video.example.com/category/latest",
        blockPopupAds = true,
        redirectProtection = true,
        globalPopupPolicy = "ASK",
        hasUserGesture = true,
        isRedirect = false,
        isNewWindowRequest = true
      )
    assertEquals(NavigationAction.ALLOW, sameSiteAsk.action)

    val sameSiteBlock =
      engine.evaluateNavigation(
        targetUrl = "https://video.example.com/watch/episode-12",
        currentPageUrl = "https://video.example.com/category/latest",
        blockPopupAds = true,
        redirectProtection = true,
        globalPopupPolicy = "BLOCK",
        hasUserGesture = true,
        isRedirect = false,
        isNewWindowRequest = true
      )
    assertEquals(NavigationAction.ALLOW, sameSiteBlock.action)

    // Cross-site new window under BLOCK must remain blocked
    val crossSiteBlock =
      engine.evaluateNavigation(
        targetUrl = "https://external.site.org/landing",
        currentPageUrl = "https://video.example.com/watch",
        blockPopupAds = true,
        redirectProtection = true,
        globalPopupPolicy = "BLOCK",
        hasUserGesture = true,
        isRedirect = false,
        isNewWindowRequest = true
      )
    assertEquals(NavigationAction.BLOCK_POPUP, crossSiteBlock.action)

    // Ad URL remains blocked even with user gesture (both as popup and cross-domain redirect)
    val adPopupOnly =
      engine.evaluateNavigation(
        targetUrl = "https://doubleclick.net/pcs/click?adurl=1",
        currentPageUrl = "https://video.example.com/watch",
        blockPopupAds = true,
        redirectProtection = false,
        globalPopupPolicy = "ASK",
        hasUserGesture = true,
        isRedirect = false,
        isNewWindowRequest = true
      )
    assertEquals(NavigationAction.BLOCK_POPUP, adPopupOnly.action)

    val adRedirect =
      engine.evaluateNavigation(
        targetUrl = "https://doubleclick.net/pcs/click?adurl=1",
        currentPageUrl = "https://video.example.com/watch",
        blockPopupAds = true,
        redirectProtection = true,
        globalPopupPolicy = "ASK",
        hasUserGesture = true,
        isRedirect = false,
        isNewWindowRequest = true
      )
    assertEquals(NavigationAction.BLOCK_REDIRECT, adRedirect.action)

    val shieldJs =
      engine.buildPopupShieldScript(
        pageHost = "video.example.com",
        blockPopupAds = true,
        globalPopupPolicy = "BLOCK",
        adBlockEnabled = true,
        cosmeticEnabled = true
      )
    assertTrue(shieldJs.contains("lastTrustedTapAt"))
    assertTrue(shieldJs.contains("isSameSiteUrl"))
  }

  @Test
  fun httpDownloadEngine_validatesContentRangeETagAndScheduleWindow() {
    assertTrue(HttpDownloadEngine.isValidContentRange("bytes 500-999/1000", 500L))
    assertTrue(HttpDownloadEngine.isValidContentRange("bytes 2147483648-4294967295/5000000000", 2_147_483_648L))
    assertFalse(HttpDownloadEngine.isValidContentRange("bytes 0-999/1000", 500L))
    assertTrue(HttpDownloadEngine.hasRemoteValidatorChanged("\"v1\"", "\"v2\"", "", ""))
    assertFalse(HttpDownloadEngine.hasRemoteValidatorChanged("\"v1\"", "\"v1\"", "", ""))

    // Overnight 22:00 -> 06:00 window wraparound
    assertTrue(HttpDownloadEngine.isHourInScheduleWindow(23, 22, 6))
    assertTrue(HttpDownloadEngine.isHourInScheduleWindow(3, 22, 6))
    assertFalse(HttpDownloadEngine.isHourInScheduleWindow(14, 22, 6))
  }

  @Test
  fun hlsDashEngine_parsesMapByteRangeAndDashDrm() {
    val engine = HlsDashEngine(OkHttpClient())
    val m3u8 =
      """
      #EXTM3U
      #EXT-X-MEDIA-SEQUENCE:10
      #EXT-X-MAP:URI="init.mp4",BYTERANGE="512@0"
      #EXTINF:4.0,
      #EXT-X-BYTERANGE:1000@512
      video.mp4
      #EXTINF:4.0,
      #EXT-X-BYTERANGE:1500
      video.mp4
      """.trimIndent()
    val segs = engine.parseHlsSegmentsFromText("https://cdn.example.com/stream/list.m3u8", m3u8)
    assertEquals(2, segs.size)
    assertEquals("https://cdn.example.com/stream/init.mp4", segs[0].initSegmentUrl)
    assertEquals(512L, segs[0].byteRangeStart)
    assertEquals(1512L, segs[1].byteRangeStart)
    assertEquals(1500L, segs[1].byteRangeLength)

    val drmMpd =
      """
      <MPD mediaPresentationDuration="PT10S">
        <Period>
          <AdaptationSet mimeType="video/mp4">
            <ContentProtection schemeIdUri="urn:uuid:edef8ba9-79d6-4ace-a3c8-27dcd51d21ed"/>
            <Representation id="1" bandwidth="1200000" width="1280" height="720">
              <SegmentTemplate media="seg-${'$'}Number${'$'}.m4s" initialization="init.m4s" duration="5" timescale="1" startNumber="1"/>
            </Representation>
          </AdaptationSet>
        </Period>
      </MPD>
      """.trimIndent()
    val reps = engine.parseDashRepresentations("https://cdn.example.com/dash/manifest.mpd", drmMpd)
    assertEquals(1, reps.size)
    assertTrue(reps.first().isDrmProtected)
    assertEquals(2, reps.first().segmentUrls.size)
  }

  @Test
  fun udmDatabase_hasExplicitVersion1To2Migration() {
    assertEquals(1, UdmDatabase.MIGRATION_1_2.startVersion)
    assertEquals(2, UdmDatabase.MIGRATION_1_2.endVersion)
  }

  @Test
  fun adBlockEngine_supportsAdvancedCosmeticStyleAndProceduralRules() {
    val engine = createStubAdBlockEngine()
    val rules =
      """
      ##.global-promo-slot
      #@#.global-promo-slot
      ~safe.example.com##.excluded-on-safe
      example.com##.custom-banner
      example.com#$#.nag-overlay { visibility: hidden !important; height: 0 !important; }
      example.com##.hint-card:style(min-height: 0 !important; opacity: 0 !important;)
      example.com##.promo-label:has-text(/sponsored pick/i):upward(.card-wrapper)
      example.com##.toast-ad:remove()
      """.trimIndent()
    engine.loadRawSubscriptionForTest("adv_cosmetic", rules)

    val exampleCss = engine.buildCosmeticCssScript("sub.example.com")
    assertFalse("Generic #@#.global-promo-slot exception should suppress .global-promo-slot", exampleCss.contains(".global-promo-slot"))
    assertTrue("Domain cosmetic selector should be included", exampleCss.contains(".custom-banner"))
    assertTrue("Excluded domain selector ~safe.example.com should apply on example.com", exampleCss.contains(".excluded-on-safe"))
    assertTrue("AdGuard #${'$'}# rule should be emitted", exampleCss.contains(".nag-overlay"))
    assertTrue(":style(...) rule should be emitted", exampleCss.contains(".hint-card"))
    assertTrue("Collapse properties must zero reserved height", exampleCss.contains("height: 0 !important"))

    val safeCss = engine.buildCosmeticCssScript("safe.example.com")
    assertFalse("Excluded domain ~safe.example.com should not hide .excluded-on-safe on safe.example.com", safeCss.contains(".excluded-on-safe"))

    val shieldJs =
      engine.buildPopupShieldScript(
        pageHost = "example.com",
        blockPopupAds = false,
        globalPopupPolicy = "ALLOW",
        adBlockEnabled = true,
        cosmeticEnabled = true
      )
    assertTrue("Layout-collapse shield must still generate when popup policy is ALLOW", shieldJs.isNotBlank())
    assertTrue("Procedural :has-text/:upward rule should be serialized", shieldJs.contains("sponsored pick"))
    assertTrue("Procedural :remove() rule should be serialized", shieldJs.contains(".toast-ad"))
    assertTrue("DOM shield must include MutationObserver & parent collapsing", shieldJs.contains("collapseParentChain") && shieldJs.contains("MutationObserver"))
    assertTrue("DOM shield must expose __udmNotifyBlockedUrl", shieldJs.contains("__udmNotifyBlockedUrl"))
    assertTrue("DOM shield must protect video players and auth/payment forms", shieldJs.contains("hasProtectedContent") && shieldJs.contains(".video-js") && shieldJs.contains("input[type=\"password\"]"))

    engine.unloadSubscriptionForTest("adv_cosmetic")
    val afterUnloadCss = engine.buildCosmeticCssScript("example.com")
    assertFalse("Unloading subscription must remove its domain rules", afterUnloadCss.contains(".custom-banner"))
    assertFalse("Unloading subscription must remove its procedural rules", engine.buildPopupShieldScript("example.com", false, "ALLOW", true, true).contains("sponsored pick"))
  }

  @Test
  fun httpDownloadEngine_persistsItemOptionsAndHiddenFileName() {
    val encoded =
      HttpDownloadEngine.encodeItemOptions(
        ItemDownloadOptions(
          wifiOnly = true,
          retryEnabled = false,
          proxyAddress = "127.0.0.1:8888",
          customTreeUri = "content://com.android.externalstorage.documents/tree/primary%3ADownload"
        )
      )
    val decoded = HttpDownloadEngine.parseItemOptions(encoded)
    assertEquals(true, decoded.wifiOnly)
    assertEquals(false, decoded.retryEnabled)
    assertEquals("127.0.0.1:8888", decoded.proxyAddress)
    assertEquals("content://com.android.externalstorage.documents/tree/primary%3ADownload", decoded.customTreeUri)

    val hidden = FormatUtils.sanitizeFileName(".Blade.Runner.2049.mkv")
    assertTrue("Hidden file dot prefix must be preserved", hidden.startsWith("."))
    assertEquals(".Blade.Runner.2049.mkv", hidden)
  }

  @Test
  fun formatUtils_categorySubfolderMapsAllSixFolders() {
    assertEquals("Video", FormatUtils.categorySubfolder("movie.mkv", "video/x-matroska"))
    assertEquals("Audio", FormatUtils.categorySubfolder("track.mp3", "audio/mpeg"))
    assertEquals("Images", FormatUtils.categorySubfolder("wallpaper.webp", "image/webp"))
    assertEquals("Compressed", FormatUtils.categorySubfolder("backup.zip", "application/zip"))
    assertEquals("Documents", FormatUtils.categorySubfolder("manual.pdf", "application/pdf"))
    assertEquals("Other", FormatUtils.categorySubfolder("installer.apk", "application/vnd.android.package-archive"))
    assertEquals(
      listOf("Video", "Audio", "Images", "Compressed", "Documents", "Other"),
      FormatUtils.DEFAULT_TYPE_SUBFOLDERS
    )
  }

  @Test
  fun mediaSniffer_ignoresDomAndPageMetadataInFavorOfCleanedUrl() {
    assertTrue(MediaSniffer.isGenericOrOpaqueTitle("Related Videos"))
    assertTrue(MediaSniffer.isGenericOrOpaqueTitle("Up Next"))
    assertTrue(MediaSniffer.isGenericOrOpaqueTitle("12:34"))
    assertTrue(MediaSniffer.isGenericOrOpaqueTitle("1.2K views"))
    assertTrue(MediaSniffer.isGenericOrOpaqueTitle("Watch Free HD Videos"))
    assertTrue(MediaSniffer.isGenericOrOpaqueTitle("function() { return true; }"))

    // Even when page/DOM/JSON-LD metadata exists, cleaned URL naming wins cleanly
    val metadata = listOf(
      MediaSniffer.VideoMetadataEntry(
        mediaUrl = "https://cdn.example.com/streams/other_trailer_999/master.m3u8",
        title = "Unrelated Trailer Clip",
        isVideoSpecific = true
      ),
      MediaSniffer.VideoMetadataEntry(
        mediaUrl = "https://cdn.example.com/streams/alpha_match_2025/master.m3u8",
        title = "Completely Different DOM Title",
        isVideoSpecific = true
      )
    )
    val matched =
      MediaSniffer.classifyMediaCandidate(
        url = "https://cdn.example.com/streams/alpha_match_2025/720p.m3u8",
        mimeType = "application/x-mpegURL",
        contentLength = -1L,
        pageTitle = "Generic Website Home Page",
        referer = "https://example.com/video/champions-final-highlights",
        domTitle = "Sidebar Noise",
        isDomTitleVideoSpecific = true,
        matchedMetadata = metadata
      )
    assertNotNull(matched)
    assertEquals("Champions Final Highlights.mp4", matched!!.title)

    // Explicit filename on media URL is cleaned up and stays immune to webpage title noise
    val explicitOverGenericPage =
      MediaSniffer.resolvePreferredMediaTitle(
        url = "https://cdn.example.org/files/World_Cup_Final_1080p.mp4",
        candidateTitle = "Random Website Portal",
        pageTitle = "Random Website Portal",
        mimeType = "video/mp4",
        extension = "mp4",
        pageUrl = "https://example.org/portal",
        isCandidateVideoSpecific = true,
        matchedMetadata = metadata
      )
    assertEquals("World Cup Final 1080p.mp4", explicitOverGenericPage)
  }

  @Test
  fun adBlockEngine_blocksStreamingVastAndPrerollAdsWithoutBlockingCdnMedia() {
    val engine = createStubAdBlockEngine()
    val pageUrl = "https://stream.example.org/watch/match-1"

    // VAST/VPAID/preroll ad requests & ad-marked MP4s must be blocked
    assertTrue(
      engine.shouldBlockRequest(
        requestUrl = "https://ads.example.net/vast.xml?zoneid=42",
        pageUrl = pageUrl,
        globalAdBlockEnabled = true
      )
    )
    assertTrue(
      engine.shouldBlockRequest(
        requestUrl = "https://cdn.other.net/ads/preroll_spot.mp4",
        pageUrl = pageUrl,
        globalAdBlockEnabled = true,
        resourceType = AdResourceType.MEDIA
      )
    )
    assertTrue(
      engine.shouldBlockRequest(
        requestUrl = "https://imasdk.googleapis.com/js/sdkloader/ima3.js",
        pageUrl = pageUrl,
        globalAdBlockEnabled = true
      )
    )

    // Legitimate CDN video/HLS streams must NEVER be blocked
    assertFalse(
      engine.shouldBlockRequest(
        requestUrl = "https://cdn-media.example.net/live/stream_1080p/master.m3u8",
        pageUrl = pageUrl,
        globalAdBlockEnabled = true,
        resourceType = AdResourceType.MEDIA
      )
    )
    assertFalse(
      engine.shouldBlockRequest(
        requestUrl = "https://video-cdn.example.net/movies/episode_01_720p.mp4",
        pageUrl = pageUrl,
        globalAdBlockEnabled = true,
        resourceType = AdResourceType.MEDIA
      )
    )

    // Popup & clickjack shield should guard video overlaps and protect modern HTML5 players
    val shield =
      engine.buildPopupShieldScript(
        pageHost = "stream.example.org",
        blockPopupAds = true,
        globalPopupPolicy = "BLOCK",
        adBlockEnabled = true,
        cosmeticEnabled = true
      )
    assertTrue(shield.contains("coversVideo && z >= 5"))
    assertTrue(shield.contains(".shaka-video-container"))
    assertTrue(shield.contains(".dplayer"))
    assertTrue(shield.contains(".artplayer-app"))
  }

  @Test
  fun tokenBucketRateLimiter_allowsBurstAndThrottlesDeficitDeterministically() {
    val limiter = TokenBucketRateLimiter()
    var nowNs = 1_000_000_000L

    // At 100 KB/s, maxBurst = max(100 * 1024 * 0.25, 131_072) = 131_072 bytes.
    // On first call limit changes 0 -> 100, availableTokens starts at 0.0, so 131_072 bytes goes into deficit (~1000ms capped).
    // Refill 1.5 seconds to fill bucket up to maxBurst (131_072 bytes) after reset.
    limiter.reset()
    assertEquals(0L, limiter.reserveWaitMillis(bytes = 0, limitKbps = 100, nowNs = nowNs))
    // Initialize limitKbps = 100 with tiny 1-byte probe, then advance 2 seconds to fill burst bucket cleanly
    limiter.reserveWaitMillis(bytes = 1, limitKbps = 100, nowNs = nowNs)
    nowNs += 2_000_000_000L

    // Burst within 131_072 bytes succeeds with zero wait
    val burstWait = limiter.reserveWaitMillis(bytes = 65_536, limitKbps = 100, nowNs = nowNs)
    assertEquals(0L, burstWait)

    // Consuming more than remaining burst goes into deficit and returns bounded positive wait millis
    val deficitWait = limiter.reserveWaitMillis(bytes = 131_072, limitKbps = 100, nowNs = nowNs)
    assertTrue("Expected positive bounded throttle delay, got $deficitWait", deficitWait in 1L..1000L)

    // Unlimited (limitKbps = 0) never throttles
    assertEquals(0L, limiter.reserveWaitMillis(bytes = 262_144, limitKbps = 0, nowNs = nowNs))
  }

  @Test
  fun downloadMetadataHelper_validatesContiguousChunksAndContentRangeTotal() {
    assertTrue(HttpDownloadEngine.isValidContentRange("bytes 512-1023/2048", expectedStart = 512L, expectedTotal = 2048L))
    assertFalse(HttpDownloadEngine.isValidContentRange("bytes 512-1023/9999", expectedStart = 512L, expectedTotal = 2048L))
    assertFalse(HttpDownloadEngine.isValidContentRange("bytes 512-2048/2048", expectedStart = 512L, expectedTotal = 2048L))

    val brokenMeta = """{"chunks":[{"s":0,"e":499,"c":500},{"s":600,"e":1999,"c":600}]}"""
    val repaired =
      com.example.engine.DownloadMetadataHelper.loadOrInitChunks(brokenMeta, total = 2000L, parts = 2)
    assertEquals(2, repaired.size)
    assertEquals(0L, repaired[0].start)
    assertEquals(999L, repaired[0].end)
    assertEquals(0L, repaired[0].currentOffset)
    assertEquals(1000L, repaired[1].start)
    assertEquals(1999L, repaired[1].end)
    assertEquals(1000L, repaired[1].currentOffset)
  }

  @Test
  fun adBlockEngine_enforcesAskAndBlockRedirectPoliciesAccurately() {
    val engine = createStubAdBlockEngine()
    val askDecision =
      engine.evaluateNavigation(
        targetUrl = "https://mirror.otherhost.net/stream",
        currentPageUrl = "https://watch.example.com/movie/1",
        blockPopupAds = false,
        redirectProtection = true,
        globalPopupPolicy = "ASK",
        hasUserGesture = false,
        isRedirect = true,
        isForMainFrame = true
      )
    assertEquals(NavigationAction.ASK_REDIRECT, askDecision.action)

    val blockDecision =
      engine.evaluateNavigation(
        targetUrl = "https://mirror.otherhost.net/stream",
        currentPageUrl = "https://watch.example.com/movie/1",
        blockPopupAds = true,
        redirectProtection = true,
        globalPopupPolicy = "BLOCK",
        hasUserGesture = false,
        isRedirect = true,
        isForMainFrame = true
      )
    assertEquals(NavigationAction.BLOCK_REDIRECT, blockDecision.action)
  }

  @Test
  fun checksumHelper_parsesContentMd5DigestAndReprDigestHeaders() {
    val payload = "udm-checksum-test".toByteArray()
    val hashes = com.example.engine.ChecksumHelper.computeFromStream(payload.inputStream())
    val md5Bytes = ByteArray(16) { i -> hashes.md5.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    val md5B64 = java.util.Base64.getEncoder().encodeToString(md5Bytes)
    val shaBytes = ByteArray(32) { i -> hashes.sha256.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    val shaB64 = java.util.Base64.getEncoder().encodeToString(shaBytes)

    val parsedRepr =
      com.example.engine.ChecksumHelper.parseServerChecksumHeaders(
        contentMd5 = null,
        digest = null,
        reprDigest = "sha-256=:$shaB64:"
      )
    assertEquals("sha256:${hashes.sha256}", parsedRepr)
    assertTrue(com.example.engine.ChecksumHelper.verifyChecksum(hashes, parsedRepr!!))

    val parsedDigest =
      com.example.engine.ChecksumHelper.parseServerChecksumHeaders(
        contentMd5 = null,
        digest = "md5=$md5B64",
        reprDigest = null
      )
    assertEquals("md5:${hashes.md5}", parsedDigest)

    val parsedMd5 =
      com.example.engine.ChecksumHelper.parseServerChecksumHeaders(
        contentMd5 = md5B64,
        digest = null,
        reprDigest = null
      )
    assertEquals("md5:${hashes.md5}", parsedMd5)
    assertTrue(com.example.engine.ChecksumHelper.verifyChecksum(hashes, parsedMd5!!))
  }
}
