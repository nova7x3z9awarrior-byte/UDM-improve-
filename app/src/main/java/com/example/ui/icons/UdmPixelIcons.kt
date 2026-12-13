package com.example.ui.icons

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Pixelarticons-style crisp 24x24 geometric pixel vectors + custom pixel UDM brand/app-icon artwork.
 */
object UdmPixelIcons {

  private fun pixelIcon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
    ImageVector.Builder(
      name = name,
      defaultWidth = 24.dp,
      defaultHeight = 24.dp,
      viewportWidth = 24f,
      viewportHeight = 24f
    ).apply(block).build()

  val Transfers: ImageVector by lazy {
    pixelIcon("Transfers") {
      path(fill = SolidColor(Color.White)) {
        // Left upward transfer arrow (center x=7)
        moveTo(6f, 3f); lineTo(8f, 3f); lineTo(8f, 5f); lineTo(10f, 5f); lineTo(10f, 7f)
        lineTo(12f, 7f); lineTo(12f, 9f); lineTo(8f, 9f); lineTo(8f, 17f); lineTo(6f, 17f)
        lineTo(6f, 9f); lineTo(2f, 9f); lineTo(2f, 7f); lineTo(4f, 7f); lineTo(4f, 5f)
        lineTo(6f, 5f); close()
        // Right downward transfer arrow (center x=17)
        moveTo(16f, 7f); lineTo(18f, 7f); lineTo(18f, 15f); lineTo(22f, 15f); lineTo(22f, 17f)
        lineTo(20f, 17f); lineTo(20f, 19f); lineTo(18f, 19f); lineTo(18f, 21f); lineTo(16f, 21f)
        lineTo(16f, 19f); lineTo(14f, 19f); lineTo(14f, 17f); lineTo(12f, 17f); lineTo(12f, 15f)
        lineTo(16f, 15f); close()
      }
    }
  }

  val Search: ImageVector by lazy {
    pixelIcon("Search") {
      path(fill = SolidColor(Color.White)) {
        // Chamfered pixel magnifying glass ring
        moveTo(7f, 3f); lineTo(13f, 3f); lineTo(13f, 5f); lineTo(7f, 5f); close()
        moveTo(5f, 5f); lineTo(7f, 5f); lineTo(7f, 7f); lineTo(5f, 7f); close()
        moveTo(13f, 5f); lineTo(15f, 5f); lineTo(15f, 7f); lineTo(13f, 7f); close()
        moveTo(3f, 7f); lineTo(5f, 7f); lineTo(5f, 13f); lineTo(3f, 13f); close()
        moveTo(15f, 7f); lineTo(17f, 7f); lineTo(17f, 13f); lineTo(15f, 13f); close()
        moveTo(5f, 13f); lineTo(7f, 13f); lineTo(7f, 15f); lineTo(5f, 15f); close()
        moveTo(7f, 15f); lineTo(13f, 15f); lineTo(13f, 17f); lineTo(7f, 17f); close()
        // Stepped diagonal handle
        moveTo(13f, 13f); lineTo(15f, 13f); lineTo(15f, 15f); lineTo(13f, 15f); close()
        moveTo(15f, 15f); lineTo(17f, 15f); lineTo(17f, 17f); lineTo(15f, 17f); close()
        moveTo(17f, 17f); lineTo(19f, 17f); lineTo(19f, 19f); lineTo(17f, 19f); close()
        moveTo(18.5f, 18.5f); lineTo(21f, 18.5f); lineTo(21f, 21f); lineTo(18.5f, 21f); close()
      }
    }
  }

