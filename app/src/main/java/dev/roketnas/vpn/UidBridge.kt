package dev.roketnas.vpn

import android.util.Log

/**
 * Hands the engine an object to ask for a flow's app over plain JNI (np-core `uid_jni.rs`),
 * which skips JNA's overhead of a UniFFI callback, once per new flow. [install] before each
 * engine start; if it fails the engine asks its UniFFI resolver.
 */
object UidBridge {
    /** Called by the engine's `np-uid` thread. Must not throw: -1 is "unknown". */
    interface Target {
        fun ownerUid(proto: Int, localIp: ByteArray, localPort: Int, remoteIp: ByteArray, remotePort: Int): Int
    }

    private val loaded = runCatching { System.loadLibrary("np_core") }
        .onFailure { Log.w("NpTunnel", "no JNI for uids", it) }.isSuccess

    fun install(target: Target): Boolean = loaded && runCatching { install(target as Any) }.getOrDefault(false)

    @JvmStatic
    private external fun install(target: Any): Boolean
}
