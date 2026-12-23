package com.multiventana.domain.usecase

import com.multiventana.domain.layout.LayoutFactory
import com.multiventana.domain.model.AppError
import com.multiventana.domain.model.AppInfo
import com.multiventana.domain.model.Arrangement
import com.multiventana.domain.model.LayoutSpec
import com.multiventana.domain.model.LayoutType
import com.multiventana.domain.model.SplitOrientation
import com.multiventana.domain.model.WindowAction
import com.multiventana.domain.port.AppRepository
import com.multiventana.domain.port.ScreenProvider
import com.multiventana.domain.port.UserPrefs
import com.multiventana.domain.port.WindowController

/** Abre varias apps a la vez repartidas según un [LayoutSpec] (flotantes, dividida o cuadrícula). */
class LaunchLayout(
    private val windows: WindowController,
    private val screen: ScreenProvider,
    private val factory: LayoutFactory,
    private val prefs: UserPrefs,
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
        apps.zip(plan.cells).forEach { (app, bounds) -> windows.launchFreeform(app, bounds).getOrThrow() }
    }
}

/** Aplica una acción de la barra flotante a la app que está en primer plano. */
class ApplyWindowAction(
    private val windows: WindowController,
    private val screen: ScreenProvider,
    private val factory: LayoutFactory,
    private val prefs: UserPrefs,
    private val apps: AppRepository,
) {
    operator fun invoke(action: WindowAction): Result<Unit> = runCatching {
        val task = windows.focusedTask() ?: throw AppError.NoFocus
        if (task.packageName in apps.protectedPackages()) throw AppError.Protected
        val area = screen.usableBounds()
        val half = factory.create(LayoutSpec(LayoutType.SPLIT, SplitOrientation.STACKED, 0.5f), 0)
            .arrange(area, 2)
        val side = factory.create(LayoutSpec(LayoutType.SPLIT, SplitOrientation.SIDE_BY_SIDE, 0.5f), 0)
            .arrange(area, 2)
        when (action) {
            WindowAction.FULLSCREEN -> windows.setFullscreen(task)
            WindowAction.SPLIT_TOP -> windows.place(task, half[0])
            WindowAction.SPLIT_BOTTOM -> windows.place(task, half[1])
            WindowAction.SPLIT_LEFT -> windows.place(task, side[0])
            WindowAction.SPLIT_RIGHT -> windows.place(task, side[1])
            WindowAction.POPUP -> windows.place(
                task,
                factory.create(LayoutSpec(LayoutType.POPUP, popupScale = prefs.popupScale), 0)
                    .arrange(area, 1)[0],
            )
            WindowAction.CLOSE -> windows.close(task)
        }.getOrThrow()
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

/** Apps abiertas ahora para la barra lateral: sin las del sistema, sin repetidas y en orden de uso. */
class ListRunningApps(private val windows: WindowController) {
    operator fun invoke(known: Map<String, AppInfo>, hidden: Set<String>, limit: Int): List<AppInfo> =
        windows.runningTasks().asSequence()
            .map { it.packageName }
            .distinct()
            .filter { it !in hidden }
            .mapNotNull { known[it] }
            .take(limit)
            .toList()
}

/** Lo que se ve en la tira: las recientes arriba y las favoritas abajo (6 huecos en total). */
data class StripContent(val recents: List<AppInfo>, val favorites: List<AppInfo>)

object StripBuilder {
    const val SLOTS = 6
    const val MAX_FAVORITES = 3

    /** Hasta 3 favoritas; el resto de huecos se rellena con las apps usadas hace poco (sin repetir). */
    fun build(favorites: List<AppInfo>, candidates: List<AppInfo>): StripContent {
        val favs = favorites.take(MAX_FAVORITES)
        val taken = favs.map { it.packageName }.toSet()
        val recents = candidates
            .filter { it.packageName !in taken }
            .distinctBy { it.packageName }
            .take(SLOTS - favs.size)
        return StripContent(recents, favs)
    }
}

/** Apps usadas hace poco (primero las abiertas ahora) y cuáles están abiertas. */
data class Recents(val apps: List<AppInfo>, val running: Set<String>)

class ListRecentApps(private val windows: WindowController) {
    operator fun invoke(known: Map<String, AppInfo>, hidden: Set<String>, limit: Int): Recents {
        val running = windows.runningTasks().map { it.packageName }
        val ordered = (running + windows.recentTasks().map { it.packageName }).distinct()
        val apps = ordered.asSequence()
            .filter { it !in hidden }
            .mapNotNull { known[it] }
            .take(limit)
            .toList()
        return Recents(apps, running.toSet())
    }
}
