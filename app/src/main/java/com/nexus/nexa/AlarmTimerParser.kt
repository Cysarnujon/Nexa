package com.nexus.nexa

import kotlin.concurrent.thread

/**
 * Parser de comandos de alarme e timer do Nexa.
 *
 * Encapsula "alarme pras 7", "timer de 10 minutos", "me acorda às 6 e meia",
 * etc. Inclui detecção de gatilho, parsing de duração, horário, período do
 * dia e rótulo.
 */
object AlarmTimerParser {

    // ------------------------------------------------------------------ alarm

    private val ALARM_NOUN = Regex(
        """^((cria|criar|crie|coloca|colocar|coloque|poe|por|ponha|define|definir|defina|agenda|agendar|agende|marca|marcar|marque|ativa|ativar|ative|preciso de) )?(um |uma |o |a )?(alarme|despertador)\b.*"""
    )

    /** Retorna true se a frase parece um gatilho de alarme. */
    fun isAlarmTrigger(text: String): Boolean =
        ALARM_NOUN.matches(text) ||
            Regex("""^(me acorda|me desperta|acorda me|desperta me)\b.*""").matches(text) ||
            Regex("""^(acorda|desperta) (as|pras|para|amanha|hoje)\b.*""").matches(text)

    /** Converte uma frase de alarme em [NexaCommand.SetAlarm] ou null. */
    fun parseAlarm(text: String): NexaCommand? {
        val tokens = text.split(' ')

        // "me acorda em 10 minutos" / "alarme daqui a 10 minutos" -> timer.
        val duration = parseDuration(tokens)
        if (duration != null) {
            val before = tokens.subList(0, duration.start)
            if ("em" in before || "daqui" in before) {
                return NexaCommand.SetTimer(duration.seconds, labelAfter(tokens, duration.end))
            }
        }

        // Procura o horário: número precedido de "às/pras/para/a" ou logo após
        // "alarme/despertador/acorda".
        val timePreps = setOf("as", "pras", "para", "pra", "a", "ao", "amanha", "hoje")
        val afterTrigger = setOf("alarme", "despertador", "acorda", "desperta")
        for (i in tokens.indices) {
            val prev = tokens.getOrNull(i - 1)
            if (prev !in timePreps && prev !in afterTrigger) continue

            // "meio-dia" / "meia-noite"
            if (tokens[i] == "meio" && tokens.getOrNull(i + 1) == "dia") {
                return alarmResult(tokens, i, i + 2, 12, 0)
            }
            if (tokens[i] == "meia" && tokens.getOrNull(i + 1) == "noite") {
                return alarmResult(tokens, i, i + 2, 0, 0)
            }

            // "7h30" / "19h"
            Regex("""(\d{1,2})h(\d{1,2})?""").matchEntire(tokens[i])?.let { m ->
                val hour = m.groupValues[1].toInt()
                val minute = m.groupValues[2].toIntOrNull() ?: 0
                return finishAlarm(tokens, i, i + 1, hour, minute)
            }

            val (hour, used) = parseNumberAt(tokens, i) ?: continue
            var end = i + used
            var minute = 0
            var minuteGiven = false
            when {
                tokens.getOrNull(end) in setOf("hora", "horas") -> {
                    end++
                    if (tokens.getOrNull(end) == "e") {
                        val parsed = parseMinutePart(tokens, end + 1) ?: return null
                        minute = parsed.first; end = parsed.second; minuteGiven = true
                    }
                }
                tokens.getOrNull(end) == "e" && isMinutePartStart(tokens, end + 1) -> {
                    val parsed = parseMinutePart(tokens, end + 1) ?: return null
                    minute = parsed.first; end = parsed.second; minuteGiven = true
                }
                // "7:30" normaliza para "7 30"
                tokens[i].toIntOrNull() != null && tokens.getOrNull(end)?.toIntOrNull() != null -> {
                    minute = tokens[end].toInt(); end++; minuteGiven = true
                }
            }
            if (minuteGiven && minute !in 0..59) return null
            return finishAlarm(tokens, i, end, hour, minute)
        }
        return null
    }

    private fun isMinutePartStart(tokens: List<String>, i: Int): Boolean =
        tokens.getOrNull(i) == "meia" || parseNumberAt(tokens, i) != null

    /** Parte dos minutos após o "e": "meia" (:30), "um quarto" (:15) ou número [minutos]. */
    private fun parseMinutePart(tokens: List<String>, i: Int): Pair<Int, Int>? {
        if (tokens.getOrNull(i) == "meia") return 30 to (i + 1)
        if (tokens.getOrNull(i) == "um" && tokens.getOrNull(i + 1) == "quarto") return 15 to (i + 2)
        val (minute, used) = parseNumberAt(tokens, i) ?: return null
        var end = i + used
        if (tokens.getOrNull(end) in setOf("minuto", "minutos")) end++
        return minute to end
    }

