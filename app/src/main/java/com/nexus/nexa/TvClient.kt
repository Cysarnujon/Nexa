package com.nexus.nexa

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build

// ---------------------------------------------------------------------------
// Android TV Remote v2 — certificado, cliente TLS e descoberta NSD.
//
// Camada de protocolo pura: TvRemoteProtocol em TvProtocol.kt.
// Aqui: identidade RSA autoassinada (DER manual, sem dependências),
// TvRemoteClient (pareamento 6467 + controle 6466) e TvDiscovery
// (_androidtvremote2._tcp). A UI do Nexa guarda
// certificateDer/privateKeyPkcs8 nas preferências e chama esta API.
// Reaproveitado do código de controle de TV já validado em aparelho.
//
// Permissões: INTERNET basta para os sockets TLS. Para a descoberta
// NSD recomenda-se acrescentar ACCESS_NETWORK_STATE, ACCESS_WIFI_STATE e
// CHANGE_WIFI_MULTICAST_STATE (todas normais, sem diálogo) — sem elas a
// descoberta pode não enxergar a TV em alguns aparelhos; o pareamento/
// controle por IP digitado funciona só com INTERNET.
// ---------------------------------------------------------------------------

/** Identidade do cliente: certificado DER + chave privada PKCS#8. */
class TvIdentity(
    val certificateDer: ByteArray,
    val privateKeyPkcs8: ByteArray
)

object TvCertificate {
    /**
     * Gera RSA-2048 autoassinado (SHA256withRSA, DER manual):
     * CN único "<baseName> <sufixo aleatório>", basicConstraints
     * CA:TRUE crítico, SAN DNS:localhost, validade de 10 anos
     * (começando 1 dia atrás, para relógios adiantados), serial
     * aleatório positivo. A TV identifica o cliente por este
     * certificado: gerar uma vez, persistir e reusar — trocar o
     * certificado exige parear de novo.
     */
    fun generate(baseName: String = "Nexa"): TvIdentity {
        val keyPair = java.security.KeyPairGenerator.getInstance("RSA").apply {
            initialize(2048, java.security.SecureRandom())
        }.generateKeyPair()
        val suffix = TvRemoteProtocol.bytesToHex(
            ByteArray(4).also { java.security.SecureRandom().nextBytes(it) }
        )
        val commonName = "$baseName $suffix"
        val name = derName(commonName)
        val now = System.currentTimeMillis()
        val notBefore = java.util.Date(now - 24L * 60 * 60 * 1000)
        val notAfter = java.util.Date(now + 10L * 365 * 24 * 60 * 60 * 1000)
        val serial = java.math.BigInteger(63, java.security.SecureRandom())
            .add(java.math.BigInteger.ONE)
        val algorithmId = derSequence(
            derOid(intArrayOf(1, 2, 840, 113549, 1, 1, 11)) + derNull()
        )
        val extensions = derSequence(
            // basicConstraints CA:TRUE, crítico
            derSequence(
                derOid(intArrayOf(2, 5, 29, 19)) + derBoolean(true) +
                    derOctetString(derSequence(derBoolean(true)))
            ) +
                // keyUsage: digitalSignature | keyEncipherment | keyCertSign, crítico
                derSequence(
                    derOid(intArrayOf(2, 5, 29, 15)) + derBoolean(true) +
                        derOctetString(derBitString(byteArrayOf(0xA4.toByte()), unusedBits = 2))
                ) +
                // subjectAltName DNS:localhost
                derSequence(
                    derOid(intArrayOf(2, 5, 29, 17)) +
                        derOctetString(
                            derSequence(derTlv(0x82, "localhost".toByteArray(Charsets.US_ASCII)))
                        )
                )
        )
        val tbs = derSequence(
            derTlv(0xA0, derInteger(java.math.BigInteger.valueOf(2))) + // versão v3
                derInteger(serial) +
                algorithmId +
                name + // issuer
                derSequence(derTime(notBefore) + derTime(notAfter)) +
                name + // subject
                keyPair.public.encoded + // subjectPublicKeyInfo já é DER
                derTlv(0xA3, extensions)
        )
        val signature = java.security.Signature.getInstance("SHA256withRSA").apply {
            initSign(keyPair.private)
            update(tbs)
        }.sign()
        val certificate = derSequence(
            tbs + algorithmId + derBitString(signature, unusedBits = 0)
        )
        return TvIdentity(certificate, keyPair.private.encoded)
    }