  val Globe: ImageVector by lazy {
    pixelIcon("Globe") {
      path(fill = SolidColor(Color.White)) {
        // Outer chamfered circular perimeter
        moveTo(7f, 2f); lineTo(17f, 2f); lineTo(17f, 4f); lineTo(7f, 4f); close()
        moveTo(5f, 4f); lineTo(7f, 4f); lineTo(7f, 6f); lineTo(5f, 6f); close()
        moveTo(17f, 4f); lineTo(19f, 4f); lineTo(19f, 6f); lineTo(17f, 6f); close()
        moveTo(3f, 6f); lineTo(5f, 6f); lineTo(5f, 8f); lineTo(3f, 8f); close()
        moveTo(19f, 6f); lineTo(21f, 6f); lineTo(21f, 8f); lineTo(19f, 8f); close()
        moveTo(2f, 8f); lineTo(4f, 8f); lineTo(4f, 16f); lineTo(2f, 16f); close()
        moveTo(20f, 8f); lineTo(22f, 8f); lineTo(22f, 16f); lineTo(20f, 16f); close()
        moveTo(3f, 16f); lineTo(5f, 16f); lineTo(5f, 18f); lineTo(3f, 18f); close()
        moveTo(19f, 16f); lineTo(21f, 16f); lineTo(21f, 18f); lineTo(19f, 18f); close()
        moveTo(5f, 18f); lineTo(7f, 18f); lineTo(7f, 20f); lineTo(5f, 20f); close()
        moveTo(17f, 18f); lineTo(19f, 18f); lineTo(19f, 20f); lineTo(17f, 20f); close()
        moveTo(7f, 20f); lineTo(17f, 20f); lineTo(17f, 22f); lineTo(7f, 22f); close()
        // Equator + latitude bars
        moveTo(4f, 11f); lineTo(20f, 11f); lineTo(20f, 13f); lineTo(4f, 13f); close()
        moveTo(5f, 7f); lineTo(19f, 7f); lineTo(19f, 8.5f); lineTo(5f, 8.5f); close()
        moveTo(5f, 15.5f); lineTo(19f, 15.5f); lineTo(19f, 17f); lineTo(5f, 17f); close()
        // Curved pixel meridians + central axis
        moveTo(11.2f, 4f); lineTo(12.8f, 4f); lineTo(12.8f, 20f); lineTo(11.2f, 20f); close()
        moveTo(7.5f, 6f); lineTo(9f, 6f); lineTo(9f, 18f); lineTo(7.5f, 18f); close()
        moveTo(15f, 6f); lineTo(16.5f, 6f); lineTo(16.5f, 18f); lineTo(15f, 18f); close()
      }
    }
  }

  val Settings: ImageVector by lazy {
    pixelIcon("Settings") {
      path(fill = SolidColor(Color.White)) {
        // Symmetric 8-tooth pixel gear
        moveTo(10f, 2f); lineTo(14f, 2f); lineTo(14f, 5f); lineTo(16f, 5f); lineTo(16f, 3.5f)
        lineTo(18.5f, 3.5f); lineTo(20.5f, 5.5f); lineTo(20.5f, 8f); lineTo(19f, 8f); lineTo(19f, 10f)
        lineTo(22f, 10f); lineTo(22f, 14f); lineTo(19f, 14f); lineTo(19f, 16f); lineTo(20.5f, 16f)
        lineTo(20.5f, 18.5f); lineTo(18.5f, 20.5f); lineTo(16f, 20.5f); lineTo(16f, 19f); lineTo(14f, 19f)
        lineTo(14f, 22f); lineTo(10f, 22f); lineTo(10f, 19f); lineTo(8f, 19f); lineTo(8f, 20.5f)
        lineTo(5.5f, 20.5f); lineTo(3.5f, 18.5f); lineTo(3.5f, 16f); lineTo(5f, 16f); lineTo(5f, 14f)
        lineTo(2f, 14f); lineTo(2f, 10f); lineTo(5f, 10f); lineTo(5f, 8f); lineTo(3.5f, 8f)
        lineTo(3.5f, 5.5f); lineTo(5.5f, 3.5f); lineTo(8f, 3.5f); lineTo(8f, 5f); lineTo(10f, 5f); close()
        // Hollow core
        moveTo(9.5f, 9.5f); lineTo(9.5f, 14.5f); lineTo(14.5f, 14.5f); lineTo(14.5f, 9.5f); close()
      }
    }
  }

