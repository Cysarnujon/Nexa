package com.nexus.nexa

/**
 * Parser de comandos de TV do Nexa (Philips/Android TV pela rede Wi-Fi).
 *
 * Encapsula toda a detecção de comandos direcionados à TV: ligar/desligar,
 * volume, canal, pausa/play, home/voltar e abrir app na TV.
 */
object TvCommandParser {

    // ------------------------------------------------------------------ TV app

    /**
     * Detecta "abre o <app> na tv" (netflix, youtube, prime).
     * Retorna null se não for comando de app na TV.
     */
    fun parseTvApp(text: String, raw: String): NexaCommand? {
        val tokens = text.split(' ')
        val onTv = (0 until tokens.size - 1).any {
            tokens[it] == "na" && tokens[it + 1] in setOf("tv", "televisao")
        }
        if (!onTv) return null
        val app = when {
            "netflix" in tokens -> "netflix"
            "youtube" in tokens -> "youtube"
            "prime" in tokens || "amazon" in tokens -> "prime"
            else -> null
        }
        val openVerbs = setOf(
            "abre", "abrir", "abra", "poe", "por", "ponha", "coloca", "colocar", "coloque",
            "inicia", "iniciar", "inicie", "assiste", "assistir", "liga", "ligar", "ligue"
        )
        val startsWithApp = tokens[0] in setOf("netflix", "youtube", "prime", "amazon")
        if (app != null && (startsWithApp || tokens[0] in openVerbs)) return NexaCommand.TvOpenApp(app)
        // "abre o spotify na tv": app de TV desconhecido -> Unknown (não abre no celular).
        if (app == null && tokens[0] in openVerbs) return NexaCommand.Unknown(raw)
        return null
    }

    // ------------------------------------------------------------------ TV geral

    /**
     * Detecta comandos gerais de TV: mudo, volume, canal, pausa/play, home/voltar, ligar/desligar.
     * Retorna null se não for comando de TV.
     */
    fun parseTv(text: String, raw: String): NexaCommand? {
        val tokens = text.split(' ')

        // Mudo (alternância: "tira do mudo" também é TvMute).
        if ("mudo" in tokens || text == "silencio" ||
            Regex("""^(silencia|silenciar|silencie|desmuta|desmutar)\b.*""").matches(text) ||
            Regex("""^(cala|tira o som de|sem som)\b.*\b(tv|televisao)\b.*""").matches(text)
        ) return NexaCommand.TvMute

        // Volume: definir ("volume 30", "põe o volume em 20", "aumenta o volume pra 30").
        parseVolumeSet(tokens, raw)?.let { return it }

        // Volume: subir/descer.
        val upVerbs = setOf("aumenta", "aumentar", "aumente", "sobe", "subir", "suba", "eleva", "elevar", "eleve")
        val downVerbs = setOf(
            "abaixa", "abaixar", "abaixe", "diminui", "diminuir", "diminua", "baixa", "baixar",
            "baixe", "desce", "descer", "desca", "reduz", "reduzir", "reduza"
        )
        val hasVolume = "volume" in tokens || "som" in tokens
        if (hasVolume) {
            val up = tokens[0] in upVerbs || text.contains("pra cima") || text.contains("para cima") ||
                tokens[0] == "mais" || text.contains("mais alto")
            val down = tokens[0] in downVerbs || text.contains("pra baixo") || text.contains("para baixo") ||
                tokens[0] == "menos" || text.contains("mais baixo")
            if (up || down) {
                val steps = firstNumber(tokens) ?: 1
                if (steps !in 1..100) return NexaCommand.Unknown(raw)
                return if (up) NexaCommand.TvVolumeUp(steps) else NexaCommand.TvVolumeDown(steps)
            }
        }

        // Canal: subir/descer.
        val channelUp = Regex(""".*\b(proximo|proximos|seguinte) (canal|canais)\b.*""").matches(text) ||
            Regex("""^canal (proximo|seguinte)\b.*""").matches(text) ||
            text.contains("canal pra cima") || text.contains("canal para cima") ||
            (tokens[0] in upVerbs && ("canal" in tokens || "canais" in tokens))
        val channelDown = Regex(""".*\bcanal (anterior|passado)\b.*""").matches(text) ||
            text.contains("canal pra baixo") || text.contains("canal para baixo") ||
            text.contains("canal pra tras") ||
            (tokens[0] in downVerbs && ("canal" in tokens || "canais" in tokens)) ||
            Regex("""^volta (o|um) canal\b.*""").matches(text)
        if (channelUp || channelDown) {
            val steps = firstNumber(tokens) ?: 1
            if (steps !in 1..100) return NexaCommand.Unknown(raw)
            return if (channelUp) NexaCommand.TvChannelUp(steps) else NexaCommand.TvChannelDown(steps)
        }
        // Canal direto não existe na API.
        if (Regex(""".*\bcanal \d+\b.*""").matches(text) ||
            Regex("""^(poe|coloca|vai|muda|troca) (no |para o |pro )?canal\b.*""").matches(text)
        ) return NexaCommand.Unknown(raw)

        // Pausa/play (sozinhos = TV).
        val mediaRest = setOf(
            "", "a tv", "na tv", "a televisao", "na televisao", "o video",
            "o filme", "a reproducao", "isso", "a musica", "ai", "agora"
        )
        Regex("""^(pausa|pausar|pause)( .*)?$""").matchEntire(text)?.let {
            if ((it.groupValues[2].trim()) in mediaRest) return NexaCommand.TvPause
        }
        if (Regex("""^para (a tv|o video|o filme)$""").matches(text)) return NexaCommand.TvPause
        Regex("""^(continua|continuar|continue|retoma|retomar|retome|despausa|play|da play|dar play|de play|volta a tocar|toca de novo)( .*)?$""")
            .matchEntire(text)?.let {
                if ((it.groupValues[2].trim()) in mediaRest) return NexaCommand.TvPlay
            }

        // Home/voltar (precisam de "tv").
        if (Regex(""".*\b(home|tela inicial|pagina inicial)\b.*\b(tv|televisao)\b.*""").matches(text) ||
            Regex(""".*\b(tv|televisao)\b.*\b(home|tela inicial)\b.*""").matches(text)
        ) return NexaCommand.TvHome
        if (Regex("""^(volta|voltar|retorna|retornar)\b.*\b(tv|televisao)\b.*""").matches(text) ||
            Regex(""".*\b(botao voltar|voltar)\b.*\b(tv|televisao)\b.*""").matches(text)
        ) return NexaCommand.TvBack

        // Liga/desliga/alterna a TV. "liga"/"desliga" sozinhos caem fora (Unknown).
        if (Regex(""".*\b(liga ou desliga|desliga ou liga|alterna|power)\b.*\b(tv|televisao)\b.*""").matches(text) ||
            Regex("""^liga desliga (a )?(tv|televisao)\b.*""").matches(text)
        ) return NexaCommand.TvPower(null)
        if (Regex("""^(liga|ligar|ligue|acende|acender|acenda) (a |o |pra |para |para a )?(tv|televisao)\b.*""").matches(text) ||
            Regex("""^(tv|televisao) (liga|ligar)\b.*""").matches(text)
        ) return NexaCommand.TvPower(true)
        if (Regex("""^(desliga|desligar|desligue|apaga|apagar|apague) (a |o |pra |para |para a )?(tv|televisao)\b.*""").matches(text) ||
            Regex("""^(tv|televisao) (desliga|desligar)\b.*""").matches(text)
        ) return NexaCommand.TvPower(false)

        return null
    }

