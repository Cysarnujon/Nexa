package com.nexus.nexa

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.util.Base64
import android.view.View
import java.util.Locale

private const val KEY_CERT = "tv_cert_b64"
private const val KEY_PRIVATE = "tv_key_b64"
private const val KEY_TV_HOST = "tv_host"
private const val KEY_TV_NAME = "tv_name"
private const val KEY_TV_PAIRED = "tv_paired"

private const val TV_COMMAND_TIMEOUT_MS = 15_000L
private const val TV_CONNECT_WATCHDOG_MS = 10_000L
private const val KEY_REPEAT_INTERVAL_MS = 140L
private const val MAX_VOLUME_STEPS = 40

private const val KEY_POWER = 26
private const val KEY_VOLUME_UP = 24
private const val KEY_VOLUME_DOWN = 25
private const val KEY_CHANNEL_UP = 166
private const val KEY_CHANNEL_DOWN = 167
private const val KEY_HOME = 3
private const val KEY_BACK = 4
private const val KEY_PAUSE = 127
private const val KEY_PLAY = 126
private const val KEY_MUTE = 164

/**
 * Callbacks que o [NexaTvController] precisa da Activity para operações de UI,
 * prefs e rede.
 *
 * A [MainActivity] implementa esta interface e delega para seus métodos
 * privados correspondentes.
 */
interface TvControllerCallbacks {

    /** Contexto do aplicativo (para SharedPreferences). */
    val context: Context

    /** SharedPreferences do Nexa. */
    val prefs: SharedPreferences

    /** Handler da main thread (para postDelayed / runOnUiThread). */
    val mainHandler: Handler

    /** Mostra uma resposta na tela (falando ou não). */
    fun respond(text: String, record: Boolean, speakText: String?, heard: String?)

    /** Mostra o texto ouvido na UI. */
    fun showHeardText(text: String)

    /** Atualiza o status da TV na UI. */
    fun renderTvStatus()

    /** Atualiza a lista de TVs descobertas na UI. */
    fun renderDiscovered()

    /** Notifica que a TV foi pareada com sucesso. */
    fun onTvPaired(pairedHost: String, pairedName: String)

    /** Notifica que a conexão com a TV foi estabelecida. */
    fun onTvConnected()

    /** Notifica que houve erro na conexão/pareamento com a TV. */
    fun onTvError(message: String)

    /** Notifica que o pareamento está esperando um código na TV. */
    fun onTvPairingCodeRequested()

    /** Notifica que a TV foi esquecida. */
    fun onTvForgotten()
}

/**
 * Controlador de TV do Nexa.
 *
 * Encapsula toda a lógica de:
 * - Descoberta de TVs na rede Wi-Fi (mDNS via TvDiscovery)
 * - Geração e gerenciamento de identidade (certificado RSA + chave)
 * - Pareamento com a TV
 * - Conexão e desconexão com a TV
 * - Execução de comandos de TV (volume, canal, pausa, play, abrir app, etc.)
 * - Fila de comandos enquanto a TV está conectando
 *
 * Não depende de Activity: recebe [TvControllerCallbacks] para operações
 * de UI, prefs e rede.
 */
