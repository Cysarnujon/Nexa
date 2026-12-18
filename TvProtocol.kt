package com.nexus.nexa

// ---------------------------------------------------------------------------
// Android TV Remote v2 — camada de protocolo pura (sem Android).
//
// Referência: tronikos/androidtvremote2 (pareamento na porta 6467, controle
// na 6466, ambos TLS mútuo; framing = varint de comprimento + protobuf).
// Aqui só há bytes: varint, framing, builders/parsers protobuf mínimos
// (sem dependência de protobuf) e o cálculo do secret de pareamento.
// O cliente Android (TLS, certificado, NSD) vive em TvClient.kt
// (TvRemoteClient / TvCertificate / TvDiscovery). Reaproveitado do
// código de controle de TV já validado em aparelho, para o Nexa.
// ---------------------------------------------------------------------------

object TvRemoteProtocol {
    const val PAIRING_PORT = 6467
    const val CONTROL_PORT = 6466

    // Features (bitmask do remote_configure.code1 / remote_set_active.active).
    const val FEATURE_PING = 1
    const val FEATURE_KEY = 2
    const val FEATURE_IME = 4
    const val FEATURE_POWER = 32
    const val FEATURE_VOLUME = 64
    const val FEATURE_APP_LINK = 512

    /** 611 = PING|KEY|POWER|VOLUME|APP_LINK (sem IME), como na referência. */
    const val FEATURES_BASE = 611

    /**
     * 615 = 611|IME. É o que anunciamos: sem o bit IME a TV não manda
     * remote_ime_key_inject (app atual / estado do campo de texto) e o
     * sendText via remote_ime_batch_edit fica sem counters confiáveis.
     * A referência faz o mesmo quando enable_ime=true (padrão dela) e
     * depois intersecta com o que a TV anuncia (623/639 nas TVs reais,
     * que incluem IME). Ver TvRemoteClient: activeFeatures =
     * FEATURES_WITH_IME and featuresDaTv.
     */
    const val FEATURES_WITH_IME = 615

    // RemoteDirection
    const val DIRECTION_START_LONG = 1
    const val DIRECTION_END_LONG = 2
    const val DIRECTION_SHORT = 3

    // ---- varint / framing -------------------------------------------------

    fun encodeVarint(value: Long): ByteArray {
        var v = value
        val out = ArrayList<Byte>(10)
        while (true) {
            val b = (v and 0x7F).toInt()
            v = v ushr 7
            if (v == 0L) {
                out.add(b.toByte())
                break
            }
            out.add((b or 0x80).toByte())
        }
        return ByteArray(out.size) { out[it] }
    }

    /**
     * Decodifica um varint a partir de [offset].
     * Retorna (valor, próximoOffset) ou null se os bytes acabaram no meio.
     */
    fun decodeVarint(bytes: ByteArray, offset: Int = 0): Pair<Long, Int>? {
        var result = 0L
        var shift = 0
        var i = offset
        while (i < bytes.size && shift < 64) {
            val b = bytes[i].toInt() and 0xFF
            i++
            result = result or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return result to i
            shift += 7
        }
        return null
    }

    /** Framing do protocolo: varint(comprimento) + payload protobuf. */
    fun frame(payload: ByteArray): ByteArray = encodeVarint(payload.size.toLong()) + payload

    /**
     * Decodificador incremental de frames (o socket pode entregar uma
     * mensagem partida ou várias juntas). Não é thread-safe: usar de uma
     * thread só (a de leitura do cliente).
     */
    class FrameDecoder(private val maxPayloadBytes: Int = 1_048_576) {
        private var buffer = ByteArray(0)

        fun feed(chunk: ByteArray): List<ByteArray> {
            if (chunk.isNotEmpty()) buffer += chunk
            val messages = ArrayList<ByteArray>()
            while (true) {
                val (length, headerBytes) = decodeVarint(buffer, 0) ?: break
                require(length in 0..maxPayloadBytes) { "frame grande demais: $length" }
                val total = headerBytes + length.toInt()
                if (buffer.size < total) break
                messages += buffer.copyOfRange(headerBytes, total)
                buffer = buffer.copyOfRange(total, buffer.size)
            }
            return messages
        }

