package com.example.ui.browser

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * Provides safe, read-only local cache backing for Chromium/WebView drag-and-drop
 * queries targeting `${applicationId}.DropDataProvider`, preventing
 * `ActivityThread: Failed to find provider info for ...DropDataProvider` errors.
 */
class UdmDropDataProvider : ContentProvider() {

  override fun onCreate(): Boolean = true

  private fun resolveCachedFile(uri: Uri): File? {
    val ctx = context ?: return null
    val relPath = uri.path?.trimStart('/')?.takeIf { it.isNotBlank() } ?: return null
    val dropRoot = File(ctx.cacheDir, "drop_data").apply { mkdirs() }
    val webViewRoot = File(ctx.cacheDir, "WebView")
    val candidate = File(dropRoot, relPath).canonicalFile
    if (candidate.path.startsWith(dropRoot.canonicalPath + File.separator) && candidate.exists() && candidate.isFile) {
      return candidate
    }
    val wvCandidate = File(webViewRoot, relPath).canonicalFile
    if (wvCandidate.path.startsWith(webViewRoot.canonicalPath + File.separator) && wvCandidate.exists() && wvCandidate.isFile) {
      return wvCandidate
    }
    return null
  }

  override fun query(
    uri: Uri,
    projection: Array<out String>?,
    selection: String?,
    selectionArgs: Array<out String>?,
    sortOrder: String?
  ): Cursor {
    val cols = projection?.takeIf { it.isNotEmpty() }
      ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
    val cursor = MatrixCursor(cols)
    val file = resolveCachedFile(uri)
    if (file != null) {
      val row = cols.map<String, Any?> { col ->
        when (col) {
          OpenableColumns.DISPLAY_NAME -> file.name
          OpenableColumns.SIZE -> file.length()
          else -> null
        }
      }.toTypedArray()
      cursor.addRow(row)
    }
    return cursor
  }

  override fun getType(uri: Uri): String? {
    val ext = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase().orEmpty()
    return when (ext) {
      "png" -> "image/png"
      "jpg", "jpeg" -> "image/jpeg"
      "webp" -> "image/webp"
      "gif" -> "image/gif"
      "mp4" -> "video/mp4"
      "txt" -> "text/plain"
      else -> "application/octet-stream"
    }
  }

  override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
    if (mode != "r" && mode != "rt") {
      throw SecurityException("DropDataProvider only permits read access")
    }
    val file = resolveCachedFile(uri) ?: throw FileNotFoundException("No dropped content for $uri")
    return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
  }

  override fun insert(uri: Uri, values: ContentValues?): Uri? = null

  override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

  override fun update(
    uri: Uri,
    values: ContentValues?,
    selection: String?,
    selectionArgs: Array<out String>?
  ): Int = 0
}
