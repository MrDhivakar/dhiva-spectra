package com.dhiva.spectra

import android.telephony.TelephonyManager
import com.dhiva.spectra.core.*
import com.dhiva.spectra.data.Observation
import com.dhiva.spectra.data.ReportWriter
import org.junit.Assert.*
import org.junit.Test

private fun ap(ssid: String, sec: String, bssid: String = "aa:bb", rssi: Int = -50, freq: Int = 2437) =
    WifiObs(ssid, bssid, freq, WifiMath.channel(freq), WifiMath.band(freq), rssi, sec, 0L)

class WifiMathTest {
    @Test fun channels() {
        assertEquals(6, WifiMath.channel(2437)); assertEquals(14, WifiMath.channel(2484))
        assertEquals(36, WifiMath.channel(5180)); assertEquals(1, WifiMath.channel(5955)); assertNull(WifiMath.channel(900))
    }
    @Test fun bands() {
        assertEquals("2.4 GHz", WifiMath.band(2412)); assertEquals("5 GHz", WifiMath.band(5180)); assertEquals("6 GHz", WifiMath.band(5955))
    }
    @Test fun securityParsing() {
        assertEquals("Open", WifiMath.security("[ESS]"))
        assertEquals("WEP", WifiMath.security("[WEP][ESS]"))
        assertEquals("WPA (legacy)", WifiMath.security("[WPA-PSK-TKIP][ESS]"))
        assertEquals("WPA2", WifiMath.security("[WPA2-PSK-CCMP][ESS]"))
        assertEquals("WPA2", WifiMath.security("[RSN-PSK-CCMP][ESS]"))
        assertEquals("WPA3", WifiMath.security("[RSN-SAE-CCMP][ESS]"))
        assertEquals("WPA2/WPA3", WifiMath.security("[RSN-PSK+SAE-CCMP][ESS]"))
        assertEquals("OWE (open, encrypted)", WifiMath.security("[RSN-OWE-CCMP][ESS]"))
    }
    @Test fun qualityClamped() {
        assertEquals(0, WifiMath.quality(-120)); assertEquals(100, WifiMath.quality(-30)); assertEquals(60, WifiMath.quality(-70))
    }
    @Test fun congestionCounts() {
        val c = WifiMath.congestion(listOf(ap("a", "WPA2"), ap("b", "WPA2", "cc"), ap("c", "WPA2", "dd", freq = 5180)))
        assertEquals(2, c[("2.4 GHz" to 6)]); assertEquals(1, c[("5 GHz" to 36)])
    }
}

class SecurityAnalyzerTest {
    @Test fun flagsOpenAndWep() {
        val f = SecurityAnalyzer.wifi(listOf(ap("Cafe", "Open"), ap("Old", "WEP", "x")))
        assertTrue(f.any { it.title.startsWith("Open network") }); assertTrue(f.any { it.severity == Severity.HIGH })
    }
    @Test fun lookalikeNames() {
        val f = SecurityAnalyzer.wifi(listOf(ap("HomeWifi", "WPA2"), ap("H0meWifi", "WPA2", "z")))
        assertTrue(f.any { it.title == "Similar network names" })
    }
    @Test fun mixedSecuritySameSsid() {
        val f = SecurityAnalyzer.wifi(listOf(ap("Net", "WPA2"), ap("Net", "Open", "z")))
        assertTrue(f.any { it.title.startsWith("Mixed security") })
    }
    @Test fun cleanNetworkHasNoFindings() = assertTrue(SecurityAnalyzer.wifi(listOf(ap("Safe", "WPA3"))).isEmpty())
    @Test fun downgradeDetectedOnlyWhenWorse() {
        assertEquals(1, SecurityAnalyzer.cellular("4G", "2G").size)
        assertTrue(SecurityAnalyzer.cellular("3G", "4G").isEmpty())
        assertTrue(SecurityAnalyzer.cellular(null, "4G").isEmpty())
        assertTrue(SecurityAnalyzer.cellular("4G", "Unknown").isEmpty())
        assertTrue(SecurityAnalyzer.cellular("4G", "2G").first().detail.contains("not proof"))
    }
}

