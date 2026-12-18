package com.nexus.nexa

import android.content.Context
import android.content.SharedPreferences
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Ações personalizadas montáveis pelo usuário no próprio APK.
 *
 * Uma ação tem nome (a frase de voz que dispara, ex.: "hora de focar")
 * e passos, um por linha, no formato simples "bloco: valor":
 *
 *   falar: Hora de focar.
 *   volume mídia: 30
 *   brilho: 60
 *   vibrar
 *   esperar: 2
 *   abrir app: WhatsApp
 *   abrir site: https://exemplo.com
 *   chamar endereço: https://exemplo.com/status   (HTTP GET)
 *   post: https://exemplo.com/ligar | {"on":true} (HTTP POST)
 *   lanterna: ligar
 *   comando: liga a TV
 *   rotina: modo cinema
 *   voltar / início / recentes / notificações
 *
 * Só blocos simples e seguros: nada de código arbitrário, shell ou
 * esquemas perigosos de link (file:, intent:, javascript: são recusados).
 * Persistência local em SharedPreferences ("nexa"), mesma codificação
 * das rotinas. Exportar/importar como JSON simples de copiar e colar.
 */
data class NexaCustomAction(
    val id: String,
    val name: String,
    val steps: List<String>,
    val builtin: Boolean = false
)

/** Bloco já interpretado de uma linha de passo. */
sealed class NexaActionBlock {
    data class OpenApp(val name: String) : NexaActionBlock()
    data class OpenLink(val url: String) : NexaActionBlock()
    data class HttpCall(val url: String, val body: String?) : NexaActionBlock() // body null = GET
    data class Wait(val seconds: Double) : NexaActionBlock()
    data class Speak(val text: String) : NexaActionBlock()
    data class Vibrate(val millis: Long) : NexaActionBlock()
    data class Flashlight(val turnOn: Boolean) : NexaActionBlock()
    data class MediaVolume(val percent: Int) : NexaActionBlock()
    data class Brightness(val percent: Int) : NexaActionBlock()
    data class Command(val phrase: String) : NexaActionBlock()
    data class Routine(val name: String) : NexaActionBlock()
    /** back | home | recents | notifications (via acessibilidade). */
    data class Global(val action: String) : NexaActionBlock()
}

data class NexaBlockParse(
    val block: NexaActionBlock?,
    val error: String?
)

object NexaActionBlocks {

    const val MAX_WAIT_SECONDS = 120.0
    const val MAX_VIBRATE_MS = 2_000L
    const val MAX_STEPS = 50

    /** Ajuda curta mostrada no editor (linguagem simples). */
    val HELP_TEXT = """
        Um bloco por linha, no formato "bloco: valor". Exemplos:
        • falar: Hora de focar.
        • abrir app: WhatsApp
        • abrir site: https://exemplo.com
        • chamar endereço: https://exemplo.com/status
        • post: https://exemplo.com/ligar | {"on":true}
        • esperar: 2   (segundos)
        • vibrar
        • lanterna: ligar   (ou desligar)
        • volume mídia: 30   (0 a 100)
        • brilho: 60   (0 a 100)
        • comando: liga a TV
        • rotina: modo cinema
        • voltar / início / recentes / notificações
    """.trimIndent()

    /** Modelos para o botão "Adicionar bloco" do editor. */
    val TEMPLATES = listOf(
        "falar: ",
        "abrir app: ",
        "abrir site: https://",
        "chamar endereço: https://",
        "post: https:// | ",
        "esperar: 2",
        "vibrar",
        "lanterna: ligar",
        "volume mídia: 50",
        "brilho: 70",
        "comando: ",
        "rotina: ",
        "voltar",
        "início",
        "recentes",
        "notificações"
    )

    private fun err(message: String) = NexaBlockParse(null, message)
    private fun ok(block: NexaActionBlock) = NexaBlockParse(block, null)

