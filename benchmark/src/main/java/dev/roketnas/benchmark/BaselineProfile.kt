package dev.roketnas.benchmark

import android.content.Intent
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import java.util.regex.Pattern
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Writes the baseline profile (app/src/main/baselineProfiles/baseline-prof.txt): the classes and
 * methods of startup and of the usual journey, compiled ahead of time when the app is installed
 * (profileinstaller) instead of interpreted and JIT-compiled on the first runs. Run against the
 * app's `profile` build (as the benchmark build, without R8: the rules name the real classes,
 * and R8 rewrites them for the release build): `tools/baseline-profile.sh`.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfile {
    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() = rule.collect(packageName = PKG, includeInStartupProfile = true) {
        pressHome()
        startActivityAndWait { it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK) }
        vpnOn()
        // The home screen's box and its (i) sheet.
        find(By.desc(INFO)).click()
        find(By.desc("Tutup"))
        Thread.sleep(450)
        find(By.desc("Tutup")).click()
        device.wait(Until.gone(By.desc("Tutup")), WAIT)
        // Pengaturan, scrolled; Prioritas aplikasi, scrolled, an app's menu; back home.
        openSettings()
        flingAll()
        find(By.textStartsWith("Prioritas aplikasi")).click()
        find(By.text(Pattern.compile(".*\\(\\d+\\)")))
        flingAll()
        device.pressBack()
        device.wait(Until.hasObject(By.text("Hemat data")), WAIT)
        device.pressBack()
        find(By.desc(INFO))
    }
}
