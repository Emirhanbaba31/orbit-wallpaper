package com.orbit.wallpaper

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

data class ImportedVideo(
    val file: File,
    val displayName: String
)

data class VideoPreview(
    val thumbnail: Bitmap?,
    val width: Int,
    val height: Int,
    val durationMs: Long
)

object VideoStorage {
    private const val MEDIA_DIR = "orbit_media"
    private const val COPY_BUFFER_BYTES = 64 * 1024
    private const val PREVIEW_MAX_EDGE = 960

    fun importVideo(context: Context, sourceUri: Uri): ImportedVideo {
        val resolver = context.contentResolver
        val displayName = resolveDisplayName(context, sourceUri)
        val ext = OrbitFormatters.sanitizeExtension(displayName)
        val dir = File(context.filesDir, MEDIA_DIR).apply { mkdirs() }
        val target = File(dir, "wall_${System.currentTimeMillis()}.$ext")

        try {
            val input = resolver.openInputStream(sourceUri)
                ?: throw IOException("Cannot open video URI")
            input.use { src ->
                FileOutputStream(target).use { dst ->
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    var total = 0L
                    while (true) {
                        val read = src.read(buffer)
                        if (read <= 0) break
                        dst.write(buffer, 0, read)
                        total += read
                    }
                    if (total <= 0L) throw IOException("Selected video file is empty")
                }
            }
            return ImportedVideo(file = target, displayName = displayName)
        } catch (e: Exception) {
            target.delete()
            throw e
        }
    }

    fun cleanupOldVideos(context: Context, keepPath: String) {
        val dir = File(context.filesDir, MEDIA_DIR)
        if (!dir.isDirectory) return
        val keepCanonical = runCatching { File(keepPath).canonicalPath }.getOrNull()
        dir.listFiles()?.forEach { file ->
            val candidate = runCatching { file.canonicalPath }.getOrNull()
            if (candidate != null && candidate != keepCanonical) {
                file.delete()
            }
        }
    }

    fun extractPreview(videoPath: String): VideoPreview {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(videoPath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0

            val (width, height) = if (rotation == 90 || rotation == 270) rawH to rawW else rawW to rawH
            val frameTimeUs = minOf(1_000_000L, (durationMs.coerceAtLeast(0L) * 1000L) / 2L)

            val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    frameTimeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    PREVIEW_MAX_EDGE,
                    PREVIEW_MAX_EDGE
                )
            } else {
                retriever.getFrameAtTime(frameTimeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }

            VideoPreview(
                thumbnail = bitmap,
                width = width,
                height = height,
                durationMs = durationMs
            )
        } catch (_: Exception) {
            VideoPreview(thumbnail = null, width = 0, height = 0, durationMs = 0L)
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val name = cursor.getString(idx)?.trim()
                    if (!name.isNullOrEmpty()) return name
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "video.mp4"
    }
}
