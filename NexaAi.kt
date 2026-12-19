package com.nexus.nexa

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Reserva de IA (Gemini) com a chave do próprio Fernando.
 *
 * Desenho combinado desde o início do Nexa: a base é regra local,
 * rápida e offline; a IA só entra quando o parser NÃO entende a frase
 * (ou quando ele pede explicitamente "pergunta pra IA ..."). A chave é
 * dele, criada no Google AI Studio, colada uma vez na aba
 * Acessibilidade e guardada só neste aparelho, criptografada com uma
 * chave do AndroidKeyStore (sem dependência nova). Nada é embutido no
 * APK: chave dentro de APK qualquer um extrai desmontando o app.
 *
 * Modelo/endpoint conferidos na documentação pública em 2026-12-19:
 * POST https://generativelanguage.googleapis.com/v1beta/models/
 * gemini-3.5-flash-lite:generateContent com header x-goog-api-key.
 * Flash-Lite é o modelo do plano gratuito com limite mais folgado.
 * Aviso de privacidade (também na tela): no plano gratuito o Google
 * pode usar o conteúdo enviado para melhorar os produtos dele; por
 * isso só a frase não entendida (ou a pergunta explícita) sai do
 * aparelho, com contexto mínimo, e frase com cara de segredo
 * (senha/token/cartão/CPF) nem é enviada.
 */

// ---------------------------------------------------------------- lógica pura

/** Resultado já interpretado do que o modelo devolveu. */
sealed class NexaAiResult {
    /** Frase canônica executável pelo executor normal do Nexa. */
    data class Command(val phrase: String) : NexaAiResult()
    /** Resposta curta para falar em pt-BR. */
    data class Answer(val text: String) : NexaAiResult()
    /** Modelo respondeu algo que não dá para usar com segurança. */
    object Invalid : NexaAiResult()
}

object NexaAiLogic {

    const val MODEL = "gemini-3.5-flash-lite"
    const val ENDPOINT =
        "https://generativelanguage.googleapis.com/v1beta/models/$MODEL:generateContent"

    /**
     * A IA só é chamada se estiver ligada, com chave, e a frase tiver
     * caído no Unknown do parser — ou se o pedido foi explícito
     * ("pergunta pra IA ..."), que força a IA mesmo que a frase
     * parecesse um comando conhecido.
     */
    fun shouldCall(
        enabled: Boolean,
        hasKey: Boolean,
        parserUnderstood: Boolean,
        explicit: Boolean
    ): Boolean = enabled && hasKey && (explicit || !parserUnderstood)

    /**
     * Frase com cara de segredo nunca sai do aparelho, nem para a IA:
     * melhor cair nas não entendidas do que vazar senha/token.
     */
    fun looksSensitive(phrase: String): Boolean {
        val text = CommandParser.normalize(phrase)
        val markers = listOf(
            "senha", "password", "token", "chave api", "api key",
            "cartao de credito", "numero do cartao", "cpf", "cnpj",
            "codigo de seguranca", "cvv", "pin do banco"
        )
        if (markers.any { it in text }) return true
        // Sequência longa de dígitos (cartão/CPF/telefone completo).
        val digits = phrase.count { it.isDigit() }
        return digits >= 11 && phrase.count { it.isLetter() } < 12
    }

