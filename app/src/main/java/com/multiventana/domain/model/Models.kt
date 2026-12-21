package com.multiventana.domain.model

/** Rectángulo en píxeles de pantalla. Sin dependencias de Android para poder testearlo en JVM. */
data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

data class AppInfo(val label: String, val packageName: String, val component: String)

/** Tarea (task) de Android en ejecución. [component] solo se conoce para la tarea enfocada. */
data class TaskInfo(
    val id: Int,
    val packageName: String,
    val component: String? = null,
    val mode: String? = null,
)

enum class LayoutType { POPUP, SPLIT, GRID }

enum class SplitOrientation { STACKED, SIDE_BY_SIDE }

/** Descripción declarativa de cómo repartir las ventanas. */
data class LayoutSpec(
    val type: LayoutType,
    val orientation: SplitOrientation = SplitOrientation.STACKED,
    val ratio: Float = 0.5f,
    val popupScale: Float = 0.62f,
)

/** Resultado de calcular un layout: el área útil y la celda de cada ventana. */
data class Arrangement(val area: Bounds, val cells: List<Bounds>)

data class Workspace(
    val id: String,
    val name: String,
    val spec: LayoutSpec,
    val apps: List<AppInfo>,
)

/** Acciones de la barra flotante, equivalentes a las del vídeo de ejemplo. */
enum class WindowAction { FULLSCREEN, SPLIT_TOP, SPLIT_BOTTOM, SPLIT_LEFT, SPLIT_RIGHT, POPUP, CLOSE }

/** Opciones ocultas del sistema que se pueden activar (Settings.Global). */
enum class SystemFlag(val key: String) {
    FREEFORM("enable_freeform_support"),
    FORCE_RESIZABLE("force_resizable_activities"),
    NON_RESIZABLE_MULTI("enable_non_resizable_multi_window"),
    LEGACY_FREEFORM("freeform_window_management"),
}

/** Resultado del análisis: veredicto + texto completo para compartir. */
data class Inspection(val report: DeviceReport, val raw: String)

enum class Verdict { OK, NEEDS_FREEFORM, BLOCKED_LOW_RAM, BLOCKED_NO_MULTIWINDOW, UNKNOWN }

/** Lo que el sistema declara sobre multiventana en este equipo. */
data class DeviceReport(
    val model: String,
    val android: String,
    val lowRam: Boolean,
    val multiWindow: Boolean?,
    val freeform: Boolean?,
) {
    val verdict: Verdict
        get() = when {
            multiWindow == false -> if (lowRam) Verdict.BLOCKED_LOW_RAM else Verdict.BLOCKED_NO_MULTIWINDOW
            multiWindow == null && lowRam -> Verdict.BLOCKED_LOW_RAM
            multiWindow == true && freeform == false -> Verdict.NEEDS_FREEFORM
            multiWindow == true -> Verdict.OK
            else -> Verdict.UNKNOWN
        }
}

sealed class AppError : Exception() {
    object NoAccess : AppError()
    object NoFocus : AppError()
    object Protected : AppError()
    class Shell(val detail: String) : AppError()
}
