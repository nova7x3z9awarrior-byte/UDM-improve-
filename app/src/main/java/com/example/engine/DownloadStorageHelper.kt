package com.example.engine

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import com.example.data.DownloadEntity
import com.example.data.UdmSettings
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

internal data class PublishedOutput(
  val contentUri: String,
  val displayFilePath: String,
  val fileName: String
)

data class TempCleanupResult(
  val removedFiles: Int,
  val freedBytes: Long
)

/**
 * Storage path resolution, SAF export, MediaStore publishing, duplicate checking,
 * active staging path reservation, and file cleanup extracted from HttpDownloadEngine.
 */
internal class DownloadStorageHelper(private val context: Context) {

  private val stagingLock = Any()
  private val reservedTargetPaths = HashMap<String, String>() // canonical/absolute target path -> item.id

  fun releaseTargetPath(targetFile: File?, itemId: String) {
    if (targetFile == null) return
    synchronized(stagingLock) {
      val key = targetFile.absolutePath
      if (reservedTargetPaths[key] == itemId) {
        reservedTargetPaths.remove(key)
      }
    }
  }

  fun releaseAllForItem(itemId: String) {
    synchronized(stagingLock) {
      val iter = reservedTargetPaths.entries.iterator()
      while (iter.hasNext()) {
        if (iter.next().value == itemId) iter.remove()
      }
    }
  }

  private fun isReservedByOtherLocked(absPath: String, itemId: String): Boolean {
    val owner = reservedTargetPaths[absPath] ?: return false
    return owner != itemId
  }

  private fun isPathOccupiedLocked(
    candidate: File,
    itemId: String,
    claimedByOtherIds: Set<String>
  ): Boolean {
    val abs = candidate.absolutePath
    if (isReservedByOtherLocked(abs, itemId)) return true
    if (abs in claimedByOtherIds) return true
    if (candidate.exists()) return true
    if (File(candidate.parentFile, "${candidate.name}.udmpart").exists()) return true
    return false
  }

  fun baseDownloadDir(): File {
    val ext = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
    val dir = File(ext ?: context.filesDir, "UDM")
    if (!dir.exists()) dir.mkdirs()
    return dir
  }

