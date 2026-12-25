package com.multiventana.domain.usecase

/** Paquetes usados hace poco, del más reciente al más antiguo y sin repetir. */
object RecentList {
    const val LIMIT = 12

    fun push(current: List<String>, pkg: String): List<String> =
        (listOf(pkg) + current.filter { it != pkg }).take(LIMIT)
}
