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
 * Blocos de tela genéricos (qualquer app, via acessibilidade, sem IA)
 * e lógica para o Fernando criar o que ainda não existe sem depender
 * de ninguém:
 *
 *   tocar: Salvar
 *   digitar: texto            (ou: digitar em busca: texto)
 *   rolar até achar: Nome     / rolar: baixo
 *   esperar aparecer: Nome | 15   (segundos de espera, opcional)
 *   ler tela: variavel        / ler valor: Total -> total
 *   guardar: nome = valor
 *   conta: total = {preco} * 2
 *   se: tela tem Salvar  …  senão  …  fim se
 *   repetir: 3  …  fim repetir
 *   repetir até aparecer: Fim  …  fim repetir
 *
 * A estrutura (se/repetir) é interpretada por [NexaActionProgram];
 * [NexaActionBlocks.parse] cuida só dos blocos-folha.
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
    /** Tocar no elemento com este nome na tela atual (qualquer app). */
    data class Tap(val label: String) : NexaActionBlock()
    /** Digitar [text] no campo [field] (null = focado/primeiro campo). */
    data class TypeText(val text: String, val field: String?) : NexaActionBlock()
    /** Rolar a tela até o elemento aparecer (sem tocar). */
    data class ScrollUntil(val label: String) : NexaActionBlock()
    /** Rolar uma vez: forward=true para baixo. */
    data class Scroll(val forward: Boolean) : NexaActionBlock()
    /** Esperar o elemento aparecer, até [timeoutSeconds]. */
    data class WaitAppear(val label: String, val timeoutSeconds: Int) :
        NexaActionBlock()
    /**
     * Ler da tela para uma variável da ação: [label] null lê o resumo
     * do texto visível; com rótulo, lê o texto do elemento com esse
     * nome (ex.: "Total: R$ 50"). Depois use {variavel} nos blocos.
     */
    data class ReadScreen(val label: String?, val variable: String) :
        NexaActionBlock()
    /**
     * Guardar valor numa variável: [calc]=false guarda o texto
     * (variáveis expandidas); true avalia a conta (+ - * / % e
     * parênteses, variáveis {nome} ou nome puro).
     */
    data class Assign(val variable: String, val expression: String,
                      val calc: Boolean) : NexaActionBlock()
}

data class NexaBlockParse(
    val block: NexaActionBlock?,
    val error: String?
)

object NexaActionBlocks {

    const val MAX_WAIT_SECONDS = 120.0
    const val MAX_VIBRATE_MS = 2_000L
    const val MAX_STEPS = 80
    const val MAX_WAIT_APPEAR_SECONDS = 60
    const val MAX_REPEAT = 50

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
        Tela de qualquer app (precisa da acessibilidade ligada):
        • tocar: Salvar
        • digitar: texto   (ou digitar em busca: texto)
        • rolar até achar: Nome   • rolar: baixo
        • esperar aparecer: Nome | 15   (espera até 15s)
        • ler tela: variavel   • ler valor: Total -> total
        Variáveis e lógica (criar sem depender de ninguém):
        • guardar: nome = valor   • conta: total = {preco} * 2
        • se: tela tem Salvar / bateria acima de 50 / hora entre 8 e 18
          / wifi Casa / {total} > 50   …   senão   …   fim se
        • repetir: 3   …   fim repetir
        • repetir até aparecer: Fim   …   fim repetir
        Use {variavel} dentro de falar/digitar/tocar/comando etc.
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
        "notificações",
        "tocar: ",
        "digitar: ",
        "digitar em busca: ",
        "rolar até achar: ",
        "rolar: baixo",
        "esperar aparecer: ",
        "ler tela: variavel",
        "ler valor: Total -> total",
        "guardar: nome = valor",
        "conta: total = {preco} * 2",
        "se: tela tem ",
        "senão",
        "fim se",
        "repetir: 3",
        "repetir até aparecer: ",
        "fim repetir"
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

            // ---- blocos de tela genéricos (qualquer app) ----
            "tocar", "tocar em", "clicar", "clicar em", "apertar" ->
                if (value.isBlank()) err("tocar precisa do nome do botão (ex.: tocar: Salvar).")
                else ok(NexaActionBlock.Tap(value))

            "digitar", "escrever", "preencher" ->
                if (value.isBlank()) err("digitar precisa do texto (ex.: digitar: olá).")
                else ok(NexaActionBlock.TypeText(value, null))

            "rolar ate achar", "rolar ate encontrar", "procurar na tela" ->
                if (value.isBlank()) err("rolar até achar precisa do nome (ex.: rolar até achar: Configurações).")
                else ok(NexaActionBlock.ScrollUntil(value))

            "rolar" -> when (CommandParser.normalize(value)) {
                "baixo", "para baixo", "pra baixo", "descer" ->
                    ok(NexaActionBlock.Scroll(true))
                "cima", "para cima", "pra cima", "subir" ->
                    ok(NexaActionBlock.Scroll(false))
                else -> err("rolar aceita “baixo” ou “cima” (ex.: rolar: baixo).")
            }

