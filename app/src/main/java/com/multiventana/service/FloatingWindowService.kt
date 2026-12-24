package com.multiventana.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.multiventana.R
import com.multiventana.ui.kit.Palette
import com.multiventana.ui.kit.add
import com.multiventana.ui.kit.column
import com.multiventana.ui.kit.dp
import com.multiventana.ui.kit.label
import com.multiventana.ui.kit.row
import com.multiventana.ui.kit.shape

/**
 * Ventanas flotantes PROPIAS (web y notas). No dependen del multiventana del sistema,
 * así que funcionan en Android Go: solo necesitan «Mostrar sobre otras apps».
 */
class FloatingWindowService : Service() {
    private val wm by lazy { getSystemService(WindowManager::class.java) }
    private val windows = ArrayList<Window>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        foreground()
        val title = intent?.getStringExtra(EXTRA_TITLE)
        if (intent?.action == ACTION_STOP || title == null || !Settings.canDrawOverlays(this)) {
            stopSelf()
        } else if (windows.size >= MAX) {
            android.widget.Toast.makeText(this, "Máximo $MAX ventanas para no agotar la memoria", 1).show()
        } else {
            runCatching { windows += Window(title, intent.getStringExtra(EXTRA_URL)) }
                .onFailure {
                    android.widget.Toast.makeText(this, "No se pudo abrir: ${it.message}", 1).show()
                    if (windows.isEmpty()) stopSelf()
                }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        windows.toList().forEach { it.close() }
        super.onDestroy()
    }

    private inner class Window(title: String, url: String?) {
        private val screenW = resources.displayMetrics.widthPixels
        private val screenH = resources.displayMetrics.heightPixels
        private val params = WindowManager.LayoutParams(
            (screenW * 0.8f).toInt(), (screenH * 0.4f).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, IDLE, PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16) * (windows.size + 1)
            y = dp(80) * (windows.size + 1)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        private var web: WebView? = null
        private var minimized = false
        private var fullHeight = params.height
        private var fullWidth = params.width

        // El foco (teclado) solo lo tiene la ventana que se está tocando.
        private val root = object : FrameLayout(this@FloatingWindowService) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) focus(false)
                else if (ev.actionMasked == MotionEvent.ACTION_DOWN) focus(true)
                return super.dispatchTouchEvent(ev)
            }
        }
        private val body: View = if (url == null) notes() else browser(url)
        private val grip = label("◢", 18f, Palette.ACCENT).apply { setPadding(dp(12), dp(4), dp(4), 0) }

        init {
            val bar = row().apply { setBackgroundColor(Palette.CARD) }
            val name = label(title, 14f, Palette.TEXT, true).apply { setPadding(dp(10), dp(10), 0, dp(10)) }
            bar.add(name, 0, -2, 1f)
            if (url != null) bar.add(key("‹") { web?.takeIf { it.canGoBack() }?.goBack() }, -2, -2)
            bar.add(key("—") { toggle() }, -2, -2)
            bar.add(key("✕") { close(); if (windows.isEmpty()) stopSelf() }, -2, -2)
            val col = column().apply { background = shape(Palette.SURFACE, 0f) }
            col.add(bar)
            col.add(body, -1, 0, 1f)
            root.setPadding(dp(1), dp(1), dp(1), dp(1))
            root.background = shape(Palette.ACCENT, 0f)
            root.addView(col)
            root.addView(grip, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END))
            drag(name) { dx, dy, x, y, _, _ ->
                params.x = (x + dx).coerceIn(0, (screenW - params.width).coerceAtLeast(0))
                params.y = (y + dy).coerceIn(0, screenH - dp(80))
            }
            drag(grip) { dx, dy, _, _, w, h ->
                params.width = (w + dx).coerceIn(dp(180), screenW)
                params.height = (h + dy).coerceIn(dp(160), screenH - dp(80))
            }
            wm.addView(root, params)
        }

        private fun key(text: String, action: () -> Unit) = label(text, 18f, Palette.TEXT, true).apply {
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { action() }
        }

        private fun notes(): View {
            val prefs = getSharedPreferences("notes", Context.MODE_PRIVATE)
            return EditText(this@FloatingWindowService).apply {
                setText(prefs.getString("text", ""))
                setTextColor(Palette.TEXT)
                gravity = Gravity.TOP
                addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                    override fun afterTextChanged(s: android.text.Editable?) {
                        prefs.edit().putString("text", s.toString()).apply()
                    }
                })
            }
        }

        private fun browser(url: String): View = WebView(this@FloatingWindowService).also { view ->
            web = view
            view.settings.javaScriptEnabled = true
            view.settings.domStorageEnabled = true
            view.settings.allowFileAccess = false
            view.settings.allowContentAccess = false
            view.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) =
                    r.url.scheme != "https"

                // En equipos con poca RAM el sistema puede matar el motor web: se cierra sin tumbar la app.
                override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean {
                    close()
                    if (windows.isEmpty()) stopSelf()
                    return true
                }
            }
            view.loadUrl(url)
        }

        private fun drag(view: View, move: (Int, Int, Int, Int, Int, Int) -> Unit) {
            var downX = 0f; var downY = 0f
            var x = 0; var y = 0; var w = 0; var h = 0
            view.setOnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                    downX = e.rawX; downY = e.rawY
                    x = params.x; y = params.y; w = params.width; h = params.height
                } else if (e.actionMasked == MotionEvent.ACTION_MOVE) {
                    move((e.rawX - downX).toInt(), (e.rawY - downY).toInt(), x, y, w, h)
                    update()
                }
                true
            }
        }

        private fun toggle() {
            minimized = !minimized
            if (minimized) { fullHeight = params.height; fullWidth = params.width }
            body.visibility = if (minimized) View.GONE else View.VISIBLE
            grip.visibility = body.visibility
            params.height = if (minimized) -2 else fullHeight
            params.width = if (minimized) dp(200) else fullWidth
            if (minimized) web?.onPause() else web?.onResume()
            update()
        }

        private fun focus(on: Boolean) {
            val next = if (on) ACTIVE else IDLE
            if (params.flags != next) { params.flags = next; update() }
        }

        private fun update() { if (this in windows) wm.updateViewLayout(root, params) }

        fun close() {
            if (!windows.remove(this)) return
            runCatching { wm.removeView(root) }
            web?.destroy()
        }
    }

    private fun foreground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Ventanas flotantes", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(
            this, 0, Intent(this, FloatingWindowService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_popup)
            .setContentTitle("Ventanas flotantes activas")
            .setContentText("Toca para cerrar todas")
            .setContentIntent(stop)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(ID, n)
    }

    companion object {
        private const val CHANNEL = "floating_windows"
        private const val ID = 41
        private const val MAX = 3
        private const val ACTION_STOP = "stop"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_URL = "url"
        private const val IDLE = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        private const val ACTIVE = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH

        /** [url] null abre el bloc de notas. */
        fun open(ctx: Context, title: String, url: String?) {
            ctx.startForegroundService(
                Intent(ctx, FloatingWindowService::class.java).putExtra(EXTRA_TITLE, title).putExtra(EXTRA_URL, url),
            )
        }
    }
}
