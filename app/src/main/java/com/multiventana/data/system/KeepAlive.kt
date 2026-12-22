package com.multiventana.data.system

import com.multiventana.domain.port.ShellExecutor

/**
 * Pide al sistema (con permisos de shell) que no suspenda ni cierre esta app en segundo plano.
 * Complementa el permiso normal de "sin restricciones de batería". Solo toca ESTA app y es reversible
 * ([release]). Si algún comando no existe en el teléfono se ignora: nunca falla la app por esto.
 */
class KeepAlive(private val shell: ShellExecutor, private val pkg: String) {

    /** Devuelve cuántos de los ajustes se aplicaron. */
    fun apply(): Int = COMMANDS.count { shell.exec(it(pkg)).ok }

    fun release(): Int = UNDO.count { shell.exec(it(pkg)).ok }

    private companion object {
        val COMMANDS = listOf<(String) -> String>(
            { "dumpsys deviceidle whitelist +$it" },
            { "cmd appops set $it RUN_IN_BACKGROUND allow" },
            { "cmd appops set $it RUN_ANY_IN_BACKGROUND allow" },
            { "cmd appops set $it SYSTEM_ALERT_WINDOW allow" },
        )
        val UNDO = listOf<(String) -> String>(
            { "dumpsys deviceidle whitelist -$it" },
            { "cmd appops set $it RUN_IN_BACKGROUND default" },
            { "cmd appops set $it RUN_ANY_IN_BACKGROUND default" },
        )
    }
}
