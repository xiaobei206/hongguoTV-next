package com.xiaobei206.hongguotvnext

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneDiagnosticClientTest {
    @Test
    fun rememberedSuccessfulHandoffPhoneIsFirst() {
        val other = DiagnosticPhone("kaixinguo-diag-a", "192.168.1.30", 32001)
        val recent = DiagnosticPhone("kaixinguo-diag-z", "192.168.1.21", 32002)

        val result = prioritizeDiagnosticPhones(listOf(other, recent), "192.168.1.21")

        assertEquals(listOf(recent, other), result)
    }

    @Test
    fun staleRememberedAddressFallsBackToDeterministicFullScanOrder() {
        val second = DiagnosticPhone("kaixinguo-diag-b", "192.168.1.32", 32002)
        val first = DiagnosticPhone("kaixinguo-diag-a", "192.168.1.31", 32001)

        val result = prioritizeDiagnosticPhones(listOf(second, first), "192.168.1.99")

        assertEquals(listOf(first, second), result)
        assertFalse(result.any { sameDiagnosticHost(it.host, "192.168.1.99") })
    }

    @Test
    fun hostComparisonIgnoresIpv6ScopeSuffixAndBrackets() {
        assertTrue(sameDiagnosticHost("[fe80::1234%wlan0]", "fe80::1234"))
    }

    @Test
    fun comparesIpv4MappedIpv6ToPlainIpv4() {
        assertTrue(sameDiagnosticHost("::ffff:192.168.1.21", "192.168.1.21"))
    }

    @Test
    fun withoutRememberedAddressAllPhonesRemainAvailable() {
        val phones = listOf(
            DiagnosticPhone("b", "192.168.1.2", 32002),
            DiagnosticPhone("a", "192.168.1.3", 32001),
        )

        val result = prioritizeDiagnosticPhones(phones, null)

        assertEquals(2, result.size)
        assertEquals(listOf("a", "b"), result.map { it.serviceName })
    }
}