  val Feeds: ImageVector by lazy {
    pixelIcon("Feeds") {
      path(fill = SolidColor(Color.White)) {
        // Outer stepped arc
        moveTo(4f, 3f); lineTo(10f, 3f); lineTo(10f, 5f); lineTo(4f, 5f); close()
        moveTo(10f, 5f); lineTo(14f, 5f); lineTo(14f, 7f); lineTo(10f, 7f); close()
        moveTo(14f, 7f); lineTo(17f, 7f); lineTo(17f, 10f); lineTo(14f, 10f); close()
        moveTo(17f, 10f); lineTo(19f, 10f); lineTo(19f, 14f); lineTo(17f, 14f); close()
        moveTo(19f, 14f); lineTo(21f, 14f); lineTo(21f, 20f); lineTo(19f, 20f); close()
        // Middle stepped arc
        moveTo(4f, 9f); lineTo(9f, 9f); lineTo(9f, 11f); lineTo(4f, 11f); close()
        moveTo(9f, 11f); lineTo(13f, 11f); lineTo(13f, 15f); lineTo(9f, 15f); close()
        moveTo(13f, 15f); lineTo(15f, 15f); lineTo(15f, 20f); lineTo(13f, 20f); close()
        // Origin pixel dot
        moveTo(4f, 15.5f); lineTo(8.5f, 15.5f); lineTo(8.5f, 20f); lineTo(4f, 20f); close()
      }
    }
  }

  val Sort: ImageVector by lazy {
    pixelIcon("Sort") {
      path(fill = SolidColor(Color.White)) {
        moveTo(3f, 5f); lineTo(13f, 5f); lineTo(13f, 7f); lineTo(3f, 7f); close()
        moveTo(3f, 10f); lineTo(10f, 10f); lineTo(10f, 12f); lineTo(3f, 12f); close()
        moveTo(3f, 15f); lineTo(7f, 15f); lineTo(7f, 17f); lineTo(3f, 17f); close()
        moveTo(16f, 4f); lineTo(18f, 4f); lineTo(18f, 15f); lineTo(21f, 15f); lineTo(21f, 17f)
        lineTo(19f, 17f); lineTo(19f, 19f); lineTo(18f, 19f); lineTo(18f, 20f); lineTo(16f, 20f)
        lineTo(16f, 19f); lineTo(15f, 19f); lineTo(15f, 17f); lineTo(13f, 17f); lineTo(13f, 15f)
        lineTo(16f, 15f); close()
      }
    }
  }

  val FilterFunnel: ImageVector by lazy {
    pixelIcon("FilterFunnel") {
      path(fill = SolidColor(Color.White)) {
        moveTo(3f, 4f); lineTo(21f, 4f); lineTo(21f, 7f); lineTo(19f, 7f); lineTo(19f, 9f)
        lineTo(17f, 9f); lineTo(17f, 11f); lineTo(15f, 11f); lineTo(15f, 19f); lineTo(13f, 19f)
        lineTo(13f, 21f); lineTo(9f, 21f); lineTo(9f, 11f); lineTo(7f, 11f); lineTo(7f, 9f)
        lineTo(5f, 9f); lineTo(5f, 7f); lineTo(3f, 7f); close()
        moveTo(6f, 6f); lineTo(6f, 7f); lineTo(8f, 7f); lineTo(8f, 9f); lineTo(11f, 9f)
        lineTo(11f, 18f); lineTo(13f, 18f); lineTo(13f, 9f); lineTo(16f, 9f); lineTo(16f, 7f)
        lineTo(18f, 7f); lineTo(18f, 6f); close()
      }
    }
  }

  val Link: ImageVector by lazy {
    pixelIcon("Link") {
      path(fill = SolidColor(Color.White)) {
        moveTo(4f, 7f); lineTo(10f, 7f); lineTo(10f, 9f); lineTo(5f, 9f); lineTo(5f, 15f)
        lineTo(10f, 15f); lineTo(10f, 17f); lineTo(4f, 17f); lineTo(4f, 15f); lineTo(2f, 15f)
        lineTo(2f, 9f); lineTo(4f, 9f); close()
        moveTo(14f, 7f); lineTo(20f, 7f); lineTo(20f, 9f); lineTo(22f, 9f); lineTo(22f, 15f)
        lineTo(20f, 15f); lineTo(20f, 17f); lineTo(14f, 17f); lineTo(14f, 15f); lineTo(19f, 15f)
        lineTo(19f, 9f); lineTo(14f, 9f); close()
        moveTo(8f, 11f); lineTo(16f, 11f); lineTo(16f, 13f); lineTo(8f, 13f); close()
      }
    }
  }

