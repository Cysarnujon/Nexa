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

internal data class NexaNavigationBar(
    val view: LinearLayout,
    val buttons: List<TextView>
)

internal object NexaUi {

    var COLOR_BG = Color.parseColor("#0B1220")
    var COLOR_SURFACE = Color.parseColor("#131F33")
    var COLOR_SURFACE_ALT = Color.parseColor("#1B2A41")
    var COLOR_ACCENT = Color.parseColor("#2DD4BF")
    var COLOR_ACCENT_DARK = Color.parseColor("#0F766E")
    var COLOR_TEXT = Color.parseColor("#F1F5F9")
    var COLOR_MUTED = Color.parseColor("#94A3B8")
    var COLOR_DANGER = Color.parseColor("#F87171")
    var COLOR_LISTENING = Color.parseColor("#F59E0B")
    var COLOR_ON_ACCENT = Color.parseColor("#06251F")
    var COLOR_BORDER = Color.parseColor("#263754")

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    fun roundedBg(
        context: Context,
        color: Int,
        radiusDp: Int,
        strokeColor: Int? = null,
        strokeDp: Int = 0
    ): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, radiusDp).toFloat()
            setColor(color)
            if (strokeColor != null && strokeDp > 0) {
                setStroke(dp(context, strokeDp), strokeColor)
            }
        }

    fun ovalBg(
        context: Context,
        color: Int,
        strokeColor: Int? = null,
        strokeDp: Int = 0
    ): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            if (strokeColor != null && strokeDp > 0) {
                setStroke(dp(context, strokeDp), strokeColor)
            }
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
            setTextColor(if (accent) COLOR_ON_ACCENT else COLOR_TEXT)
            background = roundedBg(
                context,
                if (accent) COLOR_ACCENT else COLOR_SURFACE_ALT,
                16,
                if (accent) null else COLOR_BORDER,
                1
            )
            setMinHeight(dp(context, 48))
            setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 12))
        }

    fun textField(context: Context, hint: String): EditText =
        EditText(context).apply {
            this.hint = hint
            setHintTextColor(COLOR_MUTED)
            setTextColor(COLOR_TEXT)
            textSize = 16f
            background = roundedBg(context, COLOR_SURFACE, 16, COLOR_BORDER, 1)
            setMinHeight(dp(context, 52))
            setPadding(dp(context, 16), dp(context, 14), dp(context, 16), dp(context, 14))
            isSingleLine = true
        }

    fun card(context: Context): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedBg(context, COLOR_SURFACE, 24, COLOR_BORDER, 1)
        setPadding(dp(context, 20), dp(context, 18), dp(context, 20), dp(context, 18))
    }

    fun cardTitle(context: Context, icon: String, text: String): TextView =
        label(context, "$icon  $text", 19f, COLOR_TEXT, bold = true).apply {
            setPadding(0, 0, 0, dp(context, 12))
        }

    fun iconButton(
        context: Context,
        symbol: String,
        description: String,
        onClick: () -> Unit
    ): TextView =
        TextView(context).apply {
            text = symbol
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(COLOR_TEXT)
            contentDescription = description
            background = roundedBg(context, COLOR_SURFACE, 16, COLOR_BORDER, 1)
            setOnClickListener { onClick() }
        }

    fun chip(context: Context, text: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            this.text = "“$text”"
            textSize = 13f
            setTextColor(COLOR_TEXT)
            gravity = Gravity.CENTER
            background = roundedBg(context, COLOR_SURFACE, 20, COLOR_BORDER, 1)
            setPadding(dp(context, 16), dp(context, 10), dp(context, 16), dp(context, 10))
            setOnClickListener { onClick() }
        }

    fun micButton(
        context: Context,
        text: String,
        description: String,
        textSize: Float = 22f,
        bold: Boolean = false,
        onClick: () -> Unit
    ): Button =
        Button(context).apply {
            this.text = text
            this.textSize = textSize
            isAllCaps = false
            setTextColor(COLOR_ON_ACCENT)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            contentDescription = description
            setPadding(0, 0, 0, 0)
            background = ovalBg(context, COLOR_ACCENT)
            setOnClickListener { onClick() }
        }

    fun styleTabButton(context: Context, button: TextView, selected: Boolean) {
        button.setTextColor(if (selected) COLOR_ACCENT else COLOR_MUTED)
        button.background = if (selected) {
            roundedBg(context, COLOR_SURFACE_ALT, 16, COLOR_BORDER, 1)
        } else {
            null
        }
    }

    fun topBar(
        context: Context,
        title: String,
        subtitle: String,
        onMenu: () -> Unit,
        onSettings: () -> Unit,
        onNotifications: () -> Unit
    ): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 16), dp(context, 18), dp(context, 16), dp(context, 6))
            addView(
                iconButton(context, "☰", "Abrir biblioteca de comandos", onMenu),
                LinearLayout.LayoutParams(dp(context, 46), dp(context, 46))
            )
            val titleColumn = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(context, 14), 0, 0, 0)
                addView(label(context, title, 30f, COLOR_ACCENT, bold = true))
                addView(label(context, subtitle, 13f, COLOR_MUTED))
            }
            addView(
                titleColumn,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            addView(
                iconButton(context, "⚙", "Acessibilidade e notificações", onSettings),
                LinearLayout.LayoutParams(dp(context, 46), dp(context, 46))
            )
            addView(
                iconButton(context, "🔔", "Ler notificações", onNotifications),
                LinearLayout.LayoutParams(dp(context, 46), dp(context, 46)).apply {
                    leftMargin = dp(context, 8)
                }
            )
        }

    fun bottomNavigation(
        context: Context,
        tabs: List<Pair<String, String>>,
        onSelect: (Int) -> Unit
    ): NexaNavigationBar {
        val buttons = mutableListOf<TextView>()
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(COLOR_SURFACE)
            setPadding(dp(context, 8), dp(context, 6), dp(context, 8), dp(context, 10))
        }
        tabs.forEachIndexed { index, (icon, name) ->
            val button = TextView(context).apply {
                text = "$icon\n$name"
                textSize = 12f
                gravity = Gravity.CENTER
                contentDescription = "Aba $name"
                setPadding(0, dp(context, 8), 0, dp(context, 6))
                minimumHeight = dp(context, 64)
                setOnClickListener { onSelect(index) }
                styleTabButton(context, this, false)
            }
            buttons += button
            bar.addView(
                button,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
        }
        return NexaNavigationBar(bar, buttons)
    }
}
