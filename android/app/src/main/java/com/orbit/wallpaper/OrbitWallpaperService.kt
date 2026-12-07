package com.orbit.wallpaper

import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import java.io.File

class OrbitWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = OrbitEngine()

    inner class OrbitEngine : Engine(), SharedPreferences.OnSharedPreferenceChangeListener {
        private val mainHandler = Handler(Looper.getMainLooper())
        private val settings by lazy { OrbitSettings(applicationContext) }
        private val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        private var player: ExoPlayer? = null
        private var currentHolder: SurfaceHolder? = null
        private var loadedPath: String = ""
        private var loadedVersion: Long = -1L
        private var engineVisible: Boolean = false
        private var hasPlaybackError: Boolean = false
        private var retriedAfterError: Boolean = false

        private val playerListener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                hasPlaybackError = true
                player?.pause()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    hasPlaybackError = false
                    retriedAfterError = false
                }
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            settings.registerListener(this)
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            currentHolder = holder
            runOnMain {
                hasPlaybackError = false
                retriedAfterError = false
                ensurePlayerAttached(holder)
                syncMediaIfNeeded(force = true)
                applyAudio()
                applyPlaybackState()
            }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            currentHolder = holder
            runOnMain {
                player?.setVideoSurfaceHolder(holder)
            }
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            engineVisible = visible
            runOnMain {
                if (visible) {
                    val holder = currentHolder ?: return@runOnMain
                    if (hasPlaybackError && !retriedAfterError) {
                        // Recover once after transient codec eviction (e.g. camera or game).
                        retriedAfterError = true
                        hasPlaybackError = false
                        releasePlayer(holder)
                    }
                    if (player == null) {
                        ensurePlayerAttached(holder)
                        syncMediaIfNeeded(force = true)
                        applyAudio()
                    }
                    applyPlaybackState()
                } else {
                    if (!isPreview && settings.autoPause) {
                        // Release hardware MediaCodec decoder while wallpaper is hidden.
                        releasePlayer(currentHolder)
                    } else {
                        // Always pause while invisible so video/audio never run with screen off.
                        applyPlaybackState()
                    }
                }
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            super.onSurfaceDestroyed(holder)
            if (currentHolder == holder) {
                currentHolder = null
            }
            runOnMain {
                releasePlayer(holder)
            }
        }

        override fun onDestroy() {
            settings.unregisterListener(this)
            runOnMain {
                releasePlayer(currentHolder)
                currentHolder = null
            }
            super.onDestroy()
        }

        override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
            runOnMain {
                when (key) {
                    OrbitSettings.KEY_VIDEO_VERSION -> {
                        hasPlaybackError = false
                        retriedAfterError = false
                        val holder = currentHolder
                        if (player == null && holder != null && engineVisible) {
                            ensurePlayerAttached(holder)
                        }
                        syncMediaIfNeeded(force = false)
                        applyAudio()
                        applyPlaybackState()
                    }
                    OrbitSettings.KEY_MUTED, OrbitSettings.KEY_VOLUME -> {
                        applyAudio()
                    }
                    OrbitSettings.KEY_PAUSED, OrbitSettings.KEY_AUTOPAUSE -> {
                        if (!engineVisible && !isPreview && settings.autoPause) {
                            releasePlayer(currentHolder)
                        } else {
                            applyPlaybackState()
                        }
                    }
                }
            }
        }

        private fun ensurePlayerAttached(holder: SurfaceHolder) {
            val existing = player
            if (existing != null) {
                existing.setVideoSurfaceHolder(holder)
                return
            }

            player = ExoPlayer.Builder(applicationContext)
                .setAudioAttributes(audioAttrs, /* handleAudioFocus = */ false)
                .setHandleAudioBecomingNoisy(true)
                .build()
                .apply {
                    repeatMode = Player.REPEAT_MODE_ONE
                    videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
                    addListener(playerListener)
                    setVideoSurfaceHolder(holder)
                }
        }

        private fun syncMediaIfNeeded(force: Boolean) {
            val exo = player ?: return
            val path = settings.videoPath
            val version = settings.videoVersion

            if (!force && path == loadedPath && version == loadedVersion) return

            loadedPath = path
            loadedVersion = version

            if (!settings.hasValidVideo()) {
                exo.stop()
                exo.clearMediaItems()
                return
            }

            val uri = Uri.fromFile(File(path))
            exo.setMediaItem(MediaItem.fromUri(uri))
            exo.prepare()
        }

        private fun applyAudio() {
            val exo = player ?: return
            // Always mute preview instances; only request audio focus when actually unmuted.
            val effectivelyMuted = isPreview || settings.muted
            exo.setAudioAttributes(audioAttrs, !effectivelyMuted)
            exo.trackSelectionParameters = exo.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, effectivelyMuted)
                .build()
            exo.volume = if (effectivelyMuted) 0f else settings.volume / 100f
        }

        private fun applyPlaybackState() {
            val exo = player ?: return
            if (hasPlaybackError || !settings.hasValidVideo()) {
                exo.playWhenReady = false
                exo.pause()
                return
            }

            // Never play while invisible (screen off or covered by another app).
            val shouldPlay = engineVisible && (isPreview || !settings.paused)

            exo.playWhenReady = shouldPlay
            if (shouldPlay) {
                if (exo.playbackState == Player.STATE_IDLE) {
                    exo.prepare()
                }
                exo.play()
            } else {
                exo.pause()
            }
        }

        private fun releasePlayer(holder: SurfaceHolder?) {
            val exo = player ?: return
            player = null
            loadedPath = ""
            loadedVersion = -1L
            hasPlaybackError = false
            exo.removeListener(playerListener)
            if (holder != null) {
                exo.clearVideoSurfaceHolder(holder)
            } else {
                exo.clearVideoSurface()
            }
            exo.release()
        }

        private fun runOnMain(block: () -> Unit) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                block()
            } else {
                mainHandler.post(block)
            }
        }
    }
}
