package com.multiventana.domain.usecase

import com.multiventana.domain.model.Bounds

enum class WindowResult { FLOATING, NOT_FLOATING, NOT_FOUND }

/** Decide, midiendo la ventana que apareció, si de verdad se abrió en pequeño. */
object WindowCheck {
    private const val MAX_AREA_FRACTION = 0.8

    fun evaluate(window: Bounds?, screen: Bounds): WindowResult {
        if (window == null) return WindowResult.NOT_FOUND
        val area = window.width.toLong() * window.height
        val total = screen.width.toLong() * screen.height
        // Una mitad de pantalla dividida ocupa todo el ancho (o alto): no cuenta como flotante.
        val narrower = window.width < screen.width * 0.98
        val shorter = window.height < screen.height * 0.98
        return if (area < total * MAX_AREA_FRACTION && narrower && shorter) WindowResult.FLOATING
        else WindowResult.NOT_FLOATING
    }
}
