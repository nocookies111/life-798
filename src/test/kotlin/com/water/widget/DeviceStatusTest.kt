package com.water.widget

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DeviceStatusTest {
    @Test fun statusClassificationMatchesOfficialDeviceStatus() {
        assertTrue(DeviceStatus.isInUse(DeviceStatus.ON))
        assertTrue(DeviceStatus.isInUse(DeviceStatus.PREPARE))
        assertTrue(DeviceStatus.isInUse(DeviceStatus.WORK))
        assertTrue(DeviceStatus.isInUse(DeviceStatus.FLUSH))
        assertFalse(DeviceStatus.isInUse(DeviceStatus.LOCKED))
        assertFalse(DeviceStatus.isInUse(DeviceStatus.OFF))
        assertFalse(DeviceStatus.isInUse(null))

        assertTrue(DeviceStatus.isStandby(DeviceStatus.LOCKED))
        assertFalse(DeviceStatus.isStandby(DeviceStatus.WORK))
        assertFalse(DeviceStatus.isStandby(null))

        assertTrue(DeviceStatus.isAbnormal(DeviceStatus.ERROR))
        assertTrue(DeviceStatus.isAbnormal(DeviceStatus.FORCE_LOCKED))
        assertFalse(DeviceStatus.isAbnormal(DeviceStatus.LOCKED))
    }

    private fun envelope(did: String, status: Int?, network: Int? = 1): JSONObject {
        val device = JSONObject().put("id", did)
        if (status != null) device.put("gene", JSONObject().put("status", status))
        if (network != null) device.put("status", network)
        return JSONObject()
            .put("code", 0)
            .put("data", JSONObject().put("device", device))
    }

    @Test fun parseReadsBusinessStatusFromGene() {
        val snapshot = DeviceStatusParser.parse(envelope("dev-a", DeviceStatus.WORK), "dev-a")
        assertNotNull(snapshot)
        assertEquals("dev-a", snapshot!!.id)
        assertEquals(DeviceStatus.WORK, snapshot.status)
        assertEquals(1, snapshot.networkStatus)
    }

    @Test fun parseTreatsLockedAsStandbyAndKeepsMissingStatusNull() {
        assertEquals(DeviceStatus.LOCKED, DeviceStatusParser.parse(envelope("dev-a", DeviceStatus.LOCKED), "dev-a")!!.status)
        val noGene = DeviceStatusParser.parse(envelope("dev-a", null), "dev-a")
        assertNotNull(noGene)
        assertNull(noGene!!.status)
    }

    @Test fun parseRejectsWrongDeviceAndErrorEnvelope() {
        assertNull(DeviceStatusParser.parse(envelope("dev-b", DeviceStatus.WORK), "dev-a"))
        assertNull(DeviceStatusParser.parse(JSONObject().put("code", -99).put("msg", "expired"), "dev-a"))
        assertNull(DeviceStatusParser.parse(null, "dev-a"))
        assertNull(DeviceStatusParser.parse(JSONObject().put("code", 0), "dev-a"))
    }

    @Test fun parseIgnoresNetworkOnlyStatusToAvoidFalseIdle() {
        // 设备详情只有 network status、没有 gene 时，业务状态必须保持未知，
        // 否则 1（在线）会被误判为"已启动"并触发错误的结束判定。
        val snapshot = DeviceStatusParser.parse(envelope("dev-a", null, 1), "dev-a")
        assertNotNull(snapshot)
        assertNull(snapshot!!.status)
    }
}
