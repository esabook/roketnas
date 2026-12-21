package dev.roketnas.benchmark

import android.content.Intent
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.util.regex.Pattern
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val PKG = "dev.roketnas"
private const val WAIT = 5_000L
private const val INFO = "Penjelasan kotak ini"

/**
 * What the UI costs, on the app's benchmark build. Frame timings (frameDurationCpuMs: the
 * app's work per frame; frameOverrunMs: how late a frame was, > 0 is jank) and cold startup.
 * Each test starts the app anew, with the VPN on as it is used (tools/uitest.py): the home
 * screen's priority box, its wave and its (i) show only then.
 */
@RunWith(AndroidJUnit4::class)
class UiBenchmarks {
    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun startup() = rule.measureRepeated(
        packageName = PKG, metrics = listOf(StartupTimingMetric()), iterations = 8,
        compilationMode = CompilationMode.DEFAULT, startupMode = StartupMode.COLD,
        setupBlock = { pressHome() },
    ) { startActivityAndWait() }

    /** The home screen doing nothing: the dial and the priority box's wave draw every frame. */
    @Test
    fun homeIdle() = frames(setup = { find(By.desc(INFO)) }) { Thread.sleep(3_000) }

    @Test
    fun settingsScroll() = frames(setup = { openSettings() }) { flingAll() }

    @Test
    fun appsScroll() = frames(setup = {
        openSettings()
        // Compose merges a row's texts ("Prioritas aplikasi, 3, 6") for accessibility.
        find(By.textStartsWith("Prioritas aplikasi")).click()
        // The list loads off the main thread; its group headers end in a count: "Aplikasi (70)",
        // or "Utama · Pengguna (3)" when grouped by user/system apps (saved in the app's view prefs).
        find(By.text(Pattern.compile(".*\\(\\d+\\)")))

        device.waitForIdle()
    }) { flingAll() }

    /** The priority box's (i): the sheet rises and closes three times. */
    @Test
    fun sheetOpenClose() = frames(setup = { find(By.desc(INFO)) }) {
        repeat(3) {
            find(By.desc(INFO)).click()
            find(By.desc("Tutup"))
            // The sheet rises (300 ms) by moving its layer: the button's place is known once it is up.
            Thread.sleep(450)
            find(By.desc("Tutup")).click()
            device.wait(Until.gone(By.desc("Tutup")), WAIT)
        }
    }

    /** Waits for it (the VPN may still be starting): a missing one fails, not a silent skip. */
    private fun MacrobenchmarkScope.find(by: BySelector, ms: Long = 15_000): UiObject2 =
        device.wait(Until.findObject(by), ms) ?: run {
            // What was on screen instead (shell writes /data/local/tmp; tools/uitest.py pulls it).
            val name = "roketnas-missing-${System.currentTimeMillis()}.png"
            device.executeShellCommand("screencap -p /data/local/tmp/$name")
            error("not on screen: $by (layar: $name)")
        }

    /**
     * The benchmark kills the app between tests, and the VPN with it; the watchdog brings it back
     * when the app opens, but not always in time. START as adb would (shell holds DUMP).
     */
    private fun MacrobenchmarkScope.vpnOn() {
        if (device.wait(Until.hasObject(By.desc(INFO)), 3_000)) return
        device.executeShellCommand("am broadcast --include-stopped-packages -a $PKG.START -n $PKG/.PolicyReceiver")
    }

    private fun frames(setup: MacrobenchmarkScope.() -> Unit, measure: MacrobenchmarkScope.() -> Unit) =
        rule.measureRepeated(
            packageName = PKG, metrics = listOf(FrameTimingMetric()), iterations = 5,
            compilationMode = CompilationMode.DEFAULT, startupMode = StartupMode.WARM,
            setupBlock = {
                pressHome()
                // A new task: otherwise the page the phone was left on comes back (saved state).
                startActivityAndWait { it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK) }
                vpnOn()
                setup()
            },
        ) { measure() }

    private fun MacrobenchmarkScope.openSettings() {
        find(By.desc("Pengaturan")).click()
        device.wait(Until.hasObject(By.text("Hemat data")), WAIT)
        device.waitForIdle()
    }

    private fun MacrobenchmarkScope.flingAll() {
        val list = find(By.scrollable(true))
        list.setGestureMargin(device.displayWidth / 5)
        repeat(2) { list.fling(Direction.DOWN) }
        repeat(2) { list.fling(Direction.UP) }
        device.waitForIdle()
    }
}
