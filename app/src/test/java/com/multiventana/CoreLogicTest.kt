package com.multiventana

import com.multiventana.domain.layout.GridLayout
import com.multiventana.domain.layout.LayoutFactory
import com.multiventana.domain.layout.PopupLayout
import com.multiventana.domain.layout.SplitLayout
import com.multiventana.domain.model.AppInfo
import com.multiventana.domain.model.Bounds
import com.multiventana.domain.model.LayoutSpec
import com.multiventana.domain.model.LayoutType
import com.multiventana.domain.model.SplitOrientation
import com.multiventana.domain.port.ScreenProvider
import com.multiventana.domain.port.UserPrefs
import com.multiventana.domain.port.WindowController
import com.multiventana.domain.usecase.LaunchApp
import com.multiventana.domain.usecase.LaunchLayout
import com.multiventana.domain.usecase.RecentList
import com.multiventana.domain.usecase.StripBuilder
import com.multiventana.domain.usecase.WindowAction
import com.multiventana.domain.usecase.WindowCheck
import com.multiventana.domain.usecase.WindowResize
import com.multiventana.domain.usecase.WindowResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreLogicTest {
    private val screen = Bounds(0, 0, 1010, 2010)

    // ── Layouts ─────────────────────────────────────────────────────────

    @Test fun splitStackedHalfWithGap() {
        val r = SplitLayout(SplitOrientation.STACKED, 0.5f, 10).arrange(Bounds(0, 0, 1000, 2010), 2)
        assertEquals(Bounds(0, 0, 1000, 1000), r[0])
        assertEquals(Bounds(0, 1010, 1000, 2010), r[1])
    }

    @Test fun splitSideBySideSixtyForty() {
        val r = SplitLayout(SplitOrientation.SIDE_BY_SIDE, 0.6f, 0).arrange(Bounds(0, 0, 1000, 500), 2)
        assertEquals(Bounds(0, 0, 600, 500), r[0])
        assertEquals(Bounds(600, 0, 1000, 500), r[1])
    }

    @Test fun splitWithOneAppFillsArea() {
        assertEquals(listOf(screen), SplitLayout(SplitOrientation.STACKED, 0.5f, 10).arrange(screen, 1))
    }

    @Test fun gridFourIsTwoByTwo() {
        val r = GridLayout(10).arrange(screen, 4)
        assertEquals(Bounds(0, 0, 500, 1000), r[0])
        assertEquals(Bounds(510, 0, 1010, 1000), r[1])
        assertEquals(Bounds(0, 1010, 500, 2010), r[2])
        assertEquals(Bounds(510, 1010, 1010, 2010), r[3])
    }

    @Test fun gridThreeLastSpansFullWidth() {
        val r = GridLayout(10).arrange(screen, 3)
        assertEquals(Bounds(0, 1010, 1010, 2010), r[2])
    }

    @Test fun popupsStayInsideAreaAndCascade() {
        val r = PopupLayout(0.6f, 48).arrange(screen, 4)
        assertEquals(4, r.size)
        r.forEach {
            assertTrue(it.left >= screen.left && it.top >= screen.top && it.right <= screen.right && it.bottom <= screen.bottom)
            assertEquals(r[0].width, it.width)
        }
        assertTrue(r[1].left > r[0].left && r[1].top > r[0].top)
    }

    @Test fun noCellsOverlapInSplitAndGrid() {
        listOf(
            SplitLayout(SplitOrientation.STACKED, 0.7f, 12).arrange(screen, 2),
            GridLayout(12).arrange(screen, 4),
            GridLayout(12).arrange(screen, 3),
        ).forEach { cells ->
            for (i in cells.indices) for (j in i + 1 until cells.size) {
                val a = cells[i]; val b = cells[j]
                val overlap = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom
                assertTrue("celdas $i y $j se solapan", !overlap)
            }
        }
    }

    // ── Casos de uso con dobles de prueba ───────────────────────────────

    private class FakeWindows : WindowController {
        val log = mutableListOf<String>()
        override fun launchFreeform(app: AppInfo, bounds: Bounds?) = Result.success(Unit).also { log += "launch ${app.packageName} $bounds" }
    }

    private val fakeScreen = object : ScreenProvider {
        override fun usableBounds() = screen
        override val density = 1f
    }
    private val fakePrefs = object : UserPrefs {
        override var popupScale = 0.5f
        override var gapDp = 10
        override var showBubble = true
    }
    @Test fun launchLayoutOpensEachAppInItsCell() {
        val w = FakeWindows()
        val apps = listOf(AppInfo("A", "a", "a/.M"), AppInfo("B", "b", "b/.M"))
        LaunchLayout(w, fakeScreen, LayoutFactory(), fakePrefs)(LayoutSpec(LayoutType.SPLIT), apps).getOrThrow()
        assertEquals(2, w.log.size)
        assertEquals("launch a Bounds(left=0, top=0, right=1010, bottom=1000)", w.log[0])
        assertEquals("launch b Bounds(left=0, top=1010, right=1010, bottom=2010)", w.log[1])
    }

}

class LaunchAppTest {
    private val area = Bounds(0, 0, 1000, 2000)