    private fun finishAlarm(
        tokens: List<String>, start: Int, endIn: Int, hourIn: Int, minute: Int
    ): NexaCommand? {
        if (hourIn !in 0..23 || minute !in 0..59) return null
        var hour = hourIn
        var end = endIn
        // Período do dia: "7 da noite" -> 19h, "12 da noite" -> 0h, "12 da tarde" -> 12h.
        val period = when {
            tokens.getOrNull(end) in setOf("da", "de") &&
                tokens.getOrNull(end + 1) in setOf("manha", "madrugada", "tarde", "noite") -> {
                val p = tokens[end + 1]; end += 2; p
            }
            else -> null
        }
        when (period) {
            "tarde", "noite" -> {
                if (hour in 1..11) hour += 12
                else if (hour == 12 && period == "noite") hour = 0
            }
            "madrugada" -> if (hour == 12) hour = 0
        }
        return alarmResult(tokens, start, end, hour, minute)
    }

    private fun alarmResult(
        tokens: List<String>, timeStart: Int, timeEnd: Int, hour: Int, minute: Int
    ): NexaCommand {
        var label = chamadoLabel(tokens)
        if (label == null) {
            // Rótulo após o horário: "alarme pras 7 para academia" (ignora "amanhã"/"em ponto").
            val rest = stripLeadingWords(tokens.drop(timeEnd), setOf("para", "pra", "de"))
                .filter { it !in setOf("amanha", "hoje") }
            if (rest.isNotEmpty() && rest != listOf("em", "ponto")) label = rest.joinToString(" ")
        }
        if (label == null) {
            // Rótulo antes do horário: "alarme de academia pras 7".
            val noun = tokens.indexOfFirst { it in setOf("alarme", "despertador") }
            if (noun >= 0 && timeStart - 1 > noun + 1) {
                val segment = stripLeadingWords(
                    tokens.subList(noun + 1, timeStart - 1), setOf("de", "para", "pra")
                ).filter { it !in setOf("amanha", "hoje") }
                if (segment.isNotEmpty()) label = segment.joinToString(" ")
            }
        }
        return NexaCommand.SetAlarm(hour, minute, label)
    }

    /** "chamado X" em qualquer posição; X vai até a preposição do horário ou o fim. */
    private fun chamadoLabel(tokens: List<String>): String? {
        val idx = tokens.indexOfFirst { it in setOf("chamado", "chamada") }
        if (idx < 0) return null
        val rest = tokens.drop(idx + 1).takeWhile { it !in setOf("as", "pras", "amanha", "hoje") }
        val cleaned = rest.dropLastWhile { it in setOf("para", "pra", "de") }
        return cleaned.joinToString(" ").ifEmpty { null }
    }

    // ------------------------------------------------------------------ timer

    private val TIMER_NOUN = Regex(
        """^((cria|criar|crie|coloca|colocar|coloque|poe|por|ponha|define|definir|defina|inicia|iniciar|inicie|comeca|comecar|comece|ativa|ativar|ative) )?(um |uma |o |a )?(timer|temporizador|cronometro|contagem( regressiva)?)\b.*"""
    )

    /** Retorna true se a frase parece um gatilho de timer. */
    fun isTimerTrigger(text: String): Boolean =
        TIMER_NOUN.matches(text) ||
            Regex("""^(me avisa|me lembra|avisa me|lembra me) (em|daqui)\b.*""").matches(text)

    /** Converte uma frase de timer em [NexaCommand.SetTimer] ou null. */
    fun parseTimer(text: String): NexaCommand? {
        val tokens = text.split(' ')
        val duration = parseDuration(tokens) ?: return null
        if (duration.seconds <= 0) return null
        val label = chamadoLabel(tokens) ?: labelAfter(tokens, duration.end)
        return NexaCommand.SetTimer(duration.seconds, label)
    }

    private data class Duration(val seconds: Int, val start: Int, val end: Int)