  val TorrentFile: ImageVector by lazy {
    pixelIcon("TorrentFile") {
      path(fill = SolidColor(Color.White)) {
        moveTo(4f, 2f); lineTo(14f, 2f); lineTo(14f, 4f); lineTo(6f, 4f); lineTo(6f, 20f)
        lineTo(18f, 20f); lineTo(18f, 8f); lineTo(20f, 8f); lineTo(20f, 22f); lineTo(4f, 22f); close()
        moveTo(14f, 2f); lineTo(16f, 2f); lineTo(16f, 6f); lineTo(20f, 6f); lineTo(20f, 8f)
        lineTo(14f, 8f); close()
        moveTo(8f, 12f); lineTo(16f, 12f); lineTo(16f, 14f); lineTo(8f, 14f); close()
        moveTo(8f, 16f); lineTo(14f, 16f); lineTo(14f, 18f); lineTo(8f, 18f); close()
      }
    }
  }

  val Bookmark: ImageVector by lazy {
    pixelIcon("Bookmark") {
      path(fill = SolidColor(Color.White)) {
        moveTo(6f, 3f); lineTo(18f, 3f); lineTo(18f, 21f); lineTo(16f, 21f); lineTo(16f, 19f)
        lineTo(14f, 19f); lineTo(14f, 17f); lineTo(10f, 17f); lineTo(10f, 19f); lineTo(8f, 19f)
        lineTo(8f, 21f); lineTo(6f, 21f); close()
        moveTo(8f, 5f); lineTo(8f, 17f); lineTo(10f, 17f); lineTo(10f, 15f); lineTo(14f, 15f)
        lineTo(14f, 17f); lineTo(16f, 17f); lineTo(16f, 5f); close()
      }
    }
  }

  val MorePixels: ImageVector by lazy {
    pixelIcon("MorePixels") {
      path(fill = SolidColor(Color.White)) {
        moveTo(10.5f, 4f); lineTo(13.5f, 4f); lineTo(13.5f, 7f); lineTo(10.5f, 7f); close()
        moveTo(10.5f, 10.5f); lineTo(13.5f, 10.5f); lineTo(13.5f, 13.5f); lineTo(10.5f, 13.5f); close()
        moveTo(10.5f, 17f); lineTo(13.5f, 17f); lineTo(13.5f, 20f); lineTo(10.5f, 20f); close()
      }
    }
  }

  val Shield: ImageVector by lazy {
    pixelIcon("Shield") {
      path(fill = SolidColor(Color.White)) {
        moveTo(4f, 3f); lineTo(20f, 3f); lineTo(20f, 13f); lineTo(18f, 13f); lineTo(18f, 16f)
        lineTo(16f, 16f); lineTo(16f, 19f); lineTo(13f, 19f); lineTo(13f, 21f); lineTo(11f, 21f)
        lineTo(11f, 19f); lineTo(8f, 19f); lineTo(8f, 16f); lineTo(6f, 16f); lineTo(6f, 13f)
        lineTo(4f, 13f); close()
        moveTo(6f, 5f); lineTo(6f, 12f); lineTo(8f, 12f); lineTo(8f, 15f); lineTo(10f, 15f)
        lineTo(10f, 17f); lineTo(14f, 17f); lineTo(14f, 15f); lineTo(16f, 15f); lineTo(16f, 12f)
        lineTo(18f, 12f); lineTo(18f, 5f); close()
      }
    }
  }

  val WarningDiamond: ImageVector by lazy {
    pixelIcon("WarningDiamond") {
      path(fill = SolidColor(Color.White)) {
        moveTo(10f, 2f); lineTo(14f, 2f); lineTo(14f, 4f); lineTo(17f, 4f); lineTo(17f, 7f)
        lineTo(20f, 7f); lineTo(20f, 10f); lineTo(22f, 10f); lineTo(22f, 14f); lineTo(20f, 14f)
        lineTo(20f, 17f); lineTo(17f, 17f); lineTo(17f, 20f); lineTo(14f, 20f); lineTo(14f, 22f)
        lineTo(10f, 22f); lineTo(10f, 20f); lineTo(7f, 20f); lineTo(7f, 17f); lineTo(4f, 17f)
        lineTo(4f, 14f); lineTo(2f, 14f); lineTo(2f, 10f); lineTo(4f, 10f); lineTo(4f, 7f)
        lineTo(7f, 7f); lineTo(7f, 4f); lineTo(10f, 4f); close()
        moveTo(11f, 7f); lineTo(11f, 13f); lineTo(13f, 13f); lineTo(13f, 7f); close()
        moveTo(11f, 15f); lineTo(11f, 17f); lineTo(13f, 17f); lineTo(13f, 15f); close()
      }
    }
  }

