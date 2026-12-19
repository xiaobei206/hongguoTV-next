package com.xiaobei206.hongguotvnext

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.xiaobei206.hongguotvnext.cast.sanitizeHandoffTransferId
import com.xiaobei206.hongguotvnext.cast.TvHandoffPayload
import com.xiaobei206.hongguotvnext.cast.parsePlayAckResponse

class TvHandoffProtocolTest {
    @Test
    fun acceptsTheExistingPhoneToTvPlayMessage() {
        val request = JSONObject()
            .put("protocol", 1)
            .put("type", "play")
            .put("transferId", "transfer-123")
            .put("targetDeviceId", "tv-abc")
            .put("seriesId", "series-xyz")
            .put("episode", 7)
            .put("positionMs", 123_456L)
            .toString()

        val decoded = TvHandoffProtocol.parseRequest(request)
        assertEquals("transfer-123", decoded?.transferId)
        assertEquals("tv-abc", decoded?.targetDeviceId)
        assertEquals("series-xyz", decoded?.seriesId)
        assertEquals(7, decoded?.episode)
        assertEquals(123_456L, decoded?.positionMs)
    }

    @Test
    fun rejectsUnsupportedTypesVersionsAndOutOfRangeFields() {
        val valid = JSONObject()
            .put("protocol", 1)
            .put("type", "play")
            .put("transferId", "t")
            .put("seriesId", "s")
            .put("episode", 1)
            .put("positionMs", 0L)

        assertNull(TvHandoffProtocol.parseRequest(JSONObject(valid.toString()).put("type", "pause").toString()))
        assertNull(TvHandoffProtocol.parseRequest(JSONObject(valid.toString()).put("protocol", 2).toString()))
        assertNull(TvHandoffProtocol.parseRequest(JSONObject(valid.toString()).put("episode", 0).toString()))
        assertNull(TvHandoffProtocol.parseRequest(JSONObject(valid.toString()).put("positionMs", -1).toString()))
        assertNull(TvHandoffProtocol.parseRequest(JSONObject(valid.toString()).put("positionMs", TvHandoffProtocol.MAX_POSITION_MS + 1L).toString()))
        assertNull(TvHandoffProtocol.parseRequest(JSONObject(valid.toString()).put("seriesId", "x".repeat(257)).toString()))
        assertNull(TvHandoffProtocol.parseRequest(JSONObject(valid.toString()).put("seriesId", "series" + 10.toChar() + "forged").toString()))
        assertNull(TvHandoffProtocol.parseRequest(JSONObject(valid.toString()).put("transferId", "id" + 0.toChar() + "forged").toString()))
        assertNull(TvHandoffProtocol.parseDeviceInfoRequest(JSONObject().put("protocol", 1).put("type", "device_info").put("transferId", "id" + 0.toChar() + "forged").toString()))
    }

    @Test
    fun rejectsOversizedMessagesAndKeepsReplyFieldNames() {
        assertNull(TvHandoffProtocol.parseRequest("x".repeat(TvHandoffProtocol.MAX_REQUEST_BYTES + 1)))

        val line = TvHandoffProtocol.encodeReply(
            TvHandoffReply("transfer-123", true, "电视已开始播放", "tv-abc")
        )
        assertTrue(line.endsWith("\n"))
        val json = JSONObject(line.trim())
        assertEquals(1, json.getInt("protocol"))
        assertEquals("transfer-123", json.getString("transferId"))
        assertTrue(json.getBoolean("accepted"))
        assertEquals("电视已开始播放", json.getString("message"))
        assertEquals("tv-abc", json.getString("deviceId"))
        assertFalse(json.has("secret"))
    }