  @Suppress("DEPRECATION")
  fun publicUdmRootDir(): File {
    val pubDownloads =
      runCatching { Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) }.getOrNull()
    val fallbackBase = File(Environment.getExternalStorageDirectory(), Environment.DIRECTORY_DOWNLOADS)
    return File(pubDownloads ?: fallbackBase, "UDM")
  }

  fun publicDownloadDir(category: String = ""): File {
    val root = publicUdmRootDir()
    val trimmed = category.trim()
    return if (trimmed.isBlank()) root else File(root, trimmed)
  }

  fun ensurePublicCategorySubfolders() {
    runCatching {
      val root = publicUdmRootDir()
      if (!root.exists()) root.mkdirs()
      FormatUtils.DEFAULT_TYPE_SUBFOLDERS.forEach { cat ->
        val sub = File(root, cat)
        if (!sub.exists()) sub.mkdirs()
      }
    }
  }

  fun canWriteDir(dir: File?): Boolean {
    if (dir == null) return false
    return runCatching {
      if (!dir.exists()) dir.mkdirs()
      dir.exists() && dir.canWrite()
    }.getOrDefault(false)
  }

  fun resolveEffectiveCategory(
    fileName: String,
    mimeType: String,
    itemOpts: ItemDownloadOptions,
    settings: UdmSettings
  ): String =
    when (val forced = itemOpts.targetSubfolder.trim()) {
      "__ROOT__" -> ""
      "" -> if (settings.sortByTypeSubfolders) FormatUtils.categorySubfolder(fileName, mimeType) else ""
      else -> forced
    }

  fun resolveWritableStagingTarget(
    item: DownloadEntity,
    category: String,
    finalName: String,
    overwriteExisting: Boolean = false,
    claimedByOtherIds: Set<String> = emptySet()
  ): File {
    val stagingDir = if (category.isNotBlank()) File(baseDownloadDir(), category) else baseDownloadDir()
    stagingDir.mkdirs()

    return synchronized(stagingLock) {
      if (item.filePath.isNotBlank()) {
        val explicit = File(item.filePath)
        val appBase = baseDownloadDir().absolutePath
        val appFiles = context.filesDir.absolutePath
        val appCache = context.cacheDir.absolutePath
        val inAppStorage =
          explicit.absolutePath.startsWith(appBase) ||
            explicit.absolutePath.startsWith(appFiles) ||
            explicit.absolutePath.startsWith(appCache)
        val writableExplicit =
          inAppStorage || (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && canWriteDir(explicit.parentFile))
        if (writableExplicit) {
          val abs = explicit.absolutePath
          val conflictingOwner =
            isReservedByOtherLocked(abs, item.id) || (abs in claimedByOtherIds)
          val hasOwnPartial =
            item.downloadedBytes > 0L || DownloadMetadataHelper.hasChunksMeta(item.metadataJson)
          val staleCompletedExists = !overwriteExisting && !hasOwnPartial && explicit.exists()
          if (!conflictingOwner && !staleCompletedExists) {
            explicit.parentFile?.mkdirs()
            reservedTargetPaths[abs] = item.id
            return@synchronized explicit
          }
        }
      }

      val resolved =
        if (overwriteExisting) {
          val candidate = File(stagingDir, finalName)
          if (!isReservedByOtherLocked(candidate.absolutePath, item.id) && candidate.absolutePath !in claimedByOtherIds) {
            candidate
          } else {
            uniqueFileLocked(stagingDir, finalName, item.id, claimedByOtherIds)
          }
        } else {
          uniqueFileLocked(stagingDir, finalName, item.id, claimedByOtherIds)
        }
      resolved.parentFile?.mkdirs()
      reservedTargetPaths[resolved.absolutePath] = item.id
      resolved
    }
  }

  fun findExistingDestinationFile(
    fileName: String,
    mimeType: String,
    itemOpts: ItemDownloadOptions,
    settings: UdmSettings
  ): File? {
    val cleanName = FormatUtils.sanitizeFileName(fileName)
    val category = resolveEffectiveCategory(cleanName, mimeType, itemOpts, settings)
    val stagingDir = if (category.isNotBlank()) File(baseDownloadDir(), category) else baseDownloadDir()
    val stagingCandidate = File(stagingDir, cleanName)
    if (stagingCandidate.exists() && stagingCandidate.length() > 0L) return stagingCandidate

    val pubCandidate = File(publicDownloadDir(category), cleanName)
    if (pubCandidate.exists() && pubCandidate.length() > 0L) return pubCandidate
    return null
  }

  fun storageStats(path: File = baseDownloadDir()): StorageStats =
    runCatching {
      val dir = path.apply { if (!exists()) mkdirs() }
      val stat = StatFs(dir.absolutePath)
      StorageStats(freeBytes = stat.availableBytes, totalBytes = stat.totalBytes)
    }.getOrDefault(StorageStats(0L, 0L))

  fun hasEnoughStorage(requiredBytes: Long): Boolean {
    if (requiredBytes <= 0L) return true
    return runCatching {
      val stat = StatFs(baseDownloadDir().absolutePath)
      stat.availableBytes > requiredBytes + (16L * 1024L * 1024L)
    }.getOrDefault(true)
  }

  fun publishToPublicDownloads(
    localFile: File,
    mimeType: String,
    category: String,
    overwriteExisting: Boolean = false
  ): PublishedOutput? {
    if (!localFile.exists()) return null
    val effectiveMime = mimeType.ifBlank { "application/octet-stream" }
    val relativeDir =
      if (category.isNotBlank()) "${Environment.DIRECTORY_DOWNLOADS}/UDM/$category"
      else "${Environment.DIRECTORY_DOWNLOADS}/UDM"

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val resolver = context.contentResolver
      if (overwriteExisting) {
        runCatching {
          val existingFile = File(publicDownloadDir(category), localFile.name)
          if (existingFile.exists()) existingFile.delete()
        }
      }
      val pendingValues =
        ContentValues().apply {
          put(MediaStore.MediaColumns.DISPLAY_NAME, localFile.name)
          put(MediaStore.MediaColumns.MIME_TYPE, effectiveMime)
          put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
          put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
      val insertedUri =
        runCatching { resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, pendingValues) }.getOrNull()
      if (insertedUri != null) {
        val writeOk =
          runCatching {
            val out = resolver.openOutputStream(insertedUri) ?: return@runCatching false
            out.use { output ->
              FileInputStream(localFile).use { input -> copyStreamFast(input, output) }
              output.flush()
            }
            val publishValues = ContentValues().apply {
              put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(insertedUri, publishValues, null, null)
            true
          }.getOrDefault(false)

        if (writeOk) {
          var actualName = localFile.name
          var actualPath = File(publicDownloadDir(category), localFile.name).absolutePath
          runCatching {
            resolver.query(
              insertedUri,
              arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATA),
              null,
              null,
              null
            )?.use { cursor ->
              if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val dataIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                if (nameIdx >= 0) {
                  cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { actualName = it }
                }
                if (dataIdx >= 0) {
                  cursor.getString(dataIdx)?.takeIf { it.isNotBlank() }?.let { actualPath = it }
                } else {
                  actualPath = File(publicDownloadDir(category), actualName).absolutePath
                }
              }
            }
          }
          if (localFile.absolutePath != actualPath) {
            localFile.delete()
          }
          return PublishedOutput(
            contentUri = insertedUri.toString(),
            displayFilePath = actualPath,
            fileName = actualName
          )
        } else {
          runCatching { resolver.delete(insertedUri, null, null) }
        }
      }
    }

    val pubDir = publicDownloadDir(category)
    if (canWriteDir(pubDir)) {
      val dest =
        when {
          localFile.parentFile?.absolutePath == pubDir.absolutePath -> localFile
          overwriteExisting -> File(pubDir, localFile.name).also { if (it.exists()) it.delete() }
          else -> uniqueFile(pubDir, localFile.name)
        }
      val moved =
        if (dest.absolutePath == localFile.absolutePath) true
        else {
          localFile.renameTo(dest) ||
            runCatching {
              FileInputStream(localFile).use { input ->
                FileOutputStream(dest).use { output ->
                  copyStreamFast(input, output)
                  output.flush()
                }
              }
              localFile.delete()
              dest.exists()
            }.getOrDefault(false)
        }
      if (moved && dest.exists()) {
        runCatching {
          MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf(effectiveMime), null)
        }
        return PublishedOutput(
          contentUri = "",
          displayFilePath = dest.absolutePath,
          fileName = dest.name
        )
      }
    }
    return null
  }

  fun copyToSafIfConfigured(
    localFile: File,
    mime: String,
    treeUriStr: String,
    category: String = "",
    overwriteExisting: Boolean = false
  ): String {
    if (treeUriStr.isBlank() || !localFile.exists()) return ""
    return runCatching {
      val rootTree = DocumentFile.fromTreeUri(context, Uri.parse(treeUriStr)) ?: return ""
      val targetTree =
        if (category.isNotBlank()) {
          rootTree.findFile(category)?.takeIf { it.isDirectory }
            ?: rootTree.createDirectory(category)
            ?: rootTree
        } else rootTree
      if (overwriteExisting) {
        targetTree.findFile(localFile.name)?.delete()
      }
      val created = targetTree.createFile(mime, localFile.name) ?: return ""
      val outStream = context.contentResolver.openOutputStream(created.uri) ?: return ""
      outStream.use { out ->
        FileInputStream(localFile).use { input -> copyStreamFast(input, out) }
        out.flush()
      }
      created.uri.toString()
    }.getOrDefault("")
  }

  fun deleteFilesFor(item: DownloadEntity) {
    releaseAllForItem(item.id)
    if (item.filePath.isNotBlank()) {
      File(item.filePath).delete()
      val partFile = File("${item.filePath}.udmpart")
      partFile.delete()
      File("${partFile.absolutePath}.dashv.mp4").delete()
      File("${partFile.absolutePath}.dasha.m4a").delete()
      File("${partFile.absolutePath}.raw.ts").delete()
      File("${partFile.absolutePath}.remux.mp4").delete()
      File("${partFile.absolutePath}.hlsckpt").deleteRecursively()
      File("${partFile.absolutePath}.dashckpt").deleteRecursively()
      File("${item.filePath}.hlsckpt").deleteRecursively()
      File("${item.filePath}.dashckpt").deleteRecursively()
    }
    if (item.safUri.isNotBlank()) {
      val uri = Uri.parse(item.safUri)
      runCatching { DocumentFile.fromSingleUri(context, uri)?.delete() }
      if (uri.scheme == "content") {
        runCatching { context.contentResolver.delete(uri, null, null) }
      }
    }
  }

  fun scanAndCleanOrphanedTempFiles(
    activeTargetPaths: Set<String>,
    maxAgeMs: Long = 24L * 3600_000L,
    dryRun: Boolean = false
  ): TempCleanupResult {
    val root = baseDownloadDir()
    if (!root.exists()) return TempCleanupResult(0, 0L)
    val cutoff = System.currentTimeMillis() - maxAgeMs.coerceAtLeast(0L)
    val suffixes =
      listOf(
        ".udmpart.dashv.mp4",
        ".udmpart.dasha.m4a",
        ".udmpart.raw.ts",
        ".udmpart.remux.mp4",
        ".udmpart.hlsckpt",
        ".udmpart.dashckpt",
        ".udmpart",
        ".hlsckpt",
        ".dashckpt"
      )

    var removedCount = 0
    var freedBytes = 0L

    fun stripTempSuffix(absPath: String): String? {
      for (suffix in suffixes) {
        if (absPath.endsWith(suffix, ignoreCase = true)) {
          return absPath.dropLast(suffix.length)
        }
      }
      val hlsGroupIdx = absPath.indexOf(".udmpart.hlsgrp_")
      if (hlsGroupIdx > 0) return absPath.substring(0, hlsGroupIdx)
      return null
    }

    fun fileTreeSize(target: File): Long =
      if (target.isDirectory) target.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
      else target.length()

    root.walkBottomUp().forEach { entry ->
      if (entry == root) return@forEach
      val basePath = stripTempSuffix(entry.absolutePath) ?: return@forEach
      if (basePath in activeTargetPaths) return@forEach
      if (maxAgeMs > 0L && entry.lastModified() >= cutoff) return@forEach
      val size = fileTreeSize(entry)
      val ok =
        if (dryRun) true
        else if (entry.isDirectory) entry.deleteRecursively() else entry.delete()
      if (ok) {
        removedCount++
        freedBytes += size
      }
    }

    return TempCleanupResult(removedFiles = removedCount, freedBytes = freedBytes)
  }

  fun uniqueFile(dir: File, name: String): File =
    synchronized(stagingLock) {
      uniqueFileLocked(dir, name, "", emptySet())
    }

  private fun uniqueFileLocked(
    dir: File,
    name: String,
    itemId: String,
    claimedByOtherIds: Set<String>
  ): File {
    var candidate = File(dir, name)
    if (!isPathOccupiedLocked(candidate, itemId, claimedByOtherIds)) return candidate
    val stem = name.substringBeforeLast('.', name)
    val ext = if (name.contains('.')) ".${name.substringAfterLast('.')}" else ""
    var idx = 1
    while (isPathOccupiedLocked(candidate, itemId, claimedByOtherIds) && idx < 500) {
      candidate = File(dir, "$stem ($idx)$ext")
      idx++
    }
    return candidate
  }

  companion object {
    private const val COPY_BUFFER_BYTES = 256 * 1024

    fun copyStreamFast(input: InputStream, output: OutputStream): Long {
      val buffer = ByteArray(COPY_BUFFER_BYTES)
      var total = 0L
      while (true) {
        val read = input.read(buffer)
        if (read == -1) break
        output.write(buffer, 0, read)
        total += read
      }
      return total
    }
  }
}
