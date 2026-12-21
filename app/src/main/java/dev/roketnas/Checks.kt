package dev.roketnas

import android.app.Application
import android.content.pm.ApplicationInfo
import android.os.StrictMode
import android.os.strictmode.Violation
import android.util.Log
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors

/**
 * Debug builds only: StrictMode watches what costs the UI or leaks. On the main thread: disk and
 * network use, slow calls, unbuffered I/O. In the whole process: Closeables never closed,
 * registrations (receivers, service bindings) never undone, activities kept, SQLite left open.
 * Each one goes to logcat (tag StrictMode) and to [found], which the UI tests (androidTest) read:
 * leaks fail them, main-thread work is compared with a baseline (tools/uitest.py).
 */
object Checks {
    /** One violation: [kind] (thread or vm), its class, and the first frame of this app's code. */
    data class Found(val kind: String, val type: String, val at: String) {
        /** Stable across builds (no line numbers): what the baseline holds. */
        val signature get() = "$kind $type $at"
    }

    private val VENDOR = listOf("miui.", "com.miui.", "com.xiaomi.", "com.samsung.", "com.oplus.", "com.vivo.", "com.huawei.")
    private val all = ConcurrentLinkedQueue<Found>()
    val found: List<Found> get() = all.toList()
    fun clear() = all.clear()

    fun install(app: Application) {
        if (app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        val exec = Executors.newSingleThreadExecutor()
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder()
                .detectDiskReads().detectDiskWrites().detectNetwork()
                .detectCustomSlowCalls().detectResourceMismatches().detectUnbufferedIo()
                .penaltyLog()
                .penaltyListener(exec) { record("thread", it) }
                .build(),
        )
        StrictMode.setVmPolicy(
            StrictMode.VmPolicy.Builder()
                .detectLeakedClosableObjects().detectLeakedRegistrationObjects()
                .detectLeakedSqlLiteObjects().detectActivityLeaks()
                .detectFileUriExposure().detectContentUriWithoutPermission()
                .penaltyLog()
                .penaltyListener(exec) { record("vm", it) }
                .build(),
        )
    }

    private fun record(kind: String, v: Violation) {
        val stack = v.stackTrace
        val i = stack.indexOfFirst { it.className.startsWith("dev.roketnas.") && !it.className.startsWith("dev.roketnas.Checks") }
        val frame = stack.getOrNull(i)
        val at = frame?.let { "${it.className.substringBefore('$')}.${it.methodName}" } ?: "?"
        // Inside a phone maker's additions to the framework (HyperOS: NotificationManager.notify
        // checks for a file once): not ours to change, logged but not counted.
        val vendor = stack.take(if (i < 0) stack.size else i).firstOrNull { f -> VENDOR.any { f.className.startsWith(it) } }
        if (vendor != null) {
            Log.d("Checks", "$kind ${v.javaClass.simpleName} at $at, in ${vendor.className}: not counted")
            return
        }
        all += Found(kind, v.javaClass.simpleName, at)
        Log.d("Checks", "$kind ${v.javaClass.simpleName} at $at")
    }
}
