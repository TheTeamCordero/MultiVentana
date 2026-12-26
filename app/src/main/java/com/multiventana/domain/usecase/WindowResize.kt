package com.multiventana.domain.usecase

import com.multiventana.domain.model.Bounds
import kotlin.math.abs
import kotlin.math.roundToInt

/** Agranda o achica una ventana alrededor de su centro, sin salirse de la pantalla. */
object WindowResize {
    const val GROW = 1.2f
    const val SHRINK = 0.8f
    private const val TOLERANCE_PX = 8

    fun scale(window: Bounds, area: Bounds, factor: Float): Bounds {
        val width = (window.width * factor).roundToInt()
            .coerceIn((area.width * 0.4f).toInt(), (area.width * 0.95f).toInt())
        val height = (window.height * factor).roundToInt()
            .coerceIn((area.height * 0.3f).toInt(), (area.height * 0.9f).toInt())
        val left = (window.left + (window.width - width) / 2).coerceIn(area.left, area.right - width)
        val top = (window.top + (window.height - height) / 2).coerceIn(area.top, area.bottom - height)
        return Bounds(left, top, left + width, top + height)
    }

    /** La esquina inferior derecha se mueve [dx], [dy]; la superior izquierda no se mueve. */
    fun fromCorner(window: Bounds, area: Bounds, dx: Int, dy: Int): Bounds {
        val minRight = window.left + (area.width * 0.4f).toInt()
        val minBottom = window.top + (area.height * 0.3f).toInt()
        val right = (window.right + dx).coerceIn(minRight.coerceAtMost(area.right), area.right)
        val bottom = (window.bottom + dy).coerceIn(minBottom.coerceAtMost(area.bottom), area.bottom)
        return Bounds(window.left, window.top, right, bottom)
    }

    fun same(a: Bounds, b: Bounds): Boolean =
        abs(a.left - b.left) <= TOLERANCE_PX && abs(a.top - b.top) <= TOLERANCE_PX &&
            abs(a.right - b.right) <= TOLERANCE_PX && abs(a.bottom - b.bottom) <= TOLERANCE_PX
}
