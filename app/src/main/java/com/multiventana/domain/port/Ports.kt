package com.multiventana.domain.port

import com.multiventana.domain.model.AppInfo
import com.multiventana.domain.model.Bounds
import com.multiventana.domain.model.Inspection
import com.multiventana.domain.model.SystemFlag
import com.multiventana.domain.model.TaskInfo
import com.multiventana.domain.model.Workspace

data class ShellResult(val exitCode: Int, val out: String, val err: String) {
    val ok: Boolean get() = exitCode == 0

    companion object {
        const val NO_ACCESS = -100
        fun noAccess() = ShellResult(NO_ACCESS, "", "no_access")
    }
}

/** Ejecuta comandos con privilegios de shell. Implementable con Shizuku, root, ADB, etc. */
interface ShellExecutor {
    fun exec(command: String): ShellResult
}

enum class AccessState {
    /** Conectado: se pueden ejecutar comandos. */
    READY,

    /** Nunca vinculado: hay que hacer la configuración inicial. */
    NEEDS_PERMISSION,

    /** Vinculado pero sin conexión (Wi-Fi o depuración inalámbrica apagados). */
    NOT_RUNNING,
}

/** Estado y conexión del acceso privilegiado (separado de ShellExecutor: ISP). */
interface PrivilegedAccess {
    fun state(): AccessState

    /** Reconecta con una sesión ya vinculada. Bloqueante: llamar fuera del hilo principal. */
    fun connect(): Result<Unit>

    /** Avisa de cambios de estado. Devuelve una función para dejar de observar. */
    fun observe(onChange: () -> Unit): () -> Unit

    /** Conecta usando un puerto que escribe el usuario (el que muestra «Dirección IP y puerto»). */
    fun connectToPort(port: Int): Result<Unit> = connect()

    /** Motivo del último fallo de conexión o vinculación (para enseñarlo al usuario). */
    fun lastError(): String? = null
}

/** Vinculación inicial con un código de 6 dígitos. */
interface DevicePairing {
    fun pair(code: String): Result<Unit>
}

interface AppRepository {
    fun launchableApps(): List<AppInfo>

    /** Paquetes que nunca se deben cerrar ni reubicar (launcher, SystemUI, esta app). */
    fun protectedPackages(): Set<String>
}

interface WindowController {
    fun launchFreeform(app: AppInfo, bounds: Bounds?): Result<Unit>
    fun focusedTask(): TaskInfo?
    fun place(task: TaskInfo, bounds: Bounds): Result<Unit>
    fun setFullscreen(task: TaskInfo): Result<Unit>
    fun close(task: TaskInfo): Result<Unit>

    /** Tareas abiertas ahora mismo (para la barra lateral). */
    fun runningTasks(): List<TaskInfo> = emptyList()

    /** Tareas usadas hace poco (ya cerradas o en segundo plano), de la más reciente a la más antigua. */
    fun recentTasks(): List<TaskInfo> = emptyList()

    /** Trae la app al frente respetando su modo de ventana actual. */
    fun bringToFront(app: AppInfo): Result<Unit> = Result.success(Unit)
}

interface WorkspaceRepository {
    fun all(): List<Workspace>
    fun save(workspace: Workspace)
    fun delete(id: String)
}

interface SystemUnlocker {
    fun read(flag: SystemFlag): Boolean
    fun write(flag: SystemFlag, enabled: Boolean): Result<Unit>

    /** Valor exacto guardado en el sistema (null = sin definir), para poder deshacer el cambio. */
    fun readRaw(flag: SystemFlag): Result<String?> = Result.success(if (read(flag)) "1" else "0")

    /** Devuelve el ajuste a su valor original (null = sin definir). */
    fun restore(flag: SystemFlag, raw: String?): Result<Unit> = write(flag, raw == "1")
}

/** Copia de los valores originales del sistema, guardada antes del primer cambio. */
interface RollbackStore {
    fun hasSnapshot(): Boolean
    fun save(values: Map<SystemFlag, String?>)
    fun load(): Map<SystemFlag, String?>
    fun clear()
}

interface DeviceInspector {
    fun inspect(): Result<Inspection>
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

    /** Usar root (su) en lugar de la depuración inalámbrica integrada. */
    var useRoot: Boolean
}