    /**
     * Duração composta: "1 hora e 30 minutos", "meia hora", "uma hora e meia",
     * "um minuto e meio", "dez minutos", "90 segundos", "1h30".
     */
    private fun parseDuration(tokens: List<String>): Duration? {
        val units = mapOf(
            "segundo" to 1, "segundos" to 1, "seg" to 1,
            "minuto" to 60, "minutos" to 60, "min" to 60,
            "hora" to 3600, "horas" to 3600
        )
        var i = 0
        while (i < tokens.size) {
            var total = 0
            var lastUnit = 0
            var end = i
            var found = false

            // Primeiro componente a partir de i.
            when {
                tokens[i] in setOf("meia", "meio") && tokens.getOrNull(i + 1) in setOf("hora", "horas") -> {
                    total = 1800; lastUnit = 3600; end = i + 2; found = true
                }
                else -> {
                    val compact = Regex("""(\d+)h(\d{1,2})""").matchEntire(tokens[i])
                    val suffixed = Regex("""(\d+)(h|min|s)""").matchEntire(tokens[i])
                    val number = parseNumberAt(tokens, i)
                    when {
                        compact != null -> {
                            total = compact.groupValues[1].toInt() * 3600 +
                                compact.groupValues[2].toInt() * 60
                            lastUnit = 60; end = i + 1; found = true
                        }
                        suffixed != null -> {
                            lastUnit = when (suffixed.groupValues[2]) {
                                "h" -> 3600; "min" -> 60; else -> 1
                            }
                            total = suffixed.groupValues[1].toInt() * lastUnit
                            end = i + 1; found = true
                        }
                        number != null && tokens.getOrNull(i + number.second) in units -> {
                            lastUnit = units.getValue(tokens[i + number.second])
                            total = number.first * lastUnit
                            end = i + number.second + 1; found = true
                        }
                    }
                }
            }
            if (!found) { i++; continue }

            // Componentes seguintes: "e 30 minutos", "e meia" (metade da última
            // unidade) ou direto "1 hora 30 minutos".
            while (true) {
                var j = end
                if (tokens.getOrNull(j) == "e") j++
                when {
                    tokens.getOrNull(j) in setOf("meia", "meio") &&
                        tokens.getOrNull(j + 1) !in setOf("hora", "horas") && j > end -> {
                        total += lastUnit / 2; end = j + 1
                    }
                    tokens.getOrNull(j) in setOf("meia", "meio") &&
                        tokens.getOrNull(j + 1) in setOf("hora", "horas") -> {
                        total += 1800; lastUnit = 3600; end = j + 2
                    }
                    else -> {
                        val number = parseNumberAt(tokens, j)
                        if (number != null && tokens.getOrNull(j + number.second) in units) {
                            lastUnit = units.getValue(tokens[j + number.second])
                            total += number.first * lastUnit
                            end = j + number.second + 1
                        } else break
                    }
                }
            }
            return Duration(total, i, end)
        }
        return null
    }

    /** Rótulo após a duração/horário: "para tirar o bolo", "que o bolo tá pronto", "de sair". */
    private fun labelAfter(tokens: List<String>, end: Int): String? {
        val rest = stripLeadingWords(
            tokens.drop(end), setOf("para", "pra", "que", "de", "chamado", "chamada")
        )
        return rest.joinToString(" ").ifEmpty { null }
    }

    // ------------------------------------------------------------------ helpers

    private fun stripLeadingWords(tokens: List<String>, words: Set<String>): List<String> {
        var i = 0
        while (i < tokens.size && tokens[i] in words) i++
        return tokens.drop(i)
    }

    /** Número (dígitos ou extenso, incl. composto "vinte e três") em [i]. Retorna valor to tokens consumidos. */
    private fun parseNumberAt(tokens: List<String>, i: Int): Pair<Int, Int>? {
        if (i !in tokens.indices) return null
        val token = tokens[i]
        token.toIntOrNull()?.let { return it to 1 }
        val value = NUMBER_WORDS[token] ?: return null
        // Composto: dezena + "e" + unidade ("vinte e tres", "quarenta e cinco").
        if (value in 20..90 && value % 10 == 0 && i + 2 < tokens.size && tokens[i + 1] == "e") {
            val unit = NUMBER_WORDS[tokens[i + 2]]
            if (unit != null && unit in 1..9) return (value + unit) to 3
        }
        return value to 1
    }

    private val NUMBER_WORDS: Map<String, Int> = mapOf(
        "zero" to 0, "um" to 1, "uma" to 1, "dois" to 2, "duas" to 2, "tres" to 3,
        "quatro" to 4, "cinco" to 5, "seis" to 6, "sete" to 7, "oito" to 8,
        "nove" to 9, "dez" to 10, "onze" to 11, "doze" to 12, "treze" to 13,
        "quatorze" to 14, "catorze" to 14, "quinze" to 15, "dezesseis" to 16,
        "dezessete" to 17, "dezoito" to 18, "dezenove" to 19, "vinte" to 20,
        "trinta" to 30, "quarenta" to 40, "cinquenta" to 50, "sessenta" to 60,
        "setenta" to 70, "oitenta" to 80, "noventa" to 90, "cem" to 100, "cento" to 100
    )
}
