package com.xiaobei206.hongguotvnext

import com.xiaobei206.hongguotvnext.playback.PlaybackDiagnostics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class DiagnosticsImprovementTest {
    @Test
    fun logTimestampAlwaysIncludesFixedThreeDigitMillisecondsAndOffset() {
        val exactSecond = Instant.parse("2026-12-17T12:54:05Z")
        val formatted = DebugCenter.formatLogTimestamp(exactSecond, ZoneOffset.ofHours(8))
        assertEquals("2026-12-17T20:54:05.000+08:00", formatted)
    }

    @Test
    fun parseLogTimestampSortsWholeSecondsFractionalUtcAndLocalOffsetsChronologically() {
        val lines = listOf(
            "2026-12-17T12:54:05.120Z [播放] third",
            "2026-12-17T12:54:05Z [播放] first",
            "2026-12-17T20:54:05.050+08:00 [应用 / SDK / 数据] second",
        )
        val sorted = lines.sortedBy { DebugCenter.parseLogTimestampMillis(it) ?: Long.MAX_VALUE }
        assertTrue(sorted[0].endsWith("first"))
        assertTrue(sorted[1].endsWith("second"))
        assertTrue(sorted[2].endsWith("third"))
    }

    @Test
    fun shortFingerprintIsStableBoundedAndNonSensitive() {
        val raw = "550e8400-e29b-41d4-a716-446655440000"
        val fp = DebugCenter.shortFingerprint(raw)
        assertEquals(6, fp.length)
        assertEquals(fp, DebugCenter.shortFingerprint(raw))
        assertNotEquals(fp, DebugCenter.shortFingerprint("550e8400-e29b-41d4-a716-446655440001"))
        assertFalse(raw.contains(fp))
        assertEquals("none", DebugCenter.shortFingerprint("  "))
        assertEquals("none", DebugCenter.shortFingerprint(null))
    }

    @Test
    fun compactPlaybackSnapshotAvoidsDumpingRawSampleArray() {
        val samples = List(80) { if (it == 10) 4096L else if (it == 20) 8192L else 0L }
        val snapshot = PlaybackDiagnostics.Snapshot(
            connectionSpeedBps = 1_200_000L,
            networkSamples = samples,
            networkBytesLast20Seconds = 12_288L,
            networkActive = false,
            videoCodec = "hvc1.1.6.L186",
            audioCodec = "mp4a.40.2",
            decoderName = "OMX.MS.HEVC.Decoder",
            decoderHardware = true,
            width = 1920,
            height = 1080,
            frameRate = 30.0f,
            bitrate = 438_893,
            droppedFrames = 3L,
        )
        val summary = snapshot.compactSummary()
        assertTrue(summary.contains("activeBuckets=2/80"))
        assertTrue(summary.contains("peakBucketBytes=8192"))
        assertTrue(summary.contains("decoder=OMX.MS.HEVC.Decoder(hw=true)"))
        assertFalse(summary.contains("[0, 0, 0"))
    }
}
