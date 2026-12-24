package com.multiventana.data.system

import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import com.multiventana.domain.model.AppInfo
import com.multiventana.domain.model.Bounds
import com.multiventana.domain.port.WindowController

/**
 * Abre apps con las ventanas libres de Android usando solo APIs de la app: sin ADB, root ni Shizuku.
 * Requiere que el usuario tenga activadas las «ventanas libres» en Opciones de desarrollador;
 * si no, el sistema ignora el modo y abre la app a pantalla completa.
 *
 * [context] devuelve el servicio de accesibilidad cuando está activo (puede abrir apps desde segundo plano).
 */
class IntentWindowController(private val context: () -> Context) : WindowController {

    override fun launchFreeform(app: AppInfo, bounds: Bounds?): Result<Unit> = runCatching {
        start(app, MODE_FREEFORM, bounds, 0)
    }

    override fun launchFullscreen(app: AppInfo): Result<Unit> = runCatching {
        start(app, MODE_FULLSCREEN, null, 0)
    }

    override fun launchAdjacent(app: AppInfo): Result<Unit> = runCatching {
        start(app, null, null, Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
    }

    private fun start(app: AppInfo, mode: Int?, bounds: Bounds?, extraFlags: Int) {
        val component = ComponentName.unflattenFromString(app.component)
            ?: throw IllegalArgumentException(app.component)
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED or extraFlags)
        context().startActivity(intent, options(mode, bounds))
    }

    private fun options(mode: Int?, bounds: Bounds?): Bundle? {
        if (mode == null) return null
        val options = ActivityOptions.makeBasic()
        if (bounds != null) options.launchBounds = Rect(bounds.left, bounds.top, bounds.right, bounds.bottom)
        // El modo de ventana no tiene API pública: se escribe la clave que lee el sistema.
        return options.toBundle().apply { putInt(KEY_WINDOWING_MODE, mode) }
    }

    private companion object {
        const val KEY_WINDOWING_MODE = "android.activity.windowingMode"
        const val MODE_FULLSCREEN = 1
        const val MODE_FREEFORM = 5
    }
}
