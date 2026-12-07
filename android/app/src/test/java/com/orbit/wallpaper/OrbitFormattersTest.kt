package com.orbit.wallpaper

import org.junit.Assert.assertEquals
import org.junit.Test

class OrbitFormattersTest {

    @Test
    fun formatDuration_formatsSubHourAndHourDurations() {
        assertEquals("0:00", OrbitFormatters.formatDuration(0L))
        assertEquals("0:00", OrbitFormatters.formatDuration(-500L))
        assertEquals("0:45", OrbitFormatters.formatDuration(45_000L))
        assertEquals("12:05", OrbitFormatters.formatDuration(725_000L))
        assertEquals("1:02:03", OrbitFormatters.formatDuration(3_723_000L))
    }

    @Test
    fun formatVideoMeta_combinesDimensionsAndDuration() {
        assertEquals("1920 × 1080  ·  0:30", OrbitFormatters.formatVideoMeta(1920, 1080, 30_000L))
        assertEquals("1080 × 1920", OrbitFormatters.formatVideoMeta(1080, 1920, 0L))
        assertEquals("2:15", OrbitFormatters.formatVideoMeta(0, 0, 135_000L))
        assertEquals("", OrbitFormatters.formatVideoMeta(0, 0, 0L))
    }

    @Test
    fun clampVolume_boundsWithinZeroToHundred() {
        assertEquals(0, OrbitFormatters.clampVolume(-10))
        assertEquals(0, OrbitFormatters.clampVolume(0))
        assertEquals(40, OrbitFormatters.clampVolume(40))
        assertEquals(100, OrbitFormatters.clampVolume(100))
        assertEquals(100, OrbitFormatters.clampVolume(250))
    }

    @Test
    fun sanitizeExtension_allowsVideoExtensionsAndFallsBackToMp4() {
        assertEquals("mp4", OrbitFormatters.sanitizeExtension("space.MP4"))
        assertEquals("webm", OrbitFormatters.sanitizeExtension("loop.webm"))
        assertEquals("mkv", OrbitFormatters.sanitizeExtension("orbit.clip.mkv"))
        assertEquals("mp4", OrbitFormatters.sanitizeExtension("malicious.exe"))
        assertEquals("mp4", OrbitFormatters.sanitizeExtension("noext"))
        assertEquals("mp4", OrbitFormatters.sanitizeExtension(null))
    }

    @Test
    fun statusResolve_coversAllWallpaperStates() {
        assertEquals(OrbitStatus.NO_VIDEO, OrbitStatus.resolve(hasVideo = false, isLiveWallpaper = false, isPaused = false))
        assertEquals(OrbitStatus.NO_VIDEO, OrbitStatus.resolve(hasVideo = false, isLiveWallpaper = true, isPaused = false))
        assertEquals(OrbitStatus.OFF, OrbitStatus.resolve(hasVideo = true, isLiveWallpaper = false, isPaused = false))
        assertEquals(OrbitStatus.PAUSED, OrbitStatus.resolve(hasVideo = true, isLiveWallpaper = true, isPaused = true))
        assertEquals(OrbitStatus.PLAYING, OrbitStatus.resolve(hasVideo = true, isLiveWallpaper = true, isPaused = false))
    }
}
