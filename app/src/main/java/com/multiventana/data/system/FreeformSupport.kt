package com.multiventana.data.system

import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings

/** Lo que la app puede saber, sin privilegios, sobre las ventanas libres del teléfono. */
object FreeformSupport {

    /** true = activadas, false = apagadas, null = el sistema no deja leerlo (no se asume nada). */
    fun enabled(ctx: Context): Boolean? {
        if (ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT)) return true
        return runCatching {
            Settings.Global.getInt(ctx.contentResolver, "enable_freeform_support", 0) != 0
        }.getOrNull()
    }
}
