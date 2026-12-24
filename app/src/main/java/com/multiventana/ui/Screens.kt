package com.multiventana.ui

import android.app.Activity
import android.content.Intent
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.content.res.ColorStateList
import com.multiventana.R
import com.multiventana.di.App
import com.multiventana.di.AppContainer
import com.multiventana.data.system.FreeformSupport
import com.multiventana.domain.usecase.WindowResult
import com.multiventana.domain.model.LayoutSpec
import com.multiventana.domain.model.LayoutType
import com.multiventana.domain.model.SplitOrientation
import com.multiventana.domain.model.Workspace
import com.multiventana.service.FloatingToolbarService
import com.multiventana.ui.kit.Palette
import com.multiventana.ui.kit.add
import com.multiventana.ui.kit.button
import com.multiventana.ui.kit.column
import com.multiventana.ui.kit.dp
import com.multiventana.ui.kit.icon
import com.multiventana.ui.kit.label
import com.multiventana.ui.kit.pressable
import com.multiventana.ui.kit.row
import com.multiventana.ui.kit.shape

interface Screen {
    val root: View
    fun onShow()
}

private fun Activity.scroll(content: LinearLayout): ScrollView {
    content.setPadding(dp(20), dp(20), dp(20), dp(24))
    return ScrollView(this).apply {
        isVerticalScrollBarEnabled = false
        addView(content, MATCH_PARENT, WRAP_CONTENT)
    }
}

private fun Activity.card(): LinearLayout = column().apply {
    pressable(Palette.CARD, 18)
    setPadding(dp(16), dp(16), dp(16), dp(16))
}

private fun Activity.sectionTitle(text: String) = label(text.uppercase(), 11f, Palette.DIM, true).apply {
    letterSpacing = 0.08f
}

// ───────────────────────────── INICIO ─────────────────────────────

class HomeScreen(private val activity: Activity, private val c: AppContainer) : Screen {
    private lateinit var dot: View
    private lateinit var statusTitle: TextView
    private lateinit var statusSub: TextView
    private lateinit var statusBtn: TextView
    private lateinit var toolbarSwitch: Switch
    private lateinit var diagText: TextView
    private lateinit var diagRaw: TextView
    private lateinit var diagCopy: View
    private lateinit var favRow: LinearLayout
    private val flow = LaunchFlow(activity, c)
    private var lastRaw = ""

    override val root: View = build()

    private fun build(): View {
        val a = activity
        val col = a.column()
        col.add(a.label(a.getString(R.string.app_name), 26f, Palette.TEXT, true))
        col.add(a.label(a.getString(R.string.home_tagline), 14f, Palette.DIM), t = 4, b = 20)

        // Estado del acceso
        val status = a.card()
        val top = a.row()
        dot = View(a)
        top.add(dot, a.dp(10), a.dp(10), r = 12)
        val texts = a.column()
        statusTitle = a.label("", 16f, Palette.TEXT, true)
        statusSub = a.label("", 13f, Palette.DIM)
        texts.add(statusTitle)
        texts.add(statusSub, t = 2)
        top.add(texts, 0, WRAP_CONTENT, 1f)
        status.add(top)
        statusBtn = a.button("", true) { SetupDialog(activity, c).show() }
        status.add(statusBtn, t = 14)
        col.add(status, b = 12)

        // Diagnóstico: pregunta al sistema si este equipo permite multiventana
        val diag = a.card()
        diag.add(a.label(a.getString(R.string.diag_title), 15f, Palette.TEXT, true))
        diagText = a.label(a.getString(R.string.diag_idle), 13f, Palette.DIM)
        diag.add(diagText, t = 4)
        diagRaw = a.label("", 11f, Palette.DIM).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            visibility = View.GONE
            setTextIsSelectable(true)
        }
        diag.add(diagRaw, t = 10)
        diag.add(a.button(a.getString(R.string.diag_action), false) { runDiagnosis() }, t = 12)
        diagCopy = a.button(a.getString(R.string.diag_copy), false) { copyReport() }.apply { visibility = View.GONE }
        diag.add(diagCopy, t = 8)
        col.add(diag, b = 24)

        // Favoritas: se eligen una sola vez y se abren con un toque
        col.add(a.sectionTitle(a.getString(R.string.home_favs_title)), b = 10)
        val favs = a.card()
        favRow = a.row()
        favs.add(favRow)
        favs.add(a.button(a.getString(R.string.action_edit_favs), false) { AppPickerSheet(a, c, AppPickerSheet.Mode.FAVORITES) { reloadFavorites() }.show() }, t = 12)
        col.add(favs, b = 24)

