package com.multiventana.ui

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import com.multiventana.di.App
import com.multiventana.domain.port.AccessState

fun Context.isLowRam() = getSystemService(ActivityManager::class.java).isLowRamDevice

/** En Android Go la pantalla de permisos viene bloqueada: se concede por el shell ADB integrado. */
fun Activity.requestOverlay() {
    val c = (application as App).container
    if (!isLowRam()) {
        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
    } else if (c.access.state() == AccessState.NEEDS_PERMISSION) {
        Toast.makeText(this, "Primero vincula la depuración inalámbrica (pasos 3 y 4)", Toast.LENGTH_LONG).show()
        SetupDialog(this, c).show()
    } else {
        c.runner.run({ c.grantOverlay() }) { r ->
            val ok = r.isSuccess && Settings.canDrawOverlays(this)
            val msg = if (ok) "Permiso concedido" else "No se pudo: ${c.access.lastError() ?: r.exceptionOrNull()?.message}"
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            SetupDialog.current?.refresh()
        }
    }
}
