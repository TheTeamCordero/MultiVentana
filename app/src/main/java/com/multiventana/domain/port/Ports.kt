package com.multiventana.domain.port

import com.multiventana.domain.model.AppInfo
import com.multiventana.domain.model.Bounds
import com.multiventana.domain.model.Workspace

interface AppRepository {
    fun launchableApps(): List<AppInfo>

    /** Paquetes que no se muestran como recientes (launcher, SystemUI, esta app). */
    fun protectedPackages(): Set<String>
}

interface WindowController {
    fun launchFreeform(app: AppInfo, bounds: Bounds?): Result<Unit>
    fun launchFullscreen(app: AppInfo): Result<Unit> = Result.success(Unit)

    /** Abre junto a la app actual (solo tiene efecto con la pantalla ya dividida). */
    fun launchAdjacent(app: AppInfo): Result<Unit> = Result.success(Unit)
}

interface WorkspaceRepository {
    fun all(): List<Workspace>
    fun save(workspace: Workspace)
    fun delete(id: String)
}

interface FavoritesRepository {
    fun all(): List<AppInfo>
    fun save(apps: List<AppInfo>)
}

interface ScreenProvider {
    /** Área disponible para ventanas (sin barra de estado ni de navegación). */
    fun usableBounds(): Bounds
    val density: Float
}

interface UserPrefs {
    var popupScale: Float
    var gapDp: Int

    /** El usuario quiere ver la burbuja. */
    var showBubble: Boolean
}
