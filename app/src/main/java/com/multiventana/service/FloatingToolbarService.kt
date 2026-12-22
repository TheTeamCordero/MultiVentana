package com.multiventana.service

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.Toast
import com.multiventana.R
import com.multiventana.di.App
import com.multiventana.di.AppContainer
import com.multiventana.domain.model.AppInfo
import com.multiventana.domain.model.WindowAction
import com.multiventana.domain.port.AccessState
import com.multiventana.ui.PickerActivity
import com.multiventana.ui.bar.AppsPanelView
import com.multiventana.ui.bar.SideBarView
import com.multiventana.ui.kit.dp
import com.multiventana.ui.kit.shape
import com.multiventana.ui.kit.toMessage
import kotlin.math.hypot

/**
 * Burbuja pequeña y arrastrable (esquema 3) que despliega la barra lateral (esquema 2):
 * apps abiertas, favoritas y «…», que abre el rectángulo con buscador y todas las apps (esquema 1).
 */
class FloatingToolbarService : Service() {

    private enum class Mode { COLLAPSED, BAR, PANEL }

    private class Catalog(val apps: List<AppInfo>, val byPackage: Map<String, AppInfo>, val hidden: Set<String>)

    private lateinit var wm: WindowManager
    private lateinit var container: AppContainer
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var row: KeyRow
    private lateinit var bubble: View
    private lateinit var sidebar: SideBarView
    private lateinit var panel: AppsPanelView
    private val handler = Handler(Looper.getMainLooper())

    private var mode = Mode.COLLAPSED
    private var panelWidth = 0
    private var restoreY = 0
    private var attached = false
    private var catalog: Catalog? = null
    private var refreshing = false
    private var runningNow: Set<String> = emptySet()
    private var bubbleVertical = true
    private var snapAnimator: ValueAnimator? = null

