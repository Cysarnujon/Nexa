package com.nexus.nexa

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

internal data class NexaHomeViews(
    val root: View,
    val micButton: Button,
    val heardView: TextView,
    val responseView: TextView,
    val typedInput: EditText,
    val collapsible: List<View>
)

internal object NexaHomeUi {

    fun build(
        context: Context,
        onMicClick: () -> Unit,
        onSubmit: () -> Unit,
        onShortcut: (String) -> Unit
    ): NexaHomeViews {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(
                NexaUi.dp(context, 20),
                NexaUi.dp(context, 10),
                NexaUi.dp(context, 20),
                NexaUi.dp(context, 14)
            )
        }

        val ring = FrameLayout(context).apply {
            background = NexaUi.ovalBg(
                context,
                Color.TRANSPARENT,
                NexaUi.COLOR_ACCENT_DARK,
                2
            )
        }
        val micButton = NexaUi.micButton(
            context = context,
            text = "🎤\nFALAR",
            description = "Falar com o Nexa",
            textSize = 24f,
            bold = true,
            onClick = onMicClick
        )
        ring.addView(
            micButton,
            FrameLayout.LayoutParams(
                NexaUi.dp(context, 176),
                NexaUi.dp(context, 176),
                Gravity.CENTER
            )
        )
        root.addView(
            ring,
            LinearLayout.LayoutParams(
                NexaUi.dp(context, 204),
                NexaUi.dp(context, 204)
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = NexaUi.dp(context, 18)
            }
        )
        val toqueLabel = NexaUi.label(context, "Toque para falar", 16f, NexaUi.COLOR_MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, NexaUi.dp(context, 14), 0, 0)
        }
        root.addView(toqueLabel)

        val heardView = NexaUi.label(context, "", 14f, NexaUi.COLOR_MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(
                NexaUi.dp(context, 8),
                NexaUi.dp(context, 16),
                NexaUi.dp(context, 8),
                0
            )
        }
        root.addView(heardView)
        val responseView = NexaUi.label(context, "", 18f, NexaUi.COLOR_TEXT, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(
                NexaUi.dp(context, 8),
                NexaUi.dp(context, 4),
                NexaUi.dp(context, 8),
                NexaUi.dp(context, 10)
            )
        }
        root.addView(responseView)

        root.addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))

        val typedRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = NexaUi.roundedBg(
                context,
                NexaUi.COLOR_SURFACE,
                28,
                NexaUi.COLOR_BORDER,
                1
            )
            setPadding(
                NexaUi.dp(context, 16),
                NexaUi.dp(context, 4),
                NexaUi.dp(context, 6),
                NexaUi.dp(context, 4)
            )
        }
        val typedInput = EditText(context).apply {
            hint = "Ou digite um comando…"
            setHintTextColor(NexaUi.COLOR_MUTED)
            setTextColor(NexaUi.COLOR_TEXT)
            textSize = 16f
            background = null
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    onSubmit()
                    true
                } else {
                    false
                }
            }
        }
        typedRow.addView(
            typedInput,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        typedRow.addView(
            NexaUi.iconButton(context, "🎤", "Falar", onMicClick).apply {
                background = null
            },
            LinearLayout.LayoutParams(NexaUi.dp(context, 44), NexaUi.dp(context, 44))
        )
        val sendButton = TextView(context).apply {
            text = "➤"
            textSize = 19f
            gravity = Gravity.CENTER
            setTextColor(NexaUi.COLOR_ON_ACCENT)
            contentDescription = "Enviar comando"
            background = NexaUi.ovalBg(context, NexaUi.COLOR_ACCENT)
            setOnClickListener { onSubmit() }
        }
        typedRow.addView(
            sendButton,
            LinearLayout.LayoutParams(NexaUi.dp(context, 46), NexaUi.dp(context, 46))
        )
        root.addView(
            typedRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val shortcuts = listOf(
            "liga a TV", "aumenta o volume", "abre a Netflix na TV",
            "alarme para 7h", "liga a lanterna", "que horas são"
        )
        val chipScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, NexaUi.dp(context, 12), 0, NexaUi.dp(context, 2))
        }
        val chipRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        shortcuts.forEach { phrase ->
            chipRow.addView(
                NexaUi.chip(context, phrase) { onShortcut(phrase) },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = NexaUi.dp(context, 8) }
            )
        }
        chipScroll.addView(chipRow)
        root.addView(chipScroll)

        return NexaHomeViews(
            root = root,
            micButton = micButton,
            heardView = heardView,
            responseView = responseView,
            typedInput = typedInput,
            collapsible = listOf(ring, toqueLabel)
        )
    }
}
