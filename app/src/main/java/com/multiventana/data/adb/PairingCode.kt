package com.multiventana.data.adb

/**
 * Interpreta lo que se escribe en la notificación: "123456" o, opcionalmente, "123456 40001"
 * (código + puerto que muestra la pantalla de vinculación, por si el sistema no lo anuncia por mDNS).
 */
object PairingCode {
    private val FORMAT = Regex("""^\s*(\d{6})(?:\D+(\d{2,5}))?\s*$""")

    fun parse(text: String): Pair<String, Int?> {
        val m = FORMAT.matchEntire(text) ?: return text.trim() to null
        val port = m.groupValues[2].toIntOrNull()?.takeIf { it in 1..65535 }
        return m.groupValues[1] to port
    }
}