    /**
     * Interpreta o JSON estrito pedido ao modelo:
     * {"tipo":"comando","comando":"liga a lanterna"} ou
     * {"tipo":"resposta","resposta":"..."}. Aceita cerca de markdown e
     * texto em volta (extrai o primeiro objeto), mas valida tamanho e
     * barra comando sensível/destrutivo vindo da IA — ela sugere, quem
     * executa é o executor normal, e ação que mexe com outra pessoa ou
     * apaga coisa continua exigindo a frase direta do Fernando.
     */
    fun parseModelJson(raw: String?): NexaAiResult {
        if (raw.isNullOrBlank()) return NexaAiResult.Invalid
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return NexaAiResult.Invalid
        val json = raw.substring(start, end + 1)
        val type = jsonString(json, "tipo")?.lowercase(Locale.ROOT)?.trim()
        val command = jsonString(json, "comando")?.trim()
        val answer = jsonString(json, "resposta")?.trim()
        return when {
            type == "comando" && !command.isNullOrBlank() -> {
                val clean = command.take(160)
                if (isBlockedCommand(clean)) NexaAiResult.Invalid
                else NexaAiResult.Command(clean)
            }
            type == "resposta" && !answer.isNullOrBlank() ->
                NexaAiResult.Answer(answer.take(600))
            // Sem "tipo" mas com um dos campos: aproveita o que veio.
            !command.isNullOrBlank() && answer.isNullOrBlank() -> {
                val clean = command.take(160)
                if (isBlockedCommand(clean)) NexaAiResult.Invalid
                else NexaAiResult.Command(clean)
            }
            !answer.isNullOrBlank() -> NexaAiResult.Answer(answer.take(600))
            else -> NexaAiResult.Invalid
        }
    }

    /** Comando que a IA não pode disparar sozinha. */
    fun isBlockedCommand(phrase: String): Boolean {
        val text = CommandParser.normalize(phrase)
        val blocked = listOf(
            "desinstala", "desinstalar", "apaga tudo", "apagar tudo",
            "esquece tudo", "manda sms", "manda mensagem",
            "manda whatsapp", "envia mensagem", "liga para", "liga pra",
            "faz ligacao", "compartilha"
        )
        return blocked.any { text.startsWith(it) || " $it" in text }
    }

    /** Extrai o valor string de "chave" de um JSON simples, com escapes. */
    fun jsonString(json: String, key: String): String? {
        val pattern = Regex("\"" + Regex.escape(key) + "\"\\s*:\\s*\"")
        val match = pattern.find(json) ?: return null
        val sb = StringBuilder()
        var i = match.range.last + 1
        while (i < json.length) {
            val ch = json[i]
            when {
                ch == '\\' && i + 1 < json.length -> {
                    when (val esc = json[i + 1]) {
                        'n' -> { sb.append('\n'); i += 2 }
                        't' -> { sb.append('\t'); i += 2 }
                        'r' -> { sb.append('\r'); i += 2 }
                        'u' -> {
                            val hex = json.substring(i + 2, minOf(i + 6, json.length))
                            val code = hex.toIntOrNull(16)
                            if (code != null) sb.append(code.toChar()) else sb.append('?')
                            i += 6
                        }
                        else -> { sb.append(esc); i += 2 }
                    }
                }
                ch == '"' -> return sb.toString()
                else -> { sb.append(ch); i++ }
            }
        }
        return null
    }

    /** Chave mascarada para mostrar na tela: só começo e fim. */
    fun maskKey(key: String): String {
        val clean = key.trim()
        if (clean.length <= 8) return "••••"
        return clean.take(4) + "…" + clean.takeLast(4)
    }

    /** Prompt do sistema: JSON estrito, comandos conhecidos, pt-BR curto. */
    fun buildSystemPrompt(
        commandPhrases: List<String>,
        memorySummary: String?,
        recentHistory: List<Pair<String, String>>
    ): String {
        val sb = StringBuilder()
        sb.append(
            "Você é a reserva de IA do Nexa, assistente pessoal Android " +
                "em português brasileiro. O usuário falou uma frase que " +
                "as regras locais não entenderam, ou pediu explicitamente " +
                "para você pensar.\n" +
                "Responda SOMENTE com um objeto JSON, sem markdown:\n" +
                "{\"tipo\":\"comando\",\"comando\":\"<frase>\"} se a frase " +
                "for um pedido executável usando um dos comandos abaixo " +
                "(pode completar parâmetros, ex.: \"alarme para as 7 e meia\");\n" +
                "{\"tipo\":\"resposta\",\"resposta\":\"<texto curto>\"} se " +
                "for pergunta ou conversa — resposta em pt-BR, no máximo " +
                "3 frases curtas, feita para ser falada em voz alta.\n" +
                "Nunca invente comando fora da lista. Nunca peça senha, " +
                "token ou dado sensível. Se não souber, diga isso na resposta.\n"
        )
        if (commandPhrases.isNotEmpty()) {
            sb.append("\nComandos que o Nexa sabe executar (frases de exemplo):\n")
            sb.append(commandPhrases.take(160).joinToString("; "))
            sb.append("\n")
        }
        if (!memorySummary.isNullOrBlank()) {
            sb.append("\nMemória do usuário (só neste aparelho, use se ajudar):\n")
            sb.append(memorySummary.take(800)).append("\n")
        }
        if (recentHistory.isNotEmpty()) {
            sb.append("\nConversa recente:\n")
            for ((heard, answer) in recentHistory.take(4)) {
                sb.append("Usuário: ").append(heard.take(160)).append("\n")
                sb.append("Nexa: ").append(answer.take(200)).append("\n")
            }
        }
        return sb.toString()
    }
}

