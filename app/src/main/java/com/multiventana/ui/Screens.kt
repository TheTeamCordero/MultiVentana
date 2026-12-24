package com.multiventana.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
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
import com.multiventana.domain.model.AppError
import com.multiventana.domain.model.LayoutSpec
import com.multiventana.domain.model.LayoutType
import com.multiventana.domain.model.SplitOrientation
import com.multiventana.domain.model.SystemFlag
import com.multiventana.domain.model.Verdict
import com.multiventana.domain.model.Workspace
import com.multiventana.domain.port.AccessState
import com.multiventana.service.FloatingToolbarService
import com.multiventana.ui.kit.Palette
import com.multiventana.ui.kit.add
import com.multiventana.ui.kit.button
import com.multiventana.ui.kit.column
import com.multiventana.ui.kit.dp
import com.multiventana.ui.kit.enabledLook
import com.multiventana.ui.kit.icon
import com.multiventana.ui.kit.label
import com.multiventana.ui.kit.pressable
import com.multiventana.ui.kit.row
import com.multiventana.ui.kit.shape
import com.multiventana.ui.kit.toMessage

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
    private var lastState = AccessState.NOT_RUNNING

    override val root: View = build()

    private fun build(): View {
        val a = activity
        val col = a.column()
        col.add(a.label(a.getString(R.string.app_name), 26f, Palette.TEXT, true))
        col.add(a.label(a.getString(R.string.home_tagline), 14f, Palette.DIM), t = 4, b = 20)

        if (a.isLowRam()) {
            col.add(a.button("Modo Go: ventanas que sí funcionan en este teléfono", true) {
                a.startActivity(Intent(a, GoActivity::class.java))
            }, b = 12)
        }

        col.add(a.button("Modo launcher", false) { enableLauncher(a) }, b = 12)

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
        statusBtn = a.button("", true) { onStatusAction() }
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

    private fun runDiagnosis() {
        java.io.File(activity.filesDir, App.CRASH_FILE).delete()
        if (c.access.state() == AccessState.NEEDS_PERMISSION) {
            Toast.makeText(activity, R.string.err_no_access, Toast.LENGTH_LONG).show()
            return
        }
        diagText.setText(R.string.diag_running)
        c.runner.run({
            // Si la conexión aún no estaba lista (justo al abrir la app), se intenta primero.
            if (c.access.state() != AccessState.READY) c.access.connect().getOrThrow()
            c.inspector.inspect().getOrThrow()
        }) { r ->
            r.onSuccess { ins ->
                val rep = ins.report
                lastRaw = ins.raw
                diagRaw.text = ins.raw
                diagRaw.visibility = View.VISIBLE
                diagCopy.visibility = View.VISIBLE
                val message = when (rep.verdict) {
                    Verdict.OK -> R.string.verdict_ok
                    Verdict.NEEDS_FREEFORM -> R.string.verdict_freeform
                    Verdict.BLOCKED_LOW_RAM -> R.string.verdict_low_ram
                    Verdict.BLOCKED_NO_MULTIWINDOW -> R.string.verdict_blocked
                    Verdict.UNKNOWN -> R.string.verdict_unknown
                }
                diagText.text = activity.getString(R.string.diag_result, rep.model, rep.android, activity.getString(message))
            }
            r.onFailure {
                val detail = c.access.lastError() ?: (it as? AppError.Shell)?.detail ?: it.message ?: "?"
                lastRaw = "Fallo del análisis: ${it.javaClass.simpleName}\nMotivo: $detail\nEstado: ${c.access.state()}"
                diagText.text = activity.getString(R.string.diag_failed)
                diagRaw.text = lastRaw
                diagRaw.visibility = View.VISIBLE
                diagCopy.visibility = View.VISIBLE
            }
        }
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

    private fun onStatusAction() {
        when (lastState) {
            AccessState.NEEDS_PERMISSION -> SetupDialog(activity, c).show()
            AccessState.NOT_RUNNING -> {
                statusBtn.enabledLook(false)
                c.runner.run({ c.access.connect().getOrThrow() }) { r ->
                    statusBtn.enabledLook(true)
                    r.onFailure {
                        val why = c.access.lastError() ?: it.message ?: "?"
                        PortDialog.show(activity, activity.getString(R.string.connect_fail_fmt, why)) { port -> connectToPort(port) }
                    }
                    onShow()
                }
            }
            AccessState.READY -> Unit
        }
    }

    private fun connectToPort(port: Int) {
        statusBtn.enabledLook(false)
        c.runner.run({ c.access.connectToPort(port).getOrThrow() }) { r ->
            statusBtn.enabledLook(true)
            r.onFailure {
                val why = c.access.lastError() ?: it.message ?: "?"
                Toast.makeText(activity, activity.getString(R.string.connect_fail_fmt, why), Toast.LENGTH_LONG).show()
            }
            onShow()
        }
    }

    override fun onShow() {
        lastState = c.access.state()
        reloadFavorites()
        val (color, title, sub, action) = when (lastState) {
            AccessState.READY -> Quad(Palette.OK, R.string.status_ready, R.string.status_ready_sub, 0)
            AccessState.NEEDS_PERMISSION -> Quad(Palette.WARN, R.string.status_perm, R.string.status_perm_sub, R.string.action_setup)
            AccessState.NOT_RUNNING -> Quad(Palette.DANGER, R.string.status_off, R.string.status_off_sub, R.string.action_connect)
        }
        dot.background = shape(color, activity.dp(5).toFloat())
        statusTitle.setText(title)
        val err = if (lastState == AccessState.READY) null else c.access.lastError()
        statusSub.text = if (err == null) activity.getString(sub) else "${activity.getString(sub)}\n⚠ $err"
        statusBtn.visibility = if (action == 0) View.GONE else View.VISIBLE
        if (action != 0) statusBtn.setText(action)

        showCrashIfAny()
        toolbarSwitch.setOnCheckedChangeListener(null)
        toolbarSwitch.isChecked = FloatingToolbarService.running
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
        if (!on) {
            FloatingToolbarService.stop(activity)
            return
        }
        if (!Settings.canDrawOverlays(activity)) {
            toolbarSwitch.isChecked = false
            activity.requestOverlay()
            return
        }
        FloatingToolbarService.start(activity)
    }

    private companion object {
        const val MAX_FAVS_SHOWN = 6
        const val CRASH_MAX_CHARS = 3500
    }

    private data class Quad(val color: Int, val title: Int, val sub: Int, val action: Int)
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
    private val switches = LinkedHashMap<SystemFlag, Switch>()
    private lateinit var gapLabel: TextView
    private lateinit var undoButton: TextView

    override val root: View = build()

    private fun build(): View {
        val a = activity
        val col = a.column()
        col.add(a.label(a.getString(R.string.nav_settings), 26f, Palette.TEXT, true))
        col.add(a.label(a.getString(R.string.settings_tagline), 14f, Palette.DIM), t = 4, b = 20)

        col.add(a.sectionTitle(a.getString(R.string.section_unlock)), b = 10)
        val card = a.card()
        flagRow(card, SystemFlag.FREEFORM, R.string.flag_freeform, R.string.flag_freeform_desc)
        flagRow(card, SystemFlag.FORCE_RESIZABLE, R.string.flag_resizable, R.string.flag_resizable_desc)
        flagRow(card, SystemFlag.NON_RESIZABLE_MULTI, R.string.flag_nonresizable, R.string.flag_nonresizable_desc)
        flagRow(card, SystemFlag.LEGACY_FREEFORM, R.string.flag_legacy, R.string.flag_legacy_desc)
        card.add(a.button(a.getString(R.string.action_unlock_all), true) { setAll(true) }, t = 6)
        undoButton = a.button(a.getString(R.string.action_undo), false) { confirmUndo() }
        undoButton.visibility = View.GONE
        card.add(undoButton, t = 8)
        card.add(a.label(a.getString(R.string.unlock_note), 12f, Palette.DIM), t = 10)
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

    private fun flagRow(parent: LinearLayout, flag: SystemFlag, title: Int, desc: Int) {
        val a = activity
        val r = a.row()
        val t = a.column()
        t.add(a.label(a.getString(title), 15f, Palette.TEXT, true))
        t.add(a.label(a.getString(desc), 12f, Palette.DIM), t = 2)
        r.add(t, 0, WRAP_CONTENT, 1f, r = 12)
        val sw = Switch(a).also { styleSwitch(it) }
        switches[flag] = sw
        r.add(sw, WRAP_CONTENT, WRAP_CONTENT)
        parent.add(r, b = 16)
    }

    override fun onShow() {
        refreshUndo()
        val ready = c.access.state() == AccessState.READY
        switches.values.forEach { it.enabledLook(ready) }
        if (!ready) return
        c.runner.run({ SystemFlag.values().associateWith { c.unlocker.readRaw(it).getOrThrow() == "1" } }) { r ->
            r.getOrNull()?.forEach { (flag, on) -> bind(flag, on) }
        }
    }

    /** Fija el estado visual sin disparar el listener y lo reconecta. */
    private fun bind(flag: SystemFlag, on: Boolean) {
        val sw = switches.getValue(flag)
        sw.setOnCheckedChangeListener(null)
        sw.isChecked = on
        sw.setOnCheckedChangeListener { _, value -> confirmChange(listOf(flag), value) }
    }

    private fun flagTitle(flag: SystemFlag): Int = when (flag) {
        SystemFlag.FREEFORM -> R.string.flag_freeform
        SystemFlag.FORCE_RESIZABLE -> R.string.flag_resizable
        SystemFlag.NON_RESIZABLE_MULTI -> R.string.flag_nonresizable
        SystemFlag.LEGACY_FREEFORM -> R.string.flag_legacy
    }

    /** Ningún cambio en el sistema se hace sin que el usuario lo confirme viendo el valor actual. */
    private fun confirmChange(flags: List<SystemFlag>, value: Boolean) {
        val a = activity
        val message = if (flags.size == 1) {
            val verb = a.getString(if (value) R.string.verb_on else R.string.verb_off)
            val now = a.getString(if (value) R.string.state_off else R.string.state_on)
            a.getString(R.string.confirm_one_fmt, verb, a.getString(flagTitle(flags.first())), now)
        } else {
            a.getString(R.string.confirm_all_fmt)
        }
        fun cancelled() {
            // Con un solo interruptor, vuelve a su posición anterior.
            if (flags.size == 1) bind(flags.first(), !value)
        }
        AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(R.string.confirm_title)
            .setMessage(message)
            .setPositiveButton(R.string.action_apply) { _, _ -> applyFlags(flags, value) }
            .setNegativeButton(android.R.string.cancel) { _, _ -> cancelled() }
            .setOnCancelListener { cancelled() }
            .show()
    }

    private fun applyFlags(flags: List<SystemFlag>, value: Boolean) {
        if (c.access.state() != AccessState.READY) {
            Toast.makeText(activity, R.string.err_no_access, Toast.LENGTH_LONG).show()
            onShow()
            return
        }
        c.runner.run({
            // Copia de los valores originales: solo la primera vez, para poder deshacerlo todo.
            if (!c.rollback.hasSnapshot()) {
                c.rollback.save(SystemFlag.values().associateWith { c.unlocker.readRaw(it).getOrThrow() })
            }
            flags.forEach { c.unlocker.write(it, value).getOrThrow() }
        }) { r ->
            r.onSuccess {
                flags.forEach { bind(it, value) }
                Toast.makeText(activity, R.string.unlock_done, Toast.LENGTH_LONG).show()
            }
            r.onFailure {
                Toast.makeText(activity, it.toMessage(activity), Toast.LENGTH_LONG).show()
                onShow()
            }
            refreshUndo()
        }
    }

    private fun setAll(value: Boolean) {
        if (c.access.state() != AccessState.READY) {
            Toast.makeText(activity, R.string.err_no_access, Toast.LENGTH_LONG).show()
            return
        }
        confirmChange(switches.keys.toList(), value)
    }

    private fun refreshUndo() {
        undoButton.visibility = if (c.rollback.hasSnapshot()) View.VISIBLE else View.GONE
    }

    private fun confirmUndo() {
        AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(R.string.action_undo)
            .setMessage(R.string.undo_message)
            .setPositiveButton(R.string.action_apply) { _, _ -> undo() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun undo() {
        c.runner.run({
            c.rollback.load().forEach { (flag, raw) -> c.unlocker.restore(flag, raw).getOrThrow() }
            c.rollback.clear()
        }) { r ->
            r.onSuccess { Toast.makeText(activity, R.string.undo_done, Toast.LENGTH_LONG).show() }
            r.onFailure { Toast.makeText(activity, it.toMessage(activity), Toast.LENGTH_LONG).show() }
            refreshUndo()
            onShow()
        }
    }

    private companion object {
        const val GAP_MAX_DP = 16
    }
}

private fun styleSwitch(sw: Switch) {
    val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
    sw.thumbTintList = ColorStateList(states, intArrayOf(Palette.ACCENT, Palette.DIM))
    sw.trackTintList = ColorStateList(states, intArrayOf(Palette.ACCENT_SOFT, Palette.STROKE))
}
