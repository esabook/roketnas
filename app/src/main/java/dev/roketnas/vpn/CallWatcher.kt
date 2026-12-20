package dev.roketnas.vpn

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.util.Log

/**
 * Tells whether a phone call is ringing or going on. Calls over Wi-Fi (VoWiFi) and some IP calls
 * use IPsec, which can fail through a VPN; with the "pause during calls" option the service closes
 * the tunnel for the call (as NetGuard does).
 *
 * Android 12 and later need READ_PHONE_STATE for the call state; before that it is free.
 * [onCall] runs on the main thread.
 */
class CallWatcher(private val ctx: Context, private val onCall: (Boolean) -> Unit) {
    private var callback: Any? = null

    /** False when the call state cannot be followed (no telephony, or no permission). */
    fun start(): Boolean {
        stop()
        val tm = ctx.getSystemService(TelephonyManager::class.java) ?: return false
        return try {
            if (Build.VERSION.SDK_INT >= 31) {
                if (ctx.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
                    return false
                }
                val cb = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                    override fun onCallStateChanged(state: Int) = onCall(state != TelephonyManager.CALL_STATE_IDLE)
                }
                tm.registerTelephonyCallback(ctx.mainExecutor, cb)
                callback = cb
            } else {
                @Suppress("DEPRECATION")
                val l = object : PhoneStateListener() {
                    @Deprecated("Deprecated in Java")
                    override fun onCallStateChanged(state: Int, phoneNumber: String?) =
                        onCall(state != TelephonyManager.CALL_STATE_IDLE)
                }
                @Suppress("DEPRECATION")
                tm.listen(l, PhoneStateListener.LISTEN_CALL_STATE)
                callback = l
            }
            true
        } catch (e: Exception) { // SecurityException on a system that wants the permission anyway
            Log.w("CallWatcher", "cannot follow calls", e)
            false
        }
    }

    fun stop() {
        val c = callback ?: return
        callback = null
        val tm = ctx.getSystemService(TelephonyManager::class.java) ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= 31 && c is TelephonyCallback) {
                tm.unregisterTelephonyCallback(c)
            } else {
                @Suppress("DEPRECATION")
                tm.listen(c as PhoneStateListener, PhoneStateListener.LISTEN_NONE)
            }
        }
    }
}