        col.add(a.sectionTitle(a.getString(R.string.section_create)), b = 10)
        col.add(tile(R.drawable.ic_popup, R.string.type_popup_full, R.string.type_popup_desc, LayoutType.POPUP), b = 10)
        col.add(tile(R.drawable.ic_split_top, R.string.type_split_full, R.string.type_split_desc, LayoutType.SPLIT), b = 10)
        col.add(tile(R.drawable.ic_apps, R.string.type_grid_full, R.string.type_grid_desc, LayoutType.GRID), b = 24)

        col.add(a.sectionTitle(a.getString(R.string.section_toolbar)), b = 10)
        val bar = a.card()
        val barRow = a.row()
        val barTexts = a.column()
        barTexts.add(a.label(a.getString(R.string.toolbar_title), 15f, Palette.TEXT, true))
        barTexts.add(a.label(a.getString(R.string.toolbar_desc), 13f, Palette.DIM), t = 2)
        barRow.add(barTexts, 0, WRAP_CONTENT, 1f, r = 12)
        toolbarSwitch = Switch(a).apply { styleSwitch(this) }
        barRow.add(toolbarSwitch, WRAP_CONTENT, WRAP_CONTENT)
        bar.add(barRow)
        col.add(bar)
        return a.scroll(col)
    }

    private fun tile(iconRes: Int, title: Int, desc: Int, type: LayoutType): View {
        val a = activity
        val card = a.row().apply {
            pressable(Palette.CARD, 18)
            setPadding(a.dp(14), a.dp(14), a.dp(14), a.dp(14))
            setOnClickListener { LaunchSheet(a, c, type).show() }
        }
        val badge = a.icon(iconRes, Palette.ACCENT).apply {
            setPadding(a.dp(11), a.dp(11), a.dp(11), a.dp(11))
            background = shape(Palette.ACCENT_SOFT, a.dp(14).toFloat())
        }
        card.add(badge, a.dp(48), a.dp(48), r = 14)
        val t = a.column()
        t.add(a.label(a.getString(title), 16f, Palette.TEXT, true))
        t.add(a.label(a.getString(desc), 13f, Palette.DIM), t = 2)
        card.add(t, 0, WRAP_CONTENT, 1f)
        card.add(a.icon(R.drawable.ic_chevron_right, Palette.DIM), a.dp(24), a.dp(24))
        return card
    }

    /** Abre los Ajustes del teléfono como ventana flotante y mide lo que pasó de verdad. */
    private fun runDiagnosis() {
        java.io.File(activity.filesDir, App.CRASH_FILE).delete()
        val service = FloatingToolbarService.instance
        if (service == null) {
            Toast.makeText(activity, R.string.err_no_access, Toast.LENGTH_LONG).show()
            return
        }
        val settings = settingsApp()
        if (settings == null) {
            Toast.makeText(activity, R.string.err_generic, Toast.LENGTH_LONG).show()
            return
        }
        diagText.setText(R.string.diag_running)
        service.testWindow(settings) { result, window, screen, error ->
            val message = activity.getString(
                when (result) {
                    WindowResult.FLOATING -> R.string.test_ok
                    WindowResult.NOT_FLOATING -> R.string.test_full
                    WindowResult.NOT_FOUND -> R.string.test_none
                },
            )
            val freeform = when (FreeformSupport.enabled(activity)) {
                true -> "activadas"
                false -> "apagadas"
                null -> "no se puede leer"
            }
            val low = activity.getSystemService(android.app.ActivityManager::class.java).isLowRamDevice
            lastRaw = listOf(
                "Teléfono: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
                "Android: ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT})",
                "low_ram: $low",
                "Ventanas libres: $freeform",
                "Resultado: $result",
                "Ventana: ${window ?: "no encontrada"}",
                "Pantalla: $screen",
                "App probada: ${settings.component}",
                "Error: ${error ?: "ninguno"}",
            ).joinToString("\n")
            diagText.text = message
            diagRaw.text = lastRaw
            diagRaw.visibility = View.VISIBLE
            diagCopy.visibility = View.VISIBLE
        }
    }

    private fun settingsApp(): com.multiventana.domain.model.AppInfo? {
        val intent = android.content.Intent(Settings.ACTION_SETTINGS)
        val info = activity.packageManager.resolveActivity(intent, 0)?.activityInfo ?: return null
        return com.multiventana.domain.model.AppInfo("Ajustes", info.packageName, "${info.packageName}/${info.name}")
    }

    private fun copyReport() {
        val cm = activity.getSystemService(android.content.ClipboardManager::class.java)
        cm.setPrimaryClip(android.content.ClipData.newPlainText("MultiVentana", lastRaw))
        Toast.makeText(activity, R.string.copied, Toast.LENGTH_SHORT).show()
    }

    private fun reloadFavorites() {
        val a = activity
        favRow.removeAllViews()
        val favs = c.favorites.all()
        if (favs.isEmpty()) {
            favRow.add(a.label(a.getString(R.string.home_favs_empty), 13f, Palette.DIM), WRAP_CONTENT, WRAP_CONTENT, 1f)
            return
        }
        favs.take(MAX_FAVS_SHOWN).forEach { app ->
            val img = ImageView(a).apply {
                pressable(0, 12, 0)
                setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4))
                setOnClickListener { flow.startApp(app) }
            }
            c.iconLoader.load(app, img)
            favRow.add(img, a.dp(44), a.dp(44), r = 8)
        }
    }

    override fun onShow() {
        val ready = FloatingToolbarService.instance != null
        reloadFavorites()
        dot.background = shape(if (ready) Palette.OK else Palette.WARN, activity.dp(5).toFloat())
        statusTitle.setText(if (ready) R.string.status_ready else R.string.status_perm)
        statusSub.setText(if (ready) R.string.status_ready_sub else R.string.status_perm_sub)
        statusBtn.visibility = if (ready) View.GONE else View.VISIBLE
        statusBtn.setText(R.string.action_setup)

        showCrashIfAny()
        toolbarSwitch.setOnCheckedChangeListener(null)
        toolbarSwitch.isChecked = ready && c.prefs.showBubble
        toolbarSwitch.setOnCheckedChangeListener { _, on -> toggleToolbar(on) }
    }

    /** Si la app se cerró sola la última vez, enseña el motivo para poder copiarlo. */
    private fun showCrashIfAny() {
        val file = java.io.File(activity.filesDir, App.CRASH_FILE)
        if (!file.isFile) return
        val text = runCatching { file.readText().take(CRASH_MAX_CHARS) }.getOrNull() ?: return
        lastRaw = text
        diagText.text = activity.getString(R.string.diag_last_crash)
        diagRaw.text = text
        diagRaw.visibility = View.VISIBLE
        diagCopy.visibility = View.VISIBLE
    }

    private fun toggleToolbar(on: Boolean) {
        val service = FloatingToolbarService.instance
        if (service == null) {
            toolbarSwitch.isChecked = false
            SetupDialog(activity, c).show()
            return
        }
        c.prefs.showBubble = on
        if (on) service.showBar() else service.hideBar()
    }

    private companion object {
        const val MAX_FAVS_SHOWN = 6
        const val CRASH_MAX_CHARS = 3500
    }
}