    private val poll = object : Runnable {
        override fun run() {
            if (mode == Mode.COLLAPSED) return
            refreshRunning()
            handler.postDelayed(this, POLL_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        container = (application as App).container
        wm = getSystemService(WindowManager::class.java)
        startAsForeground()
        buildViews()
        attachOverlay()
        loadCatalog()
        running = true
        container.runner.run({ if (container.access.state() == AccessState.READY) container.keepAlive.apply() else 0 }) { }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) stopSelf()
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacksAndMessages(null)
        snapAnimator?.cancel()
        if (attached) runCatching { wm.removeView(row) }
        attached = false
        super.onDestroy()
    }

    // ── Construcción ─────────────────────────────────────────────────────

    private fun buildViews() {
        val area = container.screen.usableBounds()
        panelWidth = minOf(dp(PANEL_WIDTH_DP), area.width - dp(SIDEBAR_WIDTH_DP) - dp(24)).coerceAtLeast(dp(200))
        val panelHeight = minOf(dp(PANEL_HEIGHT_DP), (area.height * MAX_PANEL_FRACTION).toInt())

        bubble = buildBubble()
        applyBubbleShape()
        sidebar = SideBarView(
            this,
            container.iconLoader,
            (area.height * MAX_BAR_FRACTION).toInt(),
            DragListener({ mode == Mode.BAR }) { onHandleTap() },
            { app, isRunning -> onBarApp(app, isRunning) },
            { setMode(Mode.PANEL) },
        )
        panel = AppsPanelView(
            this,
            container.iconLoader,
            panelHeight,
            ACTIONS,
            { app -> onPanelApp(app) },
            { onEditFavorites() },
            { action -> perform(action) },
        )
        row = KeyRow(this) { onBack() }
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.TOP
    }

    private fun buildBubble(): View {
        val pill = View(this)
        pill.background = shape(0xE63B4252.toInt(), dp(10).toFloat(), 0x66FFFFFF, dp(1))
        pill.setOnTouchListener(DragListener({ true }) { setMode(Mode.BAR) })
        return pill
    }

    /** Vertical si está pegada a un lado (izquierda/derecha); horizontal si está arriba o abajo. */
    private fun applyBubbleShape() {
        val long = dp(BUBBLE_LONG_DP)
        val short = dp(BUBBLE_SHORT_DP)
        bubble.layoutParams = if (bubbleVertical) LinearLayout.LayoutParams(short, long) else LinearLayout.LayoutParams(long, short)
    }

    private fun attachOverlay() {
        val saved = getSharedPreferences(POS_PREFS, MODE_PRIVATE)
        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            BASE_FLAGS or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.x = saved.getInt(KEY_X, dp(8))
        params.y = saved.getInt(KEY_Y, dp(160))
        render()
        wm.addView(row, params)
        attached = true
        row.post { snapToEdge() }
    }

    /** Pone en la ventana lo que toca según el modo actual. */
    private fun render() {
        row.removeAllViews()
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        when (mode) {
            Mode.COLLAPSED -> row.addView(bubble)
            Mode.BAR -> row.addView(sidebar, LinearLayout.LayoutParams(wrap, wrap))
            Mode.PANEL -> {
                val gap = dp(8)
                val panelParams = LinearLayout.LayoutParams(panelWidth, wrap)
                if (onLeftHalf()) {
                    panelParams.leftMargin = gap
                    row.addView(sidebar, LinearLayout.LayoutParams(wrap, wrap))
                    row.addView(panel, panelParams)
                } else {
                    panelParams.rightMargin = gap
                    row.addView(panel, panelParams)
                    row.addView(sidebar, LinearLayout.LayoutParams(wrap, wrap))
                }
            }
        }
        // El buscador necesita foco para el teclado; el resto del tiempo no debe robárselo a las apps.
        params.flags = if (mode == Mode.PANEL) BASE_FLAGS else BASE_FLAGS or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        row.post { keepOnScreen() }
    }

    private fun onLeftHalf(): Boolean {
        val a = container.screen.usableBounds()
        return params.x + dp(30) < (a.left + a.right) / 2
    }

    private fun keepOnScreen() {
        if (!attached) return
        val bounds = container.screen.usableBounds()
        params.x = params.x.coerceIn(bounds.left, (bounds.right - row.width).coerceAtLeast(bounds.left))
        params.y = params.y.coerceIn(bounds.top, (bounds.bottom - row.height).coerceAtLeast(bounds.top))
        wm.updateViewLayout(row, params)
    }

    // ── Modos ────────────────────────────────────────────────────────────

    private fun setMode(next: Mode) {
        if (next == mode) return
        if (next == Mode.PANEL) {
            // En el panel la barra sube para que el teclado no tape el buscador.
            restoreY = params.y
            params.y = container.screen.usableBounds().top + dp(12)
        } else if (mode == Mode.PANEL) {
            params.y = restoreY
            panel.reset()
        }
        if (next != Mode.COLLAPSED) snapAnimator?.cancel()
        mode = next
        if (next == Mode.COLLAPSED) {
            handler.removeCallbacks(poll)
        } else if (next == Mode.BAR) {
            sidebar.setFavorites(container.favorites.all())
            if (catalog?.apps.isNullOrEmpty()) loadCatalog()
            handler.removeCallbacks(poll)
            handler.post(poll)
        }
        render()
        if (next == Mode.COLLAPSED) row.post { snapToEdge() }
    }

    /**
     * Imán: la burbuja se pega al borde más cercano de la pantalla y se queda ahí
     * hasta que el usuario la arrastra; al soltarla vuelve a pegarse.
     */
    private fun snapToEdge() {
        if (!attached || mode != Mode.COLLAPSED) return
        val a = container.screen.usableBounds()
        val currentW = if (bubbleVertical) dp(BUBBLE_SHORT_DP) else dp(BUBBLE_LONG_DP)
        val currentH = if (bubbleVertical) dp(BUBBLE_LONG_DP) else dp(BUBBLE_SHORT_DP)
        val cx = params.x + currentW / 2
        val cy = params.y + currentH / 2
        val toLeft = cx - a.left
        val toRight = a.right - cx
        val toTop = cy - a.top
        val toBottom = a.bottom - cy
        val nearest = minOf(minOf(toLeft, toRight), minOf(toTop, toBottom))

        bubbleVertical = nearest == toLeft || nearest == toRight
        applyBubbleShape()
        val w = if (bubbleVertical) dp(BUBBLE_SHORT_DP) else dp(BUBBLE_LONG_DP)
        val h = if (bubbleVertical) dp(BUBBLE_LONG_DP) else dp(BUBBLE_SHORT_DP)
        val maxX = (a.right - w).coerceAtLeast(a.left)
        val maxY = (a.bottom - h).coerceAtLeast(a.top)
        when (nearest) {
            toLeft -> moveTo(a.left, params.y.coerceIn(a.top, maxY))
            toRight -> moveTo(maxX, params.y.coerceIn(a.top, maxY))
            toTop -> moveTo(params.x.coerceIn(a.left, maxX), a.top)
            else -> moveTo(params.x.coerceIn(a.left, maxX), maxY)
        }
    }

    private fun moveTo(x: Int, y: Int) {
        snapAnimator?.cancel()
        val fromX = params.x
        val fromY = params.y
        getSharedPreferences(POS_PREFS, MODE_PRIVATE).edit().putInt(KEY_X, x).putInt(KEY_Y, y).apply()
        if (fromX == x && fromY == y) {
            if (attached) wm.updateViewLayout(row, params)
            return
        }
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = SNAP_MS
        animator.interpolator = DecelerateInterpolator()
        animator.addUpdateListener {
            val t = it.animatedValue as Float
            params.x = fromX + ((x - fromX) * t).toInt()
            params.y = fromY + ((y - fromY) * t).toInt()
            if (attached) wm.updateViewLayout(row, params)
        }
        snapAnimator = animator
        animator.start()
    }

    private fun onHandleTap() = setMode(if (mode == Mode.PANEL) Mode.BAR else Mode.COLLAPSED)

    /** Atrás cierra el panel si está abierto. */
    private fun onBack(): Boolean {
        if (mode != Mode.PANEL) return false
        setMode(Mode.BAR)
        return true
    }

    // ── Acciones ─────────────────────────────────────────────────────────

    private fun onBarApp(app: AppInfo, isRunning: Boolean) {
        setMode(Mode.COLLAPSED)
        if (isRunning) bringToFront(app) else launch(app)
    }

    private fun onPanelApp(app: AppInfo) {
        setMode(Mode.COLLAPSED)
        if (app.packageName in runningNow) bringToFront(app) else launch(app)
    }

    private fun onEditFavorites() {
        setMode(Mode.COLLAPSED)
        PickerActivity.open(this, true)
    }

    private fun launch(app: AppInfo) = background { container.launchApp(app).getOrThrow() }

    private fun bringToFront(app: AppInfo) = background { container.windows.bringToFront(app).getOrThrow() }

    private fun perform(action: WindowAction) = background { container.applyAction(action).getOrThrow() }

    private fun background(work: () -> Unit) {
        container.runner.run(work) { result ->
            result.onFailure { Toast.makeText(this, it.toMessage(this), Toast.LENGTH_SHORT).show() }
        }
    }

    // ── Datos ────────────────────────────────────────────────────────────

    private fun loadCatalog() {
        container.runner.run({
            val apps = container.apps.launchableApps()
            Catalog(apps, apps.associateBy { it.packageName }, container.apps.protectedPackages())
        }) { result ->
            result.onSuccess {
                catalog = it
                if (it.apps.isEmpty()) Toast.makeText(this, R.string.apps_hidden_hint, Toast.LENGTH_LONG).show()
                panel.setApps(it.apps)
                refreshRunning()
            }
        }
    }

    /** Consulta las apps abiertas. Solo con acceso listo: no debe provocar reconexiones en bucle. */
    private fun refreshRunning() {
        val known = catalog ?: return
        if (refreshing || mode == Mode.COLLAPSED) return
        if (container.access.state() != AccessState.READY) return
        refreshing = true
        container.runner.run({ container.listRunning(known.byPackage, known.hidden, MAX_RUNNING) }) { result ->
            refreshing = false
            result.onSuccess {
                runningNow = it.map { app -> app.packageName }.toSet()
                if (mode != Mode.COLLAPSED) sidebar.setRunning(it)
            }
        }
    }

    // ── Gestos ───────────────────────────────────────────────────────────

    /** Raíz de la ventana: el botón Atrás cierra el panel. */
    private class KeyRow(ctx: Context, private val onBack: () -> Boolean) : LinearLayout(ctx) {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP && onBack()) return true
            return super.dispatchKeyEvent(event)
        }
    }

    /** Distingue toque de arrastre; mueve toda la ventana y recuerda dónde se dejó. */
    private inner class DragListener(
        private val canDrag: () -> Boolean,
        private val onTap: () -> Unit,
    ) : View.OnTouchListener {
        private val slop = ViewConfiguration.get(this@FloatingToolbarService).scaledTouchSlop
        private var startX = 0
        private var startY = 0
        private var downX = 0f
        private var downY = 0f
        private var moved = false

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    snapAnimator?.cancel()
                    startX = params.x
                    startY = params.y
                    downX = e.rawX
                    downY = e.rawY
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!moved && hypot(dx, dy) > slop && canDrag()) moved = true
                    if (moved && attached) {
                        params.x = startX + dx.toInt()
                        params.y = startY + dy.toInt()
                        wm.updateViewLayout(row, params)
                    }
                }
                MotionEvent.ACTION_UP -> if (moved) {
                    if (mode == Mode.COLLAPSED) snapToEdge() else savePosition()
                } else {
                    onTap()
                }
            }
            return true
        }
    }

    private fun savePosition() {
        getSharedPreferences(POS_PREFS, MODE_PRIVATE).edit().putInt(KEY_X, params.x).putInt(KEY_Y, params.y).apply()
    }

    // ── Notificación de primer plano ─────────────────────────────────────

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_MIN),
        )
        val stop = PendingIntent.getService(
            this, 0, Intent(this, FloatingToolbarService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_apps)
            .setContentTitle(getString(R.string.toolbar_title))
            .setContentText(getString(R.string.notif_text))
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_close), getString(R.string.notif_stop), stop).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    companion object {
        @Volatile
        var running = false
            private set

        private const val CHANNEL = "toolbar"
        private const val NOTIF_ID = 42
        private const val ACTION_STOP = "com.multiventana.STOP"
        private const val POS_PREFS = "bar"
        private const val KEY_X = "x"
        private const val KEY_Y = "y"
        private const val BUBBLE_LONG_DP = 58
        private const val BUBBLE_SHORT_DP = 24
        private const val SNAP_MS = 160L
        private const val BASE_FLAGS =
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        private const val SIDEBAR_WIDTH_DP = 58
        private const val PANEL_WIDTH_DP = 284
        private const val PANEL_HEIGHT_DP = 430
        private const val MAX_PANEL_FRACTION = 0.55f
        private const val MAX_BAR_FRACTION = 0.8f
        private const val MAX_RUNNING = 5
        private const val POLL_MS = 4_000L

        private val ACTIONS = listOf(
            WindowAction.FULLSCREEN to R.drawable.ic_fullscreen,
            WindowAction.SPLIT_TOP to R.drawable.ic_split_top,
            WindowAction.SPLIT_BOTTOM to R.drawable.ic_split_bottom,
            WindowAction.SPLIT_LEFT to R.drawable.ic_split_left,
            WindowAction.SPLIT_RIGHT to R.drawable.ic_split_right,
            WindowAction.POPUP to R.drawable.ic_popup,
            WindowAction.CLOSE to R.drawable.ic_close,
        )

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, FloatingToolbarService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, FloatingToolbarService::class.java))
        }
    }
}
