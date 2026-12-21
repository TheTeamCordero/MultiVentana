package com.multiventana.ui.kit

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.multiventana.domain.model.Arrangement

/** Tokens de diseño: tema oscuro (ahorra batería en AMOLED) con acento turquesa. */
object Palette {
    val BG = 0xFF0B0E13.toInt()
    val SURFACE = 0xFF141922.toInt()
    val CARD = 0xFF1B212C.toInt()
    val STROKE = 0xFF262E3B.toInt()
    val TEXT = 0xFFE8ECF3.toInt()
    val DIM = 0xFF8A94A6.toInt()
    val ACCENT = 0xFF5EEAD4.toInt()
    val ACCENT_ON = 0xFF04201C.toInt()
    val ACCENT_SOFT = 0x335EEAD4
    val DANGER = 0xFFFF6B6B.toInt()
    val OK = 0xFF4ADE80.toInt()
    val WARN = 0xFFFBBF24.toInt()
    val RIPPLE = 0x22FFFFFF
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
fun View.dp(v: Int): Int = context.dp(v)

fun shape(fill: Int, radiusPx: Float, stroke: Int = 0, strokePx: Int = 0) = GradientDrawable().apply {
    setColor(fill)
    cornerRadius = radiusPx
    if (strokePx > 0) setStroke(strokePx, stroke)
}

/** Fondo redondeado con efecto ripple. */
fun View.pressable(fill: Int, radiusDp: Int, stroke: Int = Palette.STROKE) {
    val r = dp(radiusDp).toFloat()
    background = RippleDrawable(
        ColorStateList.valueOf(Palette.RIPPLE),
        shape(fill, r, stroke, if (stroke != 0) dp(1) else 0),
        shape(Color.WHITE, r),
    )
    isClickable = true
}

fun View.enabledLook(on: Boolean) {
    isEnabled = on
    alpha = if (on) 1f else 0.4f
}

fun Context.label(value: CharSequence, sizeSp: Float = 14f, color: Int = Palette.TEXT, bold: Boolean = false) =
    TextView(this).apply {
        text = value
        textSize = sizeSp
        setTextColor(color)
        typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
    }

fun Context.icon(res: Int, tint: Int = Palette.TEXT) = ImageView(this).apply {
    setImageResource(res)
    imageTintList = ColorStateList.valueOf(tint)
}

fun Context.button(text: CharSequence, primary: Boolean, onClick: () -> Unit) =
    label(text, 14f, if (primary) Palette.ACCENT_ON else Palette.TEXT, true).apply {
        gravity = Gravity.CENTER
        setPadding(dp(18), dp(13), dp(18), dp(13))
        pressable(if (primary) Palette.ACCENT else Palette.CARD, 14, if (primary) 0 else Palette.STROKE)
        setOnClickListener { onClick() }
    }

/** Añade un hijo con márgenes en dp. */
fun LinearLayout.add(
    child: View,
    width: Int = MATCH_PARENT,
    height: Int = WRAP_CONTENT,
    weight: Float = 0f,
    l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0,
): View {
    addView(child, LinearLayout.LayoutParams(width, height, weight).also { it.setMargins(dp(l), dp(t), dp(r), dp(b)) })
    return child
}

fun Context.column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
fun Context.row() = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
}

/** Selector segmentado (tipo pestañas) con una opción activa. */
class Segmented(
    context: Context,
    options: List<String>,
    selected: Int,
    private val onChange: (Int) -> Unit,
) : LinearLayout(context) {
    private val cells = ArrayList<TextView>()
    var index = selected
        private set

    init {
        orientation = HORIZONTAL
        background = shape(Palette.SURFACE, dp(12).toFloat(), Palette.STROKE, dp(1))
        setPadding(dp(3), dp(3), dp(3), dp(3))
        options.forEachIndexed { i, text ->
            val cell = context.label(text, 13f, Palette.DIM, true).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(6), dp(9), dp(6), dp(9))
                setOnClickListener { select(i, true) }
            }
            cells += cell
            addView(cell, LayoutParams(0, WRAP_CONTENT, 1f))
        }
        paint()
    }

    fun select(i: Int, notify: Boolean = false) {
        index = i
        paint()
        if (notify) onChange(i)
    }

    private fun paint() {
        cells.forEachIndexed { i, cell ->
            val on = i == index
            cell.setTextColor(if (on) Palette.ACCENT_ON else Palette.DIM)
            cell.background = if (on) shape(Palette.ACCENT, dp(9).toFloat()) else null
        }
    }
}

