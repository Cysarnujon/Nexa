package com.nexus.nexa

import android.Manifest
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.Geocoder
import android.location.LocationManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.view.KeyEvent
import android.view.Surface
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
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.AlarmClock
import android.provider.CalendarContract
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
import android.app.AlertDialog
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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
 * Esta classe também é a base compartilhada da faixa inferior
 * ([NexaStripActivity]): reconhecimento de voz, parser, executor, TTS e
 * TV vivem aqui uma única vez. A tela completa é para configurações,
 * pareamento da TV, histórico e biblioteca; acordar externo (botão
 * flutuante, segurar volume, widget e tile) abre só a faixa.
 */
open class MainActivity : AppCompatActivity() {

    /** true somente na faixa inferior; muda UI e fechamento automático. */
    protected open val stripMode: Boolean = false

    companion object {
        /** Extra booleano: abrir já ouvindo (widget/tile). */
        const val EXTRA_LISTEN = "com.nexus.nexa.EXTRA_OUVIR"

        /** Extra: executar esta rotina ao abrir (agendamento disparado). */
        const val EXTRA_ROUTINE_ID = "com.nexus.nexa.EXTRA_ROTINA"

        /** Extra: executar esta ação personalizada ao abrir (automação). */
        const val EXTRA_ACTION_ID = "com.nexus.nexa.EXTRA_ACAO"

        private const val REQ_RECORD_AUDIO = 1
        private const val REQ_READ_CONTACTS = 2
        private const val REQ_LOCATION = 3
        private const val REQ_MUSIC = 4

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
        internal val COLOR_BG = Color.parseColor("#0B1220")
        internal val COLOR_SURFACE = Color.parseColor("#16233C")
        internal val COLOR_SURFACE_ALT = Color.parseColor("#1E3050")
        internal val COLOR_ACCENT = Color.parseColor("#2DD4BF")
        internal val COLOR_ACCENT_DARK = Color.parseColor("#0F766E")
        internal val COLOR_TEXT = Color.parseColor("#E8EEF7")
        internal val COLOR_MUTED = Color.parseColor("#9AA8BE")
        internal val COLOR_DANGER = Color.parseColor("#F87171")
        internal val COLOR_LISTENING = Color.parseColor("#F59E0B")
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var prefs: SharedPreferences

    // ---- views -------------------------------------------------------------
    protected lateinit var micButton: Button
    protected lateinit var heardView: TextView
    protected lateinit var responseView: TextView
    private lateinit var typedInput: EditText
    private lateinit var tvStatusView: TextView
    private lateinit var tvConnectButton: Button
    private lateinit var discoveredContainer: LinearLayout
    private lateinit var manualIpInput: EditText
    private lateinit var pairingCodeRow: LinearLayout
    private lateinit var pairingCodeInput: EditText
    private lateinit var forgetTvButton: Button
    private lateinit var accessibilityStatusView: TextView
    private lateinit var notificationStatusView: TextView
    private lateinit var wakeDiagnosticView: TextView
    private lateinit var historyContainer: LinearLayout
    private lateinit var unknownContainer: LinearLayout
    private var routinesContainer: LinearLayout? = null
    private var actionsContainer: LinearLayout? = null
    private var libraryPane: LinearLayout? = null
    private var actionsPane: LinearLayout? = null
    private var drawerLibraryButton: Button? = null
    private var drawerActionsButton: Button? = null
    private var drawerMenuPane: LinearLayout? = null
    private var drawerHeaderTitle: TextView? = null
    private var drawerHeaderSubtitle: TextView? = null
    /** Partes grandes da home recolhidas com o teclado aberto. */
    private val homeCollapsible = mutableListOf<View>()
    private var memoryContainer: LinearLayout? = null
    private var triggersContainer: LinearLayout? = null
    private var automationsContainer: LinearLayout? = null
    private var suggestionsContainer: LinearLayout? = null
    private var smartHomeContainer: LinearLayout? = null
    private var wakeWordStatusView: TextView? = null
    private var assistantStatusView: TextView? = null
    private var aiStatusView: TextView? = null
    private var aiKeyInput: EditText? = null
    private var aiSwitch: Switch? = null
    private var aiGeminiButton: Button? = null
    private var aiNvidiaButton: Button? = null
    // Estados ✅/⚪ das concessões para abrir a faixa sem toque.
    private val wakeGrantStateViews = mutableMapOf<String, TextView>()
    private var schedulesContainer: LinearLayout? = null

    // ---- voz ---------------------------------------------------------------
    private var speechRecognizer: SpeechRecognizer? = null
    protected var listening = false
    private var pendingListenAfterPermission = false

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

    /** Comandos de TV aguardando a conexão abrir (fila: rotinas encadeiam vários). */
    private val pendingTvCommands = ArrayDeque<NexaCommand>()
    private var pendingTvHeard: String = ""
    private var pendingTvToken = 0

    // ---- rotinas / automação ----------------------------------------------
    private var routines = mutableListOf<NexaRoutine>()
    private var schedules = mutableListOf<NexaSchedule>()
    private var editingRoutineId: String? = null
    private var routineNameInput: EditText? = null
    private var routineStepsInput: EditText? = null
    private var scheduleRoutineSpinner: Spinner? = null
    private var scheduleHourInput: EditText? = null
    private var scheduleMinuteInput: EditText? = null
    private val scheduleDayChips = mutableMapOf<Int, TextView>()
    private val scheduleSelectedDays = mutableSetOf<Int>()
    /**
     * Coleta de respostas durante rotina/ação personalizada (sem falar
     * passo a passo; só o resumo final é falado). Pilha porque rotina
     * pode chamar ação e ação pode chamar rotina.
     */
    private val responseCollectors = ArrayDeque<MutableList<String>>()
    /** Execuções (rotina/ação) em andamento; topo só roda uma por vez. */
    private var activeExecutions = 0
    private var suppressListenOnce = false

    // ---- ações personalizadas (blocos montáveis no APK) --------------------
    private var customActions = mutableListOf<NexaCustomAction>()
    private var editingActionId: String? = null
    private var actionNameInput: EditText? = null
    private var actionStepsInput: EditText? = null
    private var actionImportInput: EditText? = null
    private var visualBlocksContainer: LinearLayout? = null
    private var recordedPathsContainer: LinearLayout? = null

    private var pendingCallName: String? = null
    private var pendingContactAction: String = "call"
    private var pendingSmsMessage: String? = null
    private var flashlightOn = false
    private var pendingMusicQuery: String? = null
    private var pendingMusicList = false
    private var pendingWhatsApp: Triple<String, String, String?>? = null
    // "desliga/reinicia o celular" esperando o "sim" (menu de energia).
    private var pendingPowerAction: String? = null
    private var lastResponseText: String = "" 

    // ========================================================================
    // Ciclo de vida
    // ========================================================================

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        loadUnknownPhrases()
        routines = NexaRoutineStore.loadRoutines(this)
        schedules = NexaRoutineStore.loadSchedules(this)
        customActions = NexaCustomActionStore.load(this)
        // Reagenda tudo ao abrir: cobre permissão de alarme exato recém-
        // concedida e agendamentos criados antes de um reinício.
        NexaRoutineScheduler.scheduleAll(this)
        loadOrGenerateIdentity()
        setContentView(buildUi())
        // Música: "Tocando…" confirmado aparece na tela SEM voz (falar por
        // cima roubaria o foco de áudio e pausaria a música); só erro fala.
        NexaMusicPlayer.onPlaybackEvent = { text, speak ->
            respond(text, speakText = if (speak) text else null, record = false)
        }
        initTextToSpeech()
        initSpeechRecognizer()
        renderHistory()
        renderUnknown()
        renderTvStatus()
        renderServiceStatus()
        // Conectar é ação única ao abrir (se já pareada) — render nunca conecta.
        if (isTvPaired()) connectTv()
        // Palavra de ativação: se estava ligada, volta a escutar ao abrir
        // (cobre boot em que o Android recusou subir o serviço sozinho).
        if (!stripMode) NexaWakeWordStore.startIfEnabled(this)
        handleRoutineExtra(intent)
        handleActionExtra(intent)
        handleWakeCommandExtra(intent)
        handleListenExtra(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleRoutineExtra(intent)
        handleActionExtra(intent)
        handleWakeCommandExtra(intent)
        handleListenExtra(intent)
    }

    override fun onResume() {
        super.onResume()
        // A faixa inferior herda desta tela e pode ter tomado o callback
        // da música; ao voltar para cá, ele aponta de novo para esta tela.
        NexaMusicPlayer.onPlaybackEvent = { text, speak ->
            respond(text, speakText = if (speak) text else null, record = false)
        }
        // Marca primeiro plano para o serviço de acessibilidade saber se
        // o segurar-volume conseguiu trazer o Nexa para a frente.
        // Marcador separado: faixa (stripMode) não marca o app inteiro
        // e vice-versa — quem confere a abertura só aceita a faixa.
        NexaAccessibilityService.logDiag(
            this,
            if (stripMode) NexaAccessibilityService.KEY_STRIP_FOREGROUND
            else NexaAccessibilityService.KEY_MAIN_FOREGROUND,
            true
        )
        NexaAccessibilityService.logDiag(
            this,
            if (stripMode) NexaAccessibilityService.KEY_STRIP_RESUMED_AT
            else NexaAccessibilityService.KEY_MAIN_RESUMED_AT,
            System.currentTimeMillis()
        )
        // Estado dos serviços relido ao voltar das telas do sistema
        // (acessibilidade / acesso a notificações / concessões da
        // palavra-chave para abrir a faixa sem toque).
        if (::accessibilityStatusView.isInitialized) renderServiceStatus()
        if (recordedPathsContainer != null) renderRecordedPaths()
        if (wakeWordStatusView != null) renderWakeWordStatus()
        // Voltou da tela de alarmes exatos: reagenda com a permissão nova.
        if (::prefs.isInitialized) {
            NexaRoutineScheduler.scheduleAll(this)
            if (currentTab == 4) renderSchedules()
        }
    }

    override fun onPause() {
        NexaAccessibilityService.logDiag(
            this,
            if (stripMode) NexaAccessibilityService.KEY_STRIP_FOREGROUND
            else NexaAccessibilityService.KEY_MAIN_FOREGROUND,
            false
        )
        super.onPause()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        speechRecognizer?.destroy()
        speechRecognizer = null
        // TTS é compartilhado (NexaSpeechOutput): a faixa pode sumir
        // enquanto a resposta ainda está sendo falada.
        tvDiscovery?.stop()
        tvDiscovery = null
        tvClient.disconnect()
        super.onDestroy()
    }

    /**
     * EXTRA_LISTEN=true: começa a ouvir (com permissão). Mantido por
     * compatibilidade; a faixa sempre começa ouvindo ao abrir.
     */
    /** Agendamento disparado: executa a rotina em vez de ouvir. */
    private fun handleRoutineExtra(intent: Intent?) {
        val routineId = intent?.getStringExtra(EXTRA_ROUTINE_ID) ?: return
        intent.removeExtra(EXTRA_ROUTINE_ID)
        suppressListenOnce = true
        val routine = routines.firstOrNull { it.id == routineId } ?: return
        mainHandler.postDelayed({ runRoutine(routine) }, 450)
    }

    /** Automação disparada: executa a ação personalizada em vez de ouvir. */
    private fun handleActionExtra(intent: Intent?) {
        val actionId = intent?.getStringExtra(EXTRA_ACTION_ID) ?: return
        intent.removeExtra(EXTRA_ACTION_ID)
        suppressListenOnce = true
        val action = customActions.firstOrNull { it.id == actionId } ?: return
        mainHandler.postDelayed({ runCustomAction(action) }, 450)
    }

    /**
     * Compatibilidade: comando já ouvido depois da palavra de ativação.
     * O detector local atual só reconhece a palavra e abre a faixa
     * ouvindo (EXTRA_LISTEN); este extra não é mais enviado, mas o
     * consumo fica para não quebrar intents antigos.
     */
    private fun handleWakeCommandExtra(intent: Intent?) {
        val command = intent?.getStringExtra(NexaWakeWordStore.EXTRA_WAKE_COMMAND)
            ?.takeIf { it.isNotBlank() } ?: return
        intent.removeExtra(NexaWakeWordStore.EXTRA_WAKE_COMMAND)
        suppressListenOnce = true
        mainHandler.postDelayed({ executeCommand(command) }, 450)
    }

    protected open fun handleListenExtra(intent: Intent?) {
        if (suppressListenOnce) {
            suppressListenOnce = false
            return
        }
        if (intent?.hasExtra(EXTRA_ROUTINE_ID) == true) return
        if (intent?.hasExtra(EXTRA_ACTION_ID) == true) return
        if (intent?.hasExtra(NexaWakeWordStore.EXTRA_WAKE_COMMAND) == true) return
        if (stripMode || intent?.getBooleanExtra(EXTRA_LISTEN, false) == true) {
            // Pequeno atraso para a janela/TTS assentarem antes de ouvir.
            mainHandler.postDelayed({ startListening() }, 350)
        }
    }

    // ========================================================================
    // UI programática
    // ========================================================================

    protected fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    protected fun roundedBg(color: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
        }

    protected fun label(text: String, sizeSp: Float, color: Int, bold: Boolean = false): TextView =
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

    protected fun actionButton(text: String, accent: Boolean = false): Button =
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

    // ---- navegação (abas + menu lateral) -----------------------------------
    private var currentTab = 0 // 0 início, 1 TV, 2 acessibilidade, 3 histórico, 4 rotinas, 5 memória
    private val tabPages = mutableListOf<View>()
    private val tabButtons = mutableListOf<TextView>()
    private var drawerScrim: View? = null
    private var drawerPanel: LinearLayout? = null
    private var drawerOpen = false
    private var libraryContainer: LinearLayout? = null
    private var librarySearchInput: EditText? = null
    private val expandedCategories = mutableSetOf("Android")
    private var installedAppsCache: List<Pair<String, String>>? = null

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(20).toFloat()
            setColor(COLOR_SURFACE)
            setStroke(dp(1), COLOR_SURFACE_ALT)
        }
        setPadding(dp(18), dp(16), dp(18), dp(16))
    }

    private fun cardTitle(icon: String, text: String): TextView =
        label("$icon  $text", 18f, COLOR_TEXT, bold = true).apply {
            setPadding(0, 0, 0, dp(10))
        }

    private fun iconButton(symbol: String, description: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = symbol
            textSize = 21f
            gravity = Gravity.CENTER
            setTextColor(COLOR_TEXT)
            contentDescription = description
            background = roundedBg(COLOR_SURFACE, 14)
            setOnClickListener { onClick() }
        }

    private fun chip(text: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            this.text = "“$text”"
            textSize = 13f
            setTextColor(COLOR_TEXT)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(COLOR_SURFACE)
                setStroke(dp(1), COLOR_SURFACE_ALT)
            }
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { onClick() }
        }

    /**
     * Tela completa reorganizada (mockups do Fernando): home limpa só com
     * botão grande FALAR, barra de digitar estilo chat e atalhos; TV,
     * Acessibilidade e Histórico em abas próprias na barra inferior;
     * menu lateral esquerdo (☰) com a Biblioteca de comandos.
     * A faixa inferior tem UI própria e não passa por aqui.
     */
    protected open fun buildUi(): View {
        tabPages.clear()
        tabButtons.clear()

        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COLOR_BG)
        }

        // ---- topo: menu lateral, título, engrenagem e sino ----------------
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(6))
        }
        topBar.addView(
            iconButton("☰", "Abrir biblioteca de comandos") { openDrawer() },
            LinearLayout.LayoutParams(dp(46), dp(46))
        )
        val titleColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
        }
        titleColumn.addView(label("〰 Nexa", 30f, COLOR_ACCENT, bold = true))
        titleColumn.addView(
            label("Seu assistente pessoal — toque e fale", 13f, COLOR_MUTED)
        )
        topBar.addView(
            titleColumn,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        topBar.addView(
            iconButton("⚙", "Acessibilidade e notificações") { selectTab(2) },
            LinearLayout.LayoutParams(dp(46), dp(46))
        )
        topBar.addView(
            iconButton("🔔", "Ler notificações") { executeCommand("lê as notificações") },
            LinearLayout.LayoutParams(dp(46), dp(46)).apply { leftMargin = dp(8) }
        )
        shell.addView(topBar)

        // ---- páginas das abas ----------------------------------------------
        val pages = android.widget.FrameLayout(this)
        val homePage = buildHomePage()
        val tvPage = buildTvPage()
        val accessPage = buildAccessibilityPage()
        val historyPage = buildHistoryPage()
        val routinesPage = buildRoutinesPage()
        val memoryPage = buildMemoryPage()
        tabPages.addAll(listOf(homePage, tvPage, accessPage, historyPage, routinesPage, memoryPage))
        tabPages.forEach { pages.addView(it) }
        shell.addView(
            pages,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )

        // ---- barra de navegação inferior ------------------------------------
        val bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(COLOR_SURFACE)
            setPadding(dp(8), dp(6), dp(8), dp(10))
        }
        val tabs = listOf(
            "⌂" to "Início",
            "📺" to "TV",
            "♿" to "Acessibilidade",
            "🕘" to "Histórico",
            "🔁" to "Rotinas",
            "🧠" to "Memória"
        )
        tabs.forEachIndexed { index, (icon, name) ->
            val button = TextView(this).apply {
                text = "$icon\n$name"
                textSize = 12f
                gravity = Gravity.CENTER
                contentDescription = "Aba $name"
                setPadding(0, dp(6), 0, dp(4))
                setOnClickListener { selectTab(index) }
            }
            tabButtons.add(button)
            bottomBar.addView(
                button,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
        }
        shell.addView(bottomBar)
        selectTab(0)

        // ---- menu lateral (drawer feito à mão, sem dependência nova) -------
        val frame = android.widget.FrameLayout(this).apply {
            setBackgroundColor(COLOR_BG)
        }
        frame.addView(
            shell,
            android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        val scrim = View(this).apply {
            setBackgroundColor(Color.argb(150, 0, 0, 0))
            visibility = View.GONE
            setOnClickListener { closeDrawer() }
        }
        drawerScrim = scrim
        frame.addView(
            scrim,
            android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        val drawer = buildDrawer()
        drawerPanel = drawer
        val drawerWidth = (resources.displayMetrics.widthPixels * 0.86f).toInt()
            .coerceAtMost(dp(380))
        frame.addView(
            drawer,
            android.widget.FrameLayout.LayoutParams(
                drawerWidth,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.START
            )
        )
        drawer.translationX = -drawerWidth.toFloat()
        drawer.visibility = View.GONE
        // Teclado (IME): com targetSdk novo a janela é edge-to-edge e o
        // adjustResize sozinho não empurra mais o conteúdo — a barra de
        // digitar ficava embaixo do teclado. Aplicar o inset do IME como
        // padding inferior do shell inteiro (home, abas e menu lateral)
        // faz tudo subir e a barra ficar visível acima do teclado.
        ViewCompat.setOnApplyWindowInsetsListener(frame) { view, insets ->
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(0, 0, 0, maxOf(ime.bottom, bars.bottom))
            val keyboardOpen = ime.bottom > 0
            homeCollapsible.forEach {
                it.visibility = if (keyboardOpen) View.GONE else View.VISIBLE
            }
            insets
        }
        return frame
    }

    private fun selectTab(index: Int) {
        currentTab = index
        tabPages.forEachIndexed { i, page ->
            page.visibility = if (i == index) View.VISIBLE else View.GONE
        }
        tabButtons.forEachIndexed { i, button ->
            button.setTextColor(if (i == index) COLOR_ACCENT else COLOR_MUTED)
            button.background = if (i == index) {
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(14).toFloat()
                    setColor(COLOR_SURFACE_ALT)
                }
            } else {
                null
            }
        }
        if (index == 2) {
            renderServiceStatus()
            renderWakeWordStatus()
            renderAiStatus()
        }
        if (index == 1) renderTvStatus()
        if (index == 3) {
            renderHistory()
            renderUnknown()
        }
        if (index == 4) {
            renderRoutines()
            renderSchedules()
            renderTriggers()
            renderAutomations()
            renderSuggestions()
        }
        if (index == 5) renderMemory()
    }

    override fun onBackPressed() {
        when {
            drawerOpen -> closeDrawer()
            currentTab != 0 && !stripMode -> selectTab(0)
            else -> super.onBackPressed()
        }
    }

    // ---- aba Início (home limpa) --------------------------------------------

    private fun buildHomePage(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(10), dp(20), dp(14))
        }

        // Botão grande circular com anel, como nos mockups.
        val ring = android.widget.FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke(dp(2), COLOR_ACCENT_DARK)
            }
        }
        micButton = Button(this).apply {
            text = "🎤\nFALAR"
            textSize = 24f
            isAllCaps = false
            setTextColor(Color.parseColor("#06251F"))
            setTypeface(typeface, Typeface.BOLD)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(COLOR_ACCENT)
            }
            contentDescription = "Falar com o Nexa"
            setOnClickListener {
                if (listening) stopListening() else startListening()
            }
        }
        ring.addView(
            micButton,
            android.widget.FrameLayout.LayoutParams(dp(176), dp(176), Gravity.CENTER)
        )
        homeCollapsible.clear()
        homeCollapsible.add(ring)
        root.addView(
            ring,
            LinearLayout.LayoutParams(dp(204), dp(204)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(18)
            }
        )
        val toqueLabel = label("Toque para falar", 16f, COLOR_MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
        }
        homeCollapsible.add(toqueLabel)
        root.addView(toqueLabel)

        // Resposta discreta acima da barra de digitar.
        heardView = label("", 14f, COLOR_MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(16), dp(8), 0)
        }
        root.addView(heardView)
        responseView = label("", 18f, COLOR_TEXT, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(4), dp(8), dp(10))
        }
        root.addView(responseView)

        val spacer = View(this)
        root.addView(spacer, LinearLayout.LayoutParams(1, 0, 1f))

        // Barra de digitar estilo chat: campo + microfone + enviar.
        val typedRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(28).toFloat()
                setColor(COLOR_SURFACE)
                setStroke(dp(1), COLOR_SURFACE_ALT)
            }
            setPadding(dp(16), dp(4), dp(6), dp(4))
        }
        typedInput = EditText(this).apply {
            hint = "Ou digite um comando…"
            setHintTextColor(COLOR_MUTED)
            setTextColor(COLOR_TEXT)
            textSize = 16f
            background = null
            isSingleLine = true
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
        typedRow.addView(
            typedInput,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        typedRow.addView(
            iconButton("🎤", "Falar") {
                if (listening) stopListening() else startListening()
            }.apply { background = null },
            LinearLayout.LayoutParams(dp(44), dp(44))
        )
        val sendButton = TextView(this).apply {
            text = "➤"
            textSize = 19f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#06251F"))
            contentDescription = "Enviar comando"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(COLOR_ACCENT)
            }
            setOnClickListener { submitTyped() }
        }
        typedRow.addView(sendButton, LinearLayout.LayoutParams(dp(46), dp(46)))
        root.addView(
            typedRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        // Atalhos de comando abaixo da barra, acima da navegação inferior.
        val shortcuts = listOf(
            "liga a TV", "aumenta o volume", "abre a Netflix na TV",
            "alarme para 7h", "liga a lanterna", "que horas são"
        )
        val chipScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(12), 0, dp(2))
        }
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        shortcuts.forEach { phrase ->
            chipRow.addView(
                chip(phrase) { executeCommand(phrase) },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(8) }
            )
        }
        chipScroll.addView(chipRow)
        root.addView(chipScroll)
        return root
    }

    // ---- aba TV --------------------------------------------------------------

    private fun buildTvPage(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(28))
        }
        val tvCard = card()
        tvCard.addView(cardTitle("📺", "TV Philips / Android TV"))
        tvStatusView = label("", 15f, COLOR_TEXT)
        tvCard.addView(tvStatusView)

        val tvButtonsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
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
        tvCard.addView(tvButtonsRow)

        discoveredContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        tvCard.addView(discoveredContainer)

        val manualRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        manualIpInput = textField("IP da TV (ex.: 192.168.0.10)")
        manualRow.addView(manualIpInput, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        manualRow.addView(actionButton("Parear", accent = true).apply {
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
        tvCard.addView(manualRow)

        pairingCodeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
            visibility = View.GONE
        }
        pairingCodeInput = textField("Código de 6 caracteres da TV").apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        }
        pairingCodeRow.addView(pairingCodeInput, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        pairingCodeRow.addView(actionButton("Confirmar código", accent = true).apply {
            setOnClickListener { submitPairingCode() }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(10) })
        tvCard.addView(pairingCodeRow)

        forgetTvButton = actionButton("Esquecer TV").apply {
            setTextColor(COLOR_DANGER)
            setOnClickListener { forgetTv() }
        }
        tvCard.addView(forgetTvButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })
        root.addView(tvCard)

        root.addView(label(
            "Depois de parear, fale “liga a TV”, “aumenta o volume”, " +
                "“abre a Netflix na TV”, “pausa” e “continua”.",
            13f, COLOR_MUTED
        ).apply { setPadding(dp(4), dp(16), dp(4), 0) })
        return ScrollView(this).apply { addView(root) }
    }

    // ---- aba Acessibilidade ---------------------------------------------------

    private fun buildAccessibilityPage(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(28))
        }
        val accessCard = card()
        accessCard.addView(cardTitle("♿", "Acessibilidade e Notificações"))
        accessCard.addView(label(
            "Opcionais, ligados uma vez nas telas do Android. Acessibilidade " +
                "libera o botão flutuante, segurar o botão de volume para " +
                "acordar o Nexa (tela ligada) e comandos como “volta”, " +
                "“tela inicial”, “captura a tela” e “bloqueia a tela”. " +
                "Acesso a notificações libera “lê as notificações” e " +
                "“limpa as notificações” — lidas só em voz, nada gravado.",
            13f, COLOR_MUTED
        ).apply { setPadding(0, 0, 0, dp(12)) })

        fun statusRow(title: String): Pair<LinearLayout, TextView> {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
            }
            row.addView(
                label(title, 16f, COLOR_TEXT),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            val state = label("", 15f, COLOR_MUTED)
            row.addView(state)
            return row to state
        }
        val (accessRow, accessState) = statusRow("Acessibilidade")
        accessibilityStatusView = accessState
        accessCard.addView(accessRow)
        val (notifRow, notifState) = statusRow("Acesso a notificações")
        notificationStatusView = notifState
        accessCard.addView(notifRow)

        val serviceButtonsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        serviceButtonsRow.addView(actionButton("Ligar acessibilidade").apply {
            setOnClickListener { openAccessibilitySettings() }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        serviceButtonsRow.addView(actionButton("Permitir notificações").apply {
            setOnClickListener { openNotificationAccessSettings() }
        }, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ).apply { leftMargin = dp(10) })
        accessCard.addView(serviceButtonsRow)

        // Autonomia por mapeamento: apps que o Nexa usa sozinho.
        accessCard.addView(label(
            "🤖 Autonomia nos seus apps", 17f, COLOR_TEXT, bold = true
        ).apply { setPadding(0, dp(20), 0, dp(6)) })
        accessCard.addView(label(
            "Com a acessibilidade ligada, o Nexa executa tarefas dentro " +
                "do Google Agenda, do Relógio, do Google Keep e do " +
                "YouTube tocando nos botões pelo nome — sem depender " +
                "de IA. Ex.: “cria um evento dentista amanhã às 15 na " +
                "agenda”, “anota no Keep comprar leite”, “inicia o " +
                "cronômetro”, “busca Gusttavo Lima no YouTube e toca " +
                "o primeiro resultado”. Também dá para ensinar: “grava " +
                "um caminho chamado teste”, toque nos botões do app e " +
                "diga “para de gravar o caminho”. Para parar uma " +
                "automação: “cancela a automação” ou o botão abaixo.",
            13f, COLOR_MUTED
        ))
        val automationButtonsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        automationButtonsRow.addView(actionButton("Cancelar automação").apply {
            setOnClickListener {
                appAutomation(
                    NexaAppTask("", NexaAppMaps.CANCEL), "cancelar automação"
                )
            }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        automationButtonsRow.addView(actionButton("Parar gravação").apply {
            setOnClickListener {
                appAutomation(
                    NexaAppTask("", NexaAppMaps.RECORD_STOP),
                    "para de gravar o caminho"
                )
            }
        }, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ).apply { leftMargin = dp(10) })
        accessCard.addView(automationButtonsRow)

        // Caminhos gravados: listar, executar e editar passo a passo
        // (trocar nome/texto, inserir espera/digitação/condição,
        // apagar e reordenar) sem gravar de novo.
        accessCard.addView(label(
            "🛤️ Caminhos gravados", 16f, COLOR_TEXT, bold = true
        ).apply { setPadding(0, dp(16), 0, dp(4)) })
        accessCard.addView(label(
            "Toque em “Editar passos” para ajustar um caminho: trocar " +
                "o nome do botão ou o texto digitado, inserir espera, " +
                "digitação ou “se aparecer X, toca; senão, volta”, " +
                "apagar e reordenar passos.",
            13f, COLOR_MUTED
        ))
        recordedPathsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        accessCard.addView(recordedPathsContainer)
        renderRecordedPaths()

        // Assistente padrão do Android: gesto/botão do sistema abre a
        // mesma faixa já ouvindo. Quem escolhe é o Fernando na tela
        // do sistema; sem root nenhum app se impõe como padrão.
        accessCard.addView(label(
            "🎙️ Assistente padrão do Android", 17f, COLOR_TEXT, bold = true
        ).apply { setPadding(0, dp(20), 0, dp(6)) })
        accessCard.addView(label(
            "Se o Nexa for o app de assistência digital padrão, o " +
                "gesto/botão de assistente do aparelho (deslizar do " +
                "canto, segurar o botão inicial ou o de energia — " +
                "depende do fabricante), inclusive com a tela " +
                "bloqueada, abre a mesma faixa inferior já ouvindo, " +
                "igual à bolinha flutuante. Quem escolhe é você, na " +
                "tela do sistema: Configurações → Apps → Apps padrão " +
                "→ App de assistência digital → Nexa. Sem root eu não " +
                "consigo me colocar como padrão sozinho — o botão " +
                "abaixo só abre a tela certa. E se eu não for o " +
                "padrão, nada quebra: bolinha, palavra “Nexa”, " +
                "segurar volume, widget e tile continuam iguais.",
            13f, COLOR_MUTED
        ))
        val (assistantRow, assistantState) = statusRow("Assistente padrão")
        assistantStatusView = assistantState
        accessCard.addView(assistantRow)
        accessCard.addView(actionButton(
            "Escolher o Nexa como assistente", accent = true
        ).apply {
            setOnClickListener { openAssistantSettings() }
        }.apply { setPadding(0, dp(10), 0, 0) })

        // Palavra de ativação "Nexa" (escuta contínua, desligada por padrão).
        accessCard.addView(label(
            "🎙️ Palavra de ativação “Nexa”", 17f, COLOR_TEXT, bold = true
        ).apply { setPadding(0, dp(20), 0, dp(6)) })
        accessCard.addView(label(
            "É o único caminho de ativação por palavra: um detector " +
                "local e offline (sherpa-onnx, dentro do próprio APK), " +
                "sem loop do reconhecedor do Android e sem segundo " +
                "interruptor. Ligado, ele escuta o tempo todo e acorda " +
                "ao ouvir “Nexa”, “ei Nexa” ou “ok Nexa” — sem tocar no " +
                "celular e sem mandar áudio para a nuvem nesta etapa. " +
                "Ele só pega a palavra: a faixa abre já ouvindo o " +
                "comando, então em “Nexa, liga a TV” fale a palavra e " +
                "em seguida o comando. " +
                "Aviso honesto: o modelo é de fonemas em inglês, então " +
                "pode falhar com sotaque/pronúncia ou acordar sem querer " +
                "(ajuste a sensibilidade abaixo); microfone + CPU " +
                "contínuos ainda gastam bateria, bem menos que o antigo " +
                "reconhecedor do Android em loop, e o APK ficou maior " +
                "por causa da biblioteca e do modelo. Nós não gravamos " +
                "áudio. Desligue quando não precisar.",
            13f, COLOR_MUTED
        ))
        val wakeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        wakeRow.addView(
            label("Escutar “Nexa”", 16f, COLOR_TEXT),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        wakeRow.addView(Switch(this).apply {
            isChecked = NexaWakeWordStore.isEnabled(this@MainActivity)
            setOnCheckedChangeListener { _, checked -> setWakeWordEnabled(checked) }
        })
        accessCard.addView(wakeRow)
        val pauseRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        pauseRow.addView(
            label("Pausar com a tela apagada (economiza bateria)", 14f, COLOR_TEXT),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        pauseRow.addView(Switch(this).apply {
            isChecked = NexaWakeWordStore.pauseWhenScreenOff(this@MainActivity)
            setOnCheckedChangeListener { _, checked ->
                NexaWakeWordStore.setPauseWhenScreenOff(this@MainActivity, checked)
                NexaWakeWordStore.refresh(this@MainActivity)
                renderWakeWordStatus()
            }
        })
        accessCard.addView(pauseRow)
        // Sensibilidade do detector local: 3 níveis (threshold do
        // sherpa-onnx; maior sensibilidade acorda mais fácil e também
        // acorda sem querer com mais facilidade).
        accessCard.addView(label(
            "Sensibilidade", 14f, COLOR_TEXT
        ).apply { setPadding(0, dp(10), 0, dp(6)) })
        val sensitivityRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val sensitivityButtons = mutableListOf<Button>()
        fun renderSensitivityButtons() {
            val current = NexaWakeWordStore.sensitivity(this@MainActivity)
            sensitivityButtons.forEachIndexed { index, button ->
                val selected = index == current
                button.background = roundedBg(
                    if (selected) COLOR_ACCENT else COLOR_SURFACE_ALT, 12
                )
                button.setTextColor(
                    if (selected) Color.parseColor("#06251F") else COLOR_TEXT
                )
            }
        }
        NexaWakeWordConfig.SENSITIVITY_LABELS.forEachIndexed { level, text ->
            val button = actionButton(text).apply {
                setOnClickListener {
                    NexaWakeWordStore.setSensitivity(this@MainActivity, level)
                    // Recria o detector com o novo threshold, se ligado.
                    NexaWakeWordStore.refresh(this@MainActivity)
                    renderSensitivityButtons()
                    renderWakeWordStatus()
                }
            }
            sensitivityButtons.add(button)
            sensitivityRow.addView(
                button,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { if (level > 0) leftMargin = dp(8) }
            )
        }
        renderSensitivityButtons()
        accessCard.addView(sensitivityRow)

        // Concessões de uma vez para a faixa abrir SOZINHA já ouvindo.
        // Sem elas o Android/fabricante barra a abertura em segundo
        // plano e sobra só notificação para tocar — que não é o
        // comportamento esperado. Caminho principal: acessibilidade
        // OU aparecer sobre outros apps; o resto ajuda/completa.
        accessCard.addView(label(
            "Para abrir sem tocar em nada", 14f, COLOR_TEXT, bold = true
        ).apply { setPadding(0, dp(16), 0, dp(4)) })
        accessCard.addView(label(
            "Ligue uma vez nas telas do Android. Para a faixa abrir " +
                "sozinha já ouvindo, basta UM dos dois primeiros: " +
                "acessibilidade ligada ou “aparecer sobre outros apps”. " +
                "Tela cheia ajuda com o celular bloqueado, notificações " +
                "são a reserva silenciosa e bateria sem restrição evita " +
                "o Android matar a escuta.",
            13f, COLOR_MUTED
        ))
        fun grantRow(key: String, title: String, buttonText: String, open: () -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
            }
            row.addView(
                label(title, 14f, COLOR_TEXT),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            val state = label("", 14f, COLOR_MUTED).apply {
                setPadding(dp(8), 0, dp(8), 0)
            }
            wakeGrantStateViews[key] = state
            row.addView(state)
            row.addView(actionButton(buttonText).apply {
                setOnClickListener { open() }
            })
            accessCard.addView(row)
        }
        grantRow("acessibilidade", "Acessibilidade do Nexa", "Ligar") {
            openAccessibilitySettings()
        }
        grantRow("sobreposicao", "Aparecer sobre outros apps", "Permitir") {
            openOverlaySettings()
        }
        grantRow("tela_cheia", "Notificações em tela cheia", "Permitir") {
            openFullScreenIntentSettings()
        }
        grantRow("notificacoes", "Notificações do Nexa", "Permitir") {
            openAppNotificationSettings()
        }
        grantRow("bateria", "Bateria sem restrição", "Permitir") {
            openBatteryOptimizationSettings()
        }

        // Teste na tela: escuta 10 s mostrando nível do microfone e se
        // detectou, sem sair do app (a pausa por primeiro plano que
        // impedia testar aqui foi removida do detector).
        accessCard.addView(actionButton("🎙️ Testar agora (fale “Nexa”)").apply {
            setOnClickListener {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    requestPermissions(
                        arrayOf(Manifest.permission.RECORD_AUDIO), REQ_RECORD_AUDIO
                    )
                    respond("Permita o microfone e toque em Testar de novo.", record = false)
                } else {
                    NexaWakeWordStore.startTest(this@MainActivity)
                    respond(
                        "Testando por 10 segundos: fale “Nexa” e olhe o " +
                            "medidor e o resultado nesta tela.",
                        record = false
                    )
                    renderWakeWordStatus()
                }
            }
        }.apply { setPadding(0, dp(12), 0, 0) })
        wakeWordStatusView = label("", 13f, COLOR_MUTED).apply {
            setPadding(0, dp(8), 0, 0)
        }
        accessCard.addView(wakeWordStatusView)

        // Reserva de IA (Gemini OU NVIDIA) com a chave do próprio
        // Fernando. Uma IA por vez: ele escolhe a ativa no seletor e
        // só ela responde. A base continua regra local; a IA só entra
        // quando o parser não entende, ou no "pergunta pra IA ...".
        accessCard.addView(label(
            "🤖 IA — reserva quando eu não entender", 17f,
            COLOR_TEXT, bold = true
        ).apply { setPadding(0, dp(22), 0, dp(6)) })
        accessCard.addView(label(
            "Uma IA funcionando por vez. Escolha qual fica ativa:",
            13f, COLOR_MUTED
        ))
        val aiProviderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        aiGeminiButton = actionButton("Gemini").apply {
            setOnClickListener { selectAiProvider(NexaAiProvider.GEMINI) }
        }
        aiNvidiaButton = actionButton("NVIDIA").apply {
            setOnClickListener { selectAiProvider(NexaAiProvider.NVIDIA) }
        }
        aiProviderRow.addView(
            aiGeminiButton,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        aiProviderRow.addView(
            aiNvidiaButton,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { leftMargin = dp(10) }
        )
        accessCard.addView(aiProviderRow)
        accessCard.addView(label(
            "Opcional e desligada até você colar a chave da IA ativa.\n" +
                "Gemini de graça: abra aistudio.google.com/apikey, " +
                "entre com sua conta Google, toque em “Create API key” " +
                "e copie.\n" +
                "NVIDIA de graça: abra build.nvidia.com, crie a conta " +
                "gratuita, abra um modelo com endpoint gratuito e " +
                "gere a API key (Generate API Key), depois copie.\n" +
                "Cole a chave abaixo e toque em Salvar chave: ela fica " +
                "só neste aparelho, criptografada, nunca entra no APK, " +
                "e esse provedor vira o ativo.\n" +
                "Quando é chamada: só na frase que as regras não " +
                "entenderem, ou quando você disser “pergunta pra IA …” " +
                "/ “Nexa, pensa …”. Aí a frase (com contexto mínimo: " +
                "comandos que eu sei, memória se estiver ligada e a " +
                "conversa recente) vai para a IA ativa. Aviso honesto: " +
                "nos planos gratuitos Google e NVIDIA podem usar esse " +
                "conteúdo para melhorar os produtos deles. Frase com " +
                "cara de senha/token/cartão eu nem envio.",
            13f, COLOR_MUTED
        ).apply { setPadding(0, dp(10), 0, 0) })
        aiKeyInput = textField("Cole aqui a chave da IA ativa").apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        accessCard.addView(aiKeyInput)
        val aiButtonsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        aiButtonsRow.addView(actionButton("Salvar chave", accent = true).apply {
            setOnClickListener {
                val provider = NexaAiStore.activeProvider(this@MainActivity)
                val typed = aiKeyInput?.text?.toString().orEmpty().trim()
                if (typed.isEmpty()) {
                    respond("Cole a chave primeiro, depois toque em Salvar chave.", record = false)
                } else if (NexaAiStore.saveKey(this@MainActivity, typed, provider)) {
                    aiKeyInput?.text?.clear()
                    respond(
                        "Chave ${provider.label} guardada neste aparelho " +
                            "e IA ativa ligada. Toque em Testar chave " +
                            "para confirmar.",
                        record = false
                    )
                    renderAiStatus()
                } else {
                    respond(
                        "Não consegui guardar a chave com segurança " +
                            "neste aparelho. Tente de novo.",
                        record = false
                    )
                }
            }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        aiButtonsRow.addView(actionButton("Testar chave").apply {
            setOnClickListener { testAiKey() }
        }, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ).apply { leftMargin = dp(10) })
        accessCard.addView(aiButtonsRow)
        val aiRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        aiRow.addView(
            label("Usar IA quando não entender", 16f, COLOR_TEXT),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        aiSwitch = Switch(this).apply {
            isChecked = NexaAiStore.isEnabled(this@MainActivity)
            setOnCheckedChangeListener { _, checked ->
                val provider = NexaAiStore.activeProvider(this@MainActivity)
                if (checked && !NexaAiStore.hasKey(this@MainActivity, provider)) {
                    isChecked = false
                    respond(
                        "Cole e salve a chave ${provider.label} primeiro; " +
                            "sem chave a IA fica desligada.",
                        record = false
                    )
                } else {
                    NexaAiStore.setEnabled(this@MainActivity, checked)
                    renderAiStatus()
                }
            }
        }
        aiRow.addView(aiSwitch)
        accessCard.addView(aiRow)
        accessCard.addView(actionButton("Apagar chave da IA ativa").apply {
            setOnClickListener {
                val provider = NexaAiStore.activeProvider(this@MainActivity)
                NexaAiStore.clearKey(this@MainActivity, provider)
                respond(
                    "Chave ${provider.label} apagada deste aparelho e IA desligada.",
                    record = false
                )
                renderAiStatus()
            }
        }.apply { setPadding(0, dp(8), 0, 0) })
        aiStatusView = label("", 13f, COLOR_MUTED).apply {
            setPadding(0, dp(8), 0, 0)
        }
        accessCard.addView(aiStatusView)
        renderAiStatus()

        // Diagnóstico recolhível do segurar-volume/botão flutuante.
        wakeDiagnosticView = label("", 13f, COLOR_MUTED).apply {
            visibility = View.GONE
            setPadding(0, dp(10), 0, 0)
        }
        val diagnosticToggle = label("Diagnóstico  ▾", 15f, COLOR_ACCENT, bold = true).apply {
            setPadding(0, dp(16), 0, dp(4))
            setOnClickListener {
                val show = wakeDiagnosticView.visibility != View.VISIBLE
                wakeDiagnosticView.visibility = if (show) View.VISIBLE else View.GONE
                text = if (show) "Diagnóstico  ▴" else "Diagnóstico  ▾"
                if (show) renderServiceStatus()
            }
        }
        accessCard.addView(diagnosticToggle)
        accessCard.addView(wakeDiagnosticView)
        root.addView(accessCard)
        return ScrollView(this).apply { addView(root) }
    }

    // ---- aba Histórico ----------------------------------------------------------

    private fun buildHistoryPage(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(28))
        }
        val historyCard = card()
        historyCard.addView(cardTitle("🕘", "Histórico & Sugestões"))
        historyContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        historyCard.addView(historyContainer)
        root.addView(historyCard)

        val unknownCard = card().apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }
        unknownCard.addView(cardTitle("💡", "Frases não entendidas"))
        unknownCard.addView(label(
            "Guardadas para ensinar o Nexa depois. Ficam salvas no aparelho.",
            13f, COLOR_MUTED
        ).apply { setPadding(0, 0, 0, dp(8)) })
        unknownContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        unknownCard.addView(unknownContainer)
        unknownCard.addView(actionButton("Limpar lista").apply {
            setOnClickListener {
                unknownPhrases.clear()
                saveUnknownPhrases()
                renderUnknown()
            }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })
        root.addView(unknownCard)

        val examplesCard = card().apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }
        examplesCard.addView(cardTitle("✨", "Exemplos de comandos"))
        val examples = listOf(
            "liga a TV", "aumenta o volume", "abre a Netflix na TV",
            "abre o WhatsApp", "liga para Maria", "alarme para as 7 e meia",
            "timer de 10 minutos", "liga a lanterna", "quanto tem de bateria",
            "pesquisa receita de bolo", "que horas são", "volta",
            "lê as notificações", "ajuda"
        )
        val chipBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        chipBox.addView(row)
        examples.forEach { phrase ->
            if (row.childCount >= 2) {
                row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(8), 0, 0)
                }
                chipBox.addView(row)
            }
            row.addView(
                chip(phrase) {
                    selectTab(0)
                    executeCommand(phrase)
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(8) }
            )
        }
        examplesCard.addView(chipBox)
        root.addView(examplesCard)
        return ScrollView(this).apply { addView(root) }
    }

    // ---- aba Rotinas (automação) ---------------------------------------------

    private fun buildRoutinesPage(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(28))
        }

        val intro = card()
        intro.addView(cardTitle("🔁", "Rotinas e modos"))
        intro.addView(label(
            "Fale o nome (“modo cinema”) ou toque em Executar. Cada rotina " +
                "roda os passos em sequência; passo que falhar não cancela os outros.",
            13f, COLOR_MUTED
        ))
        routinesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        intro.addView(routinesContainer)
        val introButtons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        introButtons.addView(actionButton("Nova rotina", accent = true).apply {
            setOnClickListener { startRoutineEditor(null) }
        })
        introButtons.addView(actionButton("Restaurar modos").apply {
            setOnClickListener {
                val existing = routines.map { it.id }.toSet()
                routines.addAll(
                    NexaRoutineStore.defaultRoutines().filter { it.id !in existing }
                )
                NexaRoutineStore.saveRoutines(this@MainActivity, routines)
                renderRoutines()
                refreshScheduleRoutineSpinner()
                respond("Modos padrão restaurados.", record = false)
            }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(10) })
        intro.addView(introButtons)
        root.addView(intro)

        // Editor (nome + passos, um por linha; dá para puxar da biblioteca).
        val editor = card().apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }
        editor.addView(cardTitle("✏️", "Editor de rotina"))
        routineNameInput = textField("Nome da rotina (ex.: Cheguei em casa)")
        editor.addView(routineNameInput)
        routineStepsInput = textField("Passos, um comando por linha").apply {
            isSingleLine = false
            minLines = 3
            gravity = Gravity.TOP
        }
        editor.addView(
            routineStepsInput,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        )
        val editorButtons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        editorButtons.addView(actionButton("Adicionar da biblioteca").apply {
            setOnClickListener { showLibraryStepPicker() }
        })
        editorButtons.addView(actionButton("Salvar rotina", accent = true).apply {
            setOnClickListener { saveRoutineFromEditor() }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(10) })
        editor.addView(editorButtons)
        root.addView(editor)

        // Agendamento.
        val scheduleCard = card().apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }
        scheduleCard.addView(cardTitle("⏰", "Agendamentos"))
        scheduleCard.addView(label(
            "A rotina roda sozinha no horário, mesmo com o app fechado, e " +
                "volta a agendar depois de reiniciar o celular. Por voz: " +
                "“todo dia às 23h modo dormir”.",
            13f, COLOR_MUTED
        ).apply { setPadding(0, 0, 0, dp(10)) })
        schedulesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scheduleCard.addView(schedulesContainer)

        scheduleRoutineSpinner = Spinner(this)
        scheduleCard.addView(
            scheduleRoutineSpinner,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        )
        val timeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        scheduleHourInput = textField("Hora (0–23)").apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        scheduleMinuteInput = textField("Minuto").apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        timeRow.addView(
            scheduleHourInput,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        timeRow.addView(label(" : ", 18f, COLOR_TEXT))
        timeRow.addView(
            scheduleMinuteInput,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        scheduleCard.addView(timeRow)

        val dayRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        val dayNames = listOf(
            Calendar.MONDAY to "seg", Calendar.TUESDAY to "ter",
            Calendar.WEDNESDAY to "qua", Calendar.THURSDAY to "qui",
            Calendar.FRIDAY to "sex", Calendar.SATURDAY to "sáb",
            Calendar.SUNDAY to "dom"
        )
        scheduleDayChips.clear()
        for ((day, name) in dayNames) {
            val chipView = chip(name) {
                if (day in scheduleSelectedDays) scheduleSelectedDays.remove(day)
                else scheduleSelectedDays.add(day)
                renderScheduleDayChips()
            }
            scheduleDayChips[day] = chipView
            dayRow.addView(
                chipView,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(6) }
            )
        }
        scheduleCard.addView(dayRow)
        scheduleCard.addView(label(
            "Sem dia marcado = todo dia.",
            12f, COLOR_MUTED
        ).apply { setPadding(0, dp(6), 0, 0) })

        val scheduleButtons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        scheduleButtons.addView(actionButton("Agendar", accent = true).apply {
            setOnClickListener { createScheduleFromForm() }
        })
        if (!NexaRoutineScheduler.canScheduleExact(this)) {
            scheduleButtons.addView(actionButton("Permitir horário exato").apply {
                setOnClickListener { openExactAlarmSettings() }
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(10) })
        }
        scheduleCard.addView(scheduleButtons)
        if (!NexaRoutineScheduler.canScheduleExact(this)) {
            scheduleCard.addView(label(
                "Sem a permissão de alarmes exatos, a rotina roda numa " +
                    "janela de até 10 minutos depois do horário.",
                12f, COLOR_MUTED
            ).apply { setPadding(0, dp(8), 0, 0) })
        }
        root.addView(scheduleCard)

        // Gatilhos de automação.
        val triggersCard = card().apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }
        triggersCard.addView(cardTitle("⚡", "Gatilhos de automação"))
        triggersContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        triggersCard.addView(triggersContainer)
        val triggerTypeSpinner = Spinner(this)
        triggerTypeSpinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item,
            listOf("Conectar o fone", "Entrar num Wi-Fi", "Conectar Bluetooth", "Abrir aplicativo")
        )
        triggersCard.addView(
            triggerTypeSpinner,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        )
        val triggerValueInput = textField("Nome da rede/dispositivo/app (fone: deixe vazio)")
        triggersCard.addView(
            triggerValueInput,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        )
        val triggerRoutineSpinner = Spinner(this)
        triggerRoutineSpinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item,
            routines.map { it.name }
        )
        triggersCard.addView(
            triggerRoutineSpinner,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        )
        triggersCard.addView(actionButton("Adicionar gatilho", accent = true).apply {
            setOnClickListener {
                val type = listOf("fone", "wifi", "bluetooth", "app")[
                    triggerTypeSpinner.selectedItemPosition.coerceIn(0, 3)
                ]
                val value = triggerValueInput.text.toString().trim()
                val routineName = routines.getOrNull(
                    triggerRoutineSpinner.selectedItemPosition
                )?.name
                when {
                    routineName == null ->
                        respond("Crie uma rotina primeiro.", record = false)
                    type != "fone" && value.isBlank() ->
                        respond("Digite o nome da rede, dispositivo ou aplicativo.", record = false)
                    else -> {
                        NexaMemoryStore.saveTrigger(
                            this@MainActivity,
                            NexaTrigger(
                                id = System.currentTimeMillis(),
                                type = type,
                                value = value,
                                routineName = routineName,
                                enabled = true
                            )
                        )
                        triggerValueInput.text.clear()
                        renderTriggers()
                        respond(
                            "Gatilho criado. Ele funciona com a acessibilidade ligada.",
                            record = false
                        )
                    }
                }
            }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })
        triggersCard.addView(label(
            "Limitações: Wi-Fi e Bluetooth em segundo plano variam por " +
                "aparelho e podem atrasar; abrir aplicativo depende da " +
                "acessibilidade estar ligada.",
            12f, COLOR_MUTED
        ).apply { setPadding(0, dp(8), 0, 0) })
        root.addView(triggersCard)

        // Automações quando/se/faça (condições + gatilhos novos).
        val automationsCard = card().apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }
        automationsCard.addView(cardTitle("🤖", "Automações (quando / se / faça)"))
        automationsCard.addView(label(
            "Quando acontecer o gatilho, se a condição bater, executar a " +
                "rotina ou ação. Variáveis nos passos: {hora}, {data}, " +
                "{bateria}, {resposta} (do passo HTTP anterior), {wifi}. " +
                "Precisa da acessibilidade ligada para ouvir os eventos.",
            13f, COLOR_MUTED
        ).apply { setPadding(0, 0, 0, dp(8)) })
        automationsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        automationsCard.addView(automationsContainer)
        val automationNameInput = textField("Nome da automação (ex.: Cheguei em casa)")
        automationsCard.addView(automationNameInput, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })
        val automationTriggerSpinner = Spinner(this)
        automationTriggerSpinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item,
            NexaAutomationTriggers.ALL.map { NexaAutomationTriggers.label(it) }
        )
        automationsCard.addView(automationTriggerSpinner, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })
        val automationValueInput = textField(
            "Valor do gatilho (rede/app/Bluetooth ou limite de bateria)"
        )
        automationsCard.addView(automationValueInput, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })
        val automationConditionInput = textField(
            "Condição opcional (ex.: dia de semana e entre 8 e 18)"
        )
        automationsCard.addView(automationConditionInput, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })
        val automationTargetSpinner = Spinner(this)
        val automationTargets = routines.map { it.name } + customActions.map { it.name }
        automationTargetSpinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item, automationTargets
        )
        automationsCard.addView(automationTargetSpinner, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })
        automationsCard.addView(actionButton("Criar automação", accent = true).apply {
            setOnClickListener {
                val type = NexaAutomationTriggers.ALL.getOrNull(
                    automationTriggerSpinner.selectedItemPosition
                ) ?: NexaAutomationTriggers.FONE
                val target = automationTargets.getOrNull(
                    automationTargetSpinner.selectedItemPosition
                )
                val automation = NexaAutomation(
                    id = "",
                    name = automationNameInput.text.toString().trim()
                        .ifBlank { "Automação" },
                    triggerType = type,
                    triggerValue = automationValueInput.text.toString().trim(),
                    conditionText = automationConditionInput.text.toString().trim(),
                    targetName = target ?: "",
                    enabled = true
                )
                val error = NexaAutomations.validate(automation)
                when {
                    target == null ->
                        respond("Crie uma rotina ou ação primeiro.", record = false)
                    error != null -> respond(error, record = false)
                    NexaAutomationStore.save(this@MainActivity, automation) == null ->
                        respond("Não consegui salvar a automação.", record = false)
                    else -> {
                        automationNameInput.text.clear()
                        automationValueInput.text.clear()
                        automationConditionInput.text.clear()
                        renderAutomations()
                        respond(
                            "Automação criada: " + NexaAutomations.describe(automation),
                            record = false
                        )
                    }
                }
            }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })
        root.addView(automationsCard)

        // Sugestões proativas (só sugestão, nunca executa sozinho).
        val suggestionsCard = card().apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }
        suggestionsCard.addView(cardTitle("💡", "Sugestões"))
        suggestionsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        suggestionsCard.addView(suggestionsContainer)
        root.addView(suggestionsCard)

        // Casa inteligente: modelos HTTP + descoberta na rede local.
        val smartCard = card().apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }
        smartCard.addView(cardTitle("🏠", "Casa inteligente (rede local)"))
        smartCard.addView(label(
            "Aparelhos com HTTP local (lâmpada, tomada, Tasmota, Shelly, " +
                "WLED): digite o IP, escolha um modelo e ele vira uma ação " +
                "personalizada editável. Descoberta acha aparelhos na mesma " +
                "rede Wi-Fi; achar não garante que o caminho de controle " +
                "seja o do modelo — confira e ajuste a ação criada.",
            13f, COLOR_MUTED
        ).apply { setPadding(0, 0, 0, dp(8)) })
        val smartIpInput = textField("IP do aparelho (ex.: 192.168.0.50)")
        smartCard.addView(smartIpInput)
        val smartButtons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        smartButtons.addView(actionButton("Ver modelos", accent = true).apply {
            setOnClickListener {
                renderSmartHomeTemplates(smartIpInput.text.toString().trim())
            }
        })
        smartButtons.addView(actionButton("Descobrir na rede").apply {
            setOnClickListener {
                respond("Procurando aparelhos na rede local…", record = false)
                NexaMdnsDiscovery.discover(
                    this@MainActivity,
                    onError = { message ->
                        respond("Descoberta falhou: $message", record = false)
                    }
                ) { devices ->
                    if (devices.isEmpty()) {
                        respond(
                            "Nenhum aparelho encontrado na rede local. " +
                                "Confira se está no mesmo Wi-Fi.",
                            record = false
                        )
                    } else {
                        val firstIp = devices.firstOrNull()
                            ?.addresses?.firstOrNull()
                        if (firstIp != null) smartIpInput.setText(firstIp)
                        respond(
                            "Achei: " + devices.take(5).joinToString("; ") {
                                it.label()
                            },
                            record = false
                        )
                    }
                }
            }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(10) })
        smartCard.addView(smartButtons)
        smartHomeContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        smartCard.addView(smartHomeContainer)
        root.addView(smartCard)

        renderRoutines()
        renderSchedules()
        renderTriggers()
        renderAutomations()
        renderSuggestions()
        refreshScheduleRoutineSpinner()
        renderScheduleDayChips()
        return ScrollView(this).apply { addView(root) }
    }


    // ---- aba Memória ---------------------------------------------------------

    private fun buildMemoryPage(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(28))
        }
        val card = card()
        card.addView(cardTitle("🧠", "Memória"))
        card.addView(label(
            "Tudo fica só neste aparelho, nada sai daqui. Eu guardo o que " +
                "você pede (“lembra que…”), o contexto da conversa e fatos " +
                "explícitos (TV pareada, rotina criada). Você pode ver, " +
                "apagar um item ou apagar tudo.",
            13f, COLOR_MUTED
        ).apply { setPadding(0, 0, 0, dp(10)) })
        memoryContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        card.addView(memoryContainer)
        root.addView(card)
        return ScrollView(this).apply { addView(root) }
    }

    private fun renderMemory() {
        val container = memoryContainer ?: return
        container.removeAllViews()

        val toggleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        toggleRow.addView(
            label("Memória ligada", 16f, COLOR_TEXT),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        toggleRow.addView(Switch(this).apply {
            isChecked = NexaMemoryStore.isEnabled(this@MainActivity)
            setOnCheckedChangeListener { _, checked ->
                NexaMemoryStore.setEnabled(this@MainActivity, checked)
                respond(
                    if (checked) "Memória ligada." else "Memória desligada. Nada novo será guardado.",
                    record = false
                )
            }
        })
        container.addView(toggleRow)

        val entries = NexaMemoryStore.all(this)
            .filter { it.category != "conversa" }
        if (entries.isEmpty()) {
            container.addView(label(
                "Nada guardado ainda. Diga “lembra que…” para guardar algo.",
                14f, COLOR_MUTED
            ).apply { setPadding(0, dp(12), 0, 0) })
        }
        for (category in listOf("pessoal", "dispositivos", "preferencias", "tarefas")) {
            val inCategory = entries.filter { it.category == category }
            if (inCategory.isEmpty()) continue
            container.addView(label(
                categoryLabel(category).replaceFirstChar { it.uppercase() },
                15f, COLOR_ACCENT, bold = true
            ).apply { setPadding(0, dp(14), 0, dp(4)) })
            for (entry in inCategory) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                row.addView(
                    label("• ${entry.text}", 15f, COLOR_TEXT),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                )
                row.addView(actionButton("Apagar").apply {
                    setOnClickListener {
                        NexaMemoryStore.delete(this@MainActivity, entry.id)
                        renderMemory()
                    }
                })
                container.addView(row)
            }
        }

        val learned = NexaMemoryStore.learned(this)
        container.addView(label(
            "Comandos aprendidos", 15f, COLOR_ACCENT, bold = true
        ).apply { setPadding(0, dp(16), 0, dp(4)) })
        if (learned.isEmpty()) {
            container.addView(label(
                "Nenhum ainda. Ensine na lista de frases não entendidas ou " +
                    "diga “quando eu disser X, faça Y”.",
                14f, COLOR_MUTED
            ))
        }
        for (item in learned) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(
                label("“${item.phrase}” → “${item.actionPhrase}”", 15f, COLOR_TEXT),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            row.addView(actionButton("Apagar").apply {
                setOnClickListener {
                    NexaMemoryStore.deleteLearned(this@MainActivity, item.phrase)
                    renderMemory()
                }
            })
            container.addView(row)
        }

        container.addView(actionButton("Apagar toda a memória").apply {
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Apagar toda a memória?")
                    .setMessage("Isso apaga memórias, conversa guardada e comandos aprendidos deste aparelho.")
                    .setPositiveButton("Apagar tudo") { _, _ ->
                        NexaMemoryStore.clearAll(this@MainActivity)
                        NexaMemoryStore.learned(this@MainActivity).forEach {
                            NexaMemoryStore.deleteLearned(this@MainActivity, it.phrase)
                        }
                        renderMemory()
                        respond("Memória apagada.", record = false)
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(18) })
    }

    // ---- gatilhos de automação (aba Rotinas) --------------------------------

    // ---- palavra de ativação "Nexa" -------------------------------------------

    /** Atualiza ✅/⚪ das concessões para abrir a faixa sem toque. */
    private fun renderWakeOpenGrants() {
        if (wakeGrantStateViews.isEmpty()) return
        val grants = NexaWakeWordStore.openGrants(this)
        val states = mapOf(
            "acessibilidade" to grants.accessibilityRunning,
            "sobreposicao" to grants.overlayGranted,
            "tela_cheia" to grants.fullScreenIntentAllowed,
            "notificacoes" to grants.notificationsGranted,
            "bateria" to grants.batteryUnrestricted
        )
        for ((key, view) in wakeGrantStateViews) {
            val granted = states[key] == true
            view.text = if (granted) "✅" else "⚪"
            view.setTextColor(if (granted) COLOR_ACCENT else COLOR_MUTED)
        }
    }

    private fun renderWakeWordStatus() {
        renderWakeOpenGrants()
        val view = wakeWordStatusView ?: return
        val enabled = NexaWakeWordStore.isEnabled(this)
        val running = NexaWakeWordStore.isServiceRunning()
        val diag = NexaWakeWordStore.diagnostic(this)
        val heard = NexaWakeWordStore.lastDetectionLabel(this)
        val heardAt = NexaWakeWordStore.lastDetectionAt(this)
        val sensitivity = NexaWakeWordConfig.sensitivityLabel(
            NexaWakeWordStore.sensitivity(this)
        )
        view.text = buildString {
            append(
                when {
                    enabled && running ->
                        "Ligada e escutando (detector local, sensibilidade " +
                            "$sensitivity). Fale “Nexa” e depois o comando."
                    enabled -> "Ligada, mas o serviço não está rodando agora. Abra o Nexa de novo ou desligue e ligue."
                    else -> "Desligada."
                }
            )
            if (!heard.isNullOrBlank()) {
                append("\nÚltima detecção: $heard")
                if (heardAt > 0) {
                    val time = java.text.SimpleDateFormat(
                        "HH:mm:ss", Locale.getDefault()
                    ).format(java.util.Date(heardAt))
                    append(" às $time")
                }
                append(".")
            }
            if (enabled && !NexaWakeWordStore.openGrants(this@MainActivity)
                    .hasPrimaryOpenPath
            ) {
                append(
                    "\n⚠️ Falta o caminho para abrir sem toque: ligue a " +
                        "acessibilidade ou “aparecer sobre outros apps” " +
                        "acima, senão o Android pode barrar a faixa e " +
                        "sobrar só notificação."
                )
            }
            if (!diag.isNullOrBlank()) append("\nDiagnóstico: $diag")
            // Medidor do microfone: prova visual de que o som chega.
            val level = NexaWakeWordStore.micLevel(this@MainActivity)
            val levelAt = NexaWakeWordStore.micLevelAt(this@MainActivity)
            val bars = "█".repeat(level / 10) + "░".repeat(10 - level / 10)
            append("\nMicrofone: $bars $level%")
            if (levelAt > 0) {
                val ageS = (System.currentTimeMillis() - levelAt) / 1000
                append(if (ageS <= 2) " (ao vivo)" else " (há ${ageS}s — serviço parado?)")
            }
            val soundAt = NexaWakeWordStore.lastSoundAt(this@MainActivity)
            append(
                "\nÚltimo som ouvido: " + if (soundAt > 0)
                    java.text.SimpleDateFormat("HH:mm:ss", Locale.getDefault())
                        .format(java.util.Date(soundAt))
                else "nunca (microfone mudo ou serviço parado)"
            )
            NexaWakeWordStore.testResult(this@MainActivity)?.let {
                if (NexaWakeWordStore.isTesting(this@MainActivity) ||
                    it.startsWith("✅")
                ) append("\nTeste: $it")
            }
            val log = NexaWakeWordStore.eventLog(this@MainActivity)
            if (log.isNotEmpty()) {
                append("\nRegistro:\n").append(log.joinToString("\n") { "• $it" })
            }
        }
        // Atualiza medidor/teste ao vivo enquanto esta tela existe.
        mainHandler.removeCallbacks(wakeStatusPoll)
        if (enabled || NexaWakeWordStore.isTesting(this)) {
            mainHandler.postDelayed(wakeStatusPoll, 600L)
        }
    }

    private val wakeStatusPoll = Runnable { renderWakeWordStatus() }

    private fun setWakeWordEnabled(want: Boolean) {
        if (!want) {
            NexaWakeWordStore.setEnabled(this, false)
            renderWakeWordStatus()
            respond("Palavra de ativação desligada.", record = false)
            return
        }
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!mic) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_RECORD_AUDIO)
            respond(
                "Preciso da permissão do microfone para escutar a palavra Nexa. " +
                    "Permita e ligue de novo.",
                record = false
            )
            renderWakeWordStatus()
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_RECORD_AUDIO
            )
        }
        val ok = NexaWakeWordStore.setEnabled(this, true)
        renderWakeWordStatus()
        val missingOpenPath =
            !NexaWakeWordStore.openGrants(this).hasPrimaryOpenPath
        respond(
            when {
                !ok -> "Não consegui ligar a escuta agora. Veja o diagnóstico nesta tela."
                missingOpenPath ->
                    "Palavra de ativação ligada (detector local e offline). " +
                        "Para a faixa abrir sozinha já ouvindo, ligue uma vez " +
                        "a acessibilidade ou “aparecer sobre outros apps” " +
                        "na lista desta tela."
                else ->
                    "Palavra de ativação ligada (detector local e offline). " +
                        "Fale “Nexa” e depois o comando, sem tocar no celular. " +
                        "Microfone e CPU contínuos ainda gastam bateria."
            },
            record = false
        )
    }

    // ---- automações quando/se/faça + sugestões + casa inteligente -----------

    private fun batteryPercentOrNull(): Int? {
        val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return null
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        return if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else null
    }

    private fun renderAutomations() {
        val container = automationsContainer ?: return
        container.removeAllViews()
        val automations = NexaAutomationStore.all(this)
        if (automations.isEmpty()) {
            container.addView(label(
                "Nenhuma automação ainda. Monte abaixo: quando acontecer algo, " +
                    "se a condição bater, executar uma rotina ou ação. " +
                    "Condições: ${NexaConditions.HELP_TEXT}",
                13f, COLOR_MUTED
            ).apply { setPadding(0, dp(6), 0, 0) })
            return
        }
        for (automation in automations) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
            }
            row.addView(
                label(NexaAutomations.describe(automation), 14f, COLOR_TEXT),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            row.addView(Switch(this).apply {
                isChecked = automation.enabled
                setOnCheckedChangeListener { _, checked ->
                    NexaAutomationStore.setEnabled(this@MainActivity, automation.id, checked)
                }
            })
            row.addView(actionButton("Apagar").apply {
                setOnClickListener {
                    NexaAutomationStore.delete(this@MainActivity, automation.id)
                    renderAutomations()
                }
            })
            container.addView(row)
        }
    }

    private fun renderSuggestions() {
        val container = suggestionsContainer ?: return
        container.removeAllViews()
        val toggleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        toggleRow.addView(
            label("Sugestões ligadas", 15f, COLOR_TEXT),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        toggleRow.addView(Switch(this).apply {
            isChecked = NexaSuggestionStore.isEnabled(this@MainActivity)
            setOnCheckedChangeListener { _, checked ->
                NexaSuggestionStore.setEnabled(this@MainActivity, checked)
                renderSuggestions()
            }
        })
        container.addView(toggleRow)
        if (!NexaSuggestionStore.isEnabled(this)) {
            container.addView(label(
                "Desligadas. Nada é sugerido nem executado sozinho.",
                13f, COLOR_MUTED
            ).apply { setPadding(0, dp(6), 0, 0) })
            return
        }
        val pairs = NexaSuggestions.pairsFromMemory(NexaMemoryStore.all(this))
        val pending = NexaSuggestionStore.pending(this, pairs)
        if (pending.isEmpty()) {
            container.addView(label(
                "Nenhuma sugestão por enquanto. Se você repetir um comando em " +
                    "horário parecido em dias diferentes, eu sugiro aqui — " +
                    "sem executar nada sozinho.",
                13f, COLOR_MUTED
            ).apply { setPadding(0, dp(6), 0, 0) })
            return
        }
        for (suggestion in pending) {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBg(COLOR_SURFACE_ALT, 14)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            }
            box.addView(label(suggestion.description, 14f, COLOR_TEXT))
            val buttons = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, 0)
            }
            buttons.addView(actionButton("Criar rotina", accent = true).apply {
                setOnClickListener {
                    val routine = NexaRoutine(
                        id = NexaRoutineStore.newId("rotina"),
                        name = suggestion.suggestedName,
                        steps = listOf(suggestion.command)
                    )
                    routines.add(routine)
                    NexaRoutineStore.saveRoutines(this@MainActivity, routines)
                    NexaSuggestionStore.dismiss(this@MainActivity, suggestion.id)
                    renderRoutines()
                    renderSuggestions()
                    refreshScheduleRoutineSpinner()
                    respond(
                        "Rotina “${routine.name}” criada com o passo “${suggestion.command}”. " +
                            "Agende na aba Rotinas se quiser horário fixo.",
                        record = false
                    )
                }
            })
            buttons.addView(actionButton("Dispensar").apply {
                setOnClickListener {
                    NexaSuggestionStore.dismiss(this@MainActivity, suggestion.id)
                    renderSuggestions()
                }
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(10) })
            box.addView(buttons)
            container.addView(box)
        }
    }

    private fun renderSmartHomeTemplates(ip: String) {
        val container = smartHomeContainer ?: return
        container.removeAllViews()
        for (template in NexaSmartHome.templates()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
            }
            row.addView(
                label("${template.name}\n${template.description}", 13f, COLOR_TEXT),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            row.addView(actionButton("Criar ação").apply {
                setOnClickListener {
                    val actionName = template.name
                        .substringBefore("(").trim().lowercase(Locale.ROOT)
                    val created = NexaSmartHome.instantiateAction(
                        template, ip, actionName
                    )
                    if (created == null) {
                        respond(
                            "Digite um IP válido do aparelho (ex.: 192.168.0.50) " +
                                "antes de criar a ação.",
                            record = false
                        )
                    } else {
                        customActions.add(created)
                        NexaCustomActionStore.save(this@MainActivity, customActions)
                        renderCustomActions()
                        respond(
                            "Ação “${created.name}” criada. Fale “${created.name}” " +
                                "para testar. ${template.notes}",
                            record = false
                        )
                    }
                }
            })
            container.addView(row)
        }
    }

    // ---- perguntas gerais (fontes gratuitas sem chave) -----------------------

    private fun answerGeneralQuestion(command: NexaCommand.GeneralQuestion) {
        when (command.kind) {
            NexaQuestions.KIND_WEATHER -> answerWeather(command.query)
            NexaQuestions.KIND_CURRENCY -> answerCurrency(command.query)
            NexaQuestions.KIND_NEWS -> answerNews(command.query)
            NexaQuestions.KIND_TRANSLATE -> answerTranslate(command.query)
            else -> webSearch(command.query)
        }
    }

    private fun httpGetText(url: String): String? = try {
        val connection = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        connection.connectTimeout = 8_000
        connection.readTimeout = 8_000
        connection.setRequestProperty("User-Agent", "Nexa/1.0")
        if (connection.responseCode in 200..299) {
            connection.inputStream.bufferedReader().use { it.readText() }
        } else null
    } catch (_: Exception) {
        null
    }

    private fun lastKnownLatLon(): Pair<Double, Double>? {
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return null
        return try {
            val manager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
            var best: android.location.Location? = null
            for (provider in listOf(
                LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER
            )) {
                try {
                    val loc = manager.getLastKnownLocation(provider) ?: continue
                    if (best == null || loc.time > best.time) best = loc
                } catch (_: Exception) {
                }
            }
            best?.let { it.latitude to it.longitude }
        } catch (_: Exception) {
            null
        }
    }

    private fun answerWeather(query: String) {
        val latLon = lastKnownLatLon()
        if (latLon == null) {
            respond(
                "Para o clima daqui eu preciso da localização já permitida. " +
                    "Diga “onde estou” uma vez para permitir, ou peça “pesquisa clima”.",
                record = false
            )
            return
        }
        respond("Consultando o clima…", record = false)
        Thread {
            val tomorrow = query.contains("amanha")
            val url = "https://api.open-meteo.com/v1/forecast?latitude=${latLon.first}" +
                "&longitude=${latLon.second}&current=temperature_2m,weather_code" +
                "&daily=temperature_2m_max,temperature_2m_min," +
                "precipitation_probability_max,weather_code&forecast_days=2&timezone=auto"
            val body = httpGetText(url)
            val answer = try {
                if (body == null) null else {
                    val json = org.json.JSONObject(body)
                    val daily = json.getJSONObject("daily")
                    val idx = if (tomorrow) 1 else 0
                    val max = daily.getJSONArray("temperature_2m_max").getDouble(idx)
                    val min = daily.getJSONArray("temperature_2m_min").getDouble(idx)
                    val rain = daily.optJSONArray("precipitation_probability_max")
                        ?.optInt(idx, -1) ?: -1
                    val current = json.optJSONObject("current")
                        ?.optDouble("temperature_2m", Double.NaN) ?: Double.NaN
                    buildString {
                        append(if (tomorrow) "Amanhã" else "Hoje")
                        append(": mínima de ${min.toInt()} e máxima de ${max.toInt()} graus")
                        if (!tomorrow && !current.isNaN()) {
                            append(", agora ${current.toInt()} graus")
                        }
                        if (rain >= 0) append(", chance de chuva de $rain por cento")
                        append(". Fonte: Open-Meteo.")
                    }
                }
            } catch (_: Exception) {
                null
            }
            runOnUiThread {
                respond(answer ?: "Não consegui consultar o clima agora. Tente “pesquisa clima”.")
            }
        }.start()
    }

    private fun answerCurrency(query: String) {
        respond("Consultando a cotação…", record = false)
        Thread {
            val code = when {
                query.contains("euro") -> "EUR" to "euro"
                query.contains("libra") -> "GBP" to "libra"
                else -> "USD" to "dólar"
            }
            val amountMatch = Regex("(\\d+(?:[.,]\\d+)?)").find(query)
            val amount = amountMatch?.groupValues?.get(1)
                ?.replace(",", ".")?.toDoubleOrNull() ?: 1.0
            val body = httpGetText(
                "https://api.frankfurter.app/latest?from=${code.first}&to=BRL"
            )
            val answer = try {
                if (body == null) null else {
                    val rate = org.json.JSONObject(body)
                        .getJSONObject("rates").getDouble("BRL")
                    val total = amount * rate
                    val amountText = NexaQuestions.formatNumber(amount, 2)
                    val totalText = NexaQuestions.formatNumber(total, 2)
                    "$amountText ${code.second} vale cerca de $totalText reais " +
                        "(cotação de referência, fonte Frankfurter)."
                }
            } catch (_: Exception) {
                null
            }
            runOnUiThread {
                respond(answer ?: "Não consegui consultar a cotação agora.")
            }
        }.start()
    }

    private fun answerNews(query: String) {
        respond("Buscando as notícias…", record = false)
        Thread {
            val topic = query.takeIf { it.isNotBlank() && it != "hoje" }
            val url = if (topic == null) {
                "https://news.google.com/rss?hl=pt-BR&gl=BR&ceid=BR:pt-419"
            } else {
                "https://news.google.com/rss/search?q=" + Uri.encode(topic) +
                    "&hl=pt-BR&gl=BR&ceid=BR:pt-419"
            }
            val body = httpGetText(url)
            val titles = if (body == null) emptyList() else {
                Regex("<item>.*?<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL)
                    .findAll(body)
                    .map {
                        it.groupValues[1]
                            .replace("<![CDATA[", "").replace("]]>", "")
                            .replace("&amp;", "&").trim()
                    }
                    .filter { it.isNotBlank() }
                    .take(3).toList()
            }
            runOnUiThread {
                respond(
                    if (titles.isEmpty()) "Não consegui buscar notícias agora."
                    else "Principais notícias: " + titles.joinToString(". ") + "."
                )
            }
        }.start()
    }

    private fun answerTranslate(query: String) {
        val parts = query.split("|")
        val term = parts.getOrNull(0)?.trim().orEmpty()
        val language = parts.getOrNull(1)?.trim().orEmpty()
        val code = when (language) {
            "ingles" -> "en"
            "espanhol" -> "es"
            "frances" -> "fr"
            "alemao" -> "de"
            "italiano" -> "it"
            "japones" -> "ja"
            "coreano" -> "ko"
            "chines" -> "zh-CN"
            "portugues" -> "pt"
            else -> "en"
        }
        if (term.isBlank()) {
            respond("O que você quer traduzir?")
            return
        }
        respond("Traduzindo…", record = false)
        Thread {
            val url = "https://api.mymemory.translated.net/get?q=" + Uri.encode(term) +
                "&langpair=pt|" + code
            val body = httpGetText(url)
            val translated = try {
                if (body == null) null else org.json.JSONObject(body)
                    .getJSONObject("responseData").getString("translatedText")
            } catch (_: Exception) {
                null
            }
            runOnUiThread {
                respond(
                    if (translated.isNullOrBlank()) {
                        "Não consegui traduzir agora."
                    } else {
                        "“$term” em $language é “$translated”."
                    }
                )
            }
        }.start()
    }

    private fun renderTriggers() {
        val container = triggersContainer ?: return
        container.removeAllViews()
        val triggers = NexaMemoryStore.triggers(this)
        if (triggers.isEmpty()) {
            container.addView(label(
                "Nenhum gatilho ainda. Gatilhos rodam uma rotina quando algo " +
                    "acontece: conectar o fone, entrar num Wi-Fi, conectar um " +
                    "Bluetooth ou abrir um aplicativo. Precisam da " +
                    "acessibilidade ligada e vêm desligados por padrão.",
                13f, COLOR_MUTED
            ).apply { setPadding(0, dp(6), 0, 0) })
            return
        }
        for (trigger in triggers) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
            }
            val description = when (trigger.type) {
                "fone" -> "Ao conectar o fone"
                "wifi" -> "Ao entrar no Wi-Fi “${trigger.value}”"
                "bluetooth" -> "Ao conectar o Bluetooth “${trigger.value}”"
                "app" -> "Ao abrir “${trigger.value}”"
                else -> trigger.type
            }
            row.addView(
                label("$description → ${trigger.routineName}", 15f, COLOR_TEXT),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            row.addView(Switch(this).apply {
                isChecked = trigger.enabled
                setOnCheckedChangeListener { _, checked ->
                    NexaMemoryStore.setTriggerEnabled(this@MainActivity, trigger.id, checked)
                }
            })
            row.addView(actionButton("Apagar").apply {
                setOnClickListener {
                    NexaMemoryStore.deleteTrigger(this@MainActivity, trigger.id)
                    renderTriggers()
                }
            })
            container.addView(row)
        }
    }

    private fun renderScheduleDayChips() {
        for ((day, chipView) in scheduleDayChips) {
            val selected = day in scheduleSelectedDays
            chipView.setTextColor(if (selected) Color.parseColor("#06251F") else COLOR_TEXT)
            chipView.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(if (selected) COLOR_ACCENT else COLOR_SURFACE)
                setStroke(dp(1), COLOR_SURFACE_ALT)
            }
        }
    }

    private fun refreshScheduleRoutineSpinner() {
        val spinner = scheduleRoutineSpinner ?: return
        val names = routines.map { it.name }
        spinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item, names
        )
    }

    private fun renderRoutines() {
        val container = routinesContainer ?: return
        container.removeAllViews()
        if (routines.isEmpty()) {
            container.addView(label(
                "Nenhuma rotina ainda. Toque em “Nova rotina” ou restaure os modos.",
                14f, COLOR_MUTED
            ).apply { setPadding(0, dp(10), 0, 0) })
            return
        }
        for (routine in routines) {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBg(COLOR_SURFACE_ALT, 14)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            }
            box.addView(label(
                routine.name + if (routine.builtin) "  •  modo" else "",
                16f, COLOR_TEXT, bold = true
            ))
            routine.steps.forEachIndexed { index, step ->
                box.addView(label(
                    "${index + 1}. $step", 13f, COLOR_MUTED
                ).apply { setPadding(0, dp(2), 0, 0) })
            }
            val buttons = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, 0)
            }
            buttons.addView(actionButton("Executar", accent = true).apply {
                setOnClickListener { runRoutine(routine) }
            })
            buttons.addView(actionButton("Editar").apply {
                setOnClickListener { startRoutineEditor(routine) }
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(8) })
            buttons.addView(actionButton("Excluir").apply {
                setOnClickListener {
                    routines.removeAll { it.id == routine.id }
                    // Agendamentos da rotina excluída saem junto.
                    val orphaned = schedules.filter { it.routineId == routine.id }
                    orphaned.forEach { NexaRoutineScheduler.cancel(this@MainActivity, it) }
                    schedules.removeAll { it.routineId == routine.id }
                    NexaRoutineStore.saveRoutines(this@MainActivity, routines)
                    NexaRoutineStore.saveSchedules(this@MainActivity, schedules)
                    renderRoutines()
                    renderSchedules()
                    refreshScheduleRoutineSpinner()
                }
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(8) })
            box.addView(buttons)
            container.addView(box)
        }
        refreshScheduleRoutineSpinner()
    }

    private fun startRoutineEditor(routine: NexaRoutine?) {
        editingRoutineId = routine?.id
        routineNameInput?.setText(routine?.name ?: "")
        routineStepsInput?.setText(routine?.steps?.joinToString("\n") ?: "")
        routineNameInput?.requestFocus()
        respond(
            if (routine == null) {
                "Editando uma rotina nova: dê um nome e um passo por linha."
            } else {
                "Editando “${routine.name}”. Altere e toque em Salvar rotina."
            },
            record = false
        )
    }

    private fun saveRoutineFromEditor() {
        val name = routineNameInput?.text?.toString()?.trim().orEmpty()
        val steps = routineStepsInput?.text?.toString()
            ?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }
            .orEmpty()
        if (name.isBlank() || steps.isEmpty()) {
            respond(
                "Para salvar, a rotina precisa de nome e pelo menos um passo.",
                record = false
            )
            return
        }
        val existing = routines.firstOrNull { it.id == editingRoutineId }
        if (existing != null) {
            val index = routines.indexOf(existing)
            routines[index] = existing.copy(name = name, steps = steps)
        } else {
            routines.add(
                NexaRoutine(NexaRoutineStore.newId("rotina"), name, steps)
            )
        }
        editingRoutineId = null
        NexaRoutineStore.saveRoutines(this, routines)
        NexaMemoryStore.add(this, "tarefas", "Rotina criada: $name")
        NexaMemoryStore.setLastTask(this, "rotina $name")
        renderRoutines()
        refreshScheduleRoutineSpinner()
        respond(
            "Rotina “$name” salva com ${steps.size} passo(s). " +
                "É só falar “$name” para executar.",
            record = false
        )
    }

    /** Escolher passo da biblioteca de comandos e anexar ao editor. */
    private fun showLibraryStepPicker() {
        val phrases = mutableListOf<String>()
        for (category in NexaCommandLibrary.categories) {
            for (subcategory in category.subcategories) {
                for (command in subcategory.commands) {
                    val phrase = command.phrase
                    if (phrase != null && !command.template &&
                        command.status != NexaCommandStatus.SOON
                    ) {
                        phrases.add(phrase)
                    }
                }
            }
        }
        // Ações personalizadas entram como passo pelo nome.
        phrases.addAll(customActions.map { it.name })
        val distinct = phrases.distinct().sorted()
        AlertDialog.Builder(this)
            .setTitle("Adicionar passo da biblioteca")
            .setItems(distinct.toTypedArray()) { _, which ->
                val current = routineStepsInput?.text?.toString().orEmpty()
                val updated = if (current.isBlank()) distinct[which]
                else current.trimEnd() + "\n" + distinct[which]
                routineStepsInput?.setText(updated)
                routineStepsInput?.setSelection(updated.length)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun renderSchedules() {
        val container = schedulesContainer ?: return
        container.removeAllViews()
        if (schedules.isEmpty()) {
            container.addView(label(
                "Nenhum agendamento ainda.",
                14f, COLOR_MUTED
            ).apply { setPadding(0, dp(4), 0, 0) })
            return
        }
        for (schedule in schedules) {
            val routine = routines.firstOrNull { it.id == schedule.routineId }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBg(COLOR_SURFACE_ALT, 14)
                setPadding(dp(14), dp(10), dp(10), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
            row.addView(
                label(
                    "${routine?.name ?: "Rotina excluída"}\n" +
                        "${schedule.timeLabel()} • ${schedule.daysLabel()}",
                    14f, COLOR_TEXT
                ),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            row.addView(Switch(this).apply {
                isChecked = schedule.enabled
                contentDescription = "Agendamento ligado"
                setOnCheckedChangeListener { _, checked ->
                    val index = schedules.indexOfFirst { it.id == schedule.id }
                    if (index >= 0) {
                        schedules[index] = schedules[index].copy(enabled = checked)
                        NexaRoutineStore.saveSchedules(this@MainActivity, schedules)
                        if (checked) {
                            NexaRoutineScheduler.scheduleOne(
                                this@MainActivity, schedules[index]
                            )
                        } else {
                            NexaRoutineScheduler.cancel(
                                this@MainActivity, schedules[index]
                            )
                        }
                    }
                }
            })
            row.addView(actionButton("Excluir").apply {
                setOnClickListener {
                    NexaRoutineScheduler.cancel(this@MainActivity, schedule)
                    schedules.removeAll { it.id == schedule.id }
                    NexaRoutineStore.saveSchedules(this@MainActivity, schedules)
                    renderSchedules()
                }
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(8) })
            container.addView(row)
        }
    }

    private fun createScheduleFromForm() {
        val routine = routines.getOrNull(
            scheduleRoutineSpinner?.selectedItemPosition ?: -1
        )
        val hour = scheduleHourInput?.text?.toString()?.trim()?.toIntOrNull()
        val minute = scheduleMinuteInput?.text?.toString()?.trim()
            ?.ifBlank { "0" }?.toIntOrNull() ?: 0
        if (routine == null || hour == null || hour !in 0..23 || minute !in 0..59) {
            respond(
                "Confira a rotina e o horário (hora de 0 a 23, minuto de 0 a 59).",
                record = false
            )
            return
        }
        val schedule = NexaSchedule(
            id = NexaRoutineStore.newId("agenda"),
            routineId = routine.id,
            hour = hour,
            minute = minute,
            days = scheduleSelectedDays.toSet(),
            enabled = true
        )
        schedules.add(schedule)
        NexaRoutineStore.saveSchedules(this, schedules)
        NexaRoutineScheduler.scheduleOne(this, schedule)
        renderSchedules()
        respond(
            "Agendado: “${routine.name}” ${schedule.daysLabel()} " +
                "às ${schedule.timeLabel()}.",
            record = false
        )
    }

    private fun scheduleRoutineByVoice(command: NexaCommand.ScheduleRoutine) {
        val routine = NexaRoutineStore.findBySpokenName(routines, command.routineName)
        if (routine == null) {
            respond(
                "Não achei a rotina “${command.routineName}” para agendar. " +
                    "Crie na aba Rotinas primeiro."
            )
            return
        }
        val schedule = NexaSchedule(
            id = NexaRoutineStore.newId("agenda"),
            routineId = routine.id,
            hour = command.hour,
            minute = command.minute,
            days = command.days.toSet(),
            enabled = true
        )
        schedules.add(schedule)
        NexaRoutineStore.saveSchedules(this, schedules)
        NexaRoutineScheduler.scheduleOne(this, schedule)
        renderSchedules()
        val exactNote = if (NexaRoutineScheduler.canScheduleExact(this)) ""
        else " Sem permissão de alarme exato, pode atrasar alguns minutos."
        respond(
            "Agendado: “${routine.name}” ${schedule.daysLabel()} " +
                "às ${schedule.timeLabel()}.$exactNote"
        )
    }

    private fun openExactAlarmSettings() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                        data = Uri.parse("package:$packageName")
                    }
                )
            }
        } catch (_: Exception) {
            respond(
                "Não consegui abrir a tela de alarmes exatos neste aparelho.",
                record = false
            )
        }
    }

    // ---- motor de rotinas ------------------------------------------------------

    /**
     * Executa os passos em sequência com pequenas pausas, mostrando o
     * progresso e falando só o resumo final. Passo que falhar (resposta de
     * erro ou frase não entendida) não cancela os seguintes.
     */
    private fun runRoutine(
        routine: NexaRoutine,
        depth: Int = 0,
        onDone: ((List<String>) -> Unit)? = null
    ) {
        if (depth == 0 && activeExecutions > 0) {
            respond("Já estou executando outra coisa. Espera terminar.", record = false)
            onDone?.invoke(listOf("“${routine.name}” (ocupado)"))
            return
        }
        if (routine.steps.isEmpty()) {
            respond("A rotina “${routine.name}” não tem passos ainda.")
            onDone?.invoke(listOf("“${routine.name}” (sem passos)"))
            return
        }
        activeExecutions++
        val collector = mutableListOf<String>()
        responseCollectors.addLast(collector)
        lastHeard = routine.name
        showHeardText("Rotina: ${routine.name}")
        if (::responseView.isInitialized) {
            responseView.text = "Executando “${routine.name}”…"
        }

        // Se há passo de TV e ela está pareada mas desconectada, conecta
        // antes para os passos não caírem na fila de conexão um a um.
        val needsTv = routine.steps.any {
            val parsed = CommandParser.parse(it)
            parsed is NexaCommand.TvPower || parsed is NexaCommand.TvOpenApp ||
                parsed is NexaCommand.TvVolumeSet || parsed is NexaCommand.TvVolumeUp ||
                parsed is NexaCommand.TvVolumeDown || parsed is NexaCommand.TvMute ||
                parsed is NexaCommand.TvChannelUp || parsed is NexaCommand.TvChannelDown ||
                parsed is NexaCommand.TvHome || parsed is NexaCommand.TvBack ||
                parsed is NexaCommand.TvPause || parsed is NexaCommand.TvPlay
        }
        val startDelay = if (needsTv && isTvPaired() && !tvClient.isConnected) {
            connectTv()
            3_500L
        } else {
            250L
        }

        val failures = mutableListOf<String>()
        var index = 0

        fun finish() {
            responseCollectors.remove(collector)
            activeExecutions--
            val total = routine.steps.size
            val okCount = total - failures.size
            val summary = when {
                failures.isEmpty() ->
                    "Pronto: “${routine.name}” executada, $total de $total passos."
                okCount == 0 ->
                    "“${routine.name}” não conseguiu executar nenhum passo: " +
                        failures.joinToString("; ") + "."
                else ->
                    "“${routine.name}” executada com ressalvas: $okCount de " +
                        "$total passos. Falhou: " + failures.joinToString("; ") + "."
            }
            respond(summary, heard = routine.name)
            onDone?.invoke(failures)
        }

        fun nextStep() {
            if (index >= routine.steps.size) {
                // Espera respostas tardias (TV conectando) antes do resumo.
                mainHandler.postDelayed({ finish() }, 1_200)
                return
            }
            val step = NexaVariables.expandNow(
                routine.steps[index], Calendar.getInstance(), batteryPercentOrNull()
            )
            val stepNumber = index + 1
            index++
            if (::responseView.isInitialized) {
                responseView.text =
                    "“${routine.name}” — passo $stepNumber/${routine.steps.size}: $step"
            }
            // Passo = nome de ação personalizada (ou frase aprendida que
            // aponta para uma): executa e espera terminar.
            val effectiveStep = NexaMemoryStore.findLearned(this, step)
                ?.actionPhrase ?: step
            val customAction =
                NexaCustomActionStore.findBySpokenName(customActions, effectiveStep)
            if (customAction != null) {
                if (depth >= 3) {
                    failures.add("“$step” (aninhamento demais)")
                    mainHandler.postDelayed({ nextStep() }, 250)
                    return
                }
                runCustomAction(customAction, depth + 1) { nestedFailures ->
                    if (nestedFailures.isNotEmpty()) {
                        failures.add(
                            "“$step” (ação falhou em: " +
                                nestedFailures.joinToString("; ") + ")"
                        )
                    }
                    nextStep()
                }
                return
            }
            val resultsBefore = collector.size
            val parsed = CommandParser.parse(step)
            val nested = when (parsed) {
                is NexaCommand.RunRoutine ->
                    NexaRoutineStore.findBySpokenName(routines, parsed.name)
                is NexaCommand.Unknown ->
                    NexaRoutineStore.findBySpokenName(routines, step)
                else -> null
            }
            when {
                nested != null && nested.id != routine.id && depth < 3 -> {
                    // Rotina dentro de rotina: espera ela terminar de verdade.
                    runRoutine(nested, depth + 1) { nestedFailures ->
                        if (nestedFailures.isNotEmpty()) {
                            failures.add(
                                "“$step” (rotina falhou em: " +
                                    nestedFailures.joinToString("; ") + ")"
                            )
                        }
                        nextStep()
                    }
                    return
                }
                parsed is NexaCommand.Unknown && nested == null -> {
                    failures.add("“$step” (não entendi)")
                    mainHandler.postDelayed({ nextStep() }, 350)
                    return
                }
                else -> executeCommand(step)
            }
            // Pausa maior após ligar/abrir app na TV (ela demora a acordar).
            val delay = when (parsed) {
                is NexaCommand.TvPower -> 2_800L
                is NexaCommand.TvOpenApp -> 2_000L
                is NexaCommand.OpenApp -> 1_400L
                is NexaCommand.AskAi -> 15_000L
                is NexaCommand.AppAutomation -> 25_000L
                else -> 900L
            }
            mainHandler.postDelayed({
                val newResults = collector.drop(resultsBefore)
                val failure = newResults.firstOrNull { isFailureResponse(it) }
                if (failure != null) failures.add("“$step”")
                nextStep()
            }, delay)
        }

        mainHandler.postDelayed({ nextStep() }, startDelay)
    }

    private fun isFailureResponse(text: String): Boolean {
        val normalized = CommandParser.normalize(text)
        return normalized.startsWith("nao consegui") ||
            normalized.startsWith("nao achei") ||
            normalized.startsWith("nao encontrei") ||
            normalized.startsWith("ainda nao sei") ||
            normalized.startsWith("voce ainda nao pareou") ||
            normalized.startsWith("preciso da permissao") ||
            normalized.startsWith("preciso de permissao") ||
            normalized.startsWith("qual aplicativo") ||
            normalized.startsWith("para quem") ||
            normalized.contains("nao esta disponivel") ||
            normalized.contains("sem reconhecimento de voz")
    }

    // ---- ações personalizadas: tela (menu lateral) -------------------------

    private fun buildActionsPane(): LinearLayout {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(14), dp(2), dp(8))
        }
        root.addView(label("⚡ Ações personalizadas", 18f, COLOR_TEXT, bold = true))
        root.addView(label(
            "Monte a sua ação com blocos — no editor visual ou um por " +
                "linha no texto. Tem bloco de tela de qualquer app " +
                "(tocar, digitar, rolar até achar, esperar aparecer, " +
                "ler valor), variável, conta, se/senão e repetir: dá " +
                "para criar o que ainda não existe, sem IA. O nome é a " +
                "frase que você fala para executar (ex.: “hora de focar”). " +
                "Também dá para tocar em Executar, usar dentro de uma rotina " +
                "(passo = nome da ação) ou ensinar outra frase para ela.",
            13f, COLOR_MUTED
        ).apply { setPadding(0, dp(4), 0, dp(6)) })

        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        actionsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(actionsContainer)
        content.addView(actionButton("Nova ação", accent = true).apply {
            setOnClickListener { startActionEditor(null) }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })

        // Editor: nome (frase de voz) + passos "bloco: valor".
        val editor = card().apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }
        editor.addView(cardTitle("✏️", "Editor de ação"))
        actionNameInput = textField("Nome = frase de voz (ex.: hora de focar)")
        editor.addView(actionNameInput)
        actionStepsInput = textField("Passos, um bloco por linha").apply {
            isSingleLine = false
            minLines = 4
            gravity = Gravity.TOP
        }
        editor.addView(
            actionStepsInput,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        )
        val editorButtons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        editorButtons.addView(actionButton("Adicionar bloco").apply {
            setOnClickListener { showBlockTemplatePicker() }
        })
        editorButtons.addView(actionButton("Salvar ação", accent = true).apply {
            setOnClickListener { saveActionFromEditor() }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(8) })
        editor.addView(editorButtons)

        // Editor visual: montar tocando nos blocos, com campo quando
        // precisa, reordenar (↑ ↓), editar (✏️) e apagar (🗑). Ele
        // escreve as mesmas linhas do campo de texto acima — os dois
        // jeitos montam a mesma ação; nada foi removido.
        editor.addView(label(
            "🧩 Editor visual de blocos", 16f, COLOR_TEXT, bold = true
        ).apply { setPadding(0, dp(16), 0, dp(4)) })
        editor.addView(label(
            "Toque em “＋ Bloco”, escolha e preencha. Reordene com " +
                "↑ ↓. No “se” e no “repetir”, os blocos de dentro " +
                "ficam entre a abertura e o “fim” — mova o “fim” " +
                "para depois deles. O campo de texto acima continua " +
                "valendo como alternativa.",
            13f, COLOR_MUTED
        ))
        visualBlocksContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        editor.addView(visualBlocksContainer)
        editor.addView(actionButton("＋ Bloco", accent = true).apply {
            setOnClickListener { showVisualBlockCatalog() }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })
        // Texto editado à mão reflete nos blocos (com respiro).
        var visualRefresh: Runnable? = null
        actionStepsInput?.addTextChangedListener(
            object : android.text.TextWatcher {
                override fun beforeTextChanged(
                    s: CharSequence?, start: Int, count: Int, after: Int
                ) = Unit

                override fun onTextChanged(
                    s: CharSequence?, start: Int, before: Int, count: Int
                ) = Unit

                override fun afterTextChanged(s: android.text.Editable?) {
                    visualRefresh?.let { mainHandler.removeCallbacks(it) }
                    val refresh = Runnable { renderVisualBlocks() }
                    visualRefresh = refresh
                    mainHandler.postDelayed(refresh, 700)
                }
            }
        )
        renderVisualBlocks()

        editor.addView(label(NexaActionBlocks.HELP_TEXT, 12f, COLOR_MUTED).apply {
            setPadding(0, dp(12), 0, 0)
        })
        content.addView(editor)

        // Importar colando o JSON exportado de outra ação.
        val importCard = card().apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }
        importCard.addView(cardTitle("📋", "Importar ação"))
        importCard.addView(label(
            "Cole aqui o texto exportado de uma ação (JSON) e toque em Importar.",
            13f, COLOR_MUTED
        ).apply { setPadding(0, 0, 0, dp(8)) })
        actionImportInput = textField("{\"nome\": \"…\", \"passos\": [\"falar: olá\"]}").apply {
            isSingleLine = false
            minLines = 2
            gravity = Gravity.TOP
        }
        importCard.addView(actionImportInput)
        importCard.addView(actionButton("Importar", accent = true).apply {
            setOnClickListener { importActionFromText() }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })
        content.addView(importCard)

        val scroll = ScrollView(this).apply { addView(content) }
        root.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )
        return root
    }

    private fun renderCustomActions() {
        val container = actionsContainer ?: return
        container.removeAllViews()
        if (customActions.isEmpty()) {
            container.addView(label(
                "Nenhuma ação ainda. Toque em “Nova ação” para montar a primeira.",
                14f, COLOR_MUTED
            ).apply { setPadding(0, dp(8), 0, 0) })
            return
        }
        for (action in customActions) {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBg(COLOR_SURFACE, 14)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            }
            box.addView(label(
                "“${action.name}”" + if (action.builtin) "  •  exemplo" else "",
                16f, COLOR_TEXT, bold = true
            ))
            action.steps.forEachIndexed { index, step ->
                box.addView(label(
                    "${index + 1}. $step", 13f, COLOR_MUTED
                ).apply { setPadding(0, dp(2), 0, 0) })
            }
            val buttons = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, 0)
            }
            buttons.addView(actionButton("Executar", accent = true).apply {
                setOnClickListener {
                    closeDrawer()
                    selectTab(0)
                    runCustomAction(action)
                }
            })
            buttons.addView(actionButton("Editar").apply {
                setOnClickListener { startActionEditor(action) }
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(6) })
            buttons.addView(actionButton("Exportar").apply {
                setOnClickListener { exportAction(action) }
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(6) })
            buttons.addView(actionButton("Excluir").apply {
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Excluir “${action.name}”?")
                        .setMessage("A frase deixa de executar esta ação.")
                        .setPositiveButton("Excluir") { _, _ ->
                            customActions.removeAll { it.id == action.id }
                            NexaCustomActionStore.save(this@MainActivity, customActions)
                            renderCustomActions()
                        }
                        .setNegativeButton("Cancelar", null)
                        .show()
                }
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(6) })
            box.addView(buttons)
            container.addView(box)
        }
    }

    private fun startActionEditor(action: NexaCustomAction?) {
        editingActionId = action?.id
        actionNameInput?.setText(action?.name ?: "")
        actionStepsInput?.setText(action?.steps?.joinToString("\n") ?: "")
        renderVisualBlocks()
        actionNameInput?.requestFocus()
        respond(
            if (action == null) {
                "Nova ação: dê um nome (a frase de voz) e um bloco por linha."
            } else {
                "Editando “${action.name}”. Altere e toque em Salvar ação."
            },
            record = false
        )
    }

    private fun saveActionFromEditor() {
        val name = actionNameInput?.text?.toString()?.trim().orEmpty()
        val steps = actionStepsInput?.text?.toString()
            ?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }
            .orEmpty()
        val problem = actionSaveProblem(name, steps, editingActionId)
        if (problem != null) {
            respond(problem, record = false)
            return
        }
        val existing = customActions.firstOrNull { it.id == editingActionId }
        if (existing != null) {
            val index = customActions.indexOf(existing)
            customActions[index] = existing.copy(name = name, steps = steps)
        } else {
            customActions.add(
                NexaCustomAction(NexaCustomActionStore.newId(), name, steps)
            )
        }
        editingActionId = null
        NexaCustomActionStore.save(this, customActions)
        renderCustomActions()
        respond(
            "Ação “$name” salva com ${steps.size} passo(s). " +
                "É só falar “$name” para executar.",
            record = false
        )
    }

    /** null = pode salvar; senão, o motivo em linguagem simples. */
    private fun actionSaveProblem(
        name: String,
        steps: List<String>,
        editingId: String?
    ): String? {
        if (name.isBlank()) {
            return "A ação precisa de um nome — é a frase que você vai falar."
        }
        val errors = NexaActionBlocks.validate(steps)
        if (errors.isNotEmpty()) {
            return "Não salvei: " + errors.joinToString("; ") + "."
        }
        val normalizedName = CommandParser.normalize(name)
        if (customActions.any {
                it.id != editingId &&
                    CommandParser.normalize(it.name) == normalizedName
            }
        ) {
            return "Já existe uma ação chamada “$name”. Escolha outra frase."
        }
        if (NexaRoutineStore.findBySpokenName(routines, name) != null) {
            return "“$name” já é o nome de uma rotina. Escolha outra frase " +
                "para não confundir."
        }
        if (CommandParser.parse(name) !is NexaCommand.Unknown) {
            return "“$name” já é um comando que eu conheço. Escolha outra " +
                "frase para a ação, senão uma esconde a outra."
        }
        return null
    }

    private fun showBlockTemplatePicker() {
        val templates = NexaActionBlocks.TEMPLATES
        AlertDialog.Builder(this)
            .setTitle("Adicionar bloco")
            .setItems(templates.toTypedArray()) { _, which ->
                val current = actionStepsInput?.text?.toString().orEmpty()
                val updated = if (current.isBlank()) templates[which]
                else current.trimEnd() + "\n" + templates[which]
                actionStepsInput?.setText(updated)
                actionStepsInput?.setSelection(updated.length)
                actionStepsInput?.requestFocus()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ---- editor visual de blocos ------------------------------------------
    // Monta a ação tocando nos blocos; escreve as mesmas linhas do
    // campo de texto (que continua como alternativa).

    private fun editorStepLines(): MutableList<String> =
        actionStepsInput?.text?.toString()
            ?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }
            ?.toMutableList() ?: mutableListOf()

    private fun setEditorStepLines(lines: List<String>) {
        val joined = lines.joinToString("\n")
        actionStepsInput?.setText(joined)
        actionStepsInput?.setSelection(joined.length)
        renderVisualBlocks()
    }

    private fun renderVisualBlocks() {
        val container = visualBlocksContainer ?: return
        container.removeAllViews()
        val lines = editorStepLines()
        if (lines.isEmpty()) {
            container.addView(label(
                "Nenhum bloco ainda. Toque em “＋ Bloco” para começar.",
                13f, COLOR_MUTED
            ).apply { setPadding(0, dp(8), 0, 0) })
            return
        }
        lines.forEachIndexed { index, line ->
            val indent = when {
                line.startsWith("se:", ignoreCase = true) ||
                    CommandParser.normalize(line).startsWith("repetir") -> 0
                CommandParser.normalize(line) in
                    listOf("senao", "fim se", "fim repetir") -> 0
                else -> 1
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBg(COLOR_SURFACE_ALT, 12)
                setPadding(dp(10), dp(6), dp(6), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(6)
                    leftMargin = dp(indent * 18)
                }
            }
            row.addView(
                label("${index + 1}. $line", 14f, COLOR_TEXT),
                LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
            )
            fun smallButton(text: String, onClick: () -> Unit) =
                actionButton(text).apply {
                    setOnClickListener { onClick() }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { leftMargin = dp(4) }
                }
            row.addView(smallButton("↑") {
                if (index > 0) {
                    val updated = editorStepLines()
                    val moved = updated.removeAt(index)
                    updated.add(index - 1, moved)
                    setEditorStepLines(updated)
                }
            })
            row.addView(smallButton("↓") {
                val updated = editorStepLines()
                if (index < updated.lastIndex) {
                    val moved = updated.removeAt(index)
                    updated.add(index + 1, moved)
                    setEditorStepLines(updated)
                }
            })
            row.addView(smallButton("✏️") {
                promptText(
                    "Editar bloco", "bloco: valor", line
                ) { value ->
                    if (value.isNotBlank()) {
                        val updated = editorStepLines()
                        if (index in updated.indices) {
                            updated[index] = value.trim()
                            setEditorStepLines(updated)
                        }
                    }
                }
            })
            row.addView(smallButton("🗑") {
                val updated = editorStepLines()
                if (index in updated.indices) {
                    updated.removeAt(index)
                    setEditorStepLines(updated)
                }
            })
            container.addView(row)
        }
    }

    private fun showVisualBlockCatalog() {
        val catalog = NexaVisualBlocks.CATALOG
        AlertDialog.Builder(this)
            .setTitle("Adicionar bloco")
            .setItems(catalog.map { it.title }.toTypedArray()) { _, which ->
                val block = catalog[which]
                if (block.hint == null) {
                    setEditorStepLines(editorStepLines() + block.build(""))
                } else {
                    promptText(block.title, block.hint, block.defaultValue) {
                        value ->
                        if (value.isNotBlank()) {
                            setEditorStepLines(
                                editorStepLines() + block.build(value.trim())
                            )
                        }
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Diálogo simples de um campo, usado pelos editores visuais. */
    private fun promptText(
        title: String,
        hint: String,
        initial: String,
        onOk: (String) -> Unit
    ) {
        val input = textField(hint).apply {
            setText(initial)
            setSelection(initial.length)
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), 0)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(wrap)
            .setPositiveButton("OK") { _, _ ->
                onOk(input.text?.toString().orEmpty())
            }
            .setNegativeButton("Cancelar", null)
            .show()
        input.requestFocus()
    }

    // ---- caminhos gravados: listar e editar passos -------------------------

    private fun renderRecordedPaths() {
        val container = recordedPathsContainer ?: return
        container.removeAllViews()
        val paths = NexaRecordedPathStore.load(this)
        if (paths.isEmpty()) {
            container.addView(label(
                "Nenhum caminho gravado ainda. Diga “grava um caminho " +
                    "chamado teste”, toque nos botões do app e diga " +
                    "“para de gravar o caminho”.",
                13f, COLOR_MUTED
            ).apply { setPadding(0, dp(8), 0, 0) })
            return
        }
        for (path in paths) {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBg(COLOR_SURFACE_ALT, 14)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            }
            box.addView(label(
                "“${path.name}” — ${path.steps.size} passo(s)",
                16f, COLOR_TEXT, bold = true
            ))
            box.addView(label(path.packageName, 12f, COLOR_MUTED))
            path.steps.forEachIndexed { index, step ->
                box.addView(label(
                    "${index + 1}. ${NexaRecordedPathEditor.describe(step)}",
                    13f, COLOR_MUTED
                ).apply { setPadding(0, dp(2), 0, 0) })
            }
            val buttons = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, 0)
            }
            buttons.addView(actionButton("Executar", accent = true).apply {
                setOnClickListener {
                    runAutomationPlan(
                        NexaAppMaps.recordedPlan(path),
                        "executa o caminho ${path.name}"
                    )
                }
            })
            buttons.addView(actionButton("Editar passos").apply {
                setOnClickListener { showRecordedPathEditor(path.name) }
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(6) })
            buttons.addView(actionButton("Excluir").apply {
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Excluir o caminho “${path.name}”?")
                        .setPositiveButton("Excluir") { _, _ ->
                            NexaRecordedPathStore.save(
                                this@MainActivity,
                                NexaRecordedPathStore.load(this@MainActivity)
                                    .filter { it.name != path.name }
                            )
                            renderRecordedPaths()
                        }
                        .setNegativeButton("Cancelar", null)
                        .show()
                }
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(6) })
            box.addView(buttons)
            container.addView(box)
        }
    }

    /**
     * Editor de passos de um caminho gravado: cada passo pode subir,
     * descer, ser editado (nome do botão ou texto digitado) e
     * apagado; dá para acrescentar espera, digitação, condição
     * "se aparecer X, toca; senão, volta" e voltar. Salva na hora.
     */
    private fun showRecordedPathEditor(pathName: String) {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        val scroll = ScrollView(this).apply { addView(content) }

        fun currentPath(): NexaRecordedPath? =
            NexaRecordedPathStore.load(this).firstOrNull {
                it.name == pathName
            }

        fun saveSteps(steps: List<NexaAutoStep>) {
            val paths = NexaRecordedPathStore.load(this).map {
                if (it.name == pathName) it.copy(steps = steps) else it
            }
            NexaRecordedPathStore.save(this, paths)
            renderRecordedPaths()
        }

        lateinit var refresh: () -> Unit
        refresh = {
            content.removeAllViews()
            val path = currentPath()
            if (path == null) {
                content.addView(label(
                    "Este caminho não existe mais.", 14f, COLOR_MUTED
                ))
            } else {
                content.addView(label(
                    "${path.steps.size} passo(s) em ${path.packageName}. " +
                        "Edite, reordene com ↑ ↓ ou acrescente no fim.",
                    13f, COLOR_MUTED
                ))
                path.steps.forEachIndexed { index, step ->
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = roundedBg(COLOR_SURFACE_ALT, 12)
                        setPadding(dp(10), dp(6), dp(6), dp(6))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(6) }
                    }
                    row.addView(
                        label(
                            "${index + 1}. " +
                                NexaRecordedPathEditor.describe(step),
                            14f, COLOR_TEXT
                        ),
                        LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                        )
                    )
                    fun smallButton(text: String, onClick: () -> Unit) =
                        actionButton(text).apply {
                            setOnClickListener { onClick() }
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { leftMargin = dp(4) }
                        }
                    row.addView(smallButton("↑") {
                        currentPath()?.let {
                            saveSteps(
                                NexaRecordedPathEditor.move(
                                    it.steps, index, -1
                                )
                            )
                        }
                        refresh()
                    })
                    row.addView(smallButton("↓") {
                        currentPath()?.let {
                            saveSteps(
                                NexaRecordedPathEditor.move(
                                    it.steps, index, 1
                                )
                            )
                        }
                        refresh()
                    })
                    row.addView(smallButton("✏️") {
                        editRecordedStep(step) { edited ->
                            currentPath()?.let {
                                saveSteps(
                                    NexaRecordedPathEditor.replace(
                                        it.steps, index, edited
                                    )
                                )
                            }
                            refresh()
                        }
                    })
                    row.addView(smallButton("🗑") {
                        currentPath()?.let {
                            saveSteps(
                                NexaRecordedPathEditor.delete(it.steps, index)
                            )
                        }
                        refresh()
                    })
                    content.addView(row)
                }

                content.addView(label(
                    "Acrescentar no fim (depois reordene com ↑ ↓):",
                    13f, COLOR_MUTED
                ).apply { setPadding(0, dp(14), 0, dp(4)) })
                val addRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                fun addButton(text: String, onClick: () -> Unit) =
                    actionButton(text).apply {
                        setOnClickListener { onClick() }
                        layoutParams = LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                        ).apply { leftMargin = dp(4) }
                    }
                addRow.addView(addButton("＋ Espera") {
                    promptText("Inserir espera", "Segundos", "2") { value ->
                        val seconds = value.replace(',', '.')
                            .toDoubleOrNull()
                        if (seconds != null) {
                            currentPath()?.let {
                                saveSteps(
                                    NexaRecordedPathEditor.insert(
                                        it.steps, it.steps.size,
                                        NexaRecordedPathEditor
                                            .waitStep(seconds)
                                    )
                                )
                            }
                            refresh()
                        }
                    }
                })
                addRow.addView(addButton("＋ Digitar") {
                    promptText(
                        "Inserir digitação", "Texto para digitar", ""
                    ) { value ->
                        if (value.isNotBlank()) {
                            currentPath()?.let {
                                saveSteps(
                                    NexaRecordedPathEditor.insert(
                                        it.steps, it.steps.size,
                                        NexaRecordedPathEditor
                                            .typeStep(value)
                                    )
                                )
                            }
                            refresh()
                        }
                    }
                })
                content.addView(addRow)
                val addRow2 = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(6), 0, 0)
                }
                addRow2.addView(addButton("＋ Condição") {
                    promptText(
                        "Se aparecer…, toca; senão, volta",
                        "Nome do botão", ""
                    ) { value ->
                        if (value.isNotBlank()) {
                            currentPath()?.let {
                                saveSteps(
                                    NexaRecordedPathEditor.insert(
                                        it.steps, it.steps.size,
                                        NexaRecordedPathEditor
                                            .conditionStep(value)
                                    )
                                )
                            }
                            refresh()
                        }
                    }
                })
                addRow2.addView(addButton("＋ Voltar") {
                    currentPath()?.let {
                        saveSteps(
                            NexaRecordedPathEditor.insert(
                                it.steps, it.steps.size,
                                NexaRecordedPathEditor.backStep()
                            )
                        )
                    }
                    refresh()
                })
                content.addView(addRow2)
            }
        }
        refresh()
        AlertDialog.Builder(this)
            .setTitle("Editar caminho “$pathName”")
            .setView(scroll)
            .setPositiveButton("Fechar", null)
            .show()
    }

    /** Edita o campo principal de um passo gravado, conforme o tipo. */
    private fun editRecordedStep(
        step: NexaAutoStep,
        onEdited: (NexaAutoStep) -> Unit
    ) {
        when (step.kind) {
            NexaAutoStep.TYPE -> promptText(
                "Texto digitado", "Texto", step.text.orEmpty()
            ) { value ->
                if (value.isNotBlank()) {
                    onEdited(NexaRecordedPathEditor.withText(step, value))
                }
            }
            NexaAutoStep.WAIT_MS -> promptText(
                "Espera (segundos)", "Segundos",
                ((step.text?.toLongOrNull() ?: 0L) / 1000.0)
                    .toString().replace('.', ',')
            ) { value ->
                val seconds = value.replace(',', '.').toDoubleOrNull()
                if (seconds != null) {
                    onEdited(NexaRecordedPathEditor.waitStep(seconds))
                }
            }
            NexaAutoStep.BACK -> respond(
                "O passo Voltar não tem o que editar; apague se não quiser.",
                record = false
            )
            else -> promptText(
                "Nome do botão na tela", "Nome",
                step.labels.firstOrNull().orEmpty()
            ) { value ->
                if (value.isNotBlank()) {
                    onEdited(NexaRecordedPathEditor.withLabel(step, value))
                }
            }
        }
    }

    private fun exportAction(action: NexaCustomAction) {
        val json = NexaCustomActionStore.exportJson(action)
        try {
            val clipboard = getSystemService(ClipboardManager::class.java)
            clipboard?.setPrimaryClip(ClipData.newPlainText("Ação do Nexa", json))
        } catch (_: Exception) {
            // Sem área de transferência: o diálogo abaixo mostra o texto.
        }
        AlertDialog.Builder(this)
            .setTitle("Exportar “${action.name}”")
            .setMessage("Copiei para a área de transferência. É só colar onde " +
                "quiser guardar ou mandar:\n\n$json")
            .setPositiveButton("Fechar", null)
            .show()
    }

    private fun importActionFromText() {
        val raw = actionImportInput?.text?.toString().orEmpty()
        val imported = NexaCustomActionStore.importJson(raw)
        if (imported == null) {
            respond(
                "Não entendi esse texto. Cole o JSON exportado de uma ação, " +
                    "no formato {\"nome\": \"…\", \"passos\": [\"falar: olá\"]}.",
                record = false
            )
            return
        }
        val (name, steps) = imported
        val problem = actionSaveProblem(name, steps, editingId = null)
        if (problem != null) {
            respond("Não importei: $problem", record = false)
            return
        }
        customActions.add(
            NexaCustomAction(NexaCustomActionStore.newId(), name, steps)
        )
        NexaCustomActionStore.save(this, customActions)
        actionImportInput?.text?.clear()
        renderCustomActions()
        respond(
            "Ação “$name” importada com ${steps.size} passo(s). " +
                "Fale “$name” para executar.",
            record = false
        )
    }

    // ---- ações personalizadas: execução ------------------------------------

    /**
     * Executa uma ação personalizada em sequência, com progresso na tela.
     * Passo que falhar é reportado no resumo e não cancela os seguintes.
     * [depth] limita aninhamento ação↔rotina↔comando (sem laço infinito).
     */
    private fun runCustomAction(
        action: NexaCustomAction,
        depth: Int = 0,
        onDone: ((List<String>) -> Unit)? = null
    ) {
        if (depth == 0 && activeExecutions > 0) {
            respond(
                "Já estou executando outra coisa. Espera terminar.",
                record = false
            )
            onDone?.invoke(listOf("“${action.name}” (ocupado)"))
            return
        }
        if (action.steps.isEmpty()) {
            respond("A ação “${action.name}” não tem passos ainda.")
            onDone?.invoke(listOf("“${action.name}” (sem passos)"))
            return
        }
        val program = NexaActionProgram.parse(action.steps)
        if (program.errors.isNotEmpty() || program.nodes.isEmpty()) {
            val reason = program.errors.firstOrNull()
                ?: "a ação não tem blocos executáveis"
            respond("Não executei “${action.name}”: $reason")
            onDone?.invoke(listOf("“${action.name}” ($reason)"))
            return
        }
        activeExecutions++
        val collector = mutableListOf<String>()
        responseCollectors.addLast(collector)
        lastHeard = action.name
        showHeardText("Ação: ${action.name}")
        if (::responseView.isInitialized) {
            responseView.text = "Executando “${action.name}”…"
        }
        val failures = mutableListOf<String>()
        val notes = mutableListOf<String>()
        // Variáveis da ação: nascem vazias, morrem no fim. {resposta}
        // continua sendo a última resposta HTTP, como antes.
        val variables = mutableMapOf<String, String>()
        var lastHttpResponse: String? = null
        var executedLeaves = 0
        var aborted = false

        fun expand(raw: String): String {
            val withBuiltins = NexaVariables.expandNow(
                raw, Calendar.getInstance(),
                batteryPercentOrNull(), lastHttpResponse, currentWifiSsid()
            )
            return NexaVariables.expand(withBuiltins, variables)
        }

        fun finish() {
            responseCollectors.remove(collector)
            activeExecutions--
            val summary = when {
                failures.isEmpty() ->
                    "Pronto: “${action.name}” executada, " +
                        "$executedLeaves passo(s) sem falha."
                executedLeaves == 0 ->
                    "“${action.name}” não conseguiu executar nenhum passo: " +
                        failures.joinToString("; ") + "."
                else ->
                    "“${action.name}” executada com ressalvas: " +
                        "$executedLeaves passo(s) tentados. Falhou: " +
                        failures.joinToString("; ") + "."
            }
            val full = if (notes.isEmpty()) summary
            else summary + " " + notes.joinToString(" ")
            respond(full, heard = action.name)
            onDone?.invoke(failures)
        }

        fun logicEnv(): NexaLogicEnv {
            val now = Calendar.getInstance()
            val service = NexaAccessibilityService.instance()
            return NexaLogicEnv(
                batteryPercent = batteryPercentOrNull(),
                charging = batteryChargingOrNull(),
                hour = now.get(Calendar.HOUR_OF_DAY),
                minute = now.get(Calendar.MINUTE),
                wifiSsid = currentWifiSsid(),
                variables = variables,
                screenHas = { label ->
                    service?.screenHasLabel(expand(label)) == true
                }
            )
        }

        // Interpretador do programa: folhas em sequência, se/senão
        // escolhe o ramo, repetir roda o corpo (com teto de voltas e
        // de passos, para nunca virar laço infinito).
        fun executeNodes(nodes: List<NexaProgramNode>, done: () -> Unit) {
            if (nodes.isEmpty() || aborted) {
                done()
                return
            }
            val node = nodes.first()
            val rest = nodes.drop(1)
            when (node) {
                is NexaProgramNode.Leaf -> {
                    if (executedLeaves >= 500) {
                        aborted = true
                        failures.add(
                            "parei depois de 500 passos " +
                                "(repetição demais numa ação só)"
                        )
                        done()
                        return
                    }
                    executedLeaves++
                    // Guardar/conta/ler tratam a própria variável:
                    // expandir a linha antes estragaria o nome dela.
                    val rawBlock = node.block
                    val block = if (rawBlock is NexaActionBlock.Assign ||
                        rawBlock is NexaActionBlock.ReadScreen
                    ) {
                        rawBlock
                    } else {
                        NexaActionBlocks.parse(expand(node.line)).block
                            ?: rawBlock
                    }
                    if (::responseView.isInitialized) {
                        responseView.text =
                            "“${action.name}”: ${expand(node.line)}"
                    }
                    executeActionBlock(
                        block, depth, collector, variables,
                        { expand(it) }
                    ) { ok, message ->
                        if (block is NexaActionBlock.HttpCall &&
                            message.isNotBlank()
                        ) {
                            lastHttpResponse = message
                        }
                        if (!ok) {
                            failures.add(
                                "“${node.line}”" +
                                    if (message.isNotBlank()) {
                                        " ($message)"
                                    } else {
                                        ""
                                    }
                            )
                        } else if (message.isNotBlank()) {
                            notes.add(message)
                        }
                        executeNodes(rest, done)
                    }
                }
                is NexaProgramNode.If -> {
                    val needsScreen =
                        node.condition is NexaLogic.Condition.ScreenHas
                    if (needsScreen &&
                        NexaAccessibilityService.instance() == null
                    ) {
                        failures.add(
                            "“se: ${node.conditionText}” (precisa da " +
                                "acessibilidade ligada para olhar a tela)"
                        )
                        executeNodes(rest, done)
                        return
                    }
                    val branch = if (node.condition.evaluate(logicEnv())) {
                        node.thenNodes
                    } else {
                        node.elseNodes
                    }
                    executeNodes(branch) { executeNodes(rest, done) }
                }
                is NexaProgramNode.Repeat -> {
                    val until = node.untilLabel
                    if (until == null) {
                        var remaining = node.times ?: 1
                        fun loop() {
                            if (remaining <= 0 || aborted) {
                                executeNodes(rest, done)
                            } else {
                                remaining--
                                executeNodes(node.body) { loop() }
                            }
                        }
                        loop()
                    } else {
                        val service = NexaAccessibilityService.instance()
                        if (service == null) {
                            failures.add(
                                "“repetir até aparecer: $until” (precisa " +
                                    "da acessibilidade ligada)"
                            )
                            executeNodes(rest, done)
                            return
                        }
                        var rounds = 0
                        fun loop() {
                            when {
                                aborted -> executeNodes(rest, done)
                                service.screenHasLabel(expand(until)) ->
                                    executeNodes(rest, done)
                                rounds >= 30 -> {
                                    failures.add(
                                        "“repetir até aparecer: $until” " +
                                            "(não apareceu depois de " +
                                            "30 voltas)"
                                    )
                                    executeNodes(rest, done)
                                }
                                else -> {
                                    rounds++
                                    executeNodes(node.body) {
                                        mainHandler.postDelayed(
                                            { loop() }, 400
                                        )
                                    }
                                }
                            }
                        }
                        loop()
                    }
                }
            }
        }

        mainHandler.postDelayed({
            executeNodes(program.nodes) {
                mainHandler.postDelayed({ finish() }, 400)
            }
        }, 200)
    }

    /** SSID do wifi atual, ou null (sem wifi/sem permissão de ler). */
    private fun currentWifiSsid(): String? = try {
        val wifi = applicationContext
            .getSystemService(Context.WIFI_SERVICE)
            as? android.net.wifi.WifiManager
        @Suppress("DEPRECATION")
        wifi?.connectionInfo?.ssid?.trim()?.trim('"')
            ?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" }
    } catch (_: Exception) {
        null
    }

    private fun batteryChargingOrNull(): Boolean? {
        val intent = registerReceiver(
            null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        ) ?: return null
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        return status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
    }

    /** Executa um bloco e chama [done] com (sucesso, recado para o resumo). */
    private fun executeActionBlock(
        block: NexaActionBlock,
        depth: Int,
        collector: MutableList<String>,
        variables: MutableMap<String, String>,
        expand: (String) -> String,
        done: (Boolean, String) -> Unit
    ) {
        when (block) {
            is NexaActionBlock.Speak -> {
                if (::responseView.isInitialized) responseView.text = block.text
                speak(block.text)
                // Respiro proporcional para a fala não atropelar o próximo passo.
                val delay = (700L + block.text.length * 55L).coerceAtMost(6_000L)
                mainHandler.postDelayed({ done(true, "") }, delay)
            }
            is NexaActionBlock.Wait -> {
                mainHandler.postDelayed(
                    { done(true, "") },
                    (block.seconds * 1_000).toLong()
                )
            }
            is NexaActionBlock.Vibrate -> {
                val ok = vibratePhone(block.millis)
                mainHandler.postDelayed(
                    { done(ok, if (ok) "" else "não consegui vibrar") }, 350
                )
            }
            is NexaActionBlock.Flashlight -> {
                val before = collector.size
                setFlashlight(block.turnOn)
                waitStepResult(collector, before, 500, done)
            }
            is NexaActionBlock.MediaVolume -> {
                val before = collector.size
                phoneVolume(NexaCommand.PhoneVolume("media", null, block.percent))
                waitStepResult(collector, before, 500, done)
            }
            is NexaActionBlock.Brightness -> {
                val before = collector.size
                setBrightness(NexaCommand.Brightness(null, block.percent))
                waitStepResult(collector, before, 700, done)
            }
            is NexaActionBlock.OpenApp -> {
                val before = collector.size
                openAppByName(block.name)
                waitStepResult(collector, before, 1_600, done)
            }
            is NexaActionBlock.OpenLink -> {
                val before = collector.size
                openSite(block.url)
                waitStepResult(collector, before, 700, done)
            }
            is NexaActionBlock.HttpCall -> {
                Thread {
                    val result = NexaActionHttp.call(block.url, block.body)
                    runOnUiThread {
                        if (::responseView.isInitialized) {
                            responseView.text = result.message
                        }
                        // Resposta curta falada já; também entra no resumo
                        // quando a ação roda dentro de rotina.
                        if (depth == 0) speak(result.message)
                        done(result.ok, result.message)
                    }
                }.start()
            }
            is NexaActionBlock.Global -> {
                val service = NexaAccessibilityService.instance()
                if (service == null) {
                    done(
                        false,
                        "precisa da acessibilidade ligada (aba Acessibilidade)"
                    )
                } else {
                    // Na faixa, ela precisa sair antes de voltar.
                    if (stripMode && block.action == "back") {
                        service.performDelayed(block.action, 850)
                        mainHandler.postDelayed({ finishStripAfterGlobalAction() }, 300)
                    } else {
                        service.performDelayed(block.action, 450)
                    }
                    mainHandler.postDelayed({ done(true, "") }, 800)
                }
            }
            is NexaActionBlock.Routine -> {
                val routine = NexaRoutineStore.findBySpokenName(routines, block.name)
                when {
                    routine == null ->
                        done(false, "não achei a rotina “${block.name}”")
                    depth >= 3 ->
                        done(false, "aninhamento demais (ação dentro de rotina dentro de ação…)")
                    else -> runRoutine(routine, depth + 1) { nestedFailures ->
                        done(
                            nestedFailures.isEmpty(),
                            if (nestedFailures.isEmpty()) ""
                            else "rotina “${routine.name}” falhou em: " +
                                nestedFailures.joinToString("; ")
                        )
                    }
                }
            }
            is NexaActionBlock.Command -> {
                executePhraseAsStep(block.phrase, depth, collector, done)
            }
            // ---- blocos de tela genéricos (qualquer app, sem IA) ----
            is NexaActionBlock.Tap -> {
                val service = NexaAccessibilityService.instance()
                if (service == null) {
                    done(false, "precisa da acessibilidade ligada (aba Acessibilidade)")
                } else {
                    service.screenTap(block.label, scroll = true) { ok ->
                        done(
                            ok,
                            if (ok) "" else "não achei “${block.label}” " +
                                "na tela para tocar"
                        )
                    }
                }
            }
            is NexaActionBlock.TypeText -> {
                val service = NexaAccessibilityService.instance()
                if (service == null) {
                    done(false, "precisa da acessibilidade ligada (aba Acessibilidade)")
                } else {
                    service.screenType(block.text, block.field) { ok ->
                        done(
                            ok,
                            if (ok) "" else if (block.field != null) {
                                "não achei o campo “${block.field}” para digitar"
                            } else {
                                "não achei campo para digitar na tela"
                            }
                        )
                    }
                }
            }
            is NexaActionBlock.ScrollUntil -> {
                val service = NexaAccessibilityService.instance()
                if (service == null) {
                    done(false, "precisa da acessibilidade ligada (aba Acessibilidade)")
                } else {
                    service.screenScrollUntil(block.label) { ok ->
                        done(
                            ok,
                            if (ok) "" else "rolei e não achei " +
                                "“${block.label}” na tela"
                        )
                    }
                }
            }
            is NexaActionBlock.Scroll -> {
                val service = NexaAccessibilityService.instance()
                if (service == null) {
                    done(false, "precisa da acessibilidade ligada (aba Acessibilidade)")
                } else {
                    val ok = service.screenScrollOnce(block.forward)
                    mainHandler.postDelayed(
                        {
                            done(
                                ok,
                                if (ok) "" else "não consegui rolar a tela"
                            )
                        },
                        500
                    )
                }
            }
            is NexaActionBlock.WaitAppear -> {
                val service = NexaAccessibilityService.instance()
                if (service == null) {
                    done(false, "precisa da acessibilidade ligada (aba Acessibilidade)")
                } else {
                    service.screenWaitAppear(
                        block.label, block.timeoutSeconds * 1_000L
                    ) { ok ->
                        done(
                            ok,
                            if (ok) "" else "“${block.label}” não " +
                                "apareceu em ${block.timeoutSeconds}s"
                        )
                    }
                }
            }
            is NexaActionBlock.ReadScreen -> {
                val service = NexaAccessibilityService.instance()
                if (service == null) {
                    done(false, "precisa da acessibilidade ligada (aba Acessibilidade)")
                } else {
                    val label = block.label?.let { expand(it) }
                    val value = service.screenReadValue(label)
                    if (value.isNullOrBlank()) {
                        done(
                            false,
                            if (label == null) {
                                "não consegui ler texto da tela"
                            } else {
                                "não achei “$label” na tela para ler"
                            }
                        )
                    } else {
                        variables[block.variable] = value
                        done(
                            true,
                            "{${block.variable}} = " +
                                value.take(80) +
                                if (value.length > 80) "…" else ""
                        )
                    }
                }
            }
            is NexaActionBlock.Assign -> {
                if (block.calc) {
                    // Conta enxerga variáveis da ação + as de sempre
                    // ({bateria}, {hora}... quando tiverem número).
                    val merged = NexaVariables.values(
                        Calendar.getInstance(), batteryPercentOrNull(),
                        null, currentWifiSsid(), batteryChargingOrNull()
                    ) + variables
                    val result = NexaLogic.calculate(
                        block.expression, merged
                    )
                    if (result == null) {
                        done(
                            false,
                            "não consegui fazer a conta " +
                                "“${block.expression}” (variável sem " +
                                "número ou divisão por zero)"
                        )
                    } else {
                        val formatted = NexaLogic.formatNumber(result)
                        variables[block.variable] = formatted
                        done(true, "{${block.variable}} = $formatted")
                    }
                } else {
                    val value = expand(block.expression)
                    variables[block.variable] = value
                    done(true, "")
                }
            }
        }
    }

    /**
     * Passo "comando: <frase>": se a frase é ação/rotina/aprendizado,
     * executa aninhado esperando terminar; senão, comando normal do Nexa.
     */
    private fun executePhraseAsStep(
        phrase: String,
        depth: Int,
        collector: MutableList<String>,
        done: (Boolean, String) -> Unit
    ) {
        // Aprendizado aponta para outra frase (pode ser uma ação).
        val learned = NexaMemoryStore.findLearned(this, phrase)
        if (learned != null &&
            CommandParser.normalize(learned.actionPhrase) !=
            CommandParser.normalize(phrase)
        ) {
            if (depth >= 3) {
                done(false, "aninhamento demais")
                return
            }
            executePhraseAsStep(learned.actionPhrase, depth + 1, collector, done)
            return
        }
        val action = NexaCustomActionStore.findBySpokenName(customActions, phrase)
        if (action != null) {
            if (depth >= 3) {
                done(false, "aninhamento demais (ação chamando ação…)")
                return
            }
            runCustomAction(action, depth + 1) { nestedFailures ->
                done(
                    nestedFailures.isEmpty(),
                    if (nestedFailures.isEmpty()) ""
                    else "ação “${action.name}” falhou em: " +
                        nestedFailures.joinToString("; ")
                )
            }
            return
        }
        val parsed = CommandParser.parse(phrase)
        val routine = when (parsed) {
            is NexaCommand.RunRoutine ->
                NexaRoutineStore.findBySpokenName(routines, parsed.name)
            is NexaCommand.Unknown ->
                NexaRoutineStore.findBySpokenName(routines, phrase)
            else -> null
        }
        if (routine != null) {
            if (depth >= 3) {
                done(false, "aninhamento demais")
                return
            }
            runRoutine(routine, depth + 1) { nestedFailures ->
                done(
                    nestedFailures.isEmpty(),
                    if (nestedFailures.isEmpty()) ""
                    else "rotina “${routine.name}” falhou em: " +
                        nestedFailures.joinToString("; ")
                )
            }
            return
        }
        if (parsed is NexaCommand.Unknown) {
            done(false, "não entendi o comando “$phrase”")
            return
        }
        val before = collector.size
        executeCommand(phrase)
        val delay = when (parsed) {
            is NexaCommand.TvPower -> 2_800L
            is NexaCommand.TvOpenApp -> 2_000L
            is NexaCommand.OpenApp -> 1_600L
            is NexaCommand.AskAi -> 15_000L
                is NexaCommand.AppAutomation -> 25_000L
            else -> 900L
        }
        waitStepResult(collector, before, delay, done)
    }

    /** Espera a resposta coletada do passo e traduz para sucesso/falha. */
    private fun waitStepResult(
        collector: MutableList<String>,
        resultsBefore: Int,
        delayMs: Long,
        done: (Boolean, String) -> Unit
    ) {
        mainHandler.postDelayed({
            val failure = collector.drop(resultsBefore)
                .firstOrNull { isFailureResponse(it) }
            if (failure != null) done(false, failure) else done(true, "")
        }, delayMs)
    }

    private fun vibratePhone(millis: Long): Boolean = try {
        val vibrator = getSystemService(Vibrator::class.java)
        if (vibrator == null || !vibrator.hasVibrator()) {
            false
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(
                VibrationEffect.createOneShot(millis, VibrationEffect.DEFAULT_AMPLITUDE)
            )
            true
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(millis)
            true
        }
    } catch (_: Exception) {
        false
    }

    // ---- menu lateral: biblioteca de comandos -----------------------------------

    private fun buildDrawer(): LinearLayout {
        val drawer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COLOR_BG)
            setPadding(dp(18), dp(20), dp(14), dp(16))
            elevation = dp(16).toFloat()
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val headerTexts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        drawerHeaderTitle = label("Mais", 24f, COLOR_TEXT, bold = true)
        headerTexts.addView(drawerHeaderTitle)
        drawerHeaderSubtitle = label(
            "Tudo do Nexa num lugar só",
            12f, COLOR_MUTED
        ).apply { setPadding(0, dp(2), 0, 0) }
        headerTexts.addView(drawerHeaderSubtitle)
        header.addView(
            headerTexts,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        header.addView(
            iconButton("+", "Adicionar") { showAddSheet() },
            LinearLayout.LayoutParams(dp(42), dp(42))
        )
        header.addView(
            iconButton("✕", "Fechar menu") { closeDrawer() },
            LinearLayout.LayoutParams(dp(42), dp(42)).apply { leftMargin = dp(8) }
        )
        drawer.addView(header)

        // Alternância do menu lateral: Biblioteca | ⚡ Ações personalizadas.
        // A home continua limpa; criar ação mora aqui dentro.
        val toggleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(14), 0, 0)
        }
        val menuButton = actionButton("☰ Menu", accent = true).apply {
            setOnClickListener { showDrawerPane(pane = 0) }
        }
        toggleRow.addView(menuButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            .apply { rightMargin = dp(8) })
        drawerLibraryButton = actionButton("📚 Biblioteca").apply {
            setOnClickListener { showDrawerPane(pane = 1) }
        }
        toggleRow.addView(drawerLibraryButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        drawerActionsButton = actionButton("⚡ Ações").apply {
            setOnClickListener { showDrawerPane(pane = 2) }
        }
        toggleRow.addView(drawerActionsButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            .apply { leftMargin = dp(8) })
        drawer.addView(toggleRow)

        val menuPane = buildDrawerMenuPane()
        drawerMenuPane = menuPane
        drawer.addView(
            menuPane,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )

        val libraryPane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        this.libraryPane = libraryPane
        librarySearchInput = textField("Buscar comando…").apply {
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(s: android.text.Editable?) {
                    renderLibrary(s?.toString().orEmpty())
                }
            })
        }
        libraryPane.addView(
            librarySearchInput,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        )
        libraryPane.addView(label(
            "✅ funciona  •  🔐 precisa ligar algo  •  ⏳ planejado  •  ⛔ Android não deixa direto",
            11f, COLOR_MUTED
        ).apply { setPadding(0, dp(10), 0, dp(4)) })

        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        libraryContainer = container
        val scroll = ScrollView(this).apply { addView(container) }
        libraryPane.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )
        drawer.addView(
            libraryPane,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )

        val actionsPane = buildActionsPane()
        this.actionsPane = actionsPane
        actionsPane.visibility = View.GONE
        drawer.addView(
            actionsPane,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )
        renderLibrary("")
        renderCustomActions()
        return drawer
    }

    /** Painéis do menu lateral: 0 menu (cartões), 1 biblioteca, 2 ações. */
    private fun showDrawerPane(pane: Int) {
        drawerMenuPane?.visibility = if (pane == 0) View.VISIBLE else View.GONE
        libraryPane?.visibility = if (pane == 1) View.VISIBLE else View.GONE
        actionsPane?.visibility = if (pane == 2) View.VISIBLE else View.GONE
        drawerHeaderTitle?.text = when (pane) {
            1 -> "📚 Biblioteca"
            2 -> "⚡ Ações"
            else -> "Mais"
        }
        drawerHeaderSubtitle?.text = when (pane) {
            1 -> "${NexaCommandLibrary.totalCommands} comandos • toque para executar"
            2 -> "Ações montadas por você, com blocos"
            else -> "Tudo do Nexa num lugar só"
        }
        drawerLibraryButton?.apply {
            background = roundedBg(if (pane == 1) COLOR_ACCENT else COLOR_SURFACE_ALT, 12)
            setTextColor(if (pane == 1) Color.parseColor("#06251F") else COLOR_TEXT)
        }
        drawerActionsButton?.apply {
            background = roundedBg(if (pane == 2) COLOR_ACCENT else COLOR_SURFACE_ALT, 12)
            setTextColor(if (pane == 2) Color.parseColor("#06251F") else COLOR_TEXT)
        }
        if (pane == 2) renderCustomActions()
    }

    /** Cartão grande arredondado estilo Alexa: ícone + nome, 2 por linha. */
    private fun drawerCard(icon: String, name: String, onClick: () -> Unit): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(COLOR_SURFACE)
                setStroke(dp(1), COLOR_SURFACE_ALT)
            }
            setPadding(dp(14), dp(16), dp(10), dp(16))
            contentDescription = name
            isClickable = true
            setOnClickListener { onClick() }
            addView(label(icon, 20f, COLOR_ACCENT))
            addView(label(name, 14f, COLOR_TEXT, bold = true).apply {
                setPadding(dp(10), 0, 0, 0)
            })
        }

    private fun drawerGoTab(index: Int) {
        closeDrawer()
        selectTab(index)
    }

    private fun drawerGoLibrary(query: String) {
        showDrawerPane(pane = 1)
        librarySearchInput?.setText(query)
        renderLibrary(query)
    }

    /**
     * Menu lateral estilo Alexa: grade de cartões 2 colunas pras áreas
     * reais do Nexa, favoritos e lista simples embaixo. Nada falso:
     * cada cartão leva a uma aba, painel ou busca da biblioteca.
     */
    private fun buildDrawerMenuPane(): LinearLayout {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(14), 0, dp(8))
        }

        val cards = listOf<Triple<String, String, () -> Unit>>(
            Triple("🎵", "Música e mais") { drawerGoLibrary("música") },
            Triple("💬", "Comunicação") { drawerGoLibrary("mensagem") },
            Triple("📝", "Listas e notas") { drawerGoTab(5) },
            Triple("🔔", "Lembretes") { drawerGoTab(4) },
            Triple("🔁", "Rotinas") { drawerGoTab(4) },
            Triple("⏰", "Alarmes e timers") { drawerGoLibrary("alarme") },
            Triple("📅", "Calendário") { drawerGoLibrary("data") },
            Triple("📚", "Biblioteca") { showDrawerPane(pane = 1) },
            Triple("📺", "Dispositivos / TV") { drawerGoTab(1) },
            Triple("⚡", "Ações") { showDrawerPane(pane = 2) },
            Triple("🧠", "Memória") { drawerGoTab(5) },
            Triple("🤖", "IA") { drawerGoTab(2) },
            Triple("🎙️", "Assistente padrão") { drawerGoTab(2) }
        )
        cards.chunked(2).forEach { rowCards ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, 0)
            }
            rowCards.forEachIndexed { i, (icon, name, action) ->
                row.addView(
                    drawerCard(icon, name, action),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { if (i == 0) rightMargin = dp(8) }
                )
            }
            if (rowCards.size == 1) {
                row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            }
            content.addView(row)
        }

        // Favoritos: comandos rápidos, um toque executa.
        content.addView(label("⭐ Favoritos", 16f, COLOR_TEXT, bold = true).apply {
            setPadding(0, dp(20), 0, dp(8))
        })
        val favorites = listOf("liga a TV", "toca música", "modo cinema", "que horas são")
        val favScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val favRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        favorites.forEach { phrase ->
            favRow.addView(
                chip(phrase) {
                    closeDrawer()
                    selectTab(0)
                    executeCommand(phrase)
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(8) }
            )
        }
        favScroll.addView(favRow)
        content.addView(favScroll)

        // Lista simples embaixo, como na Alexa.
        val listItems = listOf<Triple<String, String, () -> Unit>>(
            Triple("⚙️", "Configurações") { drawerGoTab(2) },
            Triple("🕘", "Histórico / Bate-papos") { drawerGoTab(3) },
            Triple("🔒", "Privacidade / Memória") { drawerGoTab(5) }
        )
        listItems.forEach { (icon, name, action) ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(16), dp(4), dp(4))
                contentDescription = name
                isClickable = true
                setOnClickListener { action() }
            }
            item.addView(label(icon, 18f, COLOR_MUTED))
            item.addView(label(name, 16f, COLOR_TEXT).apply {
                setPadding(dp(14), 0, 0, 0)
            })
            content.addView(item)
        }

        val scroll = ScrollView(this).apply { addView(content) }
        root.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )
        return root
    }

    /** Folha "Adicionar" do botão +, estilo Alexa. */
    private fun showAddSheet() {
        val items = arrayOf(
            "🔁  Rotina", "🔔  Lembrete / agendamento", "⏰  Alarme",
            "⚡  Ação personalizada", "📺  Dispositivo / TV", "📝  Lista / nota"
        )
        AlertDialog.Builder(this)
            .setTitle("Adicionar")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> { drawerGoTab(4); startRoutineEditor(null) }
                    1 -> drawerGoTab(4)
                    2 -> fillTypedBar("alarme para ")
                    3 -> { showDrawerPane(pane = 2); startActionEditor(null) }
                    4 -> drawerGoTab(1)
                    5 -> fillTypedBar("lembra que ")
                }
            }
            .show()
    }

    /** Preenche a barra de digitar da home e abre o teclado nela. */
    private fun fillTypedBar(text: String) {
        closeDrawer()
        selectTab(0)
        typedInput.setText(text)
        typedInput.setSelection(text.length)
        typedInput.requestFocus()
        val imm = getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        imm?.showSoftInput(typedInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
    }

    private fun openDrawer() {
        val drawer = drawerPanel ?: return
        drawerOpen = true
        showDrawerPane(pane = 0)
        drawerScrim?.visibility = View.VISIBLE
        drawer.visibility = View.VISIBLE
        drawer.animate().translationX(0f).setDuration(220).start()
        // Apps instalados entram na categoria Apps sem travar a UI.
        if (installedAppsCache == null) {
            Thread {
                val apps = launcherApps()
                runOnUiThread {
                    installedAppsCache = apps
                    if (drawerOpen) {
                        renderLibrary(librarySearchInput?.text?.toString().orEmpty())
                    }
                }
            }.start()
        }
    }

    private fun closeDrawer() {
        val drawer = drawerPanel ?: return
        drawerOpen = false
        drawerScrim?.visibility = View.GONE
        drawer.animate()
            .translationX(-drawer.width.toFloat())
            .setDuration(200)
            .withEndAction { if (!drawerOpen) drawer.visibility = View.GONE }
            .start()
    }

    private fun libraryCommandRow(
        command: NexaLibraryCommand,
        contextLabel: String? = null
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(COLOR_SURFACE, 14)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            isClickable = command.phrase != null
            if (command.phrase != null) {
                setOnClickListener { runLibraryCommand(command) }
            }
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(
            label(command.title, 15f, COLOR_TEXT, bold = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        titleRow.addView(label(command.status.badge, 15f, COLOR_TEXT))
        row.addView(titleRow)
        if (contextLabel != null) {
            row.addView(label(contextLabel, 11f, COLOR_MUTED))
        }
        command.phrase?.let { phrase ->
            row.addView(label(
                if (command.template) "“$phrase…” (complete na barra)" else "“$phrase”",
                13f, COLOR_ACCENT
            ).apply { setPadding(0, dp(2), 0, 0) })
        }
        command.note?.let { note ->
            row.addView(label(note, 12f, COLOR_MUTED).apply {
                setPadding(0, dp(2), 0, 0)
            })
        }
        return row.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
    }

    private fun runLibraryCommand(command: NexaLibraryCommand) {
        val phrase = command.phrase ?: return
        closeDrawer()
        selectTab(0)
        if (command.template) {
            // Modelo com lacuna: preenche a barra para completar.
            typedInput.setText(phrase)
            typedInput.setSelection(phrase.length)
            typedInput.requestFocus()
            val imm = getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            imm?.showSoftInput(typedInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        } else {
            executeCommand(phrase)
        }
    }

    private fun renderLibrary(query: String) {
        val container = libraryContainer ?: return
        container.removeAllViews()
        if (query.isNotBlank()) {
            val results = NexaCommandLibrary.search(query)
            val appResults = (installedAppsCache ?: emptyList()).filter {
                CommandParser.normalize(it.first)
                    .contains(CommandParser.normalize(query))
            }
            if (results.isEmpty() && appResults.isEmpty()) {
                container.addView(label(
                    "Nenhum comando encontrado para “$query”.",
                    14f, COLOR_MUTED
                ).apply { setPadding(0, dp(16), 0, 0) })
                return
            }
            results.forEach { (category, subcategory, command) ->
                container.addView(
                    libraryCommandRow(command, "$category › $subcategory")
                )
            }
            appResults.take(30).forEach { (appLabel, _) ->
                container.addView(
                    libraryCommandRow(
                        NexaLibraryCommand(
                            "Abrir $appLabel", "abre o $appLabel",
                            NexaCommandStatus.OK
                        ),
                        "Apps › Instalados"
                    )
                )
            }
            return
        }

        for (category in NexaCommandLibrary.categories) {
            val expanded = category.title in expandedCategories
            val count = category.subcategories.sumOf { it.commands.size } +
                if (category.title == "Apps") (installedAppsCache?.size ?: 0) else 0
            val header = label(
                "${category.icon}  ${category.title}  ($count)   ${if (expanded) "▾" else "▸"}",
                17f, COLOR_ACCENT, bold = true
            ).apply {
                setPadding(dp(2), dp(18), 0, dp(2))
                setOnClickListener {
                    if (expanded) expandedCategories.remove(category.title)
                    else expandedCategories.add(category.title)
                    renderLibrary("")
                }
            }
            container.addView(header)
            if (!expanded) continue
            for (subcategory in category.subcategories) {
                container.addView(label(subcategory.title, 13f, COLOR_MUTED, bold = true).apply {
                    setPadding(dp(2), dp(12), 0, 0)
                })
                subcategory.commands.forEach { command ->
                    container.addView(libraryCommandRow(command))
                }
            }
            if (category.title == "Apps") {
                container.addView(label("Instalados", 13f, COLOR_MUTED, bold = true).apply {
                    setPadding(dp(2), dp(12), 0, 0)
                })
                val apps = installedAppsCache
                if (apps == null) {
                    container.addView(label("Carregando aplicativos…", 13f, COLOR_MUTED).apply {
                        setPadding(0, dp(8), 0, 0)
                    })
                } else if (apps.isEmpty()) {
                    container.addView(label(
                        "Não consegui listar os aplicativos instalados.",
                        13f, COLOR_MUTED
                    ).apply { setPadding(0, dp(8), 0, 0) })
                } else {
                    apps.forEach { (appLabel, _) ->
                        container.addView(
                            libraryCommandRow(
                                NexaLibraryCommand(
                                    "Abrir $appLabel", "abre o $appLabel",
                                    NexaCommandStatus.OK
                                )
                            )
                        )
                    }
                }
            }
        }
    }


    // ========================================================================
    // Voz: ouvir (SpeechRecognizer) e falar (TTS)
    // ========================================================================

    private fun initTextToSpeech() = NexaSpeechOutput.init(this)

    protected fun speak(text: String) = NexaSpeechOutput.speak(text)

    private fun initSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            speechRecognizer = null
            return
        }
        // Direto no reconhecedor do sistema (nunca o do próprio
        // Nexa): se o Nexa for o serviço de reconhecimento padrão,
        // criar sem componente apontaria para ele mesmo, em laço.
        val systemRecognizer = NexaAssistant.systemRecognitionComponent(this)
        speechRecognizer = (
            if (systemRecognizer != null) {
                SpeechRecognizer.createSpeechRecognizer(this, systemRecognizer)
            } else {
                SpeechRecognizer.createSpeechRecognizer(this)
            }
            ).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    setListeningUi(true)
                    showHeardText("Ouvindo… pode falar.")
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
                        showHeardText(message)
                        onSpeechCancelled()
                    } else {
                        respond(message, record = false)
                        onSpeechError(message)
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
                    if (partial.isNotEmpty()) showHeardText("Você disse: “$partial”")
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
        }
    }

    private fun setListeningUi(isListening: Boolean) {
        listening = isListening
        renderListeningState(isListening)
    }

    /** Gancho de UI: tela completa troca o botão grande; faixa pulsa. */
    protected open fun renderListeningState(isListening: Boolean) {
        if (!::micButton.isInitialized) return
        micButton.text = if (isListening) "👂\nOUVINDO…" else "🎤\nFALAR"
        (micButton.background as? GradientDrawable)?.setColor(
            if (isListening) COLOR_LISTENING else COLOR_ACCENT
        )
    }

    protected open fun showHeardText(text: String) {
        if (::heardView.isInitialized) heardView.text = text
    }

    protected open fun onSpeechError(message: String) = Unit
    protected open fun onSpeechCancelled() = Unit
    protected open fun onMicrophonePermissionDenied() = Unit

    protected fun hasSpeechRecognizer(): Boolean = speechRecognizer != null
    protected fun hasMicrophonePermission(): Boolean =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    protected open fun startListening() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingListenAfterPermission = true
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_RECORD_AUDIO)
            return
        }
        val recognizer = speechRecognizer
        if (recognizer == null) {
            val message = "Este aparelho não tem reconhecimento de voz disponível." +
                if (stripMode) " Abra o Nexa para digitar o comando."
                else " Você pode digitar o comando no campo abaixo."
            respond(message, record = false)
            onSpeechError(message)
            return
        }
        NexaSpeechOutput.stop()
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
            val message = "Não consegui iniciar o microfone: ${e.message}"
            respond(message, record = false)
            onSpeechError(message)
        }
    }

    protected fun stopListening() {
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
                            if (stripMode) "Toque em Abrir Nexa para liberar."
                            else "Você pode liberar nas configurações do app ou digitar o comando.",
                        record = false
                    )
                    onMicrophonePermissionDenied()
                }
            }
            REQ_READ_CONTACTS -> {
                val name = pendingCallName
                val action = pendingContactAction
                val sms = pendingSmsMessage
                pendingCallName = null
                pendingSmsMessage = null
                if (granted && name != null) {
                    when (action) {
                        "sms" -> sendSmsToContact(name, sms)
                        "whatsapp" -> prepareWhatsApp(name, sms)
                        "search" -> searchContact(name)
                        else -> callContact(name)
                    }
                } else if (!granted) {
                    respond(
                        "Sem a permissão de contatos eu não consigo achar o número. " +
                            "Você pode liberar nas configurações do app.",
                        record = false
                    )
                }
            }
            REQ_MUSIC -> {
                if (granted) {
                    if (pendingMusicList) listMusic() else playMusic(pendingMusicQuery)
                } else {
                    respond(
                        "Sem a permissão de músicas e áudios eu não consigo ver " +
                            "os arquivos do aparelho. Você pode liberar nas " +
                            "configurações do app e pedir de novo.",
                        record = false
                    )
                }
                pendingMusicList = false
            }
            REQ_LOCATION -> {
                if (granted) currentLocation()
                else respond("Sem a permissão de localização eu não consigo dizer onde você está.", record = false)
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
        if (responseCollectors.isNotEmpty() && record) {
            // Passo de rotina/ação: guarda o resultado, mostra progresso e
            // não fala — só o resumo final é falado.
            responseCollectors.last().add(text)
            runOnUiThread {
                if (::responseView.isInitialized) responseView.text = text
            }
            return
        }
        if (record) {
            lastResponseText = text
            if (heard.isNotBlank()) {
                NexaMemoryStore.recordConversation(this, heard, text)
            }
        }
        runOnUiThread {
            if (::responseView.isInitialized) responseView.text = text
            if (speakText != null) speak(speakText)
            onResponseShown(text, speakText, record)
            if (record && heard.isNotBlank()) {
                history.addFirst(heard to text)
                while (history.size > MAX_HISTORY) history.removeLast()
                renderHistory()
            }
        }
    }

    /** Gancho da faixa: mostrar resposta curta e agendar o sumiço. */
    protected open fun onResponseShown(text: String, speakText: String?, record: Boolean) = Unit

    private fun renderHistory() {
        if (!::historyContainer.isInitialized) return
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
        if (!::unknownContainer.isInitialized) return
        unknownContainer.removeAllViews()
        if (unknownPhrases.isEmpty()) {
            unknownContainer.addView(label("Nenhuma frase por enquanto. 🎉", 14f, COLOR_MUTED))
            return
        }
        for (phrase in unknownPhrases) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(3), 0, dp(3))
            }
            row.addView(
                label("• “$phrase”", 15f, COLOR_TEXT),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            row.addView(actionButton("Ensinar").apply {
                setOnClickListener { showTeachDialog(phrase) }
            })
            unknownContainer.addView(row)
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
        showHeardText("Você disse: “$raw”")
        // Aprendizado: frase ensinada executa a ação associada.
        NexaMemoryStore.findLearned(this, raw)?.let { learned ->
            if (CommandParser.normalize(learned.actionPhrase) !=
                CommandParser.normalize(raw)
            ) {
                executeCommand(learned.actionPhrase)
                return
            }
        }
        // Ação personalizada pelo nome falado ("hora de focar",
        // "ação hora de focar"). Nome de ação não pode ser comando
        // conhecido (o editor barra), então não esconde comando nenhum.
        NexaCustomActionStore.findBySpokenName(customActions, raw)?.let { action ->
            NexaMemoryStore.setLastTask(this, "ação ${action.name}")
            // Dentro de rotina/ação, entra como aninhada em vez de recusar.
            runCustomAction(action, depth = if (activeExecutions > 0) 1 else 0)
            return
        }
        // Com a auto rolagem ligada, "mais rápido/devagar/para" são da
        // rolagem (sem ela, continuam sendo a velocidade da voz).
        val serviceForScroll = NexaAccessibilityService.instance()
        if (serviceForScroll?.isAutoScrolling() == true) {
            val normalized = CommandParser.normalize(raw)
            val scrollAction = when (normalized) {
                "mais rapido", "rapido" -> NexaScreenControl.AUTO_SCROLL_FASTER
                "mais devagar", "devagar" -> NexaScreenControl.AUTO_SCROLL_SLOWER
                "para", "pare", "parar" -> NexaScreenControl.AUTO_SCROLL_STOP
                else -> null
            }
            if (scrollAction != null) {
                screenControl(NexaCommand.ScreenControl(scrollAction))
                return
            }
        }
        val parsedCommand = CommandParser.parse(raw)
        updateContext(parsedCommand)
        when (val command = parsedCommand) {
            is NexaCommand.TvPower, is NexaCommand.TvVolumeUp, is NexaCommand.TvVolumeDown,
            is NexaCommand.TvMute, is NexaCommand.TvVolumeSet, is NexaCommand.TvChannelUp,
            is NexaCommand.TvChannelDown, is NexaCommand.TvOpenApp, is NexaCommand.TvHome,
            is NexaCommand.TvBack, is NexaCommand.TvPause, is NexaCommand.TvPlay ->
                executeTvCommand(command)

            is NexaCommand.PhoneVolume -> phoneVolume(command)
            is NexaCommand.PhoneMute -> phoneMute()
            is NexaCommand.Flashlight -> setFlashlight(command.turnOn)
            is NexaCommand.Brightness -> setBrightness(command)
            is NexaCommand.BatteryInfo -> respond(batteryText())
            is NexaCommand.OpenSettings -> openSettingsScreen(command.screen)
            is NexaCommand.RingerMode -> setRingerMode(command.mode)
            is NexaCommand.ListApps -> listApps()
            is NexaCommand.UninstallApp -> uninstallApp(command.name)
            is NexaCommand.SendSms -> requestContact(command.name, "sms", command.message)
            is NexaCommand.SearchContact -> requestContact(command.name, "search", null)
            is NexaCommand.MediaControl -> mediaControl(command.action)
            is NexaCommand.GlobalAction -> globalAction(command.action)
            is NexaCommand.ReadNotifications -> readNotifications()
            is NexaCommand.ClearNotifications -> clearNotifications()
            is NexaCommand.OpenLatestNotification -> openLatestNotification()
            is NexaCommand.DarkMode -> darkMode(command.enabled)
            is NexaCommand.OpenFiles -> openFiles()
            is NexaCommand.StorageInfo -> respond(storageText())
            is NexaCommand.OpenMaps -> openMaps(command.query)
            is NexaCommand.RouteTo -> routeTo(command.destination)
            is NexaCommand.CurrentLocation -> requestCurrentLocation()
            is NexaCommand.DeviceInfo -> respond(deviceInfoText())
            is NexaCommand.SensorsInfo -> respond(sensorsText())
            is NexaCommand.OpenApp -> openAppByName(command.name)
            is NexaCommand.CallContact -> requestCallContact(command.name)
            is NexaCommand.SetAlarm -> setAlarm(command.hour, command.minute, command.label)
            is NexaCommand.SetTimer -> setTimer(command.seconds, command.label)
            is NexaCommand.WebSearch -> webSearch(command.query)
            is NexaCommand.YoutubeSearch -> youtubeSearch(command.query)
            is NexaCommand.YoutubeAction -> youtubeAction(command)
            is NexaCommand.RunRoutine -> {
                val routine = NexaRoutineStore.findBySpokenName(routines, command.name)
                if (routine != null) runRoutine(routine)
                else respond(
                    "Não achei a rotina “${command.name}”. Crie ou confira " +
                        "na aba Rotinas."
                )
            }
            is NexaCommand.ScheduleRoutine -> scheduleRoutineByVoice(command)
            is NexaCommand.PlayMusic -> playMusic(command.query)
            is NexaCommand.ListMusic -> listMusic()
            is NexaCommand.Remember -> remember(command)
            is NexaCommand.RecallMemory -> respond(NexaMemoryStore.summaryText(this))
            is NexaCommand.YesterdayConversation ->
                respond(NexaMemoryStore.yesterdayText(this))
            is NexaCommand.ContinueLast -> continueLast()
            is NexaCommand.ForgetMemory -> forgetMemory(command.query)
            is NexaCommand.MemoryToggle -> {
                NexaMemoryStore.setEnabled(this, command.enabled)
                respond(
                    if (command.enabled) "Memória ligada. Vou guardar o que você pedir e o contexto da conversa, só neste aparelho."
                    else "Memória desligada. Não vou guardar nada novo; o que já existe continua na aba Memória até você apagar."
                )
                renderMemory()
            }
            is NexaCommand.LearnCommand -> learnCommand(command.phrase, command.actionPhrase)
            is NexaCommand.VoiceControl -> voiceControl(command.action)
            is NexaCommand.OpenSite -> openSite(command.address)
            is NexaCommand.WhatsAppMessage ->
                requestContact(command.name, "whatsapp", command.message)
            is NexaCommand.CloseApp -> closeApp()
            is NexaCommand.ConfirmPending -> confirmPending(command.confirmed)
            is NexaCommand.ContextRef -> contextRef(command.action)
            is NexaCommand.Calculator -> respond(NexaQuestions.calculatorAnswer(command))
            is NexaCommand.UnitConversion -> respond(NexaQuestions.conversionAnswer(command))
            is NexaCommand.GeneralQuestion -> answerGeneralQuestion(command)
            is NexaCommand.AskAi -> askAi(command.prompt, explicit = true, original = raw)
            is NexaCommand.AppAutomation -> appAutomation(command.task, raw)
            is NexaCommand.ScreenControl -> screenControl(command)
            is NexaCommand.WhatTime -> respond(whatTimeText())
            is NexaCommand.WhatDate -> respond(whatDateText())
            is NexaCommand.WhatDay -> respond(whatDayText())
            is NexaCommand.Help -> respond(
                helpText(),
                speakText = "Eu controlo a TV e o celular: lanterna, volume, brilho, bateria, " +
                    "aplicativos, contatos, alarme, timer, mídia, mapas e pesquisas. " +
                    "A lista completa está na biblioteca de comandos, no menu lateral."
            )
            is NexaCommand.Unknown -> {
                // Rotina própria pelo nome falado ("cheguei em casa").
                val routine = NexaRoutineStore.findBySpokenName(routines, raw)
                if (routine != null) {
                    runRoutine(routine)
                    return
                }
                val phrase = command.original.ifBlank { raw }
                // Reserva de IA: só aqui, no que a regra não entendeu
                // (rotina própria pelo nome já teve a chance acima).
                if (NexaAiLogic.shouldCall(
                        enabled = NexaAiStore.isEnabled(this),
                        hasKey = NexaAiStore.hasKey(this, NexaAiStore.activeProvider(this)),
                        parserUnderstood = false,
                        explicit = false
                    ) && !NexaAiLogic.looksSensitive(phrase)
                ) {
                    askAi(phrase, explicit = false, original = raw)
                    return
                }
                registerUnknown(phrase)
                respond(
                    "Ainda não sei fazer isso. Tente algo como “liga a TV”, " +
                        "“abre o WhatsApp”, “alarme para as 7” ou diga “ajuda” " +
                        "para ver o que eu sei. Guardei a frase na lista de não entendidas."
                )
            }
        }
    }

    // ---- reserva de IA (Gemini OU NVIDIA, chave do Fernando) ----------------

    /** Troca a IA ativa. Só ela responde; a outra não entra sozinha. */
    private fun selectAiProvider(provider: NexaAiProvider) {
        NexaAiStore.setActiveProvider(this, provider)
        aiKeyInput?.text?.clear()
        aiKeyInput?.hint = "Cole aqui a chave ${provider.label}"
        respond(
            if (NexaAiStore.hasKey(this, provider)) {
                "IA ativa: ${provider.label}. É só ela que responde."
            } else {
                "IA ativa: ${provider.label}. Cole e salve a chave " +
                    "${provider.label} abaixo para ela responder."
            },
            record = false
        )
        renderAiStatus()
    }

    private fun renderAiStatus() {
        val provider = NexaAiStore.activeProvider(this)
        aiGeminiButton?.apply {
            val active = provider == NexaAiProvider.GEMINI
            text = if (active) "● Gemini" else "Gemini"
            background = roundedBg(if (active) COLOR_ACCENT else COLOR_SURFACE_ALT, 12)
            setTextColor(if (active) Color.parseColor("#06251F") else COLOR_TEXT)
        }
        aiNvidiaButton?.apply {
            val active = provider == NexaAiProvider.NVIDIA
            text = if (active) "● NVIDIA" else "NVIDIA"
            background = roundedBg(if (active) COLOR_ACCENT else COLOR_SURFACE_ALT, 12)
            setTextColor(if (active) Color.parseColor("#06251F") else COLOR_TEXT)
        }
        aiKeyInput?.hint = "Cole aqui a chave ${provider.label}"
        val view = aiStatusView ?: return
        val masked = NexaAiStore.maskedKey(this, provider)
        val calls = NexaAiStore.callsToday(this, provider)
        view.text = when {
            masked == null ->
                "IA ativa: ${provider.label}, sem chave guardada: a IA " +
                    "fica desligada e tudo funciona pelas regras locais. " +
                    "Chamadas ${provider.label} hoje: $calls."
            NexaAiStore.isEnabled(this) ->
                "IA ativa: ${provider.label}, chave guardada ($masked), " +
                    "ligada. Chamadas hoje: $calls. Se bater o limite " +
                    "gratuito, eu aviso e as regras locais continuam — " +
                    "a outra IA não entra sozinha."
            else ->
                "IA ativa: ${provider.label}, chave guardada ($masked), " +
                    "desligada no interruptor. Chamadas hoje: $calls."
        }
        aiSwitch?.let { switch ->
            val enabled = NexaAiStore.isEnabled(this)
            if (switch.isChecked != enabled) switch.isChecked = enabled
        }
    }

    private fun testAiKey() {
        val provider = NexaAiStore.activeProvider(this)
        if (!NexaAiStore.hasKey(this, provider)) {
            respond(
                "Cole e salve a chave ${provider.label} primeiro, depois teste.",
                record = false
            )
            return
        }
        respond("Testando a chave ${provider.label}…", record = false)
        Thread {
            val result = NexaAiClient.testKey(this, provider)
            runOnUiThread {
                when (result) {
                    is NexaAiCall.Ok -> respond(
                        "Chave ${provider.label} funcionando: a IA " +
                            "respondeu. É só falar; se eu não entender " +
                            "pelas regras, ela entra.",
                        record = false
                    )
                    is NexaAiCall.Failed -> respond(result.message, record = false)
                }
                renderAiStatus()
            }
        }.start()
    }

    /**
     * Pergunta à IA ativa fora da thread principal. Comando sugerido
     * volta pelo executor normal (mesmas confirmações de sempre);
     * resposta é falada; falha registra a frase nas não entendidas.
     * Se a ativa falhar, para aí: a outra IA não é chamada.
     */
    private fun askAi(prompt: String, explicit: Boolean, original: String) {
        val provider = NexaAiStore.activeProvider(this)
        if (!NexaAiStore.hasKey(this, provider)) {
            registerUnknown(original)
            respond(
                "A IA ativa (${provider.label}) ainda não tem chave. " +
                    "Cole a chave dela na aba Acessibilidade, seção IA. " +
                    "Guardei a frase nas não entendidas."
            )
            return
        }
        if (!NexaAiStore.isEnabled(this)) {
            registerUnknown(original)
            respond(
                "A IA está desligada no interruptor da aba " +
                    "Acessibilidade, seção IA. Guardei a frase nas não entendidas."
            )
            return
        }
        if (NexaAiLogic.looksSensitive(prompt)) {
            registerUnknown(original)
            respond(
                "Isso tem cara de senha ou dado sensível, então não " +
                    "enviei para a IA. Guardei a frase só neste aparelho."
            )
            return
        }
        respond("Pensando com a IA (${provider.label})…", record = false)
        val commandPhrases = NexaCommandLibrary.categories
            .flatMap { it.subcategories }
            .flatMap { it.commands }
            .mapNotNull { it.phrase }
            .filter { it.isNotBlank() }
            .distinct() +
            routines.map { it.name } + customActions.map { it.name }
        val memorySummary = if (NexaMemoryStore.isEnabled(this)) {
            NexaMemoryStore.summaryText(this)
        } else {
            null
        }
        val recent = history.take(4).reversed()
        Thread {
            val result = NexaAiClient.ask(
                this, provider, prompt, commandPhrases, memorySummary, recent
            )
            runOnUiThread {
                renderAiStatus()
                when (result) {
                    is NexaAiCall.Ok -> when (val ai = result.result) {
                        is NexaAiResult.Command -> {
                            // Se a IA devolver frase que a regra também
                            // não entende, não entra em laço: registra.
                            if (CommandParser.parse(ai.phrase) is NexaCommand.Unknown &&
                                NexaRoutineStore.findBySpokenName(routines, ai.phrase) == null &&
                                NexaCustomActionStore.findBySpokenName(customActions, ai.phrase) == null
                            ) {
                                registerUnknown(original)
                                respond(
                                    "A IA sugeriu “${ai.phrase}”, mas eu " +
                                        "ainda não sei executar isso. " +
                                        "Guardei a frase nas não entendidas."
                                )
                            } else {
                                lastHeard = original
                                executeCommand(ai.phrase)
                            }
                        }
                        is NexaAiResult.Answer -> respond(ai.text, heard = original)
                        NexaAiResult.Invalid -> {
                            registerUnknown(original)
                            respond(
                                "A IA não respondeu de um jeito utilizável. " +
                                    "Guardei a frase nas não entendidas."
                            )
                        }
                    }
                    is NexaAiCall.Failed -> {
                        registerUnknown(original)
                        respond(result.message, heard = original)
                    }
                }
            }
        }.start()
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


    // ---- música dos arquivos do aparelho -----------------------------------

    private fun playMusic(query: String?) {
        if (!NexaMusicPlayer.hasPermission(this)) {
            pendingMusicQuery = query
            pendingMusicList = false
            respond(
                "Para tocar suas músicas eu preciso da permissão de músicas " +
                    "e áudios. Vou pedir agora; depois é só falar de novo se " +
                    "não começar.",
                record = false
            )
            requestPermissions(arrayOf(NexaMusicPlayer.permissionName()), REQ_MUSIC)
            return
        }
        respond("Procurando suas músicas…", record = false)
        Thread {
            val tracks = NexaMusicPlayer.loadTracks(this, query)
            runOnUiThread {
                when {
                    tracks.isEmpty() && query.isNullOrBlank() -> respond(
                        "Não achei arquivos de música neste aparelho. Se suas " +
                            "músicas estão num cartão ou pasta que o Android não " +
                            "indexou, elas podem não aparecer aqui."
                    )
                    tracks.isEmpty() -> respond(
                        "Não achei “$query” nas suas músicas. Tente o nome do " +
                            "artista ou diga “minhas músicas” para eu listar."
                    )
                    else -> {
                        NexaMemoryStore.setContext(this, "ultimo_assunto", "musica")
                        // Silencia a voz ("Procurando…") antes do play: o TTS
                        // rouba o foco de áudio e pausaria a música. O
                        // "Tocando…" confirmado vem pelo callback, sem voz.
                        NexaSpeechOutput.stop()
                        val result = NexaMusicPlayer.playQueue(this, tracks, 0)
                        respond(
                            result,
                            speakText = if (result.startsWith("Carregando")) null else result,
                            record = !result.startsWith("Carregando")
                        )
                    }
                }
            }
        }.start()
    }

    private fun listMusic() {
        if (!NexaMusicPlayer.hasPermission(this)) {
            pendingMusicList = true
            respond(
                "Para listar suas músicas eu preciso da permissão de músicas " +
                    "e áudios. Vou pedir agora.",
                record = false
            )
            requestPermissions(arrayOf(NexaMusicPlayer.permissionName()), REQ_MUSIC)
            return
        }
        Thread {
            val tracks = NexaMusicPlayer.loadTracks(this, null)
            runOnUiThread {
                if (tracks.isEmpty()) {
                    respond("Não achei arquivos de música neste aparelho.")
                } else {
                    val examples = tracks.take(8)
                        .joinToString("; ") { "${it.title} (${it.artist})" }
                    respond(
                        "Você tem ${tracks.size} músicas no aparelho. " +
                            "Algumas: $examples. Diga “toca” e o nome para ouvir."
                    )
                }
            }
        }.start()
    }

    // ---- memória contextual / aprendizado -----------------------------------

    private fun remember(command: NexaCommand.Remember) {
        if (!NexaMemoryStore.isEnabled(this)) {
            respond(
                "A memória está desligada, então não guardei. Diga “liga a " +
                    "memória” ou ligue na aba Memória se quiser que eu guarde."
            )
            return
        }
        val text = command.text.ifBlank {
            history.firstOrNull()?.first ?: lastHeard
        }
        if (text.isBlank()) {
            respond("O que você quer que eu guarde? Diga “lembra que…” e a informação.")
            return
        }
        val entry = NexaMemoryStore.add(this, command.category, text)
        if (entry == null) {
            respond("Não consegui guardar isso agora.")
        } else {
            respond("Guardado na memória (${categoryLabel(command.category)}): $text")
            renderMemory()
        }
    }

    private fun categoryLabel(category: String): String = when (category) {
        "pessoal" -> "pessoal"
        "dispositivos" -> "dispositivos"
        "preferencias" -> "preferências"
        "tarefas" -> "tarefas e projetos"
        "conversa" -> "conversa"
        else -> category
    }

    private fun forgetMemory(query: String) {
        if (CommandParser.normalize(query) in setOf("tudo", "todas", "toda a memoria")) {
            NexaMemoryStore.clearAll(this)
            respond("Apaguei toda a memória guardada neste aparelho.")
            renderMemory()
            return
        }
        val removed = NexaMemoryStore.forget(this, query)
        respond(
            if (removed > 0) "Esqueci $removed ${if (removed == 1) "item" else "itens"} sobre “$query”."
            else "Não achei nada na memória sobre “$query” para esquecer."
        )
        renderMemory()
    }

    private fun continueLast() {
        val task = NexaMemoryStore.lastTask(this)
        val last = history.firstOrNull()
        when {
            !task.isNullOrBlank() -> respond("De onde paramos: $task")
            last != null -> respond(
                "A última coisa que fizemos foi: você pediu “${last.first}” " +
                    "e eu respondi “${last.second}”."
            )
            else -> respond(
                "Ainda não tenho uma tarefa em andamento guardada. " +
                    "Peça algo ou diga “lembra que…” para eu guardar."
            )
        }
    }

    private fun learnCommand(phrase: String, actionPhrase: String) {
        NexaMemoryStore.saveLearned(this, phrase, actionPhrase)
        unknownPhrases.removeAll {
            CommandParser.normalize(it) == CommandParser.normalize(phrase)
        }
        saveUnknownPhrases()
        renderUnknown()
        respond(
            "Aprendido: quando você disser “$phrase”, eu faço “$actionPhrase”. " +
                "Dá para apagar na aba Memória."
        )
        renderMemory()
    }

    private fun showTeachDialog(phrase: String) {
        val options = NexaTeachOptions.build(
            routineNames = routines.map { it.name },
            customActionNames = customActions.map { it.name }
        )
        if (options.isEmpty()) {
            respond("Não achei ações da biblioteca para associar.", record = false)
            return
        }
        // View própria: setMessage + setItems no mesmo AlertDialog se
        // anulam (a mensagem esconde a lista) — era por isso que só o
        // CANCELAR aparecia. Aqui pergunta, busca e lista rolável
        // convivem, com altura fixa pra lista nunca colapsar.
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        root.addView(label(
            "Quando você disser isso, o que eu devo fazer? " +
                "Toque numa opção para ensinar.",
            15f, COLOR_TEXT
        ))
        val search = textField("Buscar ação, rotina ou comando…").apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        root.addView(search)
        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(380)
            ).apply { topMargin = dp(10) }
            addView(listContainer)
        }
        root.addView(scroll)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Ensinar: “$phrase”")
            .setView(root)
            .setNegativeButton("Cancelar", null)
            .create()

        fun renderOptions(query: String) {
            listContainer.removeAllViews()
            val visible = NexaTeachOptions.filter(options, query)
            if (visible.isEmpty()) {
                listContainer.addView(label(
                    "Nada encontrado para “$query”. Apague a busca para ver tudo.",
                    14f, COLOR_MUTED
                ).apply { setPadding(0, dp(10), 0, dp(10)) })
                return
            }
            var lastGroup: String? = null
            for (option in visible) {
                if (option.group != lastGroup) {
                    lastGroup = option.group
                    listContainer.addView(label(
                        option.group, 13f, COLOR_ACCENT, bold = true
                    ).apply { setPadding(0, dp(14), 0, dp(4)) })
                }
                listContainer.addView(label(option.label, 15f, COLOR_TEXT).apply {
                    background = roundedBg(COLOR_SURFACE, 12)
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6) }
                    setOnClickListener {
                        dialog.dismiss()
                        learnCommand(phrase, option.phrase)
                    }
                })
            }
        }
        renderOptions("")
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                renderOptions(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })
        dialog.show()
    }

    private fun updateContext(command: NexaCommand) {
        when (command) {
            is NexaCommand.TvPower, is NexaCommand.TvOpenApp, is NexaCommand.TvHome,
            is NexaCommand.TvBack, is NexaCommand.TvPause, is NexaCommand.TvPlay ->
                NexaMemoryStore.setContext(this, "ultimo_assunto", "tv")
            is NexaCommand.TvVolumeUp -> {
                NexaMemoryStore.setContext(this, "ultimo_assunto", "tv")
                NexaMemoryStore.setContext(this, "ultimo_ajuste", "volume_tv_mais")
            }
            is NexaCommand.TvVolumeDown -> {
                NexaMemoryStore.setContext(this, "ultimo_assunto", "tv")
                NexaMemoryStore.setContext(this, "ultimo_ajuste", "volume_tv_menos")
            }
            is NexaCommand.PhoneVolume -> {
                NexaMemoryStore.setContext(this, "ultimo_assunto", "celular")
                NexaMemoryStore.setContext(
                    this, "ultimo_ajuste",
                    if ((command.deltaSteps ?: 0) >= 0) "volume_celular_mais" else "volume_celular_menos"
                )
            }
            is NexaCommand.Brightness -> {
                NexaMemoryStore.setContext(this, "ultimo_assunto", "celular")
                NexaMemoryStore.setContext(
                    this, "ultimo_ajuste",
                    if ((command.deltaPercent ?: 0) >= 0) "brilho_mais" else "brilho_menos"
                )
            }
            is NexaCommand.RunRoutine ->
                NexaMemoryStore.setLastTask(this, "rotina ${command.name}")
            is NexaCommand.PlayMusic ->
                NexaMemoryStore.setContext(this, "ultimo_assunto", "musica")
            else -> Unit
        }
    }

    private fun contextRef(action: String) {
        val subject = NexaMemoryStore.contextValue(this, "ultimo_assunto")
        val adjustment = NexaMemoryStore.contextValue(this, "ultimo_ajuste")
        when (action) {
            "more", "less" -> {
                val up = action == "more"
                when {
                    adjustment?.startsWith("volume_tv") == true ->
                        executeCommand(if (up) "aumenta o volume" else "diminui o volume")
                    adjustment?.startsWith("volume_celular") == true ->
                        executeCommand(if (up) "aumenta o volume do celular" else "diminui o volume do celular")
                    adjustment?.startsWith("brilho") == true ->
                        executeCommand(if (up) "aumenta o brilho" else "diminui o brilho")
                    subject == "tv" ->
                        executeCommand(if (up) "aumenta o volume" else "diminui o volume")
                    else -> respond(
                        "Mais ou menos o quê? Ainda não tenho um ajuste recente " +
                            "para repetir. Tente “aumenta o volume” primeiro."
                    )
                }
            }
            "turn_on_it" -> when (subject) {
                "tv" -> executeCommand("liga a TV")
                "musica" -> executeCommand("toca música")
                else -> respond("Ligar o quê? Se for a TV, diga “liga a TV”.")
            }
            "turn_off_it" -> when (subject) {
                "tv" -> executeCommand("desliga a TV")
                "musica" -> mediaControl("pause")
                else -> respond("Desligar o quê? Se for a TV, diga “desliga a TV”.")
            }
            "again" -> {
                val last = history.firstOrNull()?.first
                if (last.isNullOrBlank()) {
                    respond("Ainda não fiz nada nesta conversa para repetir.")
                } else {
                    executeCommand(last)
                }
            }
            else -> respond("Não entendi a referência. Pode falar de outro jeito?")
        }
    }

    // ---- controle da voz -----------------------------------------------------

    private fun voiceControl(action: String) {
        when (action) {
            "slower" -> respond(NexaSpeechOutput.adjustRate(this, -0.15f))
            "faster" -> respond(NexaSpeechOutput.adjustRate(this, 0.15f))
            "repeat" -> {
                if (lastResponseText.isBlank()) {
                    respond("Ainda não disse nada para repetir.")
                } else {
                    respond(lastResponseText)
                }
            }
            "text_only" -> {
                NexaSpeechOutput.setVoiceEnabled(this, false)
                respond(
                    "Pronto, respondo só por texto. Diga “responda por voz” " +
                        "para eu voltar a falar.",
                    speakText = null
                )
            }
            "voice_on" -> {
                NexaSpeechOutput.setVoiceEnabled(this, true)
                respond("Voltei a responder por voz.")
            }
            "change_voice" -> respond(NexaSpeechOutput.cycleVoice(this))
            else -> respond("Não conheço esse ajuste de voz.")
        }
    }

    // ---- aplicativos: site, WhatsApp, fechar --------------------------------

    private fun openSite(address: String) {
        var url = address.trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "https://$url"
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            respond("Abrindo $address no navegador.")
        } catch (_: ActivityNotFoundException) {
            respond("Não achei um navegador neste aparelho para abrir $address.")
        }
    }

    private fun prepareWhatsApp(name: String, message: String?) {
        lookupContact(name) { foundName, number, _ ->
            if (foundName == null || number == null) {
                respond("Não achei “${name.trim()}” nos seus contatos para o WhatsApp.")
                return@lookupContact
            }
            if (message.isNullOrBlank()) {
                respond("Qual mensagem você quer mandar para $foundName no WhatsApp?")
                return@lookupContact
            }
            pendingWhatsApp = Triple(foundName, number, message)
            respond(
                "Posso preparar no WhatsApp para $foundName: “$message”. " +
                    "Diga “sim” para abrir a conversa com o texto pronto — " +
                    "o envio final é você quem toca, eu não mando sozinho."
            )
        }
    }

    private fun confirmPending(confirmed: Boolean) {
        // Desligar/reiniciar confirmado: abre o menu de energia (app
        // comum não desliga direto; o toque final é do Fernando).
        pendingPowerAction?.let { powerAction ->
            pendingPowerAction = null
            if (!confirmed) {
                respond("Cancelado. Não abri o menu de energia.")
                return
            }
            screenControl(
                NexaCommand.ScreenControl(NexaScreenControl.POWER_MENU)
            )
            return
        }
        val pending = pendingWhatsApp
        if (pending == null) {
            respond("Não tenho nada esperando confirmação agora.")
            return
        }
        pendingWhatsApp = null
        if (!confirmed) {
            respond("Cancelado. Não abri o WhatsApp.")
            return
        }
        val (foundName, number, message) = pending
        val digits = number.filter { it.isDigit() }
        val uri = Uri.parse(
            "https://api.whatsapp.com/send?phone=$digits&text=" +
                Uri.encode(message ?: "")
        )
        try {
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage("com.whatsapp")
            }
            startActivity(intent)
            respond(
                "Abrindo o WhatsApp com a mensagem para $foundName pronta. " +
                    "Confira e toque em enviar."
            )
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
                respond("Abrindo a conversa com $foundName. Confira e toque em enviar.")
            } catch (_: ActivityNotFoundException) {
                respond("Não achei o WhatsApp instalado neste aparelho.")
            }
        }
    }

    private fun closeApp() {
        // Android não deixa fechar outro app de verdade; o viável e honesto
        // é sair dele (home) via acessibilidade.
        if (NexaAccessibilityService.isEnabled(this)) {
            val ok = NexaAccessibilityService.instance()?.perform("home") == true
            respond(
                if (ok) "Saí do aplicativo. O Android não deixa fechar outro app " +
                    "de vez, mas você voltou para a tela inicial."
                else "Não consegui sair do aplicativo agora."
            )
        } else {
            respond(
                "Para sair do aplicativo eu preciso da acessibilidade ligada " +
                    "(aba Acessibilidade). O Android não deixa um app fechar " +
                    "outro de vez; o que dá é voltar para a tela inicial."
            )
        }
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
        • Celular: “abre o WhatsApp”, “liga para Maria”, “manda sms pra Maria dizendo chego já”, “pesquisa contato Maria”, “quais aplicativos instalados”, “desinstala o aplicativo X”.
        • Aparelho: “liga/desliga a lanterna”, “aumenta o volume do celular”, “aumenta o brilho”, “quanto tem de bateria”, “modo vibração”, “não perturbe”, “abre o Wi-Fi/Bluetooth”.
        • Mídia: “toca música”, “pausa a música”, “próxima música”, “música anterior”.
        • Tempo: “alarme para as 7 e meia”, “timer de 10 minutos”, “que horas são”, “que dia é hoje”.
        • Busca e mapas: “pesquisa receita de bolo”, “procura no YouTube música ao vivo”, “rota para o centro”, “onde estou”.
        • YouTube: “abre os shorts”, “pausa o vídeo”, “avança o vídeo 30 segundos”, “curte o vídeo”, “ativa as legendas do vídeo”, “toca Gusttavo Lima no YouTube”.
        • Sistema: “quanto espaço livre”, “informações do aparelho”, “quais sensores”, “abre as permissões”.
        • Com acessibilidade ligada: segurar volume acorda o Nexa; “volta”, “tela inicial”, “aplicativos recentes”, “abre as notificações”, “configurações rápidas”, “captura a tela”, “bloqueia a tela”, “divide a tela”.
        • Com acesso a notificações ligado: “lê as notificações”, “limpa as notificações”, “abre a última notificação”.
        • Ações personalizadas: monte as suas no menu lateral (⚡ Ações) com blocos como “falar: olá”, “abrir app: WhatsApp”, “esperar: 2”; depois é só falar o nome da ação.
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
            "navegador", "internet", "chrome" -> Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com"))
            "play store", "loja", "google play" -> Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q="))
            "arquivos", "gerenciador de arquivos", "meus arquivos" -> Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
            "mapas", "google maps", "mapa" -> Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0"))
            "alarme", "despertador" -> Intent(AlarmClock.ACTION_SHOW_ALARMS)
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

    private fun requestCallContact(name: String) = requestContact(name, "call", null)

    private fun requestContact(name: String, action: String, smsMessage: String?) {
        if (name.isBlank()) {
            respond("Para quem?")
            return
        }
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingCallName = name
            pendingContactAction = action
            pendingSmsMessage = smsMessage
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQ_READ_CONTACTS)
            return
        }
        when (action) {
            "sms" -> sendSmsToContact(name, smsMessage)
            "whatsapp" -> prepareWhatsApp(name, smsMessage)
            "search" -> searchContact(name)
            else -> callContact(name)
        }
    }

    /** Procura contato (nome, número, id) fora da main thread e devolve na UI. */
    private fun lookupContact(name: String, done: (String?, String?, Long?) -> Unit) {
        val wanted = CommandParser.normalize(name)
        Thread {
            var exact: Triple<String, String, Long>? = null
            var partial: Triple<String, String, Long>? = null
            try {
                contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER,
                        ContactsContract.CommonDataKinds.Phone.CONTACT_ID
                    ), null, null, null
                )?.use { cursor ->
                    val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                    val numberIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    val idIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                    while (cursor.moveToNext()) {
                        val displayName = cursor.getString(nameIdx) ?: continue
                        val number = cursor.getString(numberIdx) ?: continue
                        val id = if (idIdx >= 0) cursor.getLong(idIdx) else 0L
                        val normalized = CommandParser.normalize(displayName)
                        when {
                            normalized == wanted -> { exact = Triple(displayName, number, id); break }
                            partial == null && (normalized.contains(wanted) || wanted.contains(normalized)) ->
                                partial = Triple(displayName, number, id)
                        }
                    }
                }
            } catch (_: SecurityException) {
            }
            val found = exact ?: partial
            runOnUiThread { done(found?.first, found?.second, found?.third) }
        }.start()
    }

    private fun sendSmsToContact(name: String, message: String?) {
        lookupContact(name) { foundName, number, _ ->
            if (number == null || foundName == null) {
                respond("Não achei “${name.trim()}” nos seus contatos para mandar SMS.")
            } else {
                try {
                    val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$number"))
                    if (!message.isNullOrBlank()) intent.putExtra("sms_body", message)
                    startActivity(intent)
                    respond("Abrindo a mensagem para $foundName" +
                        (message?.let { " com o texto pronto. É só tocar em enviar." } ?: "."))
                } catch (_: ActivityNotFoundException) {
                    respond("Não achei um aplicativo de mensagens neste aparelho.")
                }
            }
        }
    }

    private fun searchContact(name: String) {
        lookupContact(name) { foundName, number, id ->
            if (foundName == null) {
                respond("Não achei “${name.trim()}” nos seus contatos.")
            } else {
                var opened = false
                if (id != null && id > 0) {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW,
                            Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_URI, id.toString())))
                        opened = true
                    } catch (_: ActivityNotFoundException) {
                    }
                }
                respond("Achei $foundName" + (number?.let { ", número $it" } ?: "") +
                    if (opened) ". Abrindo o contato." else ".")
            }
        }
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
        // ACTION_SET_ALARM exige com.android.alarm.permission.SET_ALARM no
        // manifest (faltava na v1: o relógio recusava com SecurityException
        // e nada acontecia). Com a permissão, EXTRA_SKIP_UI cria direto;
        // se o relógio do fabricante recusar o modo silencioso, abre a tela
        // dele já preenchida em vez de falhar calado.
        val time = "%02d:%02d".format(hour, minute)
        fun buildIntent(skipUi: Boolean) = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_SKIP_UI, skipUi)
            putExtra(AlarmClock.EXTRA_VIBRATE, true)
            if (!label.isNullOrBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
        }
        try {
            startActivity(buildIntent(skipUi = true))
            respond("Alarme marcado para as $time" + (label?.let { " — $it" } ?: "") + ".")
        } catch (e: SecurityException) {
            try {
                startActivity(buildIntent(skipUi = false))
                respond("Abri o relógio com o alarme das $time preenchido. Confirme lá para salvar.")
            } catch (_: Exception) {
                respond("Não consegui criar o alarme das $time: o aplicativo de relógio recusou. " +
                    "Verifique se o Nexa está atualizado e tente pelo relógio.")
            }
        } catch (_: ActivityNotFoundException) {
            respond("Não achei um aplicativo de relógio neste aparelho para criar o alarme das $time.")
        } catch (e: Exception) {
            respond("Não consegui criar o alarme das $time (${e.message ?: "erro desconhecido"}).")
        }
    }

    private fun setTimer(seconds: Int, label: String?) {
        val description = describeDuration(seconds)
        fun buildIntent(skipUi: Boolean) = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            putExtra(AlarmClock.EXTRA_SKIP_UI, skipUi)
            if (!label.isNullOrBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
        }
        try {
            startActivity(buildIntent(skipUi = true))
            respond("Timer de $description iniciado" + (label?.let { " — $it" } ?: "") + ".")
        } catch (e: SecurityException) {
            try {
                startActivity(buildIntent(skipUi = false))
                respond("Abri o relógio com o timer de $description preenchido. Confirme lá para iniciar.")
            } catch (_: Exception) {
                respond("Não consegui criar o timer de $description: o aplicativo de relógio recusou.")
            }
        } catch (_: ActivityNotFoundException) {
            respond("Não achei um aplicativo de relógio neste aparelho para o timer de $description.")
        } catch (e: Exception) {
            respond("Não consegui criar o timer de $description (${e.message ?: "erro desconhecido"}).")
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


    // ---- celular / Android ----------------------------------------------------

    private fun audioManager(): AudioManager =
        getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private fun phoneVolume(command: NexaCommand.PhoneVolume) {
        val audio = audioManager()
        val stream = if (command.stream == "ring") AudioManager.STREAM_RING else AudioManager.STREAM_MUSIC
        val label = if (command.stream == "ring") "toque" else "mídia"
        try {
            val max = audio.getStreamMaxVolume(stream)
            val current = audio.getStreamVolume(stream)
            val target = when {
                command.setPercent != null -> (max * command.setPercent / 100.0).toInt()
                command.deltaSteps != null -> current + command.deltaSteps
                else -> current
            }.coerceIn(0, max)
            audio.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
            val percent = if (max > 0) target * 100 / max else 0
            respond("Volume de $label do celular em $percent por cento.")
        } catch (e: SecurityException) {
            respond("O Android não deixou mexer no volume agora, provavelmente pelo modo não perturbe.")
        } catch (e: Exception) {
            respond("Não consegui mexer no volume do celular (${e.message ?: "erro"}).")
        }
    }

    private fun phoneMute() {
        try {
            val audio = audioManager()
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, AudioManager.FLAG_SHOW_UI)
            respond("Celular no mudo para mídia. Para voltar, peça para aumentar o volume do celular.")
        } catch (e: Exception) {
            respond("Não consegui silenciar o celular (${e.message ?: "erro"}).")
        }
    }

    private fun setFlashlight(turnOn: Boolean?) {
        try {
            val manager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            if (cameraId == null) {
                respond("Este aparelho não tem lanterna acessível para o Nexa.")
                return
            }
            val target = turnOn ?: !flashlightOn
            manager.setTorchMode(cameraId, target)
            flashlightOn = target
            respond(if (target) "Lanterna ligada." else "Lanterna desligada.")
        } catch (e: Exception) {
            respond("Não consegui mexer na lanterna (${e.message ?: "erro"}). " +
                "Veja se a câmera não está em uso por outro aplicativo.")
        }
    }

    private fun setBrightness(command: NexaCommand.Brightness) {
        if (!Settings.System.canWrite(this)) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:$packageName")))
                respond("Para mexer no brilho, o Android pede uma permissão especial. " +
                    "Abri a tela: permita o Nexa alterar configurações do sistema e peça de novo.")
            } catch (_: ActivityNotFoundException) {
                respond("Não consegui abrir a tela de permissão do brilho.")
            }
            return
        }
        try {
            val current = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
            val percentNow = current * 100 / 255
            val percent = when {
                command.setPercent != null -> command.setPercent
                command.deltaPercent != null -> percentNow + command.deltaPercent
                else -> percentNow
            }.coerceIn(1, 100)
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, percent * 255 / 100)
            respond("Brilho em $percent por cento.")
        } catch (e: Exception) {
            respond("Não consegui mexer no brilho (${e.message ?: "erro"}).")
        }
    }

    private fun batteryText(): String {
        val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return "Não consegui ler a bateria agora."
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val percent = if (level >= 0 && scale > 0) level * 100 / scale else -1
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)
        val temp = if (tempTenths > 0) " Temperatura da bateria: ${tempTenths / 10} graus." else ""
        return if (percent >= 0) {
            "Bateria em $percent por cento" +
                (if (charging) ", carregando." else ", sem carregar.") + temp
        } else "Não consegui ler o nível da bateria."
    }

    private fun openSettingsScreen(screen: String) {
        // Assistente padrão tem rota própria (pedido de papel/apps
        // padrão/entrada de voz, conforme o Android do aparelho).
        if (screen == "assistant") {
            openAssistantSettings()
            return
        }
        val (action, spoken) = when (screen) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS to "configurações de Wi-Fi"
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS to "configurações de Bluetooth"
            "airplane" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS to "modo avião"
            "mobile_data" -> Settings.ACTION_DATA_ROAMING_SETTINGS to "dados móveis"
            "battery_saver" -> Settings.ACTION_BATTERY_SAVER_SETTINGS to "economia de bateria"
            "hotspot" -> Settings.ACTION_WIRELESS_SETTINGS to "rede e ponto de acesso"
            "nfc" -> Settings.ACTION_NFC_SETTINGS to "NFC"
            "location_settings" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS to "localização"
            "permissions" -> Settings.ACTION_APPLICATION_SETTINGS to "aplicativos e permissões"
            "security" -> Settings.ACTION_SECURITY_SETTINGS to "segurança"
            "system_update" -> "android.settings.SYSTEM_UPDATE_SETTINGS" to "atualização do sistema"
            "notifications" -> Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS to "notificações"
            "display" -> Settings.ACTION_DISPLAY_SETTINGS to "tela"
            "sound" -> Settings.ACTION_SOUND_SETTINGS to "som"
            "storage_settings" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS to "armazenamento"
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS to "bateria"
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS to "acessibilidade"
            "apps" -> Settings.ACTION_APPLICATION_SETTINGS to "aplicativos"
            else -> Settings.ACTION_SETTINGS to "configurações"
        }
        try {
            startActivity(Intent(action))
            val note = when (screen) {
                "wifi", "bluetooth", "airplane", "nfc", "hotspot", "mobile_data" ->
                    " O Android não deixa aplicativo comum ligar e desligar isso direto, então abri a tela para você tocar."
                else -> ""
            }
            respond("Abrindo $spoken.$note")
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
                respond("Abri as configurações gerais; a tela de $spoken não abriu direto neste aparelho.")
            } catch (_: ActivityNotFoundException) {
                respond("Não consegui abrir as configurações.")
            }
        }
    }

    private fun setRingerMode(mode: String) {
        val audio = audioManager()
        val notifications = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        try {
            when (mode) {
                "vibrate" -> {
                    audio.ringerMode = AudioManager.RINGER_MODE_VIBRATE
                    respond("Celular no modo vibração.")
                }
                "silent" -> {
                    audio.ringerMode = AudioManager.RINGER_MODE_SILENT
                    respond("Celular no silencioso.")
                }
                "normal" -> {
                    audio.ringerMode = AudioManager.RINGER_MODE_NORMAL
                    respond("Toque do celular de volta ao normal.")
                }
                "dnd", "dnd_off" -> {
                    if (!notifications.isNotificationPolicyAccessGranted) {
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                        respond("Para o não perturbe, o Android pede acesso especial. " +
                            "Abri a tela: conceda ao Nexa e peça de novo.")
                    } else {
                        notifications.setInterruptionFilter(
                            if (mode == "dnd") NotificationManager.INTERRUPTION_FILTER_PRIORITY
                            else NotificationManager.INTERRUPTION_FILTER_ALL
                        )
                        respond(if (mode == "dnd") "Não perturbe ativado." else "Não perturbe desativado.")
                    }
                }
            }
        } catch (e: SecurityException) {
            respond("O Android não deixou mudar esse modo agora. Abrindo o som nas configurações.")
            openSettingsScreen("sound")
        } catch (e: Exception) {
            respond("Não consegui mudar o modo do celular (${e.message ?: "erro"}).")
        }
    }

    private fun launcherApps(): List<Pair<String, String>> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return try {
            packageManager.queryIntentActivities(intent, 0)
                .map { it.loadLabel(packageManager).toString() to it.activityInfo.packageName }
                .distinctBy { it.second }
                .sortedBy { CommandParser.normalize(it.first) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun listApps() {
        Thread {
            val apps = launcherApps()
            runOnUiThread {
                if (apps.isEmpty()) {
                    respond("Não consegui listar os aplicativos.")
                } else {
                    val shown = apps.take(30).joinToString(", ") { it.first }
                    respond(
                        "Você tem ${apps.size} aplicativos que abrem pela tela inicial. " +
                            "Alguns: $shown" + if (apps.size > 30) " e mais ${apps.size - 30}." else ".",
                        speakText = "Você tem ${apps.size} aplicativos. A lista está na tela."
                    )
                }
            }
        }.start()
    }

    private fun uninstallApp(name: String) {
        val wanted = CommandParser.normalize(name)
        Thread {
            val apps = launcherApps()
            val found = apps.firstOrNull { CommandParser.normalize(it.first) == wanted }
                ?: apps.firstOrNull { CommandParser.normalize(it.first).contains(wanted) }
            runOnUiThread {
                if (found == null) {
                    respond("Não achei o aplicativo “${name.trim()}” para desinstalar.")
                } else {
                    try {
                        startActivity(Intent(Intent.ACTION_DELETE,
                            Uri.parse("package:${found.second}")))
                        respond("Abrindo a desinstalação do ${found.first}. Confirme na tela do Android.")
                    } catch (_: ActivityNotFoundException) {
                        respond("Não consegui abrir a desinstalação do ${found.first}.")
                    }
                }
            }
        }.start()
    }

    private fun mediaControl(action: String) {
        // Player interno primeiro: "pausa a música"/"próxima" controlam
        // os arquivos do aparelho que o próprio Nexa está tocando.
        if (action != "pause") NexaSpeechOutput.stop()
        NexaMusicPlayer.control(this, action)?.let {
            // Não falar por cima da música que acabou de (re)começar.
            val silent = it.startsWith("Tocando") || it.startsWith("Carregando") ||
                it.startsWith("Já está tocando") || it.contains("segundos. Tocando")
            respond(it, speakText = if (silent) null else it, record = !silent)
            return
        }
        val keyCode = when (action) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "ff" -> KeyEvent.KEYCODE_MEDIA_FAST_FORWARD
            "rw" -> KeyEvent.KEYCODE_MEDIA_REWIND
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        try {
            val audio = audioManager()
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            respond(when (action) {
                "play" -> "Tocando a mídia do celular."
                "pause" -> "Mídia do celular pausada."
                "next" -> "Próxima música."
                "previous" -> "Música anterior."
                "ff" -> "Avançando o áudio."
                "rw" -> "Retrocedendo o áudio."
                else -> "Comando de mídia enviado."
            })
        } catch (e: Exception) {
            respond("Não consegui controlar a mídia (${e.message ?: "erro"}). " +
                "Abra um aplicativo de música primeiro.")
        }
    }

    // ---- acessibilidade / notificações (fase seguinte) ---------------------

    private fun renderServiceStatus() {
        if (!::accessibilityStatusView.isInitialized ||
            !::notificationStatusView.isInitialized
        ) return
        val accessibilityOn = NexaAccessibilityService.isEnabled(this)
        val notificationsOn = NexaNotificationService.isEnabled(this)
        accessibilityStatusView.text =
            if (accessibilityOn) "✅ Ligada" else "⚪ Desligada"
        accessibilityStatusView.setTextColor(if (accessibilityOn) COLOR_ACCENT else COLOR_MUTED)
        notificationStatusView.text =
            if (notificationsOn) "✅ Ligado" else "⚪ Desligado"
        notificationStatusView.setTextColor(if (notificationsOn) COLOR_ACCENT else COLOR_MUTED)
        // Assistente padrão relido ao voltar da tela do sistema.
        assistantStatusView?.let { view ->
            val isDefault = NexaAssistant.isDefaultAssistant(this)
            view.text = if (isDefault) {
                "✅ Sim"
            } else {
                val current = NexaAssistant.currentAssistantLabel(this)
                if (current.isNullOrBlank()) "⚪ Não" else "⚪ Não (atual: $current)"
            }
            view.setTextColor(if (isDefault) COLOR_ACCENT else COLOR_MUTED)
        }
        if (::wakeDiagnosticView.isInitialized) {
            wakeDiagnosticView.text = NexaAccessibilityService.diagnosticText(this)
        }
    }

    private fun openAccessibilitySettings() {
        // A notificação reserva do segurar-volume precisa desta permissão
        // (Android 13+); pede junto, uma vez, sem bloquear o caminho.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4202)
        }
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            respond(
                "Abri a acessibilidade do Android. Toque em “Nexa” na lista " +
                    "de serviços instalados e ligue. Depois é só segurar o " +
                    "botão de volume, com a tela ligada, para me acordar.",
                record = false
            )
        } catch (_: ActivityNotFoundException) {
            respond("Não consegui abrir a tela de acessibilidade neste aparelho.", record = false)
        }
    }

    /**
     * Abre a tela do sistema para escolher o assistente padrão.
     * Quem escolhe é o Fernando — sem root o Nexa não se impõe.
     */
    private fun openAssistantSettings() {
        val route = NexaAssistant.openAssistantSettings(this)
        respond(
            when (route) {
                NexaAssistant.SettingsRoute.ROLE_REQUEST ->
                    "Abri o pedido do Android: confirme o Nexa como " +
                        "assistente padrão. Depois o gesto/botão de " +
                        "assistente do aparelho abre a faixa já ouvindo."
                NexaAssistant.SettingsRoute.DEFAULT_APPS ->
                    "Abri os apps padrão. Toque em “App de assistência " +
                        "digital” e escolha o Nexa."
                NexaAssistant.SettingsRoute.VOICE_INPUT ->
                    "Abri a entrada de voz e assistência. Escolha o " +
                        "Nexa como assistente."
                NexaAssistant.SettingsRoute.SETTINGS ->
                    "Abri as Configurações. Vá em Apps → Apps padrão → " +
                        "App de assistência digital e escolha o Nexa."
                null ->
                    "Não consegui abrir a tela de assistente padrão " +
                        "neste aparelho. Caminho manual: Configurações " +
                        "→ Apps → Apps padrão → App de assistência " +
                        "digital → Nexa."
            },
            record = false
        )
    }

    private fun openNotificationAccessSettings() {
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            respond(
                "Abri o acesso a notificações do Android. Ligue o “Nexa” " +
                    "na lista e depois peça “lê as notificações”.",
                record = false
            )
        } catch (_: ActivityNotFoundException) {
            respond("Não consegui abrir a tela de acesso a notificações.", record = false)
        }
    }

    // Concessões de uma vez para a palavra-chave abrir a faixa sem toque.

    private fun openOverlaySettings() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
            respond(
                "Abri “aparecer sobre outros apps”. Permita para o Nexa: " +
                    "é o que deixa a faixa abrir sozinha já ouvindo ao " +
                    "ouvir “Nexa”, sem tocar em notificação.",
                record = false
            )
        } catch (_: ActivityNotFoundException) {
            respond("Não consegui abrir a tela de sobreposição neste aparelho.", record = false)
        }
    }

    private fun openFullScreenIntentSettings() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                        Uri.parse("package:$packageName")
                    )
                )
                respond(
                    "Abri as notificações em tela cheia. Permita para o " +
                        "Nexa abrir a faixa com o celular bloqueado.",
                    record = false
                )
            } else {
                // Antes do Android 14 não há tela de concessão: a
                // permissão do manifesto já vale. Mostra as notificações.
                openAppNotificationSettings()
            }
        } catch (_: ActivityNotFoundException) {
            openAppNotificationSettings()
        }
    }

    private fun openAppNotificationSettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            )
            respond(
                "Abri as notificações do Nexa. Deixe permitidas: elas são " +
                    "só a reserva silenciosa, não o caminho esperado.",
                record = false
            )
        } catch (_: ActivityNotFoundException) {
            respond("Não consegui abrir as notificações do app.", record = false)
        }
    }

    private fun openBatteryOptimizationSettings() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")
                )
            )
            respond(
                "Abri a bateria do Nexa. Escolha sem restrição para o " +
                    "Android não matar a escuta da palavra-chave.",
                record = false
            )
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                respond("Não consegui abrir a tela de bateria.", record = false)
            }
        }
    }

    /**
     * Ação global do celular via acessibilidade ("volta", "tela inicial",
     * "captura a tela"...). Sem o serviço ligado, fala o motivo e abre a
     * tela certa para ligar. Painel de notificações/configurações rápidas
     * ainda tenta a API interna antes, como nas versões anteriores.
     */
    private fun globalAction(action: String) {
        val spoken = when (action) {
            "back" -> "Voltando."
            "home" -> "Indo para a tela inicial."
            "recents" -> "Abrindo os aplicativos recentes."
            "notifications" -> "Abrindo as notificações."
            "quick_settings" -> "Abrindo as configurações rápidas."
            "screenshot" -> "Capturando a tela."
            "lock" -> "Bloqueando a tela."
            "split_screen" -> "Dividindo a tela."
            else -> "Feito."
        }
        if ((action == "screenshot" || action == "lock") &&
            Build.VERSION.SDK_INT < Build.VERSION_CODES.P
        ) {
            respond(
                "Este Android é anterior ao 9, e " +
                    (if (action == "screenshot") "capturar a tela" else "bloquear a tela") +
                    " por acessibilidade só existe do Android 9 para cima."
            )
            return
        }
        val service = NexaAccessibilityService.instance()
        if (service == null) {
            if ((action == "notifications" || action == "quick_settings") &&
                tryExpandPanel(action == "quick_settings")
            ) {
                respond(spoken)
                return
            }
            respond(
                "Para isso eu preciso do serviço de acessibilidade ligado. " +
                    "Abri a tela do Android: toque em “Nexa” e ligue. " +
                    "É uma vez só, e eu não leio o conteúdo da sua tela."
            )
            openAccessibilitySettingsQuietly()
            return
        }
        // Fala antes de agir: voltar/home/bloquear tiram o Nexa da frente
        // e cortariam a voz no meio se agíssemos na hora. Na faixa,
        // voltar/captura/dividir precisam que ela saia ANTES da ação
        // global, senão o "volta" fecha a faixa e a captura a fotografa:
        // agenda pelo serviço de acessibilidade e fecha a faixa já.
        respond(spoken)
        if (stripMode && (action == "back" || action == "screenshot" || action == "split_screen")) {
            service.performDelayed(action, 850)
            mainHandler.postDelayed({ finishStripAfterGlobalAction() }, 300)
            return
        }
        mainHandler.postDelayed({
            if (!service.perform(action)) {
                respond(
                    when (action) {
                        "split_screen" ->
                            "Não consegui dividir a tela. Nem todo aparelho " +
                                "ou aplicativo aceita tela dividida."
                        "screenshot" -> "Não consegui capturar a tela neste aparelho."
                        else -> "Não consegui fazer isso agora."
                    },
                    record = false
                )
            }
        }, 700)
    }

    /** Gancho da faixa: fechar-se antes de voltar/capturar a tela. */
    protected open fun finishStripAfterGlobalAction() = Unit

    /**
     * Controle de tela/sistema sem IA. Rotação mexe em Settings.System
     * (mesma concessão do brilho); desligar/reiniciar pedem confirmação
     * e abrem o menu de energia; o resto roda no serviço de
     * acessibilidade sobre o aplicativo de baixo. Na faixa, ela fecha
     * antes da ação para o toque/rolagem cair no app certo e a leitura
     * da tela não ler a própria faixa.
     */
    private fun screenControl(command: NexaCommand.ScreenControl) {
        when (command.action) {
            NexaScreenControl.POWER_OFF, NexaScreenControl.REBOOT -> {
                pendingPowerAction = command.action
                respond(
                    "Aplicativo comum não " +
                        (if (command.action == NexaScreenControl.POWER_OFF) {
                            "desliga"
                        } else {
                            "reinicia"
                        }) +
                        " o celular direto, sem root. Diga “sim” que eu " +
                        "abro o menu de energia e você toca em " +
                        (if (command.action == NexaScreenControl.POWER_OFF) {
                            "desligar."
                        } else {
                            "reiniciar."
                        })
                )
                return
            }
            NexaScreenControl.ROTATION_LOCK,
            NexaScreenControl.ROTATION_UNLOCK,
            NexaScreenControl.ROTATE_SCREEN -> {
                rotationControl(command.action)
                return
            }
        }
        val service = NexaAccessibilityService.instance()
        if (service == null) {
            respond(
                "Para controlar a tela de outro aplicativo eu preciso " +
                    "do serviço de acessibilidade ligado. Abri a tela " +
                    "do Android: toque em “Nexa” e ligue. É uma vez só; " +
                    "eu só leio os rótulos da tela no momento do comando " +
                    "e não guardo nada."
            )
            openAccessibilitySettingsQuietly()
            return
        }
        if (stripMode) {
            // A faixa sai da frente; o serviço executa e a resposta é
            // falada pelo TTS compartilhado (sobrevive ao fechamento).
            service.screenControlDelayed(command, 850L) { _, message ->
                NexaSpeechOutput.init(this)
                NexaSpeechOutput.speak(message)
            }
            respond(
                when (command.action) {
                    NexaScreenControl.AUTO_SCROLL_START -> "Ligando a auto rolagem…"
                    NexaScreenControl.READ_SCREEN -> "Lendo a tela…"
                    else -> "Fazendo na tela…"
                },
                record = false
            )
            mainHandler.postDelayed({ finishStripAfterGlobalAction() }, 300)
            return
        }
        service.screenControl(command) { _, message -> respond(message) }
    }

    /** Travar/destravar/girar a rotação (Settings.System, como o brilho). */
    private fun rotationControl(action: String) {
        if (!Settings.System.canWrite(this)) {
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_WRITE_SETTINGS,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (_: ActivityNotFoundException) {
                // A resposta abaixo explica mesmo sem a tela abrir.
            }
            respond(
                "Para mexer na rotação, o Android pede a concessão " +
                    "“alterar configurações do sistema” (a mesma do " +
                    "brilho). Abri a tela: conceda ao Nexa e peça de novo."
            )
            return
        }
        try {
            when (action) {
                NexaScreenControl.ROTATION_LOCK -> {
                    @Suppress("DEPRECATION")
                    val rotation = windowManager.defaultDisplay.rotation
                    Settings.System.putInt(
                        contentResolver,
                        Settings.System.USER_ROTATION, rotation
                    )
                    Settings.System.putInt(
                        contentResolver,
                        Settings.System.ACCELEROMETER_ROTATION, 0
                    )
                    respond("Rotação travada do jeito que a tela está.")
                }
                NexaScreenControl.ROTATION_UNLOCK -> {
                    Settings.System.putInt(
                        contentResolver,
                        Settings.System.ACCELEROMETER_ROTATION, 1
                    )
                    respond("Rotação automática ligada.")
                }
                else -> {
                    @Suppress("DEPRECATION")
                    val current = windowManager.defaultDisplay.rotation
                    val next = when (current) {
                        Surface.ROTATION_0 -> Surface.ROTATION_90
                        Surface.ROTATION_90 -> Surface.ROTATION_180
                        Surface.ROTATION_180 -> Surface.ROTATION_270
                        else -> Surface.ROTATION_0
                    }
                    Settings.System.putInt(
                        contentResolver,
                        Settings.System.ACCELEROMETER_ROTATION, 0
                    )
                    Settings.System.putInt(
                        contentResolver,
                        Settings.System.USER_ROTATION, next
                    )
                    respond(
                        "Girei a tela e travei nessa posição. Diga " +
                            "“destrava a rotação” para voltar ao automático."
                    )
                }
            }
        } catch (e: Exception) {
            respond("Não consegui mexer na rotação (${e.message ?: "erro"}).")
        }
    }

    private fun openAccessibilitySettingsQuietly() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            // A resposta falada já explicou; sem tela, sem crash.
        }
    }

    /** API interna antiga de abrir o painel (só alguns aparelhos aceitam). */
    private fun tryExpandPanel(quickSettings: Boolean): Boolean =
        try {
            val service = getSystemService("statusbar")
            val methodName =
                if (quickSettings) "expandSettingsPanel" else "expandNotificationsPanel"
            val method = service.javaClass.getMethod(methodName)
            method.isAccessible = true
            method.invoke(service)
            true
        } catch (_: Exception) {
            false
        }

    private fun readNotifications() {
        val service = NexaNotificationService.instance()
        if (service == null) {
            respond(
                "Para ler as notificações eu preciso do acesso a " +
                    "notificações ligado. Abri a tela do Android: ligue o " +
                    "“Nexa” na lista. Eu leio só em voz, nada fica gravado."
            )
            try {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (_: ActivityNotFoundException) {
            }
            return
        }
        val total = service.count()
        if (total == 0) {
            respond("Você não tem notificações agora.")
            return
        }
        val summaries = service.summaries(limit = 5)
        val parts = summaries.mapIndexed { index, summary ->
            val detail = listOf(summary.title, summary.text)
                .filter { it.isNotBlank() }
                .joinToString(". ")
                .take(180)
            "${index + 1}. ${summary.appName}" +
                if (detail.isBlank()) "." else ": $detail."
        }
        val remaining = total - summaries.size
        val tail = if (remaining > 0) {
            " E mais $remaining ${if (remaining == 1) "notificação" else "notificações"}."
        } else {
            ""
        }
        respond(
            "Você tem $total ${if (total == 1) "notificação" else "notificações"}. " +
                parts.joinToString(" ") + tail
        )
    }

    private fun clearNotifications() {
        val service = NexaNotificationService.instance()
        if (service == null) {
            respond(
                "Para limpar as notificações eu preciso do acesso a " +
                    "notificações ligado. Abri a tela do Android: ligue o “Nexa”."
            )
            try {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (_: ActivityNotFoundException) {
            }
            return
        }
        val before = service.clearAll()
        respond(
            if (before == 0) {
                "Não tinha notificação para limpar."
            } else {
                "Limpei as notificações. Se alguma fixa ficar, é o " +
                    "Android que não deixa descartar (ex.: música tocando)."
            }
        )
    }

    private fun openLatestNotification() {
        val service = NexaNotificationService.instance()
        if (service == null) {
            respond(
                "Para abrir a notificação eu preciso do acesso a " +
                    "notificações ligado. Abri a tela do Android: ligue o “Nexa”."
            )
            try {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (_: ActivityNotFoundException) {
            }
            return
        }
        val app = service.openLatest()
        respond(
            if (app != null) {
                "Abrindo a notificação mais recente, do $app."
            } else {
                "Não achei notificação que dê para abrir agora."
            }
        )
    }

    private fun darkMode(enabled: Boolean?) {
        // Tema do sistema não é alternável por app comum nas versões novas.
        openSettingsScreen("display")
        respond("Abri as configurações de tela para o modo " +
            (if (enabled == true) "escuro" else "claro") +
            ". O Android não deixa aplicativo comum trocar o tema do sistema direto.")
    }

    private fun openFiles() {
        val candidates = listOf(
            Intent(Intent.ACTION_VIEW).setDataAndType(
                Uri.parse("content://com.android.externalstorage.documents/root/primary"),
                "vnd.android.document/root"
            ),
            Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
        )
        for (intent in candidates) {
            try {
                startActivity(intent)
                respond("Abrindo os arquivos.")
                return
            } catch (_: ActivityNotFoundException) {
            }
        }
        respond("Não achei um gerenciador de arquivos neste aparelho.")
    }

    private fun storageText(): String {
        return try {
            val stat = StatFs(Environment.getDataDirectory().path)
            val freeGb = stat.availableBytes / 1_000_000_000.0
            val totalGb = stat.totalBytes / 1_000_000_000.0
            "Armazenamento: %.1f GB livres de %.1f GB.".format(Locale("pt", "BR"), freeGb, totalGb)
        } catch (_: Exception) {
            "Não consegui ler o armazenamento agora."
        }
    }

    private fun openMaps(query: String?) {
        val uri = if (query.isNullOrBlank()) "geo:0,0" else "geo:0,0?q=" + Uri.encode(query)
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)))
            respond(if (query.isNullOrBlank()) "Abrindo os mapas." else "Abrindo os mapas em $query.")
        } catch (_: ActivityNotFoundException) {
            respond("Não achei um aplicativo de mapas neste aparelho.")
        }
    }

    private fun routeTo(destination: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW,
                Uri.parse("google.navigation:q=" + Uri.encode(destination))))
            respond("Traçando rota para $destination.")
        } catch (_: ActivityNotFoundException) {
            openMaps(destination)
        }
    }

    private fun requestCurrentLocation() {
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            requestPermissions(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                REQ_LOCATION
            )
            respond("Preciso da permissão de localização para dizer onde você está.", record = false)
            return
        }
        currentLocation()
    }

    private fun currentLocation() {
        try {
            val manager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER)
            var best: android.location.Location? = null
            for (provider in providers) {
                try {
                    val loc = manager.getLastKnownLocation(provider) ?: continue
                    if (best == null || loc.time > best.time) best = loc
                } catch (_: SecurityException) {
                } catch (_: IllegalArgumentException) {
                }
            }
            val location = best
            if (location == null) {
                respond("Ainda não tenho uma localização recente. Abra os mapas um instante e peça de novo.")
                return
            }
            Thread {
                var address: String? = null
                try {
                    @Suppress("DEPRECATION")
                    val results = Geocoder(this, Locale("pt", "BR"))
                        .getFromLocation(location.latitude, location.longitude, 1)
                    val first = results?.firstOrNull()
                    if (first != null) {
                        address = listOfNotNull(first.thoroughfare, first.subLocality, first.locality)
                            .distinct().joinToString(", ").ifEmpty { null }
                    }
                } catch (_: Exception) {
                }
                runOnUiThread {
                    respond(
                        if (address != null) "Você está perto de $address."
                        else "Sua localização aproximada é %.5f, %.5f.".format(
                            Locale.US, location.latitude, location.longitude)
                    )
                }
            }.start()
        } catch (e: SecurityException) {
            respond("Sem permissão de localização eu não consigo dizer onde você está.")
        } catch (e: Exception) {
            respond("Não consegui consultar a localização (${e.message ?: "erro"}).")
        }
    }

    private fun deviceInfoText(): String {
        val android = Build.VERSION.RELEASE ?: "?"
        return "Este é um ${Build.MANUFACTURER} ${Build.MODEL}, Android $android. " +
            batteryText() + " " + storageText()
    }

    private fun sensorsText(): String {
        return try {
            val manager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
            val names = manager.getSensorList(Sensor.TYPE_ALL)
                .map { it.name }.distinct()
            if (names.isEmpty()) "Não achei sensores neste aparelho."
            else "Este aparelho tem ${names.size} sensores. Alguns: " +
                names.take(12).joinToString(", ") + "."
        } catch (e: Exception) {
            "Não consegui listar os sensores (${e.message ?: "erro"})."
        }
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
        openYoutubeUrl(
            NexaYoutube.searchUrl(query),
            "Procurando “$query” no YouTube."
        )
    }

    /** Abre uma URL do YouTube no app; sem o app, cai para o navegador. */
    private fun openYoutubeUrl(url: String, successText: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                setPackage(NexaYoutube.PACKAGE)
            })
            respond(successText)
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                respond("$successText (Pelo navegador, porque o aplicativo " +
                    "do YouTube não foi encontrado.)")
            } catch (_: ActivityNotFoundException) {
                respond("Não consegui abrir o YouTube nem o navegador.")
            }
        }
    }

    // ---- autonomia por mapeamento de apps (sem IA) -------------------------

    private var automationAiFallbackFor: String? = null

    /**
     * Executa tarefa mapeada (Agenda/Relógio/Keep/YouTube/caminho
     * gravado). Caminho oficial (intent) abre o app já no ponto certo e
     * o motor de acessibilidade faz os toques por rótulo. Sem
     * acessibilidade, abre preenchido e diz o toque que falta — nunca
     * finge que salvou. Gemini só entra se o caminho falhar, uma vez,
     * e só com chave+interruptor ligados.
     */
    private fun appAutomation(task: NexaAppTask, original: String) {
        val service = NexaAccessibilityService.instance()
        when (task.action) {
            NexaAppMaps.CANCEL -> {
                if (service?.cancelAutomation() == true) {
                    respond("Automação cancelada.")
                } else {
                    respond("Não há automação em andamento para cancelar.")
                }
                return
            }
            NexaAppMaps.RECORD_START -> {
                val name = task.text.orEmpty()
                when {
                    service == null -> respond(
                        "Para gravar caminho eu preciso da acessibilidade " +
                            "do Nexa ligada (aba Acessibilidade)."
                    )
                    service.isRecordingPath() -> respond(
                        "Já estou gravando um caminho. Diga “para de " +
                            "gravar o caminho” para terminar."
                    )
                    service.startRecordingPath(name) -> respond(
                        "Gravando o caminho “$name”. Vá ao aplicativo e " +
                            "toque nos botões na ordem certa; quando " +
                            "terminar, diga “para de gravar o caminho” " +
                            "ou toque em Parar gravação na notificação. " +
                            "Só os toques são guardados, não o que você digitar."
                    )
                    else -> respond(
                        "Não consegui começar a gravação agora; " +
                            "termine a automação em andamento primeiro."
                    )
                }
                return
            }
            NexaAppMaps.RECORD_STOP -> {
                val path = service?.stopRecordingPath()
                when {
                    service == null -> respond(
                        "A acessibilidade do Nexa está desligada; " +
                            "não há gravação para parar."
                    )
                    path == null -> respond("Não estou gravando caminho nenhum.")
                    path.steps.isEmpty() || path.packageName.isBlank() -> respond(
                        "Gravação encerrada sem nenhum toque válido; " +
                            "não guardei o caminho “${path.name}”."
                    )
                    else -> {
                        val paths = NexaRecordedPathStore.load(this)
                            .filter {
                                CommandParser.normalize(it.name) !=
                                    CommandParser.normalize(path.name)
                            } + path
                        NexaRecordedPathStore.save(this, paths)
                        renderRecordedPaths()
                        respond(
                            "Caminho “${path.name}” guardado com " +
                                "${path.steps.size} toques. Diga “executa " +
                                "o caminho ${path.name}” quando quiser."
                        )
                    }
                }
                return
            }
            NexaAppMaps.RECORD_LIST -> {
                val paths = NexaRecordedPathStore.load(this)
                respond(
                    if (paths.isEmpty()) {
                        "Nenhum caminho gravado ainda. Diga “grava um " +
                            "caminho chamado teste” e toque nos botões do app."
                    } else {
                        "Caminhos gravados: " +
                            paths.joinToString(", ") {
                                "“${it.name}” (${it.steps.size} toques)"
                            } + "."
                    }
                )
                return
            }
            NexaAppMaps.RECORD_DELETE -> {
                val name = task.text.orEmpty()
                val paths = NexaRecordedPathStore.load(this)
                val kept = paths.filter {
                    CommandParser.normalize(it.name) !=
                        CommandParser.normalize(name)
                }
                if (kept.size == paths.size) {
                    respond("Não achei o caminho “$name” para apagar.")
                } else {
                    NexaRecordedPathStore.save(this, kept)
                    renderRecordedPaths()
                    respond("Caminho “$name” apagado.")
                }
                return
            }
            NexaAppMaps.RECORD_RUN -> {
                val name = task.text.orEmpty()
                val path = NexaRecordedPathStore.find(this, name)
                if (path == null) {
                    respond(
                        "Não achei o caminho “$name”. Diga “lista os " +
                            "caminhos gravados” para ver os que existem."
                    )
                    return
                }
                runAutomationPlan(NexaAppMaps.recordedPlan(path), original)
                return
            }
        }
        val plan = NexaAppMaps.plan(task)
        if (plan == null) {
            respond("Ainda não sei fazer isso nesse aplicativo.")
            return
        }
        runAutomationPlan(plan, original, task)
    }

    private fun runAutomationPlan(
        plan: NexaAppPlan,
        original: String,
        task: NexaAppTask? = null
    ) {
        val service = NexaAccessibilityService.instance()
        // Abertura oficial (intent) antes dos passos de acessibilidade.
        if (plan.launch != "open_package" && plan.launch != "none") {
            val launched = launchAutomationIntent(plan, task)
            if (!launched) {
                respond(
                    "Não achei o aplicativo ${plan.appLabel} instalado " +
                        "neste aparelho para ${plan.title.lowercase()}."
                )
                return
            }
        }
        if (plan.steps.isEmpty()) {
            respond(plan.successText)
            return
        }
        if (service == null) {
            // Sem acessibilidade: o app já abriu no ponto certo (quando
            // há intent); diz exatamente o toque que falta.
            respond(
                "Abri o ${plan.appLabel} no ponto certo, mas para eu " +
                    "tocar por você preciso da acessibilidade do Nexa " +
                    "ligada (aba Acessibilidade). Por enquanto, termine " +
                    "na tela: ${plan.steps.last().description}."
            )
            return
        }
        respond("Automatizando: ${plan.title}…", record = false)
        service.runAppPlan(
            plan,
            onProgress = { progress ->
                respond(progress, speakText = null, record = false)
            },
            onResult = { ok, message ->
                if (ok) {
                    respond(message)
                } else {
                    automationFailed(message, original)
                }
            }
        )
    }

    /**
     * Caminho mapeado falhou: fala o motivo e, só se a IA estiver
     * ligada com chave, pede uma sugestão uma única vez por frase
     * (sem laço). Sem chave, nada muda: a falha honesta é a resposta.
     */
    private fun automationFailed(message: String, original: String) {
        val canAskAi = NexaAiLogic.shouldCall(
            enabled = NexaAiStore.isEnabled(this),
            hasKey = NexaAiStore.hasKey(this, NexaAiStore.activeProvider(this)),
            parserUnderstood = false,
            explicit = false
        ) && !NexaAiLogic.looksSensitive(original) &&
            automationAiFallbackFor != original &&
            !message.startsWith("Automação cancelada")
        if (!canAskAi) {
            respond(message)
            return
        }
        automationAiFallbackFor = original
        respond("$message Vou perguntar pra IA uma alternativa.", record = false)
        askAi(
            "O comando \"$original\" falhou no aplicativo: $message " +
                "Sugira um comando do Nexa alternativo ou explique " +
                "curto como fazer manualmente.",
            explicit = false,
            original = original
        )
    }

    /** Intents oficiais de abertura; false = app não instalado/recusou. */
    private fun launchAutomationIntent(
        plan: NexaAppPlan,
        task: NexaAppTask?
    ): Boolean {
        val intent = when (plan.launch) {
            "calendar_insert" -> {
                val begin = Calendar.getInstance().apply {
                    add(Calendar.DAY_OF_YEAR, task?.dayOffset ?: 0)
                    if (task?.hour != null) {
                        set(Calendar.HOUR_OF_DAY, task.hour)
                        set(Calendar.MINUTE, task.minute ?: 0)
                        set(Calendar.SECOND, 0)
                        if (timeInMillis < System.currentTimeMillis() &&
                            (task.dayOffset ?: 0) == 0
                        ) {
                            add(Calendar.DAY_OF_YEAR, 1)
                        }
                    } else {
                        add(Calendar.HOUR_OF_DAY, 1)
                        set(Calendar.MINUTE, 0)
                    }
                }
                Intent(Intent.ACTION_INSERT).apply {
                    data = CalendarContract.Events.CONTENT_URI
                    setPackage(NexaAppMaps.PKG_CALENDAR)
                    putExtra(
                        CalendarContract.Events.TITLE,
                        task?.text?.takeIf { it.isNotBlank() } ?: "Novo evento"
                    )
                    putExtra(
                        CalendarContract.EXTRA_EVENT_BEGIN_TIME,
                        begin.timeInMillis
                    )
                    putExtra(
                        CalendarContract.EXTRA_EVENT_END_TIME,
                        begin.timeInMillis + 60 * 60 * 1000L
                    )
                }
            }
            "keep_send" -> Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                setPackage(NexaAppMaps.PKG_KEEP)
                putExtra(
                    Intent.EXTRA_TEXT,
                    task?.items?.takeIf { it.isNotEmpty() }
                        ?.joinToString("\n") ?: task?.text.orEmpty()
                )
                if (task?.action == NexaAppMaps.CREATE_LIST) {
                    putExtra(Intent.EXTRA_SUBJECT, "Lista de compras")
                }
            }
            "clock_alarm" -> Intent(AlarmClock.ACTION_SET_ALARM).apply {
                setPackage(NexaAppMaps.PKG_CLOCK)
                putExtra(AlarmClock.EXTRA_HOUR, task?.hour ?: 7)
                putExtra(AlarmClock.EXTRA_MINUTES, task?.minute ?: 0)
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                putExtra(AlarmClock.EXTRA_VIBRATE, true)
            }
            "clock_timer" -> Intent(AlarmClock.ACTION_SET_TIMER).apply {
                setPackage(NexaAppMaps.PKG_CLOCK)
                putExtra(AlarmClock.EXTRA_LENGTH, task?.seconds ?: 60)
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            }
            "clock_show_alarms" -> Intent(AlarmClock.ACTION_SHOW_ALARMS).apply {
                setPackage(NexaAppMaps.PKG_CLOCK)
            }
            "youtube_search" -> Intent(
                Intent.ACTION_VIEW,
                Uri.parse(NexaYoutube.searchUrl(task?.text.orEmpty()))
            ).apply { setPackage(NexaAppMaps.PKG_YOUTUBE) }
            else -> return true
        }
        return try {
            startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (e: SecurityException) {
            // Relógio recusou o modo silencioso: abre preenchido.
            if (plan.launch in setOf("clock_alarm", "clock_timer")) {
                try {
                    intent.putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                    startActivity(intent)
                    true
                } catch (_: Exception) {
                    false
                }
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Comandos do YouTube no celular: deep link para abrir/buscar/
     * navegar, tecla de mídia para reprodução, volume do fluxo de
     * mídia e acessibilidade para botão visível da tela atual. O que
     * depende da tela só confirma sucesso se o botão foi tocado.
     */
    private fun youtubeAction(command: NexaCommand.YoutubeAction) {
        val action = command.action
        when (action) {
            NexaYoutube.OPEN -> openAppByName("youtube")
            NexaYoutube.SEARCH -> {
                val query = command.query.orEmpty()
                if (query.isBlank()) {
                    respond("O que você quer procurar no YouTube?")
                } else {
                    openYoutubeUrl(
                        NexaYoutube.searchUrl(query, command.detail),
                        NexaYoutube.successText(action, query)
                    )
                }
            }
            NexaYoutube.NAVIGATE -> {
                val url = NexaYoutube.navigationUrl(command.query)
                if (url == null) {
                    respond("Não conheço esse destino no YouTube.")
                } else {
                    openYoutubeUrl(
                        url, NexaYoutube.successText(action, command.query)
                    )
                }
            }
            NexaYoutube.PLAY -> youtubeMediaKey(
                KeyEvent.KEYCODE_MEDIA_PLAY, action
            )
            NexaYoutube.PAUSE -> youtubeMediaKey(
                KeyEvent.KEYCODE_MEDIA_PAUSE, action
            )
            NexaYoutube.NEXT -> youtubeMediaKey(
                KeyEvent.KEYCODE_MEDIA_NEXT, action
            )
            NexaYoutube.PREVIOUS -> youtubeMediaKey(
                KeyEvent.KEYCODE_MEDIA_PREVIOUS, action
            )
            NexaYoutube.FORWARD -> youtubeSeek(
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, action,
                command.amount ?: 10
            )
            NexaYoutube.BACKWARD -> youtubeSeek(
                KeyEvent.KEYCODE_MEDIA_REWIND, action,
                command.amount ?: 10
            )
            NexaYoutube.RESTART -> youtubeMediaKey(
                KeyEvent.KEYCODE_MEDIA_PREVIOUS, action
            )
            NexaYoutube.VOLUME_UP -> youtubeVolume(
                AudioManager.ADJUST_RAISE, command.amount ?: 1, action
            )
            NexaYoutube.VOLUME_DOWN -> youtubeVolume(
                AudioManager.ADJUST_LOWER, command.amount ?: 1, action
            )
            NexaYoutube.MUTE -> youtubeVolume(
                AudioManager.ADJUST_MUTE, 1, action
            )
            NexaYoutube.UNMUTE -> youtubeVolume(
                AudioManager.ADJUST_UNMUTE, 1, action
            )
            NexaYoutube.OPEN_FIRST_RESULT -> {
                val service = NexaAccessibilityService.instance()
                if (service == null) {
                    respond(
                        "Para abrir o primeiro resultado eu preciso da " +
                            "acessibilidade do Nexa ligada, com os " +
                            "resultados do YouTube na tela."
                    )
                } else {
                    service.clickYoutubeFirstResult { clicked ->
                        respond(
                            if (clicked) NexaYoutube.successText(action)
                            else NexaYoutube.failureText(action)
                        )
                    }
                }
            }
            else -> {
                // Botão visível da tela atual (tela cheia, legendas,
                // curtir, inscrever-se, compartilhar, velocidade...).
                val sequence = NexaYoutube.clickSequence(action)
                val service = NexaAccessibilityService.instance()
                when {
                    sequence.isEmpty() ->
                        respond(NexaYoutube.failureText(action))
                    service == null -> respond(
                        "Para isso eu preciso da acessibilidade do Nexa " +
                            "ligada e do vídeo aberto no YouTube, com os " +
                            "controles visíveis."
                    )
                    else -> service.clickYoutubeSequence(sequence) { clicked ->
                        respond(
                            if (clicked) NexaYoutube.successText(action)
                            else NexaYoutube.failureText(action)
                        )
                    }
                }
            }
        }
    }

    private fun youtubeMediaKey(keyCode: Int, action: String) {
        try {
            if (action != NexaYoutube.PAUSE) NexaSpeechOutput.stop()
            val audio = audioManager()
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            val text = NexaYoutube.successText(action)
            // Não falar por cima do vídeo que (re)começou.
            val silent = action == NexaYoutube.PLAY ||
                action == NexaYoutube.NEXT || action == NexaYoutube.RESTART
            respond(text, speakText = if (silent) null else text, record = !silent)
        } catch (e: Exception) {
            respond(
                "Não consegui controlar o vídeo (${e.message ?: "erro"}). " +
                    "Abra o YouTube e deixe um vídeo tocando primeiro."
            )
        }
    }

    /** Avanço/retrocesso: tecla de mídia pula ~10 s por toque no YouTube. */
    private fun youtubeSeek(keyCode: Int, action: String, seconds: Int) {
        try {
            val audio = audioManager()
            val taps = ((seconds + 9) / 10).coerceIn(1, 60)
            repeat(taps) {
                audio.dispatchMediaKeyEvent(
                    KeyEvent(KeyEvent.ACTION_DOWN, keyCode)
                )
                audio.dispatchMediaKeyEvent(
                    KeyEvent(KeyEvent.ACTION_UP, keyCode)
                )
            }
            val text = NexaYoutube.successText(action, amount = seconds)
            respond(text, speakText = null, record = false)
        } catch (e: Exception) {
            respond(
                "Não consegui ${if (action == NexaYoutube.FORWARD) "avançar" else "voltar"} " +
                    "o vídeo (${e.message ?: "erro"})."
            )
        }
    }

    private fun youtubeVolume(direction: Int, steps: Int, action: String) {
        try {
            val audio = audioManager()
            repeat(steps.coerceIn(1, 20)) {
                audio.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC, direction,
                    AudioManager.FLAG_SHOW_UI
                )
            }
            respond(NexaYoutube.successText(action))
        } catch (e: Exception) {
            respond("Não consegui mexer no volume do vídeo (${e.message ?: "erro"}).")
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
                        NexaMemoryStore.add(
                            this, "dispositivos",
                            "TV pareada: $pairedName"
                        )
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
        pendingTvCommands.clear()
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
                if (stripMode) {
                    "Você ainda não pareou uma TV. Abra o Nexa e pareie na " +
                        "aba TV primeiro."
                } else {
                    "Você ainda não pareou uma TV. Na aba TV, aqui embaixo, " +
                        "toque em “Buscar TVs na rede” e pareie a sua TV primeiro."
                }
            )
            return
        }
        // Desconectado mas pareado: tenta conectar uma vez e enfileira o
        // comando para executar assim que a sessão abrir (com timeout).
        pendingTvCommands.addLast(command)
        pendingTvHeard = lastHeard
        val token = ++pendingTvToken
        respond("Conectando na TV…", record = false)
        connectTv()
        mainHandler.postDelayed({
            if (token == pendingTvToken && pendingTvCommands.isNotEmpty()) {
                pendingTvCommands.clear()
                respond(
                    "Não consegui conectar na TV a tempo. Confira se ela está " +
                        "ligada e na mesma rede Wi-Fi e tente de novo.",
                    heard = pendingTvHeard
                )
            }
        }, TV_COMMAND_TIMEOUT_MS)
    }

    private fun runPendingTvCommand() {
        if (pendingTvCommands.isEmpty()) return
        val queued = pendingTvCommands.toList()
        pendingTvCommands.clear()
        pendingTvToken++
        // Em sequência com respiro: a TV perde teclas rápidas demais.
        queued.forEachIndexed { index, command ->
            mainHandler.postDelayed({
                respond(performTvCommand(command), heard = pendingTvHeard)
            }, index * 700L)
        }
    }

    private fun failPendingTvCommand(message: String) {
        if (pendingTvCommands.isEmpty()) return
        pendingTvCommands.clear()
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

/**
 * TTS compartilhado por tela completa e faixa inferior, com contexto do
 * aplicativo: a faixa pode fechar enquanto a resposta ainda é falada.
 * Se a voz ainda estiver inicializando, guarda a última frase e fala
 * assim que ficar pronta (antes, resposta rápida podia ficar muda).
 */
internal object NexaSpeechOutput {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: String? = null
    private var appContext: Context? = null

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("nexa", Context.MODE_PRIVATE)

    @Synchronized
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

    @Synchronized
    fun setVoiceEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("voz_ativada", enabled).apply()
        if (!enabled) {
            pending = null
            tts?.stop()
        }
    }

    @Synchronized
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

    @Synchronized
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
        return "Troquei a voz. Se não gostar, diga “mude sua voz” de novo."
    }

    @Synchronized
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

    @Synchronized
    fun stop() {
        pending = null
        tts?.stop()
        appContext?.let { NexaWakeWordStore.clearTtsSpeaking(it) }
    }
}
