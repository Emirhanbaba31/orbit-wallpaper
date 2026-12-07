package com.orbit.wallpaper

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import java.io.File
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var settings: OrbitSettings
    private val worker = Executors.newSingleThreadExecutor()

    private lateinit var previewHost: FrameLayout
    private lateinit var previewImage: ImageView
    private lateinit var emptyState: LinearLayout
    private lateinit var captionOverlay: LinearLayout
    private lateinit var loadingOverlay: LinearLayout
    private lateinit var fileNameText: TextView
    private lateinit var fileMetaText: TextView
    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var pickBtn: Button
    private lateinit var playBtn: Button
    private lateinit var stopBtn: Button
    private lateinit var volumeSeek: SeekBar
    private lateinit var volumeText: TextView
    private lateinit var muteRow: View
    private lateinit var muteSwitch: SwitchCompat
    private lateinit var autoPauseRow: View
    private lateinit var autoPauseSwitch: SwitchCompat

    private var isImporting = false
    private var loadedPreviewKey = ""

    private val pickVideoLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) {
                importSelectedVideo(uri)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.BLACK),
            navigationBarStyle = SystemBarStyle.dark(Color.BLACK)
        )
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        settings = OrbitSettings(this)
        bindViews()
        applyWindowInsets()
        setupInteractions()
        syncControlsFromSettings()
        refreshUi()
        loadPreviewIfNeeded(force = true)
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun bindViews() {
        previewHost = findViewById(R.id.previewHost)
        previewImage = findViewById(R.id.previewImage)
        emptyState = findViewById(R.id.emptyState)
        captionOverlay = findViewById(R.id.captionOverlay)
        loadingOverlay = findViewById(R.id.loadingOverlay)
        fileNameText = findViewById(R.id.fileNameText)
        fileMetaText = findViewById(R.id.fileMetaText)
        statusDot = findViewById(R.id.statusDot)
        statusText = findViewById(R.id.statusText)
        pickBtn = findViewById(R.id.pickBtn)
        playBtn = findViewById(R.id.playBtn)
        stopBtn = findViewById(R.id.stopBtn)
        volumeSeek = findViewById(R.id.volumeSeek)
        volumeText = findViewById(R.id.volumeText)
        muteRow = findViewById(R.id.muteRow)
        muteSwitch = findViewById(R.id.muteSwitch)
        autoPauseRow = findViewById(R.id.autoPauseRow)
        autoPauseSwitch = findViewById(R.id.autoPauseSwitch)

        previewHost.outlineProvider = ViewOutlineProvider.BACKGROUND
        previewHost.clipToOutline = true
    }

    private fun applyWindowInsets() {
        val container = findViewById<View>(R.id.contentContainer)
        val baseLeft = container.paddingLeft
        val baseTop = container.paddingTop
        val baseRight = container.paddingRight
        val baseBottom = container.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.rootContainer)) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            container.updatePadding(
                left = baseLeft + bars.left,
                top = baseTop + bars.top,
                right = baseRight + bars.right,
                bottom = baseBottom + bars.bottom
            )
            insets
        }
    }

    private fun setupInteractions() {
        val openPicker = View.OnClickListener {
            if (!isImporting) {
                pickVideoLauncher.launch(arrayOf("video/*"))
            }
        }
        pickBtn.setOnClickListener(openPicker)
        previewHost.setOnClickListener(openPicker)

        playBtn.setOnClickListener {
            if (!settings.hasValidVideo() || isImporting) return@setOnClickListener
            if (isOrbitLiveWallpaperActive()) {
                settings.paused = !settings.paused
                refreshUi()
            } else {
                settings.paused = false
                openLiveWallpaperChooser()
            }
        }

        stopBtn.setOnClickListener {
            if (isImporting) return@setOnClickListener
            stopBtn.isEnabled = false
            worker.execute {
                val cleared = runCatching {
                    WallpaperManager.getInstance(applicationContext).clear()
                }.isSuccess
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (cleared) {
                        settings.paused = false
                        Toast.makeText(this, R.string.msg_wallpaper_removed, Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, R.string.err_wallpaper_clear, Toast.LENGTH_SHORT).show()
                    }
                    refreshUi()
                }
            }
        }

        volumeSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                volumeText.text = getString(R.string.volume_percent_fmt, progress)
                if (fromUser) {
                    settings.volume = progress
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        muteRow.setOnClickListener { muteSwitch.toggle() }
        muteSwitch.setOnCheckedChangeListener { _, isChecked ->
            settings.muted = isChecked
            updateVolumeEnabledState()
        }

        autoPauseRow.setOnClickListener { autoPauseSwitch.toggle() }
        autoPauseSwitch.setOnCheckedChangeListener { _, isChecked ->
            settings.autoPause = isChecked
        }
    }

    private fun syncControlsFromSettings() {
        val vol = settings.volume
        volumeSeek.progress = vol
        volumeText.text = getString(R.string.volume_percent_fmt, vol)
        muteSwitch.isChecked = settings.muted
        autoPauseSwitch.isChecked = settings.autoPause
        updateVolumeEnabledState()
    }

    private fun updateVolumeEnabledState() {
        val enabled = !settings.muted
        volumeSeek.isEnabled = enabled
        volumeSeek.alpha = if (enabled) 1f else 0.35f
        volumeText.alpha = if (enabled) 1f else 0.35f
    }

    private fun importSelectedVideo(uri: Uri) {
        setImporting(true)
        worker.execute {
            try {
                val imported = VideoStorage.importVideo(applicationContext, uri)
                val preview = VideoStorage.extractPreview(imported.file.absolutePath)
                if (preview.width <= 0 || preview.height <= 0) {
                    imported.file.delete()
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        setImporting(false)
                        Toast.makeText(this, R.string.err_video_unsupported, Toast.LENGTH_LONG).show()
                        refreshUi()
                    }
                    return@execute
                }
                settings.setVideo(imported.file.absolutePath, imported.displayName)
                VideoStorage.cleanupOldVideos(applicationContext, imported.file.absolutePath)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    loadedPreviewKey = "${imported.file.absolutePath}:${settings.videoVersion}"
                    applyPreview(imported.displayName, preview)
                    setImporting(false)
                    refreshUi()
                }
            } catch (_: Exception) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    setImporting(false)
                    Toast.makeText(this, R.string.err_import_failed, Toast.LENGTH_LONG).show()
                    refreshUi()
                }
            }
        }
    }

    private fun loadPreviewIfNeeded(force: Boolean) {
        if (!settings.hasValidVideo()) {
            loadedPreviewKey = ""
            previewImage.setImageDrawable(null)
            previewImage.visibility = View.GONE
            captionOverlay.visibility = View.GONE
            emptyState.visibility = View.VISIBLE
            return
        }

        val path = settings.videoPath
        val key = "$path:${settings.videoVersion}"
        if (!force && key == loadedPreviewKey) return
        loadedPreviewKey = key

        val displayName = settings.videoName.ifBlank { File(path).name }
        emptyState.visibility = View.GONE
        captionOverlay.visibility = View.VISIBLE
        fileNameText.text = displayName
        fileMetaText.text = ""

        worker.execute {
            val preview = VideoStorage.extractPreview(path)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (loadedPreviewKey == key) {
                    applyPreview(displayName, preview)
                }
            }
        }
    }

    private fun applyPreview(displayName: String, preview: VideoPreview) {
        emptyState.visibility = View.GONE
        captionOverlay.visibility = View.VISIBLE
        fileNameText.text = displayName
        fileMetaText.text = OrbitFormatters.formatVideoMeta(
            preview.width,
            preview.height,
            preview.durationMs
        )
        if (preview.thumbnail != null) {
            previewImage.setImageBitmap(preview.thumbnail)
            previewImage.visibility = View.VISIBLE
        } else {
            previewImage.setImageDrawable(null)
            previewImage.visibility = View.GONE
        }
    }

    private fun setImporting(importing: Boolean) {
        isImporting = importing
        loadingOverlay.visibility = if (importing) View.VISIBLE else View.GONE
        pickBtn.isEnabled = !importing
        refreshUi()
    }

    private fun refreshUi() {
        val hasVideo = settings.hasValidVideo()
        val live = isOrbitLiveWallpaperActive()
        val paused = settings.paused
        val status = OrbitStatus.resolve(hasVideo, live, paused)

        statusText.setText(
            when (status) {
                OrbitStatus.NO_VIDEO -> R.string.status_no_video
                OrbitStatus.OFF -> R.string.status_off
                OrbitStatus.PAUSED -> R.string.status_paused
                OrbitStatus.PLAYING -> R.string.status_playing
            }
        )
        statusDot.setBackgroundResource(
            if (status == OrbitStatus.PLAYING) R.drawable.bg_status_dot_on
            else R.drawable.bg_status_dot_off
        )

        playBtn.setText(
            when {
                !live -> R.string.btn_set_wallpaper
                paused -> R.string.btn_resume
                else -> R.string.btn_pause
            }
        )
        playBtn.isEnabled = hasVideo && !isImporting
        stopBtn.isEnabled = live && !isImporting

        if (!hasVideo) {
            previewImage.setImageDrawable(null)
            previewImage.visibility = View.GONE
            captionOverlay.visibility = View.GONE
            emptyState.visibility = View.VISIBLE
        }
    }

    private fun isOrbitLiveWallpaperActive(): Boolean {
        val wm = WallpaperManager.getInstance(this)
        val serviceName = OrbitWallpaperService::class.java.name
        fun matches(info: android.app.WallpaperInfo?): Boolean =
            info != null && info.packageName == packageName && info.serviceName == serviceName

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return matches(wm.getWallpaperInfo(WallpaperManager.FLAG_SYSTEM)) ||
                matches(wm.getWallpaperInfo(WallpaperManager.FLAG_LOCK))
        }
        return matches(wm.wallpaperInfo)
    }

    private fun openLiveWallpaperChooser() {
        val directIntent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
            putExtra(
                WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                ComponentName(this@MainActivity, OrbitWallpaperService::class.java)
            )
        }
        try {
            startActivity(directIntent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
            } catch (_: Exception) {
                Toast.makeText(this, R.string.err_wallpaper_picker, Toast.LENGTH_LONG).show()
            }
        }
    }
}
