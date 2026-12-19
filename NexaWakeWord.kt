package com.nexus.nexa

import android.Manifest
import android.annotation.SuppressLint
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
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig

/**
 * Palavra-chave "Nexa" (wake word) — detector LOCAL/OFFLINE com
 * sherpa-onnx (KeywordSpotter, modelo zipformer int8 em assets/kws/),
 * escuta OPCIONAL e desligada por padrão.
 *
 * Como funciona: uma thread própria lê o microfone (AudioRecord 16 kHz)
 * e alimenta o KeywordSpotter no aparelho. Nada sai do celular nesta
 * etapa, não há loop do reconhecedor de voz do Android, não apita a
 * cada reinício e o gasto é bem menor que o da implementação anterior
 * (que reiniciava o SpeechRecognizer sem parar). Ainda assim microfone
 * + CPU contínuos gastam bateria — é um modelo pequeno (3,3M) rodando
 * numa thread, não um DSP dedicado como o de Alexa/Google Assistente.
 *
 * LIMITAÇÕES HONESTAS:
 * - O modelo é de fonemas/tokens BPE de INGLÊS (gigaspeech). As formas
 *   cadastradas são "Nexa", "hey Nexa" e "ok Nexa" (ver keywords.txt
 *   gerado no CI); "ei Nexa" em português soa parecido com "hey Nexa" e
 *   tende a ser pego por essa forma, mas sotaque/pronúncia podem fazer
 *   falhar — e falso positivo é possível (TV, conversa). Por isso há
 *   ajuste de sensibilidade (ver [NexaWakeWordConfig]) e cooldown.
 * - O detector só reconhece a PALAVRA, não o comando. Ao detectar, a
 *   faixa inferior abre já ouvindo ([MainActivity.EXTRA_LISTEN]) e é
 *   ela (reconhecedor pt-BR do Android) quem ouve o resto: em
 *   "Nexa, liga a TV" numa frase só, ele acorda na palavra e a faixa
 *   ouve "liga a TV" — se a pessoa falar rápido demais, o começo do
 *   comando pode se perder; falar "Nexa" e em seguida o comando
 *   funciona melhor.
 * - APK bem maior: biblioteca nativa do sherpa-onnx/onnxruntime
 *   (só arm64-v8a + armeabi-v7a) + modelo (~5 MB). Os binários NÃO
 *   ficam no repositório: o workflow baixa e injeta no build.
 * - Este detector local é o ÚNICO caminho de ativação por palavra:
 *   não há loop do reconhecedor do Android nem segundo interruptor.
 *   O reconhecedor pt-BR só ouve o COMANDO depois que a faixa abre.
 * - Abrir a faixa a partir de segundo plano é barrado por Android/
 *   fabricante (realme/ColorOS inclusive): a abertura é em camadas
 *   privilegiadas com conferência entre elas — acessibilidade ligada,
 *   sobreposição concedida, full-screen intent — e a notificação
 *   tocável é só último recurso silencioso, nunca o esperado. Ver
 *   [NexaWakeOpenPolicy] e a lista de concessões na aba Acessibilidade.
 * - Com a tela apagada o fabricante pode limitar o serviço
 *   (economia de bateria). A opção "pausar com a tela apagada" existe
 *   para quem prefere economizar.
 * - No Android 15+, receptor de BOOT_COMPLETED não pode iniciar serviço
 *   em primeiro plano do tipo microphone: depois de reiniciar o aparelho
 *   pode ser preciso abrir o Nexa uma vez para a escuta voltar (o erro
 *   fica no diagnóstico, ver [NexaWakeWordStore.diagnostic]).
 */

// =======================================================================
// Configuração pura do detector (testável sem Android)
// =======================================================================

/**
 * Caminhos dos arquivos do modelo em assets, palavras-chave e os níveis
 * de sensibilidade. O keywords.txt de verdade é escrito pelo workflow
 * de build a partir destas mesmas linhas ([KEYWORD_LINES]); se mudar
 * aqui, mude lá também (e vice-versa).
 */
object NexaWakeWordConfig {

    const val ASSETS_DIR = "kws"
    const val ENCODER = "$ASSETS_DIR/encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx"
    const val DECODER = "$ASSETS_DIR/decoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx"
    const val JOINER = "$ASSETS_DIR/joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx"
    const val TOKENS = "$ASSETS_DIR/tokens.txt"
    const val KEYWORDS_FILE = "$ASSETS_DIR/keywords.txt"

    /**
     * Uma palavra por linha, tokens BPE do modelo separados por espaço
     * e rótulo após '@' (é o rótulo que o detector devolve e que vai
     * para o diagnóstico). Tokens conferidos no tokens.txt do modelo:
     * "▁NE"=304, "X"=193, "A"=25, "▁HE"=49, "Y"=17, "▁O"=132, "K"=54.
     * "Ei Nexa" (pt) soa parecido com "hey Nexa": é essa linha que
     * tende a pegar a saudação em português.
     */
    // Variantes fonéticas do pt-BR ("nék-sa", "né-cha"): o workflow
    // VALIDA cada token contra o tokens.txt do modelo no build e só
    // escreve no keywords.txt as linhas cujos tokens existem — token
    // inventado derrubaria o detector inteiro, então variante sem
    // token no vocabulário é descartada no CI, nunca no aparelho.
    val KEYWORD_LINES = listOf(
        "▁NE X A @NEXA",
        "▁N E X A @NEXA_LETRAS",
        "▁NE K S A @NEKSA",
        "▁N E K S A @NEKSA_LETRAS",
        "▁NE X SA @NEXSA",
        "▁NA X A @NAXA",
        "▁HE Y ▁NE X A @HEY_NEXA",
        "▁HE Y ▁NE K S A @HEY_NEKSA",
        "▁O K ▁NE X A @OK_NEXA",
        "▁O K ▁NE K S A @OK_NEKSA",
        "▁E I ▁NE X A @EI_NEXA",
        "▁E I ▁NE K S A @EI_NEKSA"
    )