// ───────────────────────────── ESPACIOS ─────────────────────────────

class SpacesScreen(private val activity: Activity, private val c: AppContainer) : Screen {
    private val list = activity.column()
    private val flow = LaunchFlow(activity, c)

    override val root: View = build()

    private fun build(): View {
        val a = activity
        val col = a.column()
        val head = a.row()
        val titles = a.column()
        titles.add(a.label(a.getString(R.string.nav_spaces), 26f, Palette.TEXT, true))
        titles.add(a.label(a.getString(R.string.spaces_tagline), 14f, Palette.DIM), t = 4)
        head.add(titles, 0, WRAP_CONTENT, 1f)
        head.add(a.icon(R.drawable.ic_add, Palette.ACCENT_ON).apply {
            setPadding(a.dp(12), a.dp(12), a.dp(12), a.dp(12))
            pressable(Palette.ACCENT, 16, 0)
            setOnClickListener { LaunchSheet(a, c, LayoutType.SPLIT) { reload() }.show() }
        }, a.dp(48), a.dp(48))
        col.add(head, b = 20)
        col.add(list)
        return a.scroll(col)
    }

    override fun onShow() = reload()

    private fun reload() {
        val a = activity
        list.removeAllViews()
        val items = c.workspaces.all()
        if (items.isEmpty()) {
            list.add(a.label(a.getString(R.string.spaces_empty), 14f, Palette.DIM).apply { gravity = Gravity.CENTER }, t = 48)
            return
        }
        items.forEach { list.add(card(it), b = 12) }
    }

