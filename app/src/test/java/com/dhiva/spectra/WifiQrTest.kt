package com.dhiva.spectra

import com.dhiva.spectra.core.*
import org.junit.Assert.*
import org.junit.Test

class WifiQrTest {
    private fun ok(t: String) = (WifiQr.parse(t) as QrParse.Ok).config

    @Test fun parsesStandardWpa() {
        val c = ok("WIFI:T:WPA;S:HomeNet;P:secret123;;")
        assertEquals("HomeNet", c.ssid); assertEquals("secret123", c.password); assertEquals(QrSecurity.WPA, c.security); assertFalse(c.hidden)
    }
    @Test fun parsesHiddenAndOrderIndependent() {
        val c = ok("WIFI:S:Cafe;H:true;P:pw123456;T:WPA2;;")
        assertTrue(c.hidden); assertEquals("Cafe", c.ssid); assertEquals(QrSecurity.WPA, c.security)
    }
    @Test fun parsesOpenAndWpa3AndWep() {
        assertEquals(QrSecurity.OPEN, ok("WIFI:T:nopass;S:Free;;").security)
        assertNull(ok("WIFI:T:nopass;S:Free;;").password)
        assertEquals(QrSecurity.SAE, ok("WIFI:T:SAE;S:N;P:abc;;").security)
        assertEquals(QrSecurity.WEP, ok("WIFI:T:WEP;S:N;P:12345;;").security)
    }
    @Test fun handlesEscapes() {
        val c = ok("""WIFI:T:WPA;S:My\;Net\:1;P:pa\\ss\"word;;""")
        assertEquals("My;Net:1", c.ssid); assertEquals("pa\\ss\"word", c.password)
    }
    @Test fun rejectsInvalid() {
        assertTrue(WifiQr.parse("https://example.com") is QrParse.Invalid)
        assertTrue(WifiQr.parse("WIFI:T:WPA;P:x;;") is QrParse.Invalid)          // no SSID
        assertTrue(WifiQr.parse("WIFI:T:WPA;S:Net;;") is QrParse.Invalid)        // secured but no password
        assertTrue(WifiQr.parse("WIFI:T:FOO;S:Net;P:x;;") is QrParse.Invalid)    // unknown type
        assertTrue(WifiQr.parse("") is QrParse.Invalid)
    }
    @Test fun roundTrip() {
        val cfg = WifiQrConfig("We;ird,\"SSID\":", "p;a,s:s\\", QrSecurity.WPA, true)
        assertEquals(cfg, ok(WifiQr.encode(cfg)))
        val open = WifiQrConfig("Free", null, QrSecurity.OPEN, false)
        assertEquals(open, ok(WifiQr.encode(open)))
        assertEquals("WIFI:T:nopass;S:Free;;", WifiQr.encode(open))
    }
    @Test fun validation() {
        assertNotNull(WifiQr.validate(WifiQrConfig("", "12345678", QrSecurity.WPA, false)))
        assertNotNull(WifiQr.validate(WifiQrConfig("N", "short", QrSecurity.WPA, false)))
        assertNotNull(WifiQr.validate(WifiQrConfig("x".repeat(33), "12345678", QrSecurity.WPA, false)))
        assertNull(WifiQr.validate(WifiQrConfig("N", "12345678", QrSecurity.WPA, false)))
        assertNull(WifiQr.validate(WifiQrConfig("N", null, QrSecurity.OPEN, false)))
    }
}