    // Score alto + threshold baixo: o padrão anterior (1.5 / 0.25) não
    // acordava com pronúncia pt-BR no aparelho do Fernando.
    const val KEYWORDS_SCORE = 2.5f
    const val MAX_ACTIVE_PATHS = 8
    const val NUM_TRAILING_BLANKS = 2

    // Sensibilidade: 0 = baixa (menos falso positivo, pode não acordar),
    // 1 = normal (padrão), 2 = alta (acorda mais fácil, mais falso
    // positivo). Mapeia para keywordsThreshold do sherpa-onnx: MENOR
    // threshold = MAIS sensível.
    const val SENSITIVITY_LOW = 0
    const val SENSITIVITY_NORMAL = 1
    const val SENSITIVITY_HIGH = 2
    const val DEFAULT_SENSITIVITY = SENSITIVITY_NORMAL

    val SENSITIVITY_LABELS = listOf("Baixa", "Normal", "Alta")

    fun normalizeSensitivity(level: Int): Int =
        level.coerceIn(SENSITIVITY_LOW, SENSITIVITY_HIGH)

    fun thresholdFor(level: Int): Float = when (normalizeSensitivity(level)) {
        SENSITIVITY_LOW -> 0.20f
        SENSITIVITY_HIGH -> 0.04f
        else -> 0.10f
    }

    fun sensitivityLabel(level: Int): String =
        SENSITIVITY_LABELS[normalizeSensitivity(level)]
}

// =======================================================================
// Abertura da faixa em camadas (lógica pura, testável sem Android)
// =======================================================================

/** Concessões que destravam abrir a faixa sem toque, fotografadas agora. */
data class NexaWakeOpenGrants(
    /** Serviço de acessibilidade do Nexa conectado (ligado pelo sistema). */
    val accessibilityRunning: Boolean,
    /** "Aparecer sobre outros apps" concedido (SYSTEM_ALERT_WINDOW). */
    val overlayGranted: Boolean,
    /** Notificação de tela cheia permitida (Android 14+ exige concessão). */
    val fullScreenIntentAllowed: Boolean,
    /** Permissão de postar notificação (Android 13+). */
    val notificationsGranted: Boolean,
    /** Bateria sem restrição (não abre a faixa; evita matar a escuta). */
    val batteryUnrestricted: Boolean
) {
    /**
     * Caminho principal para abrir JÁ OUVINDO sem tocar em nada:
     * acessibilidade (serviço ligado pelo sistema tem isenção de
     * abertura em segundo plano) OU sobreposição concedida (isenção
     * explícita do Android). Full-screen intent sozinho degrada para
     * aviso tocável com a tela desbloqueada — por isso não conta aqui.
     */
    val hasPrimaryOpenPath: Boolean
        get() = accessibilityRunning || overlayGranted
}

/** Uma tentativa de abertura, na ordem em que deve ser tentada. */
enum class NexaWakeOpenAttempt {
    /** Serviço de acessibilidade abre o trampolim/faixa. */
    ACCESSIBILITY,

    /** Sobreposição concedida: abertura direta tem isenção do Android. */
    OVERLAY_DIRECT,

    /** Notificação full-screen (abre sozinha com tela bloqueada/apagada). */
    FULL_SCREEN_INTENT,

    /** Trampolim direto sem isenção (alguns aparelhos deixam passar). */
    DIRECT_TRAMPOLINE,

    /** Último recurso silencioso: aviso tocável. Nunca o esperado. */
    TAP_NOTIFICATION
}

/**
 * Ordem das tentativas de abertura ao ouvir a palavra-chave. Cada
 * tentativa é conferida (faixa veio para a frente?) antes da próxima,
 * para não abrir duas vezes nem postar aviso à toa. A notificação
 * tocável só entra no fim, e só se houver permissão de notificação.
 */
object NexaWakeOpenPolicy {

    fun plan(grants: NexaWakeOpenGrants): List<NexaWakeOpenAttempt> {
        val attempts = mutableListOf<NexaWakeOpenAttempt>()
        if (grants.accessibilityRunning) attempts += NexaWakeOpenAttempt.ACCESSIBILITY
        if (grants.overlayGranted) attempts += NexaWakeOpenAttempt.OVERLAY_DIRECT
        if (grants.notificationsGranted && grants.fullScreenIntentAllowed) {
            attempts += NexaWakeOpenAttempt.FULL_SCREEN_INTENT
        }
        // Sem caminho privilegiado, ainda vale tentar o trampolim direto
        // antes de desistir para o aviso: há aparelho que deixa passar.
        if (!grants.hasPrimaryOpenPath) attempts += NexaWakeOpenAttempt.DIRECT_TRAMPOLINE
        if (grants.notificationsGranted) attempts += NexaWakeOpenAttempt.TAP_NOTIFICATION
        return attempts
    }