    /**
     * Interpreta uma linha. Aceita "bloco: valor" e, para os blocos sem
     * valor ou o POST, também "vibrar", "voltar", "post <url> | <corpo>".
     */
    fun parse(rawLine: String): NexaBlockParse {
        val line = rawLine.trim()
        if (line.isEmpty()) return err("linha vazia")
        val normalized = CommandParser.normalize(line)

        // Blocos sem valor (com ou sem dois-pontos no fim).
        when (normalized) {
            "vibrar", "vibra" -> return ok(NexaActionBlock.Vibrate(300L))
            "voltar", "volta" -> return ok(NexaActionBlock.Global("back"))
            "inicio", "tela inicial", "home" -> return ok(NexaActionBlock.Global("home"))
            "recentes", "aplicativos recentes" ->
                return ok(NexaActionBlock.Global("recents"))
            "notificacoes", "abrir notificacoes", "abre as notificacoes" ->
                return ok(NexaActionBlock.Global("notifications"))
            "lanterna ligar", "ligar lanterna", "liga a lanterna" ->
                return ok(NexaActionBlock.Flashlight(true))
            "lanterna desligar", "desligar lanterna", "desliga a lanterna" ->
                return ok(NexaActionBlock.Flashlight(false))
        }

        // POST sem dois-pontos: "post <url> | <corpo>".
        if (line.startsWith("post ", ignoreCase = true)) {
            return parsePost(line.substring(4).trim())
        }

        val colon = line.indexOf(':')
        if (colon <= 0) {
            return err(
                "não reconheci o bloco “$line”. Use o formato “bloco: valor” " +
                    "(ex.: falar: olá)."
            )
        }
        val key = CommandParser.normalize(line.substring(0, colon))
        val value = line.substring(colon + 1).trim()

        return when (key) {
            "abrir app", "abrir aplicativo", "app", "aplicativo" ->
                if (value.isBlank()) err("abrir app precisa do nome do aplicativo.")
                else ok(NexaActionBlock.OpenApp(value))

            "abrir site", "abrir link", "site", "link", "abrir endereco",
            "abrir pagina" -> {
                val url = normalizeUrl(value)
                    ?: return err("endereço inválido: “$value”. Use http:// ou https://.")
                ok(NexaActionBlock.OpenLink(url))
            }

            "chamar endereco", "chamar", "get", "http get", "endereco",
            "chamar link" -> {
                val url = normalizeUrl(value)
                    ?: return err("endereço inválido: “$value”. Use http:// ou https://.")
                ok(NexaActionBlock.HttpCall(url, null))
            }

            "post", "http post", "enviar post" -> parsePost(value)

            "esperar", "aguardar", "pausa", "espera" -> {
                val seconds = parseSeconds(value)
                    ?: return err("esperar precisa de segundos (ex.: esperar: 2).")
                if (seconds < 0 || seconds > MAX_WAIT_SECONDS) {
                    err("esperar vai de 0 a ${MAX_WAIT_SECONDS.toInt()} segundos.")
                } else {
                    ok(NexaActionBlock.Wait(seconds))
                }
            }

            "falar", "dizer", "fala" ->
                if (value.isBlank()) err("falar precisa da frase.")
                else ok(NexaActionBlock.Speak(value))

            "vibrar", "vibra" -> {
                val millis = value.filter { it.isDigit() }.toLongOrNull() ?: 300L
                ok(NexaActionBlock.Vibrate(millis.coerceIn(50L, MAX_VIBRATE_MS)))
            }

            "lanterna" -> when (CommandParser.normalize(value)) {
                "ligar", "liga", "ligada", "on" -> ok(NexaActionBlock.Flashlight(true))
                "desligar", "desliga", "desligada", "off" ->
                    ok(NexaActionBlock.Flashlight(false))
                else -> err("lanterna aceita “ligar” ou “desligar”.")
            }

            "volume midia", "volume da midia", "volume", "volume celular",
            "volume do celular" -> {
                val percent = parsePercent(value)
                    ?: return err("volume mídia precisa de um número de 0 a 100.")
                ok(NexaActionBlock.MediaVolume(percent))
            }

            "brilho" -> {
                val percent = parsePercent(value)
                    ?: return err("brilho precisa de um número de 0 a 100.")
                ok(NexaActionBlock.Brightness(percent))
            }

            "comando", "executar comando", "nexa" ->
                if (value.isBlank()) err("comando precisa da frase (ex.: comando: liga a TV).")
                else ok(NexaActionBlock.Command(value))

            "rotina", "executar rotina", "modo" ->
                if (value.isBlank()) err("rotina precisa do nome (ex.: rotina: modo cinema).")
                else ok(NexaActionBlock.Routine(value))

            "voltar", "volta" -> ok(NexaActionBlock.Global("back"))
            "inicio", "tela inicial", "home" -> ok(NexaActionBlock.Global("home"))
            "recentes" -> ok(NexaActionBlock.Global("recents"))
            "notificacoes" -> ok(NexaActionBlock.Global("notifications"))

            else -> err(
                "bloco desconhecido: “${line.substring(0, colon).trim()}”. " +
                    "Veja a lista de blocos abaixo do editor."
            )
        }
    }

