package com.multiventana.data.system

import com.multiventana.domain.port.ShellExecutor
import com.multiventana.domain.port.ShellResult
import com.multiventana.domain.security.CommandPolicy

/** Envuelve el shell: solo deja pasar comandos de la lista permitida. */
class GuardedShell(private val delegate: ShellExecutor) : ShellExecutor {
    override fun exec(command: String): ShellResult =
        if (CommandPolicy.isAllowed(command)) {
            delegate.exec(command)
        } else {
            ShellResult(BLOCKED, "", "Comando bloqueado por seguridad")
        }

    companion object {
        const val BLOCKED = -3
    }
}
