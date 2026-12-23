package com.multiventana.ui.bar

import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.InsetDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.multiventana.R
import com.multiventana.domain.model.AppInfo
import com.multiventana.domain.usecase.StripContent
import com.multiventana.ui.kit.IconLoader
import com.multiventana.ui.kit.Palette
import com.multiventana.ui.kit.dp
import com.multiventana.ui.kit.icon
import com.multiventana.ui.kit.label
import com.multiventana.ui.kit.pressable
import com.multiventana.ui.kit.shape

internal const val BAR_BG = 0xF2141922.toInt()

/** ScrollView que nunca supera una altura máxima (la barra no debe salirse de la pantalla). */
internal class MaxHeightScrollView(ctx: Context, private val maxPx: Int) : ScrollView(ctx) {
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(maxPx, MeasureSpec.AT_MOST))
    }
}

/** Botón redondo con icono, común a la barra y al panel. */
internal fun Context.barButton(res: Int, tint: Int, onClick: () -> Unit): ImageView =
    icon(res, tint).apply {
        setPadding(dp(10), dp(10), dp(10), dp(10))
        pressable(0, 22, 0)
        setOnClickListener { onClick() }
    }

/**
 * Tira larga de apps (esquema 2): asa arriba, recientes, línea, favoritas y, abajo,
 * el botón que abre y cierra el rectángulo de todas las apps.
 * [onApp] recibe la app y si ya está abierta (entonces se trae al frente en vez de lanzarla).
 */
internal class SideBarView(
    ctx: Context,
    private val icons: IconLoader,
    maxHeightPx: Int,
    handleTouch: View.OnTouchListener,
    private val onApp: (AppInfo, Boolean) -> Unit,
    private val onToggle: () -> Unit,
) : LinearLayout(ctx) {

    private var content = StripContent(emptyList(), emptyList())
    private var running: Set<String> = emptySet()
    private val list = LinearLayout(ctx)
    private val toggle: ImageView

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(6), dp(2), dp(6), dp(8))
        background = shape(BAR_BG, dp(30).toFloat(), Palette.STROKE, dp(1))

        list.orientation = VERTICAL
        list.gravity = Gravity.CENTER_HORIZONTAL

        val handle = View(ctx)
        handle.background = InsetDrawable(shape(Palette.DIM, dp(2).toFloat()), dp(10), dp(9), dp(10), dp(9))
        handle.setOnTouchListener(handleTouch)
        addView(handle, LinearLayout.LayoutParams(dp(40), dp(22)))

        val scroll = MaxHeightScrollView(ctx, (maxHeightPx - dp(96)).coerceAtLeast(dp(120)))
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = OVER_SCROLL_NEVER
        scroll.addView(list, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        toggle = context.barButton(R.drawable.ic_apps, Palette.TEXT) { onToggle() }
        toggle.pressable(Palette.CARD, 14, Palette.STROKE)
        val toggleParams = LinearLayout.LayoutParams(dp(TILE_DP), dp(TILE_DP))
        toggleParams.topMargin = dp(4)
        addView(toggle, toggleParams)
        rebuild()
    }

    fun setContent(next: StripContent, runningNow: Set<String>) {
        if (next == content && runningNow == running) return
        content = next
        running = runningNow
        rebuild()
    }

    /** Cuadrícula cuando el rectángulo está cerrado; flecha hacia el borde cuando está abierto. */
    fun setPanelOpen(open: Boolean, edgeOnRight: Boolean) {
        val res = when {
            !open -> R.drawable.ic_apps
            edgeOnRight -> R.drawable.ic_chevron_right
            else -> R.drawable.ic_chevron_left
        }
        toggle.setImageResource(res)
    }

    private fun rebuild() {
        list.removeAllViews()
        content.recents.forEach { list.addView(appButton(it)) }
        if (content.recents.isNotEmpty() && content.favorites.isNotEmpty()) list.addView(divider())
        content.favorites.forEach { list.addView(appButton(it)) }
    }

    private fun appButton(app: AppInfo): View {
        val active = app.packageName in running
        val button = ImageView(context)
        icons.load(app, button)
        button.setPadding(dp(5), dp(5), dp(5), dp(5))
        if (active) button.background = shape(Palette.ACCENT_SOFT, dp(14).toFloat()) else button.pressable(0, 14, 0)
        button.layoutParams = LinearLayout.LayoutParams(dp(TILE_DP), dp(TILE_DP))
        button.setOnClickListener { onApp(app, active) }
        return button
    }

    private fun divider(): View {
        val line = View(context)
        line.setBackgroundColor(Palette.STROKE)
        val lp = LinearLayout.LayoutParams(dp(28), dp(2))
        lp.setMargins(0, dp(6), 0, dp(6))
        line.layoutParams = lp
        return line
    }

    private companion object {
        const val TILE_DP = 48
    }
}

