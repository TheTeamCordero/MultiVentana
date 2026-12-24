package com.multiventana.di

import android.app.Application
import android.content.Context
import com.multiventana.data.android.AndroidScreenProvider
import com.multiventana.data.android.PackageAppRepository
import com.multiventana.data.android.PrefsWorkspaceRepository
import com.multiventana.data.android.SharedPrefsUserPrefs
import com.multiventana.data.RoutedAccess
import com.multiventana.data.adb.AdbBackend
import com.multiventana.data.android.PrefsFavoritesRepository
import com.multiventana.data.root.RootBackend
import com.multiventana.domain.port.FavoritesRepository
import com.multiventana.data.android.PrefsRollbackStore
import com.multiventana.data.system.AdbWindowController
import com.multiventana.data.system.GuardedShell
import com.multiventana.data.system.ShellDeviceInspector
import com.multiventana.data.system.ShellSystemUnlocker
import com.multiventana.domain.port.DeviceInspector
import com.multiventana.domain.port.DevicePairing
import com.multiventana.domain.layout.LayoutFactory
import com.multiventana.domain.port.AppRepository
import com.multiventana.domain.port.PrivilegedAccess
import com.multiventana.domain.port.RollbackStore
import com.multiventana.domain.port.ShellExecutor
import com.multiventana.domain.port.ScreenProvider
import com.multiventana.domain.port.SystemUnlocker
import com.multiventana.domain.port.UserPrefs
import com.multiventana.domain.port.WindowController
import com.multiventana.domain.port.WorkspaceRepository
import com.multiventana.domain.usecase.ApplyWindowAction
import com.multiventana.domain.usecase.LaunchApp
import com.multiventana.domain.usecase.LaunchLayout
import com.multiventana.domain.usecase.ListRecentApps
import com.multiventana.domain.usecase.ListRunningApps
import com.multiventana.ui.kit.AsyncRunner
import com.multiventana.ui.kit.IconLoader

/** Inyección de dependencias manual: cero librerías, todo perezoso (arranque rápido). */
class AppContainer(private val ctx: Context) {
    private val adb by lazy { AdbBackend(ctx) }
    private val server by lazy { com.multiventana.data.ServerShell(ctx, adb) }
    private val root by lazy { RootBackend() }
    private val backend by lazy { RoutedAccess(server to server, root to root, prefs) }

    // Todo comando de las funciones pasa antes por la lista permitida.
    private val guarded: ShellExecutor by lazy { GuardedShell(backend) }

    val access: PrivilegedAccess get() = backend
    val pairing: DevicePairing get() = adb
    val favorites: FavoritesRepository by lazy { PrefsFavoritesRepository(ctx) }
    val runner by lazy { AsyncRunner() }
    val prefs: UserPrefs by lazy { SharedPrefsUserPrefs(ctx) }
    val workspaces: WorkspaceRepository by lazy { PrefsWorkspaceRepository(ctx) }
    val apps: AppRepository by lazy { PackageAppRepository(ctx.packageManager, ctx.packageName) }
    val screen: ScreenProvider by lazy { AndroidScreenProvider(ctx) }
    val windows: WindowController by lazy { AdbWindowController(guarded) }
    val unlocker: SystemUnlocker by lazy { ShellSystemUnlocker(guarded) }
    val rollback: RollbackStore by lazy { PrefsRollbackStore(ctx) }
    val inspector: DeviceInspector by lazy { ShellDeviceInspector(guarded) }
    val iconLoader by lazy { IconLoader(ctx.packageManager, ctx.resources.displayMetrics.density) }

    /** Concede la superposición a esta app (imprescindible en Android Go). Bloqueante. */
    fun grantOverlay() {
        if (access.state() != com.multiventana.domain.port.AccessState.READY) access.connect().getOrThrow()
        val r = guarded.exec("cmd appops set com.multiventana SYSTEM_ALERT_WINDOW allow")
        check(r.ok) { r.err.ifBlank { r.out } }
    }

    val modes by lazy { com.multiventana.data.system.ModeLauncher(ctx, guarded) }

    private val layouts by lazy { LayoutFactory() }
    val launchLayout by lazy { LaunchLayout(windows, screen, layouts, prefs) }
    val launchApp by lazy { LaunchApp(windows, screen, layouts, prefs) }
    val listRunning by lazy { ListRunningApps(windows) }
    val listRecent by lazy { ListRecentApps(windows) }
    val applyAction by lazy { ApplyWindowAction(windows, screen, layouts, prefs, apps) }
}

class App : Application() {
    val container by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        installCrashLog()
        // TLS 1.3 con Conscrypt: imprescindible para vincular con la depuración inalámbrica.
        runCatching { java.security.Security.insertProviderAt(org.conscrypt.Conscrypt.newProvider(), 1) }
    }

    /** Guarda el motivo de un cierre inesperado para enseñarlo en la pantalla Inicio. */
    private fun installCrashLog() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val trace = java.io.StringWriter()
                error.printStackTrace(java.io.PrintWriter(trace))
                java.io.File(filesDir, CRASH_FILE).writeText("Hilo: ${thread.name}\n$trace")
            }
            previous?.uncaughtException(thread, error)
        }
    }

    companion object {
        const val CRASH_FILE = "last_crash.txt"
    }
}