    private fun parsePost(value: String): NexaBlockParse {
        val parts = value.split("|", limit = 2)
        val url = normalizeUrl(parts[0].trim())
            ?: return err("post precisa de endereço válido: “post: https://… | corpo”.")
        val body = parts.getOrNull(1)?.trim().orEmpty()
        return ok(NexaActionBlock.HttpCall(url, body))
    }

    private fun parseSeconds(value: String): Double? {
        val cleaned = CommandParser.normalize(value)
            .replace("segundos", "").replace("segundo", "")
            .replace("s", "").trim()
        // normalize troca vírgula/ponto por espaço: "2 5" veio de "2,5".
        val parts = cleaned.split(" ").filter { it.isNotBlank() }
        return when (parts.size) {
            1 -> parts[0].toDoubleOrNull()
            2 -> {
                val whole = parts[0].toIntOrNull() ?: return null
                val frac = parts[1].toIntOrNull() ?: return null
                whole + frac / Math.pow(10.0, parts[1].length.toDouble())
            }
            else -> null
        }
    }

    private fun parsePercent(value: String): Int? {
        val number = value.filter { it.isDigit() || it == '-' }.toIntOrNull()
            ?: return null
        return if (number in 0..100) number else null
    }

    /**
     * Só http/https. Sem esquema, assume https://. Recusa file:, intent:,
     * javascript: e afins — ação personalizada não vira porta de entrada.
     */
    fun normalizeUrl(raw: String): String? {
        var url = raw.trim().trim('"', '\'', '<', '>')
        if (url.isBlank() || url.any { it.isWhitespace() }) return null
        val schemeMatch = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):").find(url)
        if (schemeMatch != null) {
            val scheme = schemeMatch.groupValues[1].lowercase()
            if (scheme != "http" && scheme != "https") return null
        } else {
            url = "https://$url"
        }
        val host = try {
            URL(url).host
        } catch (_: Exception) {
            return null
        }
        if (host.isNullOrBlank()) return null
        return url
    }

    /** Erros de todas as linhas (número da linha + motivo); vazio = válido. */
    fun validate(steps: List<String>): List<String> {
        val errors = mutableListOf<String>()
        if (steps.isEmpty()) errors.add("a ação precisa de pelo menos um passo.")
        if (steps.size > MAX_STEPS) {
            errors.add("no máximo $MAX_STEPS passos por ação.")
        }
        steps.forEachIndexed { index, line ->
            parse(line).error?.let { errors.add("linha ${index + 1}: $it") }
        }
        return errors
    }
}

object NexaCustomActionStore {
    private const val PREFS = "nexa"
    private const val KEY_ACTIONS = "acoes_personalizadas_v1"
    private const val KEY_SEEDED = "acoes_semeadas_v1"

