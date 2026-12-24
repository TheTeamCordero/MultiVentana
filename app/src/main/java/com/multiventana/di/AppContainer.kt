package com.multiventana.di

import android.app.Application
import android.content.Context
import com.multiventana.data.android.AndroidScreenProvider
import com.multiventana.data.android.PackageAppRepository
import com.multiventana.data.android.PrefsFavoritesRepository
import com.multiventana.data.android.PrefsWorkspaceRepository
import com.multiventana.data.android.SharedPrefsUserPrefs
import com.multiventana.data.system.IntentWindowController
import com.multiventana.domain.layout.LayoutFactory
import com.multiventana.domain.port.AppRepository
import com.multiventana.domain.port.FavoritesRepository
import com.multiventana.domain.port.ScreenProvider
import com.multiventana.domain.port.UserPrefs
import com.multiventana.domain.port.WindowController
import com.multiventana.domain.port.WorkspaceRepository
import com.multiventana.domain.usecase.LaunchApp
import com.multiventana.domain.usecase.LaunchLayout
import com.multiventana.service.FloatingToolbarService
import com.multiventana.ui.kit.AsyncRunner
import com.multiventana.ui.kit.IconLoader

/** Inyección de dependencias manual: cero librerías, todo perezoso (arranque rápido). */
class AppContainer(private val ctx: Context) {
    val favorites: FavoritesRepository by lazy { PrefsFavoritesRepository(ctx) }
    val runner by lazy { AsyncRunner() }
    val prefs: UserPrefs by lazy { SharedPrefsUserPrefs(ctx) }
    val workspaces: WorkspaceRepository by lazy { PrefsWorkspaceRepository(ctx) }
    val apps: AppRepository by lazy { PackageAppRepository(ctx.packageManager, ctx.packageName) }
    val screen: ScreenProvider by lazy { AndroidScreenProvider(ctx) }
    val windows: WindowController by lazy { IntentWindowController { FloatingToolbarService.instance ?: ctx } }
    val iconLoader by lazy { IconLoader(ctx.packageManager, ctx.resources.displayMetrics.density) }

    private val layouts by lazy { LayoutFactory() }
    val launchLayout by lazy { LaunchLayout(windows, screen, layouts, prefs) { Thread.sleep(BETWEEN_WINDOWS_MS) } }
    val launchApp by lazy { LaunchApp(windows, screen, layouts, prefs) }

    private companion object {
        const val BETWEEN_WINDOWS_MS = 700L
    }
}

class App : Application() {
    val container by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        installCrashLog()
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
