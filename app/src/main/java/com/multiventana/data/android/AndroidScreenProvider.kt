package com.multiventana.data.android

import android.content.Context
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowInsets
import android.view.WindowManager
import com.multiventana.domain.model.Bounds
import com.multiventana.domain.port.ScreenProvider

class AndroidScreenProvider(private val ctx: Context) : ScreenProvider {

    override val density: Float get() = ctx.resources.displayMetrics.density

    override fun usableBounds(): Bounds {
        val wm = ctx.getSystemService(WindowManager::class.java)
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = wm.currentWindowMetrics
            val types = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(types)
            val b = metrics.bounds
            return Bounds(b.left + insets.left, b.top + insets.top, b.right - insets.right, b.bottom - insets.bottom)
        }
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        return Bounds(0, systemDimen("status_bar_height"), dm.widthPixels, dm.heightPixels - systemDimen("navigation_bar_height"))
    }

    private fun systemDimen(name: String): Int {
        val id = ctx.resources.getIdentifier(name, "dimen", "android")
        return if (id > 0) ctx.resources.getDimensionPixelSize(id) else 0
    }
}
