package com.dhiva.spectra.core

enum class QrSecurity(val label: String) { WPA("WPA/WPA2"), SAE("WPA3 (SAE)"), WEP("WEP"), OPEN("Open") }

data class WifiQrConfig(val ssid: String, val password: String?, val security: QrSecurity, val hidden: Boolean)

sealed class QrParse {
    data class Ok(val config: WifiQrConfig) : QrParse()
    data class Invalid(val reason: String) : QrParse()
}

/** Standard Wi-Fi QR payload: WIFI:T:<WPA|WEP|nopass>;S:<ssid>;P:<password>;H:<true|false>;; */
object WifiQr {
    private const val ESCAPED = "\\;,:\""

    fun escape(s: String): String = buildString { s.forEach { if (it in ESCAPED) append('\\'); append(it) } }

    fun encode(c: WifiQrConfig): String = buildString {
        append("WIFI:T:").append(when (c.security) { QrSecurity.WPA -> "WPA"; QrSecurity.SAE -> "SAE"; QrSecurity.WEP -> "WEP"; QrSecurity.OPEN -> "nopass" }).append(';')
        append("S:").append(escape(c.ssid)).append(';')
        if (c.security != QrSecurity.OPEN && !c.password.isNullOrEmpty()) append("P:").append(escape(c.password)).append(';')
        if (c.hidden) append("H:true;")
        append(';')
    }

    /** Null when the config is acceptable, otherwise a user-readable problem. */
    fun validate(c: WifiQrConfig): String? = when {
        c.ssid.isBlank() -> "Enter the network name (SSID)."
        c.ssid.toByteArray().size > 32 -> "An SSID can be at most 32 bytes."
        c.security == QrSecurity.WPA && (c.password?.length ?: 0) !in 8..63 -> "WPA passwords must be 8 to 63 characters."
        c.security == QrSecurity.SAE && (c.password?.length ?: 0) !in 1..63 -> "Enter a WPA3 password (up to 63 characters)."
        c.security == QrSecurity.WEP && c.password.isNullOrEmpty() -> "Enter the WEP key."
        else -> null
    }

    fun parse(text: String): QrParse {
        val t = text.trim()
        if (!t.startsWith("WIFI:", ignoreCase = true)) return QrParse.Invalid("This QR code is not a Wi-Fi configuration code.")
        val fields = mutableMapOf<String, String>()
        val cur = StringBuilder()
        var esc = false
        fun flush() {
            val s = cur.toString(); cur.clear()
            val i = indexOfUnescapedColon(s)
            if (i > 0) fields.putIfAbsent(s.substring(0, i).uppercase(), unescape(s.substring(i + 1)))
        }
        for (ch in t.substring(5)) {
            when {
                esc -> { cur.append('\\').append(ch); esc = false }
                ch == '\\' -> esc = true
                ch == ';' -> flush()
                else -> cur.append(ch)
            }
        }
        if (cur.isNotEmpty()) flush()
        val ssid = fields["S"].orEmpty()
        if (ssid.isEmpty()) return QrParse.Invalid("The Wi-Fi QR code has no network name.")
        val pass = fields["P"]?.takeIf { it.isNotEmpty() }
        val sec = when (fields["T"]?.uppercase()) {
            "WPA", "WPA2", "WPA/WPA2", "WPA2-EAP" -> QrSecurity.WPA
            "SAE", "WPA3" -> QrSecurity.SAE
            "WEP" -> QrSecurity.WEP
            "NOPASS", "", null -> if (pass == null) QrSecurity.OPEN else QrSecurity.WPA
            else -> return QrParse.Invalid("Unsupported security type: ${fields["T"]}.")
        }
        if (sec != QrSecurity.OPEN && pass == null) return QrParse.Invalid("The QR code names a secured network but contains no password.")
        return QrParse.Ok(WifiQrConfig(ssid, pass, sec, fields["H"].equals("true", ignoreCase = true)))
    }

    private fun indexOfUnescapedColon(s: String): Int {
        var esc = false
        s.forEachIndexed { i, c -> if (esc) esc = false else if (c == '\\') esc = true else if (c == ':') return i }
        return -1
    }

    private fun unescape(s: String): String = buildString {
        var esc = false
        for (c in s) { if (esc) { append(c); esc = false } else if (c == '\\') esc = true else append(c) }
    }
}
