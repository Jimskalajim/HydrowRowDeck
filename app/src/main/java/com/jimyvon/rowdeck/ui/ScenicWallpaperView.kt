package com.jimyvon.rowdeck.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import com.jimyvon.rowdeck.data.WallpaperTheme
import java.io.File

/**
 * Static, high-resolution scenic water photograph backdrop for the
 * Wake-Up Profile Picker and Projectivy-style Personal Start Page.
 * Displays bundled 1080p water photographs (drawable-nodpi) or a user-chosen
 * custom photo with zero animation and a subtle dark gradient scrim so
 * translucent glass cards remain crisp and readable.
 */
class ScenicWallpaperView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    private val photoView: ImageView
    private val scrimView: View

    init {
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                Color.parseColor("#0B2545"),
                Color.parseColor("#0A1A30"),
                Color.parseColor("#060E1A")
            )
        )

        photoView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        addView(photoView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        // Subtle dark gradient scrim for crisp glass card legibility
        scrimView = View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.argb(135, 4, 12, 24),
                    Color.argb(75, 5, 14, 28),
                    Color.argb(155, 4, 10, 20)
                )
            )
        }
        addView(scrimView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun setTheme(theme: WallpaperTheme, customFile: File? = null) {
        if (theme == WallpaperTheme.CUSTOM_PHOTO && customFile != null && customFile.exists()) {
            val bmp = BitmapFactory.decodeFile(customFile.absolutePath)
            if (bmp != null) {
                photoView.setImageBitmap(bmp)
                photoView.visibility = View.VISIBLE
                return
            }
        }

        val resName = theme.drawableName.ifEmpty { WallpaperTheme.ALPINE_SUNRISE.drawableName }
        val resId = resources.getIdentifier(resName, "drawable", context.packageName)
        if (resId != 0) {
            photoView.setImageResource(resId)
            photoView.visibility = View.VISIBLE
        } else {
            photoView.setImageDrawable(null)
            photoView.visibility = View.GONE
        }
    }

    fun resumeWallpaper() {
        // Static photograph — no continuous GPU render loop needed
    }

    fun pauseWallpaper() {
        // Static photograph — nothing to pause
    }
}
