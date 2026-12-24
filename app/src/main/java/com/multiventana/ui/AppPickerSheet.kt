package com.multiventana.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Toast
import com.multiventana.R
import com.multiventana.di.AppContainer
import com.multiventana.domain.model.AppInfo
import com.multiventana.ui.kit.AppRowView
import com.multiventana.ui.kit.OpenDialogs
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
import com.multiventana.ui.kit.toMessage
import com.multiventana.ui.kit.windowHeightPx

/**
 * Selector de apps reutilizable:
 *  - FAVORITES: marca varias y se guardan una sola vez.
 *  - LAUNCH: un toque abre la app como ventana flotante.
 */
class AppPickerSheet(
    private val activity: Activity,
    private val c: AppContainer,
    private val mode: Mode,
    private val onClosed: () -> Unit = {},
) {
    enum class Mode { FAVORITES, LAUNCH }

    private val dialog = Dialog(activity, R.style.Sheet)
    private val selected = LinkedHashMap<String, AppInfo>()
    private var all: List<AppInfo> = emptyList()
    private val adapter = Adapter()

    fun show() {
        if (mode == Mode.FAVORITES) c.favorites.all().forEach { selected[it.component] = it }
        dialog.setContentView(build())
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(MATCH_PARENT, activity.windowHeightPx(0.9f))
            setGravity(Gravity.BOTTOM)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dialog.setOnDismissListener { onClosed() }
        OpenDialogs.add(dialog)
        dialog.show()
        c.runner.run({ c.apps.launchableApps() }) { r ->
            all = r.getOrDefault(emptyList())
            adapter.items = all
            if (all.isEmpty()) Toast.makeText(activity, R.string.apps_hidden_hint, Toast.LENGTH_LONG).show()
        }
    }

    private fun build(): View {
        val root = activity.column().apply {
            background = shape(Palette.SURFACE, 0f).also {
                val r = activity.dp(24).toFloat()
                it.cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            setPadding(activity.dp(16), activity.dp(12), activity.dp(16), activity.dp(14))
        }
        val title = if (mode == Mode.FAVORITES) R.string.picker_title_fav else R.string.picker_title_launch
        val head = activity.row()
        head.add(activity.label(activity.getString(title), 18f, Palette.TEXT, true), 0, WRAP_CONTENT, 1f)
        head.add(activity.icon(R.drawable.ic_close, Palette.DIM).apply {
            setPadding(activity.dp(8), activity.dp(8), activity.dp(8), activity.dp(8))
            pressable(0, 20, 0)
            setOnClickListener { dialog.dismiss() }
        }, activity.dp(40), activity.dp(40))
        root.add(head, b = 10)

        val search = EditText(activity).apply {
            hint = activity.getString(R.string.search_hint)
            setHintTextColor(Palette.DIM)
            setTextColor(Palette.TEXT)
            textSize = 14f
            maxLines = 1
            inputType = InputType.TYPE_CLASS_TEXT
            background = shape(Palette.CARD, activity.dp(12).toFloat())
            setPadding(activity.dp(14), activity.dp(10), activity.dp(14), activity.dp(10))
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    val q = s?.toString().orEmpty().trim().lowercase()
                    adapter.items = if (q.isEmpty()) all else all.filter { it.label.lowercase().contains(q) }
                }
                override fun beforeTextChanged(s: CharSequence?, st: Int, n: Int, a: Int) = Unit
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, n: Int) = Unit
            })
        }
        root.add(search)

        val list = ListView(activity).apply {
            divider = null
            selector = ColorDrawable(Palette.RIPPLE)
            cacheColorHint = Color.TRANSPARENT
            adapter = this@AppPickerSheet.adapter
            setOnItemClickListener { _, _, pos, _ -> onPick(this@AppPickerSheet.adapter.items[pos]) }
        }
        root.add(list, MATCH_PARENT, 0, 1f, t = 6)

        if (mode == Mode.FAVORITES) {
            root.add(activity.button(activity.getString(R.string.action_save), true) {
                c.favorites.save(selected.values.toList())
                dialog.dismiss()
            }, t = 10)
        }
        return root
    }

    private fun onPick(app: AppInfo) {
        if (mode == Mode.FAVORITES) {
            if (selected.remove(app.component) == null && selected.size < com.multiventana.domain.usecase.StripBuilder.MAX_FAVORITES) selected[app.component] = app
            adapter.notifyDataSetChanged()
            return
        }
        dialog.dismiss()
        c.runner.run({
            Thread.sleep(SETTLE_MS)
            c.launchApp(app).getOrThrow()
        }) { r ->
            r.onFailure { Toast.makeText(activity, it.toMessage(activity), Toast.LENGTH_LONG).show() }
        }
    }

    private inner class Adapter : BaseAdapter() {
        var items: List<AppInfo> = emptyList()
            set(value) {
                field = value
                notifyDataSetChanged()
            }

        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val app = items[position]
            val row = (convertView as? AppRowView) ?: AppRowView(parent.context, c.iconLoader)
            val mark = if (mode == Mode.FAVORITES && app.component in selected) "✓" else null
            row.bind(app, mark)
            return row
        }
    }

    private companion object {
        const val SETTLE_MS = 150L
    }
}