    // ------------------------------------------------------------------ volume set

    private fun parseVolumeSet(tokens: List<String>, raw: String): NexaCommand? {
        val setVerbs = setOf(
            "poe", "por", "ponha", "coloca", "colocar", "coloque", "define", "definir",
            "defina", "ajusta", "ajustar", "ajuste", "deixa", "deixar", "deixe"
        )
        val directionVerbs = setOf(
            "aumenta", "aumentar", "aumente", "sobe", "subir", "suba",
            "abaixa", "abaixar", "abaixe", "diminui", "diminuir", "diminua",
            "baixa", "baixar", "baixe", "desce", "descer", "desca"
        )
        // Localiza "volume"/"som" e o que vem depois dele.
        val volIdx = tokens.indexOfFirst { it in setOf("volume", "som") }
        if (volIdx < 0) return null
        var rest = tokens.drop(volIdx + 1)
        if (rest.size >= 2 && rest[0] == "da" && rest[1] in setOf("tv", "televisao")) rest = rest.drop(2)
        if (rest.isEmpty()) return null

        val startsWithSetVerb = tokens[0] in setVerbs
        val startsWithVolume = volIdx == 0
        val prep = rest[0]
        val valueTokens: List<String> = when {
            // "põe o volume em/no/pra 20", "volume em 20", "aumenta o volume pra 30"
            prep in setOf("em", "no", "na", "para", "pra") &&
                (startsWithSetVerb || startsWithVolume || (tokens[0] in directionVerbs && prep in setOf("para", "pra"))) ->
                rest.drop(1)
            // "volume 30" / "volume da tv 30" / "volume vinte"
            startsWithVolume -> rest
            else -> return null
        }
        if (valueTokens.isEmpty()) return null
        if (valueTokens[0] in setOf("cima", "baixo", "alto")) return null // é subir/descer
        val level = when {
            valueTokens[0] in setOf("maximo", "maxima") -> 100
            valueTokens[0] in setOf("minimo", "minima", "zero") -> 0
            else -> parseNumberAt(valueTokens, 0)?.first ?: return null
        }
        if (level !in 0..100) return NexaCommand.Unknown(raw)
        return NexaCommand.TvVolumeSet(level)
    }

    // ------------------------------------------------------------------ helpers

    private fun firstNumber(tokens: List<String>): Int? {
        for (i in tokens.indices) parseNumberAt(tokens, i)?.let { return it.first }
        return null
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
