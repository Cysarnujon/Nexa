package com.nexus.nexa

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

internal object NexaUi {

    val COLOR_BG = Color.parseColor("#0B1220")
    val COLOR_SURFACE = Color.parseColor("#16233C")
    val COLOR_SURFACE_ALT = Color.parseColor("#1E3050")
    val COLOR_ACCENT = Color.parseColor("#2DD4BF")
    val COLOR_ACCENT_DARK = Color.parseColor("#0F766E")
    val COLOR_TEXT = Color.parseColor("#E8EEF7")
    val COLOR_MUTED = Color.parseColor("#9AA8BE")
    val COLOR_DANGER = Color.parseColor("#F87171")
    val COLOR_LISTENING = Color.parseColor("#F59E0B")

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    fun roundedBg(context: Context, color: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, radiusDp).toFloat()
            setColor(color)
        }

    fun label(
        context: Context,
        text: String,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false
    ): TextView =
        TextView(context).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    fun sectionTitle(context: Context, text: String): TextView =
        label(context, text, 18f, COLOR_ACCENT, bold = true).apply {
            setPadding(0, dp(context, 22), 0, dp(context, 8))
        }

    fun actionButton(context: Context, text: String, accent: Boolean = false): Button =
        Button(context).apply {
            this.text = text
            isAllCaps = false
            textSize = 15f
            setTextColor(if (accent) Color.parseColor("#06251F") else COLOR_TEXT)
            background = roundedBg(
                context,
                if (accent) COLOR_ACCENT else COLOR_SURFACE_ALT,
                12
            )
            setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 10))
        }

    fun textField(context: Context, hint: String): EditText =
        EditText(context).apply {
            this.hint = hint
            setHintTextColor(COLOR_MUTED)
            setTextColor(COLOR_TEXT)
            textSize = 16f
            background = roundedBg(context, COLOR_SURFACE, 12)
            setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12))
            isSingleLine = true
        }

    fun card(context: Context): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, 20).toFloat()
            setColor(COLOR_SURFACE)
            setStroke(dp(context, 1), COLOR_SURFACE_ALT)
        }
        setPadding(dp(context, 18), dp(context, 16), dp(context, 18), dp(context, 16))
    }

    fun cardTitle(context: Context, icon: String, text: String): TextView =
        label(context, "$icon  $text", 18f, COLOR_TEXT, bold = true).apply {
            setPadding(0, 0, 0, dp(context, 10))
        }

    fun iconButton(
        context: Context,
        symbol: String,
        description: String,
        onClick: () -> Unit
    ): TextView =
        TextView(context).apply {
            text = symbol
            textSize = 21f
            gravity = Gravity.CENTER
            setTextColor(COLOR_TEXT)
            contentDescription = description
            background = roundedBg(context, COLOR_SURFACE, 14)
            setOnClickListener { onClick() }
        }

    fun chip(context: Context, text: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            this.text = "“$text”"
            textSize = 13f
            setTextColor(COLOR_TEXT)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(context, 18).toFloat()
                setColor(COLOR_SURFACE)
                setStroke(dp(context, 1), COLOR_SURFACE_ALT)
            }
            setPadding(dp(context, 14), dp(context, 8), dp(context, 14), dp(context, 8))
            setOnClickListener { onClick() }
        }
}
