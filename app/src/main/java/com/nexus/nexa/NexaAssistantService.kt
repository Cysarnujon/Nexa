package com.nexus.nexa

import android.app.Activity
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Nexa como ASSISTENTE PADRÃO do Android (app de assistência digital).
 *
 * O que isto faz: declara o Nexa como candidato a assistente do
 * sistema (VoiceInteractionService + sessão + RecognitionService), de
 * modo que o gesto/botão de assistente do aparelho (deslizar do canto,
 * segurar o botão inicial/de energia — depende do fabricante) abra a
 * MESMA faixa inferior já ouvindo que a bolinha flutuante, a palavra
 * de ativação e o segurar-volume abrem. O intent de assistência
 * (ACTION_ASSIST) também cai na faixa (ver manifesto/workflow).
 *
 * Honestidade: quem escolhe o assistente padrão é o Fernando, na tela
 * do sistema (Configurações → Apps → Apps padrão → App de
 * assistência digital → Nexa). Sem root nenhum app se impõe como
 * padrão; o botão no Nexa só abre a tela certa (pedido de papel
 * ROLE_ASSISTANT no Android 10+, apps padrão/entrada de voz nos
 * anteriores). Se o Nexa NÃO for o padrão, nada quebra: bolinha,
 * palavra-chave, segurar volume, widget e tile continuam iguais.
 *
 * Reconhecimento de voz: o Nexa não tem ASR próprio. O
 * [NexaRecognitionService] (exigido para ser assistente) delega para
 * o reconhecedor do sistema já instalado (ex.: o do Google),
 * excluindo o próprio pacote para nunca chamar a si mesmo em laço.
 * A faixa também cria o reconhecedor direto nesse componente pelo
 * mesmo motivo (ver MainActivity.initSpeechRecognizer).
 */
object NexaAssistant {

    /** Rota para a tela do sistema onde o assistente padrão é escolhido. */
    enum class SettingsRoute {
        /** Pedido de papel ROLE_ASSISTANT (Android 10+). */
        ROLE_REQUEST,

        /** Configurações → Apps → Apps padrão. */
        DEFAULT_APPS,

        /** Entrada de voz e assistência (Android antigo/fabricante). */
        VOICE_INPUT,

        /** Configurações gerais (último recurso). */
        SETTINGS
    }

    /**
     * Decisão pura (testável) de qual tela abrir. O pedido de papel só
     * existe do Android 10 (API 29) para cima e só quando o aparelho
     * oferece o papel de assistente e o Nexa ainda não o tem — pedir
     * de novo já sendo o padrão não faz sentido, aí abre os apps
     * padrão para ele poder trocar de volta se quiser.
     */
    fun settingsRoute(
        sdkInt: Int,
        roleAvailable: Boolean,
        roleHeld: Boolean
    ): SettingsRoute = when {
        sdkInt >= Build.VERSION_CODES.Q && roleAvailable && !roleHeld ->
            SettingsRoute.ROLE_REQUEST
        sdkInt >= Build.VERSION_CODES.N -> SettingsRoute.DEFAULT_APPS
        else -> SettingsRoute.VOICE_INPUT
    }

    /**
     * Pacote do assistente padrão atual a partir do valor guardado
     * pelo sistema ("pacote/classe" ou "pacote/pacote.Classe").
     * Puro/testável; null quando não há assistente escolhido ou o
     * valor não tem o formato esperado.
     */
    fun assistantPackageFromSetting(value: String?): String? {
        val trimmed = value?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val pkg = trimmed.substringBefore('/').trim()
        return pkg.takeIf { it.isNotEmpty() && '/' in trimmed }
    }

    /**
     * Escolha pura (testável) do reconhecedor do sistema: índice do
     * primeiro candidato que NÃO é do próprio Nexa, ou -1. Sem isso,
     * virar o serviço de reconhecimento padrão faria o Nexa chamar a
     * si mesmo em laço.
     */
    fun chooseRecognitionIndex(
        candidatePackages: List<String>,
        ownPackage: String
    ): Int = candidatePackages.indexOfFirst { it != ownPackage }

    /** Componente do serviço de interação de voz do Nexa. */
    fun voiceInteractionComponent(context: Context): ComponentName =
        ComponentName(context, NexaVoiceInteractionService::class.java)

