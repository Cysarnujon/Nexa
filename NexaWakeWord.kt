package com.nexus.nexa

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import java.text.Normalizer

/**
 * Palavra-chave "Nexa" (wake word) — escuta contínua OPCIONAL, desligada
 * por padrão, usando o [SpeechRecognizer] do sistema. Sem modelo próprio,
 * sem biblioteca pesada e sem gravar áudio: quem reconhece é o serviço de
 * voz do aparelho (o mesmo que a faixa inferior já usa).
 *
 * LIMITAÇÕES HONESTAS (ler antes de ligar):
 * - Isto NÃO é um detector de palavra-chave leve de verdade (como o DSP
 *   dedicado de Alexa/Google Assistente). É o reconhecedor de fala comum
 *   reiniciando em loop: gasta bem mais bateria, pode apitar a cada
 *   reinício em alguns aparelhos/versões do app do Google e ocupa o
 *   microfone enquanto ligado (por isso pausa com o Nexa em primeiro
 *   plano e logo depois de acordar, para a faixa poder ouvir).
 * - Conforme o aparelho e a configuração do serviço de voz, o áudio pode
 *   ser processado na nuvem do Google (não forçamos offline nem online:
 *   [RecognizerIntent.EXTRA_PREFER_OFFLINE] não é definido). O Nexa em si
 *   não grava nem envia áudio nenhum; só recebe o texto reconhecido.
 * - Com a tela apagada o reconhecimento pode ficar mais lento ou ser
 *   limitado pelo fabricante (economia de bateria). A opção
 *   "pausar com a tela apagada" existe para quem prefere economizar.
 * - No Android 15+, receptor de BOOT_COMPLETED não pode iniciar serviço
 *   em primeiro plano do tipo microphone: depois de reiniciar o aparelho
 *   pode ser preciso abrir o Nexa uma vez para a escuta voltar (o erro
 *   fica no diagnóstico, ver [NexaWakeWordStore.diagnostic]).
 * - Falso positivo é possível (TV, conversa, outra pessoa falando
 *   "nexa"): por isso a detecção é conservadora — só "nexa" no começo da
 *   frase, com ou sem saudação antes (ver [NexaWakeWordMatcher]).
 *
 * Ao detectar: se a pessoa disse só a palavra-chave, abre a faixa
 * inferior já ouvindo ([MainActivity.EXTRA_LISTEN]). Se disse a palavra
 * seguida de comando ("nexa, liga a TV"), abre a faixa com
 * [NexaWakeWordStore.EXTRA_WAKE_COMMAND] contendo o comando já
 * normalizado, para o integrador executar sem ouvir de novo.
 */

// =======================================================================
// Detecção pura (testável sem Android)
// =======================================================================

/**
 * Reconhece a palavra-chave no início do texto reconhecido.
 *
 * Formas aceitas (após normalizar: minúsculas, sem acento/pontuação):
 * - "nexa" / "nexa <comando>"
 * - "ei nexa", "oi nexa", "ola nexa", "ok nexa", "okay nexa",
 *   "hey nexa", "e ai nexa" — com ou sem comando depois.
 *
 * Erros comuns do reconhecedor: "necha" só é aceito depois de saudação
 * ("oi necha"), porque sozinho é ambíguo demais. "nessa" NÃO é aceito em
 * hipótese alguma: é palavra comum do português ("nessa casa", "nessa
 * hora") e viraria falso positivo o tempo todo. "nexo"/"next" também
 * não. Melhor perder um acordar de vez em quando do que acordar sozinho.
 *
 * A palavra precisa estar no COMEÇO da frase: "liga a tv nexa" não
 * acorda. Isso também evita acordar com a própria resposta falada que
 * cite o nome no meio da frase.
 */
object NexaWakeWordMatcher {

    private val GREETINGS = setOf("ei", "oi", "ola", "ok", "okay", "hey")
    private val WAKE_WORDS = setOf("nexa")
    private val WAKE_AFTER_GREETING = setOf("nexa", "necha")

