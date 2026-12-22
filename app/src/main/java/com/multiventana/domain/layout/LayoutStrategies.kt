package com.multiventana.domain.layout

import com.multiventana.domain.model.Bounds
import com.multiventana.domain.model.LayoutSpec
import com.multiventana.domain.model.LayoutType
import com.multiventana.domain.model.SplitOrientation

/** Strategy: cada forma de repartir ventanas es una implementación intercambiable (OCP). */
interface LayoutStrategy {
    fun arrange(area: Bounds, count: Int): List<Bounds>
}

/** Dos ventanas: arriba/abajo o izquierda/derecha con proporción configurable. */
class SplitLayout(
    private val orientation: SplitOrientation,
    private val ratio: Float,
    private val gap: Int,
) : LayoutStrategy {
    override fun arrange(area: Bounds, count: Int): List<Bounds> {
        if (count <= 1) return listOf(area)
        val first = ratio.coerceIn(0.2f, 0.8f)
        return when (orientation) {
            SplitOrientation.STACKED -> {
                val cut = area.top + ((area.height - gap) * first).toInt()
                listOf(
                    Bounds(area.left, area.top, area.right, cut),
                    Bounds(area.left, cut + gap, area.right, area.bottom),
                )
            }
            SplitOrientation.SIDE_BY_SIDE -> {
                val cut = area.left + ((area.width - gap) * first).toInt()
                listOf(
                    Bounds(area.left, area.top, cut, area.bottom),
                    Bounds(cut + gap, area.top, area.right, area.bottom),
                )
            }
        }
    }
}

/** 2 → apiladas; 3 → 2 arriba + 1 ancha abajo; 4 → 2×2. */
class GridLayout(private val gap: Int) : LayoutStrategy {
    override fun arrange(area: Bounds, count: Int): List<Bounds> {
        if (count <= 1) return listOf(area)
        val cols = if (count == 2) 1 else 2
        val rows = (count + cols - 1) / cols
        val cellW = (area.width - gap * (cols - 1)) / cols
        val cellH = (area.height - gap * (rows - 1)) / rows
        return List(count) { i ->
            val row = i / cols
            val col = i % cols
            val top = area.top + row * (cellH + gap)
            val bottom = if (row == rows - 1) area.bottom else top + cellH
            val spansRow = cols > 1 && i == count - 1 && count % cols == 1
            if (spansRow) {
                Bounds(area.left, top, area.right, bottom)
            } else {
                val left = area.left + col * (cellW + gap)
                Bounds(left, top, left + cellW, bottom)
            }
        }
    }
}

/** Ventanas flotantes en cascada, centradas, con tamaño relativo a la pantalla. */
class PopupLayout(private val scale: Float, private val step: Int) : LayoutStrategy {
    override fun arrange(area: Bounds, count: Int): List<Bounds> {
        val s = scale.coerceIn(0.3f, 0.95f)
        val w = (area.width * s).toInt()
        val h = (area.height * s).toInt()
        val baseL = area.left + (area.width - w) / 2
        val baseT = area.top + (area.height - h) / 2
        return List(count) { i ->
            val o = ((i - (count - 1) / 2f) * step).toInt()
            shiftInside(Bounds(baseL + o, baseT + o, baseL + o + w, baseT + o + h), area)
        }
    }

    private fun shiftInside(b: Bounds, area: Bounds): Bounds {
        val dx = when {
            b.left < area.left -> area.left - b.left
            b.right > area.right -> area.right - b.right
            else -> 0
        }
        val dy = when {
            b.top < area.top -> area.top - b.top
            b.bottom > area.bottom -> area.bottom - b.bottom
            else -> 0
        }
        return Bounds(b.left + dx, b.top + dy, b.right + dx, b.bottom + dy)
    }
}

/** Fábrica: único punto que conoce qué estrategia corresponde a cada [LayoutType]. */
class LayoutFactory {
    fun create(spec: LayoutSpec, gapPx: Int): LayoutStrategy = when (spec.type) {
        LayoutType.POPUP -> PopupLayout(spec.popupScale, gapPx.coerceAtLeast(POPUP_MIN_STEP))
        LayoutType.SPLIT -> SplitLayout(spec.orientation, spec.ratio, gapPx)
        LayoutType.GRID -> GridLayout(gapPx)
    }

    private companion object {
        const val POPUP_MIN_STEP = 48
    }
}
