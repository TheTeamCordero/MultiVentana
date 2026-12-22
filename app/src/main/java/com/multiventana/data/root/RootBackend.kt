package com.multiventana.data.root

import com.multiventana.domain.port.AccessState
import com.multiventana.domain.port.PrivilegedAccess
import com.multiventana.domain.port.ShellExecutor
import com.multiventana.domain.port.ShellResult
import java.util.concurrent.CopyOnWriteArrayList

/** Acceso por root (su). Solo se prueba cuando el usuario lo pide, para no provocar avisos de root al azar. */
class RootBackend : ShellExecutor, PrivilegedAccess {
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    @Volatile
    private var granted = false

    override fun state(): AccessState = if (granted) AccessState.READY else AccessState.NEEDS_PERMISSION

    override fun connect(): Result<Unit> = runCatching {
        val r = run("id")
        granted = r.ok && r.out.contains("uid=0")
        listeners.forEach { it() }
        if (!granted) throw IllegalStateException("root_denied")
    }

    override fun observe(onChange: () -> Unit): () -> Unit {
        listeners += onChange
        return { listeners -= onChange }
    }

    override fun exec(command: String): ShellResult = if (granted) run(command) else ShellResult.noAccess()

    private fun run(command: String): ShellResult = try {
        val p = Runtime.getRuntime().exec(arrayOf("su", "-c", command))
        val err = StringBuilder()
        val t = Thread { runCatching { p.errorStream.bufferedReader().use { err.append(it.readText()) } } }.apply { start() }
        val out = p.inputStream.bufferedReader().use { it.readText() }
        val code = p.waitFor()
        t.join(ERR_JOIN_MS)
        ShellResult(code, out, err.toString())
    } catch (e: Throwable) {
        ShellResult(-1, "", e.message ?: "error")
    }

    private companion object {
        const val ERR_JOIN_MS = 500L
    }
}
