package com.orbit.wallpaper

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.util.Locale

enum class OrbitStatus {
    NO_VIDEO,
    OFF,
    PAUSED,
    PLAYING;

    companion object {
        fun resolve(hasVideo: Boolean, isLiveWallpaper: Boolean, isPaused: Boolean): OrbitStatus {
            if (!hasVideo) return NO_VIDEO
            if (!isLiveWallpaper) return OFF
            return if (isPaused) PAUSED else PLAYING
        }
    }
}

object OrbitFormatters {
    private val allowedExtensions = setOf("mp4", "m4v", "mov", "mkv", "webm", "avi", "wmv", "3gp")

    fun clampVolume(value: Int): Int = value.coerceIn(0, 100)

    fun formatDuration(durationMs: Long): String {
        val totalSeconds = (durationMs.coerceAtLeast(0L)) / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    fun formatVideoMeta(width: Int, height: Int, durationMs: Long): String {
        val hasDims = width > 0 && height > 0
        val hasDur = durationMs > 0L
        return when {
            hasDims && hasDur -> "$width × $height  ·  ${formatDuration(durationMs)}"
            hasDims -> "$width × $height"
            hasDur -> formatDuration(durationMs)
            else -> ""
        }
    }

    fun sanitizeExtension(displayName: String?): String {
        val ext = displayName
            ?.substringAfterLast('.', missingDelimiterValue = "")
            ?.lowercase(Locale.US)
            ?.trim()
            .orEmpty()
        return if (ext in allowedExtensions) ext else "mp4"
    }
}

class OrbitSettings(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    val videoPath: String
        get() = prefs.getString(KEY_VIDEO_PATH, "").orEmpty()

    val videoName: String
        get() = prefs.getString(KEY_VIDEO_NAME, "").orEmpty()

    val videoVersion: Long
        get() = prefs.getLong(KEY_VIDEO_VERSION, 0L)

    var paused: Boolean
        get() = prefs.getBoolean(KEY_PAUSED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_PAUSED, value).apply()
        }

    var muted: Boolean
        get() = prefs.getBoolean(KEY_MUTED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_MUTED, value).apply()
        }

    var volume: Int
        get() = OrbitFormatters.clampVolume(prefs.getInt(KEY_VOLUME, DEFAULT_VOLUME))
        set(value) {
            prefs.edit().putInt(KEY_VOLUME, OrbitFormatters.clampVolume(value)).apply()
        }

    var autoPause: Boolean
        get() = prefs.getBoolean(KEY_AUTOPAUSE, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTOPAUSE, value).apply()
        }

    fun hasValidVideo(): Boolean {
        val path = videoPath
        if (path.isBlank()) return false
        val file = File(path)
        return file.isFile && file.length() > 0L
    }

    fun setVideo(path: String, displayName: String) {
        prefs.edit()
            .putString(KEY_VIDEO_PATH, path)
            .putString(KEY_VIDEO_NAME, displayName)
            .putBoolean(KEY_PAUSED, false)
            .putLong(KEY_VIDEO_VERSION, System.currentTimeMillis())
            .apply()
    }

    fun registerListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    companion object {
        private const val PREFS_NAME = "orbit_settings"
        const val DEFAULT_VOLUME = 40

        const val KEY_VIDEO_PATH = "video_path"
        const val KEY_VIDEO_NAME = "video_name"
        const val KEY_VIDEO_VERSION = "video_version"
        const val KEY_PAUSED = "paused"
        const val KEY_MUTED = "muted"
        const val KEY_VOLUME = "volume"
        const val KEY_AUTOPAUSE = "autopause"
    }
}
