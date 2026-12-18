package com.nexus.nexa

import android.Manifest
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.util.Calendar
import java.util.Locale

/**
 * Nexa v1 — assistente pessoal por comandos de regra em pt-BR, sem IA.
 *
 * Activity única, UI 100% programática (sem XML de layout), tema escuro.
 * Fluxo: microfone (SpeechRecognizer pt-BR) ou campo de texto ->
 * [CommandParser.parse] -> executor local (TV Philips/Android TV via
 * [TvRemoteClient], apps, contatos, alarme/timer, buscas, hora/data)
 * -> resposta na tela + voz (TTS pt-BR).
 *
 * Widget e tile de Configurações rápidas abrem esta Activity com o extra
 * [EXTRA_LISTEN] para já começar ouvindo (ver NexaWidget.kt).
 */
class MainActivity : AppCompatActivity() {

    companion object {
        /** Extra booleano: abrir já ouvindo (widget/tile). */
        const val EXTRA_LISTEN = "com.nexus.nexa.EXTRA_OUVIR"

        private const val REQ_RECORD_AUDIO = 1
        private const val REQ_READ_CONTACTS = 2

        private const val PREFS = "nexa"
        private const val KEY_CERT = "tv_cert_b64"
        private const val KEY_PRIVATE = "tv_key_b64"
        private const val KEY_TV_HOST = "tv_host"
        private const val KEY_TV_NAME = "tv_name"
        private const val KEY_TV_PAIRED = "tv_paired"
        private const val KEY_UNKNOWN = "frases_nao_entendidas"

        // Keycodes Android TV (KEYCODE_*).
        private const val KEY_POWER = 26
        private const val KEY_VOLUME_UP = 24
        private const val KEY_VOLUME_DOWN = 25
        private const val KEY_MUTE = 164
        private const val KEY_CHANNEL_UP = 166
        private const val KEY_CHANNEL_DOWN = 167
        private const val KEY_HOME = 3
        private const val KEY_BACK = 4
        private const val KEY_PAUSE = 127
        private const val KEY_PLAY = 126

        private const val MAX_HISTORY = 20
        private const val MAX_UNKNOWN = 50
        private const val MAX_VOLUME_STEPS = 40
        private const val TV_COMMAND_TIMEOUT_MS = 15_000L
        private const val TV_CONNECT_WATCHDOG_MS = 25_000L
        private const val KEY_REPEAT_INTERVAL_MS = 140L

        // Identidade visual Nexa.
        private val COLOR_BG = Color.parseColor("#0B1220")
        private val COLOR_SURFACE = Color.parseColor("#16233C")
        private val COLOR_SURFACE_ALT = Color.parseColor("#1E3050")
        private val COLOR_ACCENT = Color.parseColor("#2DD4BF")
        private val COLOR_ACCENT_DARK = Color.parseColor("#0F766E")
        private val COLOR_TEXT = Color.parseColor("#E8EEF7")
        private val COLOR_MUTED = Color.parseColor("#9AA8BE")
        private val COLOR_DANGER = Color.parseColor("#F87171")
        private val COLOR_LISTENING = Color.parseColor("#F59E0B")
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var prefs: SharedPreferences

    // ---- views -------------------------------------------------------------
    private lateinit var micButton: Button
    private lateinit var heardView: TextView
    private lateinit var responseView: TextView
    private lateinit var typedInput: EditText
    private lateinit var tvStatusView: TextView
    private lateinit var tvConnectButton: Button
    private lateinit var discoveredContainer: LinearLayout
    private lateinit var manualIpInput: EditText
    private lateinit var pairingCodeRow: LinearLayout
    private lateinit var pairingCodeInput: EditText
    private lateinit var forgetTvButton: Button
    private lateinit var historyContainer: LinearLayout
    private lateinit var unknownContainer: LinearLayout

    // ---- voz ---------------------------------------------------------------
    private var speechRecognizer: SpeechRecognizer? = null
    private var listening = false
    private var pendingListenAfterPermission = false
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    // ---- conversa ----------------------------------------------------------
    private var lastHeard: String = ""
    private val history = ArrayDeque<Pair<String, String>>()
    private val unknownPhrases = mutableListOf<String>()

    // ---- TV ----------------------------------------------------------------
    // Callbacks do TvRemoteClient/TvDiscovery vêm de threads de fundo:
    // tudo aqui dentro posta para a UI antes de tocar em views.
    private val tvClient = TvRemoteClient(
        onState = { state ->
            runOnUiThread {
                tvState = state
                if (state == TvConnectionState.CONNECTED ||
                    state == TvConnectionState.ERROR ||
                    state == TvConnectionState.DISCONNECTED
                ) {
                    tvConnecting = false
                }
                renderTvStatus()
            }
        },
        onError = { message ->
            runOnUiThread {
                tvStatusMessage = message
                renderTvStatus()
            }
        },
        onVolume = { runOnUiThread { renderTvStatus() } },
        onPower = { runOnUiThread { renderTvStatus() } }
    )
    private var tvState: TvConnectionState = TvConnectionState.DISCONNECTED
    private var tvConnecting = false
    private var tvConnectAttempt = 0
    private var tvStatusMessage: String? = null
    private var tvDiscovery: TvDiscovery? = null
    private val discoveredTvs = LinkedHashMap<String, String>() // host -> nome

    @Volatile
    private var tvIdentity: TvIdentity? = null
    private val identityWaiters = mutableListOf<(TvIdentity) -> Unit>()
    private var identityGenerating = false

    private var pendingPairHost: String? = null
    private var pendingPairName: String? = null

    /** Comando de TV aguardando a conexão abrir (um por vez, o mais novo). */
    private var pendingTvCommand: NexaCommand? = null
    private var pendingTvHeard: String = ""
    private var pendingTvToken = 0

    private var pendingCallName: String? = null

    // ========================================================================
    // Ciclo de vida
    // ========================================================================

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        loadUnknownPhrases()
        loadOrGenerateIdentity()
        setContentView(buildUi())
        initTextToSpeech()
        initSpeechRecognizer()
        renderHistory()
        renderUnknown()
        renderTvStatus()
        // Conectar é ação única ao abrir (se já pareada) — render nunca conecta.
        if (isTvPaired()) connectTv()
        handleListenExtra(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleListenExtra(intent)
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        speechRecognizer?.destroy()
        speechRecognizer = null
        tts?.stop()
        tts?.shutdown()
        tts = null
        tvDiscovery?.stop()
        tvDiscovery = null
        tvClient.disconnect()
        super.onDestroy()
    }

    /** Widget/tile mandam EXTRA_LISTEN=true: começa a ouvir (com permissão). */
    private fun handleListenExtra(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_LISTEN, false) == true) {
            // Pequeno atraso para a tela/TTS assentarem antes de ouvir.
            mainHandler.postDelayed({ startListening() }, 450)
        }
    }

    // ========================================================================
    // UI programática
    // ========================================================================

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun roundedBg(color: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
        }

    private fun label(text: String, sizeSp: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun sectionTitle(text: String): TextView =
        label(text, 18f, COLOR_ACCENT, bold = true).apply {
            setPadding(0, dp(22), 0, dp(8))
        }

    private fun actionButton(text: String, accent: Boolean = false): Button =
        Button(this).apply {
            this.text = text
            isAllCaps = false
            textSize = 15f
            setTextColor(if (accent) Color.parseColor("#06251F") else COLOR_TEXT)
            background = roundedBg(if (accent) COLOR_ACCENT else COLOR_SURFACE_ALT, 12)
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }

    private fun textField(hint: String): EditText =
        EditText(this).apply {
            this.hint = hint
            setHintTextColor(COLOR_MUTED)
            setTextColor(COLOR_TEXT)
            textSize = 16f
            background = roundedBg(COLOR_SURFACE, 12)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isSingleLine = true
        }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COLOR_BG)
            setPadding(dp(20), dp(24), dp(20), dp(32))
        }

        root.addView(label("Nexa", 36f, COLOR_ACCENT, bold = true))
        root.addView(label("Seu assistente pessoal — toque e fale", 15f, COLOR_MUTED).apply {
            setPadding(0, dp(2), 0, dp(18))
        })

        // Botão grande de microfone.
        micButton = Button(this).apply {
            text = "🎤\nFalar"
            textSize = 22f
            setTextColor(Color.parseColor("#06251F"))
            setTypeface(typeface, Typeface.BOLD)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(COLOR_ACCENT)
            }
            setOnClickListener {
                if (listening) stopListening() else startListening()
            }
        }
        root.addView(micButton, LinearLayout.LayoutParams(dp(150), dp(150)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(16)
        })

        heardView = label("Toque no microfone e diga um comando.", 15f, COLOR_MUTED)
        root.addView(heardView)
        responseView = label("", 19f, COLOR_TEXT, bold = true).apply {
            setPadding(0, dp(6), 0, dp(4))
        }
        root.addView(responseView)

        // Digitar comando (testar sem falar).
        val typedRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        typedInput = textField("Ou digite um comando…").apply {
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    submitTyped()
                    true
                } else {
                    false
                }
            }
        }
        typedRow.addView(typedInput, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        typedRow.addView(actionButton("Enviar", accent = true).apply {
            setOnClickListener { submitTyped() }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(10) })
        root.addView(typedRow)

        // ---- TV ------------------------------------------------------------
        root.addView(sectionTitle("TV Philips / Android TV"))
        tvStatusView = label("", 15f, COLOR_TEXT)
        root.addView(tvStatusView)

        val tvButtonsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        tvButtonsRow.addView(actionButton("Buscar TVs na rede").apply {
            setOnClickListener { startTvDiscovery() }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        tvConnectButton = actionButton("Conectar").apply {
            setOnClickListener { connectTv() }
        }
        tvButtonsRow.addView(tvConnectButton, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ).apply { leftMargin = dp(10) })
        root.addView(tvButtonsRow)

        discoveredContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        root.addView(discoveredContainer)

        val manualRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        manualIpInput = textField("IP da TV (ex.: 192.168.0.10)").apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT
        }
        manualRow.addView(manualIpInput, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        manualRow.addView(actionButton("Parear").apply {
            setOnClickListener {
                val host = manualIpInput.text.toString().trim()
                if (host.isEmpty()) {
                    respond("Digite o IP da TV ou toque em “Buscar TVs na rede”.", record = false)
                } else {
                    startPairing(host, discoveredTvs[host] ?: "TV ($host)")
                }
            }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(10) })
        root.addView(manualRow)

        // Código de pareamento (aparece quando a TV mostra o código).
        pairingCodeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
            visibility = View.GONE
        }
        pairingCodeInput = textField("Código de 6 caracteres da TV").apply {
            // A TV mostra hex maiúsculo; aceitamos qualquer caixa.
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        }
        pairingCodeRow.addView(pairingCodeInput, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        pairingCodeRow.addView(actionButton("Confirmar código", accent = true).apply {
            setOnClickListener { submitPairingCode() }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(10) })
        root.addView(pairingCodeRow)

        forgetTvButton = actionButton("Esquecer TV").apply {
            setTextColor(COLOR_DANGER)
            setOnClickListener { forgetTv() }
        }
        root.addView(forgetTvButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })

        // ---- Histórico ------------------------------------------------------
        root.addView(sectionTitle("Histórico"))
        historyContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(historyContainer)

        // ---- Não entendidas -------------------------------------------------
        root.addView(sectionTitle("Frases não entendidas"))
        root.addView(label(
            "Guarde para ensinar o Nexa depois. Ficam salvas no aparelho.",
            13f, COLOR_MUTED
        ).apply { setPadding(0, 0, 0, dp(8)) })
        unknownContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(unknownContainer)
        root.addView(actionButton("Limpar lista").apply {
            setOnClickListener {
                unknownPhrases.clear()
                saveUnknownPhrases()
                renderUnknown()
            }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        root.addView(label(
            "Exemplos: “liga a TV”, “aumenta o volume”, “abre a Netflix na TV”, " +
                "“abre o WhatsApp”, “liga para Maria”, “alarme para as 7 e meia”, " +
                "“timer de 10 minutos”, “pesquisa receita de bolo”, “que horas são”, “ajuda”.",
            13f, COLOR_MUTED
        ).apply { setPadding(0, dp(24), 0, 0) })

        return ScrollView(this).apply {
            setBackgroundColor(COLOR_BG)
            addView(root)
        }
    }

    // ========================================================================
    // Voz: ouvir (SpeechRecognizer) e falar (TTS)
    // ========================================================================

    private fun initTextToSpeech() {
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val result = tts?.setLanguage(Locale("pt", "BR"))
                ttsReady = result != TextToSpeech.LANG_MISSING_DATA &&
                    result != TextToSpeech.LANG_NOT_SUPPORTED
            }
        }
    }

    private fun speak(text: String) {
        if (!ttsReady) return
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nexa-resposta")
    }

    private fun initSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            speechRecognizer = null
            return
        }
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    setListeningUi(true)
                    heardView.text = "Ouvindo… pode falar."
                }

                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit

                override fun onError(error: Int) {
                    setListeningUi(false)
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
                    // Cancelamento pelo usuário não precisa de resposta falada.
                    if (error == SpeechRecognizer.ERROR_CLIENT) {
                        heardView.text = message
                    } else {
                        respond(message, record = false)
                    }
                }

                override fun onResults(results: Bundle?) {
                    setListeningUi(false)
                    val heard = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (heard.isEmpty()) {
                        respond("Não entendi nada. Toque no microfone e tente de novo.", record = false)
                    } else {
                        executeCommand(heard)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (partial.isNotEmpty()) heardView.text = "Você disse: “$partial”"
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
        }
    }

    private fun setListeningUi(isListening: Boolean) {
        listening = isListening
        micButton.text = if (isListening) "👂\nOuvindo…" else "🎤\nFalar"
        (micButton.background as? GradientDrawable)?.setColor(
            if (isListening) COLOR_LISTENING else COLOR_ACCENT
        )
    }

    private fun startListening() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingListenAfterPermission = true
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_RECORD_AUDIO)
            return
        }
        val recognizer = speechRecognizer
        if (recognizer == null) {
            respond(
                "Este aparelho não tem reconhecimento de voz disponível. " +
                    "Você pode digitar o comando no campo abaixo.",
                record = false
            )
            return
        }
        tts?.stop()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "pt-BR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        }
        try {
            recognizer.startListening(intent)
            setListeningUi(true)
        } catch (e: Exception) {
            setListeningUi(false)
            respond("Não consegui iniciar o microfone: ${e.message}", record = false)
        }
    }

    private fun stopListening() {
        speechRecognizer?.stopListening()
        setListeningUi(false)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED
        when (requestCode) {
            REQ_RECORD_AUDIO -> {
                if (granted && pendingListenAfterPermission) {
                    pendingListenAfterPermission = false
                    startListening()
                } else if (!granted) {
                    pendingListenAfterPermission = false
                    respond(
                        "Sem a permissão do microfone eu não consigo ouvir. " +
                            "Você pode liberar nas configurações do app ou digitar o comando.",
                        record = false
                    )
                }
            }
            REQ_READ_CONTACTS -> {
                val name = pendingCallName
                pendingCallName = null
                if (granted && name != null) {
                    callContact(name)
                } else if (!granted) {
                    respond(
                        "Sem a permissão de contatos eu não consigo achar o número. " +
                            "Você pode liberar nas configurações do app.",
                        record = false
                    )
                }
            }
        }
    }

    // ========================================================================
    // Resposta / histórico / não entendidas
    // ========================================================================

    /**
     * Mostra a resposta na tela, fala (se [speakText] não for nulo) e,
     * salvo [record]=false (avisos intermediários), guarda no histórico.
     * Seguro chamar de qualquer thread.
     */
    private fun respond(
        text: String,
        speakText: String? = text,
        record: Boolean = true,
        heard: String = lastHeard
    ) {
        runOnUiThread {
            responseView.text = text
            if (speakText != null) speak(speakText)
            if (record && heard.isNotBlank()) {
                history.addFirst(heard to text)
                while (history.size > MAX_HISTORY) history.removeLast()
                renderHistory()
            }
        }
    }

    private fun renderHistory() {
        historyContainer.removeAllViews()
        if (history.isEmpty()) {
            historyContainer.addView(label("Nenhum comando ainda.", 14f, COLOR_MUTED))
            return
        }
        for ((heard, answer) in history) {
            historyContainer.addView(label("Você: $heard", 14f, COLOR_MUTED).apply {
                setPadding(0, dp(6), 0, 0)
            })
            historyContainer.addView(label("Nexa: $answer", 15f, COLOR_TEXT))
        }
    }

    private fun loadUnknownPhrases() {
        val raw = prefs.getString(KEY_UNKNOWN, null) ?: return
        try {
            val array = org.json.JSONArray(raw)
            for (i in 0 until array.length()) {
                array.optString(i).takeIf { it.isNotBlank() }?.let { unknownPhrases.add(it) }
            }
        } catch (_: Exception) {
            // Lista corrompida: começa do zero em vez de quebrar a tela.
        }
    }

    private fun saveUnknownPhrases() {
        val array = org.json.JSONArray()
        unknownPhrases.forEach { array.put(it) }
        prefs.edit().putString(KEY_UNKNOWN, array.toString()).apply()
    }

    private fun renderUnknown() {
        unknownContainer.removeAllViews()
        if (unknownPhrases.isEmpty()) {
            unknownContainer.addView(label("Nenhuma frase por enquanto. 🎉", 14f, COLOR_MUTED))
            return
        }
        for (phrase in unknownPhrases) {
            unknownContainer.addView(label("• “$phrase”", 15f, COLOR_TEXT).apply {
                setPadding(0, dp(3), 0, dp(3))
            })
        }
    }

    // ========================================================================
    // Executor de comandos
    // ========================================================================

    private fun submitTyped() {
        val typed = typedInput.text.toString().trim()
        if (typed.isEmpty()) return
        typedInput.text.clear()
        executeCommand(typed)
    }

    private fun executeCommand(raw: String) {
        lastHeard = raw
        heardView.text = "Você disse: “$raw”"
        when (val command = CommandParser.parse(raw)) {
            is NexaCommand.TvPower, is NexaCommand.TvVolumeUp, is NexaCommand.TvVolumeDown,
            is NexaCommand.TvMute, is NexaCommand.TvVolumeSet, is NexaCommand.TvChannelUp,
            is NexaCommand.TvChannelDown, is NexaCommand.TvOpenApp, is NexaCommand.TvHome,
            is NexaCommand.TvBack, is NexaCommand.TvPause, is NexaCommand.TvPlay ->
                executeTvCommand(command)

            is NexaCommand.OpenApp -> openAppByName(command.name)
            is NexaCommand.CallContact -> requestCallContact(command.name)
            is NexaCommand.SetAlarm -> setAlarm(command.hour, command.minute, command.label)
            is NexaCommand.SetTimer -> setTimer(command.seconds, command.label)
            is NexaCommand.WebSearch -> webSearch(command.query)
            is NexaCommand.YoutubeSearch -> youtubeSearch(command.query)
            is NexaCommand.WhatTime -> respond(whatTimeText())
            is NexaCommand.WhatDate -> respond(whatDateText())
            is NexaCommand.WhatDay -> respond(whatDayText())
            is NexaCommand.Help -> respond(
                helpText(),
                speakText = "Eu controlo a TV, abro aplicativos, ligo para contatos, " +
                    "marco alarme e timer, pesquiso na internet e no YouTube e digo " +
                    "a hora e a data. A lista completa está na tela."
            )
            is NexaCommand.Unknown -> {
                registerUnknown(command.original.ifBlank { raw })
                respond(
                    "Ainda não sei fazer isso. Tente algo como “liga a TV”, " +
                        "“abre o WhatsApp”, “alarme para as 7” ou diga “ajuda” " +
                        "para ver o que eu sei. Guardei a frase na lista de não entendidas."
                )
            }
        }
    }

    private fun registerUnknown(phrase: String) {
        val clean = phrase.trim()
        if (clean.isEmpty()) return
        unknownPhrases.remove(clean)
        unknownPhrases.add(0, clean)
        while (unknownPhrases.size > MAX_UNKNOWN) unknownPhrases.removeAt(unknownPhrases.lastIndex)
        saveUnknownPhrases()
        renderUnknown()
    }

    // ---- hora / data / dia --------------------------------------------------

    private fun whatTimeText(): String {
        val now = Calendar.getInstance()
        val hour = now.get(Calendar.HOUR_OF_DAY)
        val minute = now.get(Calendar.MINUTE)
        val hourPart = when (hour) {
            0 -> "meia-noite"
            1 -> "1 hora"
            12 -> "meio-dia"
            else -> "$hour horas"
        }
        val minutePart = when (minute) {
            0 -> " em ponto"
            1 -> " e 1 minuto"
            else -> " e $minute minutos"
        }
        val verb = if (hour == 1) "É" else "São"
        return "Agora $verb $hourPart$minutePart."
    }

    private fun whatDateText(): String {
        val now = Calendar.getInstance()
        val months = arrayOf(
            "janeiro", "fevereiro", "março", "abril", "maio", "junho",
            "julho", "agosto", "setembro", "outubro", "novembro", "dezembro"
        )
        return "Hoje é ${now.get(Calendar.DAY_OF_MONTH)} de " +
            "${months[now.get(Calendar.MONTH)]} de ${now.get(Calendar.YEAR)}."
    }

    private fun whatDayText(): String {
        val days = arrayOf(
            "domingo", "segunda-feira", "terça-feira", "quarta-feira",
            "quinta-feira", "sexta-feira", "sábado"
        )
        val day = days[Calendar.getInstance().get(Calendar.DAY_OF_WEEK) - 1]
        return "Hoje é $day."
    }

    private fun helpText(): String = """
        O que eu sei fazer:
        • TV: “liga/desliga a TV”, “aumenta/diminui o volume”, “volume 20”, “silencia a TV”, “canal para cima/baixo”, “abre a Netflix/YouTube/Prime na TV”, “tela inicial da TV”, “volta na TV”, “pausa/continua na TV”.
        • Celular: “abre o WhatsApp” (qualquer app pelo nome), “liga para Maria”.
        • Tempo: “alarme para as 7 e meia”, “timer de 10 minutos”, “que horas são”, “que dia é hoje”.
        • Busca: “pesquisa receita de bolo”, “procura no YouTube música ao vivo”.
    """.trimIndent()

    // ---- abrir app pelo nome ------------------------------------------------

    private fun openAppByName(name: String) {
        val wanted = CommandParser.normalize(name)
        if (wanted.isBlank()) {
            respond("Qual aplicativo você quer abrir?")
            return
        }
        // Atalhos para telas do sistema que não são "apps" na gaveta.
        val systemIntent: Intent? = when (wanted) {
            "camera" -> Intent(MediaStore.ACTION_IMAGE_CAPTURE)
            "configuracoes", "ajustes" -> Intent(Settings.ACTION_SETTINGS)
            "telefone", "discador" -> Intent(Intent.ACTION_DIAL)
            "mensagens", "sms" -> Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_APP_MESSAGING)
            "relogio" -> Intent(AlarmClock.ACTION_SHOW_ALARMS)
            "contatos", "agenda" -> Intent(
                Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI
            )
            "galeria", "fotos" -> Intent(Intent.ACTION_VIEW).setType("image/*")
            else -> null
        }
        if (systemIntent != null) {
            try {
                startActivity(systemIntent)
                respond("Abrindo ${name.trim()}.")
                return
            } catch (_: ActivityNotFoundException) {
                // Cai para a busca na gaveta de apps abaixo.
            }
        }
        // Casar o nome falado com o rótulo dos apps lançáveis (thread de fundo:
        // consultar o PackageManager pode demorar um pouco).
        Thread {
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val apps = try {
                packageManager.queryIntentActivities(launcherIntent, 0)
            } catch (_: Exception) {
                emptyList()
            }
            var bestPackage: String? = null
            var bestLabel: String? = null
            var bestScore = Int.MAX_VALUE
            for (info in apps) {
                val label = info.loadLabel(packageManager).toString()
                val normalizedLabel = CommandParser.normalize(label)
                val score = when {
                    normalizedLabel == wanted -> 0
                    normalizedLabel.startsWith(wanted) -> 1
                    wanted.startsWith(normalizedLabel) -> 2
                    normalizedLabel.contains(wanted) -> 3
                    wanted.split(' ').all { it.isNotEmpty() && normalizedLabel.contains(it) } -> 4
                    else -> Int.MAX_VALUE
                }
                if (score < bestScore) {
                    bestScore = score
                    bestPackage = info.activityInfo.packageName
                    bestLabel = label
                    if (score == 0) break
                }
            }
            val pkg = bestPackage
            val label = bestLabel
            runOnUiThread {
                val launch = pkg?.let { packageManager.getLaunchIntentForPackage(it) }
                if (launch == null || label == null) {
                    respond("Não achei nenhum aplicativo chamado “${name.trim()}” neste aparelho.")
                } else {
                    try {
                        startActivity(launch)
                        respond("Abrindo $label.")
                    } catch (_: ActivityNotFoundException) {
                        respond("Não consegui abrir o $label.")
                    }
                }
            }
        }.start()
    }

    // ---- ligar para contato ---------------------------------------------------

    private fun requestCallContact(name: String) {
        if (name.isBlank()) {
            respond("Para quem você quer ligar?")
            return
        }
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingCallName = name
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQ_READ_CONTACTS)
            return
        }
        callContact(name)
    }

    private fun callContact(name: String) {
        val wanted = CommandParser.normalize(name)
        Thread {
            var exactName: String? = null
            var exactNumber: String? = null
            var partialName: String? = null
            var partialNumber: String? = null
            try {
                contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER
                    ),
                    null, null, null
                )?.use { cursor ->
                    val nameIdx = cursor.getColumnIndex(
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
                    )
                    val numberIdx = cursor.getColumnIndex(
                        ContactsContract.CommonDataKinds.Phone.NUMBER
                    )
                    while (cursor.moveToNext()) {
                        val displayName = cursor.getString(nameIdx) ?: continue
                        val number = cursor.getString(numberIdx) ?: continue
                        val normalized = CommandParser.normalize(displayName)
                        when {
                            normalized == wanted -> {
                                exactName = displayName
                                exactNumber = number
                                break
                            }
                            partialNumber == null &&
                                (normalized.contains(wanted) || wanted.contains(normalized)) -> {
                                partialName = displayName
                                partialNumber = number
                            }
                        }
                    }
                }
            } catch (_: SecurityException) {
                // Permissão revogada no meio do caminho: trata como não achado.
            }
            val foundName = exactName ?: partialName
            val foundNumber = exactNumber ?: partialNumber
            runOnUiThread {
                if (foundNumber == null || foundName == null) {
                    respond("Não achei “${name.trim()}” nos seus contatos.")
                } else {
                    // ACTION_DIAL: abre o discador já preenchido, sem ligar
                    // sozinho (e sem precisar da permissão CALL_PHONE).
                    try {
                        startActivity(
                            Intent(Intent.ACTION_DIAL, Uri.parse("tel:$foundNumber"))
                        )
                        respond("Abrindo o discador para $foundName. É só tocar em ligar.")
                    } catch (_: ActivityNotFoundException) {
                        respond("Não achei um discador neste aparelho.")
                    }
                }
            }
        }.start()
    }

    // ---- alarme / timer -------------------------------------------------------

    private fun setAlarm(hour: Int, minute: Int, label: String?) {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (!label.isNullOrBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
        }
        val time = "%02d:%02d".format(hour, minute)
        try {
            if (intent.resolveActivity(packageManager) == null) {
                respond("Nenhum aplicativo de relógio aceitou criar o alarme das $time.")
                return
            }
            startActivity(intent)
            respond("Alarme marcado para as $time" + (label?.let { " — $it" } ?: "") + ".")
        } catch (_: ActivityNotFoundException) {
            respond("Nenhum aplicativo de relógio aceitou criar o alarme das $time.")
        }
    }

    private fun setTimer(seconds: Int, label: String?) {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (!label.isNullOrBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
        }
        val description = describeDuration(seconds)
        try {
            if (intent.resolveActivity(packageManager) == null) {
                respond("Nenhum aplicativo de relógio aceitou criar o timer de $description.")
                return
            }
            startActivity(intent)
            respond("Timer de $description iniciado" + (label?.let { " — $it" } ?: "") + ".")
        } catch (_: ActivityNotFoundException) {
            respond("Nenhum aplicativo de relógio aceitou criar o timer de $description.")
        }
    }

    private fun describeDuration(totalSeconds: Int): String {
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        val parts = mutableListOf<String>()
        if (hours > 0) parts.add(if (hours == 1) "1 hora" else "$hours horas")
        if (minutes > 0) parts.add(if (minutes == 1) "1 minuto" else "$minutes minutos")
        if (seconds > 0 || parts.isEmpty()) {
            parts.add(if (seconds == 1) "1 segundo" else "$seconds segundos")
        }
        return parts.joinToString(" e ")
    }

    // ---- buscas ---------------------------------------------------------------

    private fun webSearch(query: String) {
        if (query.isBlank()) {
            respond("O que você quer pesquisar?")
            return
        }
        val searchIntent = Intent(Intent.ACTION_WEB_SEARCH).apply {
            putExtra(SearchManager.QUERY, query)
        }
        try {
            startActivity(searchIntent)
            respond("Pesquisando “$query”.")
        } catch (_: ActivityNotFoundException) {
            try {
                val url = "https://www.google.com/search?q=" + Uri.encode(query)
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                respond("Pesquisando “$query” no navegador.")
            } catch (_: ActivityNotFoundException) {
                respond("Não achei um navegador para pesquisar “$query”.")
            }
        }
    }

    private fun youtubeSearch(query: String) {
        if (query.isBlank()) {
            respond("O que você quer procurar no YouTube?")
            return
        }
        val url = "https://www.youtube.com/results?search_query=" + Uri.encode(query)
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                setPackage("com.google.android.youtube")
            })
            respond("Procurando “$query” no YouTube.")
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                respond("Procurando “$query” no YouTube pelo navegador.")
            } catch (_: ActivityNotFoundException) {
                respond("Não consegui abrir o YouTube nem o navegador.")
            }
        }
    }

    // ========================================================================
    // TV: identidade, descoberta, pareamento, conexão
    // ========================================================================

    private fun isTvPaired(): Boolean = prefs.getBoolean(KEY_TV_PAIRED, false)
    private fun pairedTvHost(): String? = prefs.getString(KEY_TV_HOST, null)
    private fun pairedTvName(): String? = prefs.getString(KEY_TV_NAME, null)

    /**
     * Identidade do cliente (certificado + chave) gerada uma única vez e
     * guardada em Base64 nas prefs — a TV reconhece o Nexa por ela.
     * Geração RSA fora da main thread.
     */
    private fun loadOrGenerateIdentity() {
        val cert = prefs.getString(KEY_CERT, null)
        val key = prefs.getString(KEY_PRIVATE, null)
        if (cert != null && key != null) {
            try {
                tvIdentity = TvIdentity(
                    Base64.decode(cert, Base64.DEFAULT),
                    Base64.decode(key, Base64.DEFAULT)
                )
                return
            } catch (_: IllegalArgumentException) {
                // Base64 corrompido: gera outra identidade (exige parear de novo).
            }
        }
        generateIdentityAsync()
    }

    private fun generateIdentityAsync() {
        if (identityGenerating) return
        identityGenerating = true
        Thread {
            val identity = TvCertificate.generate("Nexa")
            prefs.edit()
                .putString(KEY_CERT, Base64.encodeToString(identity.certificateDer, Base64.NO_WRAP))
                .putString(KEY_PRIVATE, Base64.encodeToString(identity.privateKeyPkcs8, Base64.NO_WRAP))
                .apply()
            tvIdentity = identity
            runOnUiThread {
                identityGenerating = false
                val waiters = identityWaiters.toList()
                identityWaiters.clear()
                waiters.forEach { it(identity) }
            }
        }.apply { isDaemon = true }.start()
    }

    /** Chama [action] na main thread assim que a identidade estiver pronta. */
    private fun withIdentity(action: (TvIdentity) -> Unit) {
        val ready = tvIdentity
        if (ready != null) {
            action(ready)
        } else {
            identityWaiters.add(action)
            generateIdentityAsync()
        }
    }

    private fun startTvDiscovery() {
        discoveredTvs.clear()
        renderDiscovered()
        tvStatusMessage = "Procurando TVs na rede Wi-Fi…"
        renderTvStatus()
        if (tvDiscovery == null) {
            tvDiscovery = TvDiscovery(
                this,
                onFound = { name, host, _ ->
                    runOnUiThread {
                        if (discoveredTvs[host] != name) {
                            discoveredTvs[host] = name
                            renderDiscovered()
                        }
                    }
                },
                onError = { message ->
                    runOnUiThread {
                        tvStatusMessage = message
                        renderTvStatus()
                    }
                }
            )
        }
        tvDiscovery?.start()
    }

    private fun renderDiscovered() {
        discoveredContainer.removeAllViews()
        for ((host, name) in discoveredTvs) {
            val isPairedHere = isTvPaired() && pairedTvHost() == host
            discoveredContainer.addView(actionButton(
                "📺 $name ($host)" + if (isPairedHere) " — já pareada, toque para conectar" else " — toque para parear"
            ).apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setOnClickListener {
                    manualIpInput.setText(host)
                    if (isPairedHere) connectTv() else startPairing(host, name)
                }
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) })
        }
    }

    private fun startPairing(host: String, name: String) {
        if (tvState == TvConnectionState.PAIRING ||
            tvState == TvConnectionState.AWAITING_CODE
        ) {
            respond("Já estou pareando. Digite o código que a TV está mostrando.", record = false)
            return
        }
        pendingPairHost = host
        pendingPairName = name
        tvDiscovery?.stop()
        tvStatusMessage = "Pareando com $name… a TV vai mostrar um código."
        renderTvStatus()
        withIdentity { identity ->
            tvClient.startPairing(
                host = host,
                identity = identity,
                clientName = "Nexa",
                onCodeRequested = {
                    runOnUiThread {
                        pairingCodeRow.visibility = View.VISIBLE
                        pairingCodeInput.text.clear()
                        pairingCodeInput.requestFocus()
                        tvStatusMessage =
                            "Digite o código de 6 caracteres que apareceu na TV."
                        renderTvStatus()
                        respond(
                            "A TV mostrou um código. Digite ele aqui para concluir o pareamento.",
                            record = false
                        )
                    }
                },
                onPaired = {
                    runOnUiThread {
                        val pairedHost = pendingPairHost ?: host
                        val pairedName = pendingPairName ?: name
                        prefs.edit()
                            .putString(KEY_TV_HOST, pairedHost)
                            .putString(KEY_TV_NAME, pairedName)
                            .putBoolean(KEY_TV_PAIRED, true)
                            .apply()
                        pairingCodeRow.visibility = View.GONE
                        tvStatusMessage = null
                        renderDiscovered()
                        renderTvStatus()
                        respond("TV pareada com sucesso! Conectando…", record = false)
                        connectTv()
                    }
                },
                onError = { message ->
                    runOnUiThread {
                        pairingCodeRow.visibility = View.GONE
                        tvStatusMessage = "Falha no pareamento: $message"
                        renderTvStatus()
                        respond(
                            "Não consegui parear com a TV: $message. " +
                                "Confira se ela está ligada e na mesma rede Wi-Fi e tente de novo.",
                            record = false
                        )
                    }
                }
            )
        }
    }

    private fun submitPairingCode() {
        val code = pairingCodeInput.text.toString().trim().uppercase(Locale.ROOT)
        if (code.length != 6) {
            respond("O código da TV tem 6 caracteres. Confira e tente de novo.", record = false)
            return
        }
        if (!tvClient.submitPairingCode(code)) {
            // Código errado não derruba o pareamento: pode digitar de novo.
            respond("Esse código não confere com o da TV. Confira e tente de novo.", record = false)
            pairingCodeInput.text.clear()
        } else {
            tvStatusMessage = "Código aceito, concluindo o pareamento…"
            renderTvStatus()
        }
    }

    /**
     * Conecta na TV pareada. Ação única e protegida: chamadas repetidas
     * enquanto conecta/conectado são ignoradas (sem loop de reconexão);
     * um watchdog destrava se a TV não responder.
     */
    private fun connectTv() {
        val host = pairedTvHost()
        if (!isTvPaired() || host.isNullOrBlank()) {
            tvStatusMessage = "Nenhuma TV pareada ainda."
            renderTvStatus()
            return
        }
        if (tvClient.isConnected || tvConnecting) return
        tvConnecting = true
        tvStatusMessage = null
        renderTvStatus()
        val attempt = ++tvConnectAttempt
        withIdentity { identity ->
            if (attempt != tvConnectAttempt) return@withIdentity
            tvClient.connect(
                host = host,
                identity = identity,
                packageName = packageName,
                onConnected = {
                    runOnUiThread {
                        tvConnecting = false
                        tvStatusMessage = null
                        renderTvStatus()
                        runPendingTvCommand()
                    }
                },
                onError = { message ->
                    runOnUiThread {
                        tvConnecting = false
                        tvStatusMessage = message
                        renderTvStatus()
                        failPendingTvCommand(
                            "Não consegui conectar na TV ($message). " +
                                "Confira se ela está ligada e na mesma rede Wi-Fi."
                        )
                    }
                }
            )
        }
        mainHandler.postDelayed({
            if (attempt == tvConnectAttempt && tvConnecting && !tvClient.isConnected) {
                tvConnecting = false
                tvClient.disconnect()
                tvStatusMessage = "A TV não respondeu à conexão."
                renderTvStatus()
                failPendingTvCommand(
                    "A TV não respondeu. Confira se ela está ligada e na mesma rede Wi-Fi."
                )
            }
        }, TV_CONNECT_WATCHDOG_MS)
    }

    private fun forgetTv() {
        tvConnectAttempt++
        tvConnecting = false
        pendingTvCommand = null
        tvClient.disconnect()
        // A identidade (certificado) fica: parear de novo com a mesma TV
        // continua reconhecido por ela. Só esquecemos qual TV era.
        prefs.edit()
            .remove(KEY_TV_HOST)
            .remove(KEY_TV_NAME)
            .putBoolean(KEY_TV_PAIRED, false)
            .apply()
        pairingCodeRow.visibility = View.GONE
        tvStatusMessage = null
        renderDiscovered()
        renderTvStatus()
        respond("TV esquecida. Para controlar de novo, busque e pareie outra vez.", record = false)
    }

    /** Só desenha o estado — nunca dispara conexão (guarda anti-loop). */
    private fun renderTvStatus() {
        if (!::tvStatusView.isInitialized) return
        val name = pairedTvName()
        val host = pairedTvHost()
        val base = when {
            tvClient.isConnected -> {
                val extras = mutableListOf<String>()
                tvClient.isPoweredOn?.let { extras.add(if (it) "ligada" else "desligada") }
                tvClient.volume?.let {
                    extras.add("volume ${it.level}/${it.max}" + if (it.muted) " (mudo)" else "")
                }
                "Conectada: ${name ?: "TV"} ($host)" +
                    if (extras.isEmpty()) "" else " — " + extras.joinToString(", ")
            }
            tvState == TvConnectionState.PAIRING -> "Pareando…"
            tvState == TvConnectionState.AWAITING_CODE -> "Aguardando o código da TV…"
            tvConnecting || tvState == TvConnectionState.CONNECTING ->
                "Conectando em ${name ?: "TV"} ($host)…"
            isTvPaired() -> "Pareada: ${name ?: "TV"} ($host) — desconectada no momento."
            else -> "Nenhuma TV pareada. Busque na rede ou digite o IP para parear."
        }
        tvStatusView.text = if (tvStatusMessage.isNullOrBlank()) {
            base
        } else {
            "$base\n${tvStatusMessage}"
        }
        tvConnectButton.visibility =
            if (isTvPaired() && !tvClient.isConnected && !tvConnecting) View.VISIBLE else View.GONE
        forgetTvButton.visibility = if (isTvPaired()) View.VISIBLE else View.GONE
    }

    // ========================================================================
    // TV: executar comando (com fila de um comando enquanto conecta)
    // ========================================================================

    private fun executeTvCommand(command: NexaCommand) {
        if (tvClient.isConnected) {
            respond(performTvCommand(command))
            return
        }
        if (!isTvPaired()) {
            respond(
                "Você ainda não pareou uma TV. Na seção “TV Philips / Android TV” " +
                    "aqui da tela, toque em “Buscar TVs na rede” e pareie a sua TV primeiro."
            )
            return
        }
        // Desconectado mas pareado: tenta conectar uma vez e enfileira o
        // comando para executar assim que a sessão abrir (com timeout).
        pendingTvCommand = command
        pendingTvHeard = lastHeard
        val token = ++pendingTvToken
        respond("Conectando na TV…", record = false)
        connectTv()
        mainHandler.postDelayed({
            if (token == pendingTvToken && pendingTvCommand != null) {
                pendingTvCommand = null
                respond(
                    "Não consegui conectar na TV a tempo. Confira se ela está " +
                        "ligada e na mesma rede Wi-Fi e tente de novo.",
                    heard = pendingTvHeard
                )
            }
        }, TV_COMMAND_TIMEOUT_MS)
    }

    private fun runPendingTvCommand() {
        val command = pendingTvCommand ?: return
        pendingTvCommand = null
        pendingTvToken++
        respond(performTvCommand(command), heard = pendingTvHeard)
    }

    private fun failPendingTvCommand(message: String) {
        if (pendingTvCommand == null) return
        pendingTvCommand = null
        pendingTvToken++
        respond(message, heard = pendingTvHeard)
    }

    /** Envia a tecla repetida com respiro entre os toques (a TV perde teclas rápidas demais). */
    private fun sendKeyRepeated(keyCode: Int, times: Int) {
        val count = times.coerceIn(1, MAX_VOLUME_STEPS)
        for (i in 0 until count) {
            if (i == 0) {
                tvClient.sendKey(keyCode)
            } else {
                mainHandler.postDelayed({ tvClient.sendKey(keyCode) }, i * KEY_REPEAT_INTERVAL_MS)
            }
        }
    }

    /** Executa já conectado e devolve a resposta falada. */
    private fun performTvCommand(command: NexaCommand): String = when (command) {
        is NexaCommand.TvPower -> {
            val wanted = command.turnOn
            val current = tvClient.isPoweredOn
            when {
                wanted != null && current == wanted ->
                    if (wanted) "A TV já está ligada." else "A TV já está desligada."
                else -> {
                    tvClient.sendKey(KEY_POWER)
                    when (wanted) {
                        true -> "Ligando a TV."
                        false -> "Desligando a TV."
                        null -> "Alternando a TV (ligar/desligar)."
                    }
                }
            }
        }
        is NexaCommand.TvVolumeUp -> {
            sendKeyRepeated(KEY_VOLUME_UP, command.steps)
            if (command.steps <= 1) "Aumentando o volume da TV."
            else "Aumentando o volume da TV em ${command.steps}."
        }
        is NexaCommand.TvVolumeDown -> {
            sendKeyRepeated(KEY_VOLUME_DOWN, command.steps)
            if (command.steps <= 1) "Diminuindo o volume da TV."
            else "Diminuindo o volume da TV em ${command.steps}."
        }
        is NexaCommand.TvMute -> {
            tvClient.sendKey(KEY_MUTE)
            "Alternando o mudo da TV."
        }
        is NexaCommand.TvVolumeSet -> {
            val volume = tvClient.volume
            if (volume == null) {
                "Ainda não sei o volume atual da TV, então não consigo ajustar " +
                    "para ${command.level}. Tente “aumenta o volume” ou espere " +
                    "uns segundos e peça de novo."
            } else {
                val target = command.level.coerceIn(0, volume.max)
                val diff = target - volume.level
                when {
                    diff == 0 -> "O volume da TV já está em $target."
                    diff > 0 -> {
                        sendKeyRepeated(KEY_VOLUME_UP, diff)
                        "Colocando o volume da TV em $target."
                    }
                    else -> {
                        sendKeyRepeated(KEY_VOLUME_DOWN, -diff)
                        "Colocando o volume da TV em $target."
                    }
                }
            }
        }
        is NexaCommand.TvChannelUp -> {
            sendKeyRepeated(KEY_CHANNEL_UP, command.steps)
            "Canal para cima na TV."
        }
        is NexaCommand.TvChannelDown -> {
            sendKeyRepeated(KEY_CHANNEL_DOWN, command.steps)
            "Canal para baixo na TV."
        }
        is NexaCommand.TvOpenApp -> {
            val (link, displayName) = when (command.app) {
                "netflix" -> "netflix://" to "Netflix"
                "youtube" -> "https://www.youtube.com" to "YouTube"
                "prime" -> "https://app.primevideo.com" to "Prime Video"
                else -> command.app to command.app
            }
            if (tvClient.launchAppLink(link)) {
                "Abrindo $displayName na TV."
            } else {
                "Não consegui abrir o $displayName na TV agora."
            }
        }
        is NexaCommand.TvHome -> {
            tvClient.sendKey(KEY_HOME)
            "Tela inicial da TV."
        }
        is NexaCommand.TvBack -> {
            tvClient.sendKey(KEY_BACK)
            "Voltando na TV."
        }
        is NexaCommand.TvPause -> {
            tvClient.sendKey(KEY_PAUSE)
            "Pausando na TV."
        }
        is NexaCommand.TvPlay -> {
            tvClient.sendKey(KEY_PLAY)
            "Continuando na TV."
        }
        else -> "Esse comando não é da TV."
    }
}
