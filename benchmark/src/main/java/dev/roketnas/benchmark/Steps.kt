package dev.roketnas.benchmark

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until

/** The steps the benchmarks and the baseline profile's journey share. */
internal const val PKG = "dev.roketnas"
internal const val WAIT = 5_000L
/** The tests run the app in English (tools/uitest.py sets the app's language). */
internal const val INFO = "About this box"

/** Waits for it (the VPN may still be starting): a missing one fails, not a silent skip. */
internal fun MacrobenchmarkScope.find(by: BySelector, ms: Long = 15_000): UiObject2 =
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
internal fun MacrobenchmarkScope.vpnOn() {
    if (device.wait(Until.hasObject(By.desc(INFO)), 3_000)) return
    device.executeShellCommand("am broadcast --include-stopped-packages -a $PKG.START -n $PKG/.PolicyReceiver")
}

internal fun MacrobenchmarkScope.openSettings() {
    find(By.desc("Settings")).click()
    device.wait(Until.hasObject(By.text("Data saving")), WAIT)
    device.waitForIdle()
}

internal fun MacrobenchmarkScope.flingAll() {
    // Compose may swap the list's node between flings (a group's count changing): find it again.
    fun fling(d: Direction) {
        repeat(3) {
            try {
                find(By.scrollable(true)).apply { setGestureMargin(device.displayWidth / 5) }.fling(d)
                return
            } catch (_: StaleObjectException) {
            }
        }
    }
    repeat(2) { fling(Direction.DOWN) }
    repeat(2) { fling(Direction.UP) }
    device.waitForIdle()
}
