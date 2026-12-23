package com.multiventana

import com.multiventana.data.adb.PairingCode
import com.multiventana.data.system.DumpsysParser
import com.multiventana.domain.layout.GridLayout
import com.multiventana.domain.layout.LayoutFactory
import com.multiventana.domain.layout.PopupLayout
import com.multiventana.domain.layout.SplitLayout
import com.multiventana.domain.model.AppError
import com.multiventana.domain.model.AppInfo
import com.multiventana.domain.model.Bounds
import com.multiventana.domain.model.LayoutSpec
import com.multiventana.domain.model.LayoutType
import com.multiventana.domain.model.SplitOrientation
import com.multiventana.domain.model.TaskInfo
import com.multiventana.domain.model.WindowAction
import com.multiventana.domain.port.AppRepository
import com.multiventana.domain.port.ScreenProvider
import com.multiventana.domain.port.UserPrefs
import com.multiventana.domain.port.WindowController
import com.multiventana.domain.usecase.ApplyWindowAction
import com.multiventana.domain.usecase.LaunchApp
import com.multiventana.domain.security.CommandPolicy
import com.multiventana.domain.usecase.LaunchLayout
import com.multiventana.domain.usecase.ListRecentApps
import com.multiventana.domain.usecase.ListRunningApps
import com.multiventana.domain.usecase.StripBuilder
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

    // ── Parser de dumpsys ───────────────────────────────────────────────

    @Test fun parsesStandardTaskWithMode() {
        val t = DumpsysParser.parseTasks(
            "  * Task{a1b2c3d #1234 type=standard A=10150:com.example.app U=0 visible=true visibleRequested=true mode=freeform translucent=false sz=1}",
        )
        assertEquals(listOf(TaskInfo(1234, "com.example.app", null, "freeform")), t)
    }

    @Test fun ignoresHomeTasksAndDeduplicates() {
        val dump = """
            * Task{ff00 #5 type=home A=1000:com.miui.home U=0 visible=false mode=fullscreen}
            * Task{ab12 #9 type=standard A=10001:com.a.b U=0 mode=fullscreen}
            * Task{ab12 #9 type=standard A=10001:com.a.b U=0 mode=fullscreen}
        """.trimIndent()
        assertEquals(listOf(9), DumpsysParser.parseTasks(dump).map { it.id })
    }

    @Test fun parsesAndroid10TaskFormat() {
        val t = DumpsysParser.parseTasks("* Task{6a1b #3 A=com.x.y U=0 StackId=2 sz=1}")
        assertEquals(TaskInfo(3, "com.x.y"), t.single())
    }

    @Test fun parsesFocusedActivity() {
        val f = DumpsysParser.parseFocused("  topResumedActivity=ActivityRecord{9f8e7d6 u0 com.example.app/.MainActivity t1234}")
        assertEquals(TaskInfo(1234, "com.example.app", "com.example.app/.MainActivity"), f)
    }

    @Test fun focusedToleratesTrailingFlagsAndSkipsOtherUsers() {
        val dump = """
            mResumedActivity: ActivityRecord{1 u10 com.work.app/.Main t7}
            mResumedActivity: ActivityRecord{2 u0 com.me.app/com.me.app.Inner${'$'}A t8 f}
        """.trimIndent()
        assertEquals("com.me.app/com.me.app.Inner${'$'}A", DumpsysParser.parseFocused(dump)?.component)
    }

    @Test fun focusedIsNullWhenAbsent() = assertNull(DumpsysParser.parseFocused("nada"))

    // ── Diagnóstico del equipo ──────────────────────────────────────────

    @Test fun goEditionWithMultiWindowOffIsBlockedByLowRam() {
        val r = com.multiventana.data.system.DeviceReportParser.parse(
            "model=Infinix X6725\nandroid=15\nlowram=true\n  mSupportsMultiWindow=false\n  mSupportsFreeformWindowManagement=false",
        )
        assertEquals("Infinix X6725", r.model)
        assertEquals(com.multiventana.domain.model.Verdict.BLOCKED_LOW_RAM, r.verdict)
    }

    @Test fun multiWindowOnButFreeformOffNeedsFreeform() {
        val r = com.multiventana.data.system.DeviceReportParser.parse(
            "model=X\nandroid=15\nlowram=\nmSupportsMultiWindow=true\nmSupportsFreeformWindowManagement=false",
        )
        assertEquals(com.multiventana.domain.model.Verdict.NEEDS_FREEFORM, r.verdict)
    }

    @Test fun fullySupportedIsOkAndMissingDataIsUnknown() {
        val ok = com.multiventana.data.system.DeviceReportParser.parse("mSupportsMultiWindow=true\nmSupportsFreeformWindowManagement=true")
        assertEquals(com.multiventana.domain.model.Verdict.OK, ok.verdict)
        assertEquals(com.multiventana.domain.model.Verdict.UNKNOWN, com.multiventana.data.system.DeviceReportParser.parse("").verdict)
    }

    // ── Casos de uso con dobles de prueba ───────────────────────────────

    private class FakeWindows(var focus: TaskInfo? = null) : WindowController {
        val log = mutableListOf<String>()
        override fun launchFreeform(app: AppInfo, bounds: Bounds?) = Result.success(Unit).also { log += "launch ${app.packageName} $bounds" }
        override fun focusedTask() = focus
        override fun place(task: TaskInfo, bounds: Bounds) = Result.success(Unit).also { log += "place ${task.id} $bounds" }
        override fun setFullscreen(task: TaskInfo) = Result.success(Unit).also { log += "full ${task.id}" }
        override fun close(task: TaskInfo) = Result.success(Unit).also { log += "close ${task.id}" }
    }

    private val fakeScreen = object : ScreenProvider {
        override fun usableBounds() = screen
        override val density = 1f
    }
    private val fakePrefs = object : UserPrefs {
        override var popupScale = 0.5f
        override var gapDp = 10
        override var useRoot = false
    }
    private val fakeApps = object : AppRepository {
        override fun launchableApps() = emptyList<AppInfo>()
        override fun protectedPackages() = setOf("com.home")
    }

    @Test fun launchLayoutOpensEachAppInItsCell() {
        val w = FakeWindows()
        val apps = listOf(AppInfo("A", "a", "a/.M"), AppInfo("B", "b", "b/.M"))
        LaunchLayout(w, fakeScreen, LayoutFactory(), fakePrefs)(LayoutSpec(LayoutType.SPLIT), apps).getOrThrow()
        assertEquals(2, w.log.size)
        assertEquals("launch a Bounds(left=0, top=0, right=1010, bottom=1000)", w.log[0])
        assertEquals("launch b Bounds(left=0, top=1010, right=1010, bottom=2010)", w.log[1])
    }

    @Test fun actionSplitBottomUsesLowerHalf() {
        val w = FakeWindows(TaskInfo(7, "com.app", "com.app/.M"))
        ApplyWindowAction(w, fakeScreen, LayoutFactory(), fakePrefs, fakeApps)(WindowAction.SPLIT_BOTTOM).getOrThrow()
        assertEquals("place 7 Bounds(left=0, top=1005, right=1010, bottom=2010)", w.log.single())
    }

    @Test fun actionRefusesProtectedAndMissingFocus() {
        val protectedResult = ApplyWindowAction(FakeWindows(TaskInfo(1, "com.home", "com.home/.L")), fakeScreen, LayoutFactory(), fakePrefs, fakeApps)(WindowAction.CLOSE)
        assertTrue(protectedResult.exceptionOrNull() is AppError.Protected)
        val noFocus = ApplyWindowAction(FakeWindows(null), fakeScreen, LayoutFactory(), fakePrefs, fakeApps)(WindowAction.CLOSE)
        assertTrue(noFocus.exceptionOrNull() is AppError.NoFocus)
    }
}

