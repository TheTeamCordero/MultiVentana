package com.multiventana.data.system

import com.multiventana.domain.model.AppError
import com.multiventana.domain.model.AppInfo
import com.multiventana.domain.model.Bounds
import com.multiventana.domain.model.TaskInfo
import com.multiventana.domain.port.ShellExecutor
import com.multiventana.domain.port.ShellResult
import com.multiventana.domain.port.WindowController

/**
 * Controla las ventanas con los comandos de shell del sistema (`am start --windowingMode`,
 * `am task resize`). Es la misma vía que usan las opciones ocultas de desarrollador.
 */
class AdbWindowController(private val shell: ShellExecutor) : WindowController {

    override fun launchFreeform(app: AppInfo, bounds: Bounds?): Result<Unit> = runCatching {
        val before = listTasks().map { it.id }.toSet()
        shell.exec(start(app.component, MODE_FREEFORM, launcher = true)).orThrow()
        if (bounds != null) {
            // La app ya se abrió: si no se puede ajustar el tamaño (pasa en Go) no es un fallo.
            runCatching { awaitTask(app.packageName, before)?.let { resize(it, bounds) } }
        }
    }

    override fun focusedTask(): TaskInfo? =
        DumpsysParser.parseFocused(shell.exec(FOCUS_CMD).out)

    override fun place(task: TaskInfo, bounds: Bounds): Result<Unit> = runCatching {
        val component = task.component ?: throw AppError.NoFocus
        shell.exec(start(component, MODE_FREEFORM, launcher = false)).orThrow()
        resize(task.id, bounds)
    }

    override fun setFullscreen(task: TaskInfo): Result<Unit> = runCatching {
        val component = task.component ?: throw AppError.NoFocus
        shell.exec(start(component, MODE_FULLSCREEN, launcher = false)).orThrow()
    }

    override fun close(task: TaskInfo): Result<Unit> = runCatching {
        shell.exec("am force-stop ${quote(task.packageName)}").orThrow()
    }

    override fun runningTasks(): List<TaskInfo> = listTasks()

    override fun recentTasks(): List<TaskInfo> = DumpsysParser.parseTasks(shell.exec(RECENTS_CMD).out)

    override fun bringToFront(app: AppInfo): Result<Unit> = runCatching {
        val intent = "-a android.intent.action.MAIN -c android.intent.category.LAUNCHER"
        shell.exec("am start -n ${quote(app.component)} $intent --display 0 -f $FLAGS").orThrow()
    }

    private fun listTasks(): List<TaskInfo> = DumpsysParser.parseTasks(shell.exec(TASKS_CMD).out)

    /** Espera a que la tarea recién lanzada aparezca; si la app ya corría, reutiliza su tarea. */
    private fun awaitTask(pkg: String, before: Set<Int>): Int? {
        repeat(MAX_POLLS) { attempt ->
            val matches = listTasks().filter { it.packageName == pkg }
            val chosen = matches.firstOrNull { it.id !in before }
                ?: if (attempt >= REUSE_AFTER) matches.firstOrNull() else null
            if (chosen != null) return chosen.id
            Thread.sleep(POLL_MS)
        }
        return null
    }

    private fun resize(taskId: Int, b: Bounds) {
        val spaced = shell.exec("am task resize $taskId ${b.left} ${b.top} ${b.right} ${b.bottom}")
        if (spaced.ok) return
        // Algunas versiones esperan "l,t,r,b" en un solo argumento.
        shell.exec("am task resize $taskId ${b.left},${b.top},${b.right},${b.bottom}").orThrow()
    }

    private fun start(component: String, windowingMode: Int, launcher: Boolean): String {
        val intent = if (launcher) "-a android.intent.action.MAIN -c android.intent.category.LAUNCHER " else ""
        return "am start -n ${quote(component)} $intent--windowingMode $windowingMode --display 0 -f $FLAGS"
    }

    private fun ShellResult.orThrow() {
        if (ok) return
        throw if (exitCode == ShellResult.NO_ACCESS) AppError.NoAccess
        else AppError.Shell(err.ifBlank { out }.trim())
    }

    private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    private companion object {
        const val MODE_FULLSCREEN = 1
        const val MODE_FREEFORM = 5

        // NEW_TASK | REORDER_TO_FRONT: reutiliza la tarea si ya existe y la trae al frente.
        const val FLAGS = "0x10020000"
        const val RECENTS_CMD = "dumpsys activity recents | grep -E 'Recent #'"
        const val TASKS_CMD = "dumpsys activity activities | grep -E 'Task\\{'"
        const val FOCUS_CMD = "dumpsys activity activities | grep -E 'ResumedActivity'"
        const val MAX_POLLS = 10
        const val REUSE_AFTER = 3
        const val POLL_MS = 120L
    }
}