    /** Nome curto do caminho, para diagnóstico e tela de concessões. */
    fun label(attempt: NexaWakeOpenAttempt): String = when (attempt) {
        NexaWakeOpenAttempt.ACCESSIBILITY -> "acessibilidade"
        NexaWakeOpenAttempt.OVERLAY_DIRECT -> "sobreposição (aparecer sobre outros apps)"
        NexaWakeOpenAttempt.FULL_SCREEN_INTENT -> "notificação de tela cheia"
        NexaWakeOpenAttempt.DIRECT_TRAMPOLINE -> "abertura direta"
        NexaWakeOpenAttempt.TAP_NOTIFICATION -> "notificação tocável (último recurso)"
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
     * palavra-chave. Mantido por compatibilidade com quem já consome
     * (MainActivity.handleWakeCommandExtra), mas o detector local só
     * reconhece a palavra e NÃO envia mais este extra: ele abre a faixa
     * com [MainActivity.EXTRA_LISTEN] e a faixa ouve o comando.
     */
    const val EXTRA_WAKE_COMMAND = "com.nexus.nexa.EXTRA_COMANDO_PALAVRA_CHAVE"

    private const val PREFS = "nexa"
    private const val KEY_ENABLED = "palavra_chave_ativada"
    private const val KEY_PAUSE_SCREEN_OFF = "palavra_chave_pausar_tela_apagada"
    private const val KEY_SENSITIVITY = "palavra_chave_sensibilidade"
    private const val KEY_LAST_HEARD = "palavra_chave_ultimo_ouvido"
    private const val KEY_LAST_HEARD_AT = "palavra_chave_ultimo_ouvido_em"
    private const val KEY_LAST_TRIGGER_AT = "palavra_chave_ultimo_disparo_em"
    private const val KEY_DIAGNOSTIC = "palavra_chave_diagnostico"
    private const val KEY_DIAGNOSTIC_AT = "palavra_chave_diagnostico_em"
    private const val KEY_TTS_SPEAKING_UNTIL = "palavra_chave_tts_falando_ate"
    private const val KEY_MIC_LEVEL = "palavra_chave_nivel_mic"
    private const val KEY_MIC_AT = "palavra_chave_nivel_mic_em"
    private const val KEY_LAST_SOUND_AT = "palavra_chave_ultimo_som_em"
    private const val KEY_TEST_UNTIL = "palavra_chave_teste_ate"
    private const val KEY_TEST_RESULT = "palavra_chave_teste_resultado"
    private const val KEY_EVENT_LOG = "palavra_chave_registro"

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

    /**
     * Sensibilidade do detector: 0 baixa, 1 normal (padrão), 2 alta
     * (ver [NexaWakeWordConfig.thresholdFor]). Para aplicar na hora com
     * o serviço rodando, chame [refresh] — o serviço recria o
     * KeywordSpotter com o novo threshold.
     */
    fun sensitivity(context: Context): Int =
        NexaWakeWordConfig.normalizeSensitivity(
            prefs(context).getInt(
                KEY_SENSITIVITY, NexaWakeWordConfig.DEFAULT_SENSITIVITY
            )
        )

    fun setSensitivity(context: Context, level: Int) {
        prefs(context).edit()
            .putInt(KEY_SENSITIVITY, NexaWakeWordConfig.normalizeSensitivity(level))
            .apply()
    }

    /** keywordsThreshold correspondente à sensibilidade atual. */
    fun sensitivityThreshold(context: Context): Float =
        NexaWakeWordConfig.thresholdFor(sensitivity(context))

    /**
     * Rótulo da última detecção ("NEXA", "HEY_NEXA" ou "OK_NEXA"),
     * só no aparelho. [lastHeard] é o mesmo valor (nome antigo).
     */
    fun lastDetectionLabel(context: Context): String? =
        prefs(context).getString(KEY_LAST_HEARD, null)

    fun lastDetectionAt(context: Context): Long =
        prefs(context).getLong(KEY_LAST_HEARD_AT, 0L)

    /** Último rótulo detectado (nome antigo, mantido por compatibilidade). */
    fun lastHeard(context: Context): String? = lastDetectionLabel(context)

    fun lastHeardAt(context: Context): Long = lastDetectionAt(context)

    /** Último estado/erro do serviço, para mostrar nas configurações. */
    fun diagnostic(context: Context): String? =
        prefs(context).getString(KEY_DIAGNOSTIC, null)

    fun diagnosticAt(context: Context): Long =
        prefs(context).getLong(KEY_DIAGNOSTIC_AT, 0L)

    fun lastTriggerAt(context: Context): Long =
        prefs(context).getLong(KEY_LAST_TRIGGER_AT, 0L)

    /** Nível do microfone 0-100 (último pedaço lido) e quando. */
    fun micLevel(context: Context): Int = prefs(context).getInt(KEY_MIC_LEVEL, 0)
    fun micLevelAt(context: Context): Long = prefs(context).getLong(KEY_MIC_AT, 0L)
    /** Última vez que chegou som audível (não silêncio) no microfone. */
    fun lastSoundAt(context: Context): Long =
        prefs(context).getLong(KEY_LAST_SOUND_AT, 0L)

    internal fun recordMicLevel(context: Context, level: Int, audible: Boolean) {
        val now = System.currentTimeMillis()
        val e = prefs(context).edit().putInt(KEY_MIC_LEVEL, level).putLong(KEY_MIC_AT, now)
        if (audible) e.putLong(KEY_LAST_SOUND_AT, now)
        e.apply()
    }

    /** Modo teste: escuta por 10 s mesmo com o app aberto, sem abrir faixa. */
    fun testUntil(context: Context): Long = prefs(context).getLong(KEY_TEST_UNTIL, 0L)
    fun isTesting(context: Context): Boolean = testUntil(context) > System.currentTimeMillis()
    fun testResult(context: Context): String? = prefs(context).getString(KEY_TEST_RESULT, null)

    fun startTest(context: Context): Boolean {
        prefs(context).edit()
            .putLong(KEY_TEST_UNTIL, System.currentTimeMillis() + 10_000L)
            .putString(KEY_TEST_RESULT, "ouvindo… fale “Nexa”")
            .apply()
        val appContext = context.applicationContext
        return try {
            ContextCompat.startForegroundService(
                appContext,
                Intent(appContext, NexaWakeWordService::class.java)
                    .setAction(NexaWakeWordService.ACTION_TEST)
            )
            true
        } catch (e: Exception) {
            recordDiagnostic(appContext, "não consegui iniciar o teste (${e.javaClass.simpleName})")
            false
        }
    }

    internal fun recordTestResult(context: Context, text: String) {
        prefs(context).edit().putString(KEY_TEST_RESULT, text).apply()
    }

    /** Registro persistente das últimas detecções/erros (máx. 8 linhas). */
    fun eventLog(context: Context): List<String> =
        prefs(context).getString(KEY_EVENT_LOG, null)
            ?.split("\n")?.filter { it.isNotBlank() } ?: emptyList()

    internal fun logEvent(context: Context, text: String) {
        val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
            .format(java.util.Date())
        val lines = (listOf("$time $text") + eventLog(context)).take(8)
        prefs(context).edit().putString(KEY_EVENT_LOG, lines.joinToString("\n")).apply()
    }

    /** Apaga última detecção/diagnóstico (privacidade/ajuste fino). */
    fun clearDiagnostic(context: Context) {
        prefs(context).edit()
            .remove(KEY_LAST_HEARD).remove(KEY_LAST_HEARD_AT)
            .remove(KEY_DIAGNOSTIC).remove(KEY_DIAGNOSTIC_AT)
            .apply()
    }

    /** O serviço está vivo agora? (Independe da preferência ligada.) */
    fun isServiceRunning(): Boolean = NexaWakeWordService.isRunning()

    /**
     * Fotografa as concessões que destravam abrir a faixa já ouvindo
     * sem tocar em notificação (ver [NexaWakeOpenPolicy]). Usado pela
     * lista de concessões da aba Acessibilidade e pelo disparo.
     */
    fun openGrants(context: Context): NexaWakeOpenGrants {
        val manager = context.getSystemService(NotificationManager::class.java)
        val power = context.getSystemService(PowerManager::class.java)
        return NexaWakeOpenGrants(
            accessibilityRunning = NexaAccessibilityService.isRunning(),
            overlayGranted = Settings.canDrawOverlays(context),
            fullScreenIntentAllowed =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    manager?.canUseFullScreenIntent() == true
                } else {
                    // Antes do Android 14, USE_FULL_SCREEN_INTENT no
                    // manifesto já concede; a tela de concessão é nova.
                    true
                },
            notificationsGranted =
                Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(
                        context, Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED,
            batteryUnrestricted =
                power?.isIgnoringBatteryOptimizations(context.packageName) == true
        )
    }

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
     * Reavalia pausas (tela apagada, primeiro plano, TTS) e a
     * sensibilidade com o serviço já rodando — ex.: depois de mudar
     * [setPauseWhenScreenOff] ou [setSensitivity] (a thread de áudio
     * recria o KeywordSpotter se o threshold mudou). Se o serviço tiver
     * morrido mas a preferência estiver ligada, revive.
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

    /** Registra a última detecção (rótulo + horário), só no aparelho. */
    internal fun recordHeard(context: Context, label: String) {
        prefs(context).edit()
            .putString(KEY_LAST_HEARD, label.take(120))
            .putLong(KEY_LAST_HEARD_AT, System.currentTimeMillis())
            .apply()
    }

    internal fun recordTrigger(context: Context) {
        prefs(context).edit()
            .putLong(KEY_LAST_TRIGGER_AT, System.currentTimeMillis())
            .apply()
    }

    /** Só grava quando muda: a thread de áudio não pode martelar prefs. */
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
// Serviço em primeiro plano com a thread de áudio do detector
// =======================================================================

/**
 * Serviço em primeiro plano (notificação discreta, tipo microphone no
 * Android 14+) que mantém a thread de áudio alimentando o
 * [KeywordSpotter] do sherpa-onnx e acorda a faixa inferior ao ouvir a
 * palavra-chave. Não exportado no manifest.
 *
 * A thread de áudio vive enquanto o serviço vive e é a ÚNICA dona do
 * AudioRecord/KeywordSpotter/OnlineStream (cria, usa e libera): nas
 * pausas ela solta o microfone e dorme em ciclos curtos reavaliando as
 * condições, sem recarregar o modelo. Só recria o spotter quando a
 * sensibilidade muda (refresh) e libera tudo ao destruir o serviço.
 */
class NexaWakeWordService : Service() {

    private val handler = Handler(Looper.getMainLooper())

    @Volatile
    private var destroyed = false

    @Volatile
    private var screenOff = false

    /** Não ouvir até este instante (pós-disparo: a faixa usa o mic). */
    @Volatile
    private var pausedUntilMs = 0L

    @Volatile
    private var lastTriggerAtMs = 0L

    private var audioThread: Thread? = null
    private var screenReceiver: BroadcastReceiver? = null
    private var lastNotificationText: String? = null

    // Só a thread de áudio mexe nestes três (exceto parar o AudioRecord
    // no onDestroy para desbloquear a leitura; a liberação é dela).
    @Volatile
    private var audioRecord: AudioRecord? = null
    private var spotter: KeywordSpotter? = null
    private var stream: OnlineStream? = null
    private var spotterThreshold: Float? = null
    private var errorStreak = 0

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
        if (!NexaWakeWordStore.isEnabled(this) && !NexaWakeWordStore.isTesting(this)) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundWithNotification(lastNotificationText ?: STATUS_LISTENING)
        // ACTION_REFRESH não precisa de ação especial aqui: a thread de
        // áudio relê pausas e sensibilidade a cada ciclo (~100-250 ms)
        // e recria o spotter se o threshold mudou.
        ensureAudioThread()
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
        // Desbloqueia um read() parado; quem libera record/stream/spotter
        // é a própria thread de áudio ao sair do loop.
        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }
        audioThread?.interrupt()
        super.onDestroy()
    }