class SelfSignedCertTest {
    @Test fun certificateParsesAndVerifiesAgainstItsOwnKey() {
        val gen = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val pair = gen.generateKeyPair()
        val cert = com.multiventana.data.adb.SelfSignedCert.create(pair, "MultiVentana") as java.security.cert.X509Certificate
        cert.verify(pair.public) // lanza excepción si la firma no es válida
        cert.checkValidity()
        assertEquals("CN=MultiVentana", cert.subjectX500Principal.name)
        assertEquals(pair.public, cert.publicKey)
    }

    @Test fun oidEncodingMatchesKnownBytes() {
        // 1.2.840.113549.1.1.11 = 2A 86 48 86 F7 0D 01 01 0B
        val expected = byteArrayOf(0x06, 0x09, 0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)
        assertTrue(expected.contentEquals(com.multiventana.data.adb.Der.oid("1.2.840.113549.1.1.11")))
    }
}

class LaunchAppTest {
    private val area = Bounds(0, 0, 1000, 2000)

    @Test fun eachAppCascadesAndWrapsAroundAfterFour() {
        val opened = mutableListOf<Bounds?>()
        val windows = object : WindowController {
            override fun launchFreeform(app: AppInfo, bounds: Bounds?) = Result.success(Unit).also { opened += bounds }
            override fun focusedTask() = null
            override fun place(task: TaskInfo, bounds: Bounds) = Result.success(Unit)
            override fun setFullscreen(task: TaskInfo) = Result.success(Unit)
            override fun close(task: TaskInfo) = Result.success(Unit)
        }
        val screen = object : ScreenProvider {
            override fun usableBounds() = area
            override val density = 1f
        }
        val prefs = object : UserPrefs {
            override var popupScale = 0.6f
            override var gapDp = 10
            override var useRoot = false
        }
        val launch = LaunchApp(windows, screen, LayoutFactory(), prefs)
        repeat(5) { launch(AppInfo("A", "a", "a/.M")).getOrThrow() }
        assertEquals(5, opened.size)
        assertTrue(opened[1]!!.left > opened[0]!!.left) // se desplaza
        assertEquals(opened[0], opened[4]) // a la quinta vuelve a la primera posición
    }
}