    @Test
    fun encodesAndParsesUnifiedDeviceInfoAndEnrichedPlayAck() {
        val infoReq = JSONObject()
            .put("protocol", 1)
            .put("type", "device_info")
            .put("transferId", "probe-42")
            .toString()
        assertEquals("probe-42", TvHandoffProtocol.parseDeviceInfoRequest(infoReq)?.transferId)

        val infoLine = TvHandoffProtocol.encodeDeviceInfoReply(
            TvHandoffDeviceInfoReply(
                transferId = "probe-42",
                accepted = true,
                deviceId = "tv-uuid-1",
                displayName = "客厅电视",
                manufacturer = "TCL",
                model = "75T8G",
                shortCode = "2585",
            ),
        )
        val parsedInfo = com.xiaobei206.hongguotvnext.cast.parseDeviceInfoReply(infoLine.trim(), "probe-42")
        assertEquals("tv-uuid-1", parsedInfo.deviceId)
        assertEquals("客厅电视", parsedInfo.displayName)
        assertEquals("2585", parsedInfo.shortCode)
        assertEquals("tv", parsedInfo.deviceType)
        assertEquals("红果 TV Next", parsedInfo.appName)
        assertFalse(parsedInfo.legacyReply)

        val enrichedPlay = JSONObject()
            .put("protocol", 1)
            .put("type", "play")
            .put("transferId", "tx-99")
            .put("targetDeviceId", "tv-uuid-1")
            .put("seriesId", "s-88")
            .put("seriesTitle", "测试短剧")
            .put("episode", 5)
            .put("positionMs", 83_000L)
            .put("senderName", "REDMI K80 Pro")
            .put("senderDeviceType", "phone")
            .toString()
        val parsedPlay = TvHandoffProtocol.parseRequest(enrichedPlay)
        assertEquals("测试短剧", parsedPlay?.seriesTitle)
        assertEquals("REDMI K80 Pro", parsedPlay?.senderName)
        assertEquals("phone", parsedPlay?.senderDeviceType)

        val ackLine = TvHandoffProtocol.encodeReply(
            TvHandoffReply(
                transferId = "tx-99",
                accepted = true,
                message = "客厅电视 已开始播放《测试短剧》第 5 集 (01:23)",
                deviceId = "tv-uuid-1",
                state = "playing",
                displayName = "客厅电视",
                seriesId = "s-88",
                seriesTitle = "测试短剧",
                episode = 5,
                positionMs = 83_000L,
            ),
        )
        val ackJson = JSONObject(ackLine.trim())
        assertEquals("play_ack", ackJson.getString("type"))
        assertEquals("playing", ackJson.getString("state"))
        assertEquals("测试短剧", ackJson.getString("seriesTitle"))
        assertEquals(83_000L, ackJson.getLong("positionMs"))
    }

@Test
    fun webDeviceInfoTransferIdIsTrimmedBoundedAndControlFree() {
        val raw = "  transfer" + 10.toChar() + "id  "
        assertEquals("transferid", sanitizeHandoffTransferId(raw))
        assertEquals(80, sanitizeHandoffTransferId("x".repeat(100)).length)
    }
    @Test
    fun clampsTailHandoffPositionAwayFromImmediateEof() {
        assertEquals(0.0, com.xiaobei206.hongguotvnext.cast.clampHandoffPositionSeconds(Double.NaN, 120.0), 0.0)
        assertEquals(42.5, com.xiaobei206.hongguotvnext.cast.clampHandoffPositionSeconds(42.5, 120.0), 0.001)
        assertEquals(118.0, com.xiaobei206.hongguotvnext.cast.clampHandoffPositionSeconds(119.5, 120.0), 0.001)
        assertEquals(118.0, com.xiaobei206.hongguotvnext.cast.clampHandoffPositionSeconds(125.0, 120.0), 0.001)
        assertEquals(1.0, com.xiaobei206.hongguotvnext.cast.clampHandoffPositionSeconds(1.0, 1.5), 0.001)
    }


    @Test
    fun playAckValidatesEnvelopeAndDoesNotTreatDuplicateAsSuccess() {
        val payload = TvHandoffPayload(seriesId = "s-1", episode = 3, positionMs = 5_000L)
        assertEquals("android-tv", payload.toJson("tx-1", "phone-1").getString("senderPlatform"))

        val duplicateLine = JSONObject()
            .put("protocol", 1)
            .put("type", "play_ack")
            .put("transferId", "tx-1")
            .put("deviceId", "phone-1")
            .put("accepted", true)
            .put("state", "duplicate")
            .toString()
        val parsed = parsePlayAckResponse(
            line = duplicateLine,
            expectedTransferId = "tx-1",
            expectedDeviceId = "phone-1",
            fallbackDisplayName = "iPhone 13 Pro Max",
            fallbackDeviceType = "phone",
            payload = payload,
            peerLabel = "手机",
        )
        assertFalse(parsed.accepted)
        assertEquals("duplicate", parsed.state)

        assertTrue(runCatching {
            parsePlayAckResponse(
                line = JSONObject(duplicateLine).put("type", "device_info_ack").toString(),
                expectedTransferId = "tx-1",
                expectedDeviceId = "phone-1",
                fallbackDisplayName = "phone",
                fallbackDeviceType = "phone",
                payload = payload,
                peerLabel = "手机",
            )
        }.isFailure)
        assertTrue(runCatching {
            parsePlayAckResponse(
                line = JSONObject(duplicateLine).put("protocol", 2).toString(),
                expectedTransferId = "tx-1",
                expectedDeviceId = "phone-1",
                fallbackDisplayName = "phone",
                fallbackDeviceType = "phone",
                payload = payload,
                peerLabel = "手机",
            )
        }.isFailure)
    }

}
