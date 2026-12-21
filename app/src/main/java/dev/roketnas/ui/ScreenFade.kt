package dev.roketnas.ui

import android.app.Activity
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.runtime.withFrameNanos

/**
 * A change of the whole screen (language, dark mode) as Telegram makes it: the screen as it was
 * is copied, the change is drawn under the copy once, and the copy fades out. The change costs one
 * new frame instead of every colour moving frame by frame, and nothing goes black.
 */
object ScreenFade {
    private val shot = mutableStateOf<Bitmap?>(null)

    /** Copies the screen of [activity], then runs [change] under the copy (at once if it cannot). */
    fun over(activity: Activity, change: () -> Unit) {
        val view = activity.window.decorView
        if (view.width == 0 || view.height == 0 || shot.value != null) { change(); return }
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        PixelCopy.request(activity.window, bitmap, { result ->
            if (result == PixelCopy.SUCCESS) shot.value = bitmap else bitmap.recycle()
            change()
        }, Handler(Looper.getMainLooper()))
    }

    /** The copy over everything, fading; put it last in the activity's content. */
    @Composable
    fun Layer() {
        val bitmap = shot.value ?: return
        val image = remember(bitmap) { bitmap.asImageBitmap() }
        val alpha = remember(bitmap) { Animatable(1f) }
        LaunchedEffect(bitmap) {
            // The change's first frame can be slow (all text or colours anew): fade after it.
            repeat(2) { withFrameNanos { } }
            alpha.animateTo(0f, tween(280))
            shot.value = null
            bitmap.recycle()
        }
        Image(image, null, Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha.value }, contentScale = ContentScale.FillBounds)
    }
}
