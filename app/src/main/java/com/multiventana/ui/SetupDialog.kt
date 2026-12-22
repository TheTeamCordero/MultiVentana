package com.multiventana.ui

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import com.multiventana.R
import com.multiventana.di.AppContainer
import com.multiventana.domain.port.AccessState
import com.multiventana.service.PairingService
import com.multiventana.ui.kit.OpenDialogs
import com.multiventana.ui.kit.Palette
import com.multiventana.ui.kit.windowHeightPx
import com.multiventana.ui.kit.add
import com.multiventana.ui.kit.button
import com.multiventana.ui.kit.column
import com.multiventana.ui.kit.dp
import com.multiventana.ui.kit.icon
import com.multiventana.ui.kit.label
import com.multiventana.ui.kit.row
import com.multiventana.ui.kit.shape
import com.multiventana.ui.kit.toMessage

/** Asistente de configuración inicial: cada paso muestra si está listo y ofrece su botón. */
class SetupDialog(private val activity: Activity, private val c: AppContainer) {
    private val dialog = Dialog(activity, R.style.Sheet)
    private val body = activity.column()

    private class Step(val title: Int, val desc: Int, val action: Int, val done: () -> Boolean, val run: () -> Unit)

    private val steps = listOf(
        Step(R.string.step_notif_t, R.string.step_notif_d, R.string.action_allow, ::notificationsOk, ::askNotifications),
        Step(R.string.step_overlay_t, R.string.step_overlay_d, R.string.action_open, { Settings.canDrawOverlays(activity) }, ::openOverlay),
        Step(R.string.step_battery_t, R.string.step_battery_d, R.string.action_allow, ::batteryOk, ::askBattery),
        Step(R.string.step_pair_t, R.string.step_pair_d, R.string.action_pair, { c.access.state() != AccessState.NEEDS_PERMISSION }, ::startPairing),
        Step(R.string.step_connect_t, R.string.step_connect_d, R.string.action_connect, { c.access.state() == AccessState.READY }, ::connect),
    )

    fun show() {
        val root = activity.column().apply {
            background = shape(Palette.SURFACE, 0f).also {
                val r = activity.dp(24).toFloat()
                it.cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            setPadding(activity.dp(16), activity.dp(14), activity.dp(16), activity.dp(14))
        }
        val head = activity.row()
        head.add(activity.label(activity.getString(R.string.setup_title), 18f, Palette.TEXT, true), 0, WRAP_CONTENT, 1f)
        head.add(activity.button(activity.getString(R.string.action_close), false) { dialog.dismiss() }, WRAP_CONTENT, WRAP_CONTENT)
        root.add(head)
        root.add(activity.label(activity.getString(R.string.setup_intro), 13f, Palette.DIM), t = 6, b = 14)
        root.add(ScrollView(activity).apply { addView(body, MATCH_PARENT, WRAP_CONTENT) }, MATCH_PARENT, 0, 1f)

        dialog.setContentView(root)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(MATCH_PARENT, activity.windowHeightPx(0.88f))
            setGravity(Gravity.BOTTOM)
        }
        dialog.setOnDismissListener { if (current === this) current = null }
        current = this
        refresh()
        OpenDialogs.add(dialog)
        dialog.show()
    }

    /** Vuelve a dibujar los pasos con su estado actual. */
    fun refresh() {
        body.removeAllViews()
        var firstPending = true
        steps.forEachIndexed { i, step ->
            val done = step.done()
            val card = activity.column().apply {
                background = shape(Palette.CARD, activity.dp(16).toFloat(), Palette.STROKE, activity.dp(1))
                setPadding(activity.dp(14), activity.dp(14), activity.dp(14), activity.dp(14))
            }
            val top = activity.row()
            top.add(
                activity.label(if (done) "✓" else "${i + 1}", 13f, if (done) Palette.ACCENT_ON else Palette.TEXT, true).apply {
                    gravity = Gravity.CENTER
                    background = shape(if (done) Palette.OK else Palette.STROKE, activity.dp(14).toFloat())
                },
                activity.dp(28), activity.dp(28), r = 12,
            )
            top.add(activity.label(activity.getString(step.title), 15f, Palette.TEXT, true), 0, WRAP_CONTENT, 1f)
            card.add(top)
            card.add(activity.label(activity.getString(step.desc), 13f, Palette.DIM).apply { setLineSpacing(0f, 1.2f) }, t = 8)
            if (!done) {
                card.add(activity.button(activity.getString(step.action), firstPending) { step.run() }, t = 12)
                firstPending = false
            }
            body.add(card, b = 10)
        }
        body.add(rootCard(), b = 10)
    }

    /** Alternativa para teléfonos con root: sin depuración inalámbrica. */
    private fun rootCard(): View {
        val card = activity.column().apply {
            background = shape(Palette.CARD, activity.dp(16).toFloat(), Palette.STROKE, activity.dp(1))
            setPadding(activity.dp(14), activity.dp(14), activity.dp(14), activity.dp(14))
        }
        card.add(activity.label(activity.getString(R.string.root_title), 15f, Palette.TEXT, true))
        card.add(activity.label(activity.getString(R.string.root_desc), 13f, Palette.DIM), t = 6)
        val usingRoot = c.prefs.useRoot
        card.add(
            activity.button(activity.getString(if (usingRoot) R.string.action_use_adb else R.string.action_use_root), false) {
                c.prefs.useRoot = !usingRoot
                if (c.prefs.useRoot) {
                    c.runner.run({ c.access.connect().getOrThrow() }) { r ->
                        r.onFailure { Toast.makeText(activity, R.string.root_denied, Toast.LENGTH_LONG).show() }
                        refresh()
                    }
                }
                refresh()
            },
            t = 12,
        )
        return card
    }

    private fun notificationsOk() =
        Build.VERSION.SDK_INT < 33 ||
            activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun askNotifications() {
        if (Build.VERSION.SDK_INT >= 33) activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    private fun batteryOk() =
        activity.getSystemService(android.os.PowerManager::class.java)?.isIgnoringBatteryOptimizations(activity.packageName) == true

    @android.annotation.SuppressLint("BatteryLife")
    private fun askBattery() {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${activity.packageName}"))
        val ok = runCatching { activity.startActivity(direct) }.isSuccess
        if (!ok) runCatching { activity.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
    }

    private fun openOverlay() {
        activity.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${activity.packageName}")))
    }

    private fun startPairing() {
        if (!notificationsOk()) {
            Toast.makeText(activity, R.string.pair_need_notif, Toast.LENGTH_LONG).show()
            return
        }
        PairingService.start(activity)
        val opened = runCatching {
            activity.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        }.isSuccess
        if (!opened) Toast.makeText(activity, R.string.dev_options_hint, Toast.LENGTH_LONG).show()
    }

    private fun connect() {
        c.runner.run({ c.access.connect().getOrThrow() }) { r ->
            r.onSuccess {
                Toast.makeText(activity, R.string.connect_ok, Toast.LENGTH_SHORT).show()
                c.runner.run({ c.keepAlive.apply() }) { }
            }
            r.onFailure {
                val why = c.access.lastError() ?: it.message ?: "?"
                Toast.makeText(activity, activity.getString(R.string.connect_fail_fmt, why), Toast.LENGTH_LONG).show()
            }
            refresh()
        }
    }

    companion object {
        /** Instancia visible, para refrescarla cuando cambia un permiso o la conexión. */
        @Volatile
        var current: SetupDialog? = null
            private set
    }
}
