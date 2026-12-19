package com.xiaobei206.hongguotvnext

import com.xiaobei206.hongguotvnext.cast.hydrationFallbackLabel
import com.xiaobei206.hongguotvnext.cast.selectPreferredNsdHostAddress
import java.net.Inet6Address
import java.net.InetAddress

import com.xiaobei206.hongguotvnext.cast.RelayDeviceNames
import com.xiaobei206.hongguotvnext.cast.isExpectedHandoffResponder
import com.xiaobei206.hongguotvnext.cast.isSelfHandoffService
import com.xiaobei206.hongguotvnext.cast.parseLegacyHandoffIdentityReply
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

    @Test
    fun selfServiceDetectionWorksWhenAndroid6DropsTxtRecords() {
        assertTrue(
            isSelfHandoffService(
                deviceType = "tv",
                resolvedDeviceId = "",
                serviceName = "hongguoTV-2585",
                selfDeviceId = "uuid-tv-self",
                selfServiceName = "hongguoTV-2585",
            ),
        )
        assertFalse(
            isSelfHandoffService(
                deviceType = "phone",
                resolvedDeviceId = "",
                serviceName = "kaixinguo-476defc5",
                selfDeviceId = "uuid-tv-self",
                selfServiceName = "hongguoTV-2585",
            ),
        )
    }

    @Test
    fun responderVerificationAllowsUnavailableExpectedIdButStillRejectsKnownMismatch() {
        assertTrue(isExpectedHandoffResponder("", "real-phone-uuid"))
        assertTrue(isExpectedHandoffResponder("real-phone-uuid", "real-phone-uuid"))
        assertTrue(isExpectedHandoffResponder("real-phone-uuid", ""))
        assertFalse(isExpectedHandoffResponder("phone-a-uuid", "phone-b-uuid"))
    }

    @Test
    fun emptyTxtPhoneFallsBackToServiceNameAndHostInsteadOfDuplicatePhoneLabel() {
        val name = RelayDeviceNames.discoveredDisplayName(
            label = "",
            manufacturer = "",
            model = "",
            isPhone = true,
            serviceName = "kaixinguo-476defc5",
        )
        val detail = RelayDeviceNames.detail(
            displayName = name,
            manufacturer = "",
            model = "",
            shortCode = "",
            isPhone = true,
            host = "192.168.60.24",
        )
        assertEquals("开心果 (476defc5)", name)
        assertEquals("192.168.60.24", detail)
    }

    @Test
    fun identityProbeReplyMustEchoRequestIdAndContainRealDeviceId() {
        val reply = org.json.JSONObject()
            .put("protocol", 1)
            .put("type", "play_ack")
            .put("transferId", "probe-123")
            .put("deviceId", "real-phone-uuid")
            .put("accepted", false)
            .put("message", "接力请求无效")
            .toString()
        assertEquals("real-phone-uuid", parseLegacyHandoffIdentityReply(reply, "probe-123"))
        assertTrue(runCatching { parseLegacyHandoffIdentityReply(reply, "wrong-probe") }.isFailure)
        val missingIdentity = org.json.JSONObject(reply).put("deviceId", "").toString()
        assertTrue(runCatching { parseLegacyHandoffIdentityReply(missingIdentity, "probe-123") }.isFailure)
    }


@Test
    fun addressSelectionKeepsLinkLocalIpv6ScopeAndPrefersIpv4() {
        val linkLocal = Inet6Address.getByAddress(
            null,
            byteArrayOf(0xfe.toByte(), 0x80.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1),
            7,
        )
        assertTrue(selectPreferredNsdHostAddress(listOf(linkLocal))!!.endsWith("%7"))
        assertEquals(
            "192.168.1.24",
            selectPreferredNsdHostAddress(listOf(linkLocal, InetAddress.getByName("192.168.1.24"))),
        )
    }

    @Test
    fun fallbackServiceLabelDoesNotOverrideTcpResolvedPhoneModel() {
        assertEquals(
            "",
            hydrationFallbackLabel(
                initialDisplayName = "开心果 (476defc5)",
                initialServiceName = "kaixinguo-476defc5",
                initialModel = "",
                initialInfoHydrated = false,
                mergedModel = "24122RKC7C",
            ),
        )
    }

    @Test
    fun debugPresetsAndIphone17MappingStayConsistent() {
        assertEquals("iPhone 17 Pro Max", RelayDeviceNames.readableModelName("iPhone18,2"))
        assertEquals(DebugVerbosity.DETAILED, DebugPreset.PLAYBACK_DECODE.verbosity)
        assertEquals(setOf(DebugCategory.PLAYBACK), DebugPreset.PLAYBACK_DECODE.categories)
        assertEquals(DebugVerbosity.DETAILED, DebugPreset.HANDOFF_DEBUG.verbosity)
        assertEquals(setOf(DebugCategory.HANDOFF), DebugPreset.HANDOFF_DEBUG.categories)
        assertEquals(40, DebugVerbosity.COMPACT.exportLimitPerCategory)
        assertEquals(250, DebugVerbosity.DETAILED.exportLimitPerCategory)
    }

    @Test
    fun reportByteBudgetPreservesRecentLogsAcrossSelectedCategories() {
        val oldPlayback = "2026-01-01 00:00:00.000 [播放] old-playback"
        val oldHandoff = "2026-01-01 00:00:00.001 [局域网接力] old-handoff"
        val newPlayback = "2026-01-01 00:00:00.002 [播放] new-playback"
        val newHandoff = "2026-01-01 00:00:00.003 [局域网接力] new-handoff"
        val selected = DebugCenter.keepRecentLogsBalancedByCategory(
            logs = listOf(oldPlayback, oldHandoff, newPlayback, newHandoff),
            categories = setOf(DebugCategory.PLAYBACK, DebugCategory.HANDOFF),
            totalByteBudget = 120,
        )
        assertEquals(listOf(newPlayback, newHandoff), selected)
    }

}