class PairingCodeTest {
    @Test fun plainCode() = assertEquals("123456" to null, PairingCode.parse(" 123456 "))

    @Test fun codeWithPortAfterSpaceOrColon() {
        assertEquals("123456" to 40001, PairingCode.parse("123456 40001"))
        assertEquals("123456" to 40001, PairingCode.parse("123456:40001"))
    }

    @Test fun unknownTextIsPassedThroughWithoutPort() = assertEquals("abc" to null, PairingCode.parse("abc"))
}

class ListRunningAppsTest {
    private fun app(p: String) = AppInfo(p, p, "$p/.Main")

    @Test fun keepsOrderAndSkipsHiddenUnknownAndDuplicates() {
        val windows = object : WindowController {
            override fun launchFreeform(app: AppInfo, bounds: Bounds?) = Result.success(Unit)
            override fun focusedTask(): TaskInfo? = null
            override fun place(task: TaskInfo, bounds: Bounds) = Result.success(Unit)
            override fun setFullscreen(task: TaskInfo) = Result.success(Unit)
            override fun close(task: TaskInfo) = Result.success(Unit)
            override fun runningTasks() = listOf(
                TaskInfo(1, "a"), TaskInfo(2, "home"), TaskInfo(3, "unknown"), TaskInfo(4, "a"), TaskInfo(5, "b"),
            )
        }
        val known = listOf(app("a"), app("b"), app("home")).associateBy { it.packageName }
        val result = ListRunningApps(windows)(known, setOf("home"), 5)
        assertEquals(listOf("a", "b"), result.map { it.packageName })
    }

    @Test fun respectsLimit() {
        val windows = object : WindowController {
            override fun launchFreeform(app: AppInfo, bounds: Bounds?) = Result.success(Unit)
            override fun focusedTask(): TaskInfo? = null
            override fun place(task: TaskInfo, bounds: Bounds) = Result.success(Unit)
            override fun setFullscreen(task: TaskInfo) = Result.success(Unit)
            override fun close(task: TaskInfo) = Result.success(Unit)
            override fun runningTasks() = listOf(TaskInfo(1, "a"), TaskInfo(2, "b"), TaskInfo(3, "c"))
        }
        val known = listOf(app("a"), app("b"), app("c")).associateBy { it.packageName }
        assertEquals(2, ListRunningApps(windows)(known, emptySet(), 2).size)
    }
}