        fun reset() {
            buffer = ByteArray(0)
        }
    }

    // ---- protobuf mínimo --------------------------------------------------

    data class ProtoField(
        val number: Int,
        val wireType: Int,
        val varintValue: Long = 0L,
        val bytesValue: ByteArray? = null
    ) {
        fun asString(): String = bytesValue?.toString(Charsets.UTF_8) ?: ""
        fun asFields(): List<ProtoField> = parseFields(bytesValue ?: ByteArray(0))
        fun asBoolean(): Boolean = varintValue != 0L
    }

    fun parseFields(bytes: ByteArray): List<ProtoField> {
        val fields = ArrayList<ProtoField>()
        var offset = 0
        while (offset < bytes.size) {
            val (tag, afterTag) = decodeVarint(bytes, offset)
                ?: throw IllegalArgumentException("tag protobuf truncada")
            offset = afterTag
            val number = (tag ushr 3).toInt()
            val wireType = (tag and 0x7).toInt()
            require(number > 0) { "número de campo protobuf inválido: $number" }
            when (wireType) {
                0 -> {
                    val (value, next) = decodeVarint(bytes, offset)
                        ?: throw IllegalArgumentException("varint truncado no campo $number")
                    offset = next
                    fields += ProtoField(number, wireType, varintValue = value)
                }
                1 -> {
                    require(offset + 8 <= bytes.size) { "fixed64 truncado no campo $number" }
                    fields += ProtoField(
                        number, wireType,
                        bytesValue = bytes.copyOfRange(offset, offset + 8)
                    )
                    offset += 8
                }
                2 -> {
                    val (length, afterLength) = decodeVarint(bytes, offset)
                        ?: throw IllegalArgumentException("comprimento truncado no campo $number")
                    offset = afterLength
                    require(length >= 0 && offset + length <= bytes.size) {
                        "campo $number truncado (len=$length)"
                    }
                    fields += ProtoField(
                        number, wireType,
                        bytesValue = bytes.copyOfRange(offset, offset + length.toInt())
                    )
                    offset += length.toInt()
                }
                5 -> {
                    require(offset + 4 <= bytes.size) { "fixed32 truncado no campo $number" }
                    fields += ProtoField(
                        number, wireType,
                        bytesValue = bytes.copyOfRange(offset, offset + 4)
                    )
                    offset += 4
                }
                else -> throw IllegalArgumentException("wire type não suportado: $wireType")
            }
        }
        return fields
    }

    fun varintField(number: Int, value: Long): ByteArray =
        encodeVarint((number.toLong() shl 3) or 0L) + encodeVarint(value)

    fun bytesField(number: Int, value: ByteArray): ByteArray =
        encodeVarint((number.toLong() shl 3) or 2L) + encodeVarint(value.size.toLong()) + value

    fun stringField(number: Int, value: String): ByteArray =
        bytesField(number, value.toByteArray(Charsets.UTF_8))

    fun messageField(number: Int, message: ByteArray): ByteArray = bytesField(number, message)

    private fun List<ProtoField>.first(number: Int): ProtoField? =
        firstOrNull { it.number == number }

    private fun List<ProtoField>.long(number: Int, default: Long = 0L): Long =
        first(number)?.varintValue ?: default

    private fun List<ProtoField>.int(number: Int, default: Int = 0): Int =
        long(number, default.toLong()).toInt()

    private fun List<ProtoField>.string(number: Int): String = first(number)?.asString() ?: ""

    private fun List<ProtoField>.subFields(number: Int): List<ProtoField> =
        first(number)?.asFields() ?: emptyList()

    // ---- pareamento (porta 6467) ------------------------------------------
    // OuterMessage: protocol_version=1 (=2), status=2 (=200 OK) e um de:
    // pairing_request=10, pairing_request_ack=11, pairing_option=20,
    // pairing_configuration=30, pairing_configuration_ack=31,
    // pairing_secret=40, pairing_secret_ack=41.

