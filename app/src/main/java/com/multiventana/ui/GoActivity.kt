package com.multiventana.ui

import android.app.Activity
import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.EditText
import android.widget.ScrollView
import android.widget.Toast
import com.multiventana.di.App
import com.multiventana.domain.port.AccessState
import com.multiventana.service.FloatingWindowService
import com.multiventana.ui.kit.Palette
import com.multiventana.ui.kit.add
import com.multiventana.ui.kit.button
import com.multiventana.ui.kit.column
import com.multiventana.ui.kit.dp
import com.multiventana.ui.kit.label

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
            val msg = if (ok) "Permiso concedido" else "No se pudo: ${r.exceptionOrNull()?.let { c.access.lastError() ?: it.message }}"
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            SetupDialog.current?.refresh()
            if (this is GoActivity) recreate()
        }
    }
}

/** Modo Go: ventanas propias + informe de lo que este teléfono permite de verdad. */
class GoActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = column().apply { setPadding(dp(20), dp(32), dp(20), dp(24)) }
        col.add(label("Modo Go", 24f, Palette.TEXT, true))
        col.add(label("Ventanas flotantes de web y notas. No son las apps instaladas.", 14f, Palette.DIM), b = 16)

        if (!Settings.canDrawOverlays(this)) col.add(button("Activar «Mostrar sobre otras apps»", true) { requestOverlay() }, b = 16)

        listOf(
            "YouTube" to "https://m.youtube.com",
            "Google" to "https://www.google.com",
            "Facebook" to "https://m.facebook.com",
            "Notas" to null,
        ).forEach { (name, url) -> col.add(button(name, false) { open(name, url) }, b = 8) }

        val address = EditText(this).apply {
            hint = "otra-pagina.com"
            setTextColor(Palette.TEXT)
            setHintTextColor(Palette.DIM)
            isSingleLine = true
        }
        col.add(address)
        col.add(button("Abrir dirección", false) {
            val host = address.text.toString().trim().substringAfter("://")
            if (host.isNotEmpty()) open(host.substringBefore('/'), "https://$host")
        }, b = 24)

        val report = report()
        col.add(label(report, 12f, Palette.DIM).apply { setTextIsSelectable(true) })
        col.add(button("Copiar informe", false) {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("MultiVentana", report))
        }, t = 8)
        setContentView(ScrollView(this).apply { addView(col) })
    }

    private fun open(name: String, url: String?) {
        if (!Settings.canDrawOverlays(this)) return requestOverlay()
        FloatingWindowService.open(this, name, url)
        moveTaskToBack(true)
    }

    private fun report(): String {
        fun has(f: String) = if (packageManager.hasSystemFeature(f)) "sí" else "no"
        return "${Build.MANUFACTURER} ${Build.MODEL} · API ${Build.VERSION.SDK_INT}\n" +
            "Poca RAM (Go): ${if (isLowRam()) "sí" else "no"}\n" +
            "Apps en pantallas virtuales: ${has(PackageManager.FEATURE_ACTIVITIES_ON_SECONDARY_DISPLAYS)}\n" +
            "Ventanas libres: ${has(PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT)}\n" +
            "Imagen en imagen: ${has(PackageManager.FEATURE_PICTURE_IN_PICTURE)}"
    }
}
