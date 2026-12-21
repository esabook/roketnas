package dev.roketnas

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/** An installed app the user could give a priority to (M2 onwards). */
data class AppEntry(
    val packageName: String,
    val label: String,
    val uid: Int,
    val system: Boolean,
    val icon: ImageBitmap?,
)

object Apps {
    private const val ICON_PX = 96

    /** The last list, until [forget]: Prioritas aplikasi opens at once the second time. */
    @Volatile
    private var cached: List<AppEntry>? = null

    /** Icons kept past [forget], by package and the update they were drawn from. */
    private val icons = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, ImageBitmap?>>()

    fun forget() {
        cached = null
    }

    /**
     * Launchable apps that may use the network, by label; not this one. Slow the first time
     * (icons): call it off the main thread.
     */
    fun load(context: Context): List<AppEntry> = cached ?: synchronized(this) {
        cached ?: read(context).also { cached = it }
    }

    private fun read(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != context.packageName }
            .mapNotNull { info ->
                val pkg = runCatching { pm.getPackageInfo(info.packageName, PackageManager.GET_PERMISSIONS) }.getOrNull()
                // Unreadable: listed, as an app that may use the network.
                if (pkg != null && pkg.requestedPermissions?.contains(Manifest.permission.INTERNET) != true) return@mapNotNull null
                val updated = pkg?.lastUpdateTime ?: 0L
                val icon = icons[info.packageName]?.takeIf { it.first == updated }?.second
                    // Uploaded to the GPU now (off the main thread), not in the first frame that scrolls it in.
                    ?: runCatching { pm.getApplicationIcon(info).toBitmap(ICON_PX).also { it.prepareToDraw() }.asImageBitmap() }
                        .getOrNull().also { icons[info.packageName] = updated to it }
                AppEntry(
                    packageName = info.packageName,
                    label = pm.getApplicationLabel(info).toString(),
                    uid = info.uid,
                    system = info.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                    icon = icon,
                )
            }
            .sortedBy { it.label.lowercase() }
    }

    private fun Drawable.toBitmap(px: Int): Bitmap {
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        setBounds(0, 0, px, px)
        draw(Canvas(b))
        return b
    }
}