class NexaTvController(
    private val callbacks: TvControllerCallbacks,
    private val packageName: String
) {

    // ========================================================================
    // Estado
    // ========================================================================

    private var tvClient = TvRemoteClient(
        onState = { state ->
            callbacks.mainHandler.post {
                tvState = state
                if (state == TvConnectionState.CONNECTED ||
                    state == TvConnectionState.ERROR ||
                    state == TvConnectionState.DISCONNECTED
                ) {
                    tvConnecting = false
                }
                callbacks.renderTvStatus()
            }
        },
        onError = { message ->
            callbacks.mainHandler.post {
                tvStatusMessage = message
                callbacks.renderTvStatus()
            }
        },
        onVolume = { callbacks.mainHandler.post { callbacks.renderTvStatus() } },
        onPower = { callbacks.mainHandler.post { callbacks.renderTvStatus() } }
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

    /** Retorna o cliente de TV subjacente (para acesso direto a propriedades como isPoweredOn, volume). */
    fun tvClient(): TvRemoteClient = tvClient

    // ========================================================================
    // API pública
    // ========================================================================

    /** Retorna se há uma TV pareada nas prefs. */
    fun isTvPaired(): Boolean = callbacks.prefs.getBoolean(KEY_TV_PAIRED, false)

    /** Retorna o host da TV pareada, se houver. */
    fun pairedTvHost(): String? = callbacks.prefs.getString(KEY_TV_HOST, null)

    /** Retorna o nome da TV pareada, se houver. */
    fun pairedTvName(): String? = callbacks.prefs.getString(KEY_TV_NAME, null)

    /** Estado atual da conexão com a TV. */
    fun tvState(): TvConnectionState = tvState

    /** Mensagem de status atual (ex.: "Conectando…", erro). */
    fun tvStatusMessage(): String? = tvStatusMessage

    /** Se está conectando no momento. */
    fun isTvConnecting(): Boolean = tvConnecting

    /** Se a TV está conectada. */
    fun isTvConnected(): Boolean = tvClient.isConnected

    /** Lista de TVs descobertas (host -> nome). */
    fun discoveredTvs(): Map<String, String> = discoveredTvs.toMap()

    /** Inicializa (carrega ou gera identidade). Deve ser chamado no onCreate. */
    fun init() {
        loadOrGenerateIdentity()
    }

    /** Libera recursos (desconecta, para descoberta). Deve ser chamado no onDestroy. */
    fun destroy() {
        tvDiscovery?.stop()
        tvDiscovery = null
        tvClient.disconnect()
    }

    /** Inicia a descoberta de TVs na rede Wi-Fi. */
    fun startTvDiscovery() {
        discoveredTvs.clear()
        callbacks.renderDiscovered()
        tvStatusMessage = "Procurando TVs na rede Wi-Fi…"
        callbacks.renderTvStatus()
        if (tvDiscovery == null) {
            tvDiscovery = TvDiscovery(
                callbacks.context,
                onFound = { name, host, _ ->
                    callbacks.mainHandler.post {
                        if (discoveredTvs[host] != name) {
                            discoveredTvs[host] = name
                            callbacks.renderDiscovered()
                        }
                    }
                },
                onError = { message ->
                    callbacks.mainHandler.post {
                        tvStatusMessage = message
                        callbacks.renderTvStatus()
                    }
                }
            )
        }
        tvDiscovery?.start()
    }

    /** Para a descoberta de TVs. */
    fun stopTvDiscovery() {
        tvDiscovery?.stop()
        tvDiscovery = null
    }

    /** Inicia o pareamento com uma TV. */
    fun startPairing(host: String, name: String) {
        if (tvState == TvConnectionState.PAIRING ||
            tvState == TvConnectionState.AWAITING_CODE
        ) {
            callbacks.respond(
                "Já estou pareando. Digite o código que a TV está mostrando.",
                record = false,
                speakText = null,
                heard = null
            )
            return
        }
        pendingPairHost = host
        pendingPairName = name
        stopTvDiscovery()
        tvStatusMessage = "Pareando com $name… a TV vai mostrar um código."
        callbacks.renderTvStatus()
        withIdentity { identity ->
            tvClient.startPairing(
                host = host,
                identity = identity,
                clientName = "Nexa",
                onCodeRequested = {
                    callbacks.mainHandler.post {
                        callbacks.onTvPairingCodeRequested()
                        tvStatusMessage =
                            "Digite o código de 6 caracteres que apareceu na TV."
                        callbacks.renderTvStatus()
                        callbacks.respond(
                            "A TV mostrou um código. Digite ele aqui para concluir o pareamento.",
                            record = false
                        )
                    }
                },
                onPaired = {
                    callbacks.mainHandler.post {
                        val pairedHost = pendingPairHost ?: host
                        val pairedName = pendingPairName ?: name
                        callbacks.prefs.edit()
                            .putString(KEY_TV_HOST, pairedHost)
                            .putString(KEY_TV_NAME, pairedName)
                            .putBoolean(KEY_TV_PAIRED, true)
                            .apply()
                        callbacks.renderDiscovered()
                        callbacks.renderTvStatus()
                        NexaMemoryStore.add(
                            callbacks.context, "dispositivos",
                            "TV pareada: $pairedName"
                        )
                        callbacks.respond(
                            "TV pareada com sucesso! Conectando…",
                            record = false,
                            speakText = null,
                            heard = null
                        )
                        connectTv()
                    }
                },
                onError = { message ->
                    callbacks.mainHandler.post {
                        tvStatusMessage = "Falha no pareamento: $message"
                        callbacks.renderTvStatus()
                        callbacks.respond(
                            "Não consegui parear com a TV: $message. " +
                                "Confira se ela está ligada e na mesma rede Wi-Fi e tente de novo.",
                            record = false,
                            speakText = null,
                            heard = null
                        )
                    }
                }
            )
        }
    }

    /** Submete o código de pareamento digitado pelo usuário. */
    fun submitPairingCode(code: String) {
        val trimmed = code.trim().uppercase(Locale.ROOT)
        if (trimmed.length != 6) {
            callbacks.respond(
                "O código da TV tem 6 caracteres. Tente de novo.",
                record = false,
                speakText = null,
                heard = null
            )
            return
        }
        val host = pendingPairHost
        val name = pendingPairName
        if (host == null || name == null) {
            callbacks.respond(
                "Não há pareamento em andamento. Toque em uma TV descoberta para começar.",
                record = false
            )
            return
        }
        tvClient.submitPairingCode(host, trimmed)
    }

    /** Cancela o pareamento em andamento. */
    fun cancelPairing() {
        tvConnectAttempt++
        tvConnecting = false
        tvClient.stopPairing()
        tvStatusMessage = null
        callbacks.renderTvStatus()
    }

    /** Submete o código de pareamento digitado pelo usuário. */
    fun submitPairingCode(code: String) {
        val trimmed = code.trim().uppercase(Locale.ROOT)
        if (trimmed.length != 6) {
            callbacks.respond(
                "O código da TV tem 6 caracteres. Tente de novo.",
                record = false,
                speakText = null,
                heard = null
            )
            return
        }
        val host = pendingPairHost
        val name = pendingPairName
        if (host == null || name == null) {
            callbacks.respond(
                "Não há pareamento em andamento. Toque em uma TV descoberta para começar.",
                record = false
            )
            return
        }
        tvClient.submitPairingCode(host, trimmed)
    }

    /** Conecta à TV pareada (se houver). */
    fun connectTv() {
        val host = pairedTvHost()
        if (!isTvPaired() || host.isNullOrBlank()) {
            tvStatusMessage = "Nenhuma TV pareada ainda."
            callbacks.renderTvStatus()
            return
        }
        if (tvClient.isConnected || tvConnecting) return
        tvConnecting = true
        tvStatusMessage = null
        callbacks.renderTvStatus()
        val attempt = ++tvConnectAttempt
        withIdentity { identity ->
            if (attempt != tvConnectAttempt) return@withIdentity
            tvClient.connect(
                host = host,
                identity = identity,
                packageName = callbacks.packageName,
                onConnected = {
                    callbacks.mainHandler.post {
                        tvConnecting = false
                        tvStatusMessage = null
                        callbacks.renderTvStatus()
                        runPendingTvCommand()
                    }
                },
                onError = { message ->
                    callbacks.mainHandler.post {
                        tvConnecting = false
                        tvStatusMessage = message
                        callbacks.renderTvStatus()
                        failPendingTvCommand(
                            "Não consegui conectar na TV ($message). " +
                                "Confira se ela está ligada e na mesma rede Wi-Fi."
                        )
                    }
                }
            )
        }
        callbacks.mainHandler.postDelayed({
            if (attempt == tvConnectAttempt && tvConnecting && !tvClient.isConnected) {
                tvConnecting = false
                tvClient.disconnect()
                tvStatusMessage = "A TV não respondeu à conexão."
                callbacks.renderTvStatus()
                failPendingTvCommand(
                    "A TV não respondeu. Confira se ela está ligada e na mesma rede Wi-Fi."
                )
            }
        }, TV_CONNECT_WATCHDOG_MS)
    }

    /** Esquece a TV pareada (remove host/nome das prefs). */
    fun forgetTv() {
        tvConnectAttempt++
        tvConnecting = false
        pendingTvCommands.clear()
        tvClient.disconnect()
        callbacks.prefs.edit()
            .remove(KEY_TV_HOST)
            .remove(KEY_TV_NAME)
            .putBoolean(KEY_TV_PAIRED, false)
            .apply()
        callbacks.renderDiscovered()
        callbacks.renderTvStatus()
        callbacks.respond(
            "TV esquecida. Para controlar de novo, busque e pareie outra vez.",
            record = false,
            speakText = null,
            heard = null
        )
    }

    /** Desenha o estado da TV na UI — nunca dispara conexão (guarda anti-loop). */
    fun renderTvStatus() {
        callbacks.renderTvStatus()
    }

    /** Desenha as TVs descobertas na UI. */
    fun renderDiscovered() {
        callbacks.renderDiscovered()
    }

    // ========================================================================
    // Execução de comandos de TV
    // ========================================================================

    /** Executa um comando de TV (com fila enquanto conecta). */
    fun executeTvCommand(command: NexaCommand) {
        if (tvClient.isConnected) {
            callbacks.respond(performTvCommand(command), false, null, null)
            return
        }
        if (!isTvPaired()) {
            callbacks.respond(
                "Você ainda não pareou uma TV. Na aba TV, aqui embaixo, " +
                    "toque em “Buscar TVs na rede” e pareie a sua TV primeiro.",
                false, null, null
            )
            return
        }
        // Desconectado mas pareado: tenta conectar uma vez e enfileira o
        // comando para executar assim que a sessão abrir (com timeout).
        pendingTvCommands.addLast(command)
        pendingTvHeard = ""
        val token = ++pendingTvToken
        callbacks.respond("Conectando na TV…", record = false, speakText = null, heard = null)
        connectTv()
        callbacks.mainHandler.postDelayed({
            if (token == pendingTvToken && pendingTvCommands.isNotEmpty()) {
                pendingTvCommands.clear()
                callbacks.respond(
                    "Não consegui conectar na TV a tempo. Confira se ela está " +
                        "ligada e na mesma rede Wi-Fi e tente de novo.",
                    false, null, null
                )
            }
        }, TV_COMMAND_TIMEOUT_MS)
    }

    /** Roda os comandos enfileirados depois que a TV conecta. */
    fun runPendingTvCommand() {
        if (pendingTvCommands.isEmpty()) return
        val queued = pendingTvCommands.toList()
        pendingTvCommands.clear()
        pendingTvToken++
        queued.forEachIndexed { index, command ->
            callbacks.mainHandler.postDelayed({
                callbacks.respond(performTvCommand(command), false, null, null)
            }, index * 700L)
        }
    }

    /** Falha os comandos enfileirados com uma mensagem. */
    fun failPendingTvCommand(message: String) {
        if (pendingTvCommands.isEmpty()) return
        pendingTvCommands.clear()
        pendingTvToken++
        callbacks.respond(message, false, null, null)
    }

    /** Envia a tecla repetida com respiro entre os toques (a TV perde teclas rápidas demais). */
    fun sendKeyRepeated(keyCode: Int, times: Int) {
        val count = times.coerceIn(1, MAX_VOLUME_STEPS)
        for (i in 0 until count) {
            if (i == 0) {
                tvClient.sendKey(keyCode)
            } else {
                callbacks.mainHandler.postDelayed({ tvClient.sendKey(keyCode) }, i * KEY_REPEAT_INTERVAL_MS)
            }
        }
    }

    /** Executa já conectado e devolve a resposta falada. */
    fun performTvCommand(command: NexaCommand): String = when (command) {
        is NexaCommand.TvPower -> {
            val wanted = command.turnOn
            val current = tvClient.isPoweredOn
            when {
                wanted != null && current == wanted -> {
                    if (wanted) "A TV já está ligada." else "A TV já está desligada."
                }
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

    // ========================================================================
    // Identidade (certificado + chave RSA)
    // ========================================================================

    /** Carrega a identidade salva ou gera uma nova. */
    private fun loadOrGenerateIdentity() {
        val cert = callbacks.prefs.getString(KEY_CERT, null)
        val key = callbacks.prefs.getString(KEY_PRIVATE, null)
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

    /** Gera uma nova identidade RSA em thread separada. */
    private fun generateIdentityAsync() {
        if (identityGenerating) return
        identityGenerating = true
        java.lang.Thread {
            val identity = TvCertificate.generate("Nexa")
            callbacks.prefs.edit()
                .putString(KEY_CERT, Base64.encodeToString(identity.certificateDer, Base64.NO_WRAP))
                .putString(KEY_PRIVATE, Base64.encodeToString(identity.privateKeyPkcs8, Base64.NO_WRAP))
                .apply()
            tvIdentity = identity
            callbacks.mainHandler.post {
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
}
