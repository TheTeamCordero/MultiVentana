package com.multiventana.service

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.content.res.Configuration
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.ImageView
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Handler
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
import com.multiventana.domain.model.AppError
import com.multiventana.domain.model.AppInfo
import com.multiventana.domain.model.Bounds
import com.multiventana.domain.usecase.RecentList
import com.multiventana.domain.usecase.WindowAction
import com.multiventana.domain.usecase.WindowCheck
import com.multiventana.domain.usecase.WindowResult
import com.multiventana.domain.usecase.StripBuilder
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
 *
 * Es un servicio de accesibilidad: así dibuja encima de otras apps sin el permiso de superposición
 * (bloqueado en Android Go), puede abrir apps desde segundo plano y pedir la pantalla dividida.
 * No lee ni guarda lo que hay escrito en pantalla: solo qué app está delante y el tamaño de su ventana.
 */
class FloatingToolbarService : AccessibilityService() {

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
    private var recentPackages: List<String> = emptyList()
    private var foreground: String? = null
    private var raised = false
    private var bubbleVertical = true
    private var snapAnimator: ValueAnimator? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        container = (application as App).container
        wm = getSystemService(WindowManager::class.java)
        recentPackages = getSharedPreferences(POS_PREFS, MODE_PRIVATE).getString(KEY_RECENTS, "")
            .orEmpty().split('\n').filter { it.isNotEmpty() }
        instance = this
        loadCatalog()
        if (container.prefs.showBubble) showBar()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        // Solo cuentan las apps de la lista: teclado, avisos y sistema no.
        val known = catalog ?: return
        if (pkg in known.hidden) {
            if (pkg != packageName && pkg != "com.android.systemui" && pkg != "android") foreground = null
            return
        }
        if (pkg !in known.byPackage) return
        foreground = pkg
        if (recentPackages.firstOrNull() == pkg) return
        recentPackages = RecentList.push(recentPackages, pkg)
        getSharedPreferences(POS_PREFS, MODE_PRIVATE).edit()
            .putString(KEY_RECENTS, recentPackages.joinToString("\n")).apply()
        if (mode != Mode.COLLAPSED) updateStrip()
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        shutdown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    private fun shutdown() {
        if (instance === this) instance = null
        handler.removeCallbacksAndMessages(null)
        hideBar()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!attached) return
        // Al girar cambian las medidas: se reconstruye la barra.
        hideBar()
        showBar()
    }

    fun showBar() {
        if (attached) return
        mode = Mode.COLLAPSED
        buildViews()
        attachOverlay()
        catalog?.let { panel.setApps(it.apps) }
    }

    fun hideBar() {
        if (!attached) return
        snapAnimator?.cancel()
        closeMenu()
        editing = false
        raised = false
        runCatching { wm.removeView(row) }
        row.removeAllViews()
        attached = false
        mode = Mode.COLLAPSED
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
            { app, _ -> onBarApp(app) },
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
        pill.setOnTouchListener(DragListener({ true }, { showWindowControls() }) { setMode(Mode.BAR) })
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
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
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
        if (next == Mode.BAR && previous == Mode.COLLAPSED) {
            if (catalog?.apps.isNullOrEmpty()) loadCatalog()
            updateStrip()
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

    private fun onBarApp(app: AppInfo) {
        setMode(Mode.COLLAPSED)
        launch(app)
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
                if (split) split(app) else background { container.windows.launchFullscreen(app).getOrThrow() }
            }
            box.addView(item, android.widget.LinearLayout.LayoutParams(dp(110), -2))
        }
        option("Pantalla\ncompleta", R.drawable.ic_fullscreen, false)
        option("Pantalla\ndividida", R.drawable.ic_split_bottom, true)
        box.setOnTouchListener { _, e -> if (e.action == android.view.MotionEvent.ACTION_OUTSIDE) closeMenu(); false }
        val at = IntArray(2).also { anchor.getLocationOnScreen(it) }
        val area = container.screen.usableBounds()
        val lp = WindowManager.LayoutParams(
            -2, -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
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

    // ── Botones de ventana ───────────────────────────────────────────────

    /** La app de la ventana que está más arriba; si el sistema no la da, la última vista. */
    private fun frontApp(): AppInfo? {
        val top = windows
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .maxByOrNull { it.layer }
            ?.root?.packageName?.toString()
        return catalog?.byPackage?.get(top ?: foreground)
    }

    /** Barra con pantalla completa, arriba, abajo, flotante y cerrar, sobre la app que está delante. */
    private fun showWindowControls() {
        closeMenu()
        val app = frontApp() ?: return toast(getString(R.string.controls_no_app))
        val box = LinearLayout(this)
        box.background = shape(Palette.CARD, dp(28).toFloat(), Palette.STROKE, dp(1))
        box.setPadding(dp(6), dp(4), dp(6), dp(4))
        fun button(icon: Int, description: Int, action: WindowAction) {
            val item = ImageView(this)
            item.setImageResource(icon)
            item.imageTintList = android.content.res.ColorStateList.valueOf(Palette.TEXT)
            item.contentDescription = getString(description)
            item.setPadding(dp(12), dp(12), dp(12), dp(12))
            item.setOnClickListener {
                closeMenu()
                apply(action, app)
            }
            box.addView(item, LinearLayout.LayoutParams(dp(52), dp(48)))
        }
        button(R.drawable.ic_fullscreen, R.string.control_full, WindowAction.FULLSCREEN)
        button(R.drawable.ic_split_top, R.string.control_top, WindowAction.TOP)
        button(R.drawable.ic_split_bottom, R.string.control_bottom, WindowAction.BOTTOM)
        button(R.drawable.ic_popup, R.string.control_float, WindowAction.FLOAT)
        button(R.drawable.ic_close, R.string.control_close, WindowAction.CLOSE)
        box.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_OUTSIDE) closeMenu(); false }
        val lp = WindowManager.LayoutParams(
            -2, -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT,
        )
        // Centrada arriba: no tapa la mitad inferior ni depende de dónde esté la ventana.
        lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        lp.y = dp(8)
        wm.addView(box, lp)
        menu = box
    }

    private fun apply(action: WindowAction, app: AppInfo) {
        if (action == WindowAction.CLOSE) {
            // Sin privilegios no se puede cerrar otra app: se abren Recientes para deslizarla.
            performGlobalAction(GLOBAL_ACTION_RECENTS)
            return toast(getString(R.string.control_close_hint))
        }
        val gap = (container.prefs.gapDp * container.screen.density).toInt()
        val bounds = action.bounds(container.screen.usableBounds(), container.prefs.popupScale, gap)
        background {
            if (action == WindowAction.FULLSCREEN) {
                container.windows.launchFullscreen(app).getOrThrow()
            } else {
                container.windows.launchFreeform(app, bounds).getOrThrow()
            }
        }
    }

    private fun onPanelApp(app: AppInfo) {
        if (editing) return toggleFavorite(app)
        setMode(Mode.COLLAPSED)
        launch(app)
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
        // Toques repetidos mientras el teléfono está ocupado no abren la app varias veces.
        val time = android.os.SystemClock.elapsedRealtime()
        if (lastLaunch.first == app.packageName && time - lastLaunch.second < 1_500) return
        lastLaunch = app.packageName to time
        background { container.launchApp(app).getOrThrow() }
    }

    /**
     * La app que está delante queda en una mitad y [app] se abre en la otra. El sistema decide si
     * lo permite; no se reintenta, para que nada se abra solo.
     */
    private fun split(app: AppInfo) {
        val current = foreground
        val problem = when (current) {
            null -> AppError.NoFocus
            app.packageName -> AppError.AlreadyThere
            else -> null
        }
        if (problem != null) return toast(problem.toMessage(this))
        if (!performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)) return toast(AppError.SplitRefused.toMessage(this))
        handler.postDelayed({ background { container.windows.launchAdjacent(app).getOrThrow() } }, SPLIT_SETTLE_MS)
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    // ── Prueba de ventana ────────────────────────────────────────────────

    /**
     * Abre [app] como ventana flotante y, pasados unos segundos, MIDE la ventana que apareció.
     * Así el informe dice lo que pasó de verdad y no lo que el teléfono declara.
     */
    fun testWindow(app: AppInfo, done: (WindowResult, Bounds?, Bounds, String?) -> Unit) {
        val screen = container.screen.usableBounds()
        val error = container.launchApp(app).exceptionOrNull()
        handler.postDelayed({
            val found = windowOf(app.packageName)
            done(WindowCheck.evaluate(found, screen), found, screen, error?.toString())
        }, TEST_WAIT_MS)
    }

    private fun windowOf(pkg: String): Bounds? {
        val match = windows.firstOrNull { it.root?.packageName?.toString() == pkg } ?: return null
        val r = Rect()
        match.getBoundsInScreen(r)
        return Bounds(r.left, r.top, r.right, r.bottom)
    }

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
                if (attached) {
                    panel.setApps(it.apps)
                    updateStrip()
                }
            }
        }
    }

    private fun updateStrip() {
        if (!attached) return
        val known = catalog
        val recents = recentPackages.mapNotNull { known?.byPackage?.get(it) }
        sidebar.setContent(StripBuilder.build(container.favorites.all(), recents), emptySet())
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
        private val onHold: (() -> Unit)? = null,
        private val onTap: () -> Unit,
    ) : View.OnTouchListener {
        private val slop = ViewConfiguration.get(this@FloatingToolbarService).scaledTouchSlop
        private var startX = 0
        private var startY = 0
        private var downX = 0f
        private var downY = 0f
        private var moved = false
        private var held = false
        private val hold = Runnable {
            held = true
            onHold?.invoke()
        }

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    snapAnimator?.cancel()
                    startX = params.x
                    startY = params.y
                    downX = e.rawX
                    downY = e.rawY
                    moved = false
                    held = false
                    if (onHold != null) handler.postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!moved && !held && hypot(dx, dy) > slop && canDrag()) {
                        moved = true
                        handler.removeCallbacks(hold)
                    }
                    if (moved && attached) {
                        params.x = startX + dx.toInt()
                        params.y = startY + dy.toInt()
                        wm.updateViewLayout(row, params)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(hold)
                    if (moved) {
                        if (mode == Mode.COLLAPSED) snapToEdge() else savePosition()
                    } else if (!held) {
                        onTap()
                    }
                }
                MotionEvent.ACTION_CANCEL -> handler.removeCallbacks(hold)
            }
            return true
        }
    }

    private fun savePosition() {
        getSharedPreferences(POS_PREFS, MODE_PRIVATE).edit().putInt(KEY_X, params.x).putInt(KEY_Y, params.y).apply()
    }

    companion object {
        /** El servicio activo, o null si el usuario no lo ha activado en Accesibilidad. */
        @Volatile
        var instance: FloatingToolbarService? = null
            private set

        private const val POS_PREFS = "bar"
        private const val KEY_X = "x"
        private const val KEY_Y = "y"
        private const val KEY_RECENTS = "recents"
        private const val BUBBLE_LONG_DP = 58
        private const val BUBBLE_SHORT_DP = 24
        private const val SNAP_MS = 160L
        private const val SPLIT_SETTLE_MS = 900L
        private const val TEST_WAIT_MS = 2_500L
        private const val BASE_FLAGS =
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        private const val SIDEBAR_WIDTH_DP = 60
        private const val PANEL_WIDTH_DP = 284
        private const val PANEL_HEIGHT_DP = 470
        private const val MAX_PANEL_FRACTION = 0.62f
        private const val MAX_BAR_FRACTION = 0.8f
    }
}
