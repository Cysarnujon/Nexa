package com.nexus.nexa

import android.content.Context
import android.content.SharedPreferences
import android.speech.tts.TextToSpeech
import java.util.Locale
import kotlin.jvm.JvmSynchronized

/**
 * Gerenciador de síntese de voz (TTS) do Nexa em português do Brasil.
 *
 * Responsabilidades:
 * - Inicializar o TextToSpeech com idioma pt-BR
 * - Aplicar configurações de velocidade e voz gravadas nas SharedPreferences
 * - Falar textos (fila de reprodução, flush ao falar)
 * - Parar a fala e marcar estado de "falando" para o detetor de palavra-chave
 * - Ciclar entre vozes disponíveis em português offline
 *
 * Não depende de Activity: recebe [Context] nos métodos públicos, adequado
 * para ser chamado de qualquer contexto Android.
 */
object NexaTtsManager {

    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: String? = null
    private var appContext: Context? = null

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences("nexa", Context.MODE_PRIVATE)

    /**
     * Inicializa o TTS. Deve ser chamado uma vez, normalmente no onCreate da Activity.
     * Seguro para múltiplas chamadas (ignora se já inicializado).
     */
    @JvmSynchronized
    fun init(context: Context) {
        appContext = context.applicationContext
        if (tts != null) return
        val appContext = context.applicationContext
        tts = TextToSpeech(appContext) { status ->
            synchronized(this) {
                if (status == TextToSpeech.SUCCESS) {
                    val result = tts?.setLanguage(Locale("pt", "BR"))
                    ready = result != TextToSpeech.LANG_MISSING_DATA &&
                        result != TextToSpeech.LANG_NOT_SUPPORTED
                    if (ready) {
                        applySettingsLocked()
                        pending?.let { speakLocked(it) }
                        pending = null
                    }
                }
            }
        }
    }

    private fun applySettingsLocked() {
        val context = appContext ?: return
        val rate = prefs(context).getFloat("voz_velocidade", 1.0f)
        tts?.setSpeechRate(rate.coerceIn(0.5f, 2.0f))
        val voiceName = prefs(context).getString("voz_nome", null)
        if (voiceName != null) {
            try {
                tts?.voices?.firstOrNull { it.name == voiceName }?.let { tts?.voice = it }
            } catch (_: Exception) {
            }
        }
    }

    fun voiceEnabled(context: Context): Boolean =
        prefs(context).getBoolean("voz_ativada", true)

    @JvmSynchronized
    fun setVoiceEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("voz_ativada", enabled).apply()
        if (!enabled) {
            pending = null
            tts?.stop()
        }
    }

    @JvmSynchronized
    fun adjustRate(context: Context, delta: Float): String {
        val current = prefs(context).getFloat("voz_velocidade", 1.0f)
        val next = (current + delta).coerceIn(0.5f, 2.0f)
        prefs(context).edit().putFloat("voz_velocidade", next).apply()
        tts?.setSpeechRate(next)
        val label = when {
            next <= 0.7f -> "bem devagar"
            next < 0.95f -> "mais devagar"
            next <= 1.1f -> "na velocidade normal"
            next < 1.5f -> "mais rápido"
            else -> "bem rápido"
        }
        return "Pronto, vou falar $label."
    }

    @JvmSynchronized
    fun cycleVoice(context: Context): String {
        val engine = tts ?: return "A voz ainda está inicializando. Tente de novo em instantes."
        val voices = try {
            engine.voices?.filter {
                it.locale?.language == "pt" && !it.isNetworkConnectionRequired
            }?.sortedBy { it.name } ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        if (voices.size < 2) {
            return "Este aparelho só tem uma voz em português instalada, " +
                "então não consigo trocar. Dá para instalar outras vozes " +
                "nas configurações de texto para fala do Android."
        }
        val currentName = prefs(context).getString("voz_nome", null)
        val index = voices.indexOfFirst { it.name == currentName }
        val next = voices[(index + 1) % voices.size]
        try {
            engine.voice = next
        } catch (_: Exception) {
            return "Não consegui trocar a voz neste aparelho."
        }
        prefs(context).edit().putString("voz_nome", next.name).apply()
        return "Troquei a voz. Se não gostar, diga \"mude sua voz\" de novo."
    }

    @JvmSynchronized
    fun speak(text: String) {
        val context = appContext
        if (context != null && !voiceEnabled(context)) return
        if (ready) speakLocked(text) else pending = text
    }

    private fun speakLocked(text: String) {
        // Avisa a escuta da palavra-chave para não acordar com a própria voz.
        appContext?.let {
            NexaWakeWordStore.markTtsSpeaking(
                it, (900L + text.length * 75L).coerceAtMost(20_000L)
            )
        }
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nexa-resposta")
    }

    @JvmSynchronized
    fun stop() {
        pending = null
        tts?.stop()
        appContext?.let { NexaWakeWordStore.clearTtsSpeaking(it) }
    }
}