    const val PAIRING_REQUEST = 10
    const val PAIRING_REQUEST_ACK = 11
    const val PAIRING_OPTION = 20
    const val PAIRING_CONFIGURATION = 30
    const val PAIRING_CONFIGURATION_ACK = 31
    const val PAIRING_SECRET = 40
    const val PAIRING_SECRET_ACK = 41

    private fun outerMessage(fieldNumber: Int, inner: ByteArray): ByteArray =
        varintField(1, 2) + varintField(2, 200) + messageField(fieldNumber, inner)

    fun pairingRequest(clientName: String, serviceName: String = "atvremote"): ByteArray =
        outerMessage(
            PAIRING_REQUEST,
            stringField(1, serviceName) + stringField(2, clientName)
        )

    /** Encoding HEX (type=3) de 6 símbolos; preferred_role=1 (INPUT). */
    fun pairingOptions(): ByteArray {
        val encoding = varintField(1, 3) + varintField(2, 6)
        return outerMessage(
            PAIRING_OPTION,
            messageField(1, encoding) + varintField(3, 1)
        )
    }

    fun pairingConfiguration(): ByteArray {
        val encoding = varintField(1, 3) + varintField(2, 6)
        return outerMessage(
            PAIRING_CONFIGURATION,
            messageField(1, encoding) + varintField(2, 1)
        )
    }

    fun pairingSecretMessage(secret: ByteArray): ByteArray =
        outerMessage(PAIRING_SECRET, bytesField(1, secret))

    data class PairingMessage(
        val protocolVersion: Int,
        /** 200 = OK; qualquer outro valor presente é erro da TV. */
        val status: Int,
        /** Número do campo da mensagem interna (10/11/20/30/31/40/41), -1 se nenhum. */
        val kind: Int,
        val fields: List<ProtoField>
    )

    fun parsePairingMessage(payload: ByteArray): PairingMessage {
        val fields = parseFields(payload)
        val kind = fields.firstOrNull {
            it.number in intArrayOf(
                PAIRING_REQUEST, PAIRING_REQUEST_ACK, PAIRING_OPTION,
                PAIRING_CONFIGURATION, PAIRING_CONFIGURATION_ACK,
                PAIRING_SECRET, PAIRING_SECRET_ACK
            )
        }?.number ?: -1
        return PairingMessage(
            protocolVersion = fields.int(1),
            status = fields.int(2),
            kind = kind,
            fields = fields
        )
    }

    // ---- secret de pareamento ---------------------------------------------
    // SHA-256(modulusCliente || exponentCliente || modulusServidor ||
    //         exponentServidor || bytesHex(código[2..]))
    // O primeiro byte do hash tem de ser o valor hex dos 2 primeiros
    // caracteres do código de 6 hex mostrado na TV; se não bater, o
    // código está errado e nada deve ser enviado.

    fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02X".format(it.toInt() and 0xFF) }

    fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim().uppercase()
        require(clean.length % 2 == 0 && clean.all { it in '0'..'9' || it in 'A'..'F' }) {
            "hex inválido: $hex"
        }
        return ByteArray(clean.length / 2) {
            clean.substring(it * 2, it * 2 + 2).toInt(16).toByte()
        }
    }

    /**
     * Bytes big-endian sem sinal no formato da referência Python
     * (bytes.fromhex(f"{valor:X}") com "0" à esquerda se o hex for ímpar).
     * Ex.: exponent 65537 (0x10001) -> 01 00 01.
     */
    fun rsaUnsignedBytes(value: java.math.BigInteger): ByteArray {
        require(value.signum() >= 0) { "valor RSA negativo" }
        var hex = value.toString(16).uppercase()
        if (hex.length % 2 == 1) hex = "0$hex"
        return hexToBytes(hex)
    }

    /** Normaliza o código digitado: maiúsculas, sem espaços/hífens. */
    fun normalizePairingCode(code: String): String =
        code.trim().uppercase().filter { it != ' ' && it != '-' }

    /**
     * Calcula e valida o secret. Lança IllegalArgumentException se o
     * código não for 6 hex ou se o primeiro byte do hash não conferir
     * com os 2 primeiros caracteres (código errado).
     */
    fun pairingSecret(
        clientModulus: ByteArray,
        clientExponent: ByteArray,
        serverModulus: ByteArray,
        serverExponent: ByteArray,
        code: String
    ): ByteArray {
        val normalized = normalizePairingCode(code)
        require(normalized.length == 6) { "código de pareamento deve ter 6 caracteres hex" }
        val expectedFirstByte = normalized.substring(0, 2).toIntOrNull(16)
            ?: throw IllegalArgumentException("código de pareamento não é hex")
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        digest.update(clientModulus)
        digest.update(clientExponent)
        digest.update(serverModulus)
        digest.update(serverExponent)
        digest.update(hexToBytes(normalized.substring(2)))
        val secret = digest.digest()
        require((secret[0].toInt() and 0xFF) == expectedFirstByte) {
            "código de pareamento incorreto"
        }
        return secret
    }

    fun pairingSecretOrNull(
        clientModulus: ByteArray,
        clientExponent: ByteArray,
        serverModulus: ByteArray,
        serverExponent: ByteArray,
        code: String
    ): ByteArray? = try {
        pairingSecret(clientModulus, clientExponent, serverModulus, serverExponent, code)
    } catch (e: IllegalArgumentException) {
        null
    }

    // ---- controle (porta 6466) --------------------------------------------
    // RemoteMessage: remote_configure=1, remote_set_active=2,
    // remote_ping_request=8, remote_ping_response=9, remote_key_inject=10,
    // remote_ime_key_inject=20, remote_ime_batch_edit=21, remote_start=40,
    // remote_set_volume_level=50, remote_app_link_launch_request=90.

    fun remoteConfigure(
        features: Int,
        model: String,
        vendor: String,
        packageName: String,
        appVersion: String
    ): ByteArray {
        val deviceInfo = stringField(1, model) + stringField(2, vendor) +
            varintField(3, 1) + stringField(4, "1") +
            stringField(5, packageName) + stringField(6, appVersion)
        return messageField(1, varintField(1, features.toLong()) + messageField(2, deviceInfo))
    }

    fun remoteSetActive(features: Int): ByteArray =
        messageField(2, varintField(1, features.toLong()))

    fun remotePingResponse(val1: Long): ByteArray =
        messageField(9, varintField(1, val1))

    /** keyCode = KEYCODE_* do Android (ex.: 19 cima, 23 OK, 4 voltar, 26 power). */
    fun remoteKeyInject(keyCode: Int, direction: Int = DIRECTION_SHORT): ByteArray =
        messageField(10, varintField(1, keyCode.toLong()) + varintField(2, direction.toLong()))

    /**
     * Texto via IME, semântica da referência (tronikos send_text):
     * um edit_info{insert=1, text_field_status{start=end=len(texto)-1,
     * value=texto}}. Na prática algumas TVs/apps substituem o campo e
     * outras anexam (issue #32 da referência) — não há como escolher
     * pelo protocolo; para experimentar outra faixa use a sobrecarga
     * com start/end explícitos.
     */
    fun remoteImeBatchEdit(imeCounter: Int, fieldCounter: Int, text: String): ByteArray {
        require(text.isNotEmpty()) { "texto vazio" }
        return remoteImeBatchEdit(
            imeCounter = imeCounter,
            fieldCounter = fieldCounter,
            start = text.length - 1,
            end = text.length - 1,
            value = text,
            insert = 1
        )
    }

    fun remoteImeBatchEdit(
        imeCounter: Int,
        fieldCounter: Int,
        start: Int,
        end: Int,
        value: String,
        insert: Int = 1
    ): ByteArray {
        val imeObject = varintField(1, start.toLong()) + varintField(2, end.toLong()) +
            stringField(3, value)
        val editInfo = varintField(1, insert.toLong()) + messageField(2, imeObject)
        val batchEdit = varintField(1, imeCounter.toLong()) +
            varintField(2, fieldCounter.toLong()) + messageField(3, editInfo)
        return messageField(21, batchEdit)
    }

    fun remoteAppLinkLaunchRequest(appLink: String): ByteArray =
        messageField(90, stringField(1, appLink))

    enum class RemoteEventType {
        CONFIGURE, SET_ACTIVE, PING_REQUEST, IME_KEY_INJECT, IME_BATCH_EDIT,
        START, VOLUME, OTHER
    }

    data class RemoteEvent(
        val type: RemoteEventType,
        /** Número do campo RemoteMessage recebido (1, 2, 8, 20, 21, 40, 50...). */
        val fieldNumber: Int,
        val features: Int = 0,
        val deviceModel: String = "",
        val deviceVendor: String = "",
        val deviceAppVersion: String = "",
        val pingVal1: Long = 0L,
        val started: Boolean = false,
        val volumeLevel: Int = 0,
        val volumeMax: Int = 0,
        val volumeMuted: Boolean = false,
        val imeCounter: Int = 0,
        val fieldCounter: Int = 0,
        val currentApp: String = "",
        val textFieldValue: String = "",
        val fields: List<ProtoField> = emptyList()
    )

    fun parseRemoteMessage(payload: ByteArray): RemoteEvent {
        val fields = parseFields(payload)
        val top = fields.firstOrNull()
            ?: return RemoteEvent(RemoteEventType.OTHER, -1, fields = fields)
        val inner = if (top.wireType == 2) top.asFields() else emptyList()
        return when (top.number) {
            1 -> {
                val deviceInfo = inner.subFields(2)
                RemoteEvent(
                    type = RemoteEventType.CONFIGURE,
                    fieldNumber = 1,
                    features = inner.int(1),
                    deviceModel = deviceInfo.string(1),
                    deviceVendor = deviceInfo.string(2),
                    deviceAppVersion = deviceInfo.string(6),
                    fields = fields
                )
            }
            2 -> RemoteEvent(
                type = RemoteEventType.SET_ACTIVE,
                fieldNumber = 2,
                features = inner.int(1),
                fields = fields
            )
            8 -> RemoteEvent(
                type = RemoteEventType.PING_REQUEST,
                fieldNumber = 8,
                pingVal1 = inner.long(1),
                fields = fields
            )
            20 -> {
                // remote_ime_key_inject{app_info=1{counter=1, app_package=12},
                // text_field_status=2{counter_field=1, value=2}} — é daqui
                // que vêm os counters vivos para o batch_edit.
                val appInfo = inner.subFields(1)
                val textField = inner.subFields(2)
                RemoteEvent(
                    type = RemoteEventType.IME_KEY_INJECT,
                    fieldNumber = 20,
                    imeCounter = appInfo.int(1),
                    fieldCounter = textField.int(1),
                    currentApp = appInfo.string(12),
                    textFieldValue = textField.string(2),
                    fields = fields
                )
            }
            21 -> {
                // remote_ime_batch_edit{ime_counter=1, field_counter=2,
                // edit_info=3 repeated{insert=1, text_field_status=2{value=3}}}
                val lastEdit = inner.filter { it.number == 3 }.lastOrNull()?.asFields()
                    ?: emptyList()
                val imeObject = lastEdit.subFields(2)
                RemoteEvent(
                    type = RemoteEventType.IME_BATCH_EDIT,
                    fieldNumber = 21,
                    imeCounter = inner.int(1),
                    fieldCounter = inner.int(2),
                    textFieldValue = imeObject.string(3),
                    fields = fields
                )
            }
            40 -> RemoteEvent(
                type = RemoteEventType.START,
                fieldNumber = 40,
                started = inner.first(1)?.asBoolean() ?: false,
                fields = fields
            )
            50 -> RemoteEvent(
                // RemoteSetVolumeLevel: volume_max=6, volume_level=7, volume_muted=8.
                type = RemoteEventType.VOLUME,
                fieldNumber = 50,
                volumeMax = inner.int(6),
                volumeLevel = inner.int(7),
                volumeMuted = inner.first(8)?.asBoolean() ?: false,
                fields = fields
            )
            else -> RemoteEvent(RemoteEventType.OTHER, top.number, fields = fields)
        }
    }
}
