package com.multiventana.data.system

import com.multiventana.domain.model.TaskInfo

/**
 * Interpreta la salida de `dumpsys activity activities`. Es lógica pura (sin Android)
 * y tolera los formatos de Android 10 a 15.
 */
object DumpsysParser {
    private val TASK = Regex("""Task\{[0-9a-fA-F]+ #(\d+)([^}]*)\}""")
    private val PACKAGE = Regex("""A=(?:\d+:)?([\w.]+)""")
    private val TYPE = Regex("""type=(\w+)""")
    private val MODE = Regex("""mode=([\w-]+)""")
    private val FOCUSED = Regex("""ActivityRecord\{[0-9a-fA-F]+ u(\d+) ([\w.$]+)/([\w.$]+) t(\d+)(?: \S+)*\}""")

    fun parseTasks(dump: String): List<TaskInfo> =
        TASK.findAll(dump).mapNotNull { match ->
            val attrs = match.groupValues[2]
            val pkg = PACKAGE.find(attrs)?.groupValues?.get(1) ?: return@mapNotNull null
            val type = TYPE.find(attrs)?.groupValues?.get(1)
            if (type != null && type != "standard") return@mapNotNull null
            TaskInfo(
                id = match.groupValues[1].toInt(),
                packageName = pkg,
                mode = MODE.find(attrs)?.groupValues?.get(1),
            )
        }.distinctBy { it.id }.toList()

    /** Tarea de la actividad en primer plano del usuario principal (u0). */
    fun parseFocused(dump: String): TaskInfo? {
        val m = FOCUSED.findAll(dump).firstOrNull { it.groupValues[1] == "0" } ?: return null
        val pkg = m.groupValues[2]
        return TaskInfo(
            id = m.groupValues[4].toInt(),
            packageName = pkg,
            component = "$pkg/${m.groupValues[3]}",
        )
    }
}
