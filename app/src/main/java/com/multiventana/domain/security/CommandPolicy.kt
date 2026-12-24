package com.multiventana.domain.security

/**
 * Lista permitida de comandos de shell. Cualquier cosa que no sea lectura/diagnóstico o uno de los
 * ajustes de ventanas aprobados se rechaza ANTES de llegar al teléfono. Lógica pura y testeable.
 */
object CommandPolicy {
    private const val MAX_LENGTH = 4_000

    /** Lo único con lo que puede empezar un comando. */
    private val ALLOWED_START = listOf(
        "echo ", "getprop ", "dumpsys ", "am start ", "am task ", "am force-stop ",
        "settings ", "pm list ", "wm ", "id ", "cmd activity ", "ls ",
    )

    /** Palabras que jamás deben aparecer como comando (destructivas, de arranque, de seguridad o de red). */
    private val FORBIDDEN = Regex(
        """(?:^|[\s;&|(`])(?:rm|rmdir|mv|dd|mkfs|mount|umount|reboot|shutdown|su|setprop|chmod|chown|""" +
            """kill|killall|wipe|format|fastboot|svc|install|uninstall|sh|bash|eval|curl|wget|nc)(?=$|[\s;&|)`])""",
    )

    private val SETTINGS_WRITE_ANY = Regex("""\bsettings\s+(?:put|delete)\b""")
    private val SETTINGS_WRITE_OK = Regex(
        """settings (?:put|delete) global (?:enable_freeform_support|force_resizable_activities|""" +
            """enable_non_resizable_multi_window|freeform_window_management)(?: [01])?""",
    )
    private val PM_NOT_LIST = Regex("""\bpm\s+(?!list\b)""")
    private val FORCE_STOP = Regex("""am force-stop '?[A-Za-z0-9_.]+'?""")

    private const val GRANT_OVERLAY = "cmd appops set com.multiventana SYSTEM_ALERT_WINDOW allow"

    fun isAllowed(command: String): Boolean {
        val c = command.trim()
        if (c.isEmpty() || c.length > MAX_LENGTH) return false
        if (ALLOWED_START.none { c.startsWith(it) }) return false
        if (FORBIDDEN.containsMatchIn(c)) return false
        if ("appops" in c) return c == GRANT_OVERLAY
        if (PM_NOT_LIST.containsMatchIn(c)) return false
        if (SETTINGS_WRITE_ANY.containsMatchIn(c)) return SETTINGS_WRITE_OK.matches(c)
        if (c.startsWith("am force-stop ")) return FORCE_STOP.matches(c)
        return true
    }
}