    /** Dois exemplos prontos, seguros e editáveis. */
    fun defaultActions(): List<NexaCustomAction> = listOf(
        NexaCustomAction(
            id = "acao-exemplo-foco",
            name = "hora de focar",
            steps = listOf(
                "falar: Hora de focar. Bom trabalho!",
                "volume mídia: 30",
                "brilho: 60",
                "vibrar"
            ),
            builtin = true
        ),
        NexaCustomAction(
            id = "acao-exemplo-preparar",
            name = "preparar o celular",
            steps = listOf(
                "volume mídia: 50",
                "brilho: 70",
                "lanterna: desligar",
                "esperar: 1",
                "falar: Celular preparado."
            ),
            builtin = true
        )
    )

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context): MutableList<NexaCustomAction> {
        val p = prefs(context)
        if (!p.getBoolean(KEY_SEEDED, false)) {
            val defaults = defaultActions()
            save(context, defaults)
            p.edit().putBoolean(KEY_SEEDED, true).apply()
            return defaults.toMutableList()
        }
        return decode(p.getString(KEY_ACTIONS, "") ?: "").toMutableList()
    }

    fun save(context: Context, actions: List<NexaCustomAction>) {
        prefs(context).edit()
            .putString(KEY_ACTIONS, encode(actions))
            .putBoolean(KEY_SEEDED, true)
            .apply()
    }

    /** Acha ação pelo nome falado (sem acento/caixa, com ou sem "ação"). */
    fun findBySpokenName(
        actions: List<NexaCustomAction>,
        spoken: String
    ): NexaCustomAction? {
        val wanted = CommandParser.normalize(spoken)
        if (wanted.isBlank()) return null
        val variants = setOf(
            wanted,
            wanted.removePrefix("acao "),
            wanted.removePrefix("executa a acao "),
            wanted.removePrefix("executar a acao "),
            "acao $wanted"
        )
        return actions.firstOrNull { CommandParser.normalize(it.name) in variants }
    }

    fun newId(): String =
        "acao-${System.currentTimeMillis().toString(36)}-" +
            (0..9999).random().toString(36)

    // ---- codificação pura (testável), mesmo padrão das rotinas -----------

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
    private fun dec(value: String): String = try {
        URLDecoder.decode(value, "UTF-8")
    } catch (_: Exception) {
        value
    }

    fun encode(actions: List<NexaCustomAction>): String =
        actions.joinToString("\n") { action ->
            (listOf(action.id, if (action.builtin) "1" else "0", action.name) +
                action.steps).joinToString("|") { enc(it) }
        }

    fun decode(raw: String): List<NexaCustomAction> =
        raw.lines().filter { it.isNotBlank() }.mapNotNull { line ->
            val parts = line.split("|").map { dec(it) }
            if (parts.size < 3) return@mapNotNull null
            NexaCustomAction(
                id = parts[0],
                builtin = parts[1] == "1",
                name = parts[2],
                steps = parts.drop(3).filter { it.isNotBlank() }
            )
        }

    // ---- exportar / importar JSON simples (copiar e colar) ----------------

    fun exportJson(action: NexaCustomAction): String {
        val steps = action.steps.joinToString(", ") { jsonString(it) }
        return "{\"nome\": ${jsonString(action.name)}, \"passos\": [$steps]}"
    }

    /**
     * Lê JSON no formato do [exportJson] (aceita também "name"/"steps" e
     * passos como texto com um bloco por linha). Retorna nome+passos ou
     * null se não der para entender. Validação dos blocos é separada.
     */
    fun importJson(raw: String): Pair<String, List<String>>? {
        val text = raw.trim()
        if (!text.startsWith("{")) return null
        val name = jsonFieldString(text, "nome") ?: jsonFieldString(text, "name")
            ?: return null
        if (name.isBlank()) return null
        val stepsArray = jsonFieldArray(text, "passos")
            ?: jsonFieldArray(text, "steps")
        val steps = when {
            stepsArray != null -> stepsArray
            else -> {
                val asText = jsonFieldString(text, "passos")
                    ?: jsonFieldString(text, "steps")
                    ?: return null
                asText.lines().map { it.trim() }.filter { it.isNotEmpty() }
            }
        }
        if (steps.isEmpty()) return null
        return name.trim() to steps.map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun jsonString(value: String): String {
        val out = StringBuilder("\"")
        for (ch in value) {
            when (ch) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (ch.code < 0x20) {
                    out.append("\\u%04x".format(ch.code))
                } else {
                    out.append(ch)
                }
            }
        }
        return out.append('"').toString()
    }

    /** Lê uma string JSON a partir do índice da aspa inicial. */
    private fun readJsonString(text: String, startQuote: Int): Pair<String, Int>? {
        if (startQuote !in text.indices || text[startQuote] != '"') return null
        val out = StringBuilder()
        var i = startQuote + 1
        while (i < text.length) {
            val ch = text[i]
            when {
                ch == '"' -> return out.toString() to (i + 1)
                ch == '\\' && i + 1 < text.length -> {
                    when (val esc = text[i + 1]) {
                        '"' -> out.append('"')
                        '\\' -> out.append('\\')
                        '/' -> out.append('/')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'u' -> {
                            val hex = text.substring(
                                i + 2, minOf(i + 6, text.length)
                            )
                            val code = hex.toIntOrNull(16) ?: return null
                            out.append(code.toChar())
                            i += 4
                        }
                        else -> out.append(esc)
                    }
                    i += 2
                }
                else -> {
                    out.append(ch)
                    i++
                }
            }
        }
        return null
    }

    private fun fieldValueStart(text: String, field: String): Int? {
        val keyPattern = "\"$field\""
        var from = 0
        while (true) {
            val keyIndex = text.indexOf(keyPattern, from)
            if (keyIndex < 0) return null
            var i = keyIndex + keyPattern.length
            while (i < text.length && text[i].isWhitespace()) i++
            if (i < text.length && text[i] == ':') {
                i++
                while (i < text.length && text[i].isWhitespace()) i++
                return i
            }
            from = keyIndex + keyPattern.length
        }
    }

    private fun jsonFieldString(text: String, field: String): String? {
        val start = fieldValueStart(text, field) ?: return null
        return readJsonString(text, start)?.first
    }

    private fun jsonFieldArray(text: String, field: String): List<String>? {
        var i = fieldValueStart(text, field) ?: return null
        if (i >= text.length || text[i] != '[') return null
        i++
        val items = mutableListOf<String>()
        while (i < text.length) {
            while (i < text.length && (text[i].isWhitespace() || text[i] == ',')) i++
            if (i < text.length && text[i] == ']') return items
            val (value, next) = readJsonString(text, i) ?: return null
            items.add(value)
            i = next
        }
        return null
    }
}

