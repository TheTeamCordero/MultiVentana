package com.multiventana.data

import com.multiventana.domain.port.AccessState
import com.multiventana.domain.port.PrivilegedAccess
import com.multiventana.domain.port.ShellExecutor
import com.multiventana.domain.port.ShellResult
import com.multiventana.domain.port.UserPrefs

/** Elige en cada llamada el método de acceso activo (ADB integrado o root). Patrón Proxy + Strategy. */
class RoutedAccess(
    private val adb: Pair<ShellExecutor, PrivilegedAccess>,
    private val root: Pair<ShellExecutor, PrivilegedAccess>,
    private val prefs: UserPrefs,
) : ShellExecutor, PrivilegedAccess {

    private val active get() = if (prefs.useRoot) root else adb

    override fun exec(command: String): ShellResult = active.first.exec(command)
    override fun state(): AccessState = active.second.state()
    override fun connect(): Result<Unit> = active.second.connect()
    override fun lastError(): String? = active.second.lastError()
    override fun connectToPort(port: Int): Result<Unit> = active.second.connectToPort(port)

    override fun observe(onChange: () -> Unit): () -> Unit {
        val a = adb.second.observe(onChange)
        val r = root.second.observe(onChange)
        return { a(); r() }
    }
}
