package com.multiventana.domain.usecase

import com.multiventana.domain.layout.PopupLayout
import com.multiventana.domain.layout.SplitLayout
import com.multiventana.domain.model.Bounds
import com.multiventana.domain.model.SplitOrientation

/** Botones de ventana para la app que está delante. */
enum class WindowAction {
    FULLSCREEN, TOP, BOTTOM, FLOAT, CLOSE;

    /**
     * Dónde debe quedar la ventana; null si la acción no la recoloca.
     * «Arriba» y «abajo» son ventanas libres de media pantalla: así se elige la mitad sin depender
     * de la pantalla dividida del fabricante.
     */
    fun bounds(area: Bounds, popupScale: Float, gapPx: Int): Bounds? = when (this) {
        TOP -> halves(area, gapPx)[0]
        BOTTOM -> halves(area, gapPx)[1]
        FLOAT -> PopupLayout(popupScale, gapPx).arrange(area, 1)[0]
        FULLSCREEN, CLOSE -> null
    }

    private fun halves(area: Bounds, gapPx: Int) = SplitLayout(SplitOrientation.STACKED, 0.5f, gapPx).arrange(area, 2)
}
