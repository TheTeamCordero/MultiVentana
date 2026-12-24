package com.multiventana.data.system

import android.content.Context
import android.content.Intent
import com.multiventana.domain.model.AppInfo
import com.multiventana.domain.port.ShellExecutor

/** Pantalla completa y pantalla dividida. Bloqueante: llamar fuera del hilo principal. */
class ModeLauncher(private val ctx: Context, private val shell: ShellExecutor) {
    fun fullscreen(app: AppInfo) {
        val component = "'" + app.component.replace("'", "'\\''") + "'"
        val r = shell.exec(
            "am start --windowingMode 1 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n $component",
        )
        check(r.ok) { r.err.ifBlank { r.out } }
    }

    /** La app que estaba delante pasa arriba y [app] ocupa la otra mitad. */
    fun split(app: AppInfo) {
        val focus = shell.exec("dumpsys activity activities | grep -E 'ResumedActivity'").out
        val current = DumpsysParser.parseFocused(focus)
        val home = ctx.packageManager
            .resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            ?.activityInfo?.packageName
        check(current != null && current.packageName !in setOf(app.packageName, home, ctx.packageName)) {
            "Abre primero otra app y luego elige la segunda"
        }
        // Mover una tarea que ya está dividida puede cerrar la interfaz del sistema: se evita.
        val tasks = DumpsysParser.parseTasks(shell.exec("dumpsys activity activities | grep -E 'Task\\{'").out)
        check(tasks.none { it.id == current.id && it.mode == "multi-window" }) { "Esa app ya está en pantalla dividida" }
        fullscreen(app)
        Thread.sleep(600)
        val r = shell.exec("dumpsys activity service SystemUIService WMShell splitscreen moveToSideStage ${current.id} 0")
        check(r.ok && "Error" !in r.out && "Exception" !in r.out) { "Este teléfono no permitió dividir la pantalla" }
    }
}
