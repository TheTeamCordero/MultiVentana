package com.multiventana.ui

import android.app.Activity
import android.widget.Toast
import com.multiventana.R
import com.multiventana.di.AppContainer
import com.multiventana.domain.model.AppInfo
import com.multiventana.domain.model.LayoutSpec
import com.multiventana.domain.port.AccessState
import com.multiventana.ui.kit.toMessage

/** Orquesta el lanzamiento: comprueba acceso, despeja la pantalla y abre las ventanas. */
class LaunchFlow(private val activity: Activity, private val c: AppContainer) {

    fun start(spec: LayoutSpec, apps: List<AppInfo>) {
        if (c.access.state() == AccessState.NEEDS_PERMISSION) {
            Toast.makeText(activity, R.string.err_no_access, Toast.LENGTH_LONG).show()
            return
        }
        // Enviar esta app al fondo para que las ventanas se abran sobre el escritorio.
        activity.moveTaskToBack(true)
        c.runner.run({
            Thread.sleep(SETTLE_MS)
            c.launchLayout(spec, apps).getOrThrow()
        }) { result ->
            result.onFailure { Toast.makeText(activity, it.toMessage(activity), Toast.LENGTH_LONG).show() }
        }
    }

    /** Abre una sola app como ventana flotante. */
    fun startApp(app: AppInfo) {
        if (c.access.state() == AccessState.NEEDS_PERMISSION) {
            Toast.makeText(activity, R.string.err_no_access, Toast.LENGTH_LONG).show()
            return
        }
        activity.moveTaskToBack(true)
        c.runner.run({
            Thread.sleep(SETTLE_MS)
            c.launchApp(app).getOrThrow()
        }) { result ->
            result.onFailure { Toast.makeText(activity, it.toMessage(activity), Toast.LENGTH_LONG).show() }
        }
    }

    private companion object {
        const val SETTLE_MS = 250L
    }
}