  val DownloadArrow: ImageVector by lazy {
    pixelIcon("DownloadArrow") {
      path(fill = SolidColor(Color.White)) {
        moveTo(11f, 3f); lineTo(13f, 3f); lineTo(13f, 11f); lineTo(17f, 11f); lineTo(17f, 13f)
        lineTo(15f, 13f); lineTo(15f, 15f); lineTo(13f, 15f); lineTo(13f, 17f); lineTo(11f, 17f)
        lineTo(11f, 15f); lineTo(9f, 15f); lineTo(9f, 13f); lineTo(7f, 13f); lineTo(7f, 11f)
        lineTo(11f, 11f); close()
        moveTo(4f, 17f); lineTo(6f, 17f); lineTo(6f, 19f); lineTo(18f, 19f); lineTo(18f, 17f)
        lineTo(20f, 17f); lineTo(20f, 21f); lineTo(4f, 21f); close()
      }
    }
  }

  val Bell: ImageVector by lazy {
    pixelIcon("Bell") {
      path(fill = SolidColor(Color.White)) {
        moveTo(10f, 2f); lineTo(14f, 2f); lineTo(14f, 4f); lineTo(17f, 4f); lineTo(17f, 6f)
        lineTo(18f, 6f); lineTo(18f, 14f); lineTo(20f, 14f); lineTo(20f, 17f); lineTo(4f, 17f)
        lineTo(4f, 14f); lineTo(6f, 14f); lineTo(6f, 6f); lineTo(7f, 6f); lineTo(7f, 4f)
        lineTo(10f, 4f); close()
        moveTo(8f, 6f); lineTo(8f, 15f); lineTo(16f, 15f); lineTo(16f, 6f); close()
        moveTo(10f, 19f); lineTo(14f, 19f); lineTo(14f, 21f); lineTo(10f, 21f); close()
      }
    }
  }

  val ExternalOpen: ImageVector by lazy {
    pixelIcon("ExternalOpen") {
      path(fill = SolidColor(Color.White)) {
        moveTo(3f, 4f); lineTo(12f, 4f); lineTo(12f, 6f); lineTo(5f, 6f); lineTo(5f, 19f)
        lineTo(18f, 19f); lineTo(18f, 12f); lineTo(20f, 12f); lineTo(20f, 21f); lineTo(3f, 21f); close()
        moveTo(14f, 4f); lineTo(20f, 4f); lineTo(20f, 10f); lineTo(18f, 10f); lineTo(18f, 7f)
        lineTo(12f, 13f); lineTo(10f, 11f); lineTo(16f, 5f); lineTo(14f, 5f); close()
      }
    }
  }
}

internal fun buildSpeedTrainBodyPath(w: Float, h: Float): Path =
  Path().apply {
    moveTo(w * 0.28f, h * 0.16f)
    lineTo(w * 0.76f, h * 0.16f)
    lineTo(w * 0.98f, h * 0.56f)
    lineTo(w * 0.92f, h * 0.84f)
    lineTo(w * 0.28f, h * 0.84f)
    close()
  }

internal fun buildSpeedTrainSlitPath(w: Float, h: Float): Path =
  Path().apply {
    moveTo(w * 0.62f, h * 0.28f)
    lineTo(w * 0.78f, h * 0.28f)
    lineTo(w * 0.88f, h * 0.48f)
    lineTo(w * 0.68f, h * 0.48f)
    close()
  }

internal fun DrawScope.drawSpeedTrainCached(
  w: Float,
  h: Float,
  bodyPath: Path,
  slitPath: Path,
  bodyColor: Color,
  speedLineColor: Color,
  cockpitColor: Color,
  railColor: Color
) {
  drawRect(color = speedLineColor, topLeft = Offset(0f, h * 0.18f), size = Size(w * 0.28f, h * 0.12f))
  drawRect(color = speedLineColor, topLeft = Offset(w * 0.08f, h * 0.44f), size = Size(w * 0.20f, h * 0.12f))
  drawRect(color = speedLineColor, topLeft = Offset(0f, h * 0.70f), size = Size(w * 0.24f, h * 0.12f))
  drawPath(bodyPath, color = bodyColor)
  drawPath(slitPath, color = cockpitColor)
  drawRect(color = railColor, topLeft = Offset(w * 0.28f, h * 0.90f), size = Size(w * 0.66f, h * 0.10f))
}