class NetTypeTest {
    @Test fun generations() {
        assertEquals("4G", NetType.generation(TelephonyManager.NETWORK_TYPE_LTE))
        assertEquals("5G", NetType.generation(TelephonyManager.NETWORK_TYPE_NR))
        assertEquals("3G", NetType.generation(TelephonyManager.NETWORK_TYPE_HSPA))
        assertEquals("2G", NetType.generation(TelephonyManager.NETWORK_TYPE_EDGE))
        assertEquals("Unknown", NetType.generation(TelephonyManager.NETWORK_TYPE_UNKNOWN))
    }
}

class LatencyTest {
    @Test fun stats() {
        val s = LatencyStats.from(listOf(10L, 20L, null, 30L))
        assertEquals(4, s.sent); assertEquals(3, s.received); assertEquals(25.0, s.lossPercent, 0.001)
        assertEquals(10L, s.minMs); assertEquals(30L, s.maxMs); assertEquals(20.0, s.avgMs!!, 0.001)
    }
    @Test fun allLost() { val s = LatencyStats.from(listOf(null, null)); assertEquals(100.0, s.lossPercent, 0.001); assertNull(s.avgMs) }
    @Test fun empty() = assertEquals(0.0, LatencyStats.from(emptyList()).lossPercent, 0.001)
}

class IpParseTest {
    @Test fun parsesIpwho() {
        val json = """{"success":true,"ip":"203.0.113.9","country":"India","region":"Tamil Nadu","city":"Chennai",
            "timezone":{"id":"Asia/Kolkata"},"connection":{"asn":64500,"isp":"ExampleNet"}}"""
        val i = IpParse.ipwho(json, 5L)!!
        assertEquals("203.0.113.9", i.ip); assertEquals("Chennai", i.city); assertEquals("Asia/Kolkata", i.timezone)
        assertEquals("AS64500", i.asn); assertEquals("ExampleNet", i.isp)
    }
    @Test fun failureAndGarbage() {
        assertNull(IpParse.ipwho("""{"success":false,"message":"nope"}""", 0)); assertNull(IpParse.ipwho("not json", 0))
    }
    @Test fun missingFieldsAreNull() { assertNull(IpParse.ipwho("""{"success":true,"ip":"1.2.3.4"}""", 0)!!.city) }
    @Test fun ipValidation() {
        assertTrue(IpParse.validIp.matches("192.168.1.1")); assertTrue(IpParse.validIp.matches("2001:db8::1"))
        assertFalse(IpParse.validIp.matches("a.com/../x")); assertFalse(IpParse.validIp.matches("1.1.1.1?x=1"))
    }
}

class LanAndRadioTest {
    @Test fun privateRanges() {
        assertTrue(LanMath.isPrivateV4("192.168.0.5")); assertTrue(LanMath.isPrivateV4("10.1.2.3")); assertTrue(LanMath.isPrivateV4("172.20.0.1"))
        assertFalse(LanMath.isPrivateV4("172.32.0.1")); assertFalse(LanMath.isPrivateV4("8.8.8.8")); assertFalse(LanMath.isPrivateV4("fe80::1"))
        assertEquals("192.168.1", LanMath.base24("192.168.1.77"))
    }
    @Test fun rtlSdrIds() {
        assertTrue(RtlSdr.isKnown(0x0bda, 0x2838)); assertFalse(RtlSdr.isKnown(0x1234, 0x5678))
    }
}

class ReportWriterTest {
    @Test fun csvEscapesAndHasHeader() {
        val rows = listOf(Observation(1, 0L, "WIFI", "My, \"Net\"", "aa:bb", -55, "=cmd"))
        val lines = ReportWriter.csv(rows).trim().lines()
        assertEquals("timestamp,source,name,id,rssi,detail", lines[0]); assertEquals(2, lines.size)
        assertTrue(lines[1].contains("\"My, \"\"Net\"\"\"")); assertTrue(lines[1].contains("'=cmd")); assertTrue(lines[1].contains(",-55,"))
    }
    @Test fun emptyHistoryStillHasHeader() = assertEquals(1, ReportWriter.csv(emptyList()).trim().lines().size)
}