/** Mini-pantalla que dibuja el reparto de ventanas (usa las mismas estrategias que el lanzamiento real). */
class LayoutPreview(context: Context) : View(context) {
    private var arrangement: Arrangement? = null
    private val rect = RectF()
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.STROKE
        style = Paint.Style.STROKE
        strokeWidth = dp(2).toFloat()
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.ACCENT_SOFT }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.ACCENT
        style = Paint.Style.STROKE
        strokeWidth = dp(1).toFloat()
    }
    private val number = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.TEXT
        textAlign = Paint.Align.CENTER
        textSize = dp(14).toFloat()
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    fun show(value: Arrangement) {
        arrangement = value
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val a = arrangement ?: return
        val pad = dp(6)
        val s = minOf((width - 2f * pad) / a.area.width, (height - 2f * pad) / a.area.height)
        val ox = (width - a.area.width * s) / 2f
        val oy = (height - a.area.height * s) / 2f
        val radius = dp(6).toFloat()
        rect.set(ox, oy, ox + a.area.width * s, oy + a.area.height * s)
        canvas.drawRoundRect(rect, radius, radius, framePaint)
        a.cells.forEachIndexed { i, b ->
            rect.set(
                ox + (b.left - a.area.left) * s, oy + (b.top - a.area.top) * s,
                ox + (b.right - a.area.left) * s, oy + (b.bottom - a.area.top) * s,
            )
            canvas.drawRoundRect(rect, radius, radius, fill)
            canvas.drawRoundRect(rect, radius, radius, line)
            canvas.drawText("${i + 1}", rect.centerX(), rect.centerY() + number.textSize / 3f, number)
        }
    }
}

/** Registro de diálogos abiertos: se cierran al recrear la pantalla (cambio de tamaño) para no filtrar ventanas. */
object OpenDialogs {
    private val open = java.util.Collections.synchronizedList(ArrayList<Dialog>())

    fun add(d: Dialog) {
        open.removeAll { !it.isShowing }
        open += d
    }

    fun dismissAll() {
        val copy = synchronized(open) { open.toList() }
        copy.forEach { runCatching { it.dismiss() } }
        open.clear()
    }
}

/** Altura útil real de la ventana de la app (no de la pantalla): vale también en ventanas flotantes. */
fun Context.windowHeightPx(fraction: Float): Int =
    (resources.configuration.screenHeightDp * resources.displayMetrics.density * fraction).toInt()

/** Fila de lista: icono + nombre + marca (número, ✓ o círculo vacío). */
class AppRowView(ctx: Context, private val icons: IconLoader) : LinearLayout(ctx) {
    private val iconView = ImageView(ctx)
    private val name = ctx.label("", 15f, Palette.TEXT).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val badge = ctx.label("", 12f, Palette.ACCENT_ON, true).apply { gravity = Gravity.CENTER }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), dp(8), dp(4), dp(8))
        add(iconView, dp(40), dp(40))
        add(name, 0, WRAP_CONTENT, 1f, l = 14, r = 8)
        add(badge, dp(24), dp(24))
    }

    /** [mark] = null → sin seleccionar. */
    fun bind(app: com.multiventana.domain.model.AppInfo, mark: String?) {
        name.text = app.label
        icons.load(app, iconView)
        if (mark != null) {
            badge.text = mark
            badge.background = shape(Palette.ACCENT, dp(12).toFloat())
        } else {
            badge.text = ""
            badge.background = shape(0, dp(12).toFloat(), Palette.STROKE, dp(1))
        }
    }
}
