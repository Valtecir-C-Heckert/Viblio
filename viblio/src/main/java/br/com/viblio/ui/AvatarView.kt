package br.com.viblio.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import br.com.centralcasa.ui.DisplayUi

/**
 * Reusable profile avatar view that matches the exact dimensions of existing monogram circles/boxes
 * and falls back cleanly to the initial letter whenever no avatar is set or while loading.
 */
object AvatarView {
    fun addTo(
        parent: LinearLayout,
        context: Context,
        ui: DisplayUi,
        label: String,
        avatarPath: String,
        loader: FriendCoverLoader?,
        sizeDp: Int,
        textSizeSp: Float,
        marginEndDp: Int = 10,
        circular: Boolean = true,
        highlight: Boolean = false,
        palette: DisplayUi = ui,
        preloadedBitmap: Bitmap? = null,
    ): FrameLayout {
        val px = ui.dp(sizeDp)
        val strokePx = ui.dp(1).coerceAtLeast(1)
        val strokeColor = if (highlight) palette.accent else palette.lineColor
        val bgColor = if (highlight) ui.tint(palette.accent, 34) else palette.activeSurface

        val frame = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = if (circular) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
                if (!circular) cornerRadius = 0f
                setColor(bgColor)
                setStroke(strokePx, strokeColor)
            }
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    if (circular) outline.setOval(0, 0, view.width, view.height)
                    else outline.setRect(0, 0, view.width, view.height)
                }
            }
            clipToOutline = true
        }

        val initial = TextView(context).apply {
            text = label.ifBlank { "L" }.take(2)
            textSize = textSizeSp
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(if (highlight) palette.accent else palette.text)
            typeface = Typeface.create("serif", Typeface.NORMAL)
        }
        frame.addView(initial, FrameLayout.LayoutParams(-1, -1))

        val img = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = View.GONE
        }
        frame.addView(img, FrameLayout.LayoutParams(-1, -1))

        fun showBitmap(bmp: Bitmap?) {
            if (bmp != null && !bmp.isRecycled) {
                img.setImageBitmap(bmp)
                img.visibility = View.VISIBLE
                initial.visibility = View.INVISIBLE
            } else {
                img.setImageDrawable(null)
                img.visibility = View.GONE
                initial.visibility = View.VISIBLE
            }
        }

        if (preloadedBitmap != null && !preloadedBitmap.isRecycled) {
            showBitmap(preloadedBitmap)
        } else if (avatarPath.isNotBlank() && loader != null) {
            loader.bitmap(avatarPath, eager = true) { bmp -> showBitmap(bmp) }
        }

        // Crisp subtle ring on top of photo so highlighted/own avatars retain their border
        if (highlight) {
            val ring = View(context).apply {
                background = GradientDrawable().apply {
                    shape = if (circular) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
                    setColor(Color.TRANSPARENT)
                    setStroke(strokePx, palette.accent)
                }
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            frame.addView(ring, FrameLayout.LayoutParams(-1, -1))
        }

        parent.addView(
            frame,
            LinearLayout.LayoutParams(px, px).apply {
                if (marginEndDp > 0) marginEnd = ui.dp(marginEndDp)
            },
        )
        return frame
    }
}
