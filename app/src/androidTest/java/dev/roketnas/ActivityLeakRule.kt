package dev.roketnas

import android.app.Activity
import android.os.Debug
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.io.File
import java.lang.ref.WeakReference

/**
 * After a passing test, once the inner rules closed the activity: it must be collected within
 * 5 s of GCs. A composition, a callback or a static that keeps it (or its views) holds it here.
 * When it stays, a heap dump goes to files/ui-checks/<test>.hprof for Android Studio's profiler
 * or LeakCanary's shark-cli (`adb shell run-as dev.roketnas cat files/ui-checks/x.hprof > x.hprof`).
 */
class ActivityLeakRule : TestRule {
    private var ref: WeakReference<Activity>? = null

    /** The test's activity, from its @Before (the inner rules have started it). */
    fun watch(activity: Activity) {
        ref = WeakReference(activity)
    }

    override fun apply(base: Statement, description: Description) = object : Statement() {
        override fun evaluate() {
            ref = null
            base.evaluate() // the test passed and the inner rules closed the activity
            val r = ref ?: return
            val end = System.currentTimeMillis() + 5_000
            while (r.get() != null && System.currentTimeMillis() < end) {
                Runtime.getRuntime().gc()
                System.runFinalization()
                Thread.sleep(100)
            }
            if (r.get() != null) {
                val ctx = InstrumentationRegistry.getInstrumentation().targetContext
                val dump = File(ctx.filesDir, "ui-checks").apply { mkdirs() }.resolve("${description.methodName}.hprof")
                Debug.dumpHprofData(dump.path)
                throw AssertionError("MainActivity is still referenced 5 s after it closed: heap dump at files/ui-checks/${dump.name}")
            }
        }
    }
}