    /**
     * O Nexa é o assistente padrão agora? Confere pelo papel
     * ROLE_ASSISTANT (Android 10+) e, como reserva para aparelhos/
     * fabricantes que não usam o papel, pelo serviço de interação de
     * voz ativo segundo o próprio sistema.
     */
    fun isDefaultAssistant(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager =
                context.getSystemService(RoleManager::class.java)
            if (roleManager != null &&
                roleManager.isRoleAvailable(RoleManager.ROLE_ASSISTANT) &&
                roleManager.isRoleHeld(RoleManager.ROLE_ASSISTANT)
            ) {
                return true
            }
        }
        return try {
            VoiceInteractionService.isActiveService(
                context, voiceInteractionComponent(context)
            )
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Nome legível do assistente padrão atual (para a tela mostrar
     * "Não — atual: Google"), ou null se não der para saber. Lê o
     * ajuste do sistema; em aparelho que barra a leitura, devolve
     * null em vez de inventar.
     */
    fun currentAssistantLabel(context: Context): String? {
        val stored = try {
            Settings.Secure.getString(context.contentResolver, "assistant")
        } catch (_: Exception) {
            null
        }
        val pkg = assistantPackageFromSetting(stored) ?: return null
        if (pkg == context.packageName) return "Nexa"
        return try {
            val info = context.packageManager.getApplicationInfo(pkg, 0)
            context.packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            pkg
        }
    }

    /**
     * Reconhecedor de voz do sistema (nunca o do próprio Nexa), para
     * a faixa e para a delegação do [NexaRecognitionService]. Null
     * quando nenhum outro reconhecedor está instalado/visível.
     */
    fun systemRecognitionComponent(context: Context): ComponentName? {
        val intent = Intent(RecognitionService.SERVICE_INTERFACE)
        val resolved: List<ResolveInfo> = try {
            @Suppress("DEPRECATION")
            context.packageManager.queryIntentServices(
                intent, PackageManager.MATCH_ALL
            )
        } catch (_: Exception) {
            emptyList()
        }
        val candidates = resolved.mapNotNull { info ->
            val service = info.serviceInfo ?: return@mapNotNull null
            ComponentName(service.packageName, service.name)
        }
        val index = chooseRecognitionIndex(
            candidates.map { it.packageName }, context.packageName
        )
        return candidates.getOrNull(index)
    }

    /**
     * Intent da faixa inferior já ouvindo — o mesmo destino da
     * bolinha, da palavra-chave e do segurar-volume. Tarefa própria
     * da faixa (singleInstance no manifesto): abrir não traz o app
     * inteiro e fechar volta ao aplicativo anterior.
     */
    fun stripIntent(context: Context): Intent =
        Intent(context, NexaStripActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION
            )
            putExtra(MainActivity.EXTRA_LISTEN, true)
        }

    /**
     * Abre a tela do sistema para escolher o assistente padrão e
     * devolve a rota usada (para a mensagem na tela), ou null se
     * nenhuma tela abriu. Quem escolhe é o Fernando: isto só navega.
     */
    fun openAssistantSettings(activity: Activity): SettingsRoute? {
        var roleAvailable = false
        var roleHeld = false
        var roleManager: RoleManager? = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            roleManager = activity.getSystemService(RoleManager::class.java)
            if (roleManager != null) {
                roleAvailable =
                    roleManager.isRoleAvailable(RoleManager.ROLE_ASSISTANT)
                roleHeld = roleAvailable &&
                    roleManager.isRoleHeld(RoleManager.ROLE_ASSISTANT)
            }
        }
        val route = settingsRoute(
            Build.VERSION.SDK_INT, roleAvailable, roleHeld
        )
        val routes = listOf(
            route,
            SettingsRoute.DEFAULT_APPS,
            SettingsRoute.VOICE_INPUT,
            SettingsRoute.SETTINGS
        ).distinct()
        for (candidate in routes) {
            val intent = when (candidate) {
                SettingsRoute.ROLE_REQUEST ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        roleManager?.createRequestRoleIntent(
                            RoleManager.ROLE_ASSISTANT
                        )
                    } else {
                        null
                    }
                SettingsRoute.DEFAULT_APPS ->
                    Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
                SettingsRoute.VOICE_INPUT ->
                    Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)
                SettingsRoute.SETTINGS ->
                    Intent(Settings.ACTION_SETTINGS)
            } ?: continue
            try {
                activity.startActivity(intent)
                return candidate
            } catch (_: ActivityNotFoundException) {
                // Fabricante sem essa tela: tenta a próxima rota.
            } catch (_: Exception) {
                // Idem: nenhuma falha aqui pode derrubar o app.
            }
        }
        return null
    }
}

/**
 * Serviço de interação de voz: é ele que o sistema liga quando o
 * Nexa é o assistente padrão. Não tem UI própria — a sessão abre a
 * faixa inferior de sempre.
 */
class NexaVoiceInteractionService : VoiceInteractionService() {

    override fun onReady() {
        super.onReady()
        // Sem contexto de tela/screenshot: o Nexa não lê a tela do
        // outro app ao acordar; ele só abre a faixa ouvindo.
        setDisabledShowContext(
            VoiceInteractionSession.SHOW_WITH_ASSIST or
                VoiceInteractionSession.SHOW_WITH_SCREENSHOT
        )
    }

    /**
     * Segurar o botão de energia/home com a tela bloqueada (quando o
     * fabricante oferece): pede a sessão, que abre a faixa — a faixa
     * já declara showWhenLocked/turnScreenOn no manifesto.
     */
    override fun onLaunchVoiceAssistFromKeyguard() {
        try {
            showSession(Bundle(), VoiceInteractionSession.SHOW_WITH_ASSIST)
        } catch (_: Exception) {
            // Sem sessão disponível, nada a fazer: os outros caminhos
            // (bolinha/palavra-chave/volume) continuam valendo.
        }
    }
}

/** Fábrica de sessões do assistente; cada gesto cria uma sessão. */
class NexaVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession =
        NexaVoiceInteractionSession(this)
}