    /** Minúsculas, sem acentos, pontuação vira espaço, espaços únicos. */
    fun normalize(text: String): String {
        val withoutAccents = Normalizer.normalize(text, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
        val sb = StringBuilder(withoutAccents.length)
        for (ch in withoutAccents.lowercase()) {
            sb.append(if (ch.isLetterOrDigit()) ch else ' ')
        }
        return sb.toString().split(' ').filter { it.isNotEmpty() }.joinToString(" ")
    }

    /**
     * Extrai o comando depois da palavra-chave.
     * Retorna null se não acordou; "" se disse só a palavra-chave;
     * senão o comando normalizado (ex.: "nexa, liga a TV!" -> "liga a tv").
     */
    fun extractCommand(text: String?): String? {
        val tokens = normalize(text.orEmpty()).split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        val wakeEnd = when {
            tokens[0] in WAKE_WORDS -> 1
            tokens.size >= 2 && tokens[0] in GREETINGS &&
                tokens[1] in WAKE_AFTER_GREETING -> 2
            tokens.size >= 3 && tokens[0] == "e" && tokens[1] == "ai" &&
                tokens[2] in WAKE_AFTER_GREETING -> 3
            else -> return null
        }
        var rest = tokens.drop(wakeEnd)
        // "nexa nexa liga a tv": repetição da palavra não é comando.
        while (rest.isNotEmpty() && rest[0] in WAKE_WORDS) rest = rest.drop(1)
        // "nexa, por favor, liga a tv": cortesia não é comando.
        if (rest.size >= 2 && rest[0] == "por" && rest[1] == "favor") {
            rest = rest.drop(2)
        }
        return rest.joinToString(" ")
    }

    /** true se o texto é só a palavra-chave (com ou sem saudação). */
    fun isWakeOnly(text: String?): Boolean = extractCommand(text) == ""

    /**
     * Primeiro candidato (na ordem de confiança do reconhecedor) que
     * contém a palavra-chave; null se nenhum contém.
     */
    fun matchAny(candidates: List<String>): String? {
        for (candidate in candidates) {
            extractCommand(candidate)?.let { return it }
        }
        return null
    }
}

// =======================================================================
// Configuração, diagnóstico e ligar/desligar
// =======================================================================

/**
 * Estado da palavra-chave nas prefs "nexa" (as mesmas do resto do app) e
 * os helpers de ligar/desligar o serviço. A tela de configurações só
 * precisa desta API; o boot existente chama [startIfEnabled].
 */
object NexaWakeWordStore {

    /**
     * Extra String para a faixa inferior: comando já ouvido depois da
     * palavra-chave, normalizado (ex.: "liga a tv"). Quando presente, o
     * integrador deve executar o comando SEM começar a ouvir (ver
     * relatório de integração) e remover o extra após consumir, como já
     * faz com [MainActivity.EXTRA_ROUTINE_ID].
     */
    const val EXTRA_WAKE_COMMAND = "com.nexus.nexa.EXTRA_COMANDO_PALAVRA_CHAVE"

    private const val PREFS = "nexa"
    private const val KEY_ENABLED = "palavra_chave_ativada"
    private const val KEY_PAUSE_SCREEN_OFF = "palavra_chave_pausar_tela_apagada"
    private const val KEY_LAST_HEARD = "palavra_chave_ultimo_ouvido"
    private const val KEY_LAST_HEARD_AT = "palavra_chave_ultimo_ouvido_em"
    private const val KEY_LAST_TRIGGER_AT = "palavra_chave_ultimo_disparo_em"
    private const val KEY_DIAGNOSTIC = "palavra_chave_diagnostico"
    private const val KEY_DIAGNOSTIC_AT = "palavra_chave_diagnostico_em"
    private const val KEY_TTS_SPEAKING_UNTIL = "palavra_chave_tts_falando_ate"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Ligado pelo usuário? Padrão: false (escuta contínua é opt-in). */
    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, false)

    /**
     * Pausar a escuta com a tela apagada? Padrão: false — acordar com a
     * tela apagada é o uso principal da palavra-chave; quem se preocupa
     * com bateria liga esta opção e a escuta só funciona com a tela
     * acesa. Vale a partir do próximo ciclo/troca de tela; para aplicar
     * na hora com o serviço rodando, chame [refresh].
     */
    fun pauseWhenScreenOff(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PAUSE_SCREEN_OFF, false)

