package com.nexus.nexa

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.TextView

/**
 * Padrao dos aplicativos (2026-12-23): personalizacao de fonte e temas
 * preto e branco, morando em Personalizacao.
 *
 * Cuidado aprovado por Fernando: e base padrao, nao apaga o que o app
 * ja tem. O Nexa ja tinha o visual escuro azulado dele; ele continua
 * como opcao "Atual" e e o padrao de quem nunca escolheu (a pagina
 * inicial nao muda sozinha). Preto e Branco entram como opcoes, e a
 * escolha ja feita fica guardada e nao volta pro padrao.
 */
object NexaAparencia {

    private const val PREFS = "nexa"
    private const val KEY_TEMA = "padrao_tema"
    private const val KEY_FONTE = "padrao_fonte"

    const val TEMA_ATUAL = "atual"
    const val TEMA_PRETO = "preto"
    const val TEMA_BRANCO = "branco"
    const val TEMA_AUTOMATICO = "automatico"

    const val FONTE_ATUAL = "atual"
    const val FONTE_BRICOLAGE = "bricolage"

    var fonteNormal: Typeface? = null
        private set
    var fonteNegrito: Typeface? = null
        private set

    fun tema(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_TEMA, TEMA_ATUAL) ?: TEMA_ATUAL

    fun fonte(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_FONTE, FONTE_ATUAL) ?: FONTE_ATUAL

    fun salvarTema(context: Context, tema: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_TEMA, tema).apply()
    }

    fun salvarFonte(context: Context, fonte: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_FONTE, fonte).apply()
    }

    private data class Paleta(
        val bg: String, val surface: String, val surfaceAlt: String,
        val accent: String, val accentDark: String, val onAccent: String,
        val text: String, val muted: String, val danger: String,
        val listening: String, val border: String
    )

    private fun paleta(context: Context): Paleta {
        val noite = (context.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        return when (tema(context)) {
            TEMA_PRETO -> Paleta(
                "#000000", "#101010", "#1E1E1E", "#FFFFFF", "#D4D4D4",
                "#000000", "#FFFFFF", "#A3A3A3", "#F87171", "#F59E0B", "#2A2A2A"
            )
            TEMA_BRANCO -> Paleta(
                "#FFFFFF", "#F4F4F5", "#E4E4E7", "#111111", "#111111",
                "#FFFFFF", "#111111", "#52525B", "#DC2626", "#D97706", "#D4D4D8"
            )
            TEMA_AUTOMATICO -> if (noite) {
                Paleta(
                    "#000000", "#101010", "#1E1E1E", "#FFFFFF", "#D4D4D4",
                    "#000000", "#FFFFFF", "#A3A3A3", "#F87171", "#F59E0B", "#2A2A2A"
                )
            } else {
                Paleta(
                    "#FFFFFF", "#F4F4F5", "#E4E4E7", "#111111", "#111111",
                    "#FFFFFF", "#111111", "#52525B", "#DC2626", "#D97706", "#D4D4D8"
                )
            }
            // Visual que o Nexa ja tinha: continua intocado como padrao.
            else -> Paleta(
                "#0B1220", "#16233C", "#1E3050", "#2DD4BF", "#0F766E",
                "#06251F", "#E8EEF7", "#9AA8BE", "#F87171", "#F59E0B", "#263754"
            )
        }
    }

    /**
     * Aplica tema + fonte nas cores compartilhadas (MainActivity e
     * NexaUi). Chamar antes de montar a tela; trocar a escolha recria
     * a tela para tudo nascer ja na cor/fonte novas.
     */
    fun aplicar(context: Context) {
        val p = paleta(context)
        MainActivity.COLOR_BG = Color.parseColor(p.bg)
        MainActivity.COLOR_SURFACE = Color.parseColor(p.surface)
        MainActivity.COLOR_SURFACE_ALT = Color.parseColor(p.surfaceAlt)
        MainActivity.COLOR_ACCENT = Color.parseColor(p.accent)
        MainActivity.COLOR_ACCENT_DARK = Color.parseColor(p.accentDark)
        MainActivity.COLOR_ON_ACCENT = Color.parseColor(p.onAccent)
        MainActivity.COLOR_TEXT = Color.parseColor(p.text)
        MainActivity.COLOR_MUTED = Color.parseColor(p.muted)
        MainActivity.COLOR_DANGER = Color.parseColor(p.danger)
        MainActivity.COLOR_LISTENING = Color.parseColor(p.listening)

        NexaUi.COLOR_BG = Color.parseColor(p.bg)
        NexaUi.COLOR_SURFACE = Color.parseColor(p.surface)
        NexaUi.COLOR_SURFACE_ALT = Color.parseColor(p.surfaceAlt)
        NexaUi.COLOR_ACCENT = Color.parseColor(p.accent)
        NexaUi.COLOR_ACCENT_DARK = Color.parseColor(p.accentDark)
        NexaUi.COLOR_ON_ACCENT = Color.parseColor(p.onAccent)
        NexaUi.COLOR_TEXT = Color.parseColor(p.text)
        NexaUi.COLOR_MUTED = Color.parseColor(p.muted)
        NexaUi.COLOR_DANGER = Color.parseColor(p.danger)
        NexaUi.COLOR_LISTENING = Color.parseColor(p.listening)
        NexaUi.COLOR_BORDER = Color.parseColor(p.border)

        fonteNormal = null
        fonteNegrito = null
        if (fonte(context) == FONTE_BRICOLAGE) {
            fonteNormal = carregarBricolage(context, negrito = false)
            fonteNegrito = carregarBricolage(context, negrito = true)
        }
    }

    /** Bricolage Grotesque embutida de verdade (assets/fonts). */
    fun carregarBricolage(context: Context, negrito: Boolean): Typeface? =
        try {
            Typeface.createFromAsset(
                context.assets,
                if (negrito) "fonts/bricolage_700.ttf" else "fonts/bricolage_400.ttf"
            )
        } catch (e: Exception) {
            null
        }

    fun typeface(negrito: Boolean): Typeface? =
        if (negrito) fonteNegrito else fonteNormal

    /**
     * Passa a fonte escolhida em todos os textos da tela montada,
     * preservando negrito. Sem escolha de fonte, nao mexe em nada.
     */
    fun aplicarFonteNaArvore(view: View) {
        if (fonteNormal == null && fonteNegrito == null) return
        if (view is TextView) {
            val negrito = view.typeface?.isBold == true
            typeface(negrito)?.let { view.typeface = it }
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) aplicarFonteNaArvore(view.getChildAt(i))
        }
    }
}
