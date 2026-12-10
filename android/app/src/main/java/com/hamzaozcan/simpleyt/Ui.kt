package com.hamzaozcan.simpleyt

import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlin.math.abs

object Ui {
    fun text(context: android.content.Context, text: String, size: Float, defaultColor: Int, bold: Boolean = false): TextView {
        val tv = TextView(context).apply {
            text = text
            textSize = size
            textColor = if (bold) 0xFFFFFFFF else defaultColor
            gravity = Gravity.CENTER
        }
        return tv
    }

    fun dp(context: android.content.Context, dp: Float): Int {
        return android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_DP, dp, context.resources.displayMetrics
        ).toInt()
    }

    fun rounded(context: android.content.Context, color: Int, radius: Float): android.graphics.drawable.GradientDrawable {
        val gd = android.graphics.drawable.GradientDrawable().apply {
            setCornerRadius(radius)
            setColor(color)
        }
        return gd
    }

    fun button(context: android.content.Context, label: String, small: Boolean = false): TextView {
        return text(context, label, small ? 12f : 14f, 0xFFFFFFFF, true)
    }
}