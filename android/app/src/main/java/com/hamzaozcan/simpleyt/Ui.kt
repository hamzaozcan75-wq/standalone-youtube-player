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
            // DÜZELTME 1: Parametre adı 'text' iken 'text = text' yazmak kendi kendine atama hatası veriyordu
            text = label
            textSize = size
            // DÜZELTME 2: textColor özelliği yerine setTextColor() ve 0xFFFFFFFF.toInt() kullanıldı
            setTextColor(if (bold) 0xFFFFFFFF.toInt() else defaultColor)
            gravity = Gravity.CENTER
        }
    }

    fun dp(context: Context, dp: Float): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DP, dp, context.resources.displayMetrics
        ).toInt()
    }

    fun rounded(context: Context, color: Int, radius: Float): GradientDrawable {
        return GradientDrawable().apply {
            cornerRadius = radius
            setColor(color)
        }
    }

    fun button(context: Context, label: String, small: Boolean = false): TextView {
        // DÜZELTME 3: Java tarzı ternary (small ? 12f : 14f) yerine Kotlin if/else yazıldı
        return text(context, label, if (small) 12f else 14f, 0xFFFFFFFF.toInt(), true)
    }

    // MainActivity.kt içindeki Ui.toast(...) çağrıları için eklendi
    fun toast(context: Context, message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
}
