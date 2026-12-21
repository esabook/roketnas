package dev.roketnas

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log

/**
 * How to keep Roketnas from being killed, per phone maker (after dontkillmyapp.com). Menu names
 * differ between OS versions and languages, so the steps say what to look for, not an exact path.
 * [open] tries the maker's own screens (often not exported or renamed: tried in order) and falls
 * back to the app's info page, which every phone has.
 */
data class BatteryGuide(
    /** The maker's name as shown, and its page on dontkillmyapp.com. */
    val brand: String,
    val site: String,
    val steps: List<Step>,
    val screens: List<ComponentName> = emptyList(),
) {
    /**
     * What a step does decides whether its state can be read ([KeepAlive.done]): Android's
     * battery exemption (not MIUI's own saver), the maker's autostart on Xiaomi; the rest the
     * user ticks. A BATTERY step opens Android's request, which HyperOS turns into its own
     * battery saver page for the app.
     */
    enum class Kind { AUTOSTART, BATTERY, RECENTS, OTHER }

    /** A step's words are a resource, read in the app's language when shown. */
    data class Step(@StringRes val res: Int, val kind: Kind) {
        val text: String @Composable get() = stringResource(res)
        fun text(ctx: Context): String = ctx.getString(res)
    }

    val url get() = "https://dontkillmyapp.com/$site"

    companion object {
        private val LOCK_RECENT = Step(R.string.guide_lock_recent, Kind.RECENTS)

        /** The guide for this phone's maker. */
        fun forThisPhone(): BatteryGuide = forMaker(Build.MANUFACTURER.orEmpty())

        /** Makers are matched by how their name starts: some report "INFINIX MOBILITY LIMITED". */
        fun forMaker(maker: String): BatteryGuide = when (brandKey(maker)) {
            "xiaomi", "redmi", "poco" -> BatteryGuide(
                "Xiaomi / Redmi / POCO (MIUI, HyperOS)", "xiaomi",
                listOf(
                    Step(R.string.guide_xiaomi_autostart, Kind.AUTOSTART),
                    Step(R.string.guide_xiaomi_battery, Kind.BATTERY),
                    LOCK_RECENT,
                ),
                listOf(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")),
            )
            "samsung" -> BatteryGuide(
                "Samsung (One UI)", "samsung",
                listOf(
                    Step(R.string.guide_samsung_battery, Kind.BATTERY),
                    Step(R.string.guide_samsung_sleep, Kind.OTHER),
                ),
            )
            "oppo", "realme", "oneplus" -> BatteryGuide(
                "Oppo / Realme / OnePlus (ColorOS)", "oppo",
                listOf(
                    Step(R.string.guide_oppo_autostart, Kind.AUTOSTART),
                    Step(R.string.guide_oppo_battery, Kind.BATTERY),
                    LOCK_RECENT,
                ),
                listOf(
                    ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                    ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
                    ComponentName("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
                ),
            )
            "vivo", "iqoo" -> BatteryGuide(
                "Vivo / iQOO (Funtouch, OriginOS)", "vivo",
                listOf(
                    Step(R.string.guide_vivo_autostart, Kind.AUTOSTART),
                    Step(R.string.guide_vivo_power, Kind.OTHER),
                    LOCK_RECENT,
                ),
                listOf(
                    ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                    ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
                ),
            )
            "huawei", "honor" -> BatteryGuide(
                "Huawei / Honor (EMUI, MagicOS)", "huawei",
                listOf(
                    Step(R.string.guide_huawei_launch, Kind.AUTOSTART),
                    LOCK_RECENT,
                ),
                listOf(
                    ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                    ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
                ),
            )
            "infinix", "tecno", "itel", "transsion" -> BatteryGuide(
                "Infinix / Tecno / itel (XOS, HiOS)", "tecno",
                listOf(
                    Step(R.string.guide_transsion_autostart, Kind.AUTOSTART),
                    Step(R.string.guide_transsion_battery, Kind.BATTERY),
                    LOCK_RECENT,
                ),
                listOf(ComponentName("com.transsion.phonemaster", "com.cyin.himgr.autostart.AutoStartActivity")),
            )
            "asus" -> BatteryGuide(
                "Asus", "asus",
                listOf(
                    Step(R.string.guide_asus_autostart, Kind.AUTOSTART),
                    Step(R.string.guide_asus_battery, Kind.BATTERY),
                ),
                listOf(ComponentName("com.asus.mobilemanager", "com.asus.mobilemanager.autostart.AutoStartActivity")),
            )
            else -> BatteryGuide(
                maker.replaceFirstChar { it.uppercase() }.ifBlank { "Android" }, "",
                listOf(
                    Step(R.string.guide_other_battery, Kind.BATTERY),
                    Step(R.string.guide_other_autostart, Kind.AUTOSTART),
                ),
            )
        }

        private val BRANDS = listOf(
            "xiaomi", "redmi", "poco", "samsung", "oppo", "realme", "oneplus", "vivo", "iqoo",
            "huawei", "honor", "infinix", "tecno", "itel", "transsion", "asus",
        )

        fun brandKey(maker: String): String {
            val m = maker.lowercase().trim()
            return BRANDS.firstOrNull { m.startsWith(it) } ?: m
        }

        /** The app's info page: every phone has it, and its battery entry. */
        fun appInfo(ctx: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName))
    }

    /** Opens the maker's screen if one starts, else the app's info page. */
    fun open(ctx: Context) {
        for (c in screens) {
            try {
                ctx.startActivity(Intent().setComponent(c).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (e: ActivityNotFoundException) {
                Log.d("BatteryGuide", "no $c")
            } catch (e: SecurityException) { // there but not exported
                Log.d("BatteryGuide", "not allowed: $c")
            }
        }
        runCatching { ctx.startActivity(appInfo(ctx).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
