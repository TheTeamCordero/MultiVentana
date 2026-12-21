package com.multiventana.ui.kit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import com.multiventana.R
import com.multiventana.domain.model.AppError
import com.multiventana.domain.model.AppInfo
import java.util.concurrent.Executors

/** Ejecuta trabajo pesado (shell, dumpsys) fuera del hilo principal, en orden. */
class AsyncRunner {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    fun <T> run(work: () -> T, done: (Result<T>) -> Unit = {}) {
        io.execute {
            val result = runCatching(work)
            main.post { done(result) }
        }
    }
}

/** Carga iconos en segundo plano con una caché pequeña: fluido en gama baja. */
class IconLoader(private val pm: PackageManager, density: Float) {
    private val sizePx = (40 * density).toInt()
    private val cache = LruCache<String, Bitmap>(CACHE_SIZE)
    private val pool = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    fun load(app: AppInfo, into: ImageView) {
        val key = app.packageName
        into.tag = key
        cache.get(key)?.let {
            into.setImageBitmap(it)
            return
        }
        into.setImageDrawable(null)
        pool.execute {
            val bmp = runCatching { toBitmap(pm.getApplicationIcon(key)) }.getOrNull() ?: return@execute
            cache.put(key, bmp)
            main.post { if (into.tag == key) into.setImageBitmap(bmp) }
        }
    }

    private fun toBitmap(d: Drawable): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        d.setBounds(0, 0, sizePx, sizePx)
        d.draw(c)
        return bmp
    }

    private companion object {
        const val CACHE_SIZE = 64
    }
}

fun Throwable.toMessage(ctx: Context): String = when (this) {
    is AppError.NoAccess -> ctx.getString(R.string.err_no_access)
    is AppError.NoFocus -> ctx.getString(R.string.err_no_focus)
    is AppError.Protected -> ctx.getString(R.string.err_protected)
    is AppError.Shell -> ctx.getString(R.string.err_shell, detail.take(90))
    else -> ctx.getString(R.string.err_generic)
}
