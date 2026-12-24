package com.multiventana.domain.model

/** Rectángulo en píxeles de pantalla. Sin dependencias de Android para poder testearlo en JVM. */
data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

data class AppInfo(val label: String, val packageName: String, val component: String)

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

sealed class AppError : Exception() {
    object NoAccess : AppError()
    object NoFocus : AppError()
    object AlreadyThere : AppError()
    object SplitRefused : AppError()
}