/**
 * Rectángulo con todas las apps (esquema 1): buscador arriba, título y cuadrícula.
 * Los controles de ventana ya no van aquí: irán en la barra superior de cada ventana.
 */
internal class AppsPanelView(
    ctx: Context,
    private val icons: IconLoader,
    heightPx: Int,
    private val onApp: (AppInfo) -> Unit,
    onEditFavorites: () -> Unit,
    onSearchFocus: (Boolean) -> Unit,
) : LinearLayout(ctx) {

    private var all: List<AppInfo> = emptyList()
    private val gridAdapter = GridAdapter()
    private val search = EditText(ctx)
    private val grid = GridView(ctx)

    init {
        orientation = VERTICAL
        setPadding(dp(10), dp(10), dp(10), dp(10))
        background = shape(BAR_BG, dp(24).toFloat(), Palette.STROKE, dp(1))

        search.hint = ctx.getString(R.string.search_hint)
        search.setHintTextColor(Palette.DIM)
        search.setTextColor(Palette.TEXT)
        search.textSize = 14f
        search.isSingleLine = true
        search.imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        search.setPadding(dp(14), 0, dp(14), 0)
        search.background = shape(Palette.CARD, dp(18).toFloat(), Palette.STROKE, dp(1))
        search.setOnFocusChangeListener { _, hasFocus -> onSearchFocus(hasFocus) }
        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                applyFilter(s?.toString().orEmpty())
            }

            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        })

        val top = LinearLayout(ctx)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        top.addView(search, LinearLayout.LayoutParams(0, dp(40), 1f))
        top.addView(ctx.barButton(R.drawable.ic_add, Palette.ACCENT) { onEditFavorites() }, LinearLayout.LayoutParams(dp(40), dp(40)))
        addView(top, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val title = ctx.label(ctx.getString(R.string.apps_available), 14f, Palette.TEXT, true)
        val titleParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        titleParams.topMargin = dp(12)
        titleParams.leftMargin = dp(6)
        addView(title, titleParams)

        grid.numColumns = COLUMNS
        grid.stretchMode = GridView.STRETCH_COLUMN_WIDTH
        grid.verticalSpacing = dp(2)
        grid.selector = ColorDrawable(0)
        grid.isVerticalScrollBarEnabled = false
        grid.overScrollMode = OVER_SCROLL_NEVER
        grid.adapter = gridAdapter
        val gridParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (heightPx - dp(104)).coerceAtLeast(dp(120)),
        )
        gridParams.topMargin = dp(4)
        addView(grid, gridParams)
    }

    fun setApps(apps: List<AppInfo>) {
        all = apps
        applyFilter(search.text.toString())
    }

    /** Mientras se escribe en el buscador, tocar el teclado no debe cerrar el panel. */
    fun isSearching(): Boolean = search.hasFocus()

    /** Limpia el buscador y esconde el teclado al cerrar el panel. */
    fun reset() {
        search.setText("")
        search.clearFocus()
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
    }

    private fun applyFilter(query: String) {
        val q = query.trim()
        gridAdapter.items = if (q.isEmpty()) all else all.filter { it.label.contains(q, ignoreCase = true) }
    }

    private inner class GridAdapter : BaseAdapter() {
        var items: List<AppInfo> = emptyList()
            set(value) {
                field = value
                notifyDataSetChanged()
            }

        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val cell = convertView as? Cell ?: Cell(context)
            cell.bind(items[position])
            return cell
        }
    }

    /** Una app de la cuadrícula: icono y nombre de una línea. */
    private inner class Cell(ctx: Context) : LinearLayout(ctx) {
        private val iconView = ImageView(ctx)
        private val name = ctx.label("", 10f, Palette.DIM)
        private var current: AppInfo? = null

        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(2), dp(6), dp(2), dp(4))
            pressable(0, 12, 0)
            setOnClickListener { current?.let(onApp) }
            addView(iconView, LinearLayout.LayoutParams(dp(40), dp(40)))
            name.maxLines = 1
            name.ellipsize = TextUtils.TruncateAt.END
            name.gravity = Gravity.CENTER
            addView(name, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        fun bind(app: AppInfo) {
            current = app
            icons.load(app, iconView)
            name.text = app.label
        }
    }

    private companion object {
        const val COLUMNS = 4
    }
}
