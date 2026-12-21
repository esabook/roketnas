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
        val frame = v.stackTrace.firstOrNull { it.className.startsWith("dev.roketnas.") && !it.className.startsWith("dev.roketnas.Checks") }
        val at = frame?.let { "${it.className.substringBefore('$')}.${it.methodName}" } ?: "?"
        all += Found(kind, v.javaClass.simpleName, at)
        Log.d("Checks", "$kind ${v.javaClass.simpleName} at $at")
    }
}
