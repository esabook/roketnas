package dev.roketnas

import android.content.Context
import java.util.concurrent.ConcurrentHashMap

/**
 * What the package manager says about packages and uids, asked once: each answer is a binder
 * call (a label also loads the app's resources), and the screen and the notification ask about
 * the same few apps every half second. A uid not seen before is simply not in the cache yet.
 * [forget] drops everything when the activity comes back (apps installed, removed or updated
 * meanwhile). Any thread.
 */
internal object Pkgs {
    private val labels = ConcurrentHashMap<String, String>()
    private val uids = ConcurrentHashMap<String, Int>()
    private val packages = ConcurrentHashMap<Int, List<String>>()
    private val uidNames = ConcurrentHashMap<Int, String>()
    private val absent = ConcurrentHashMap.newKeySet<String>()

    private val _generation = kotlinx.coroutines.flow.MutableStateFlow(0)
    /** Goes up at each [forget]: what was worked out from the packages is worked out again. */
    val generation: kotlinx.coroutines.flow.StateFlow<Int> = _generation

    fun forget() {
        labels.clear()
        uids.clear()
        packages.clear()
        uidNames.clear()
        absent.clear()
        Apps.forget()
        _generation.value++
    }

    /** Whether [pkg] is installed (both answers kept until [forget]). */
    fun installed(ctx: Context, pkg: String): Boolean = pkg !in absent && (uid(ctx, pkg) != null || !absent.add(pkg))

    /** The app's label; the package name for one that is not installed. */
    fun label(ctx: Context, pkg: String): String = labels.getOrPut(pkg) {
        runCatching {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
    }

    /**
     * The package's uid; null for one not installed (never -1: that is the unknown-uid traffic
     * in NpTunnel.rates). A missing package is asked again only after [installed] found it
     * missing and [forget] cleared that.
     */
    fun uid(ctx: Context, pkg: String): Int? = uids[pkg]
        ?: if (pkg in absent) null else runCatching { ctx.packageManager.getApplicationInfo(pkg, 0).uid }.getOrNull()?.also { uids[pkg] = it }

    /** The packages that share [uid], empty for a uid without any (a system service). */
    fun packages(ctx: Context, uid: Int): List<String> = packages.getOrPut(uid) {
        runCatching { ctx.packageManager.getPackagesForUid(uid)?.toList() }.getOrNull().orEmpty()
    }

    /**
     * The package that stands for [uid] on screen: of a uid shared by several (the Download Manager
     * shares one with Media Storage and MTP), the one with a level of its own in [policy], so the
     * name and icon are the ones the user set; else the first. Null for a uid without packages.
     */
    fun nameOf(ctx: Context, uid: Int, policy: PolicyState): String? {
        val pkgs = packages(ctx, uid)
        return pkgs.firstOrNull { it in policy.utama || it in policy.latar || it in policy.blocked } ?: pkgs.firstOrNull()
    }

    /** The system's name for a uid without an app ("android.uid.system:1000"), null if none. */
    fun nameForUid(ctx: Context, uid: Int): String? = uidNames.getOrPut(uid) {
        runCatching { ctx.packageManager.getNameForUid(uid) }.getOrNull().orEmpty()
    }.ifEmpty { null }
}