    fun loadCertificate(certificateDer: ByteArray): java.security.cert.X509Certificate =
        java.security.cert.CertificateFactory.getInstance("X.509")
            .generateCertificate(java.io.ByteArrayInputStream(certificateDer))
            as java.security.cert.X509Certificate

    fun loadPrivateKey(privateKeyPkcs8: ByteArray): java.security.PrivateKey =
        java.security.KeyFactory.getInstance("RSA")
            .generatePrivate(java.security.spec.PKCS8EncodedKeySpec(privateKeyPkcs8))

    /** Modulus/exponent RSA de um certificado, no formato do secret. */
    fun rsaModulusExponent(
        certificate: java.security.cert.X509Certificate
    ): Pair<ByteArray, ByteArray> {
        val publicKey = certificate.publicKey as java.security.interfaces.RSAPublicKey
        return TvRemoteProtocol.rsaUnsignedBytes(publicKey.modulus) to
            TvRemoteProtocol.rsaUnsignedBytes(publicKey.publicExponent)
    }

    internal fun sslContext(
        identity: TvIdentity,
        trustManager: CapturingTrustManager
    ): javax.net.ssl.SSLContext {
        val password = "nexa-tv".toCharArray()
        val keyStore = java.security.KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry(
                "tv", loadPrivateKey(identity.privateKeyPkcs8), password,
                arrayOf(loadCertificate(identity.certificateDer))
            )
        }
        val keyManagerFactory = javax.net.ssl.KeyManagerFactory.getInstance(
            javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
        ).apply { init(keyStore, password) }
        return javax.net.ssl.SSLContext.getInstance("TLS").apply {
            init(keyManagerFactory.keyManagers, arrayOf(trustManager), null)
        }
    }

    // ---- DER mínimo -------------------------------------------------------

    private fun derLength(length: Int): ByteArray = when {
        length < 128 -> byteArrayOf(length.toByte())
        length < 256 -> byteArrayOf(0x81.toByte(), length.toByte())
        else -> byteArrayOf(
            0x82.toByte(), (length ushr 8).toByte(), (length and 0xFF).toByte()
        )
    }

    private fun derTlv(tag: Int, content: ByteArray): ByteArray =
        byteArrayOf(tag.toByte()) + derLength(content.size) + content

    private fun derSequence(content: ByteArray): ByteArray = derTlv(0x30, content)

    private fun derSet(content: ByteArray): ByteArray = derTlv(0x31, content)

    private fun derInteger(value: java.math.BigInteger): ByteArray =
        derTlv(0x02, value.toByteArray())

    private fun derBoolean(value: Boolean): ByteArray =
        derTlv(0x01, byteArrayOf(if (value) 0xFF.toByte() else 0))

    private fun derNull(): ByteArray = byteArrayOf(0x05, 0x00)

    private fun derOctetString(content: ByteArray): ByteArray = derTlv(0x04, content)

    private fun derBitString(content: ByteArray, unusedBits: Int): ByteArray =
        derTlv(0x03, byteArrayOf(unusedBits.toByte()) + content)

    private fun derOid(arcs: IntArray): ByteArray {
        val body = ArrayList<Byte>()
        body.add((arcs[0] * 40 + arcs[1]).toByte())
        for (arc in arcs.drop(2)) {
            val encoded = ArrayList<Byte>()
            var value = arc
            encoded.add((value and 0x7F).toByte())
            value = value ushr 7
            while (value > 0) {
                encoded.add(((value and 0x7F) or 0x80).toByte())
                value = value ushr 7
            }
            body.addAll(encoded.reversed())
        }
        return derTlv(0x06, ByteArray(body.size) { body[it] })
    }

    private fun derName(commonName: String): ByteArray = derSequence(
        derSet(
            derSequence(
                derOid(intArrayOf(2, 5, 4, 3)) +
                    derTlv(0x0C, commonName.toByteArray(Charsets.UTF_8)) // UTF8String
            )
        )
    )

    /** UTCTime para 1950–2049, GeneralizedTime fora disso (regra do X.509). */
    private fun derTime(date: java.util.Date): ByteArray {
        val calendar = java.util.Calendar.getInstance(
            java.util.TimeZone.getTimeZone("UTC")
        ).apply { time = date }
        val year = calendar.get(java.util.Calendar.YEAR)
        val rest = "%02d%02d%02d%02d%02dZ".format(
            calendar.get(java.util.Calendar.MONTH) + 1,
            calendar.get(java.util.Calendar.DAY_OF_MONTH),
            calendar.get(java.util.Calendar.HOUR_OF_DAY),
            calendar.get(java.util.Calendar.MINUTE),
            calendar.get(java.util.Calendar.SECOND)
        )
        return if (year in 1950..2049) {
            derTlv(0x17, ("%02d".format(year % 100) + rest).toByteArray(Charsets.US_ASCII))
        } else {
            derTlv(0x18, ("%04d".format(year) + rest).toByteArray(Charsets.US_ASCII))
        }
    }
}