/**
 * Sessão do assistente: ao ser mostrada (gesto/botão do sistema),
 * abre a faixa inferior já ouvindo e se encerra. A faixa é a mesma
 * de sempre — mesmo motor, mesma voz, mesmo fechamento voltando ao
 * aplicativo anterior. Sem UI própria para não duplicar a faixa.
 */
class NexaVoiceInteractionSession(context: Context) :
    VoiceInteractionSession(context) {

    private var openedAtMs = 0L

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        openStripOnce()
    }

    override fun onHandleAssist(state: AssistState) {
        // Não usamos estrutura/conteúdo da tela assistida: só abrir a
        // faixa. (onShow também dispara; a trava abaixo evita abrir
        // duas vezes no mesmo gesto.)
        openStripOnce()
    }

    private fun openStripOnce() {
        val now = System.currentTimeMillis()
        if (now - openedAtMs < 1_500L) return
        openedAtMs = now
        val intent = NexaAssistant.stripIntent(context)
        try {
            // Caminho oficial da sessão: pode abrir por cima do app
            // atual e da tela bloqueada, como um assistente deve.
            startAssistantActivity(intent)
        } catch (_: Exception) {
            try {
                context.startActivity(intent)
            } catch (_: Exception) {
                // Se nem assim abrir, a sessão some sem travar o
                // sistema; bolinha/palavra-chave continuam valendo.
            }
        }
        try {
            hide()
        } catch (_: Exception) {
            // Sessão já encerrada pelo sistema.
        }
        finish()
    }
}

/**
 * Serviço de reconhecimento de voz exigido para ser assistente
 * padrão. O Nexa não tem ASR próprio: delega cada pedido ao
 * reconhecedor do sistema já instalado (ex.: o do Google),
 * excluindo o próprio pacote. Sem outro reconhecedor, responde erro
 * honesto em vez de fingir que ouviu.
 */
class NexaRecognitionService : RecognitionService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var delegate: SpeechRecognizer? = null

    override fun onStartListening(
        recognizerIntent: Intent,
        listener: Callback
    ) {
        mainHandler.post {
            val component = NexaAssistant.systemRecognitionComponent(this)
            if (component == null) {
                safeError(listener, SpeechRecognizer.ERROR_CLIENT)
                return@post
            }
            destroyDelegate()
            val recognizer = try {
                SpeechRecognizer.createSpeechRecognizer(this, component)
            } catch (_: Exception) {
                null
            }
            if (recognizer == null) {
                safeError(listener, SpeechRecognizer.ERROR_CLIENT)
                return@post
            }
            delegate = recognizer
            recognizer.setRecognitionListener(forwardingListener(listener))
            val intent = Intent(recognizerIntent).apply {
                if (!hasExtra(RecognizerIntent.EXTRA_LANGUAGE)) {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
                }
                if (!hasExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL)) {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                    )
                }
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            }
            try {
                recognizer.startListening(intent)
            } catch (_: Exception) {
                safeError(listener, SpeechRecognizer.ERROR_CLIENT)
            }
        }
    }

    override fun onCancel(listener: Callback) {
        mainHandler.post {
            try {
                delegate?.cancel()
            } catch (_: Exception) {
                // Delegado já encerrado.
            }
        }
    }

    override fun onStopListening(listener: Callback) {
        mainHandler.post {
            try {
                delegate?.stopListening()
            } catch (_: Exception) {
                // Delegado já encerrado.
            }
        }
    }

    override fun onDestroy() {
        mainHandler.post { destroyDelegate() }
        super.onDestroy()
    }

    private fun destroyDelegate() {
        try {
            delegate?.destroy()
        } catch (_: Exception) {
            // Já destruído.
        }
        delegate = null
    }

    private fun safeError(listener: Callback, error: Int) {
        try {
            listener.error(error)
        } catch (_: Exception) {
            // Cliente já desligou.
        }
    }

    /** Repassa os eventos do reconhecedor do sistema ao cliente. */
    private fun forwardingListener(listener: Callback): RecognitionListener =
        object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                try {
                    listener.readyForSpeech(params ?: Bundle())
                } catch (_: Exception) {
                }
            }

            override fun onBeginningOfSpeech() {
                try {
                    listener.beginningOfSpeech()
                } catch (_: Exception) {
                }
            }

            override fun onRmsChanged(rmsdB: Float) {
                try {
                    listener.rmsChanged(rmsdB)
                } catch (_: Exception) {
                }
            }

            override fun onBufferReceived(buffer: ByteArray?) {
                try {
                    listener.bufferReceived(buffer ?: ByteArray(0))
                } catch (_: Exception) {
                }
            }

            override fun onEndOfSpeech() {
                try {
                    listener.endOfSpeech()
                } catch (_: Exception) {
                }
            }

            override fun onError(error: Int) {
                safeError(listener, error)
            }

            override fun onResults(results: Bundle?) {
                try {
                    listener.results(results ?: Bundle())
                } catch (_: Exception) {
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                try {
                    listener.partialResults(partialResults ?: Bundle())
                } catch (_: Exception) {
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        }
}