/**
 * Custom UDM aerodynamic speed-rail logo rendered with cached Paths.
 */
@Composable
fun UdmBrandLogo(
  accentColor: Color,
  secondaryColor: Color,
  modifier: Modifier = Modifier,
  width: Dp = 36.dp,
  height: Dp = 20.dp
) {
  Spacer(
    modifier =
      modifier
        .size(width = width, height = height)
        .drawWithCache {
          val w = size.width
          val h = size.height
          val bodyPath = buildSpeedTrainBodyPath(w, h)
          val slitPath = buildSpeedTrainSlitPath(w, h)
          onDrawBehind {
            drawSpeedTrainCached(
              w = w,
              h = h,
              bodyPath = bodyPath,
              slitPath = slitPath,
              bodyColor = accentColor,
              speedLineColor = secondaryColor,
              cockpitColor = Color(0xFF05070A),
              railColor = secondaryColor
            )
          }
        }
  )
}

internal fun DrawScope.drawPixelLetterU(color: Color, x0: Float, y0: Float, w: Float, h: Float) {
  val strokeW = w * 0.27f
  val barH = h * 0.23f
  drawRect(color, Offset(x0, y0), Size(strokeW, h - barH * 0.4f))
  drawRect(color, Offset(x0 + w - strokeW, y0), Size(strokeW, h - barH * 0.4f))
  drawRect(color, Offset(x0 + strokeW * 0.35f, y0 + h - barH), Size(w - strokeW * 0.7f, barH))
}

/**
 * Renders the 20 selectable App Icon badges matching the Appearance screen,
 * caching Paths via drawWithCache so scrolling never allocates on draw.
 */