/**
 * Aceita o certificado autoassinado da TV (é assim que o protocolo
 * funciona: a confiança vem do pareamento) e guarda a cadeia recebida,
 * da qual sai o modulus/exponent do servidor para o secret.
 */
class CapturingTrustManager : javax.net.ssl.X509TrustManager {
    @Volatile
    var serverChain: Array<java.security.cert.X509Certificate>? = null
        private set

    override fun checkClientTrusted(
        chain: Array<java.security.cert.X509Certificate>?,
        authType: String?
    ) = Unit

    override fun checkServerTrusted(
        chain: Array<java.security.cert.X509Certificate>?,
        authType: String?
    ) {
        if (!chain.isNullOrEmpty()) serverChain = chain
    }

    override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
}

enum class TvConnectionState {
    DISCONNECTED, PAIRING, AWAITING_CODE, CONNECTING, CONNECTED, ERROR
}

data class TvVolume(val level: Int, val max: Int, val muted: Boolean)

/**
 * Cliente do Android TV Remote v2. Um objeto = uma TV por vez.
 * Todos os callbacks são chamados em thread de fundo — a UI deve
 * postar para a main thread (runOnUiThread/Handler) antes de tocar
 * em views. Métodos de envio retornam false se não houver sessão
 * (ou, no sendText, texto vazio); teclas/texto enviados nos ~500 ms
 * após o remote_start ficam em fila e saem quando a sessão abre,
 * porque teclas imediatas se perdem em algumas TVs.
 */
