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
import com.multiventana.ui.kit.Palette
import com.multiventana.R
import com.multiventana.di.App
import com.multiventana.di.AppContainer
import com.multiventana.domain.model.AppInfo
import com.multiventana.domain.port.AccessState
import com.multiventana.domain.usecase.StripBuilder
import com.multiventana.ui.PickerActivity
import com.multiventana.ui.bar.AppsPanelView
import com.multiventana.ui.bar.SideBarView
import com.multiventana.ui.kit.dp
import com.multiventana.ui.kit.shape
import com.multiventana.ui.kit.toMessage
import kotlin.math.hypot

/**
 * Burbuja pequeña y arrastrable (esquema 3) que despliega la tira de apps (esquema 2):
 * recientes arriba, favoritas abajo y un botón que abre/cierra el rectángulo con buscador (esquema 1).
 * Tocar fuera de la interfaz la cierra.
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
    private var editing = false
    private var panelHeight = 0
    private var menu: android.view.View? = null
    private var lastLaunch = "" to 0L
    private var panelWidth = 0
    private var restoreY = 0
    private var attached = false
    private var catalog: Catalog? = null
    private var refreshing = false
    private var runningNow: Set<String> = emptySet()
    private var recentsCache: List<AppInfo> = emptyList()
    private var raised = false
    private var bubbleVertical = true
    private var snapAnimator: ValueAnimator? = null

    private val poll = object : Runnable {
        override fun run() {
            if (mode == Mode.COLLAPSED) return
            refreshStrip()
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
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) stopSelf()
        return START_NOT_STICKY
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
        panelHeight = minOf(dp(PANEL_HEIGHT_DP), (area.height * MAX_PANEL_FRACTION).toInt())

        bubble = buildBubble()
        applyBubbleShape()
        sidebar = SideBarView(
            this,
            container.iconLoader,
            (area.height * MAX_BAR_FRACTION).toInt(),
            DragListener({ mode == Mode.BAR }) { onHandleTap() },
            { app, isRunning -> onBarApp(app, isRunning) },
            { togglePanel() },
        )
        panel = AppsPanelView(
            this,
            container.iconLoader,
            panelHeight,
            { app -> onPanelApp(app) },
            { onEditFavorites() },
            { hasFocus -> onSearchFocus(hasFocus) },
        )
        sidebar.onRemove = { toggleFavorite(it) }
        sidebar.onHold = { app, v -> showMenu(app, v) }
        panel.onHold = { app, v -> showMenu(app, v) }
        row = KeyRow(this, { onBack() }, { onOutside() })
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
        // El teclado solo aparece cuando el usuario toca el buscador.
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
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
                val panelParams = LinearLayout.LayoutParams(panelWidth, panelHeight)
                if (onLeftHalf()) {
                    panelParams.leftMargin = gap
                    row.addView(sidebar, LinearLayout.LayoutParams(wrap, panelHeight))
                    row.addView(panel, panelParams)
                } else {
                    panelParams.rightMargin = gap
                    row.addView(panel, panelParams)
                    row.addView(sidebar, LinearLayout.LayoutParams(wrap, panelHeight))
                }
            }
        }
        // El buscador necesita foco para el teclado; el resto del tiempo no debe robárselo a las apps.
        var flags = BASE_FLAGS
        if (mode != Mode.PANEL) flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        // Con la tira abierta se avisa de los toques fuera para poder cerrarla (el toque sigue su camino).
        if (mode != Mode.COLLAPSED) flags = flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        params.flags = flags
        sidebar.setPanelOpen(mode == Mode.PANEL, !onLeftHalf())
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
        closeMenu()
        val previous = mode
        if (next != Mode.PANEL && editing) showEditing(false)
        if (previous == Mode.PANEL) leavePanel()
        if (next != Mode.COLLAPSED) snapAnimator?.cancel()
        mode = next
        if (next == Mode.COLLAPSED) {
            handler.removeCallbacks(poll)
        } else if (next == Mode.BAR && previous == Mode.COLLAPSED) {
            if (catalog?.apps.isNullOrEmpty()) loadCatalog()
            updateStrip()
            handler.removeCallbacks(poll)
            handler.post(poll)
        }
        render()
        if (next == Mode.COLLAPSED) row.post { snapToEdge() }
    }

    private fun togglePanel() = setMode(if (mode == Mode.PANEL) Mode.BAR else Mode.PANEL)

    private fun leavePanel() {
        panel.reset()
        if (raised) {
            raised = false
            params.y = restoreY
        }
    }

    /** Al escribir en el buscador la ventana sube para que el teclado no la tape. */
    private fun onSearchFocus(hasFocus: Boolean) {
        if (mode != Mode.PANEL || !attached) return
        if (hasFocus && !raised) {
            raised = true
            restoreY = params.y
            params.y = container.screen.usableBounds().top + dp(12)
            wm.updateViewLayout(row, params)
        } else if (!hasFocus && raised) {
            raised = false
            params.y = restoreY
            wm.updateViewLayout(row, params)
        }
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

    /** El asa cierra todo y deja solo la burbuja. */
    private fun onHandleTap() = setMode(Mode.COLLAPSED)

    /** Atrás: primero cierra el rectángulo y luego la tira. */
    private fun onBack(): Boolean = when (mode) {
        Mode.PANEL -> {
            setMode(Mode.BAR)
            true
        }
        Mode.BAR -> {
            setMode(Mode.COLLAPSED)
            true
        }
        Mode.COLLAPSED -> false
    }

    /** Tocar fuera de la interfaz la cierra (salvo mientras se escribe en el buscador). */
    private fun onOutside() {
        if (mode == Mode.COLLAPSED) return
        if (mode == Mode.PANEL && panel.isSearching()) return
        setMode(Mode.COLLAPSED)
    }

    // ── Acciones ─────────────────────────────────────────────────────────

    private fun onBarApp(app: AppInfo, isRunning: Boolean) {
        setMode(Mode.COLLAPSED)
        if (isRunning) bringToFront(app) else launch(app)
    }

    private fun closeMenu() {
        menu?.let { runCatching { wm.removeView(it) } }
        menu = null
    }

    /** Menú al mantener pulsada una app: pantalla completa o dividida. */
    private fun showMenu(app: AppInfo, anchor: android.view.View) {
        closeMenu()
        val box = android.widget.LinearLayout(this)
        box.background = com.multiventana.ui.kit.shape(Palette.CARD, dp(18).toFloat())
        fun option(text: String, icon: Int, split: Boolean) {
            val item = android.widget.TextView(this)
            item.text = text
            item.textSize = 13f
            item.gravity = Gravity.CENTER
            item.setTextColor(Palette.TEXT)
            item.setCompoundDrawablesWithIntrinsicBounds(0, icon, 0, 0)
            item.setPadding(dp(14), dp(12), dp(14), dp(12))
            item.setOnClickListener {
                closeMenu()
                setMode(Mode.COLLAPSED)
                background { if (split) container.modes.split(app) else container.modes.fullscreen(app) }
            }
            box.addView(item, android.widget.LinearLayout.LayoutParams(dp(110), -2))
        }
        option("Pantalla\ncompleta", R.drawable.ic_fullscreen, false)
        option("Pantalla\ndividida", R.drawable.ic_split_bottom, true)
        box.setOnTouchListener { _, e -> if (e.action == android.view.MotionEvent.ACTION_OUTSIDE) closeMenu(); false }
        val at = IntArray(2).also { anchor.getLocationOnScreen(it) }
        val area = container.screen.usableBounds()
        val lp = WindowManager.LayoutParams(
            -2, -2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            android.graphics.PixelFormat.TRANSLUCENT,
        )
        lp.gravity = Gravity.TOP or Gravity.START
        val left = at[0] + anchor.width / 2 < area.width / 2
        lp.x = if (left) at[0] + anchor.width else (at[0] - dp(220)).coerceAtLeast(0)
        lp.y = (at[1] - area.top).coerceAtLeast(0)
        wm.addView(box, lp)
        menu = box
    }

    private fun onPanelApp(app: AppInfo) {
        if (editing) return toggleFavorite(app)
        setMode(Mode.COLLAPSED)
        if (app.packageName in runningNow) bringToFront(app) else launch(app)
    }

    private fun onEditFavorites() = showEditing(!editing)

    private fun showEditing(on: Boolean) {
        editing = on
        sidebar.setEditing(on)
        panel.setEditing(on, container.favorites.all().map { it.packageName }.toSet())
    }

    /** Cada toque se guarda al instante. */
    private fun toggleFavorite(app: AppInfo) {
        val now = container.favorites.all()
        val next = when {
            now.any { it.packageName == app.packageName } -> now.filter { it.packageName != app.packageName }
            now.size < StripBuilder.MAX_FAVORITES -> now + app
            else -> {
                Toast.makeText(this, "Máximo ${StripBuilder.MAX_FAVORITES} favoritas", Toast.LENGTH_SHORT).show()
                return
            }
        }
        container.favorites.save(next)
        updateStrip()
        showEditing(true)
    }

    private fun launch(app: AppInfo) {
        // Android Go no tiene ventanas libres: la burbuja sirve como cambiador rápido de apps.
        // Toques repetidos mientras el teléfono está ocupado no abren la app varias veces.
        val time = android.os.SystemClock.elapsedRealtime()
        if (lastLaunch.first == app.packageName && time - lastLaunch.second < 3_000) return
        lastLaunch = app.packageName to time
        background { container.launchApp(app).getOrThrow() }
    }

    private fun bringToFront(app: AppInfo) = background { container.windows.bringToFront(app).getOrThrow() }

    private fun background(work: () -> Unit) {
        val asked = android.os.SystemClock.elapsedRealtime()
        container.runner.run({ if (android.os.SystemClock.elapsedRealtime() - asked < 6_000) work() }) { result ->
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
                refreshStrip()
            }
        }
    }

    private fun updateStrip() {
        sidebar.setContent(StripBuilder.build(container.favorites.all(), recentsCache), runningNow)
    }

    /** Consulta las apps abiertas y recientes. Solo con acceso listo: no debe provocar reconexiones en bucle. */
    private fun refreshStrip() {
        val known = catalog ?: return
        if (refreshing || mode == Mode.COLLAPSED) return
        if (container.access.state() != AccessState.READY) return
        refreshing = true
        container.runner.run({ container.listRecent(known.byPackage, known.hidden, SCAN_LIMIT) }) { result ->
            refreshing = false
            result.onSuccess {
                recentsCache = it.apps
                runningNow = it.running
                if (mode != Mode.COLLAPSED) updateStrip()
            }
        }
    }

    // ── Gestos ───────────────────────────────────────────────────────────

    /** Raíz de la ventana: Atrás cierra el panel y un toque fuera cierra la interfaz. */
    private class KeyRow(
        ctx: Context,
        private val onBack: () -> Boolean,
        private val onOutside: () -> Unit,
    ) : LinearLayout(ctx) {
        init {
            // La raíz toma el foco inicial: así el buscador no abre el teclado por sí solo.
            isFocusable = true
            isFocusableInTouchMode = true
            descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP && onBack()) return true
            return super.dispatchKeyEvent(event)
        }

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                onOutside()
                return true
            }
            return super.dispatchTouchEvent(ev)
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
        private const val SIDEBAR_WIDTH_DP = 60
        private const val PANEL_WIDTH_DP = 284
        private const val PANEL_HEIGHT_DP = 470
        private const val MAX_PANEL_FRACTION = 0.62f
        private const val MAX_BAR_FRACTION = 0.8f
        private const val SCAN_LIMIT = 12
        private const val POLL_MS = 8_000L

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, FloatingToolbarService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, FloatingToolbarService::class.java))
        }
    }
}
