package com.multiventana.ui

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import com.multiventana.R
import com.multiventana.di.AppContainer
import com.multiventana.domain.model.AppInfo
import com.multiventana.domain.model.LayoutSpec
import com.multiventana.domain.model.LayoutType
import com.multiventana.domain.model.SplitOrientation
import com.multiventana.domain.model.Workspace
import com.multiventana.ui.kit.AppRowView
import com.multiventana.ui.kit.LayoutPreview
import com.multiventana.ui.kit.OpenDialogs
import com.multiventana.ui.kit.windowHeightPx
import com.multiventana.ui.kit.Palette
import com.multiventana.ui.kit.Segmented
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
import java.util.UUID

/**
 * Hoja inferior para crear una distribución: tipo, opciones, vista previa en vivo y selección de apps.
 * Sirve para lanzar ya o para guardar como "espacio" reutilizable.
 */
class LaunchSheet(
    private val activity: Activity,
    private val c: AppContainer,
    initialType: LayoutType,
    private val onSaved: () -> Unit = {},
) {
    private val dialog = Dialog(activity, R.style.Sheet)
    private val flow = LaunchFlow(activity, c)
    private val types = listOf(LayoutType.POPUP, LayoutType.SPLIT, LayoutType.GRID)
    private val popupScales = floatArrayOf(0.45f, 0.62f, 0.8f)
    private val ratios = floatArrayOf(0.5f, 0.6f, 0.7f)

    private var type = initialType
    private var orientation = SplitOrientation.STACKED
    private var ratioIndex = 0
    private var popupIndex = popupScales.indices.minByOrNull { Math.abs(popupScales[it] - c.prefs.popupScale) } ?: 1

    private val selected = mutableListOf<AppInfo>()
    private var allApps: List<AppInfo> = emptyList()
    private val adapter = AppAdapter()

    private lateinit var preview: LayoutPreview
    private lateinit var optionsBox: LinearLayout
    private lateinit var info: TextView
    private lateinit var launchBtn: View
    private lateinit var saveBtn: View

    private val minApps get() = if (type == LayoutType.POPUP) 1 else 2
    private val maxApps get() = if (type == LayoutType.SPLIT) 2 else 4

    private fun spec() = LayoutSpec(type, orientation, ratios[ratioIndex], popupScales[popupIndex])

    fun show() {
        dialog.setContentView(build())
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(MATCH_PARENT, activity.windowHeightPx(0.92f))
            setGravity(Gravity.BOTTOM)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        OpenDialogs.add(dialog)
        dialog.show()
        rebuildOptions()
        refresh()
        c.runner.run({ c.apps.launchableApps() }) { r ->
            allApps = r.getOrDefault(emptyList())
            adapter.items = allApps
        }
    }

    private fun build(): View {
        val root = activity.column().apply {
            background = shape(Palette.SURFACE, activity.dp(24).toFloat()).also {
                it.cornerRadii = floatArrayOf(
                    activity.dp(24).toFloat(), activity.dp(24).toFloat(),
                    activity.dp(24).toFloat(), activity.dp(24).toFloat(), 0f, 0f, 0f, 0f,
                )
            }
            setPadding(activity.dp(16), activity.dp(10), activity.dp(16), activity.dp(14))
        }

        root.add(View(activity).apply { background = shape(Palette.STROKE, activity.dp(2).toFloat()) },
            activity.dp(36), activity.dp(4)).also { (it.layoutParams as LinearLayout.LayoutParams).gravity = Gravity.CENTER_HORIZONTAL }

        val header = activity.row()
        header.add(activity.label(activity.getString(R.string.sheet_title), 18f, Palette.TEXT, true), 0, WRAP_CONTENT, 1f)
        header.add(activity.icon(R.drawable.ic_close, Palette.DIM).apply {
            setPadding(activity.dp(8), activity.dp(8), activity.dp(8), activity.dp(8))
            pressable(0, 20, 0)
            setOnClickListener { dialog.dismiss() }
        }, activity.dp(40), activity.dp(40))
        root.add(header, t = 8, b = 10)

        root.add(Segmented(
            activity,
            listOf(R.string.type_popup, R.string.type_split, R.string.type_grid).map { activity.getString(it) },
            types.indexOf(type),
        ) { i ->
            type = types[i]
            while (selected.size > maxApps) selected.removeAt(selected.size - 1)
            rebuildOptions()
            refresh()
        })

        preview = LayoutPreview(activity)
        root.add(preview, MATCH_PARENT, activity.dp(112), t = 10)

        optionsBox = activity.column()
        root.add(optionsBox, t = 8)

        info = activity.label("", 12f, Palette.DIM)
        root.add(info, t = 10, b = 6)

        val search = EditText(activity).apply {
            hint = activity.getString(R.string.search_hint)
            setHintTextColor(Palette.DIM)
            setTextColor(Palette.TEXT)
            textSize = 14f
            maxLines = 1
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            background = shape(Palette.CARD, activity.dp(12).toFloat())
            setPadding(activity.dp(14), activity.dp(10), activity.dp(14), activity.dp(10))
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    val q = s?.toString().orEmpty().trim().lowercase()
                    adapter.items = if (q.isEmpty()) allApps else allApps.filter { it.label.lowercase().contains(q) }
                }
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) = Unit
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) = Unit
            })
        }
        root.add(search)

        val list = ListView(activity).apply {
            divider = null
            selector = ColorDrawable(Palette.RIPPLE)
            cacheColorHint = Color.TRANSPARENT
            adapter = this@LaunchSheet.adapter
            setOnItemClickListener { _, _, pos, _ -> toggle(this@LaunchSheet.adapter.items[pos]) }
        }
        root.add(list, MATCH_PARENT, 0, 1f, t = 6)

        val buttons = activity.row()
        saveBtn = activity.button(activity.getString(R.string.action_save_space), false) { askNameAndSave() }
        launchBtn = activity.button(activity.getString(R.string.action_start), true) { launch() }
        buttons.add(saveBtn, 0, WRAP_CONTENT, 1f, r = 10)
        buttons.add(launchBtn, 0, WRAP_CONTENT, 1f)
        root.add(buttons, t = 10)
        return root
    }

    private fun rebuildOptions() {
        optionsBox.removeAllViews()
        when (type) {
            LayoutType.POPUP -> optionsBox.add(
                Segmented(
                    activity,
                    listOf(R.string.size_small, R.string.size_medium, R.string.size_large).map { activity.getString(it) },
                    popupIndex,
                ) { popupIndex = it; refresh() },
            )
            LayoutType.SPLIT -> {
                optionsBox.add(
                    Segmented(
                        activity,
                        listOf(R.string.orient_stacked, R.string.orient_side).map { activity.getString(it) },
                        orientation.ordinal,
                    ) { orientation = SplitOrientation.values()[it]; refresh() },
                )
                optionsBox.add(
                    Segmented(activity, listOf("50 / 50", "60 / 40", "70 / 30"), ratioIndex) { ratioIndex = it; refresh() },
                    t = 8,
                )
            }
            LayoutType.GRID -> optionsBox.add(activity.label(activity.getString(R.string.grid_hint), 12f, Palette.DIM))
        }
    }

    private fun refresh() {
        preview.show(c.launchLayout.plan(spec(), maxOf(selected.size, minApps)))
        info.text = activity.getString(R.string.selected_fmt, selected.size, minApps, maxApps)
        val ready = selected.size in minApps..maxApps
        launchBtn.enabledLook(ready)
        saveBtn.enabledLook(ready)
        adapter.notifyDataSetChanged()
    }

    private fun toggle(app: AppInfo) {
        val existing = selected.indexOfFirst { it.component == app.component }
        when {
            existing >= 0 -> selected.removeAt(existing)
            selected.size < maxApps -> selected.add(app)
            else -> Toast.makeText(activity, activity.getString(R.string.max_reached, maxApps), Toast.LENGTH_SHORT).show()
        }
        refresh()
    }

    private fun launch() {
        c.prefs.popupScale = popupScales[popupIndex]
        dialog.dismiss()
        flow.start(spec(), selected.toList())
    }

    private fun askNameAndSave() {
        val input = EditText(activity).apply {
            setTextColor(Palette.TEXT)
            hint = activity.getString(R.string.space_name_hint)
            setHintTextColor(Palette.DIM)
            maxLines = 1
            inputType = android.text.InputType.TYPE_CLASS_TEXT
        }
        val box = activity.column().apply { setPadding(activity.dp(20), activity.dp(8), activity.dp(20), 0) }
        box.add(input)
        AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(R.string.action_save_space)
            .setView(box)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val name = input.text.toString().trim().ifEmpty { activity.getString(R.string.space_default_name) }
                c.workspaces.save(Workspace(UUID.randomUUID().toString(), name, spec(), selected.toList()))
                dialog.dismiss()
                onSaved()
            }
            .show()
    }

    private inner class AppAdapter : BaseAdapter() {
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
            val idx = selected.indexOfFirst { it.component == app.component }
            row.bind(app, if (idx >= 0) "${idx + 1}" else null)
            return row
        }
    }
}
