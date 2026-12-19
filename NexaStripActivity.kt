package com.nexus.nexa

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Faixa inferior do Nexa: acordar externo (botão flutuante de
 * acessibilidade, segurar volume, widget e tile) abre SÓ esta faixa
 * fina por cima do aplicativo atual — nunca o app inteiro.
 *
 * Herda de [MainActivity] para reutilizar, sem duplicar, o mesmo motor:
 * reconhecimento de voz, [CommandParser], executor de comandos, TTS
 * compartilhado e cliente da TV. A tela completa continua existindo
 * para configurações, pareamento da TV, histórico e biblioteca.
 *
 * Comportamento: abre já ouvindo, mostra o parcial da fala e a
 * resposta curta, executa e some sozinha (1,5–2,5 s conforme o tamanho
 * da resposta), voltando ao aplicativo anterior. X e toque fora
 * fecham; erro mostra o motivo e tocar no microfone tenta de novo.
 * Comandos que abrem outro aplicativo/tela executam e a faixa some;
 * "volta"/"captura a tela" fecham a faixa antes da ação global (ver
 * [MainActivity.globalAction] via serviço de acessibilidade).
 */
class NexaStripActivity : MainActivity() {

    override val stripMode: Boolean = true

    private val stripHandler = Handler(Looper.getMainLooper())
    private var autoFinishRunnable: Runnable? = null
    private var pulseAnimator: ObjectAnimator? = null
    private lateinit var stripRoot: LinearLayout
    private lateinit var openAppButton: Button
    private var awaitingRetry = false
    private var finished = false
    private var micReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        configureStripWindow()
        super.onCreate(savedInstanceState)
        // Entrada deslizando de baixo, curta e discreta.
        stripRoot.translationY = dp(28).toFloat()
        stripRoot.alpha = 0f
        stripRoot.animate()
            .translationY(0f)
            .alpha(1f)
            .setDuration(180)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Acordou de novo com a faixa aberta: cancela o sumiço e ouve.
        cancelAutoFinish()
        awaitingRetry = false
        hideActionButton()
    }

    override fun onDestroy() {
        cancelAutoFinish()
        pulseAnimator?.cancel()
        pulseAnimator = null
        super.onDestroy()
    }

    /**
     * Janela translúcida ancorada embaixo: a faixa ocupa só a parte
     * inferior; o resto da tela continua sendo o aplicativo anterior.
     * FLAG_NOT_TOUCH_MODAL + FLAG_WATCH_OUTSIDE_TOUCH fazem o toque
     * fora chegar como ACTION_OUTSIDE (fecha a faixa) sem bloquear o
     * aplicativo de baixo depois que ela some.
     */
    private fun configureStripWindow() {
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.setDimAmount(0f)
        window.addFlags(
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        )
        window.attributes = window.attributes.apply {
            width = WindowManager.LayoutParams.MATCH_PARENT
            height = WindowManager.LayoutParams.WRAP_CONTENT
            gravity = Gravity.BOTTOM
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_OUTSIDE) {
            closeStrip()
            return true
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onBackPressed() {
        // Voltar do Android fecha só a faixa, sem executar nada no app
        // de baixo (o comando de voz "volta" é outro caminho).
        closeStrip()
    }

    // ------------------------------------------------------------------ UI

    override fun buildUi(): View {
        // Moldura transparente com margens: a faixa flutua sobre o app.
        val frame = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(dp(12), dp(8), dp(12), dp(14))
        }

        stripRoot = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24).toFloat()
                setColor(MainActivity.COLOR_SURFACE)
                setStroke(dp(1), MainActivity.COLOR_SURFACE_ALT)
            }
            elevation = dp(10).toFloat()
            setPadding(dp(14), dp(12), dp(10), dp(12))
            minimumHeight = dp(76)
        }

        // Microfone circular; pulsa enquanto ouve, toca para tentar de novo.
        micButton = Button(this).apply {
            text = "🎤"
            textSize = 22f
            isAllCaps = false
            contentDescription = "Microfone do Nexa"
            setPadding(0, 0, 0, 0)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(MainActivity.COLOR_ACCENT)
            }
            setOnClickListener {
                if (listening) {
                    stopListening()
                } else {
                    retryListening()
                }
            }
        }
        micReady = true
        stripRoot.addView(
            micButton,
            LinearLayout.LayoutParams(dp(52), dp(52))
        )

        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(6), 0)
        }
        heardView = label("Ouvindo… pode falar.", 14f, MainActivity.COLOR_MUTED).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        texts.addView(heardView)
        responseView = label("", 17f, MainActivity.COLOR_TEXT, bold = true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        texts.addView(responseView)
        // Botão de ação contextual (ex.: "Abrir Nexa" sem permissão).
        openAppButton = actionButton("Abrir Nexa", accent = true).apply {
            visibility = View.GONE
            setOnClickListener { openFullApp() }
        }
        texts.addView(
            openAppButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        )
        stripRoot.addView(
            texts,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )

        val closeButton = Button(this).apply {
            text = "✕"
            textSize = 17f
            isAllCaps = false
            contentDescription = "Fechar faixa do Nexa"
            setTextColor(MainActivity.COLOR_MUTED)
            background = ColorDrawable(Color.TRANSPARENT)
            setPadding(0, 0, 0, 0)
            setOnClickListener { closeStrip() }
        }
        stripRoot.addView(
            closeButton,
            LinearLayout.LayoutParams(dp(40), dp(52))
        )

        frame.addView(
            stripRoot,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        )
        return frame
    }

    // ------------------------------------------------------------- estados

    override fun renderListeningState(isListening: Boolean) {
        if (!micReady) return
        (micButton.background as? GradientDrawable)?.setColor(
            if (isListening) MainActivity.COLOR_LISTENING else MainActivity.COLOR_ACCENT
        )
        micButton.text = if (isListening) "👂" else "🎤"
        if (isListening) startPulse() else stopPulse()
    }

    private fun startPulse() {
        if (pulseAnimator?.isRunning == true) return
        pulseAnimator = ObjectAnimator.ofPropertyValuesHolder(
            micButton,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.14f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.14f)
        ).apply {
            duration = 520
            repeatMode = ObjectAnimator.REVERSE
            repeatCount = ObjectAnimator.INFINITE
            start()
        }
    }

    private fun stopPulse() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        if (micReady) {
            micButton.scaleX = 1f
            micButton.scaleY = 1f
        }
    }

    override fun showHeardText(text: String) {
        super.showHeardText(text)
        // Falando/ouvindo de novo: não some no meio.
        if (listening) cancelAutoFinish()
    }

    /**
     * Resposta na faixa: mostra e agenda o sumiço. Respostas
     * intermediárias (record=false, ex.: "Conectando na TV…") não
     * fecham — a resposta final agenda. Erro/permisões têm caminho
     * próprio (tentar de novo / Abrir Nexa) e ficam mais tempo.
     */
    override fun onResponseShown(text: String, speakText: String?, record: Boolean) {
        if (!record) {
            // Intermediárias de verdade não fecham: conectando na TV e
            // pedido de permissão aguardando o diálogo do sistema.
            // Qualquer outra (erro tardio, permissão negada) é final:
            // fica um pouco mais e some, sem prender a faixa aberta.
            if (text.startsWith("Conectando na TV") ||
                text.startsWith("Pensando com a IA") ||
                text.startsWith("Automatizando") ||
                text.startsWith("Preciso da permissão de localização")
            ) return
            scheduleAutoFinish(4_500)
            return
        }
        // Resposta que pede outra frase: deixa dica e mais tempo para
        // tocar no microfone e tentar de novo.
        if (text.startsWith("Ainda não sei") ||
            text.startsWith("Qual aplicativo") ||
            text.startsWith("Para quem") ||
            text.startsWith("O que você quer")
        ) {
            awaitingRetry = true
            showHeardText("Toque no microfone para tentar de novo.")
            hideActionButton()
            scheduleAutoFinish(4_500)
            return
        }
        awaitingRetry = false
        hideActionButton()
        scheduleAutoFinish(autoFinishDelayMs(text))
    }

    override fun onSpeechError(message: String) {
        awaitingRetry = true
        showHeardText("Toque no microfone para tentar de novo.")
        // Erro fica visível um pouco mais, mas não prende a tela.
        scheduleAutoFinish(4_500)
    }

    override fun onSpeechCancelled() {
        awaitingRetry = true
        scheduleAutoFinish(2_500)
    }

    override fun onMicrophonePermissionDenied() {
        showPermissionHelp()
    }

    // -------------------------------------------------------------- ouvir

    override fun startListening() {
        cancelAutoFinish()
        awaitingRetry = false
        if (!hasMicrophonePermission()) {
            // Na faixa, nada de diálogo do sistema por cima do outro
            // app: explica e oferece abrir o Nexa para conceder.
            showPermissionHelp()
            return
        }
        if (!hasSpeechRecognizer()) {
            val message = "Este aparelho não tem reconhecimento de voz disponível. " +
                "Abra o Nexa para digitar o comando."
            showHeardText("Sem reconhecimento de voz neste aparelho.")
            responseView.text = message
            speak(message)
            showActionButton()
            scheduleAutoFinish(5_000)
            return
        }
        hideActionButton()
        super.startListening()
    }

    private fun retryListening() {
        cancelAutoFinish()
        awaitingRetry = false
        responseView.text = ""
        showHeardText("Ouvindo… pode falar.")
        startListening()
    }

    private fun showPermissionHelp() {
        val message = "Preciso da permissão do microfone para ouvir você."
        showHeardText("Microfone sem permissão.")
        responseView.text = message
        speak(message)
        showActionButton()
        // Não some sozinha enquanto a decisão está na tela; X/toque
        // fora fecham. Um teto longo evita faixa esquecida aberta.
        scheduleAutoFinish(12_000)
    }

    private fun showActionButton() {
        if (::openAppButton.isInitialized) openAppButton.visibility = View.VISIBLE
    }

    private fun hideActionButton() {
        if (::openAppButton.isInitialized) openAppButton.visibility = View.GONE
    }

    private fun openFullApp() {
        cancelAutoFinish()
        try {
            startActivity(
                Intent(this, MainActivity::class.java).apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                    )
                    // Já pede o microfone ao abrir a tela completa.
                    putExtra(MainActivity.EXTRA_LISTEN, true)
                }
            )
        } catch (_: Exception) {
            // Sem tela completa acessível, a faixa continua aberta.
            return
        }
        closeStrip()
    }

    // -------------------------------------------------------------- fechar

    override fun finishStripAfterGlobalAction() = closeStrip()

    private fun autoFinishDelayMs(text: String): Long {
        // 1,5 s para resposta curta; até 2,5 s para resposta longa.
        // A voz (TTS compartilhado) continua mesmo após a faixa sumir.
        val extra = (text.length * 12L).coerceAtMost(1_000L)
        return 1_500L + extra
    }

    private fun scheduleAutoFinish(delayMs: Long) {
        cancelAutoFinish()
        val runnable = Runnable { closeStrip() }
        autoFinishRunnable = runnable
        stripHandler.postDelayed(runnable, delayMs)
    }

    private fun cancelAutoFinish() {
        autoFinishRunnable?.let { stripHandler.removeCallbacks(it) }
        autoFinishRunnable = null
    }

    private fun closeStrip() {
        if (finished || isFinishing) return
        finished = true
        cancelAutoFinish()
        stopPulse()
        if (listening) stopListening()
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