// ---------------------------------------------------------------- armazenamento

/**
 * Chave + liga/desliga + contador do dia, só neste aparelho.
 * A chave fica criptografada (AES-GCM) com chave do AndroidKeyStore,
 * que nunca sai do hardware/software seguro do aparelho; nas prefs
 * só vão IV + texto cifrado em base64.
 */
object NexaAiStore {

    private const val PREFS = "nexa_ia"
    private const val KEY_ENABLED = "ia_ligada"
    private const val KEY_IV = "chave_iv"
    private const val KEY_CIPHER = "chave_cifrada"
    private const val KEY_DAY = "contador_dia"
    private const val KEY_COUNT = "contador_chamadas"
    private const val KEY_ALIAS = "nexa_ia_chave"
    private val lock = Any()

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = synchronized(lock) {
        // Desligada até colar a chave: sem chave, nunca chama.
        prefs(context).getBoolean(KEY_ENABLED, false) && hasKey(context)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        synchronized(lock) {
            prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        }
    }

    fun hasKey(context: Context): Boolean = synchronized(lock) {
        prefs(context).contains(KEY_CIPHER)
    }

    /** Guarda a chave criptografada. Retorna false se o KeyStore falhar. */
    fun saveKey(context: Context, key: String): Boolean = synchronized(lock) {
        val clean = key.trim()
        if (clean.isEmpty()) return false
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey())
            val encrypted = cipher.doFinal(clean.toByteArray(Charsets.UTF_8))
            prefs(context).edit()
                .putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                .putString(KEY_CIPHER, Base64.encodeToString(encrypted, Base64.NO_WRAP))
                // Colar a chave liga a reserva (ele pode desligar depois).
                .putBoolean(KEY_ENABLED, true)
                .apply()
            true
        } catch (_: Exception) {
            false
        }
    }

    fun readKey(context: Context): String? = synchronized(lock) {
        val p = prefs(context)
        val iv = p.getString(KEY_IV, null) ?: return null
        val cipherText = p.getString(KEY_CIPHER, null) ?: return null
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE, secretKey(),
                GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP))
            )
            String(
                cipher.doFinal(Base64.decode(cipherText, Base64.NO_WRAP)),
                Charsets.UTF_8
            )
        } catch (_: Exception) {
            null
        }
    }

    fun maskedKey(context: Context): String? =
        readKey(context)?.let { NexaAiLogic.maskKey(it) }

    fun clearKey(context: Context) {
        synchronized(lock) {
            prefs(context).edit()
                .remove(KEY_IV).remove(KEY_CIPHER)
                .putBoolean(KEY_ENABLED, false)
                .apply()
        }
    }

    private fun today(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())

    /** Chamadas feitas hoje (zera sozinho ao virar o dia). */
    fun callsToday(context: Context): Int = synchronized(lock) {
        val p = prefs(context)
        if (p.getString(KEY_DAY, null) != today()) 0
        else p.getInt(KEY_COUNT, 0)
    }

    fun registerCall(context: Context) {
        synchronized(lock) {
            val p = prefs(context)
            val count = if (p.getString(KEY_DAY, null) == today()) {
                p.getInt(KEY_COUNT, 0)
            } else {
                0
            }
            p.edit().putString(KEY_DAY, today())
                .putInt(KEY_COUNT, count + 1).apply()
        }
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let {
            return it.secretKey
        }
        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore"
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }
}