@Composable
fun UdmAppIconPreview(
  presetName: String,
  modifier: Modifier = Modifier,
  size: Dp = 56.dp
) {
  Spacer(
    modifier =
      modifier
        .size(size)
        .drawWithCache {
          val s = this.size.minDimension
          val half = s / 2f
          val lime = Color(0xFFCCFF00)
          val cyan = Color(0xFF00E5FF)
          val tealBg = Color(0xFF0B2A2B)
          val darkBg = Color(0xFF101318)
          val pureBlack = Color(0xFF000000)
          val amber = Color(0xFFFFB020)

          val circleBody =
            Path().apply {
              moveTo(s * 0.31f, s * 0.33f)
              lineTo(s * 0.68f, s * 0.33f)
              lineTo(s * 0.87f, s * 0.55f)
              lineTo(s * 0.82f, s * 0.68f)
              lineTo(s * 0.31f, s * 0.68f)
              close()
            }
          val circleSlit =
            Path().apply {
              moveTo(s * 0.58f, s * 0.39f)
              lineTo(s * 0.70f, s * 0.39f)
              lineTo(s * 0.78f, s * 0.51f)
              lineTo(s * 0.63f, s * 0.51f)
              close()
            }
          val nosePath =
            Path().apply {
              moveTo(s * 0.14f, s * 0.28f)
              lineTo(s * 0.68f, s * 0.28f)
              lineTo(s * 0.90f, s * 0.64f)
              lineTo(s * 0.14f, s * 0.64f)
              close()
            }

          onDrawBehind {
            when (presetName) {
              "Teal" -> {
                drawCircle(tealBg, radius = half)
                drawSpeedTrainInCircleCached(s, circleBody, circleSlit, lime, cyan, pureBlack, cyan)
              }
              "All Dark" -> {
                drawCircle(pureBlack, radius = half)
                drawCircle(Color(0xFF1F2937), radius = half - 1f, style = Stroke(width = 2f))
                drawSpeedTrainInCircleCached(s, circleBody, circleSlit, lime, Color(0xFF7B93A8), pureBlack, Color(0xFF3E4C5E))
              }
              "Lime" -> {
                drawCircle(lime, radius = half)
                drawSpeedTrainInCircleCached(s, circleBody, circleSlit, pureBlack, Color(0xFF2B3600), lime, pureBlack)
              }
              "Cyan" -> {
                drawCircle(cyan, radius = half)
                drawSpeedTrainInCircleCached(s, circleBody, circleSlit, pureBlack, Color(0xFF004D56), cyan, pureBlack)
              }
              "Mono" -> {
                drawCircle(Color(0xFF1F242D), radius = half)
                drawSpeedTrainInCircleCached(s, circleBody, circleSlit, Color(0xFFE5E7EB), Color(0xFF9CA3AF), pureBlack, Color(0xFF9CA3AF))
              }
              "Mono Black" -> {
                drawCircle(pureBlack, radius = half)
                drawSpeedTrainInCircleCached(s, circleBody, circleSlit, Color.White, Color(0xFF9CA3AF), pureBlack, Color.White)
              }
              "Mono White" -> {
                drawCircle(Color(0xFFF3F4F6), radius = half)
                drawSpeedTrainInCircleCached(s, circleBody, circleSlit, Color(0xFF111827), Color(0xFF4B5563), Color(0xFFF3F4F6), Color(0xFF111827))
              }
              "Mono Gray" -> {
                drawCircle(Color(0xFF6B7280), radius = half)
                drawSpeedTrainInCircleCached(s, circleBody, circleSlit, Color(0xFF111827), Color(0xFF1F2937), Color(0xFF9CA3AF), Color(0xFF111827))
              }
              "U Keycap Teal" -> {
                drawKeycapU(outerBg = lime, keyBg = tealBg, letterColor = lime, frameColor = tealBg)
              }
              "U Keycap Lime" -> {
                drawKeycapU(outerBg = lime, keyBg = darkBg, letterColor = lime, frameColor = Color(0xFF2B3600))
              }
              "U Keycap Light" -> {
                drawKeycapU(outerBg = Color(0xFFF3F4F6), keyBg = Color.White, letterColor = Color(0xFF0F172A), frameColor = Color(0xFFCBD5E1))
              }
              "U Keycap Mono" -> {
                drawKeycapU(outerBg = Color(0xFF1F2937), keyBg = Color(0xFF0B0F17), letterColor = Color.White, frameColor = Color(0xFF4B5563))
              }
              "U Keycap Cyan" -> {
                drawKeycapU(outerBg = cyan, keyBg = Color(0xFF042B30), letterColor = cyan, frameColor = Color(0xFF0A4952))
              }
              "U Lime" -> {
                drawCircle(lime, radius = half)
                drawPixelLetterU(Color(0xFF05070A), s * 0.28f, s * 0.25f, s * 0.44f, s * 0.50f)
              }
              "U Teal" -> {
                drawCircle(tealBg, radius = half)
                drawPixelLetterU(lime, s * 0.28f, s * 0.25f, s * 0.44f, s * 0.50f)
              }
              "U Mono" -> {
                drawCircle(Color(0xFF161B22), radius = half)
                drawPixelLetterU(Color.White, s * 0.28f, s * 0.25f, s * 0.44f, s * 0.50f)
              }
              "Nose" -> {
                drawCircle(darkBg, radius = half)
                drawPath(nosePath, color = lime)
                drawRect(cyan, Offset(s * 0.14f, s * 0.72f), Size(s * 0.72f, s * 0.08f))
              }
              "Dash" -> {
                drawCircle(darkBg, radius = half)
                drawRect(cyan, Offset(s * 0.18f, s * 0.34f), Size(s * 0.24f, s * 0.08f))
                drawRect(lime, Offset(s * 0.28f, s * 0.46f), Size(s * 0.52f, s * 0.16f))
                drawRect(cyan, Offset(s * 0.18f, s * 0.68f), Size(s * 0.62f, s * 0.07f))
              }
              "CRT" -> {
                drawCircle(Color(0xFF04140A), radius = half)
                drawSpeedTrainInCircleCached(s, circleBody, circleSlit, Color(0xFF3DDC84), Color(0xFF22C55E), Color(0xFF04140A), Color(0xFF22C55E))
                for (i in 1..6) {
                  drawRect(Color(0x33000000), Offset(0f, s * (i / 7f)), Size(s, 2f))
                }
              }
              else -> { // Amber
                drawCircle(Color(0xFF1A1205), radius = half)
                drawSpeedTrainInCircleCached(s, circleBody, circleSlit, amber, Color(0xFFFFD54F), Color(0xFF1A1205), amber)
              }
            }
          }
        }
  )
}