    // ------------------------------------------------------ thread de áudio

    private fun ensureAudioThread() {
        if (destroyed) return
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
        val current = audioThread
        if (current != null && current.isAlive) return
        audioThread = Thread({ audioLoop() }, "nexa-palavra-chave").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Motivo da pausa agora, ou null se pode ouvir. Todas as pausas
     * passam por aqui: tela apagada (se configurado), Nexa em primeiro
     * plano (a faixa/tela usa o microfone) e TTS falando (não acordar
     * com a própria voz). O pós-disparo é tratado à parte para não
     * apagar o status "acordei".
     */
    private fun pauseReason(): String? = when {
        // Teste na tela: ouve mesmo com o app aberto, é o objetivo.
        NexaWakeWordStore.isTesting(this) -> null
        screenOff && NexaWakeWordStore.pauseWhenScreenOff(this) ->
            "pausado (tela apagada)"
        // SEM pausa por primeiro plano: era uma causa de "falo Nexa e
        // nada acontece" — com o Nexa aberto o detector nem ouvia.
        // Falar "Nexa" tem que valer igual a tocar na bolinha, esteja
        // o app aberto ou não. Quem usa o mic (faixa/reconhecedor)
        // disputa por instantes e o pós-disparo pausa 9 s.
        NexaWakeWordStore.ttsSpeakingRemainingMs(this) > 0 ->
            "pausado (Nexa falando)"
        else -> null
    }

    private fun audioLoop() {
        val chunk = ShortArray(CHUNK_SAMPLES)
        try {
            while (!destroyed) {
                if (!NexaWakeWordStore.isEnabled(this) &&
                    !NexaWakeWordStore.isTesting(this)
                ) {
                    handler.post {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                    break
                }
                // Sensibilidade mudou (refresh): recria o spotter com o
                // novo threshold no próximo ciclo de escuta.
                val threshold = NexaWakeWordStore.sensitivityThreshold(this)
                if (spotter != null && spotterThreshold != threshold) {
                    releaseSpotter()
                }
                val reason = pauseReason()
                if (reason != null) {
                    releaseRecord()
                    resetStream()
                    postStatus(reason)
                    sleepQuietly(PAUSE_POLL_MS)
                    continue
                }
                val pausedRemaining = pausedUntilMs - System.currentTimeMillis()
                if (pausedRemaining > 0) {
                    // Pós-disparo: microfone livre para a faixa ouvir.
                    releaseRecord()
                    sleepQuietly(minOf(PAUSE_POLL_MS, pausedRemaining))
                    continue
                }
                if (spotter == null && !createSpotter(threshold)) break
                if (audioRecord == null && !createRecord()) {
                    sleepQuietly(backoffMs())
                    continue
                }
                val record = audioRecord ?: continue
                val read = try {
                    record.read(chunk, 0, chunk.size)
                } catch (_: Exception) {
                    AudioRecord.ERROR
                }
                if (destroyed) break
                if (read <= 0) {
                    if (read == AudioRecord.ERROR_INVALID_OPERATION ||
                        read == AudioRecord.ERROR_BAD_VALUE ||
                        read == AudioRecord.ERROR_DEAD_OBJECT
                    ) {
                        NexaWakeWordStore.recordDiagnostic(
                            this, "erro no microfone ($read); tentando de novo"
                        )
                        releaseRecord()
                        sleepQuietly(backoffMs())
                    }
                    continue
                }
                errorStreak = 0
                reportMicLevel(chunk, read)
                val keyword = feedAndDetect(chunk, read)
                if (!keyword.isNullOrEmpty()) trigger(keyword)
            }
        } finally {
            releaseRecord()
            releaseSpotter()
        }
    }

    /**
     * Cria o KeywordSpotter a partir de assets/kws/. Falha aqui é
     * definitiva (modelo ausente/corrompido no APK): registra o erro,
     * para o serviço e retorna false para a thread encerrar — ficar
     * tentando recarregar modelo quebrado só gastaria bateria.
     */
    private fun createSpotter(threshold: Float): Boolean {
        return try {
            val config = KeywordSpotterConfig(
                featConfig = FeatureConfig(),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = NexaWakeWordConfig.ENCODER,
                        decoder = NexaWakeWordConfig.DECODER,
                        joiner = NexaWakeWordConfig.JOINER
                    ),
                    tokens = NexaWakeWordConfig.TOKENS,
                    modelType = "zipformer2",
                    numThreads = 1
                ),
                maxActivePaths = NexaWakeWordConfig.MAX_ACTIVE_PATHS,
                keywordsFile = NexaWakeWordConfig.KEYWORDS_FILE,
                keywordsScore = NexaWakeWordConfig.KEYWORDS_SCORE,
                keywordsThreshold = threshold,
                numTrailingBlanks = NexaWakeWordConfig.NUM_TRAILING_BLANKS
            )
            // assetManager != null: os caminhos são relativos a assets/.
            val created = KeywordSpotter(assets, config)
            spotter = created
            stream = created.createStream()
            spotterThreshold = threshold
            postStatus(STATUS_LISTENING)
            NexaWakeWordStore.logEvent(this, "detector carregado (limiar $threshold)")
            true
        } catch (e: Exception) {
            NexaWakeWordStore.logEvent(this, "ERRO ao carregar detector: ${e.javaClass.simpleName}")
            NexaWakeWordStore.recordDiagnostic(
                this,
                "não consegui carregar o detector local (${e.javaClass.simpleName}); " +
                    "escuta parada"
            )
            handler.post {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            false
        } catch (e: UnsatisfiedLinkError) {
            // Biblioteca nativa ausente para esta arquitetura do aparelho.
            NexaWakeWordStore.recordDiagnostic(
                this,
                "detector local indisponível neste aparelho " +
                    "(${e.javaClass.simpleName}); escuta parada"
            )
            handler.post {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            false
        }
    }

    /** Abre o microfone (16 kHz mono). Permissão já conferida antes. */
    @SuppressLint("MissingPermission")
    private fun createRecord(): Boolean {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            NexaWakeWordStore.recordDiagnostic(
                this, "sem permissão do microfone; libere nas configurações do app"
            )
            handler.post {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return false
        }
        return try {
            val minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val bufferBytes = maxOf(minBuffer, CHUNK_SAMPLES * 2 * 4)
            val record = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes
            )
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                NexaWakeWordStore.recordDiagnostic(
                    this, "microfone indisponível agora; tentando de novo"
                )
                return false
            }
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                record.release()
                NexaWakeWordStore.recordDiagnostic(
                    this, "não consegui iniciar o microfone; tentando de novo"
                )
                return false
            }
            audioRecord = record
            postStatus(STATUS_LISTENING)
            true
        } catch (e: Exception) {
            NexaWakeWordStore.recordDiagnostic(
                this, "não consegui iniciar o microfone (${e.javaClass.simpleName})"
            )
            false
        }
    }

    @Volatile private var lastLevelReportAt = 0L

    /** Medidor: nível 0-100 + "último som" para a tela de diagnóstico. */
    private fun reportMicLevel(chunk: ShortArray, count: Int) {
        val now = System.currentTimeMillis()
        if (now - lastLevelReportAt < 500L) return
        lastLevelReportAt = now
        var peak = 0
        for (i in 0 until count) {
            val v = kotlin.math.abs(chunk[i].toInt())
            if (v > peak) peak = v
        }
        val level = (peak * 100 / 32768).coerceIn(0, 100)
        NexaWakeWordStore.recordMicLevel(this, level, audible = peak > 900)
    }

    /**
     * Alimenta o detector com o pedaço lido; retorna o rótulo ou null.
     * Ganho automático: microfone baixo (comum no realme com fonte
     * MIC) é amplificado até um nível alvo, sem estourar o pico —
     * sem isso o modelo recebe sussurro e nunca dispara.
     */
    private fun feedAndDetect(chunk: ShortArray, count: Int): String? {
        val spotterNow = spotter ?: return null
        val streamNow = stream ?: return null
        return try {
            var peak = 0f
            var sumSq = 0.0
            for (i in 0 until count) {
                val v = chunk[i] / 32768f
                if (kotlin.math.abs(v) > peak) peak = kotlin.math.abs(v)
                sumSq += (v * v).toDouble()
            }
            val rms = kotlin.math.sqrt(sumSq / count.coerceAtLeast(1)).toFloat()
            val gain = when {
                rms < 0.004f -> 1f // silêncio: não amplificar ruído
                else -> minOf(0.09f / rms, if (peak > 0f) 0.95f / peak else 1f)
                    .coerceIn(1f, 10f)
            }
            val samples = FloatArray(count) { (chunk[it] / 32768f * gain).coerceIn(-1f, 1f) }
            streamNow.acceptWaveform(samples, SAMPLE_RATE_HZ)
            while (spotterNow.isReady(streamNow)) {
                spotterNow.decode(streamNow)
            }
            spotterNow.getResult(streamNow).keyword.takeIf { it.isNotEmpty() }
        } catch (e: Exception) {
            NexaWakeWordStore.recordDiagnostic(
                this, "erro no detector local (${e.javaClass.simpleName}); reiniciando"
            )
            releaseSpotter()
            null
        }
    }

    private fun resetStream() {
        val spotterNow = spotter ?: return
        val streamNow = stream ?: return
        try {
            spotterNow.reset(streamNow)
        } catch (_: Exception) {
        }
    }

    /** Solta o microfone (pausa/disparo/fim): a faixa pode ouvir. */
    private fun releaseRecord() {
        val record = audioRecord ?: return
        audioRecord = null
        try {
            record.stop()
        } catch (_: Exception) {
        }
        try {
            record.release()
        } catch (_: Exception) {
        }
    }

    private fun releaseSpotter() {
        try {
            stream?.release()
        } catch (_: Exception) {
        }
        stream = null
        try {
            spotter?.release()
        } catch (_: Exception) {
        }
        spotter = null
        spotterThreshold = null
    }

    private fun backoffMs(): Long {
        errorStreak = minOf(errorStreak + 1, 5)
        return minOf(MAX_BACKOFF_MS, BASE_BACKOFF_MS shl (errorStreak - 1))
    }

    private fun sleepQuietly(ms: Long) {
        try {
            Thread.sleep(ms.coerceAtLeast(1L))
        } catch (_: InterruptedException) {
            // onDestroy interrompe: o loop confere `destroyed` e sai.
        }
    }

    private fun isAppForeground(): Boolean =
        getSharedPreferences(NexaAccessibilityService.PREFS_NAME, MODE_PRIVATE)
            .getBoolean(NexaAccessibilityService.KEY_MAIN_FOREGROUND, false)

    // ---------------------------------------------------------- disparo

    /**
     * Acorda a faixa inferior já ouvindo. O detector só pegou a palavra
     * ([keyword] é o rótulo, ex.: "HEY_NEXA"); quem ouve o comando é a
     * faixa — "Nexa, liga a TV" numa frase: acorda na palavra e a faixa
     * ouve o resto. Por isso o microfone é solto ANTES de abrir a faixa
     * e a escuta fica pausada alguns segundos (cooldown + resposta).
     *
     * A abertura NÃO é um startActivity direto torcendo para passar:
     * Android/fabricante barra abertura de segundo plano e o Fernando
     * via só uma notificação para tocar ("não faz sentido"). Agora é
     * em camadas privilegiadas ([NexaWakeOpenPolicy]), conferindo
     * entre elas se a faixa veio para a frente: acessibilidade ligada
     * -> sobreposição concedida -> full-screen intent -> (sem isenção)
     * trampolim direto -> notificação tocável silenciosa, só como
     * último recurso. O diagnóstico registra qual caminho abriu ou
     * por que cada um falhou.
     */
    private fun trigger(keyword: String) {
        val now = System.currentTimeMillis()
        resetStream()
        if (now - lastTriggerAtMs < TRIGGER_COOLDOWN_MS) return
        if (NexaWakeWordStore.isTtsSpeaking(this) &&
            !NexaWakeWordStore.isTesting(this)
        ) {
            // Própria voz: não acordar por cima. App aberto NÃO bloqueia:
            // falar "Nexa" = tocar na bolinha, em qualquer tela.
            return
        }
        if (NexaWakeWordStore.isTesting(this)) {
            NexaWakeWordStore.recordHeard(this, keyword)
            NexaWakeWordStore.recordTestResult(
                this, "✅ DETECTOU ($keyword)! O detector está ouvindo você."
            )
            NexaWakeWordStore.logEvent(this, "teste detectou $keyword")
            NexaAccessibilityService.vibrateDouble(this)
            resetStream()
            return
        }
        lastTriggerAtMs = now
        NexaAccessibilityService.vibrateDouble(this)
        NexaWakeWordStore.logEvent(this, "detectou $keyword; abrindo faixa")
        NexaWakeWordStore.recordTrigger(this)
        NexaWakeWordStore.recordHeard(this, keyword)
        // Solta o microfone do detector ANTES de abrir: a faixa precisa
        // dele livre para já começar ouvindo o comando.
        releaseRecord()
        pausedUntilMs = now + PAUSE_AFTER_TRIGGER_MS
        postStatus("acordei ($keyword); abrindo a faixa já ouvindo")
        val generation = ++openGeneration
        val attempts = NexaWakeOpenPolicy.plan(NexaWakeWordStore.openGrants(this))
        // Respiro curto para o AudioRecord liberar de vez antes de a
        // faixa pedir o microfone ao reconhecedor.
        handler.postDelayed(
            { runOpenAttempt(attempts, 0, now, generation, mutableListOf()) },
            MIC_RELEASE_DELAY_MS
        )
    }

    /** Geração da abertura atual: disparo novo invalida conferências velhas. */
    @Volatile
    private var openGeneration = 0

    private fun stripIntent(): Intent =
        Intent(this, NexaStripActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION
            )
            putExtra(MainActivity.EXTRA_LISTEN, true)
        }

    private fun trampolineIntent(triggerAtMs: Long): Intent =
        Intent(this, NexaWakeActivity::class.java).apply {
            putExtra(NexaWakeActivity.EXTRA_ORIGIN, "palavra-chave")
            putExtra(NexaWakeActivity.EXTRA_ATTEMPT_AT, triggerAtMs)
            // Quem confere e cai para a próxima camada é este serviço;
            // o trampolim não posta notificação por conta própria.
            putExtra(NexaWakeActivity.EXTRA_SUPPRESS_FALLBACK, true)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION
            )
        }

    /** A faixa (ou o app) veio para a frente depois do disparo? */
    private fun foregroundSince(triggerAtMs: Long): Boolean {
        if (isAppForeground()) return true
        val resumedAt = getSharedPreferences(
            NexaAccessibilityService.PREFS_NAME, MODE_PRIVATE
        ).getLong(NexaAccessibilityService.KEY_MAIN_RESUMED_AT, 0L)
        return resumedAt >= triggerAtMs
    }

    private fun runOpenAttempt(
        attempts: List<NexaWakeOpenAttempt>,
        index: Int,
        triggerAtMs: Long,
        generation: Int,
        failures: MutableList<String>
    ) {
        if (destroyed || generation != openGeneration) return
        if (foregroundSince(triggerAtMs)) {
            openSucceeded(attempts.getOrNull(index - 1), failures)
            return
        }
        val attempt = attempts.getOrNull(index)
        if (attempt == null) {
            val detail = if (failures.isEmpty()) "nenhum caminho disponível"
                else failures.joinToString("; ")
            postStatus(
                "acordei, mas não consegui abrir a faixa sem toque " +
                    "($detail). Ligue a acessibilidade ou “aparecer sobre " +
                    "outros apps” na aba Acessibilidade."
            )
            return
        }
        val dispatched = try {
            when (attempt) {
                NexaWakeOpenAttempt.ACCESSIBILITY ->
                    NexaAccessibilityService.instance()
                        ?.wakeStripListening("palavra-chave", triggerAtMs) == true
                NexaWakeOpenAttempt.OVERLAY_DIRECT,
                NexaWakeOpenAttempt.DIRECT_TRAMPOLINE -> {
                    startActivity(trampolineIntent(triggerAtMs))
                    true
                }
                NexaWakeOpenAttempt.FULL_SCREEN_INTENT ->
                    postWakeNotification(fullScreen = true)
                NexaWakeOpenAttempt.TAP_NOTIFICATION ->
                    postWakeNotification(fullScreen = false)
            }
        } catch (e: Exception) {
            failures += "${NexaWakeOpenPolicy.label(attempt)} recusado " +
                "(${e.javaClass.simpleName})"
            false
        }
        if (!dispatched) {
            if (failures.none { it.startsWith(NexaWakeOpenPolicy.label(attempt)) }) {
                failures += "${NexaWakeOpenPolicy.label(attempt)} indisponível"
            }
            runOpenAttempt(attempts, index + 1, triggerAtMs, generation, failures)
            return
        }
        // Confere se ESTA camada trouxe a faixa; se não, próxima camada.
        val verifyMs = when (attempt) {
            NexaWakeOpenAttempt.FULL_SCREEN_INTENT,
            NexaWakeOpenAttempt.TAP_NOTIFICATION -> VERIFY_NOTIFICATION_MS
            else -> VERIFY_FOREGROUND_MS
        }
        handler.postDelayed({
            if (destroyed || generation != openGeneration) return@postDelayed
            if (foregroundSince(triggerAtMs)) {
                openSucceeded(attempt, failures)
            } else {
                failures += "${NexaWakeOpenPolicy.label(attempt)} não " +
                    "trouxe a faixa para a frente"
                runOpenAttempt(attempts, index + 1, triggerAtMs, generation, failures)
            }
        }, verifyMs)
    }

    private fun openSucceeded(
        attempt: NexaWakeOpenAttempt?,
        failures: List<String>
    ) {
        // Faixa aberta já ouvindo: aviso de reserva não pode ficar na tela.
        try {
            getSystemService(NotificationManager::class.java)
                ?.cancel(WAKE_NOTIFICATION_ID)
        } catch (_: Exception) {
        }
        val via = attempt?.let { NexaWakeOpenPolicy.label(it) } ?: "abertura direta"
        val before = if (failures.isEmpty()) ""
            else " (antes falhou: ${failures.joinToString("; ")})"
        postStatus("acordei; faixa aberta já ouvindo via $via$before")
    }

    /**
     * Notificação de abertura: full-screen intent quando permitido
     * (abre sozinha com tela bloqueada/apagada; desbloqueada pode
     * degradar para aviso no topo) ou, no fim da fila, aviso tocável.
     * Sempre silenciosa (sem som/vibração): é reserva, não o caminho
     * esperado — o esperado é a faixa abrir sozinha já ouvindo.
     * Retorna false se não deu nem para postar.
     */
    private fun postWakeNotification(fullScreen: Boolean): Boolean {
        val manager = getSystemService(NotificationManager::class.java)
            ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    WAKE_CHANNEL_ID,
                    "Acordar o Nexa pela palavra-chave",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Reserva silenciosa para abrir a faixa " +
                        "inferior ao ouvir a palavra-chave"
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
            )
        }
        val pending = PendingIntent.getActivity(
            this,
            WAKE_NOTIFICATION_ID,
            stripIntent(),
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
            .setContentText("Ouvi “Nexa”; toque para falar")
            .setCategory(Notification.CATEGORY_CALL)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setPriority(Notification.PRIORITY_MAX)
            .setDefaults(0)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .apply {
                if (fullScreen) setFullScreenIntent(pending, true)
                // Aviso velho não pode abrir a faixa minutos depois.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    setTimeoutAfter(WAKE_NOTIFICATION_TIMEOUT_MS)
                }
            }
            .build()
        return try {
            manager.notify(WAKE_NOTIFICATION_ID, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    // ------------------------------------------------- tela ligada/apagada

    private fun registerScreenReceiver() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent?) {
                when (intent?.action) {
                    // A thread de áudio relê `screenOff` a cada ciclo e
                    // solta/retoma o microfone sozinha (~100-250 ms).
                    Intent.ACTION_SCREEN_OFF -> screenOff = true
                    Intent.ACTION_SCREEN_ON -> screenOff = false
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

    /** Status a partir da thread de áudio: sempre via thread principal. */
    private fun postStatus(status: String) {
        handler.post { updateStatus(status) }
    }

    private fun updateStatus(status: String) {
        if (destroyed) return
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
                    description = "Detector local da palavra-chave \"Nexa\" (offline)"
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
        const val ACTION_TEST = "com.nexus.nexa.ACAO_PALAVRA_CHAVE_TESTAR"

        private const val CHANNEL_ID = "nexa_palavra_chave"
        private const val WAKE_CHANNEL_ID = "nexa_palavra_chave_acordar_silencioso"
        private const val NOTIFICATION_ID = 4210
        private const val WAKE_NOTIFICATION_ID = 4211

        private const val STATUS_STARTING = "iniciando o detector local…"
        private const val STATUS_LISTENING = "ouvindo \"Nexa\" (detector local)"

        private const val SAMPLE_RATE_HZ = 16_000
        private const val CHUNK_SAMPLES = 1_600 // ~100 ms a 16 kHz
        private const val PAUSE_POLL_MS = 250L
        private const val BASE_BACKOFF_MS = 2_000L
        private const val MAX_BACKOFF_MS = 30_000L
        private const val TRIGGER_COOLDOWN_MS = 4_000L
        private const val PAUSE_AFTER_TRIGGER_MS = 9_000L
        private const val MIC_RELEASE_DELAY_MS = 120L
        // Conferência por camada: tempo para a faixa vir para a frente
        // antes de tentar o próximo caminho de abertura.
        private const val VERIFY_FOREGROUND_MS = 700L
        private const val VERIFY_NOTIFICATION_MS = 900L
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