class TvRemoteClient(
    private val onState: (TvConnectionState) -> Unit = {},
    private val onError: (String) -> Unit = {},
    private val onVolume: (TvVolume) -> Unit = {},
    private val onPower: (Boolean) -> Unit = {},
    private val onCurrentApp: (String) -> Unit = {},
    private val onTextField: (String) -> Unit = {}
) {
    @Volatile
    var state: TvConnectionState = TvConnectionState.DISCONNECTED
        private set

    /** true só depois do remote_start + ~500 ms (sessão pronta p/ teclas). */
    @Volatile
    var isConnected: Boolean = false
        private set

    @Volatile
    var isPoweredOn: Boolean? = null
        private set

    @Volatile
    var volume: TvVolume? = null
        private set

    @Volatile
    var currentApp: String = ""
        private set

    @Volatile
    var textFieldValue: String = ""
        private set

    @Volatile
    var deviceModel: String = ""
        private set

    @Volatile
    var deviceVendor: String = ""
        private set

    /** Features negociadas (desejadas ∩ anunciadas pela TV). */
    @Volatile
    var activeFeatures: Int = 0
        private set

    private val lock = Any()
    private var sessionId = 0
    // Escrita de rede NUNCA na thread chamadora (comandos vêm da main
    // thread do Nexa: escrever direto no socket travava/fechava o app
    // quando a TV demorava). Uma thread escritora drena a fila em ordem;
    // cada item carrega sessão + stream para descartar escrita velha.
    private data class TvWrite(val session: Int, val out: java.io.OutputStream, val payload: ByteArray)
    private val writeQueue = java.util.concurrent.LinkedBlockingQueue<TvWrite>()
    @Volatile private var writerStarted = false
    @Volatile private var errorNotifiedSession = -1
    private var socket: javax.net.ssl.SSLSocket? = null
    private var output: java.io.OutputStream? = null
    private var ready = false
    private val pendingWrites = ArrayList<ByteArray>()
    private var pairingCodeLatch: java.util.concurrent.CountDownLatch? = null
    private var pairingSecret: ByteArray? = null
    private var pairingClientModulus: ByteArray? = null
    private var pairingClientExponent: ByteArray? = null
    private var pairingServerModulus: ByteArray? = null
    private var pairingServerExponent: ByteArray? = null

    // Counters do IME: os vivos vêm do remote_ime_key_inject; os do
    // remote_ime_batch_edit recebido são reserva (em hardware real eles
    // chegam parados em 1/1, segundo relatos de implementações).
    @Volatile
    private var imeCounterFromKeyInject: Int? = null

    @Volatile
    private var fieldCounterFromKeyInject: Int? = null

    @Volatile
    private var imeCounterFromBatchEdit = 0

    @Volatile
    private var fieldCounterFromBatchEdit = 0

    /** Callback da UI nunca derruba a thread de rede (nem o Nexa). */
    private fun safeCallback(block: () -> Unit) {
        try { block() } catch (_: Exception) { }
    }

    private fun notifyError(session: Int, message: String, handler: (String) -> Unit = onError) {
        synchronized(lock) {
            if (errorNotifiedSession == session) return
            errorNotifiedSession = session
        }
        safeCallback { handler(message) }
    }

    private fun setState(newState: TvConnectionState) {
        state = newState
        safeCallback { onState(newState) }
    }

    private fun ensureWriter() {
        if (writerStarted) return
        synchronized(lock) {
            if (writerStarted) return
            writerStarted = true
        }
        Thread({
            while (true) {
                val item = try { writeQueue.take() } catch (_: InterruptedException) { continue }
                val stale = synchronized(lock) { item.session != sessionId }
                if (stale) continue
                try {
                    item.out.write(TvRemoteProtocol.frame(item.payload))
                    item.out.flush()
                } catch (e: Exception) {
                    val current = synchronized(lock) { item.session == sessionId }
                    if (current) {
                        closeSocket()
                        setState(TvConnectionState.ERROR)
                        notifyError(item.session, e.message ?: "falha ao enviar para a TV")
                    }
                }
            }
        }, "tv-writer").apply { isDaemon = true }.start()
    }

    // ---- pareamento --------------------------------------------------------

    /**
     * Pareia com a TV em [host] (porta 6467). Fluxo: request→ack,
     * options→options da TV, configuration→ack (a TV mostra o código
     * de 6 hex; [onCodeRequested] é chamado), aí a UI coleta o código
     * e chama [submitPairingCode]; secret→secret_ack chama [onPaired].
     * Depois de pareado, feche e use [connect] com a mesma identidade.
     */
    fun startPairing(
        host: String,
        identity: TvIdentity,
        clientName: String = "Nexa",
        onCodeRequested: () -> Unit,
        onPaired: () -> Unit,
        onError: (String) -> Unit
    ) {
        val session = beginSession()
        setState(TvConnectionState.PAIRING)
        Thread({
            try {
                val trustManager = CapturingTrustManager()
                val sslSocket = openTlsSocket(
                    host, TvRemoteProtocol.PAIRING_PORT, identity, trustManager
                )
                synchronized(lock) {
                    if (session != sessionId) {
                        sslSocket.close()
                        return@Thread
                    }
                    socket = sslSocket
                    output = sslSocket.outputStream
                }
                sslSocket.soTimeout = 15_000
                val input = sslSocket.inputStream
                val decoder = TvRemoteProtocol.FrameDecoder()

                writeFramed(TvRemoteProtocol.pairingRequest(clientName))
                expectPairing(input, decoder, TvRemoteProtocol.PAIRING_REQUEST_ACK)

                writeFramed(TvRemoteProtocol.pairingOptions())
                expectPairing(input, decoder, TvRemoteProtocol.PAIRING_OPTION)

                // Modulus/exponent dos dois lados para o secret.
                val clientCertificate = TvCertificate.loadCertificate(identity.certificateDer)
                val (clientModulus, clientExponent) =
                    TvCertificate.rsaModulusExponent(clientCertificate)
                val serverCertificate = trustManager.serverChain?.firstOrNull()
                    ?: (sslSocket.session.peerCertificates.firstOrNull()
                        as? java.security.cert.X509Certificate)
                    ?: throw IllegalStateException("TV não apresentou certificado")
                val (serverModulus, serverExponent) =
                    TvCertificate.rsaModulusExponent(serverCertificate)
                synchronized(lock) {
                    pairingClientModulus = clientModulus
                    pairingClientExponent = clientExponent
                    pairingServerModulus = serverModulus
                    pairingServerExponent = serverExponent
                    pairingSecret = null
                    pairingCodeLatch = java.util.concurrent.CountDownLatch(1)
                }

                writeFramed(TvRemoteProtocol.pairingConfiguration())
                expectPairing(input, decoder, TvRemoteProtocol.PAIRING_CONFIGURATION_ACK)

                setState(TvConnectionState.AWAITING_CODE)
                safeCallback { onCodeRequested() }
                val latch = synchronized(lock) { pairingCodeLatch }
                val submitted = latch?.await(180, java.util.concurrent.TimeUnit.SECONDS)
                    ?: false
                if (!submitted) throw IllegalStateException("tempo esgotado para o código")
                val secret = synchronized(lock) { pairingSecret }
                    ?: throw IllegalStateException("código não submetido")

                sslSocket.soTimeout = 15_000
                writeFramed(TvRemoteProtocol.pairingSecretMessage(secret))
                expectPairing(input, decoder, TvRemoteProtocol.PAIRING_SECRET_ACK)

                closeSocket()
                if (session == sessionId) {
                    setState(TvConnectionState.DISCONNECTED)
                    safeCallback { onPaired() }
                }
            } catch (e: Exception) {
                if (session == sessionId) {
                    closeSocket()
                    setState(TvConnectionState.ERROR)
                    notifyError(session, e.message ?: e.javaClass.simpleName, onError)
                }
            }
        }, "tv-pairing").apply { isDaemon = true }.start()
    }

    /**
     * Valida o código localmente (primeiro byte do SHA-256) e, se
     * conferir, libera o envio do secret. Retorna false com código
     * errado/formato inválido sem derrubar o pareamento — a UI pode
     * pedir o código de novo.
     */
    fun submitPairingCode(code: String): Boolean {
        val secret = synchronized(lock) {
            val clientModulus = pairingClientModulus ?: return false
            val clientExponent = pairingClientExponent ?: return false
            val serverModulus = pairingServerModulus ?: return false
            val serverExponent = pairingServerExponent ?: return false
            TvRemoteProtocol.pairingSecretOrNull(
                clientModulus, clientExponent, serverModulus, serverExponent, code
            ) ?: return false
        }
        synchronized(lock) {
            pairingSecret = secret
            pairingCodeLatch?.countDown()
        }
        return true
    }

    private fun expectPairing(
        input: java.io.InputStream,
        decoder: TvRemoteProtocol.FrameDecoder,
        expectedKind: Int
    ) {
        while (true) {
            val payload = readFrame(input, decoder)
                ?: throw IllegalStateException("TV fechou a conexão de pareamento")
            val message = TvRemoteProtocol.parsePairingMessage(payload)
            if (message.status != 0 && message.status != 200) {
                throw IllegalStateException("TV recusou o pareamento (status ${message.status})")
            }
            if (message.kind == expectedKind) return
            // Mensagens fora de ordem são ignoradas até a esperada chegar;
            // o soTimeout do socket limita a espera.
        }
    }

    // ---- controle ----------------------------------------------------------

    /**
     * Conecta na porta 6466 com uma identidade já pareada. Handshake:
     * remote_configure da TV → nosso remote_configure, remote_set_active
     * da TV → nosso remote_set_active, remote_start → ~500 ms →
     * CONNECTED/[onConnected]. [packageName] padrão "atvremote" é o da
     * referência; a UI pode passar o applicationId do app.
     */
    fun connect(
        host: String,
        identity: TvIdentity,
        model: String = Build.MODEL ?: "Android",
        vendor: String = Build.MANUFACTURER ?: "Android",
        packageName: String = "atvremote",
        appVersion: String = "1.0.0",
        enableIme: Boolean = true,
        onConnected: () -> Unit = {},
        onError: (String) -> Unit = this.onError
    ) {
        val session = beginSession()
        setState(TvConnectionState.CONNECTING)
        val desiredFeatures = if (enableIme) {
            TvRemoteProtocol.FEATURES_WITH_IME
        } else {
            TvRemoteProtocol.FEATURES_BASE
        }
        Thread({
            var startedOnce = false
            try {
                val trustManager = CapturingTrustManager()
                val sslSocket = openTlsSocket(
                    host, TvRemoteProtocol.CONTROL_PORT, identity, trustManager
                )
                synchronized(lock) {
                    if (session != sessionId) {
                        sslSocket.close()
                        return@Thread
                    }
                    socket = sslSocket
                    output = sslSocket.outputStream
                }
                sslSocket.soTimeout = 0 // TV manda ping a cada ~5 s; sem timeout local
                val input = sslSocket.inputStream
                val decoder = TvRemoteProtocol.FrameDecoder()
                while (session == sessionId) {
                    val payload = readFrame(input, decoder) ?: break
                    val event = TvRemoteProtocol.parseRemoteMessage(payload)
                    when (event.type) {
                        TvRemoteProtocol.RemoteEventType.CONFIGURE -> {
                            deviceModel = event.deviceModel
                            deviceVendor = event.deviceVendor
                            activeFeatures = if (event.features != 0) {
                                desiredFeatures and event.features
                            } else {
                                desiredFeatures
                            }
                            writeFramed(
                                TvRemoteProtocol.remoteConfigure(
                                    activeFeatures, model, vendor, packageName, appVersion
                                )
                            )
                        }
                        TvRemoteProtocol.RemoteEventType.SET_ACTIVE -> {
                            writeFramed(TvRemoteProtocol.remoteSetActive(activeFeatures))
                        }
                        TvRemoteProtocol.RemoteEventType.PING_REQUEST -> {
                            writeFramed(TvRemoteProtocol.remotePingResponse(event.pingVal1))
                        }
                        TvRemoteProtocol.RemoteEventType.START -> {
                            isPoweredOn = event.started
                            safeCallback { onPower(event.started) }
                            if (!startedOnce) {
                                startedOnce = true
                                Thread({
                                    Thread.sleep(500)
                                    val queued: List<ByteArray>
                                    synchronized(lock) {
                                        if (session != sessionId) return@Thread
                                        ready = true
                                        isConnected = true
                                        queued = pendingWrites.toList()
                                        pendingWrites.clear()
                                    }
                                    queued.forEach { writeFramed(it) }
                                    setState(TvConnectionState.CONNECTED)
                                    safeCallback { onConnected() }
                                }, "tv-ready").apply { isDaemon = true }.start()
                            }
                        }
                        TvRemoteProtocol.RemoteEventType.VOLUME -> {
                            val newVolume = TvVolume(
                                event.volumeLevel, event.volumeMax, event.volumeMuted
                            )
                            volume = newVolume
                            safeCallback { onVolume(newVolume) }
                        }
                        TvRemoteProtocol.RemoteEventType.IME_KEY_INJECT -> {
                            imeCounterFromKeyInject = event.imeCounter
                            fieldCounterFromKeyInject = event.fieldCounter
                            if (event.currentApp.isNotEmpty() &&
                                event.currentApp != currentApp
                            ) {
                                currentApp = event.currentApp
                                safeCallback { onCurrentApp(event.currentApp) }
                            }
                            textFieldValue = event.textFieldValue
                            safeCallback { onTextField(event.textFieldValue) }
                        }
                        TvRemoteProtocol.RemoteEventType.IME_BATCH_EDIT -> {
                            imeCounterFromBatchEdit = event.imeCounter
                            fieldCounterFromBatchEdit = event.fieldCounter
                            if (event.textFieldValue.isNotEmpty()) {
                                textFieldValue = event.textFieldValue
                                safeCallback { onTextField(event.textFieldValue) }
                            }
                        }
                        TvRemoteProtocol.RemoteEventType.OTHER -> Unit
                    }
                }
                if (session == sessionId) {
                    val wasConnected = isConnected
                    closeSocket()
                    setState(TvConnectionState.DISCONNECTED)
                    if (wasConnected) notifyError(session, "conexão com a TV encerrada", onError)
                }
            } catch (e: Exception) {
                if (session == sessionId) {
                    closeSocket()
                    setState(TvConnectionState.ERROR)
                    notifyError(session, e.message ?: e.javaClass.simpleName, onError)
                }
            }
        }, "tv-control").apply { isDaemon = true }.start()
    }

    /** KEYCODE_* do Android (19 cima, 20 baixo, 21/22 lados, 23 OK, 4 voltar, 3 home, 26 power, 24/25 volume). */
    fun sendKey(keyCode: Int, direction: Int = TvRemoteProtocol.DIRECTION_SHORT): Boolean =
        enqueueOrWrite(TvRemoteProtocol.remoteKeyInject(keyCode, direction))

    /**
     * Envia texto ao campo focado na TV via remote_ime_batch_edit com
     * os counters mais recentes (preferindo os do remote_ime_key_inject).
     * Semântica de substituição/anexo varia por TV/app — ver
     * TvRemoteProtocol.remoteImeBatchEdit.
     */
    fun sendText(text: String): Boolean {
        if (text.isEmpty()) return false
        val imeCounter = imeCounterFromKeyInject ?: imeCounterFromBatchEdit
        val fieldCounter = fieldCounterFromKeyInject ?: fieldCounterFromBatchEdit
        return enqueueOrWrite(
            TvRemoteProtocol.remoteImeBatchEdit(imeCounter, fieldCounter, text)
        )
    }

    /**
     * Abre um app na TV. Aceita deep link (ex.: "https://www.youtube.com",
     * "netflix://", "https://www.netflix.com/title",
     * "https://app.primevideo.com") enviado como está, ou um package id
     * sem esquema (ex.: "com.netflix.ninja"), que vira
     * "market://launch?id=<package>" como na referência — atenção: há
     * relatos de TVs que recusam o market:// e derrubam a conexão, então
     * prefira deep link quando houver.
     */
    fun launchAppLink(appLink: String): Boolean {
        val link = if (appLink.contains("://")) {
            appLink
        } else {
            "market://launch?id=$appLink"
        }
        return enqueueOrWrite(TvRemoteProtocol.remoteAppLinkLaunchRequest(link))
    }

    fun disconnect() {
        // Chamável da main thread: só invalida a sessão e fecha o socket
        // (fechar fora do lock; nenhuma escrita acontece aqui).
        synchronized(lock) { sessionId++ }
        pairingCodeLatch?.countDown()
        closeSocket()
        setState(TvConnectionState.DISCONNECTED)
    }

    // ---- internos ----------------------------------------------------------

    private fun beginSession(): Int {
        val session: Int
        val oldSocket: javax.net.ssl.SSLSocket?
        synchronized(lock) {
            sessionId++
            session = sessionId
            oldSocket = socket
            socket = null
            output = null
            ready = false
            isConnected = false
            pendingWrites.clear()
            leftoverFrames.clear()
            imeCounterFromKeyInject = null
            fieldCounterFromKeyInject = null
            imeCounterFromBatchEdit = 0
            fieldCounterFromBatchEdit = 0
        }
        try { oldSocket?.close() } catch (_: Exception) { }
        return session
    }

    private fun openTlsSocket(
        host: String,
        port: Int,
        identity: TvIdentity,
        trustManager: CapturingTrustManager
    ): javax.net.ssl.SSLSocket {
        val sslContext = TvCertificate.sslContext(identity, trustManager)
        val sslSocket = sslContext.socketFactory.createSocket()
            as javax.net.ssl.SSLSocket
        sslSocket.connect(java.net.InetSocketAddress(host, port), 10_000)
        sslSocket.startHandshake()
        return sslSocket
    }

    private fun readFrame(
        input: java.io.InputStream,
        decoder: TvRemoteProtocol.FrameDecoder
    ): ByteArray? {
        // Um read pode trazer vários frames; o excedente fica guardado
        // para a próxima chamada em vez de se perder.
        synchronized(lock) {
            if (leftoverFrames.isNotEmpty()) return leftoverFrames.removeFirst()
        }
        val chunk = ByteArray(8192)
        while (true) {
            val read = input.read(chunk)
            if (read < 0) return null
            if (read > 0) {
                val frames = decoder.feed(chunk.copyOf(read))
                if (frames.isNotEmpty()) {
                    synchronized(lock) { leftoverFrames.addAll(frames.drop(1)) }
                    return frames.first()
                }
            }
        }
    }

    private val leftoverFrames = ArrayDeque<ByteArray>()

    private fun enqueueOrWrite(payload: ByteArray): Boolean {
        // Só enfileira (nunca escreve): seguro chamar da main thread.
        val item: TvWrite?
        synchronized(lock) {
            if (state != TvConnectionState.CONNECTING && state != TvConnectionState.CONNECTED) {
                return false
            }
            val out = output
            item = if (ready && out != null) {
                TvWrite(sessionId, out, payload)
            } else if (state == TvConnectionState.CONNECTED && out == null) {
                return false
            } else {
                if (pendingWrites.size < 64) pendingWrites += payload
                null
            }
        }
        if (item != null) {
            ensureWriter()
            writeQueue.offer(item)
        }
        return true
    }

    /** Handshake/ping: também só enfileira, preservando a ordem. */
    private fun writeFramed(payload: ByteArray) {
        val item = synchronized(lock) {
            val out = output ?: throw IllegalStateException("sem conexão com a TV")
            TvWrite(sessionId, out, payload)
        }
        ensureWriter()
        writeQueue.offer(item)
    }

    private fun closeSocket() {
        val oldSocket: javax.net.ssl.SSLSocket?
        synchronized(lock) {
            oldSocket = socket
            socket = null
            output = null
            ready = false
            isConnected = false
            pendingWrites.clear()
            leftoverFrames.clear()
        }
        // Fechar fora do lock: a thread escritora/leitora pode estar
        // bloqueada no socket e o close é o que a acorda.
        try { oldSocket?.close() } catch (_: Exception) { }
    }

}

