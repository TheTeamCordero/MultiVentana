package com.multiventana.ui

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ScrollView
import android.widget.Toast
import com.multiventana.R
import com.multiventana.data.system.FreeformSupport
import com.multiventana.di.AppContainer
import com.multiventana.service.FloatingToolbarService
import com.multiventana.ui.kit.OpenDialogs
import com.multiventana.ui.kit.Palette
import com.multiventana.ui.kit.add
import com.multiventana.ui.kit.button
import com.multiventana.ui.kit.column
import com.multiventana.ui.kit.dp
import com.multiventana.ui.kit.label
import com.multiventana.ui.kit.row
import com.multiventana.ui.kit.shape
import com.multiventana.ui.kit.windowHeightPx

fun Activity.openDeveloperOptions() {
    val opened = runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }.isSuccess
    if (!opened) Toast.makeText(this, R.string.dev_options_hint, Toast.LENGTH_LONG).show()
}

/** Asistente de configuración inicial: cada paso muestra si está listo y ofrece sus botones. */
class SetupDialog(private val activity: Activity, @Suppress("unused") private val c: AppContainer) {
    private val dialog = Dialog(activity, R.style.Sheet)
    private val body = activity.column()

    private class Step(
        val title: Int,
        val desc: Int,
        val done: () -> Boolean,
        val actions: List<Pair<Int, () -> Unit>>,
    )

    private val steps = listOf(
        Step(
            R.string.step_a11y_t, R.string.step_a11y_d, { FloatingToolbarService.instance != null },
            listOf(R.string.action_open_a11y to ::openAccessibility, R.string.action_app_info to ::openAppInfo),
        ),
        Step(
            R.string.step_freeform_t, R.string.step_freeform_d, { FreeformSupport.enabled(activity) == true },
            listOf(R.string.action_dev_options to { activity.openDeveloperOptions() }),
        ),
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
                step.actions.forEachIndexed { n, (text, run) ->
                    card.add(activity.button(activity.getString(text), firstPending && n == 0) { run() }, t = if (n == 0) 12 else 8)
                }
                firstPending = false
            }
            body.add(card, b = 10)
        }
    }

    private fun openAccessibility() {
        runCatching { activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
    }

    private fun openAppInfo() {
        runCatching {
            activity.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}")),
            )
        }
    }

    companion object {
        /** Instancia visible, para refrescarla al volver de los ajustes del sistema. */
        @Volatile
        var current: SetupDialog? = null
            private set
    }
}