    fun setPauseWhenScreenOff(context: Context, pause: Boolean) {
        prefs(context).edit().putBoolean(KEY_PAUSE_SCREEN_OFF, pause).apply()
    }

    /** Último texto final reconhecido (truncado), só no aparelho. */
    fun lastHeard(context: Context): String? =
        prefs(context).getString(KEY_LAST_HEARD, null)

    fun lastHeardAt(context: Context): Long =
        prefs(context).getLong(KEY_LAST_HEARD_AT, 0L)

    /** Último estado/erro do serviço, para mostrar nas configurações. */
    fun diagnostic(context: Context): String? =
        prefs(context).getString(KEY_DIAGNOSTIC, null)

    fun diagnosticAt(context: Context): Long =
        prefs(context).getLong(KEY_DIAGNOSTIC_AT, 0L)

    fun lastTriggerAt(context: Context): Long =
        prefs(context).getLong(KEY_LAST_TRIGGER_AT, 0L)

    /** Apaga último ouvido/diagnóstico (privacidade/ajuste fino). */
    fun clearDiagnostic(context: Context) {
        prefs(context).edit()
            .remove(KEY_LAST_HEARD).remove(KEY_LAST_HEARD_AT)
            .remove(KEY_DIAGNOSTIC).remove(KEY_DIAGNOSTIC_AT)
            .apply()
    }

    /** O serviço está vivo agora? (Independe da preferência ligada.) */
    fun isServiceRunning(): Boolean = NexaWakeWordService.isRunning()

    /**
     * Liga/desliga de verdade: grava a preferência e sobe/derruba o
     * serviço. Retorna false se ligou mas o Android recusou iniciar o
     * serviço em primeiro plano agora (motivo no diagnóstico) — a
     * preferência continua ligada e [startIfEnabled] tenta de novo ao
     * abrir o app/boot.
     */
    fun setEnabled(context: Context, enabled: Boolean): Boolean {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        return if (enabled) start(context) else {
            stop(context)
            true
        }
    }

    /** Sobe o serviço (sem mexer na preferência). */
    fun start(context: Context): Boolean {
        val appContext = context.applicationContext
        return try {
            ContextCompat.startForegroundService(
                appContext, Intent(appContext, NexaWakeWordService::class.java)
            )
            true
        } catch (e: Exception) {
            // Android 12+ barra iniciar FGS de segundo plano em vários
            // casos; Android 15 barra FGS microphone a partir do boot.
            recordDiagnostic(
                appContext,
                "não consegui iniciar a escuta (${e.javaClass.simpleName}); " +
                    "abra o Nexa uma vez para ela voltar"
            )
            false
        }
    }

    /** Derruba o serviço (sem mexer na preferência). */
    fun stop(context: Context) {
        val appContext = context.applicationContext
        try {
            appContext.stopService(Intent(appContext, NexaWakeWordService::class.java))
        } catch (_: Exception) {
            // Serviço já parado: nada a fazer.
        }
    }

    /** Para o boot/abertura do app: sobe só se o usuário ligou. */
    fun startIfEnabled(context: Context): Boolean =
        if (isEnabled(context)) start(context) else false

    /**
     * Reavalia pausas (tela apagada, primeiro plano, TTS) com o serviço
     * já rodando — ex.: depois de mudar [setPauseWhenScreenOff]. Se o
     * serviço tiver morrido mas a preferência estiver ligada, revive.
     */
    fun refresh(context: Context): Boolean {
        if (!isEnabled(context)) return false
        val appContext = context.applicationContext
        return try {
            ContextCompat.startForegroundService(
                appContext,
                Intent(appContext, NexaWakeWordService::class.java)
                    .setAction(NexaWakeWordService.ACTION_REFRESH)
            )
            true
        } catch (e: Exception) {
            recordDiagnostic(
                appContext,
                "não consegui atualizar a escuta (${e.javaClass.simpleName})"
            )
            false
        }
    }

