package com.multiventana.ui

import android.app.Activity
import android.app.AlertDialog
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import com.multiventana.R
import com.multiventana.ui.kit.Palette
import com.multiventana.ui.kit.dp

/** Pide el puerto a mano cuando la app no logra encontrarlo sola. */
object PortDialog {
    fun show(activity: Activity, detail: String, onPort: (Int) -> Unit) {
        val input = EditText(activity)
        input.inputType = InputType.TYPE_CLASS_NUMBER
        input.hint = activity.getString(R.string.port_hint)
        input.setTextColor(Palette.TEXT)
        input.setHintTextColor(Palette.DIM)
        val box = FrameLayout(activity)
        box.setPadding(activity.dp(24), activity.dp(8), activity.dp(24), 0)
        box.addView(input)
        AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(R.string.port_title)
            .setMessage(detail + "\n\n" + activity.getString(R.string.port_message))
            .setView(box)
            .setPositiveButton(R.string.port_try) { _, _ ->
                input.text.toString().trim().toIntOrNull()?.takeIf { it in 1..65535 }?.let(onPort)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
