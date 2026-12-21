package dev.roketnas

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.drawable.Icon
import android.os.Build
import android.widget.RemoteViews
import dev.roketnas.vpn.BusyPing
import dev.roketnas.vpn.NpTunnel

/**
 * The status notification: what Roketnas is doing, the apps that go first and the ones waiting,
 * as stacked icons (as on the home screen), and Jeda / Lanjutkan / Matikan.
 *
 * Custom views since API 24 ([Notification.DecoratedCustomViewStyle] keeps the system's header
 * and action buttons, which Android 12+ enforces anyway), so nothing here needs a version check
 * at minSdk 29. The icons are one bitmap per row, drawn again only when the row's apps change.
 */
internal class Notice(private val ctx: Context, private val iconsReady: () -> Unit) {

    enum class State { ON, PAUSED, CALL }

    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private var shown: List<Any?>? = null
    private var firstKey: List<String>? = null
    private var firstBitmap: Bitmap? = null
    private var foldedBitmap: Bitmap? = null
    private var shownFolded: List<Any>? = null
    private var waitingKey: List<String>? = null
    private var waitingBitmap: Bitmap? = null
    /** Loaded off the main thread (an icon is read from its app's APK): null = has none. */
    private val icons = java.util.concurrent.ConcurrentHashMap<String, java.util.Optional<Bitmap>>()
    private var loading = false
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    init {
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, ctx.getString(R.string.notice_channel), NotificationManager.IMPORTANCE_LOW).apply {
                description = ctx.getString(R.string.notice_channel_desc)
                setShowBadge(false)
            })
    }

    /**
     * The notification as things are now; null when nothing a person would see has changed since
     * the last one (callers then skip notify()).
     */
    fun build(state: State, force: Boolean = false): Notification? {
        val policy = Policy.state.value
        val apps = NpTunnel.apps.value
        val rates = NpTunnel.rates.value
        val nameOf = { uid: Int -> Pkgs.nameOf(ctx, uid, policy) }
        val firstUids = NpTunnel.firstUids.value
        val held = if (state == State.ON) {
            apps.filter { it.held }.sortedByDescending { rates[it.uid] ?: 0L }.mapNotNull { nameOf(it.uid) }.distinct()
        } else emptyList()
        // What happens now, as on the home screen: the apps the engine has as Utama this moment
        // (set, on screen, boosted) using the internet, busiest first.
        val first = apps.filter { it.uid in firstUids && (rates[it.uid] ?: 0L) > 0 }.sortedByDescending { rates[it.uid] ?: 0L }
            .mapNotNull { nameOf(it.uid) }.distinct()
        val measured = BusyPing.meter.value.busyMs ?: NpTunnel.stats.value.busyPingMs.toInt().takeIf { it > 0 }

        AppSettings.load(ctx)
        val showIcons = AppSettings.noticeIcons.value
        val ping = measured.takeIf { AppSettings.noticePing.value }
        val title = when (state) {
            State.ON -> ctx.getString(
                when (NpTunnel.stats.value.link) {
                    uniffi.np_core.LinkState.IDLE -> R.string.notice_on_quiet
                    uniffi.np_core.LinkState.ACTIVE -> R.string.notice_on_active
                    uniffi.np_core.LinkState.CONGESTED -> R.string.notice_on_busy
                },
            )
            State.PAUSED -> ctx.getString(R.string.notice_paused)
            State.CALL -> ctx.getString(R.string.notice_paused_call)
        }
        val text = when (state) {
            State.ON -> listOfNotNull(
                ctx.getString(R.string.notice_yielding, held.size),
                ping?.let { ctx.getString(R.string.notice_busy_ping, it) },
            ).joinToString(" · ")
            State.PAUSED -> ctx.getString(R.string.notice_paused_text)
            State.CALL -> ctx.getString(R.string.notice_call_text)
        }
        val needed = if (state == State.ON && showIcons) (first + held).filter { !icons.containsKey(it) } else emptyList()
        if (needed.isNotEmpty()) load(needed)
        // Rows waiting for icons are drawn again once they are in.
        val key = listOf(state, title, text, first, held, showIcons, needed.isEmpty())
        if (!force && key == shown) return null
        shown = key

        val folded = held.ifEmpty { first }
        val foldedKey = listOf(held.isNotEmpty(), folded, folded.all { icons.containsKey(it) })
        if (foldedKey != shownFolded) { shownFolded = foldedKey; foldedBitmap = stack(folded, grey = held.isNotEmpty(), max = FOLDED_MAX) }
        val firstK = first + first.count { icons.containsKey(it) }.toString()
        if (firstK != firstKey) { firstKey = firstK; firstBitmap = stack(first, grey = false) }
        // The lower row: the apps held back now; hidden when none is.
        val lower = held
        val lowerK = lower + lower.count { icons.containsKey(it) }.toString()
        if (lowerK != waitingKey) { waitingKey = lowerK; waitingBitmap = stack(lower, grey = true) }

        val small = RemoteViews(ctx.packageName, R.layout.notice_small).apply {
            setTextViewText(R.id.title, title)
            setTextViewText(R.id.text, text)
            // Folded: the waiting apps when there are any, otherwise those that go first.
            val b = foldedBitmap.takeIf { state == State.ON && showIcons }
            if (b != null) setImageViewBitmap(R.id.stack, b) else setViewVisibility(R.id.stack, android.view.View.GONE)
        }
        val big = RemoteViews(ctx.packageName, R.layout.notice_big).apply {
            setTextViewText(R.id.title, title)
            setTextViewText(R.id.text, text)
            setImageViewResource(R.id.first_label, R.drawable.ic_tier_utama)
            setContentDescription(R.id.first_label, ctx.getString(R.string.notice_first))
            setImageViewResource(R.id.waiting_label, R.drawable.ic_tier_latar)
            setContentDescription(R.id.waiting_label, ctx.getString(R.string.c_yielding))
            val on = state == State.ON && showIcons
            val f = firstBitmap
            if (on && f != null && first.isNotEmpty()) setImageViewBitmap(R.id.first, f) else setViewVisibility(R.id.first_row, android.view.View.GONE)
            val w = waitingBitmap
            if (on && w != null && lower.isNotEmpty()) setImageViewBitmap(R.id.waiting, w) else setViewVisibility(R.id.waiting_row, android.view.View.GONE)
        }

        val open = PendingIntent.getActivity(ctx, 1,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val pause = service(if (state == State.PAUSED) PriorityVpnService.ACTION_RESUME else PriorityVpnService.ACTION_PAUSE, 3)
        val stop = service(PriorityVpnService.ACTION_STOP, 2)
        val icon = Icon.createWithResource(ctx, R.drawable.ic_stat)
        return Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title) // read by the lock screen, accessibility and watches
            .setContentText(text)
            .setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(small)
            .setCustomBigContentView(big)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setContentIntent(open)
            .apply {
                // Paused for a call: it comes back by itself, a pause from here would not.
                if (state != State.CALL) {
                    addAction(Notification.Action.Builder(icon, ctx.getString(if (state == State.PAUSED) R.string.notice_resume else R.string.notice_pause), pause).build())
                }
                addAction(Notification.Action.Builder(icon, ctx.getString(R.string.notice_turn_off), stop).build())
                if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            }
            .build()
    }

    fun post(n: Notification) = runCatching { nm.notify(ID, n) }

    private fun service(action: String, code: Int) = PendingIntent.getService(ctx, code,
        Intent(ctx, PriorityVpnService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)

    /** Icons in a row, each cut out of the one under it (avatars, as in Sheets); "+N" past [MAX]. */
    private fun stack(pkgs: List<String>, grey: Boolean, max: Int = MAX): Bitmap? {
        if (pkgs.isEmpty()) return null
        val d = ctx.resources.displayMetrics.density
        val size = (24 * d).toInt()
        val step = (17 * d).toInt()
        val ring = 2f * d
        val shown = if (pkgs.size > max) pkgs.take(max - 1) else pkgs
        val more = pkgs.size - shown.size
        val count = shown.size + if (more > 0) 1 else 0
        val out = Bitmap.createBitmap(size + step * (count - 1), size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val clear = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            if (grey) colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
        }
        val r = size / 2f
        for (i in 0 until count) {
            val x = (i * step).toFloat()
            if (i > 0) canvas.drawCircle(x + r, r, r + ring, clear)
            val icon = shown.getOrNull(i)?.let(::icon)
            if (icon != null) {
                val save = canvas.save()
                val clip = android.graphics.Path().apply { addCircle(x + r, r, r, android.graphics.Path.Direction.CW) }
                canvas.clipPath(clip)
                canvas.drawBitmap(icon, null, android.graphics.RectF(x, 0f, x + size, size.toFloat()), paint)
                canvas.restoreToCount(save)
            } else {
                // "+N", or an app without an icon: a grey disc.
                canvas.drawCircle(x + r, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF9E9EA3.toInt() })
                if (i == count - 1 && more > 0) {
                    val t = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = 0xFFFFFFFF.toInt()
                        textSize = 10 * d
                        textAlign = Paint.Align.CENTER
                        isFakeBoldText = true
                    }
                    canvas.drawText("+$more", x + r, r - (t.descent() + t.ascent()) / 2, t)
                }
            }
        }
        return out
    }

    /** The launcher's icon when there is one, as on the home screen; cached per package. */
    private fun icon(pkg: String): Bitmap? = icons[pkg]?.orElse(null)

    /** Reads the icons on a worker (StrictMode: disk reads), then asks for the notification again. */
    private fun load(pkgs: List<String>) {
        if (loading) return
        loading = true
        LOADER.execute {
            for (pkg in pkgs) icons.getOrPut(pkg) { java.util.Optional.ofNullable(read(pkg)) }
            main.post { loading = false; iconsReady() }
        }
    }

    private fun read(pkg: String): Bitmap? = runCatching {
        val pm = ctx.packageManager
        val dr = pm.getLaunchIntentForPackage(pkg)?.let { runCatching { pm.getActivityIcon(it) }.getOrNull() }
            ?: pm.getApplicationIcon(pkg)
        Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888).also {
            dr.setBounds(0, 0, ICON_PX, ICON_PX)
            dr.draw(Canvas(it))
        }
    }.getOrNull()

    companion object {
        const val CHANNEL = "status"
        const val ID = 1
        private const val MAX = 7
        private const val FOLDED_MAX = 4
        private const val ICON_PX = 96
        private val LOADER = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "notice-icons").apply { isDaemon = true } }
    }
}
