package dev.roketnas

import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import dev.roketnas.vpn.BusyPing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Roketnas in Quick Settings: a tap turns it on or off, as the home screen's button. Under the
 * name: off, paused, or the ping while busy. Turning it on needs the VPN consent given once in
 * the app, and a phone that lets a tile start a foreground service: without either, the tap
 * opens the app.
 */
class QuickTile : TileService() {
    private var scope: CoroutineScope? = null

    override fun onStartListening() {
        AppSettings.load(this)
        scope?.cancel()
        scope = MainScope().also { s ->
            s.launch {
                combine(
                    PriorityVpnService.active, PriorityVpnService.paused,
                    PriorityVpnService.pausedForCall, BusyPing.meter,
                ) { active, paused, call, meter ->
                    when {
                        !active -> null
                        call -> getString(R.string.tile_paused_call)
                        paused -> getString(R.string.tile_paused)
                        else -> meter.busyMs?.let { getString(R.string.tile_ping, ms(this@QuickTile, it)) } ?: getString(R.string.tile_on)
                    }
                }.collect(::show)
            }
        }
    }

    override fun onStopListening() {
        scope?.cancel()
        scope = null
    }

    /** [state] under the name; null: off. */
    private fun show(state: String?) {
        val t = qsTile ?: return
        t.state = if (state != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = getString(R.string.app_name)
        t.icon = Icon.createWithResource(this, R.drawable.ic_stat)
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = state ?: getString(R.string.tile_off)
        t.updateTile()
    }

    override fun onClick() {
        if (PriorityVpnService.active.value) {
            PriorityVpnService.stop(this)
            return
        }
        if (VpnService.prepare(this) != null) {
            openApp() // the consent is asked there
            return
        }
        if (AppSettings.takeFirstStart(this)) Policy.applySuggestions(this)
        runCatching { PriorityVpnService.start(this) }.onFailure {
            Log.w("QuickTile", "cannot start from the tile", it)
            openApp()
        }
    }

    private fun openApp() {
        val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE))
        } else {
            startOld(i)
        }
    }

    /** Android 13 and older: only the Intent form exists there. */
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun startOld(i: Intent) = startActivityAndCollapse(i)

    companion object {
        /** Android 13+: the system asks the user to add the tile; [done] hears whether it was. */
        fun requestAdd(ctx: Context, done: (Boolean) -> Unit) {
            if (Build.VERSION.SDK_INT < 33) return done(false)
            val sbm = ctx.getSystemService(StatusBarManager::class.java) ?: return done(false)
            sbm.requestAddTileService(
                ComponentName(ctx, QuickTile::class.java),
                ctx.getString(R.string.app_name),
                Icon.createWithResource(ctx, R.drawable.ic_stat),
                ctx.mainExecutor,
            ) { result ->
                done(
                    result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
                        result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED,
                )
            }
        }
    }
}