/**
 * Chamada HTTP simples dos blocos "chamar endereço" (GET) e "post".
 * Sem cabeçalhos personalizados nem autenticação: serve para endereços
 * simples (ex.: um aparelho na rede local). Resposta é limpa (sem HTML),
 * cortada e falada curta. Rodar fora da thread principal.
 */
object NexaActionHttp {

    data class Result(val ok: Boolean, val message: String)

    private const val TIMEOUT_MS = 8_000
    private const val MAX_READ_CHARS = 65_536
    private const val MAX_SPEAK_CHARS = 280

    fun call(url: String, body: String?): Result {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                requestMethod = if (body == null) "GET" else "POST"
                setRequestProperty("Accept", "text/plain, application/json, */*")
                setRequestProperty("User-Agent", "Nexa")
                if (body != null) {
                    doOutput = true
                    val trimmed = body.trim()
                    setRequestProperty(
                        "Content-Type",
                        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
                            "application/json; charset=utf-8"
                        } else {
                            "text/plain; charset=utf-8"
                        }
                    )
                }
            }
            if (body != null) {
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }
            val raw = stream?.let { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { reader ->
                    val out = StringBuilder()
                    val buffer = CharArray(4096)
                    while (out.length < MAX_READ_CHARS) {
                        val read = reader.read(buffer)
                        if (read < 0) break
                        out.append(buffer, 0, read)
                    }
                    out.toString()
                }
            }.orEmpty()
            val spoken = cleanResponseText(raw)
            when {
                code in 200..299 && spoken.isNotBlank() ->
                    Result(true, spoken)
                code in 200..299 ->
                    Result(true, "O endereço respondeu (código $code), sem texto.")
                spoken.isNotBlank() ->
                    Result(false, "O endereço respondeu com erro $code: $spoken")
                else ->
                    Result(false, "O endereço respondeu com erro $code.")
            }
        } catch (e: Exception) {
            Result(
                false,
                "Não consegui chamar o endereço (${e.message ?: "sem conexão"})."
            )
        } finally {
            connection?.disconnect()
        }
    }

    /** Tira HTML/entidades, junta espaços e corta para caber na fala. */
    fun cleanResponseText(raw: String): String {
        var text = raw
            .replace(Regex("(?is)<script.*?</script>"), " ")
            .replace(Regex("(?is)<style.*?</style>"), " ")
            .replace(Regex("(?s)<[^>]+>"), " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (text.length > MAX_SPEAK_CHARS) {
            text = text.substring(0, MAX_SPEAK_CHARS).trimEnd() + "…"
        }
        return text
    }
}
