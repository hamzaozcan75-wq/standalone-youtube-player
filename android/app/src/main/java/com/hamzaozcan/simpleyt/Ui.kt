package com.hamzaozcan.simpleyt

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.TextView
import android.widget.Toast

object Ui {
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
            setTextColor(if (bold) 0xFFFFFFFF.toInt() else defaultColor)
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
        return text(context, label, if (small) 12f else 14f, 0xFFFFFFFF.toInt(), true)
    }

    fun toast(context: Context, message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
}