private fun DrawScope.drawSpeedTrainInCircleCached(
  s: Float,
  bodyPath: Path,
  slitPath: Path,
  bodyColor: Color,
  lineColor: Color,
  slitColor: Color,
  railColor: Color
) {
  drawRect(lineColor, Offset(s * 0.12f, s * 0.35f), Size(s * 0.16f, s * 0.06f))
  drawRect(lineColor, Offset(s * 0.16f, s * 0.46f), Size(s * 0.12f, s * 0.06f))
  drawRect(lineColor, Offset(s * 0.12f, s * 0.57f), Size(s * 0.15f, s * 0.06f))
  drawPath(bodyPath, color = bodyColor)
  drawPath(slitPath, color = slitColor)
  drawRect(railColor, Offset(s * 0.28f, s * 0.73f), Size(s * 0.56f, s * 0.06f))
}

private fun DrawScope.drawKeycapU(
  outerBg: Color,
  keyBg: Color,
  letterColor: Color,
  frameColor: Color
) {
  val s = size.minDimension
  drawCircle(outerBg, radius = s / 2f)
  val pad = s * 0.19f
  drawRoundRect(
    color = frameColor,
    topLeft = Offset(pad - 2f, pad - 2f),
    size = Size(s - (pad - 2f) * 2f, s - (pad - 2f) * 2f),
    cornerRadius = CornerRadius(s * 0.16f, s * 0.16f)
  )
  drawRoundRect(
    color = keyBg,
    topLeft = Offset(pad, pad),
    size = Size(s - pad * 2f, s - pad * 2f),
    cornerRadius = CornerRadius(s * 0.14f, s * 0.14f)
  )
  drawPixelLetterU(letterColor, s * 0.31f, s * 0.29f, s * 0.38f, s * 0.42f)
}

@Composable
fun StatsHourglassPixelIcon(modifier: Modifier = Modifier, accentColor: Color, borderColor: Color) {
  Canvas(modifier = modifier.size(28.dp)) {
    val w = size.width
    val h = size.height
    drawRect(borderColor, Offset(w * 0.20f, h * 0.10f), Size(w * 0.60f, h * 0.10f))
    drawRect(borderColor, Offset(w * 0.20f, h * 0.80f), Size(w * 0.60f, h * 0.10f))
    drawRect(accentColor, Offset(w * 0.28f, h * 0.22f), Size(w * 0.44f, h * 0.14f))
    drawRect(accentColor, Offset(w * 0.38f, h * 0.36f), Size(w * 0.24f, h * 0.10f))
    drawRect(accentColor, Offset(w * 0.44f, h * 0.46f), Size(w * 0.12f, h * 0.12f))
    drawRect(accentColor, Offset(w * 0.34f, h * 0.62f), Size(w * 0.32f, h * 0.10f))
    drawRect(accentColor, Offset(w * 0.26f, h * 0.72f), Size(w * 0.48f, h * 0.08f))
  }
}

@Composable
fun StatsGaugePixelIcon(modifier: Modifier = Modifier, strokeColor: Color) {
  Canvas(modifier = modifier.size(34.dp)) {
    val w = size.width
    val h = size.height
    drawArc(
      color = strokeColor,
      startAngle = 180f,
      sweepAngle = 180f,
      useCenter = false,
      topLeft = Offset(w * 0.10f, h * 0.25f),
      size = Size(w * 0.80f, h * 0.90f),
      style = Stroke(width = 3f)
    )
    drawRect(strokeColor, Offset(w * 0.10f, h * 0.72f), Size(w * 0.80f, 3f))
    drawLine(strokeColor, Offset(w * 0.50f, h * 0.70f), Offset(w * 0.68f, h * 0.45f), strokeWidth = 3f)
  }
}

@Composable
fun StatsPhonePixelIcon(modifier: Modifier = Modifier, frameColor: Color, accentColor: Color) {
  Canvas(modifier = modifier.size(28.dp)) {
    val w = size.width
    val h = size.height
    drawRect(frameColor, Offset(w * 0.25f, h * 0.10f), Size(w * 0.50f, h * 0.80f), style = Stroke(width = 3f))
    drawRect(accentColor, Offset(w * 0.38f, h * 0.72f), Size(w * 0.24f, 3f))
  }
}