    private fun card(w: Workspace): View {
        val a = activity
        val card = a.card()
        val head = a.row()
        head.add(a.label(w.name, 17f, Palette.TEXT, true), 0, WRAP_CONTENT, 1f)
        head.add(a.icon(R.drawable.ic_close, Palette.DIM).apply {
            setPadding(a.dp(6), a.dp(6), a.dp(6), a.dp(6))
            pressable(0, 16, 0)
            setOnClickListener { c.workspaces.delete(w.id); reload() }
        }, a.dp(32), a.dp(32))
        card.add(head)
        card.add(a.label(describe(w.spec), 12f, Palette.ACCENT, true), t = 2, b = 12)
        val icons = a.row()
        w.apps.forEach { app ->
            val img = ImageView(a)
            c.iconLoader.load(app, img)
            icons.add(img, a.dp(32), a.dp(32), r = 8)
        }
        card.add(icons)
        card.add(a.button(a.getString(R.string.action_start), true) { flow.start(w.spec, w.apps) }, t = 14)
        return card
    }

    private fun describe(spec: LayoutSpec): String = when (spec.type) {
        LayoutType.POPUP -> activity.getString(R.string.type_popup_full)
        LayoutType.GRID -> activity.getString(R.string.type_grid_full)
        LayoutType.SPLIT -> {
            val pct = (spec.ratio * 100).toInt()
            val orient = activity.getString(
                if (spec.orientation == SplitOrientation.STACKED) R.string.orient_stacked else R.string.orient_side,
            )
            "${activity.getString(R.string.type_split_full)} · $pct/${100 - pct} · $orient"
        }
    }
}

// ───────────────────────────── AJUSTES ─────────────────────────────

class SettingsScreen(private val activity: Activity, private val c: AppContainer) : Screen {
    private lateinit var gapLabel: TextView

    override val root: View = build()

    private fun build(): View {
        val a = activity
        val col = a.column()
        col.add(a.label(a.getString(R.string.nav_settings), 26f, Palette.TEXT, true))
        col.add(a.label(a.getString(R.string.settings_tagline), 14f, Palette.DIM), t = 4, b = 20)

        col.add(a.sectionTitle(a.getString(R.string.section_unlock)), b = 10)
        val card = a.card()
        card.add(a.label(a.getString(R.string.unlock_steps), 13f, Palette.DIM).apply { setLineSpacing(0f, 1.25f) })
        card.add(a.button(a.getString(R.string.action_dev_options), true) { a.openDeveloperOptions() }, t = 12)
        col.add(card, b = 24)

        col.add(a.sectionTitle(a.getString(R.string.section_windows)), b = 10)
        val windows = a.card()
        gapLabel = a.label("", 14f, Palette.TEXT)
        windows.add(gapLabel)
        windows.add(SeekBar(a).apply {
            max = GAP_MAX_DP
            progress = c.prefs.gapDp
            progressTintList = ColorStateList.valueOf(Palette.ACCENT)
            thumbTintList = ColorStateList.valueOf(Palette.ACCENT)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    c.prefs.gapDp = p
                    gapLabel.text = a.getString(R.string.gap_fmt, p)
                }
                override fun onStartTrackingTouch(s: SeekBar) = Unit
                override fun onStopTrackingTouch(s: SeekBar) = Unit
            })
        }, t = 8)
        gapLabel.text = a.getString(R.string.gap_fmt, c.prefs.gapDp)
        col.add(windows, b = 24)

        col.add(a.sectionTitle(a.getString(R.string.section_guide)), b = 10)
        val guide = a.card()
        guide.add(a.label(a.getString(R.string.guide_title), 15f, Palette.TEXT, true))
        guide.add(a.label(a.getString(R.string.guide_steps), 13f, Palette.DIM).apply { setLineSpacing(0f, 1.25f) }, t = 8)
        guide.add(a.button(a.getString(R.string.action_open_wizard), true) { SetupDialog(a, c).show() }, t = 12)
        col.add(guide)
        return a.scroll(col)
    }

    override fun onShow() = Unit

    private companion object {
        const val GAP_MAX_DP = 16
    }
}

private fun styleSwitch(sw: Switch) {
    val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
    sw.thumbTintList = ColorStateList(states, intArrayOf(Palette.ACCENT, Palette.DIM))
    sw.trackTintList = ColorStateList(states, intArrayOf(Palette.ACCENT_SOFT, Palette.STROKE))
}