            "esperar aparecer", "esperar surgir", "aguardar aparecer" -> {
                val parts = value.split("|", limit = 2)
                val label = parts[0].trim()
                val timeout = parts.getOrNull(1)?.trim()
                    ?.filter { it.isDigit() }?.toIntOrNull() ?: 10
                when {
                    label.isBlank() ->
                        err("esperar aparecer precisa do nome (ex.: esperar aparecer: Pronto).")
                    timeout !in 1..MAX_WAIT_APPEAR_SECONDS ->
                        err("esperar aparecer vai de 1 a $MAX_WAIT_APPEAR_SECONDS segundos.")
                    else -> ok(NexaActionBlock.WaitAppear(label, timeout))
                }
            }

            "ler tela", "ler a tela" -> {
                val variable = value.trim().trim('{', '}')
                if (!NexaLogic.isVariableName(variable)) {
                    err("ler tela precisa do nome da variável (ex.: ler tela: texto).")
                } else {
                    ok(NexaActionBlock.ReadScreen(null, variable))
                }
            }

            "ler valor", "ler da tela" -> {
                val arrow = value.split("->", limit = 2)
                val label = arrow[0].trim()
                val variable = arrow.getOrNull(1)?.trim()?.trim('{', '}').orEmpty()
                when {
                    arrow.size < 2 || label.isBlank() ->
                        err("ler valor é “ler valor: Total -> total” (rótulo -> variável).")
                    !NexaLogic.isVariableName(variable) ->
                        err("nome de variável inválido: “$variable”. Use letras, números e _.")
                    else -> ok(NexaActionBlock.ReadScreen(label, variable))
                }
            }

            "guardar", "variavel", "definir" -> parseAssign(value, calc = false)
            "conta", "calcular" -> parseAssign(value, calc = true)

