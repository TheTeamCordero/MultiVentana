package com.multiventana.domain.usecase

import com.multiventana.domain.layout.LayoutFactory
import com.multiventana.domain.model.AppInfo
import com.multiventana.domain.model.Arrangement
import com.multiventana.domain.model.LayoutSpec
import com.multiventana.domain.model.LayoutType
import com.multiventana.domain.port.ScreenProvider
import com.multiventana.domain.port.UserPrefs
import com.multiventana.domain.port.WindowController

/** Abre varias apps a la vez repartidas según un [LayoutSpec] (flotantes, dividida o cuadrícula). */
class LaunchLayout(
    private val windows: WindowController,
    private val screen: ScreenProvider,
    private val factory: LayoutFactory,
    private val prefs: UserPrefs,
    /** Pausa entre ventanas: el sistema descarta aperturas demasiado seguidas. */
    private val pause: () -> Unit = {},
) {
    /** Calcula el reparto sin lanzar nada: lo usa también la vista previa de la UI. */
    fun plan(spec: LayoutSpec, count: Int): Arrangement {
        val area = screen.usableBounds()
        val gap = (prefs.gapDp * screen.density).toInt()
        return Arrangement(area, factory.create(spec, gap).arrange(area, count))
    }

    operator fun invoke(spec: LayoutSpec, apps: List<AppInfo>): Result<Unit> = runCatching {
        require(apps.isNotEmpty()) { "Sin apps" }
        val plan = plan(spec, apps.size)
        apps.zip(plan.cells).forEachIndexed { i, (app, bounds) ->
            if (i > 0) pause()
            windows.launchFreeform(app, bounds).getOrThrow()
        }
    }
}

/** Abre una sola app como ventana flotante; cada llamada se desplaza un poco para no tapar la anterior. */
class LaunchApp(
    private val windows: WindowController,
    private val screen: ScreenProvider,
    private val factory: LayoutFactory,
    private val prefs: UserPrefs,
) {
    private var next = 0

    operator fun invoke(app: AppInfo): Result<Unit> = runCatching {
        val spec = LayoutSpec(LayoutType.POPUP, popupScale = prefs.popupScale)
        val cells = factory.create(spec, (prefs.gapDp * screen.density).toInt()).arrange(screen.usableBounds(), CASCADE)
        val bounds = cells[next % CASCADE]
        next++
        windows.launchFreeform(app, bounds).getOrThrow()
    }

    private companion object {
        const val CASCADE = 4
    }
}

/** Lo que se ve en la tira: las recientes arriba y las favoritas abajo (6 huecos en total). */
data class StripContent(val recents: List<AppInfo>, val favorites: List<AppInfo>)

object StripBuilder {
    const val MAX_RECENTS = 3
    const val MAX_FAVORITES = 16

    /** Hasta 16 favoritas y 3 recientes (sin repetir). */
    fun build(favorites: List<AppInfo>, candidates: List<AppInfo>): StripContent {
        val favs = favorites.take(MAX_FAVORITES)
        val taken = favs.map { it.packageName }.toSet()
        val recents = candidates
            .filter { it.packageName !in taken }
            .distinctBy { it.packageName }
            .take(MAX_RECENTS)
        return StripContent(recents, favs)
    }
}