    // ---------------------------------------------------- guarda do TTS
    // NexaSpeechOutput não expõe estado de fala (só speak/stop), então a
    // guarda é um carimbo de tempo nas prefs: o integrador chama
    // markTtsSpeaking ao falar, e a escuta pausa/ignora detecção até lá,
    // para o Nexa não acordar com a própria voz. Se um dia
    // NexaSpeechOutput ganhar um isSpeaking real, trocar a leitura aqui.

    /** Marca "TTS falando pelos próximos [durationMs]" (estimativa). */
    fun markTtsSpeaking(context: Context, durationMs: Long) {
        prefs(context).edit()
            .putLong(KEY_TTS_SPEAKING_UNTIL, System.currentTimeMillis() + durationMs)
            .apply()
    }

    fun clearTtsSpeaking(context: Context) {
        prefs(context).edit().remove(KEY_TTS_SPEAKING_UNTIL).apply()
    }

    fun isTtsSpeaking(context: Context): Boolean =
        prefs(context).getLong(KEY_TTS_SPEAKING_UNTIL, 0L) > System.currentTimeMillis()

    internal fun ttsSpeakingRemainingMs(context: Context): Long =
        (prefs(context).getLong(KEY_TTS_SPEAKING_UNTIL, 0L) -
            System.currentTimeMillis()).coerceAtLeast(0L)

    // ------------------------------------------------------- diagnóstico

    internal fun recordHeard(context: Context, text: String) {
        prefs(context).edit()
            .putString(KEY_LAST_HEARD, text.take(120))
            .putLong(KEY_LAST_HEARD_AT, System.currentTimeMillis())
            .apply()
    }

    internal fun recordTrigger(context: Context) {
        prefs(context).edit()
            .putLong(KEY_LAST_TRIGGER_AT, System.currentTimeMillis())
            .apply()
    }

    /** Só grava quando muda: o loop de escuta não pode martelar prefs. */
    internal fun recordDiagnostic(context: Context, message: String) {
        val p = prefs(context)
        if (p.getString(KEY_DIAGNOSTIC, null) == message) return
        p.edit()
            .putString(KEY_DIAGNOSTIC, message)
            .putLong(KEY_DIAGNOSTIC_AT, System.currentTimeMillis())
            .apply()
    }

    internal fun setEnabledPrefOnly(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }
}

// =======================================================================
// Serviço em primeiro plano com o loop de escuta
// =======================================================================

/**
 * Serviço em primeiro plano (notificação discreta, tipo microphone no
 * Android 14+) que mantém o loop do [SpeechRecognizer] e acorda a faixa
 * inferior ao ouvir a palavra-chave. Não exportado no manifest.
 */