/**
 * Descoberta NSD de TVs Android TV (_androidtvremote2._tcp).
 * [onFound] recebe (nome, host, porta anunciada — normalmente 6466) e
 * pode ser chamado várias vezes (mesma TV de novo, TVs diferentes);
 * a UI deduplica por host. Callbacks vêm de threads do sistema.
 * Ver nota de permissões no topo desta seção.
 */
class TvDiscovery(
    context: Context,
    private val onFound: (name: String, host: String, port: Int) -> Unit,
    private val onError: (String) -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val nsdManager =
        appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private var multicastLock: WifiManager.MulticastLock? = null
    private var discovering = false
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    private val discoveryListener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String?) = Unit

        override fun onDiscoveryStopped(serviceType: String?) = Unit

        override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {
            discovering = false
            try { onError("descoberta NSD falhou ao iniciar (código $errorCode)") } catch (_: Exception) { }
        }

        override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit

        override fun onServiceFound(serviceInfo: NsdServiceInfo?) {
            if (serviceInfo == null) return
            synchronized(resolveQueue) {
                resolveQueue.addLast(serviceInfo)
                resolveNextLocked()
            }
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo?) = Unit
    }

    // Antes do Android 14 só uma resolução NSD por vez é confiável;
    // serializamos as resoluções numa fila simples.
    @Suppress("DEPRECATION")
    private fun resolveNextLocked() {
        if (resolving) return
        val next = resolveQueue.removeFirstOrNull() ?: return
        resolving = true
        val manager = nsdManager
        if (manager == null) {
            resolving = false
            return
        }
        manager.resolveService(next, object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
                synchronized(resolveQueue) {
                    resolving = false
                    resolveNextLocked()
                }
            }

            override fun onServiceResolved(serviceInfo: NsdServiceInfo?) {
                synchronized(resolveQueue) {
                    resolving = false
                    resolveNextLocked()
                }
                val host = serviceInfo?.host?.hostAddress ?: return
                try { onFound(serviceInfo.serviceName ?: host, host, serviceInfo.port) } catch (_: Exception) { }
            }
        })
    }

    fun start() {
        val manager = nsdManager
        if (manager == null) {
            try { onError("NSD não disponível neste aparelho") } catch (_: Exception) { }
            return
        }
        if (discovering) return
        try {
            val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            multicastLock = wifi?.createMulticastLock("nexa-tv-discovery")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
            // Sem CHANGE_WIFI_MULTICAST_STATE o lock falha; a descoberta
            // NSD do sistema ainda pode funcionar sem ele.
            multicastLock = null
        }
        discovering = true
        try {
            manager.discoverServices(
                "_androidtvremote2._tcp", NsdManager.PROTOCOL_DNS_SD, discoveryListener
            )
        } catch (e: Exception) {
            discovering = false
            try { onError(e.message ?: "descoberta NSD falhou") } catch (_: Exception) { }
        }
    }

    fun stop() {
        if (discovering) {
            discovering = false
            try {
                nsdManager?.stopServiceDiscovery(discoveryListener)
            } catch (_: Exception) {
            }
        }
        synchronized(resolveQueue) {
            resolveQueue.clear()
            resolving = false
        }
        try {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        } catch (_: Exception) {
        }
        multicastLock = null
    }
}