class CommandPolicyTest {
    @Test fun allowsReadAndApprovedCommands() {
        listOf(
            "am start -n 'a.b/.C' -a android.intent.action.MAIN -c android.intent.category.LAUNCHER --windowingMode 5 --display 0 -f 0x10020000",
            "am task resize 12 10 20 300 400",
            "dumpsys activity activities | grep -E 'Task\\{'",
            "settings get global enable_freeform_support",
            "settings put global enable_freeform_support 1",
            "settings delete global force_resizable_activities",
            "am force-stop 'com.example.app'",
            "echo model=\$(getprop ro.product.model); pm list features | grep -E 'freeform'",
        ).forEach { assertTrue(it, CommandPolicy.isAllowed(it)) }
    }

    @Test fun blocksDestructiveOrUnknownCommands() {
        listOf(
            "rm -rf /sdcard",
            "reboot bootloader",
            "echo hi; rm -r /data",
            "pm uninstall com.x",
            "pm disable-user com.android.systemui",
            "settings put global adb_enabled 0",
            "settings put global enable_freeform_support 1; reboot",
            "setprop ro.x 1",
            "su -c id",
            "wipe data",
            "cat /etc/passwd",
            "am force-stop 'x; reboot'",
        ).forEach { assertFalse(it, CommandPolicy.isAllowed(it)) }
    }
}

class StripBuilderTest {
    private fun app(p: String) = AppInfo(p, p, "$p/.Main")
    private fun apps(vararg names: String) = names.map { app(it) }

    @Test fun withoutFavoritesAllSixSlotsAreRecents() {
        val c = StripBuilder.build(emptyList(), apps("a", "b", "c", "d", "e", "f", "g"))
        assertEquals(listOf("a", "b", "c", "d", "e", "f"), c.recents.map { it.packageName })
        assertEquals(0, c.favorites.size)
    }

    @Test fun threeFavoritesAndThreeRecents() {
        val c = StripBuilder.build(apps("x", "y", "z", "w"), apps("a", "b", "c", "d", "e"))
        assertEquals(listOf("x", "y", "z"), c.favorites.map { it.packageName })
        assertEquals(listOf("a", "b", "c"), c.recents.map { it.packageName })
    }

    @Test fun oneFavoriteLeavesFiveRecentsWithoutDuplicates() {
        val c = StripBuilder.build(apps("a"), apps("a", "b", "c", "d", "e", "f", "g"))
        assertEquals(listOf("b", "c", "d", "e", "f"), c.recents.map { it.packageName })
    }
}

class ListRecentAppsTest {
    private fun app(p: String) = AppInfo(p, p, "$p/.Main")

    @Test fun runningFirstThenRecentsWithoutDuplicatesOrHidden() {
        val windows = object : WindowController {
            override fun launchFreeform(app: AppInfo, bounds: Bounds?) = Result.success(Unit)
            override fun focusedTask(): TaskInfo? = null
            override fun place(task: TaskInfo, bounds: Bounds) = Result.success(Unit)
            override fun setFullscreen(task: TaskInfo) = Result.success(Unit)
            override fun close(task: TaskInfo) = Result.success(Unit)
            override fun runningTasks() = listOf(TaskInfo(1, "b"), TaskInfo(2, "home"))
            override fun recentTasks() = listOf(TaskInfo(3, "a"), TaskInfo(4, "b"), TaskInfo(5, "unknown"))
        }
        val known = listOf(app("a"), app("b"), app("home")).associateBy { it.packageName }
        val result = ListRecentApps(windows)(known, setOf("home"), 6)
        assertEquals(listOf("b", "a"), result.apps.map { it.packageName })
        assertEquals(setOf("b", "home"), result.running)
    }
}
