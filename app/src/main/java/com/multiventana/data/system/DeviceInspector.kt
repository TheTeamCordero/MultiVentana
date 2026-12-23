package com.multiventana.data.system

import com.multiventana.domain.model.AppError
import com.multiventana.domain.model.DeviceReport
import com.multiventana.domain.model.Inspection
import com.multiventana.domain.port.DeviceInspector
import com.multiventana.domain.port.ShellExecutor
import com.multiventana.domain.port.ShellResult

/** Interpreta líneas `clave=valor` (lógica pura, testeable en JVM). */
object DeviceReportParser {
    fun parse(text: String): DeviceReport {
        val kv = text.lineSequence()
            .map { it.trim() }
            .filter { '=' in it }
            .associate { it.substringBefore('=') to it.substringAfter('=') }
        return DeviceReport(
            model = kv["model"].orEmpty().ifBlank { "?" },
            android = kv["android"].orEmpty().ifBlank { "?" },
            lowRam = kv["lowram"] == "true",
            multiWindow = kv["mSupportsMultiWindow"]?.toBooleanStrictOrNull(),
            freeform = kv["mSupportsFreeformWindowManagement"]?.toBooleanStrictOrNull(),
        )
    }
}

/** Pregunta al sistema (no a suposiciones) qué permite este equipo y devuelve un informe compartible. */
class ShellDeviceInspector(private val shell: ShellExecutor) : DeviceInspector {
    override fun inspect(): Result<Inspection> = runCatching {
        val r = shell.exec(SCRIPT)
        if (r.exitCode == ShellResult.NO_ACCESS) throw AppError.NoAccess
        // Un informe vacío no sirve: mejor un error con el motivo que unos «?» sin explicación.
        if (r.out.isBlank()) throw AppError.Shell(r.err.ifBlank { "el sistema no respondió" })
        Inspection(DeviceReportParser.parse(r.out), r.out.trim())
    }

    private companion object {
        val SCRIPT = listOf(
            "echo model=\$(getprop ro.product.manufacturer) \$(getprop ro.product.model)",
            "echo android=\$(getprop ro.build.version.release)",
            "echo sdk=\$(getprop ro.build.version.sdk)",
            "echo shell_user=\$(id -un)",
            "echo lowram=\$(getprop ro.config.low_ram)",
            "echo hyperos=\$(getprop ro.mi.os.version.name)\$(getprop ro.miui.ui.version.name)",
            "echo -- funciones",
            "pm list features | grep -E 'multi_window|freeform|secondary_displays|picture_in_picture|split_screen'",
            "echo -- ajustes",
            "for k in enable_freeform_support force_resizable_activities enable_non_resizable_multi_window " +
                "freeform_window_management force_desktop_mode_on_external_displays; " +
                "do echo \$k=\$(settings get global \$k); done",
            "echo -- sistema",
            "dumpsys activity | grep -E 'mSupports(MultiWindow|FreeformWindowManagement|SplitScreenMultiWindow|PictureInPicture|MultiDisplay)='",
            "echo -- recientes",
            "dumpsys activity recents | grep -E 'Recent #' | head -n 3",
            "echo -- root",
            "ls /system/bin/su /system/xbin/su /sbin/su /debug_ramdisk/su 2>/dev/null",
        ).joinToString("; ")
    }
}
