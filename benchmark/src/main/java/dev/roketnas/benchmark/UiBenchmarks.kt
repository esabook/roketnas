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

    /**
     * Back to the home screen from Pengaturan, then a while on it: the home screen composing
     * again, the dial, the wave (still on a quiet link: an idle home screen draws no frames,
     * which is the point, and leaves nothing to measure).
     */
    @Test
    fun homeReturn() = frames(setup = { find(By.desc(INFO)); openSettings() }) {
        device.pressBack()
        find(By.desc(INFO))
        Thread.sleep(2_000)
    }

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
}