class NexaWakeWordService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var destroyed = false
    private var intentionalCancel = false
    private var screenOff = false
    private var screenReceiver: BroadcastReceiver? = null

    /** Não ouvir até este instante (pós-disparo: a faixa usa o mic). */
    private var pausedUntilMs = 0L
    private var lastTriggerAtMs = 0L
    private var errorStreak = 0
    private var pendingPartialCommand: String? = null
    private var lastNotificationText: String? = null

    private val ensureRunnable = Runnable { ensureListening() }
    private val partialTriggerRunnable = Runnable {
        val command = pendingPartialCommand
        pendingPartialCommand = null
        if (command != null) trigger(command)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instanceRunning = true
        // startForeground já no onCreate: quem chamou
        // startForegroundService exige a notificação em poucos segundos,
        // mesmo se logo abaixo decidirmos parar (preferência desligada).
        startForegroundWithNotification(STATUS_STARTING)
        screenOff = !(getSystemService(PowerManager::class.java)?.isInteractive ?: true)
        registerScreenReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // Ação "Desligar" da notificação: desliga de vez (preferência
            // inclusive), não é só pausar.
            NexaWakeWordStore.setEnabledPrefOnly(this, false)
            NexaWakeWordStore.recordDiagnostic(this, "desligado pela notificação")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!NexaWakeWordStore.isEnabled(this)) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundWithNotification(lastNotificationText ?: STATUS_LISTENING)
        if (intent?.action == ACTION_REFRESH) applyPauseState()
        ensureListening()
        return START_STICKY
    }

    override fun onDestroy() {
        destroyed = true
        instanceRunning = false
        handler.removeCallbacksAndMessages(null)
        screenReceiver?.let {
            try {
                unregisterReceiver(it)
            } catch (_: Exception) {
            }
        }
        screenReceiver = null
        try {
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (_: Exception) {
        }
        recognizer = null
        listening = false
        super.onDestroy()
    }

    // ------------------------------------------------------------ loop

    /**
     * Decide se pode ouvir agora e, se não pode, agenda a reavaliação.
     * Todas as pausas passam por aqui: tela apagada (se configurado),
     * pós-disparo, Nexa em primeiro plano (a faixa/tela usa o microfone)
     * e TTS falando (não acordar com a própria voz).
     */
    private fun ensureListening() {
        if (destroyed) return
        if (!NexaWakeWordStore.isEnabled(this)) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        if (screenOff && NexaWakeWordStore.pauseWhenScreenOff(this)) {
            cancelRecognizer()
            updateStatus("pausado (tela apagada)")
            return // ACTION_SCREEN_ON chama ensureListening de novo.
        }
        val now = System.currentTimeMillis()
        if (now < pausedUntilMs) {
            scheduleEnsure(pausedUntilMs - now)
            return
        }
        if (isAppForeground()) {
            cancelRecognizer()
            updateStatus("pausado (Nexa em primeiro plano)")
            scheduleEnsure(FOREGROUND_POLL_MS)
            return
        }
        val ttsRemaining = NexaWakeWordStore.ttsSpeakingRemainingMs(this)
        if (ttsRemaining > 0) {
            cancelRecognizer()
            updateStatus("pausado (Nexa falando)")
            scheduleEnsure(minOf(ttsRemaining + 300L, TTS_POLL_MS))
            return
        }
        if (listening) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            NexaWakeWordStore.recordDiagnostic(
                this, "sem permissão do microfone; libere nas configurações do app"
            )
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        val speech = recognizer ?: createRecognizer()
        if (speech == null) {
            NexaWakeWordStore.recordDiagnostic(
                this, "este aparelho não tem reconhecimento de voz disponível"
            )
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        try {
            speech.startListening(recognizerIntent())
            listening = true
            updateStatus(STATUS_LISTENING)
        } catch (e: Exception) {
            listening = false
            NexaWakeWordStore.recordDiagnostic(
                this, "não consegui iniciar o microfone (${e.javaClass.simpleName})"
            )
            scheduleEnsure(backoffMs())
        }
    }

    private fun createRecognizer(): SpeechRecognizer? {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return null
        return try {
            SpeechRecognizer.createSpeechRecognizer(applicationContext).apply {
                setRecognitionListener(listener)
            }.also { recognizer = it }
        } catch (_: Exception) {
            null
        }
    }

    private fun recognizerIntent(): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "pt-BR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            // Um fôlego a mais de silêncio para caber "nexa, <comando>"
            // numa frase só (muitos reconhecedores ignoram estes extras).
            putExtra(
                RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,
                1_500L
            )
            putExtra(
                RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                900L
            )
            // EXTRA_PREFER_OFFLINE de propósito NÃO definido: não forçar
            // nem nuvem nem offline; vale o padrão do aparelho.
        }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            listening = true
            updateStatus(STATUS_LISTENING)
        }

        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        override fun onPartialResults(partialResults: Bundle?) {
            val candidates = candidatesOf(partialResults)
            val command = NexaWakeWordMatcher.matchAny(candidates)
            if (command == null) {
                // Parcial regrediu/não é a palavra: cancela disparo pendente.
                pendingPartialCommand = null
                handler.removeCallbacks(partialTriggerRunnable)
                return
            }
            // Não dispara no primeiro parcial: "nexa" pode virar
            // "nexa liga a tv" no parcial seguinte. Espera a frase
            // assentar; resultado final dispara na hora (onResults).
            pendingPartialCommand = command
            handler.removeCallbacks(partialTriggerRunnable)
            handler.postDelayed(partialTriggerRunnable, PARTIAL_SETTLE_MS)
        }

        override fun onResults(results: Bundle?) {
            listening = false
            errorStreak = 0
            handler.removeCallbacks(partialTriggerRunnable)
            pendingPartialCommand = null
            val candidates = candidatesOf(results)
            candidates.firstOrNull()?.let { NexaWakeWordStore.recordHeard(this@NexaWakeWordService, it) }
            val command = NexaWakeWordMatcher.matchAny(candidates)
            if (command != null) {
                trigger(command)
            } else {
                scheduleEnsure(RESTART_AFTER_RESULT_MS)
            }
        }

        override fun onError(error: Int) {
            listening = false
            handler.removeCallbacks(partialTriggerRunnable)
            pendingPartialCommand = null
            if (intentionalCancel) {
                intentionalCancel = false
                scheduleEnsure(RESTART_AFTER_RESULT_MS)
                return
            }
            when (error) {
                // Silêncio/sem correspondência é o ciclo normal da escuta
                // contínua, não é falha: reinicia rápido, sem backoff.
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                    errorStreak = 0
                    scheduleEnsure(RESTART_AFTER_SILENCE_MS)
                }
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                    scheduleEnsure(BUSY_RETRY_MS)
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    NexaWakeWordStore.recordDiagnostic(
                        this@NexaWakeWordService,
                        "sem permissão do microfone; libere nas configurações do app"
                    )
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
                    NexaWakeWordStore.recordDiagnostic(
                        this@NexaWakeWordService,
                        "português (Brasil) não disponível no reconhecimento de voz do aparelho"
                    )
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> {
                    NexaWakeWordStore.recordDiagnostic(
                        this@NexaWakeWordService,
                        "reconhecimento de voz limitado pelo sistema; tentando de novo em instantes"
                    )
                    scheduleEnsure(TOO_MANY_REQUESTS_RETRY_MS)
                }
                // Rede, servidor, áudio, cliente e demais: backoff
                // exponencial com teto, sem martelar o serviço de voz.
                else -> {
                    NexaWakeWordStore.recordDiagnostic(
                        this@NexaWakeWordService,
                        "erro de reconhecimento ($error); tentando de novo"
                    )
                    scheduleEnsure(backoffMs())
                }
            }
        }
    }

    private fun candidatesOf(bundle: Bundle?): List<String> =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()

    private fun backoffMs(): Long {
        errorStreak = minOf(errorStreak + 1, 5)
        return minOf(MAX_BACKOFF_MS, BASE_BACKOFF_MS shl (errorStreak - 1))
    }

    private fun scheduleEnsure(delayMs: Long) {
        if (destroyed) return
        handler.removeCallbacks(ensureRunnable)
        handler.postDelayed(ensureRunnable, delayMs.coerceAtLeast(0L))
    }

    private fun cancelRecognizer() {
        if (!listening) return
        intentionalCancel = true
        listening = false
        try {
            recognizer?.cancel()
        } catch (_: Exception) {
        }
    }

    /** Aplica na hora uma pausa que tenha passado a valer (refresh/tela). */
    private fun applyPauseState() {
        if (screenOff && NexaWakeWordStore.pauseWhenScreenOff(this)) {
            cancelRecognizer()
            updateStatus("pausado (tela apagada)")
        }
    }

    private fun isAppForeground(): Boolean =
        getSharedPreferences(NexaAccessibilityService.PREFS_NAME, MODE_PRIVATE)
            .getBoolean(NexaAccessibilityService.KEY_MAIN_FOREGROUND, false)

    // ---------------------------------------------------------- disparo

    /**
     * Acorda a faixa inferior. [command] vazio = só a palavra-chave
     * (faixa abre ouvindo); preenchido = comando já ouvido (faixa
     * executa sem ouvir, via [NexaWakeWordStore.EXTRA_WAKE_COMMAND]).
     */
    private fun trigger(command: String) {
        val now = System.currentTimeMillis()
        if (now - lastTriggerAtMs < TRIGGER_COOLDOWN_MS) {
            scheduleEnsure(RESTART_AFTER_RESULT_MS)
            return
        }
        if (NexaWakeWordStore.isTtsSpeaking(this) || isAppForeground()) {
            // Própria voz ou Nexa já aberto: não acordar por cima.
            scheduleEnsure(RESTART_AFTER_RESULT_MS)
            return
        }
        lastTriggerAtMs = now
        NexaWakeWordStore.recordTrigger(this)
        NexaWakeWordStore.recordDiagnostic(
            this,
            if (command.isEmpty()) "acordei com a palavra-chave"
            else "acordei com comando: $command"
        )
        // Solta o microfone para a faixa ouvir/executar e responder sem
        // disputar o reconhecedor nem ouvir a própria resposta.
        cancelRecognizer()
        pausedUntilMs = now + PAUSE_AFTER_TRIGGER_MS
        scheduleEnsure(PAUSE_AFTER_TRIGGER_MS)
        updateStatus("acordei; faixa inferior aberta")

        val stripIntent = Intent(this, NexaStripActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION
            )
            if (command.isEmpty()) {
                putExtra(MainActivity.EXTRA_LISTEN, true)
            } else {
                putExtra(NexaWakeWordStore.EXTRA_WAKE_COMMAND, command)
            }
        }
        try {
            startActivity(stripIntent)
        } catch (_: Exception) {
            // Abertura de segundo plano barrada: a conferência abaixo
            // posta a notificação de tela cheia/tocável de reserva.
        }
        // Como no segurar-volume: se a faixa não vier para a frente em
        // ~1,2 s, a abertura direta foi barrada e entra a notificação
        // full-screen (mesmo caminho das rotinas agendadas).
        handler.postDelayed({ verifyForegroundOrNotify(stripIntent, now) }, VERIFY_FOREGROUND_MS)
    }

    private fun verifyForegroundOrNotify(stripIntent: Intent, triggerAtMs: Long) {
        if (destroyed) return
        val prefs = getSharedPreferences(NexaAccessibilityService.PREFS_NAME, MODE_PRIVATE)
        val resumedAt = prefs.getLong(NexaAccessibilityService.KEY_MAIN_RESUMED_AT, 0L)
        if (isAppForeground() || resumedAt >= triggerAtMs) return
        postWakeNotification(stripIntent)
    }

    private fun postWakeNotification(stripIntent: Intent) {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager == null) {
            NexaWakeWordStore.recordDiagnostic(
                this, "acordei, mas sem serviço de notificações para abrir a faixa"
            )
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            NexaWakeWordStore.recordDiagnostic(
                this,
                "acordei, mas a abertura foi barrada e falta permissão de notificação"
            )
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    WAKE_CHANNEL_ID,
                    "Acordar o Nexa pela palavra-chave",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Abre a faixa inferior ao ouvir a palavra-chave"
                }
            )
        }
        val pending = PendingIntent.getActivity(
            this,
            WAKE_NOTIFICATION_ID,
            stripIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, WAKE_CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notification = builder
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Nexa")
            .setContentText("Ouvi a palavra-chave; toque para falar")
            .setCategory(Notification.CATEGORY_CALL)
            .setPriority(Notification.PRIORITY_HIGH)
            .setContentIntent(pending)
            .setFullScreenIntent(pending, true)
            .setAutoCancel(true)
            .apply {
                // Comando velho não pode executar minutos depois.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    setTimeoutAfter(WAKE_NOTIFICATION_TIMEOUT_MS)
                }
            }
            .build()
        try {
            manager.notify(WAKE_NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            NexaWakeWordStore.recordDiagnostic(
                this, "acordei, mas o sistema recusou a notificação de reserva"
            )
        }
    }

    // ------------------------------------------------- tela ligada/apagada

    private fun registerScreenReceiver() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        screenOff = true
                        applyPauseState()
                    }
                    Intent.ACTION_SCREEN_ON -> {
                        screenOff = false
                        ensureListening()
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(receiver, filter, RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(receiver, filter)
            }
            screenReceiver = receiver
        } catch (_: Exception) {
            // Sem receptor de tela, a pausa por tela apagada não funciona,
            // mas a escuta continua; o próximo ciclo relê a preferência.
            screenReceiver = null
        }
    }

    // ------------------------------------------------------- notificação

    private fun updateStatus(status: String) {
        NexaWakeWordStore.recordDiagnostic(this, status)
        if (lastNotificationText == status) return
        lastNotificationText = status
        val manager = getSystemService(NotificationManager::class.java) ?: return
        try {
            manager.notify(NOTIFICATION_ID, buildNotification(status))
        } catch (_: Exception) {
            // Notificação é informativa; o serviço segue mesmo sem ela
            // ser atualizada (a do startForeground já está posta).
        }
    }

    private fun startForegroundWithNotification(status: String) {
        lastNotificationText = status
        val notification = buildNotification(status)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            // Sem foreground o Android mata o serviço em segundos; melhor
            // parar com diagnóstico do que fingir que está ouvindo.
            NexaWakeWordStore.recordDiagnostic(
                this,
                "não consegui ficar em primeiro plano (${e.javaClass.simpleName}); escuta parada"
            )
            stopSelf()
        }
    }

    private fun buildNotification(status: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager != null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Palavra-chave do Nexa",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Escuta contínua da palavra-chave \"Nexa\""
                    setShowBadge(false)
                }
            )
        }
        val openApp = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopService = PendingIntent.getService(
            this,
            NOTIFICATION_ID + 1,
            Intent(this, NexaWakeWordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Nexa ouvindo a palavra-chave")
            .setContentText(status)
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(Notification.PRIORITY_LOW)
            .setCategory(Notification.CATEGORY_SERVICE)
            .addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    "Desligar",
                    stopService
                ).build()
            )
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                }
            }
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.nexus.nexa.ACAO_PALAVRA_CHAVE_PARAR"
        const val ACTION_REFRESH = "com.nexus.nexa.ACAO_PALAVRA_CHAVE_ATUALIZAR"

        private const val CHANNEL_ID = "nexa_palavra_chave"
        private const val WAKE_CHANNEL_ID = "nexa_palavra_chave_acordar"
        private const val NOTIFICATION_ID = 4210
        private const val WAKE_NOTIFICATION_ID = 4211

        private const val STATUS_STARTING = "iniciando a escuta…"
        private const val STATUS_LISTENING = "ouvindo \"Nexa\""

        private const val RESTART_AFTER_RESULT_MS = 350L
        private const val RESTART_AFTER_SILENCE_MS = 400L
        private const val BUSY_RETRY_MS = 1_500L
        private const val TOO_MANY_REQUESTS_RETRY_MS = 30_000L
        private const val BASE_BACKOFF_MS = 2_000L
        private const val MAX_BACKOFF_MS = 30_000L
        private const val PARTIAL_SETTLE_MS = 900L
        private const val TRIGGER_COOLDOWN_MS = 4_000L
        private const val PAUSE_AFTER_TRIGGER_MS = 9_000L
        private const val FOREGROUND_POLL_MS = 1_500L
        private const val TTS_POLL_MS = 2_000L
        private const val VERIFY_FOREGROUND_MS = 1_200L
        private const val WAKE_NOTIFICATION_TIMEOUT_MS = 20_000L

        @Volatile
        private var instanceRunning = false

        fun isRunning(): Boolean = instanceRunning
    }
}

// =======================================================================
// Boot (opcional: o integrador pode ligar no boot que já existe)
// =======================================================================

/**
 * Sobe a escuta ao reiniciar/atualizar o app, se o usuário ligou.
 * Alternativa: chamar [NexaWakeWordStore.startIfEnabled] dentro do
 * [NexaRoutineBootReceiver] existente e não declarar este receptor.
 * Atenção ao Android 15+: FGS microphone a partir do boot pode ser
 * recusado; nesse caso o diagnóstico pede para abrir o Nexa uma vez.
 */
class NexaWakeWordBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED ->
                NexaWakeWordStore.startIfEnabled(context)
        }
    }
}