    @Test fun eachAppCascadesAndWrapsAroundAfterFour() {
        val opened = mutableListOf<Bounds?>()
        val windows = object : WindowController {
            override fun launchFreeform(app: AppInfo, bounds: Bounds?) = Result.success(Unit).also { opened += bounds }
        }
        val screen = object : ScreenProvider {
            override fun usableBounds() = area
            override val density = 1f
        }
        val prefs = object : UserPrefs {
            override var popupScale = 0.6f
            override var gapDp = 10
            override var showBubble = true
        }
        val launch = LaunchApp(windows, screen, LayoutFactory(), prefs)
        repeat(5) { launch(AppInfo("A", "a", "a/.M")).getOrThrow() }
        assertEquals(5, opened.size)
        assertTrue(opened[1]!!.left > opened[0]!!.left) // se desplaza
        assertEquals(opened[0], opened[4]) // a la quinta vuelve a la primera posición
    }
}

class StripBuilderTest {
    private fun app(p: String) = AppInfo(p, p, "$p/.Main")
    private fun apps(vararg names: String) = names.map { app(it) }

    @Test fun withoutFavoritesAllSixSlotsAreRecents() {
        val c = StripBuilder.build(emptyList(), apps("a", "b", "c", "d", "e", "f", "g"))
        assertEquals(listOf("a", "b", "c"), c.recents.map { it.packageName })
        assertEquals(0, c.favorites.size)
    }

    @Test fun threeFavoritesAndThreeRecents() {
        val c = StripBuilder.build(apps("x", "y", "z", "w"), apps("a", "b", "c", "d", "e"))
        assertEquals(listOf("x", "y", "z", "w"), c.favorites.map { it.packageName })
        assertEquals(listOf("a", "b", "c"), c.recents.map { it.packageName })
    }

    @Test fun oneFavoriteLeavesFiveRecentsWithoutDuplicates() {
        val c = StripBuilder.build(apps("a"), apps("a", "b", "c", "d", "e", "f", "g"))
        assertEquals(listOf("b", "c", "d"), c.recents.map { it.packageName })
    }
}

class RecentListTest {
    @Test fun newestFirstWithoutDuplicates() =
        assertEquals(listOf("b", "a", "c"), RecentList.push(listOf("a", "b", "c"), "b"))

    @Test fun respectsLimit() =
        assertEquals(RecentList.LIMIT, (1..40).fold(emptyList<String>()) { l, i -> RecentList.push(l, "p$i") }.size)
}

class WindowCheckTest {
    private val screen = Bounds(0, 0, 1000, 2000)

    @Test fun smallWindowIsFloating() =
        assertEquals(WindowResult.FLOATING, WindowCheck.evaluate(Bounds(150, 300, 850, 1500), screen))

    @Test fun fullScreenAndSplitHalfAreNot() {
        assertEquals(WindowResult.NOT_FLOATING, WindowCheck.evaluate(screen, screen))
        assertEquals(WindowResult.NOT_FLOATING, WindowCheck.evaluate(Bounds(0, 0, 1000, 990), screen))
    }

    @Test fun missingWindow() = assertEquals(WindowResult.NOT_FOUND, WindowCheck.evaluate(null, screen))
}

class WindowActionTest {
    private val area = Bounds(0, 100, 1000, 2100)

    @Test fun topAndBottomSplitTheAreaWithoutOverlap() {
        val top = WindowAction.TOP.bounds(area, 0.6f, 10)!!
        val bottom = WindowAction.BOTTOM.bounds(area, 0.6f, 10)!!
        assertEquals(area.top, top.top)
        assertEquals(area.bottom, bottom.bottom)
        assertEquals(10, bottom.top - top.bottom)
    }

    @Test fun fullscreenAndResizeHaveNoFixedBounds() {
        assertNull(WindowAction.FULLSCREEN.bounds(area, 0.6f, 10))
        assertNull(WindowAction.BIGGER.bounds(area, 0.6f, 10))
    }
}

class WindowResizeTest {
    private val area = Bounds(0, 74, 720, 1572)
    private val window = Bounds(209, 431, 655, 1359)

    @Test fun growAndShrinkStayInside() {
        val big = WindowResize.scale(window, area, WindowResize.GROW)
        assertEquals(true, big.width > window.width && big.right <= area.right && big.top >= area.top)
        val small = WindowResize.scale(window, area, WindowResize.SHRINK)
        assertEquals(true, small.width < window.width && small.height < window.height)
    }

    @Test fun cornerDragKeepsTopLeftAndLimits() {
        val grown = WindowResize.fromCorner(window, area, 5000, 5000)
        assertEquals(Bounds(window.left, window.top, area.right, area.bottom), grown)
        val tiny = WindowResize.fromCorner(window, area, -5000, -5000)
        assertEquals(true, tiny.left == window.left && tiny.width == (area.width * 0.4f).toInt())
    }

    @Test fun samePositionIsDetected() {
        assertEquals(true, WindowResize.same(window, window.copy(left = window.left + 3)))
        assertEquals(false, WindowResize.same(window, WindowResize.scale(window, area, WindowResize.GROW)))
    }
}
