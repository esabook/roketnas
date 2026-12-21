package dev.roketnas

import android.content.Context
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

    /**
     * Launchable apps that may use the network, by label; not this one. Slow (icons): call it
     * off the main thread.
     */
    fun load(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != context.packageName && usesNetwork(context, it.packageName) }
            .map { info ->
                AppEntry(
                    packageName = info.packageName,
                    label = pm.getApplicationLabel(info).toString(),
                    uid = info.uid,
                    system = info.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                    // Uploaded to the GPU now (off the main thread), not in the first frame that scrolls it in.
                    icon = runCatching { pm.getApplicationIcon(info).toBitmap(ICON_PX).also { it.prepareToDraw() }.asImageBitmap() }.getOrNull(),
                )
            }
            .sortedBy { it.label.lowercase() }
    }

    private fun usesNetwork(context: Context, pkg: String): Boolean = runCatching {
        val perms = context.packageManager
            .getPackageInfo(pkg, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions
        perms?.contains(android.Manifest.permission.INTERNET) == true
    }.getOrDefault(true)

    private fun Drawable.toBitmap(px: Int): Bitmap {
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        setBounds(0, 0, px, px)
        draw(Canvas(b))
        return b
    }
}