            else -> {
                // "digitar em <campo>: texto" — a chave carrega o campo.
                if (key.startsWith("digitar em ") || key.startsWith("escrever em ")) {
                    val field = line.substring(0, colon).trim()
                        .replace(Regex("(?i)^(digitar|escrever)\\s+em\\s+"), "")
                        .trim()
                    if (value.isBlank()) {
                        err("digitar em $field precisa do texto depois dos dois-pontos.")
                    } else {
                        ok(NexaActionBlock.TypeText(value, field.ifBlank { null }))
                    }
                } else err(
                    "bloco desconhecido: “${line.substring(0, colon).trim()}”. " +
                        "Veja a lista de blocos abaixo do editor."
                )
            }
        }
    }

    /** "nome = valor" dos blocos guardar/conta. */
    private fun parseAssign(value: String, calc: Boolean): NexaBlockParse {
        val eq = value.indexOf('=')
        if (eq <= 0) {
            return err(
                if (calc) "conta é “conta: total = {preco} * 2”."
                else "guardar é “guardar: nome = valor”."
            )
        }
        val variable = value.substring(0, eq).trim().trim('{', '}')
        val expression = value.substring(eq + 1).trim()
        return when {
            !NexaLogic.isVariableName(variable) ->
                err("nome de variável inválido: “$variable”. Use letras, números e _.")
            expression.isBlank() ->
                err("falta o valor depois do “=”.")
            calc && NexaLogic.calcError(expression) != null ->
                err("conta inválida: ${NexaLogic.calcError(expression)}")
            else -> ok(NexaActionBlock.Assign(variable, expression, calc))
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

    /**
     * Erros de todas as linhas (número da linha + motivo); vazio =
     * válido. Passa pelo programa estruturado, então se/senão/fim se
     * e repetir/fim repetir são conferidos (abertura sem fechamento,
     * senão solto, condição inválida etc.).
     */
    fun validate(steps: List<String>): List<String> {
        val errors = mutableListOf<String>()
        if (steps.isEmpty()) errors.add("a ação precisa de pelo menos um passo.")
        if (steps.size > MAX_STEPS) {
            errors.add("no máximo $MAX_STEPS passos por ação.")
        }
        errors.addAll(NexaActionProgram.parse(steps).errors)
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

// ======================================================================
// Lógica das ações: condições, conta e programa estruturado (se/repetir)
// Tudo puro (sem Android), para testar na JVM. É a peça que deixa o
// Fernando criar automação nova sozinho, sem IA e sem pedir código.
// ======================================================================

/** Ambiente para avaliar uma condição "se: ...". */
data class NexaLogicEnv(
    val batteryPercent: Int? = null,
    val charging: Boolean? = null,
    val hour: Int = 0,
    val minute: Int = 0,
    val wifiSsid: String? = null,
    val variables: Map<String, String> = emptyMap(),
    /** true se algum elemento visível tem este nome (acessibilidade). */
    val screenHas: (String) -> Boolean = { false }
)

object NexaLogic {

    fun isVariableName(name: String): Boolean =
        name.matches(Regex("[A-Za-zÀ-ÿ_][A-Za-zÀ-ÿ0-9_]*"))

    /** Chave comparável da variável: sem acento/caixa. */
    fun variableKey(name: String): String =
        CommandParser.normalize(name).replace(" ", "_")

    fun variableValue(
        variables: Map<String, String>,
        name: String
    ): String? {
        val key = variableKey(name)
        return variables.entries.firstOrNull { variableKey(it.key) == key }?.value
    }

    /**
     * Número dentro de um texto lido da tela: "Total: R$ 1.234,56" ->
     * 1234.56; "85%" -> 85; sem número -> null.
     */
    fun extractNumber(text: String?): Double? {
        if (text.isNullOrBlank()) return null
        val match = Regex("-?\\d[\\d.,]*").find(text) ?: return null
        var raw = match.value.trimEnd('.', ',')
        raw = when {
            raw.contains(',') && raw.contains('.') ->
                raw.replace(".", "").replace(',', '.')
            raw.contains(',') -> raw.replace(',', '.')
            else -> raw
        }
        return raw.toDoubleOrNull()
    }

    /** Formata resultado de conta sem ".0" desnecessário. */
    fun formatNumber(value: Double): String {
        if (value.isNaN() || value.isInfinite()) return value.toString()
        val rounded = Math.round(value * 100.0) / 100.0
        return if (rounded == Math.floor(rounded) &&
            Math.abs(rounded) < 1e15
        ) {
            rounded.toLong().toString()
        } else {
            rounded.toString().replace('.', ',')
        }
    }

    // ------------------------------------------------------------ conta

    /** null = conta sintaticamente ok; senão o motivo. */
    fun calcError(expression: String): String? =
        try {
            CalcParser(expression, emptyMap(), dryRun = true).parse()
            null
        } catch (e: IllegalArgumentException) {
            e.message
        }

    /**
     * Avalia a conta com as variáveis; null se não der (variável sem
     * número, divisão por zero, sintaxe). Aceita {nome} e nome puro,
     * + - * / % e parênteses.
     */
    fun calculate(
        expression: String,
        variables: Map<String, String>
    ): Double? = try {
        CalcParser(expression, variables, dryRun = false).parse()
    } catch (_: IllegalArgumentException) {
        null
    }

    private class CalcParser(
        private val input: String,
        private val variables: Map<String, String>,
        private val dryRun: Boolean
    ) {
        private var pos = 0

        fun parse(): Double {
            val value = parseExpression()
            skipSpaces()
            if (pos < input.length) {
                throw IllegalArgumentException(
                    "sobrou “${input.substring(pos)}” na conta."
                )
            }
            return value
        }

        private fun skipSpaces() {
            while (pos < input.length && input[pos].isWhitespace()) pos++
        }

        private fun peek(): Char? {
            skipSpaces()
            return input.getOrNull(pos)
        }

        private fun parseExpression(): Double {
            var value = parseTerm()
            while (true) {
                when (peek()) {
                    '+' -> { pos++; value += parseTerm() }
                    '-' -> { pos++; value -= parseTerm() }
                    else -> return value
                }
            }
        }

        private fun parseTerm(): Double {
            var value = parseFactor()
            while (true) {
                when (peek()) {
                    '*', 'x', 'X' -> { pos++; value *= parseFactor() }
                    '/' -> {
                        pos++
                        val divisor = parseFactor()
                        if (!dryRun && divisor == 0.0) {
                            throw IllegalArgumentException("divisão por zero.")
                        }
                        value = if (divisor == 0.0) 0.0 else value / divisor
                    }
                    '%' -> {
                        pos++
                        val divisor = parseFactor()
                        value = if (divisor == 0.0) 0.0 else value % divisor
                    }
                    else -> return value
                }
            }
        }

        private fun parseFactor(): Double {
            return when (val ch = peek()) {
                null -> throw IllegalArgumentException("conta incompleta.")
                '-' -> { pos++; -parseFactor() }
                '+' -> { pos++; parseFactor() }
                '(' -> {
                    pos++
                    val value = parseExpression()
                    if (peek() != ')') {
                        throw IllegalArgumentException("faltou fechar parênteses.")
                    }
                    pos++
                    value
                }
                '{' -> {
                    val end = input.indexOf('}', pos)
                    if (end < 0) {
                        throw IllegalArgumentException("faltou fechar a chave da variável.")
                    }
                    val name = input.substring(pos + 1, end).trim()
                    pos = end + 1
                    variableNumber(name)
                }
                else -> when {
                    ch.isDigit() || ch == ',' || ch == '.' -> parseNumber()
                    ch.isLetter() || ch == '_' -> {
                        val start = pos
                        while (pos < input.length &&
                            (input[pos].isLetterOrDigit() || input[pos] == '_')
                        ) pos++
                        variableNumber(input.substring(start, pos))
                    }
                    else -> throw IllegalArgumentException(
                        "não entendi o “$ch” na conta."
                    )
                }
            }
        }

        private fun parseNumber(): Double {
            val start = pos
            while (pos < input.length &&
                (input[pos].isDigit() || input[pos] == ',' || input[pos] == '.')
            ) pos++
            return extractNumber(input.substring(start, pos))
                ?: throw IllegalArgumentException("número inválido na conta.")
        }

        private fun variableNumber(name: String): Double {
            if (!isVariableName(name)) {
                throw IllegalArgumentException("variável inválida: “$name”.")
            }
            if (dryRun) return 1.0
            val raw = variableValue(variables, name)
                ?: throw IllegalArgumentException(
                    "a variável {$name} ainda não tem valor."
                )
            return extractNumber(raw)
                ?: throw IllegalArgumentException(
                    "a variável {$name} (“$raw”) não tem número para a conta."
                )
        }
    }

    // --------------------------------------------------------- condição

    /**
     * Condição já interpretada. [evaluate] é puro dado o ambiente;
     * condição de tela pergunta ao ambiente (acessibilidade).
     */
    sealed class Condition {
        abstract fun evaluate(env: NexaLogicEnv): Boolean

        data class ScreenHas(val label: String, val negated: Boolean) :
            Condition() {
            override fun evaluate(env: NexaLogicEnv): Boolean =
                env.screenHas(label) != negated
        }

        data class Battery(val op: String, val percent: Int) : Condition() {
            override fun evaluate(env: NexaLogicEnv): Boolean {
                val battery = env.batteryPercent ?: return false
                return compare(battery.toDouble(), op, percent.toDouble())
            }
        }

        data class Charging(val wanted: Boolean) : Condition() {
            override fun evaluate(env: NexaLogicEnv): Boolean =
                env.charging == wanted
        }

        /** Hora do dia em minutos, intervalo [from, to] inclusive. */
        data class HourBetween(val from: Int, val to: Int) : Condition() {
            override fun evaluate(env: NexaLogicEnv): Boolean {
                val now = env.hour * 60 + env.minute
                return if (from <= to) now in from..to
                else now >= from || now <= to
            }
        }

        data class HourCompare(val op: String, val minutes: Int) :
            Condition() {
            override fun evaluate(env: NexaLogicEnv): Boolean =
                compare(
                    (env.hour * 60 + env.minute).toDouble(),
                    op, minutes.toDouble()
                )
        }

        /** ssid null = qualquer wifi conectado; negated = sem wifi. */
        data class Wifi(val ssid: String?, val negated: Boolean) :
            Condition() {
            override fun evaluate(env: NexaLogicEnv): Boolean {
                val current = env.wifiSsid?.trim()?.trim('"')
                    ?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" }
                val matches = when {
                    ssid == null -> current != null
                    current == null -> false
                    else -> CommandParser.normalize(current) ==
                        CommandParser.normalize(ssid)
                }
                return matches != negated
            }
        }

        data class VariableCompare(
            val variable: String,
            val op: String,
            val value: String
        ) : Condition() {
            override fun evaluate(env: NexaLogicEnv): Boolean {
                val current = variableValue(env.variables, variable)
                return when (op) {
                    "vazio" -> current.isNullOrBlank()
                    "nao_vazio" -> !current.isNullOrBlank()
                    "contem" -> current != null &&
                        CommandParser.normalize(current)
                            .contains(CommandParser.normalize(value))
                    "=", "==", "!=" -> {
                        val equal = current != null &&
                            (CommandParser.normalize(current) ==
                                CommandParser.normalize(value) ||
                                (extractNumber(current) != null &&
                                    extractNumber(current) ==
                                    extractNumber(value)))
                        if (op == "!=") !equal else equal
                    }
                    else -> {
                        val left = extractNumber(current) ?: return false
                        val right = extractNumber(value) ?: return false
                        compare(left, op, right)
                    }
                }
            }
        }

        companion object {
            fun compare(left: Double, op: String, right: Double): Boolean =
                when (op) {
                    ">" -> left > right
                    ">=" -> left >= right
                    "<" -> left < right
                    "<=" -> left <= right
                    "=", "==" -> left == right
                    "!=" -> left != right
                    else -> false
                }
        }
    }

    data class ConditionParse(
        val condition: Condition?,
        val error: String?
    )

    private fun condError(message: String) = ConditionParse(null, message)
    private fun condOk(condition: Condition) = ConditionParse(condition, null)

    /**
     * Interpreta o texto depois de "se:". Formas aceitas (pt-BR):
     * tela tem X / apareceu X / tela não tem X; bateria acima de 50
     * (também > >= < <= =); bateria carregando; hora entre 8 e 18;
     * hora depois das 18 / antes das 12 / hora >= 18; wifi Casa;
     * wifi conectado; sem wifi; {var} > 50; var contém texto;
     * var vazio / var não vazio; var = texto.
     */
    fun parseCondition(raw: String): ConditionParse {
        val text = raw.trim()
        if (text.isBlank()) return condError("o “se” precisa de uma condição.")
        val normalized = CommandParser.normalize(text)

        // Tela.
        for ((prefix, negated) in listOf(
            "tela nao tem " to true, "nao apareceu " to true,
            "tela tem " to false, "apareceu " to false,
            "tem na tela " to false
        )) {
            if (normalized.startsWith(prefix)) {
                // Rótulo como escrito (preserva acento/caixa).
                val label = text.substring(
                    minOf(prefix.length, text.length)
                ).trim().ifBlank {
                    normalized.removePrefix(prefix).trim()
                }
                if (label.isBlank()) {
                    return condError("diga o nome que deve estar na tela.")
                }
                return condOk(Condition.ScreenHas(label, negated))
            }
        }

        // Bateria.
        if (normalized.startsWith("bateria")) {
            val rest = normalized.removePrefix("bateria").trim()
            if (rest in listOf("carregando", "esta carregando")) {
                return condOk(Condition.Charging(true))
            }
            if (rest in listOf("nao carregando", "descarregando")) {
                return condOk(Condition.Charging(false))
            }
            // Texto original: a normalização apagaria o > >= < <=.
            val (op, numberText) = splitComparison(
                text.substring(minOf(7, text.length)).trim()
            ) ?: return condError(
                    "condição de bateria é “bateria acima de 50” ou “bateria > 50”."
                )
            val percent = numberText.filter { it.isDigit() }.toIntOrNull()
                ?: return condError("condição de bateria precisa do número (0 a 100).")
            if (percent !in 0..100) {
                return condError("bateria vai de 0 a 100.")
            }
            return condOk(Condition.Battery(op, percent))
        }

        // Hora.
        if (normalized.startsWith("hora")) {
            val rest = normalized.removePrefix("hora").trim()
            val between = Regex("^entre\\s+(\\d{1,2})(?::(\\d{2}))?\\s+e\\s+(\\d{1,2})(?::(\\d{2}))?$")
                .find(rest.replace(" ", " ").trim())
                ?: Regex("^entre\\s+(\\d{1,2})\\s+(\\d{2})\\s+e\\s+(\\d{1,2})\\s+(\\d{2})$")
                    .find(rest)
            if (between != null) {
                val from = minutesOf(between.groupValues[1], between.groupValues[2])
                val to = minutesOf(between.groupValues[3], between.groupValues[4])
                if (from == null || to == null) {
                    return condError("horário inválido na condição de hora.")
                }
                return condOk(Condition.HourBetween(from, to))
            }
            val after = Regex("^(depois|a partir) d[ae]s?\\s+(\\d{1,2})(?:\\s+(\\d{2}))?$")
                .find(rest)
            if (after != null) {
                val minutes = minutesOf(after.groupValues[2], after.groupValues[3])
                    ?: return condError("horário inválido na condição de hora.")
                return condOk(Condition.HourCompare(">=", minutes))
            }
            val before = Regex("^antes d[ae]s?\\s+(\\d{1,2})(?:\\s+(\\d{2}))?$")
                .find(rest)
            if (before != null) {
                val minutes = minutesOf(before.groupValues[1], before.groupValues[2])
                    ?: return condError("horário inválido na condição de hora.")
                return condOk(Condition.HourCompare("<", minutes))
            }
            val (op, numberText) = splitComparison(
                text.substring(minOf(4, text.length)).trim()
            ) ?: return condError(
                    "condição de hora é “hora entre 8 e 18”, “hora depois das 18” ou “hora >= 18”."
                )
            val parts = numberText.split(" ").filter { it.isNotBlank() }
            val minutes = minutesOf(parts.getOrNull(0), parts.getOrNull(1))
                ?: return condError("horário inválido na condição de hora.")
            return condOk(Condition.HourCompare(op, minutes))
        }

        // Wifi.
        if (normalized == "sem wifi" || normalized == "wifi desconectado") {
            return condOk(Condition.Wifi(null, negated = true))
        }
        if (normalized.startsWith("wifi")) {
            val rest = text.substring(minOf(4, text.length)).trim()
                .removePrefix(":").trim()
            val restNormalized = CommandParser.normalize(rest)
            return when {
                restNormalized in listOf("", "conectado", "ligado") ->
                    condOk(Condition.Wifi(null, negated = false))
                restNormalized.startsWith("nao e ") ->
                    condOk(
                        Condition.Wifi(
                            rest.substring(6).trim().ifBlank { rest },
                            negated = true
                        )
                    )
                else -> condOk(Condition.Wifi(rest, negated = false))
            }
        }

        // Variável: {nome} op valor | nome op valor | nome contém texto |
        // nome vazio | nome não vazio.
        val variableMatch = Regex(
            "^\\{?([A-Za-zÀ-ÿ_][A-Za-zÀ-ÿ0-9_]*)\\}?\\s+(.*)$"
        ).find(text)
        if (variableMatch != null) {
            val variable = variableMatch.groupValues[1]
            val rest = variableMatch.groupValues[2].trim()
            val restNormalized = CommandParser.normalize(rest)
            when {
                restNormalized == "vazio" || restNormalized == "esta vazio" ->
                    return condOk(
                        Condition.VariableCompare(variable, "vazio", "")
                    )
                restNormalized in listOf(
                    "nao vazio", "nao esta vazio", "preenchido"
                ) -> return condOk(
                    Condition.VariableCompare(variable, "nao_vazio", "")
                )
                restNormalized.startsWith("contem ") -> return condOk(
                    Condition.VariableCompare(
                        variable, "contem",
                        rest.substring(minOf(7, rest.length)).trim()
                    )
                )
            }
            val (op, value) = splitComparison(rest, keepOriginalValue = true)
                ?: return condError(
                    "condição de variável é “{nome} > 50”, “nome contém texto” ou “nome vazio”."
                )
            if (value.isBlank()) {
                return condError("falta o valor da comparação na condição.")
            }
            return condOk(Condition.VariableCompare(variable, op, value))
        }

        return condError(
            "não entendi a condição “$text”. Exemplos: “tela tem Salvar”, " +
                "“bateria acima de 50”, “hora entre 8 e 18”, “wifi Casa”, “{total} > 50”."
        )
    }

    private fun minutesOf(hourText: String?, minuteText: String?): Int? {
        val hour = hourText?.toIntOrNull() ?: return null
        val minute = minuteText?.takeIf { it.isNotBlank() }?.toIntOrNull() ?: 0
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour * 60 + minute
    }

    /**
     * Separa "acima de 50" / "> 50" / "maior ou igual a 50" em
     * (operador, resto). Com [keepOriginalValue], o resto mantém o
     * texto original (para comparar variável com texto).
     */
    private fun splitComparison(
        rest: String,
        keepOriginalValue: Boolean = false
    ): Pair<String, String>? {
        val normalized = CommandParser.normalize(rest)
        val phrases = listOf(
            "maior ou igual a" to ">=", "menor ou igual a" to "<=",
            "acima de" to ">", "abaixo de" to "<",
            "maior que" to ">", "menor que" to "<",
            "pelo menos" to ">=", "no maximo" to "<=",
            "igual a" to "=", "diferente de" to "!="
        )
        for ((phrase, op) in phrases) {
            if (normalized.startsWith("$phrase ")) {
                val value = if (keepOriginalValue) {
                    rest.substring(minOf(phrase.length, rest.length)).trim()
                } else {
                    normalized.removePrefix(phrase).trim()
                }
                return op to value
            }
        }
        val symbol = Regex("^(>=|<=|!=|==|>|<|=)\\s*(.*)$").find(rest.trim())
        if (symbol != null) {
            return symbol.groupValues[1] to symbol.groupValues[2].trim()
        }
        return null
    }
}

/** Nó do programa de uma ação: bloco-folha, se/então/senão ou repetir. */
sealed class NexaProgramNode {
    data class Leaf(val line: String, val block: NexaActionBlock) :
        NexaProgramNode()

    data class If(
        val conditionText: String,
        val condition: NexaLogic.Condition,
        val thenNodes: List<NexaProgramNode>,
        val elseNodes: List<NexaProgramNode>
    ) : NexaProgramNode()

    /** [times] null + [untilLabel] = repetir até o nome aparecer. */
    data class Repeat(
        val times: Int?,
        val untilLabel: String?,
        val body: List<NexaProgramNode>
    ) : NexaProgramNode()
}

data class NexaProgramParse(
    val nodes: List<NexaProgramNode>,
    val errors: List<String>
) {
    /** Quantidade de blocos-folha (para o resumo "X de Y passos"). */
    fun leafCount(): Int {
        fun count(nodes: List<NexaProgramNode>): Int = nodes.sumOf { node ->
            when (node) {
                is NexaProgramNode.Leaf -> 1
                is NexaProgramNode.If ->
                    count(node.thenNodes) + count(node.elseNodes)
                is NexaProgramNode.Repeat -> count(node.body)
            }
        }
        return count(nodes)
    }
}

object NexaActionProgram {

    /**
     * Monta a árvore a partir das linhas. Estrutura:
     *   se: <condição> … [senão …] fim se
     *   repetir: N … fim repetir
     *   repetir até aparecer: Nome … fim repetir
     * Aninhamento livre (se dentro de repetir etc.). Erros com número
     * da linha; linha inválida não entra na árvore.
     */
    fun parse(steps: List<String>): NexaProgramParse {
        val errors = mutableListOf<String>()
        var index = 0

        // Lê nós até um terminador do nível atual ("senao"/"fim se"/
        // "fim repetir"); devolve os nós e o terminador encontrado.
        fun readNodes(inside: String?): Pair<List<NexaProgramNode>, String?> {
            val nodes = mutableListOf<NexaProgramNode>()
            while (index < steps.size) {
                val line = steps[index].trim()
                val lineNumber = index + 1
                if (line.isEmpty()) {
                    index++
                    continue
                }
                val normalized = CommandParser.normalize(line)
                when {
                    normalized in listOf("senao", "fim se", "fim repetir") -> {
                        index++
                        return nodes to normalized
                    }
                    normalized.startsWith("se ") || normalized.startsWith("se:") ||
                        line.startsWith("se:", ignoreCase = true) -> {
                        index++
                        val conditionText = if (line.contains(':')) {
                            line.substringAfter(':').trim()
                        } else {
                            line.substring(2).trim()
                        }
                        val parsed = NexaLogic.parseCondition(conditionText)
                        val (thenNodes, terminator) = readNodes("se")
                        var elseNodes: List<NexaProgramNode> = emptyList()
                        var closed = terminator == "fim se"
                        if (terminator == "senao") {
                            val (elseRead, elseTerminator) = readNodes("se")
                            elseNodes = elseRead
                            closed = elseTerminator == "fim se"
                        }
                        if (parsed.condition == null) {
                            errors.add(
                                "linha $lineNumber: ${parsed.error}"
                            )
                        }
                        if (!closed) {
                            errors.add(
                                "linha $lineNumber: o “se” ficou sem “fim se”."
                            )
                        }
                        if (thenNodes.isEmpty() && elseNodes.isEmpty()) {
                            errors.add(
                                "linha $lineNumber: o “se” está vazio; " +
                                    "coloque blocos entre ele e o “fim se”."
                            )
                        }
                        if (parsed.condition != null && closed) {
                            nodes.add(
                                NexaProgramNode.If(
                                    conditionText, parsed.condition,
                                    thenNodes, elseNodes
                                )
                            )
                        }
                    }
                    normalized.startsWith("repetir") -> {
                        index++
                        val rest = line.substringAfter(':', "")
                            .trim().ifBlank {
                                line.substringAfter(' ').trim()
                            }
                        var times: Int? = null
                        var untilLabel: String? = null
                        when {
                            normalized.startsWith("repetir ate aparecer") -> {
                                // "repetir até aparecer: Nome" — o nome
                                // vem depois dos dois-pontos.
                                untilLabel = line.substringAfter(':', "")
                                    .trim().ifBlank {
                                        line.replace(
                                            Regex(
                                                "(?i)^repetir\\s+at[eé]\\s+" +
                                                    "aparecer\\s*:?\\s*"
                                            ),
                                            ""
                                        ).trim()
                                    }
                                if (untilLabel.isNullOrBlank()) {
                                    errors.add(
                                        "linha $lineNumber: repetir até " +
                                            "aparecer precisa do nome."
                                    )
                                    untilLabel = null
                                }
                            }
                            else -> {
                                times = rest.filter { it.isDigit() }
                                    .toIntOrNull()
                                if (times == null ||
                                    times !in 1..NexaActionBlocks.MAX_REPEAT
                                ) {
                                    errors.add(
                                        "linha $lineNumber: repetir vai " +
                                            "de 1 a ${NexaActionBlocks.MAX_REPEAT} " +
                                            "vezes (ex.: repetir: 3)."
                                    )
                                    times = null
                                }
                            }
                        }
                        val (body, terminator) = readNodes("repetir")
                        if (terminator != "fim repetir") {
                            errors.add(
                                "linha $lineNumber: o “repetir” ficou " +
                                    "sem “fim repetir”."
                            )
                        }
                        if (body.isEmpty()) {
                            errors.add(
                                "linha $lineNumber: o “repetir” está " +
                                    "vazio; coloque blocos entre ele e " +
                                    "o “fim repetir”."
                            )
                        }
                        if ((times != null || untilLabel != null) &&
                            terminator == "fim repetir" && body.isNotEmpty()
                        ) {
                            nodes.add(
                                NexaProgramNode.Repeat(times, untilLabel, body)
                            )
                        }
                    }
                    else -> {
                        index++
                        val parsed = NexaActionBlocks.parse(line)
                        if (parsed.block == null) {
                            errors.add(
                                "linha $lineNumber: ${parsed.error ?: "bloco inválido"}"
                            )
                        } else {
                            nodes.add(NexaProgramNode.Leaf(line, parsed.block))
                        }
                    }
                }
            }
            if (inside != null) {
                // Fim das linhas dentro de estrutura: quem chamou
                // registra o fechamento que faltou.
                return nodes to null
            }
            return nodes to null
        }

        val (nodes, terminator) = readNodes(null)
        if (terminator != null) {
            errors.add(
                "“$terminator” sem abertura correspondente; " +
                    "Confira os “se”/“repetir” da ação."
            )
            // Linhas depois do terminador solto também são conferidas.
            val rest = parse(steps.drop(index))
            errors.addAll(rest.errors)
            return NexaProgramParse(nodes + rest.nodes, errors)
        }
        return NexaProgramParse(nodes, errors)
    }
}

/**
 * Catálogo do editor visual: tocar num bloco, preencher o campo (quando
 * tem) e ele entra na lista. [build] monta a linha de texto equivalente
 * — o editor de texto continua sendo a mesma ação, só outra forma de
 * montar. [lines] >1 insere estrutura pronta (se…fim se).
 */
data class NexaVisualBlock(
    val title: String,
    val hint: String?,
    val defaultValue: String = "",
    val build: (String) -> List<String>
)

object NexaVisualBlocks {

    val CATALOG: List<NexaVisualBlock> = listOf(
        NexaVisualBlock("💬 Falar", "Frase que o Nexa fala") {
            listOf("falar: $it")
        },
        NexaVisualBlock("📱 Abrir app", "Nome do aplicativo") {
            listOf("abrir app: $it")
        },
        NexaVisualBlock("🌐 Abrir site", "Endereço", "https://") {
            listOf("abrir site: $it")
        },
        NexaVisualBlock("👆 Tocar em botão", "Nome do botão na tela") {
            listOf("tocar: $it")
        },
        NexaVisualBlock("⌨️ Digitar", "Texto para digitar no campo") {
            listOf("digitar: $it")
        },
        NexaVisualBlock("⌨️ Digitar em campo", "campo: texto", "busca: ") {
            listOf("digitar em $it")
        },
        NexaVisualBlock("🧭 Rolar até achar", "Nome do item na tela") {
            listOf("rolar até achar: $it")
        },
        NexaVisualBlock("⬇️ Rolar para baixo", null) {
            listOf("rolar: baixo")
        },
        NexaVisualBlock("⬆️ Rolar para cima", null) {
            listOf("rolar: cima")
        },
        NexaVisualBlock("⏳ Esperar aparecer", "Nome na tela (ex.: Pronto | 15)") {
            listOf("esperar aparecer: $it")
        },
        NexaVisualBlock("⏱️ Esperar segundos", "Segundos", "2") {
            listOf("esperar: $it")
        },
        NexaVisualBlock("👀 Ler tela p/ variável", "Nome da variável", "texto") {
            listOf("ler tela: $it")
        },
        NexaVisualBlock("🔎 Ler valor da tela", "Rótulo -> variável", "Total -> total") {
            listOf("ler valor: $it")
        },
        NexaVisualBlock("📦 Guardar variável", "nome = valor", "nome = valor") {
            listOf("guardar: $it")
        },
        NexaVisualBlock("🧮 Conta", "nome = conta", "total = {preco} * 2") {
            listOf("conta: $it")
        },
        NexaVisualBlock(
            "🔀 Se… então",
            "Condição (tela tem X, bateria acima de 50, {total} > 50)",
            "tela tem Salvar"
        ) {
            listOf("se: $it", "fim se")
        },
        NexaVisualBlock("↩️ Senão", null) { listOf("senão") },
        NexaVisualBlock("🔁 Repetir vezes", "Quantas vezes", "3") {
            listOf("repetir: $it", "fim repetir")
        },
        NexaVisualBlock("🔁 Repetir até aparecer", "Nome na tela") {
            listOf("repetir até aparecer: $it", "fim repetir")
        },
        NexaVisualBlock("🗣️ Comando do Nexa", "Frase de comando", "liga a TV") {
            listOf("comando: $it")
        },
        NexaVisualBlock("🔂 Rotina", "Nome da rotina", "modo cinema") {
            listOf("rotina: $it")
        },
        NexaVisualBlock("🔦 Lanterna ligar", null) { listOf("lanterna: ligar") },
        NexaVisualBlock("🔦 Lanterna desligar", null) {
            listOf("lanterna: desligar")
        },
        NexaVisualBlock("🔊 Volume da mídia", "0 a 100", "50") {
            listOf("volume mídia: $it")
        },
        NexaVisualBlock("☀️ Brilho", "0 a 100", "70") {
            listOf("brilho: $it")
        },
        NexaVisualBlock("📳 Vibrar", null) { listOf("vibrar") },
        NexaVisualBlock("↩️ Voltar", null) { listOf("voltar") },
        NexaVisualBlock("🏠 Início", null) { listOf("início") },
        NexaVisualBlock("🗂️ Recentes", null) { listOf("recentes") },
        NexaVisualBlock("🔔 Notificações", null) { listOf("notificações") },
        NexaVisualBlock("🌐 Chamar endereço (GET)", "Endereço", "https://") {
            listOf("chamar endereço: $it")
        },
        NexaVisualBlock("📤 Enviar POST", "endereço | corpo", "https:// | ") {
            listOf("post: $it")
        }
    )
}
