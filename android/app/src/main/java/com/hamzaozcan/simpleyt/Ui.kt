package com.hamzaozcan.simpleyt

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.TextView
import android.widget.Toast

object Ui {
    val TextPrimary: Int = 0xFFFFFFFF.toInt()
    val TextSecondary: Int = 0xFFB0B4BA.toInt()

    fun text(
        context: Context,
        label: String,
        size: Float,
        defaultColor: Int,
        bold: Boolean = false
    ): TextView {
        return TextView(context).apply {
            text = label
            textSize = size
            setTextColor(if (bold) TextPrimary else defaultColor)
            gravity = Gravity.CENTER
        }
    }

    fun dp(context: Context, dp: Float): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, dp, context.resources.displayMetrics
        ).toInt()
    }

    fun rounded(context: Context, color: Int, radius: Float): GradientDrawable {
        return GradientDrawable().apply {
            cornerRadius = radius
            setColor(color)
        }
    }

    fun button(context: Context, label: String, small: Boolean = false): TextView {
        return text(context, label, if (small) 12f else 14f, TextPrimary, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(context, 10f), dp(context, 6f), dp(context, 10f), dp(context, 6f))
            background = rounded(context, 0x33FFFFFF, 8f)
        }
    }

    fun toast(context: Context, message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
}
