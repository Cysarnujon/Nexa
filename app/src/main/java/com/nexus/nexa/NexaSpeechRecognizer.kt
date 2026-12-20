package com.nexus.nexa

import android.content.Context
import android.content.ContextCompat
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Listener para eventos de reconhecimento de fala.
 *
 * A Activity (ou qualquer consumidor) implementa esta interface para
 * receber callbacks de UI e de negócio do [NexaSpeechRecognizer].
 */
interface SpeechRecognitionListener {

    /** O reconhecedor está pronto para começar a capturar áudio. */
    fun onReadyForSpeech()

    /** O usuário começou a falar. */
    fun onBeginningOfSpeech()

    /** Nível de RMS do áudio capturado (em dB). */
    fun onRmsChanged(rmsdB: Float)

    /** Um buffer de áudio foi recebido. */
    fun onBufferReceived(buffer: ByteArray?)

    /** O usuário parou de falar. */
    fun onEndOfSpeech()

    /**
     * Ocorreu um erro durante o reconhecimento.
     *
     * @param error código de erro do [SpeechRecognizer] (ERROR_*)
     * @param message descrição amigável do erro para mostrar ao usuário
     */
    fun onError(error: Int, message: String)

    /** O reconhecedor retornou resultados finais. */
    fun onResults(heard: String)

    /** O reconhecedor retornou resultados parciais (enquanto o usuário ainda fala). */
    fun onPartialResults(partial: String)

    /** Evento genérico do reconhecedor. */
    fun onEvent(eventType: Int, params: Bundle?)
}

/**
 * Encapsula o [SpeechRecognizer] do Android para reconhecimento de voz
 * em português do Brasil.
 *
 * Responsabilidades:
 * - Verificar disponibilidade do reconhecedor no sistema
 * - Criar o SpeechRecognizer (usando componente do sistema, se disponível,
 *   para evitar loop quando o Nexa é o reconhecedor padrão)
 * - Configurar o [RecognitionListener] e delegar eventos para o
 *   [SpeechRecognitionListener] informado
 * - Iniciar/parar a escuta com a intent apropriada (pt-BR, resultados parciais)
 * - Destruir o reconhecedor quando não for mais necessário
 *
 * Não depende de Activity: recebe [Context] nos métodos públicos, adequado
 * para ser usado de qualquer contexto Android.
 */
class NexaSpeechRecognizer private constructor(
    private val context: Context,
    private val listener: SpeechRecognitionListener
) {

    private var recognizer: SpeechRecognizer? = null
    private var isListening = false

    /** Verifica se o reconhecimento de fala está disponível no aparelho. */
    fun isAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(context)

    /** Verifica se o app tem permissão de microfone. */
    fun hasPermission(): Boolean =
        android.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    /** Inicializa o SpeechRecognizer. Deve ser chamado antes de startListening(). */
    fun init() {
        if (recognizer != null) return
        val systemRecognizer = NexaAssistant.systemRecognitionComponent(context)
        recognizer = if (systemRecognizer != null) {
            SpeechRecognizer.createSpeechRecognizer(context, systemRecognizer)
        } else {
            SpeechRecognizer.createSpeechRecognizer(context)
        }
        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                listener.onReadyForSpeech()
            }
            override fun onBeginningOfSpeech() {
                listener.onBeginningOfSpeech()
            }
            override fun onRmsChanged(rmsdB: Float) {
                listener.onRmsChanged(rmsdB)
            }
            override fun onBufferReceived(buffer: ByteArray?) {
                listener.onBufferReceived(buffer)
            }
            override fun onEndOfSpeech() {
                listener.onEndOfSpeech()
            }
            override fun onError(error: Int) {
                val message = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                        "Não entendi nada. Toque no microfone e tente de novo."
                    SpeechRecognizer.ERROR_AUDIO ->
                        "Problema com o microfone. Verifique se outro app não está usando."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                        "Preciso da permissão do microfone para ouvir você."
                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                        "Sem conexão para reconhecer a voz. Verifique a internet."
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                        "O reconhecimento de voz está ocupado. Tente de novo em instantes."
                    SpeechRecognizer.ERROR_CLIENT ->
                        "Reconhecimento cancelado."
                    else -> "Não consegui ouvir (erro $error). Tente de novo."
                }
                listener.onError(error, message)
            }
            override fun onResults(results: Bundle?) {
                val heard = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                listener.onResults(heard)
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                listener.onPartialResults(partial)
            }
            override fun onEvent(eventType: Int, params: Bundle?) {
                listener.onEvent(eventType, params)
            }
        })
    }

    /** Inicia a escuta. Retorna false se não puder iniciar. */
    fun startListening(): Boolean {
        if (!isAvailable() || recognizer == null || isListening) return false
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "pt-BR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        }
        return try {
            recognizer!!.startListening(intent)
            isListening = true
            true
        } catch (e: Exception) {
            isListening = false
            false
        }
    }

    /** Para a escuta. */
    fun stopListening() {
        if (isListening) {
            recognizer?.stopListening()
            isListening = false
        }
    }

    /** Retorna se está escutando no momento. */
    fun isListening(): Boolean = isListening

    /** Libera recursos do reconhecedor. Deve ser chamado no onDestroy. */
    fun destroy() {
        stopListening()
        recognizer?.destroy()
        recognizer = null
    }

    companion object {
        /** Cria e inicializa uma instância de [NexaSpeechRecognizer]. */
        fun create(context: Context, listener: SpeechRecognitionListener): NexaSpeechRecognizer {
            val instance = NexaSpeechRecognizer(context, listener)
            instance.init()
            return instance
        }
    }
}