// ---------------------------------------------------------------- cliente Gemini

sealed class NexaAiCall {
    data class Ok(val result: NexaAiResult) : NexaAiCall()
    /** Mensagem honesta para falar/mostrar (limite, chave, rede...). */
    data class Failed(val message: String) : NexaAiCall()
}

object NexaGeminiClient {

    private const val TIMEOUT_MS = 20_000

    /**
     * Chamada síncrona (chamar fora da thread principal). Conta a
     * chamada no contador do dia antes de sair, porque tentativa que
     * bate no limite também consome cota.
     */
    fun ask(
        context: Context,
        phrase: String,
        commandPhrases: List<String>,
        memorySummary: String?,
        recentHistory: List<Pair<String, String>>
    ): NexaAiCall {
        val key = NexaAiStore.readKey(context)
            ?: return NexaAiCall.Failed(
                "A chave da IA não está guardada. Cole a chave do Gemini " +
                    "na aba Acessibilidade, seção IA."
            )
        NexaAiStore.registerCall(context)
        val body = buildRequestBody(
            NexaAiLogic.buildSystemPrompt(commandPhrases, memorySummary, recentHistory),
            phrase
        )
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(NexaAiLogic.ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("x-goog-api-key", key)
            }
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream
            else connection.errorStream
            val text = stream?.let {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText()
            }.orEmpty()
            when {
                status in 200..299 -> {
                    val modelText = extractModelText(text)
                    val result = NexaAiLogic.parseModelJson(modelText)
                    if (result is NexaAiResult.Invalid) {
                        NexaAiCall.Failed(
                            "A IA respondeu, mas não de um jeito que eu " +
                                "consiga usar. Guardei a frase nas não " +
                                "entendidas para você ensinar."
                        )
                    } else {
                        NexaAiCall.Ok(result)
                    }
                }
                status == 429 -> NexaAiCall.Failed(
                    "A IA bateu no limite gratuito por agora (erro 429). " +
                        "As regras locais continuam funcionando; tente a " +
                        "IA de novo mais tarde."
                )
                status == 400 || status == 401 || status == 403 ->
                    NexaAiCall.Failed(
                        "O Google recusou a chave da IA (erro $status). " +
                            "Confira se copiou a chave inteira do AI Studio " +
                            "e cole de novo na aba Acessibilidade, seção IA."
                    )
                else -> NexaAiCall.Failed(
                    "A IA falhou agora (erro $status). Guardei a frase " +
                        "nas não entendidas para você ensinar."
                )
            }
        } catch (_: Exception) {
            NexaAiCall.Failed(
                "Não consegui falar com a IA — sem internet ou demorou " +
                    "demais. Guardei a frase nas não entendidas."
            )
        } finally {
            connection?.disconnect()
        }
    }

    /** Teste curto da chave: pergunta mínima, resposta curta. */
    fun testKey(context: Context): NexaAiCall =
        ask(
            context,
            "Responda só confirmando que está funcionando.",
            emptyList(), null, emptyList()
        )

    private fun buildRequestBody(systemPrompt: String, phrase: String): String {
        fun esc(s: String): String = buildString {
            for (ch in s) {
                when (ch) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code))
                    else append(ch)
                }
            }
        }
        return "{" +
            "\"systemInstruction\":{\"parts\":[{\"text\":\"${esc(systemPrompt)}\"}]}," +
            "\"contents\":[{\"role\":\"user\",\"parts\":[{\"text\":\"${esc(phrase)}\"}]}]," +
            "\"generationConfig\":{\"temperature\":0.2,\"maxOutputTokens\":300," +
            "\"responseMimeType\":\"application/json\"}" +
            "}"
    }

    /** Texto do modelo dentro da resposta generateContent. */
    private fun extractModelText(responseJson: String): String? {
        // candidates[0].content.parts[].text — pega o primeiro "text"
        // depois de "parts" para não confundir com outros campos.
        val partsAt = responseJson.indexOf("\"parts\"")
        val from = if (partsAt >= 0) responseJson.substring(partsAt) else responseJson
        return NexaAiLogic.jsonString(from, "text")
    }
}
