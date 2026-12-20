package com.nexus.nexa

/**
 * Parser de comandos por regra (pt-BR) do Nexa — lógica pura, sem Android.
 *
 * Decisões de ambiguidade (documentadas para quem consome a API):
 * - "liga"/"desliga" sozinhos são ambíguos -> [NexaCommand.Unknown].
 *   Só viram TV com alvo explícito ("liga a tv", "liga pra tv").
 * - "pausa"/"continua"/"dá play"/"retoma" sozinhos são comandos de TV
 *   (é o único alvo de mídia da v1).
 * - "volta"/"home"/"tela inicial" sozinhos são do CELULAR (ação global de
 *   acessibilidade, fase seguinte); com "na tv"/"da tv" são TV
 *   ("volta na tv", "home da tv"). "pausa" sozinho continua TV.
 * - "abre o youtube" (sem "na tv") abre no celular ([NexaCommand.OpenApp]);
 *   "abre o youtube na tv" é [NexaCommand.TvOpenApp]. App desconhecido
 *   "na tv" (ex.: "abre o spotify na tv") -> Unknown, porque a API de TV só
 *   conhece netflix/youtube/prime.
 * - "que dia é hoje" -> [NexaCommand.WhatDate]; só "que dia da semana..."
 *   -> [NexaCommand.WhatDay].
 * - Alarme: o dia ("amanhã", "hoje") é ignorado — a API não tem data, só
 *   hora/minuto. "7 da noite" vira 19h, "meio-dia" 12h, "meia-noite" 0h.
 * - "canal 5"/"põe no canal 5" -> Unknown: não existe comando de canal
 *   direto na API, só subir/descer.
 * - Volume sem número sobe/desce 1 passo. "aumenta o volume em 5" = +5
 *   passos; "aumenta o volume pra 30" = define em 30 ([NexaCommand.TvVolumeSet]).
 * - Mudo é alternância: "tira do mudo" também retorna [NexaCommand.TvMute].
 * - Timer sem unidade ("timer de 10") -> Unknown (ambíguo).
 * - "me acorda em 10 minutos"/"alarme em 10 minutos" vira timer, não alarme.
 * - Nomes (app/contato), consultas de busca e rótulos voltam normalizados:
 *   minúsculas e sem acento (ver [CommandParser.normalize]), prontos para
 *   casar com nomes de apps/contatos também normalizados.
 * - Perguntas gerais: calculadora e conversão de unidades já voltam
 *   calculadas ([NexaCommand.Calculator]/[NexaCommand.UnitConversion], via
 *   [NexaQuestions], lógica pura). Clima/câmbio/notícias/tradução voltam
 *   como [NexaCommand.GeneralQuestion] para o executor buscar em fonte
 *   gratuita sem chave — o parser não inventa taxa nem previsão.
 * - "que horas são" continua [NexaCommand.WhatTime]; "tempo" sozinho é
 *   ambíguo (clima x duração) e continua Unknown — clima exige contexto
 *   ("como está o tempo", "tempo hoje", "vai chover", "previsão do tempo").
 * - Frase livre: depois de TODOS os parsers estritos, um fallback por
 *   palavras-chave (alvo + ação, sem negação e sem pergunta) resgata
 *   variações como "o som da tv está baixo, aumenta". Ele nunca transforma
 *   alvo ambíguo em ação: "apaga a luz" continua Unknown (sem casa
 *   inteligente; lanterna exige a palavra "lanterna") e app desconhecido
 *   "na tv" continua Unknown.
 */
sealed class NexaCommand {
    data class TvPower(val turnOn: Boolean?) : NexaCommand() // null = alternar
    data class TvVolumeUp(val steps: Int) : NexaCommand()
    data class TvVolumeDown(val steps: Int) : NexaCommand()
    object TvMute : NexaCommand()
    data class TvVolumeSet(val level: Int) : NexaCommand()
    data class TvChannelUp(val steps: Int) : NexaCommand()
    data class TvChannelDown(val steps: Int) : NexaCommand()
    data class TvOpenApp(val app: String) : NexaCommand() // "netflix" | "youtube" | "prime"
    object TvHome : NexaCommand()
    object TvBack : NexaCommand()
    object TvPause : NexaCommand()
    object TvPlay : NexaCommand()
    data class OpenApp(val name: String) : NexaCommand()
    data class CallContact(val name: String) : NexaCommand()
    data class SetAlarm(val hour: Int, val minute: Int, val label: String?) : NexaCommand()
    data class SetTimer(val seconds: Int, val label: String?) : NexaCommand()
    data class WebSearch(val query: String) : NexaCommand()
    data class YoutubeSearch(val query: String) : NexaCommand()
    // YouTube no celular (ver NexaYoutube): action é uma das constantes
    // NexaYoutube.*; query = termo/destino; amount = segundos de
    // avanço/retrocesso ou passos de volume, quando houver.
    data class YoutubeAction(
        val action: String,
        val query: String? = null,
        val amount: Int? = null,
        /** Filtro de busca: channel|playlist|recent|music. */
        val detail: String? = null
    ) : NexaCommand()
    // Celular / Android (v2). Volume sem qualificador continua sendo TV por
    // compatibilidade; celular exige "do celular/da mídia/do toque" etc.
    data class PhoneVolume(val stream: String, val deltaSteps: Int?, val setPercent: Int?) : NexaCommand()
    object PhoneMute : NexaCommand()
    data class Flashlight(val turnOn: Boolean?) : NexaCommand()
    data class Brightness(val deltaPercent: Int?, val setPercent: Int?) : NexaCommand()
    object BatteryInfo : NexaCommand()
    data class OpenSettings(val screen: String) : NexaCommand()
    data class RingerMode(val mode: String) : NexaCommand() // normal|vibrate|silent|dnd|dnd_off
    object ListApps : NexaCommand()
    data class UninstallApp(val name: String) : NexaCommand()
    data class SendSms(val name: String, val message: String?) : NexaCommand()
    data class SearchContact(val name: String) : NexaCommand()
    data class MediaControl(val action: String) : NexaCommand() // play|pause|next|previous|ff|rw
    // Acessibilidade (fase seguinte): ação global no celular.
    // back|home|recents|notifications|quick_settings|screenshot|lock|split_screen
    data class GlobalAction(val action: String) : NexaCommand()
    // Ouvinte de notificações (fase seguinte).
    object ReadNotifications : NexaCommand()
    object ClearNotifications : NexaCommand()
    object OpenLatestNotification : NexaCommand()
    data class DarkMode(val enabled: Boolean?) : NexaCommand()
    object OpenFiles : NexaCommand()
    object StorageInfo : NexaCommand()
    data class OpenMaps(val query: String?) : NexaCommand()
    data class RouteTo(val destination: String) : NexaCommand()
    object CurrentLocation : NexaCommand()
    object DeviceInfo : NexaCommand()
    object SensorsInfo : NexaCommand()
    // Automação/rotinas: nome normalizado da rotina ("modo cinema") e
    // agendamento por voz. Rotinas próprias (criadas na aba Rotinas) são
    // casadas dinamicamente pelo executor antes do Unknown.
    data class RunRoutine(val name: String) : NexaCommand()
    data class ScheduleRoutine(
        val routineName: String,
        val hour: Int,
        val minute: Int,
        /** Calendar.SUNDAY..SATURDAY; vazio = todo dia. */
        val days: List<Int>
    ) : NexaCommand()
    // Música dos arquivos do aparelho (MediaStore + player interno).
    // query null = tocar as músicas do aparelho (fila a partir da primeira).
    data class PlayMusic(val query: String?) : NexaCommand()
    object ListMusic : NexaCommand()
    // Memória contextual local (categorias em NexaMemoryStore).
    data class Remember(val text: String, val category: String) : NexaCommand()
    object RecallMemory : NexaCommand()
    object YesterdayConversation : NexaCommand()
    object ContinueLast : NexaCommand()
    data class ForgetMemory(val query: String) : NexaCommand()
    data class MemoryToggle(val enabled: Boolean) : NexaCommand()
    // Aprendizado: "quando eu disser X, faça Y".
    data class LearnCommand(val phrase: String, val actionPhrase: String) : NexaCommand()
    // Controle da voz: slower|faster|repeat|text_only|voice_on|change_voice
    data class VoiceControl(val action: String) : NexaCommand()
    // Aplicativos.
    data class OpenSite(val address: String) : NexaCommand()
    data class WhatsAppMessage(val name: String, val message: String?) : NexaCommand()
    object CloseApp : NexaCommand()
    data class ConfirmPending(val confirmed: Boolean) : NexaCommand()
    // Referências de contexto: again|more|less|turn_on_it|turn_off_it
    data class ContextRef(val action: String) : NexaCommand()
    // Perguntas gerais. Calculadora/conversão já vêm calculadas (lógica
    // pura em NexaQuestions); result null = conta impossível (ex.: ÷0),
    // para o executor responder o erro em vez de "não entendi".
    data class Calculator(val expression: String, val result: Double?) : NexaCommand()
    // from/to são códigos canônicos de NexaQuestions ("km", "mi", "celsius",
    // "h"...); result sempre presente (conversão inválida vira Unknown).
    data class UnitConversion(
        val value: Double, val from: String, val to: String, val result: Double
    ) : NexaCommand()
    // Clima/câmbio/notícias/tradução: o executor busca em fonte gratuita
    // sem chave. kind: "weather" | "currency" | "news" | "translate"
    // (constantes NexaQuestions.KIND_*). query normalizada por kind:
    // weather = quando/onde ("hoje", "amanha", "em curitiba");
    // currency = moeda ("dolar") ou conversão ("10 dolares para reais");
    // news = tema ou "hoje"; translate = "termo|idioma" ("bom dia|ingles").
    data class GeneralQuestion(val kind: String, val query: String) : NexaCommand()
    // Reserva de IA explícita: "pergunta pra IA ..." / "pensa: ..." /
    // "Nexa, pensa ..." força o Gemini mesmo que a frase parecesse um
    // comando conhecido. prompt normalizado (sem acento/caixa).
    data class AskAi(val prompt: String) : NexaCommand()
    // Autonomia por mapeamento de apps (Agenda/Relógio/Keep/YouTube e
    // caminhos gravados): tarefa conhecida executada por acessibilidade
    // + intents oficiais, sem IA. Ver NexaAppMaps.
    data class AppAutomation(val task: NexaAppTask) : NexaCommand()
    // Controle de tela/sistema em qualquer app, sem IA (ver
    // NexaScreenControl): rolar, auto rolagem, tocar por nome/número,
    // digitar/apagar/selecionar/copiar/colar no campo focado, rotação,
    // ler a tela só sob pedido e menu de energia. text = rótulo do
    // botão ou texto a digitar (como falado); number = item da lista.
    data class ScreenControl(
        val action: String,
        val text: String? = null,
        val number: Int? = null
    ) : NexaCommand()
    object WhatTime : NexaCommand()
    object WhatDate : NexaCommand()
    object WhatDay : NexaCommand()
    object Help : NexaCommand()
    data class Unknown(val original: String) : NexaCommand()
}

object CommandParser {

    /**
     * Minúsculas, sem acentos, pontuação vira espaço, espaços colapsados.
     * Ex.: "Você pode LIGAR a TV?!" -> "voce pode ligar a tv";
     * "7:30" -> "7 30"; "prime-video" -> "prime video".
     * Público para reusar ao casar nome de app/contato.
     */
    fun normalize(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text.lowercase()) {
            val plain = ACCENTS[ch] ?: ch
            sb.append(if (plain.isLetterOrDigit()) plain else ' ')
        }
        return sb.toString().split(' ').filter { it.isNotEmpty() }.joinToString(" ")
    }

    fun parse(raw: String): NexaCommand {
        val text = stripAffixes(normalize(raw))
        if (text.isEmpty()) return NexaCommand.Unknown(raw)
        parseStrict(text, raw)?.let { return it }
        // Frase livre só resgata o que os parsers estritos recusaram.
        parseFreePhrase(text, raw)?.let { return it }
        return NexaCommand.Unknown(raw)
    }

    /** Cadeia estrita (frases conhecidas). Null = ninguém reconheceu. */
    private fun parseStrict(text: String, raw: String): NexaCommand? {
        // IA explícita primeiro: "pergunta pra IA liga a lanterna" é
        // para a IA pensar, não para executar direto pela regra.
        parseAskAi(text)?.let { return it }
        // Apps mapeados antes de memória/rotina/YouTube/alarme: "anota
        // no keep", "cria evento na agenda" e "alarme no relógio" têm
        // destino explícito e não podem cair nos parsers genéricos.
        parseAppAutomation(text)?.let { return it }
        // Controle de tela antes de memória/música/celular: "toca em
        // parar" é botão na tela (não música), "apaga o texto" é campo
        // (não memória) e "desliga o celular" não é TV nem lanterna.
        parseScreenControl(text, raw)?.let { return it }
        parseInfo(text)?.let { return it }
        // Perguntas ancoradas no início da frase ("como está o clima",
        // "quanto é 2+2", "converte 10 km..."): não roubam memória/busca/
        // música, que têm gatilhos próprios no início.
        parseQuestions(text, raw)?.let { return it }
        parseMemoryAndLearning(text)?.let { return it }
        parseVoiceControl(text)?.let { return it }
        parseAppsExtra(text, raw)?.let { return it }
        // YouTube antes de música/celular/busca/TV: "pausa o vídeo" e
        // "toca X no youtube" são do YouTube; sem contexto de
        // youtube/vídeo ele não rouba nada ("pausa" continua TV).
        parseYoutube(text, raw)?.let { return it }
        parseMusic(text)?.let { return it }
        parseContextRef(text)?.let { return it }
        parseRoutine(text)?.let { return it }
        parsePhone(text, raw)?.let { return it }
        parseSearch(text, raw)?.let { return it }
        parseTvApp(text, raw)?.let { return it }
        if (isAlarmTrigger(text)) return parseAlarm(text) ?: NexaCommand.Unknown(raw)
        if (isTimerTrigger(text)) return parseTimer(text) ?: NexaCommand.Unknown(raw)
        parseTv(text, raw)?.let { return it }
        parseOpenApp(text, raw)?.let { return it }
        parseCall(text, raw)?.let { return it }
        return null
    }

    // ------------------------------------------------------------------ base

    private val ACCENTS: Map<Char, Char> = buildMap {
        for (c in "àáâãäå") put(c, 'a')
        for (c in "èéêë") put(c, 'e')
        for (c in "ìíîï") put(c, 'i')
        for (c in "òóôõö") put(c, 'o')
        for (c in "ùúûü") put(c, 'u')
        put('ç', 'c'); put('ñ', 'n'); put('ý', 'y'); put('ÿ', 'y')
    }

    /** Remove prefixos ("nexa", "por favor", "você pode", "quero que você"...) e sufixos equivalentes. */
    private fun stripAffixes(input: String): String {
        var text = input
        // Do mais longo para o mais curto: "quero saber" antes de "quero".
        val prefixes = listOf(
            "eu gostaria de saber", "gostaria de saber", "eu queria saber",
            "queria saber", "quero saber", "eu quero que voce", "quero que voce",
            "eu gostaria de", "gostaria de", "eu queria", "queria", "eu quero",
            "voce poderia", "voce pode", "voce consegue", "poderia",
            "da pra", "da para", "me diz", "me fala", "me conta",
            "por favor", "por gentileza", "ei nexa", "oi nexa", "ola nexa",
            "bom dia", "boa tarde", "boa noite",
            "nexa", "pode", "consegue", "quero", "entao", "olha", "escuta"
        )
        val suffixes = listOf(
            " por favor", " por gentileza", " para mim", " pra mim", " nexa",
            " ai", " viu", " beleza"
        )
        var changed = true
        while (changed && text.isNotEmpty()) {
            changed = false
            for (p in prefixes) {
                if (text == p) { text = ""; changed = true; break }
                if (text.startsWith("$p ")) {
                    val rest = text.removePrefix("$p ")
                    // "pode enviar"/"pode falar" são comandos inteiros
                    // (confirmar / voltar a falar), não cortesia.
                    if (p == "pode" && rest in setOf("enviar", "mandar", "falar")) continue
                    text = rest; changed = true; break
                }
            }
            if (changed) continue
            for (s in suffixes) {
                if (text.endsWith(s) && text.length > s.length) {
                    text = text.removeSuffix(s); changed = true; break
                }
            }
        }
        return text.trim()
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

    private fun firstNumber(tokens: List<String>): Int? {
        for (i in tokens.indices) parseNumberAt(tokens, i)?.let { return it.first }
        return null
    }

    private fun stripLeadingWords(tokens: List<String>, words: Set<String>): List<String> {
        var i = 0
        while (i < tokens.size && tokens[i] in words) i++
        return tokens.drop(i)
    }

    // ---------------------------------------------------------- rotinas

    /** Modos embutidos reconhecidos direto no parser. */
    private val BUILTIN_ROUTINES = mapOf(
        "modo cinema" to "modo cinema",
        "cinema" to "modo cinema",
        "modo trabalho" to "modo trabalho",
        "modo dormir" to "modo dormir",
        "hora de dormir" to "modo dormir",
        "desligar equipamentos" to "desligar equipamentos",
        "desliga os equipamentos" to "desligar equipamentos",
        "desligar os equipamentos" to "desligar equipamentos",
        "desliga tudo" to "desligar equipamentos"
    )

    private fun parseRoutine(text: String): NexaCommand? {
        // Agendamento por voz antes de tudo: "todo dia às 23h modo dormir",
        // "agenda o modo cinema para as 20h", "de segunda a sexta às 7h
        // modo trabalho".
        parseScheduleRoutine(text)?.let { return it }

        val verbs = listOf(
            "ativa o ", "ativar o ", "ativa a ", "ativar a ", "ativa ", "ativar ",
            "executa a rotina ", "executar a rotina ", "executa o ", "executar o ",
            "executa a ", "executar a ", "executa ", "executar ",
            "roda a rotina ", "rodar a rotina ", "roda o ", "roda a ", "roda ",
            "inicia o ", "iniciar o ", "inicia a ", "iniciar a ",
            "liga o ", "ligar o ", "coloca no ", "colocar no ", "entra no ",
            "rotina "
        )
        var name = text
        for (verb in verbs) {
            if (name.startsWith(verb)) {
                name = name.removePrefix(verb).trim()
                break
            }
        }
        BUILTIN_ROUTINES[name]?.let { return NexaCommand.RunRoutine(it) }
        // "executa a rotina <nome próprio>": o executor casa com as salvas.
        if (text.startsWith("executa a rotina ") || text.startsWith("executar a rotina ") ||
            text.startsWith("roda a rotina ") || text.startsWith("rodar a rotina ") ||
            text.startsWith("rotina ")
        ) {
            if (name.isNotBlank()) return NexaCommand.RunRoutine(name)
        }
        return null
    }

    private fun parseScheduleRoutine(text: String): NexaCommand? {
        val tokens = text.split(' ')
        val scheduleWords = listOf(
            "todo dia", "todos os dias", "toda noite", "toda manha",
            "fim de semana", "finais de semana", "dias uteis", "dia util",
            "agenda", "agendar", "agende", "programa", "programar", "programe"
        )
        val hasWeekday = tokens.any {
            it in setOf(
                "segunda", "terca", "quarta", "quinta", "sexta", "sabado", "domingo",
                "seg", "ter", "qua", "qui", "sex", "sab", "dom"
            )
        }
        if (scheduleWords.none { text.contains(it) } && !hasWeekday) return null

        // Nome da rotina: modo embutido citado na frase ou após "rotina".
        var routineName: String? = null
        for ((phrase, canonical) in BUILTIN_ROUTINES) {
            if (phrase.length > 6 && text.contains(phrase)) {
                routineName = canonical
                break
            }
        }
        if (routineName == null) {
            val idx = tokens.indexOf("rotina")
            if (idx >= 0 && idx + 1 < tokens.size) {
                val rest = tokens.drop(idx + 1)
                    .takeWhile { it !in setOf("todo", "todos", "as", "pras", "para", "pra") }
                if (rest.isNotEmpty()) routineName = rest.joinToString(" ")
            }
        }
        if (routineName == null) return null

        // Horário: "23h", "23:30" (vira "23 30"), "as 23", "as 7 e meia",
        // "7 da noite".
        val time = findClockTime(tokens) ?: return null

        // Dias da semana.
        val dayWords = mapOf(
            "domingo" to 1, "dom" to 1, "segunda" to 2, "seg" to 2,
            "terca" to 3, "ter" to 3, "quarta" to 4, "qua" to 4,
            "quinta" to 5, "qui" to 5, "sexta" to 6, "sex" to 6,
            "sabado" to 7, "sab" to 7
        )
        var days = tokens.mapNotNull { dayWords[it] }.distinct()
        // "de segunda a sexta" = dias úteis.
        if (2 in days && 6 in days && text.contains("segunda a sexta")) {
            days = listOf(2, 3, 4, 5, 6)
        }
        if (text.contains("dias uteis") || text.contains("dia util")) {
            days = listOf(2, 3, 4, 5, 6)
        }
        if (text.contains("fim de semana") || text.contains("finais de semana")) {
            days = listOf(1, 7)
        }
        return NexaCommand.ScheduleRoutine(routineName, time.first, time.second, days)
    }

    /** Acha horário de relógio nos tokens; devolve hora to minuto. */
    private fun findClockTime(tokens: List<String>): Pair<Int, Int>? {
        for (i in tokens.indices) {
            Regex("""(\d{1,2})h(\d{1,2})?""").matchEntire(tokens[i])?.let { m ->
                val hour = m.groupValues[1].toInt()
                val minute = m.groupValues[2].toIntOrNull() ?: 0
                if (hour in 0..23 && minute in 0..59) return hour to minute
            }
            val prev = tokens.getOrNull(i - 1)
            if (prev !in setOf("as", "pras", "para", "pra", "a")) continue
            if (tokens[i] == "meio" && tokens.getOrNull(i + 1) == "dia") return 12 to 0
            if (tokens[i] == "meia" && tokens.getOrNull(i + 1) == "noite") return 0 to 0
            val (hourIn, used) = parseNumberAt(tokens, i) ?: continue
            var end = i + used
            var minute = 0
            when {
                tokens.getOrNull(end) in setOf("hora", "horas") -> {
                    end++
                    if (tokens.getOrNull(end) == "e") {
                        parseMinutePart(tokens, end + 1)?.let {
                            minute = it.first; end = it.second
                        }
                    }
                }
                tokens.getOrNull(end) == "e" && isMinutePartStart(tokens, end + 1) -> {
                    parseMinutePart(tokens, end + 1)?.let {
                        minute = it.first; end = it.second
                    }
                }
                tokens[i].toIntOrNull() != null &&
                    tokens.getOrNull(end)?.toIntOrNull() != null -> {
                    minute = tokens[end].toInt(); end++
                }
            }
            if (hourIn !in 0..23 || minute !in 0..59) continue
            var hour = hourIn
            val period = if (tokens.getOrNull(end) in setOf("da", "de") &&
                tokens.getOrNull(end + 1) in setOf("manha", "madrugada", "tarde", "noite")
            ) tokens[end + 1] else null
            when (period) {
                "tarde", "noite" -> {
                    if (hour in 1..11) hour += 12
                    else if (hour == 12 && period == "noite") hour = 0
                }
                "madrugada" -> if (hour == 12) hour = 0
            }
            return hour to minute
        }
        return null
    }

    // ------------------------------------------- memória/aprendizado/voz/apps

    private fun parseMemoryAndLearning(text: String): NexaCommand? {
        // Aprendizado por voz: "quando eu disser X faca Y".
        for (marker in listOf("quando eu disser ", "quando eu falar ", "quando eu pedir ")) {
            if (text.startsWith(marker)) {
                val rest = text.removePrefix(marker)
                for (sep in listOf(" faca ", " execute ", " executa ", " voce faz ", " faz ")) {
                    val idx = rest.indexOf(sep)
                    if (idx > 0) {
                        val phrase = rest.substring(0, idx).trim()
                        val action = rest.substring(idx + sep.length).trim()
                        if (phrase.isNotBlank() && action.isNotBlank()) {
                            return NexaCommand.LearnCommand(phrase, action)
                        }
                    }
                }
            }
        }
        if (text in setOf(
                "o que voce lembra de mim", "o que voce lembra", "o que voce sabe de mim",
                "o que voce sabe sobre mim", "quais sao suas memorias", "mostra sua memoria",
                "mostre sua memoria", "lista suas memorias", "o que esta na sua memoria"
            )
        ) return NexaCommand.RecallMemory
        if (text in setOf(
                "o que conversamos ontem", "o que falamos ontem", "conversamos o que ontem",
                "o que a gente conversou ontem", "o que voce lembra de ontem"
            ) || (text.startsWith("o que conversamos") && "ontem" in text)
        ) return NexaCommand.YesterdayConversation
        if (text in setOf(
                "continue de onde paramos", "continua de onde paramos",
                "de onde paramos", "onde paramos", "continue", "continua dai"
            )
        ) return NexaCommand.ContinueLast
        if (text in setOf("desliga a memoria", "desligar a memoria", "desativa a memoria", "para de lembrar")) {
            return NexaCommand.MemoryToggle(false)
        }
        if (text in setOf("liga a memoria", "ligar a memoria", "ativa a memoria", "volta a lembrar")) {
            return NexaCommand.MemoryToggle(true)
        }
        for (prefix in listOf(
            "esqueca ", "esquece ", "apaga da memoria ", "apagar da memoria ",
            "remove da memoria ", "remover da memoria ", "esqueca de ", "esquece de "
        )) {
            if (text.startsWith(prefix)) {
                val query = text.removePrefix(prefix).trim()
                if (query.isNotBlank()) return NexaCommand.ForgetMemory(query)
            }
        }
        if (text in setOf("esqueca tudo", "apaga tudo da memoria", "limpa sua memoria", "limpar a memoria")) {
            return NexaCommand.ForgetMemory("tudo")
        }
        // "salve isso na memoria" sem conteúdo: executor usa a última frase.
        if (text in setOf(
                "salve isso na memoria", "salva isso na memoria", "guarda isso na memoria",
                "salve na memoria", "salva na memoria", "guarde isso", "guarda isso"
            )
        ) return NexaCommand.Remember("", "conversa")
        for (prefix in listOf(
            "lembra que ", "lembre que ", "lembra de que ", "guarda que ", "guarde que ",
            "salva que ", "salve que ", "anota que ", "anote que ",
            "salva na memoria que ", "salve na memoria que ", "guarda na memoria que ",
            "lembra ", "lembre "
        )) {
            if (text.startsWith(prefix)) {
                val content = text.removePrefix(prefix).trim()
                if (content.length >= 3) {
                    return NexaCommand.Remember(content, memoryCategory(content))
                }
            }
        }
        return null
    }

    private fun memoryCategory(content: String): String = when {
        listOf("tv", "televisao", "celular", "fone", "caixa de som", "aparelho", "dispositivo")
            .any { it in content } -> "dispositivos"
        listOf("prefiro", "preferencia", "gosto de", "nao gosto", "meu favorito", "minha favorita")
            .any { it in content } -> "preferencias"
        listOf("tarefa", "projeto", "preciso fazer", "tenho que", "compromisso", "reuniao")
            .any { it in content } -> "tarefas"
        else -> "pessoal"
    }

    private fun parseVoiceControl(text: String): NexaCommand? {
        return when (text) {
            "fale mais devagar", "fala mais devagar", "fale devagar", "fala devagar",
            "mais devagar" -> NexaCommand.VoiceControl("slower")
            "fale mais rapido", "fala mais rapido", "fale rapido", "fala rapido",
            "mais rapido" -> NexaCommand.VoiceControl("faster")
            "repita o que disse", "repete o que disse", "repita", "repete",
            "o que voce disse", "fala de novo" -> NexaCommand.VoiceControl("repeat")
            "responda por texto", "responde por texto", "so por texto", "sem voz",
            "para de falar", "fica quieto", "silencio" -> NexaCommand.VoiceControl("text_only")
            "responda por voz", "responde por voz", "volta a falar", "pode falar",
            "fale comigo" -> NexaCommand.VoiceControl("voice_on")
            "mude sua voz", "muda sua voz", "troca sua voz", "troque sua voz",
            "outra voz" -> NexaCommand.VoiceControl("change_voice")
            "sim", "confirma", "confirmo", "pode enviar", "pode mandar", "envia", "manda" ->
                NexaCommand.ConfirmPending(true)
            "nao", "cancela", "cancelar", "nao envia", "nao manda" ->
                NexaCommand.ConfirmPending(false)
            else -> null
        }
    }

    private fun parseAppsExtra(text: String, raw: String): NexaCommand? {
        if (text in setOf(
                "fecha o aplicativo", "fechar o aplicativo", "fecha o app", "fechar o app",
                "fecha esse aplicativo", "fecha esse app", "fecha isso", "sai do aplicativo",
                "sai desse app", "encerra o aplicativo"
            )
        ) return NexaCommand.CloseApp

        // WhatsApp: "manda mensagem no whatsapp pra maria dizendo chego ja"
        if ("whatsapp" in text && ("mensagem" in text || "msg" in text)) {
            val cleaned = text
                .replace("no whatsapp", " ").replace("pelo whatsapp", " ")
                .replace("whatsapp", " ")
                .replace(Regex("\\s+"), " ").trim()
            val m = Regex(
                "^(?:manda|mande|envia|envie|mandar|enviar)(?: uma)? mensagem (?:para|pra|pro) (.+?)(?: dizendo| falando| com o texto| :)? (.+)$"
            ).find(cleaned)
            if (m != null) {
                return NexaCommand.WhatsAppMessage(m.groupValues[1].trim(), m.groupValues[2].trim())
            }
            val m2 = Regex(
                "^(?:manda|mande|envia|envie)(?: uma)? mensagem (?:para|pra|pro) (.+)$"
            ).find(cleaned)
            if (m2 != null) return NexaCommand.WhatsAppMessage(m2.groupValues[1].trim(), null)
        }

        // Site pelo endereço falado/digitado. Usa o raw para preservar pontos.
        val rawLower = raw.lowercase()
        val sitePrefixes = listOf("abre o site ", "abrir o site ", "abre o endereco ", "vai para o site ", "acessa o site ", "acessar o site ")
        for (prefix in sitePrefixes) {
            val idx = rawLower.indexOf(prefix.removeSuffix(" "))
            if (idx >= 0 && text.startsWith(prefix.trim())) {
                var address = raw.substring(idx + prefix.length).trim()
                    .trim('.', ',', '!', '?', '"')
                address = address.replace(Regex("(?i)\\s+ponto\\s+"), ".")
                    .replace(Regex("(?i)\\s+barra\\s+"), "/")
                    .replace(" ", "")
                if (address.isNotBlank()) return NexaCommand.OpenSite(address)
            }
        }
        // "abre exemplo.com" digitado.
        val domain = Regex("^(?:abre|abrir|acessa|acessar)\\s+([a-z0-9-]+(?:\\.[a-z0-9-]+)+\\S*)$")
            .find(rawLower.trim())
        if (domain != null) return NexaCommand.OpenSite(domain.groupValues[1])
        return null
    }


    // ------------------------------------------- apps mapeados (autonomia)

    /**
     * Tarefas dentro dos apps mapeados do Fernando: Google Agenda,
     * Relógio, Google Keep e YouTube, mais caminhos gravados. Só casa
     * com destino explícito (nome do app ou objeto inequívoco como
     * "evento"/"cronômetro"), para não roubar comandos genéricos:
     * "alarme para as 7" continua SetAlarm, "anota que..." continua
     * memória e "toca música" continua arquivo do aparelho.
     */
    private fun parseAppAutomation(text: String): NexaCommand? {
        fun task(
            app: String, action: String, text: String? = null,
            hour: Int? = null, minute: Int? = null, dayOffset: Int = 0,
            seconds: Int? = null, items: List<String> = emptyList()
        ) = NexaCommand.AppAutomation(
            NexaAppTask(app, action, text, hour, minute, dayOffset, seconds, items)
        )
        val tokens = text.split(' ')

        // Cancelar automação em andamento / gravação de caminho.
        if (text in setOf(
                "cancela a automacao", "cancelar automacao", "cancela automacao",
                "para a automacao", "parar a automacao", "para automacao"
            )
        ) return task("", NexaAppMaps.CANCEL)
        if (text in setOf(
                "para de gravar o caminho", "para de gravar caminho",
                "termina de gravar o caminho", "encerra a gravacao do caminho",
                "para a gravacao do caminho", "salva o caminho gravado"
            )
        ) return task("", NexaAppMaps.RECORD_STOP)
        Regex("""^(?:grava|gravar|grave|comeca a gravar|inicia a gravacao d[eo]) (?:um |o )?caminho (?:chamado |com o nome |de nome )?(.+)$""")
            .matchEntire(text)?.let {
                val name = it.groupValues[1].trim()
                if (name.isNotBlank()) return task("", NexaAppMaps.RECORD_START, name)
            }
        Regex("""^(?:executa|executar|roda|rodar|faz|fazer) (?:o )?caminho (.+)$""")
            .matchEntire(text)?.let {
                val name = it.groupValues[1].trim()
                if (name.isNotBlank()) return task("", NexaAppMaps.RECORD_RUN, name)
            }
        if (text in setOf(
                "lista os caminhos gravados", "quais caminhos gravados",
                "mostra os caminhos gravados", "meus caminhos gravados",
                "lista caminhos gravados"
            )
        ) return task("", NexaAppMaps.RECORD_LIST)
        Regex("""^(?:apaga|apagar|exclui|excluir|remove|remover) (?:o )?caminho (.+)$""")
            .matchEntire(text)?.let {
                val name = it.groupValues[1].trim()
                if (name.isNotBlank()) return task("", NexaAppMaps.RECORD_DELETE, name)
            }

        val mentionsCalendar = text.contains("google agenda") ||
            text.contains("calendario") ||
            (text.contains("agenda") && text.contains("evento"))
        val mentionsKeep = "keep" in tokens
        val mentionsClock = text.contains("relogio") || text.contains("cronometro")

        // ---------------------------------------------------------- Agenda
        if (mentionsCalendar || text.contains("evento")) {
            if (text.contains("hoje") && tokens.first() in setOf("abre", "abrir", "mostra", "mostrar", "vai")) {
                return task(NexaAppMaps.APP_CALENDAR, NexaAppMaps.OPEN_TODAY)
            }
            if ((text.contains("semana") || text.contains("semanal")) &&
                tokens.first() in setOf("abre", "abrir", "mostra", "mostrar", "vai")
            ) {
                return task(NexaAppMaps.APP_CALENDAR, NexaAppMaps.OPEN_WEEK)
            }
            Regex("""^(?:busca|buscar|procura|procurar|pesquisa|pesquisar) (?:o |um )?evento (.+?)(?: na (?:google )?agenda| no calendario)?$""")
                .matchEntire(text)?.let {
                    val query = it.groupValues[1].trim()
                    if (query.isNotBlank()) {
                        return task(NexaAppMaps.APP_CALENDAR, NexaAppMaps.SEARCH_EVENT, query)
                    }
                }
            if (text.contains("evento") && tokens.first() in setOf(
                    "cria", "criar", "crie", "marca", "marcar", "marque",
                    "agenda", "agendar", "agende", "adiciona", "adicionar",
                    "coloca", "colocar", "poe", "novo"
                )
            ) {
                // Título = o que sobra sem verbo/"evento"/destino/data/hora.
                var title = text
                    .replace(Regex("""^(?:cria|criar|crie|marca|marcar|marque|agenda|agendar|agende|adiciona|adicionar|coloca|colocar|poe|novo) (?:um |o |uma )?evento ?"""), "")
                    .replace(Regex("""\b(?:na|no) (?:google )?(?:agenda|calendario)\b"""), " ")
                    .replace(Regex("""\b(?:amanha|hoje|depois de amanha)\b"""), " ")
                    .replace(Regex("""\b(?:as|pras|para as|pra as) \d{1,2}(?:h\d{0,2}| \d{1,2})?\b"""), " ")
                    .replace(Regex("""\b\d{1,2}h\d{0,2}\b"""), " ")
                    .replace(Regex("""\s+"""), " ").trim()
                    .removePrefix("de ").removePrefix("para ").trim()
                if (title.isBlank()) title = "Novo evento"
                val time = findClockTime(tokens)
                val dayOffset = when {
                    text.contains("depois de amanha") -> 2
                    text.contains("amanha") -> 1
                    else -> 0
                }
                return task(
                    NexaAppMaps.APP_CALENDAR, NexaAppMaps.CREATE_EVENT, title,
                    hour = time?.first, minute = time?.second, dayOffset = dayOffset
                )
            }
            if (mentionsCalendar && tokens.first() in setOf("abre", "abrir", "entra")) {
                return task(NexaAppMaps.APP_CALENDAR, NexaAppMaps.OPEN_TODAY)
            }
        }

        // ------------------------------------------------------------ Keep
        if (mentionsKeep) {
            Regex("""^(?:busca|buscar|procura|procurar|pesquisa|pesquisar) (?:a |uma )?nota (.+?)(?: no keep)?$""")
                .matchEntire(text)?.let {
                    val query = it.groupValues[1].trim()
                    if (query.isNotBlank()) {
                        return task(NexaAppMaps.APP_KEEP, NexaAppMaps.SEARCH_NOTE, query)
                    }
                }
            Regex("""^(?:fixa|fixar|fixe) (?:a )?nota (.+?)(?: no keep)?$""")
                .matchEntire(text)?.let {
                    val query = it.groupValues[1].trim()
                    if (query.isNotBlank()) {
                        return task(NexaAppMaps.APP_KEEP, NexaAppMaps.PIN_NOTE, query)
                    }
                }
            // Lista: "cria uma lista de compras no keep com leite, pao e ovos"
            // (vírgulas somem na normalização; itens vêm depois de "com").
            if (text.contains("lista")) {
                val afterCom = text.substringAfter(" com ", "")
                val items = afterCom
                    .removeSuffix(" no keep").trim()
                    .split(Regex("""\s+e\s+"""))
                    .map { it.trim() }.filter { it.isNotEmpty() }
                if (items.isNotEmpty()) {
                    return task(
                        NexaAppMaps.APP_KEEP, NexaAppMaps.CREATE_LIST,
                        text = items.joinToString("\n"), items = items
                    )
                }
            }
            Regex("""^(?:cria|criar|crie|anota|anotar|anote|salva|salvar|escreve|escrever|nova|novo) (?:uma |um )?nota (?:no keep )?(?:dizendo |com o texto |escrito )?(.+)$""")
                .matchEntire(text)?.let {
                    val note = it.groupValues[1].removeSuffix(" no keep").trim()
                    if (note.isNotBlank()) {
                        return task(NexaAppMaps.APP_KEEP, NexaAppMaps.CREATE_NOTE, note)
                    }
                }
            Regex("""^(?:anota|anotar|anote|salva|salvar|escreve|escrever) no keep (.+)$""")
                .matchEntire(text)?.let {
                    val note = it.groupValues[1].trim()
                    if (note.isNotBlank()) {
                        return task(NexaAppMaps.APP_KEEP, NexaAppMaps.CREATE_NOTE, note)
                    }
                }
            Regex("""^(?:anota|anotar|anote|salva|salvar|escreve|escrever) (.+?) no keep$""")
                .matchEntire(text)?.let {
                    val note = it.groupValues[1].trim()
                    if (note.isNotBlank()) {
                        return task(NexaAppMaps.APP_KEEP, NexaAppMaps.CREATE_NOTE, note)
                    }
                }
        }

        // --------------------------------------------------------- Relógio
        if (text.contains("cronometro")) {
            return when {
                text.contains("pausa") || text.contains("para o") ||
                    text.contains("parar") ->
                    task(NexaAppMaps.APP_CLOCK, NexaAppMaps.STOPWATCH_PAUSE)
                text.contains("zera") || text.contains("zerar") ||
                    text.contains("redefine") || text.contains("reinicia") ->
                    task(NexaAppMaps.APP_CLOCK, NexaAppMaps.STOPWATCH_RESET)
                else -> task(NexaAppMaps.APP_CLOCK, NexaAppMaps.STOPWATCH_START)
            }
        }
        if (mentionsClock) {
            if (text.contains("alarme") && tokens.first() in setOf(
                    "abre", "abrir", "mostra", "mostrar", "vai", "ver"
                )
            ) {
                return task(NexaAppMaps.APP_CLOCK, NexaAppMaps.OPEN_ALARMS)
            }
            if (text.contains("timer") || text.contains("temporizador")) {
                val duration = parseDuration(tokens)
                if (duration != null && duration.seconds > 0) {
                    return task(
                        NexaAppMaps.APP_CLOCK, NexaAppMaps.CREATE_TIMER,
                        seconds = duration.seconds
                    )
                }
            }
            if (text.contains("alarme") || text.contains("despertador")) {
                val time = findClockTime(tokens)
                if (time != null) {
                    return task(
                        NexaAppMaps.APP_CLOCK, NexaAppMaps.CREATE_ALARM,
                        hour = time.first, minute = time.second
                    )
                }
            }
        }

        // --------------------------------------------------------- YouTube
        // Buscar E tocar o primeiro resultado (a busca sozinha continua
        // no parser do YouTube).
        if ("youtube" in tokens &&
            (text.contains("primeiro resultado") || text.contains("primeiro video")) &&
            (text.contains("toca") || text.contains("tocar") ||
                text.contains("abre") || text.contains("abrir") ||
                text.contains("busca") || text.contains("procura"))
        ) {
            var query = text
                .replace("no youtube", " ").replace("youtube", " ")
                .replace(Regex("""^(?:busca|buscar|procura|procurar|pesquisa|pesquisar|toca|tocar|abre|abrir) """), "")
                .replace(Regex("""\b(?:e )?(?:toca|tocar|abre|abrir) (?:o )?primeiro (?:resultado|video)\b"""), " ")
                .replace(Regex("""\bprimeiro (?:resultado|video) de\b"""), " ")
                .replace(Regex("""\s+"""), " ").trim()
                .removePrefix("de ").trim()
            if (query.isNotBlank()) {
                return task(NexaAppMaps.APP_YOUTUBE, NexaAppMaps.YOUTUBE_SEARCH_PLAY, query)
            }
        }
        return null
    }

    // ------------------------------------------------------------- YouTube

    /**
     * Comandos do YouTube no celular. Exige contexto inequívoco
     * ("youtube", "vídeo", "shorts", "canal" com verbo próprio...):
     * "pausa"/"aumenta o volume" sozinhos continuam TV, "toca música"
     * sem "no youtube" continua arquivo do aparelho e qualquer frase
     * "na tv" continua sendo da TV.
     */
    private fun parseYoutube(text: String, raw: String): NexaCommand? {
        val tokens = text.split(' ')
        if ("tv" in tokens || "televisao" in tokens) return null
        fun act(action: String, query: String? = null, amount: Int? = null) =
            NexaCommand.YoutubeAction(action, query, amount)
        fun has(vararg words: String) = words.any { it in tokens }
        val yt = "youtube" in tokens
        val video = has("video", "videos")
        // Frase sem o contexto, para casar o verbo/objeto.
        val core = tokens.filter { it != "youtube" }
            .joinToString(" ")
            .replace(" no ", " ").replace(" do ", " ").replace(" de ", " ")
            .replace(Regex("\\s+"), " ").trim()
            .removeSuffix(" no").removeSuffix(" do").trim()

        // Abrir o app / navegação por deep link.
        if (text in setOf(
                "abre o youtube", "abrir o youtube", "abre youtube",
                "abrir youtube", "entra no youtube", "entrar no youtube"
            )
        ) return act(NexaYoutube.OPEN)
        val navigation = listOf(
            listOf("shorts") to "shorts",
            listOf("inscricoes", "minhas inscricoes") to "subscriptions",
            listOf("historico") to "history",
            listOf("biblioteca") to "library",
            listOf("playlists", "minhas playlists", "listas de reproducao") to "playlists",
            listOf("videos curtidos", "curtidos", "meus curtidos") to "liked",
            listOf("downloads", "videos baixados", "baixados") to "downloads",
            listOf("meu canal", "minha pagina", "meu perfil") to "my_channel",
            listOf("pagina inicial", "tela inicial", "inicio") to "home"
        )
        val navVerb = tokens.first() in setOf(
            "abre", "abrir", "abra", "mostra", "mostrar", "vai", "ir", "entra", "entrar"
        )
        if (navVerb) {
            for ((names, target) in navigation) {
                val mentioned = names.any { name ->
                    text.contains(name) &&
                        // "abre a biblioteca/histórico/início" sem youtube é
                        // ambíguo; shorts e vídeos curtidos são inequívocos.
                        (yt || name in setOf("shorts", "videos curtidos"))
                }
                if (mentioned) return act(NexaYoutube.NAVIGATE, target)
            }
        }

        // Busca: "procura no youtube X", "buscar X no youtube" e
        // variantes da lista (música, vídeos sobre, canais, tutoriais,
        // recentes). Sem termo = pergunta do executor (Unknown aqui
        // preserva o comportamento de "pesquisa no youtube").
        parseYoutubeSearch(text, raw)?.let { return it }

        // Tocar música/artista/álbum/playlist NO YouTube (sem youtube é
        // arquivo do aparelho, resolvido em parseMusic).
        if (yt) {
            Regex("""^(?:toca|tocar|reproduz|reproduzir|poe|coloca|ouvir|escutar) (.+)$""")
                .matchEntire(core)?.let { match ->
                    var query = match.groupValues[1].trim()
                        .removeSuffix(" pra tocar").trim()
                    val mood = when {
                        query.contains("relaxante") -> "musicas relaxantes"
                        query.contains("dormir") -> "musica para dormir"
                        query.contains("estudar") -> "musica para estudar"
                        else -> null
                    }
                    if (mood != null) return NexaCommand.YoutubeAction(NexaYoutube.SEARCH, mood, null, "music")
                    query = query
                        .removePrefix("a musica ").removePrefix("uma musica ")
                        .removePrefix("musica ").removePrefix("musicas de ")
                        .removePrefix("musicas do ").removePrefix("musicas da ")
                        .removePrefix("o artista ").removePrefix("artista ")
                        .removePrefix("o album ").removePrefix("album ")
                        .removePrefix("a playlist ").removePrefix("playlist ")
                        .removePrefix("de ").removePrefix("do ").removePrefix("da ")
                        .trim()
                    if (query.isNotBlank() && query !in setOf("video", "musica")) {
                        return NexaCommand.YoutubeAction(NexaYoutube.SEARCH, query, null, "music")
                    }
                }
            if (core in setOf(
                    "toca musica relaxante", "toca musicas relaxantes",
                    "musica relaxante", "musicas relaxantes"
                )
            ) return NexaCommand.YoutubeAction(NexaYoutube.SEARCH, "musicas relaxantes", null, "music")
        }

        // Reprodução: exige youtube/vídeo (ou forma inequívoca).
        val playbackContext = yt || video
        if (playbackContext) {
            val seconds = firstNumber(tokens)
            when {
                core in setOf(
                    "pausa video", "pausar video", "pausa o video",
                    "pausar o video", "para video", "para o video", "pausa",
                    "pausar"
                ) && (video || yt) -> return act(NexaYoutube.PAUSE)
                core in setOf(
                    "reproduz video", "reproduzir video", "reproduz o video",
                    "continua video", "continua o video",
                    "continuar reproducao", "continua reproducao",
                    "continua", "continuar", "da play", "play", "retoma",
                    "retomar"
                ) -> return act(NexaYoutube.PLAY)
                core.contains("proximo video") || core.contains("proxima musica") ||
                    core in setOf("proximo", "passa video", "pula video") ->
                    return act(NexaYoutube.NEXT)
                core.contains("video anterior") || core.contains("musica anterior") ||
                    core in setOf("anterior") ->
                    return act(NexaYoutube.PREVIOUS)
                core.contains("inicio") || core.contains("comeco") ||
                    core.contains("reinicia") || core.contains("recomeca") ->
                    return act(NexaYoutube.RESTART)
                core.startsWith("avanca") || core.startsWith("avancar") ||
                    core.contains("adianta") ->
                    return act(NexaYoutube.FORWARD, amount = seconds ?: 10)
                core.startsWith("volta") || core.startsWith("voltar") ||
                    core.contains("retrocede") || core.contains("retroceder") ->
                    return act(NexaYoutube.BACKWARD, amount = seconds ?: 10)
            }
        }

        // Volume do vídeo/youtube = fluxo de mídia do celular.
        if ((yt || video) && has("volume", "som")) {
            val steps = (firstNumber(tokens) ?: 1).coerceIn(1, 20)
            return when {
                has("silencia", "silenciar", "mudo", "cala") -> act(NexaYoutube.MUTE)
                core.contains("ativa o som") || core.contains("tira do mudo") ||
                    core.contains("volta o som") -> act(NexaYoutube.UNMUTE)
                has("aumenta", "aumentar", "sobe", "subir") ||
                    core.contains("mais alto") ->
                    act(NexaYoutube.VOLUME_UP, amount = steps)
                has("diminui", "diminuir", "abaixa", "abaixar", "baixa") ||
                    core.contains("mais baixo") ->
                    act(NexaYoutube.VOLUME_DOWN, amount = steps)
                else -> null
            }
        }
        if ((yt || video) && (core.startsWith("silencia") || core == "silenciar")) {
            return act(NexaYoutube.MUTE)
        }
        if ((yt || video) && (core.contains("ativa o som") || core.contains("tira do mudo"))) {
            return act(NexaYoutube.UNMUTE)
        }

        // Velocidade (botão na tela do vídeo).
        if (has("velocidade") && (yt || video || core.contains("reproducao"))) {
            return when {
                has("normal") -> act(NexaYoutube.SPEED_NORMAL)
                has("aumenta", "aumentar", "mais", "rapido", "rapida") ->
                    act(NexaYoutube.SPEED_UP)
                has("diminui", "diminuir", "menos", "devagar", "lento", "lenta") ->
                    act(NexaYoutube.SPEED_DOWN)
                else -> null
            }
        }

        // Tela cheia / legendas / descrição / modo ambiente.
        if (core.contains("tela cheia") && (yt || video || core.contains("ativa") ||
                core.contains("sai") || core.contains("coloca") || core.contains("poe"))
        ) {
            return if (core.contains("sai") || core.contains("sair") ||
                core.contains("desativa") || core.contains("fecha")
            ) act(NexaYoutube.FULLSCREEN_OFF) else act(NexaYoutube.FULLSCREEN_ON)
        }
        if (has("legendas", "legenda") && (yt || video)) {
            return if (has("desativa", "desativar", "tira", "tirar", "desliga", "remove")) {
                act(NexaYoutube.CAPTIONS_OFF)
            } else {
                act(NexaYoutube.CAPTIONS_ON)
            }
        }
        if (core.contains("modo ambiente") && (yt || video)) {
            return act(NexaYoutube.AMBIENT_MODE)
        }
        if (core.contains("descricao") && (yt || video)) {
            return act(NexaYoutube.DESCRIPTION)
        }

        // Primeiro resultado da busca (botão na tela de resultados).
        if (core.contains("primeiro resultado") || core.contains("primeiro video")) {
            return act(NexaYoutube.OPEN_FIRST_RESULT)
        }

        // Repetir / aleatório (playlist tocando).
        if ((yt || video || core.contains("playlist") || core.contains("musica")) &&
            (core.contains("repetir") || core.contains("repete"))
        ) return act(NexaYoutube.REPEAT)
        if ((yt || video || core.contains("playlist") || core.contains("musica")) &&
            (core.contains("aleatorio") || core.contains("aleatoria") ||
                core.contains("embaralha"))
        ) return act(NexaYoutube.SHUFFLE)

        // Canal/vídeo: inscrever, curtir, salvar, compartilhar.
        if (core.contains("inscrev") && (yt || core.contains("canal"))) {
            return act(NexaYoutube.SUBSCRIBE)
        }
        if ((core.contains("descurte") || core.contains("descurtir") ||
                core.contains("nao gostei")) && (yt || video)
        ) return act(NexaYoutube.DISLIKE)
        if ((core.contains("curte") || core.contains("curtir") ||
                core.contains("gostei")) && (yt || video)
        ) return act(NexaYoutube.LIKE)
        if ((core.contains("favorito") || core.contains("assistir mais tarde")) &&
            (yt || video)
        ) return act(NexaYoutube.SAVE_FAVORITE)
        if (core.contains("compartilha") && (yt || video)) {
            return act(NexaYoutube.SHARE)
        }
        return null
    }

    /** Busca no YouTube com as variantes da lista do Fernando. */
    private fun parseYoutubeSearch(text: String, raw: String): NexaCommand? {
        val tokens = text.split(' ')
        val verbs = setOf(
            "pesquisa", "pesquisar", "pesquise", "procura", "procurar",
            "procure", "busca", "buscar", "busque"
        )
        if (tokens[0] !in verbs) return null
        var rest = tokens.drop(1)
        var youtube = false
        when {
            rest.size >= 2 && rest[0] == "no" && rest[1] == "youtube" -> {
                youtube = true; rest = rest.drop(2)
            }
            rest.size >= 2 && rest[rest.size - 2] == "no" &&
                rest.last() == "youtube" -> {
                youtube = true; rest = rest.dropLast(2)
            }
        }
        if (!youtube) return null
        rest = stripLeadingWords(rest, setOf("por"))
        if (rest.isEmpty()) return NexaCommand.Unknown(raw)
        var query = rest.joinToString(" ")
        var filter: String? = null
        when {
            query.startsWith("musica ") || query.startsWith("musicas ") -> {
                filter = "music"
                query = query.removePrefix("musicas ").removePrefix("musica ")
                    .removePrefix("de ").removePrefix("do ").removePrefix("da ")
            }
            query.startsWith("videos sobre ") || query.startsWith("video sobre ") -> {
                query = query.removePrefix("videos sobre ")
                    .removePrefix("video sobre ")
            }
            query.startsWith("videos recentes sobre ") ||
                query.startsWith("video recente sobre ") ||
                query.startsWith("recentes sobre ") -> {
                filter = "recent"
                query = query.removePrefix("videos recentes sobre ")
                    .removePrefix("video recente sobre ")
                    .removePrefix("recentes sobre ")
            }
            query.startsWith("canais ") || query.startsWith("canal ") -> {
                filter = "channel"
                query = query.removePrefix("canais ").removePrefix("canal ")
                    .removePrefix("de ").removePrefix("do ").removePrefix("da ")
            }
            query.startsWith("tutoriais de ") || query.startsWith("tutorial de ") ||
                query.startsWith("tutoriais ") || query.startsWith("tutorial ") -> {
                query = "tutorial " + query
                    .removePrefix("tutoriais de ").removePrefix("tutorial de ")
                    .removePrefix("tutoriais ").removePrefix("tutorial ")
            }
            query.startsWith("playlists ") || query.startsWith("playlist ") -> {
                filter = "playlist"
                query = query.removePrefix("playlists ").removePrefix("playlist ")
                    .removePrefix("de ").removePrefix("do ").removePrefix("da ")
            }
        }
        query = query.trim()
        if (query.isEmpty()) return NexaCommand.Unknown(raw)
        // Busca comum mantém o comando antigo (compatibilidade/testes);
        // variantes com filtro usam YoutubeAction.
        return if (filter == null) {
            NexaCommand.YoutubeSearch(query)
        } else {
            NexaCommand.YoutubeAction(NexaYoutube.SEARCH, query, null, filter)
        }
    }


    private fun parseMusic(text: String): NexaCommand? {
        // Música na TV é app da TV, não arquivo do aparelho.
        val tokens = text.split(' ')
        if ("tv" in tokens || "televisao" in tokens) return null
        if (text in setOf(
                "minhas musicas", "mostra minhas musicas", "lista minhas musicas",
                "quais musicas eu tenho", "quais sao minhas musicas", "musicas do aparelho",
                "arquivos de musica", "meus arquivos de musica"
            )
        ) return NexaCommand.ListMusic
        if (text in setOf(
                "toca musica", "tocar musica", "reproduz musica", "reproduzir musica",
                "toca minhas musicas", "tocar minhas musicas", "toca uma musica",
                "poe uma musica", "coloca uma musica", "toca ai uma musica",
                "coloca uma musica pra tocar", "poe uma musica pra tocar",
                "coloca musica pra tocar", "poe musica pra tocar",
                "ouvir musica", "ouvir uma musica", "escutar musica",
                "escutar uma musica"
            )
        ) return NexaCommand.PlayMusic(null)
        // "coloca/poe <artista> pra tocar", "ouvir <artista>".
        Regex("""^(coloca|poe|ouvir|escutar) (.+?) pra tocar$""").matchEntire(text)?.let {
            val query = it.groupValues[2].trim()
                .removePrefix("uma musica de ").removePrefix("musica de ")
                .removePrefix("musicas de ").removePrefix("uma musica do ")
                .removePrefix("musica do ").removePrefix("musica da ")
                .removePrefix("musicas do ").removePrefix("musicas da ")
            if (query.isNotBlank() && query !in setOf("uma musica", "musica", "netflix", "youtube")) {
                return NexaCommand.PlayMusic(query)
            }
            if (query in setOf("uma musica", "musica")) return NexaCommand.PlayMusic(null)
        }
        // "toca <nome/artista>", "reproduz <nome>", "poe <nome> pra tocar"
        for (prefix in listOf("toca ", "tocar ", "reproduz ", "reproduzir ", "poe pra tocar ", "coloca pra tocar ")) {
            if (text.startsWith(prefix)) {
                var query = text.removePrefix(prefix).trim()
                query = query.removePrefix("a musica ").removePrefix("o audio ")
                    .removePrefix("musica ").removePrefix("musicas de ")
                    .removePrefix("musicas do ").removePrefix("musicas da ")
                    .removeSuffix(" pra tocar").trim()
                // Não roubar comandos de TV/mídia conhecidos.
                if (query.isNotBlank() && query !in setOf("tv", "a tv", "netflix", "youtube")) {
                    return NexaCommand.PlayMusic(query)
                }
            }
        }
        return null
    }

    private fun parseContextRef(text: String): NexaCommand? {
        return when (text) {
            "aumenta mais", "aumentar mais", "mais volume", "sobe mais" ->
                NexaCommand.ContextRef("more")
            "diminui mais", "diminuir mais", "menos volume", "baixa mais" ->
                NexaCommand.ContextRef("less")
            "de novo", "faz de novo", "repete isso", "outra vez" ->
                NexaCommand.ContextRef("again")
            "liga ela de novo", "liga ela", "liga ele", "liga isso" ->
                NexaCommand.ContextRef("turn_on_it")
            "desliga ela", "desliga ele", "desliga isso", "desliga ela de novo" ->
                NexaCommand.ContextRef("turn_off_it")
            else -> null
        }
    }

    // ------------------------------------------- perguntas gerais / frase livre

    private val LANGUAGES = setOf(
        "ingles", "espanhol", "frances", "alemao", "italiano", "portugues",
        "japones", "chines", "coreano", "russo", "arabe", "hindi", "holandes",
        "sueco", "noruegues", "dinamarques", "polones", "turco", "grego",
        "hebraico", "tailandes", "vietnamita", "indonesio", "ucraniano",
        "tcheco", "hungaro", "romeno", "finlandes"
    )

    /** Moeda falada (singular/plural) -> singular normalizado. */
    private val CURRENCIES = mapOf(
        "dolar" to "dolar", "dolares" to "dolar",
        "euro" to "euro", "euros" to "euro",
        "libra" to "libra", "libras" to "libra",
        "iene" to "iene", "ienes" to "iene",
        "peso" to "peso", "pesos" to "peso",
        "real" to "real", "reais" to "real",
        "bitcoin" to "bitcoin", "bitcoins" to "bitcoin",
        "ethereum" to "ethereum", "franco" to "franco", "francos" to "franco",
        "yuan" to "yuan", "rublo" to "rublo", "rublos" to "rublo",
        "coroa" to "coroa", "coroas" to "coroa"
    )

    /**
     * Perguntas ancoradas no início: tradução, clima, notícias, câmbio,
     * conversão de unidade e calculadora (nesta ordem — "quanto é 10
     * dólares em reais" é câmbio, "quanto é 1 hora em minutos" é
     * conversão, só o resto é conta). Null deixa a cadeia estrita seguir:
     * "quanto tem de bateria" e "quanto é a bateria" continuam bateria.
     */
    private fun parseQuestions(text: String, raw: String): NexaCommand? {
        // Tradução: query "termo|idioma". Idioma fora da lista não casa
        // ("como se diz X em casa" continua Unknown, não inventa idioma).
        val translatePatterns = listOf(
            Regex("""^como se (?:diz|fala) (.+) em ([a-z]+)$"""),
            Regex("""^(?:traduz|traduza|traduzir) (.+) (?:para|pra|em) (?:o |a )?([a-z]+)$"""),
            Regex("""^o que significa (.+) em ([a-z]+)$"""),
            Regex("""^como e (.+) em ([a-z]+)$""")
        )
        for (pattern in translatePatterns) {
            val match = pattern.matchEntire(text) ?: continue
            val term = match.groupValues[1].trim()
            val language = match.groupValues[2]
            if (term.isNotEmpty() && language in LANGUAGES) {
                return NexaCommand.GeneralQuestion(
                    NexaQuestions.KIND_TRANSLATE, "$term|$language"
                )
            }
        }

        // Clima. "tempo" sozinho não entra; "quanto tempo falta" também não.
        parseWeather(text)?.let { return it }

        // Notícias.
        if (Regex(
                """^(?:quais sao as|quais as|quais|ultimas|as ultimas|as|mostra as)? ?""" +
                    """(?:noticias|manchetes)(?: (?:de hoje|do dia|de agora|agora|hoje))?$"""
            ).matches(text)
        ) return NexaCommand.GeneralQuestion(NexaQuestions.KIND_NEWS, "hoje")
        Regex("""^(?:noticias|manchetes) (?:sobre|de|do|da) (.+)$""")
            .matchEntire(text)?.let {
                return NexaCommand.GeneralQuestion(
                    NexaQuestions.KIND_NEWS, it.groupValues[1].trim()
                )
            }
        Regex("""^o que aconteceu (hoje|agora|ontem|no mundo|no brasil)$""")
            .matchEntire(text)?.let {
                return NexaCommand.GeneralQuestion(
                    NexaQuestions.KIND_NEWS, it.groupValues[1]
                )
            }

        // Câmbio (executor busca a taxa; aqui só classifica).
        val currencyAlt = CURRENCIES.keys.sortedByDescending { it.length }
            .joinToString("|")
        Regex(
            """^(?:converte|converter|transforma|quanto e|quanto da|quanto vale)? ?""" +
                """([0-9]+|um|uma|dois|duas|tres|quatro|cinco|dez|vinte|cem|mil) """ +
                """($currencyAlt) (?:para|pra|em) ($currencyAlt)$"""
        ).matchEntire(text)?.let {
            val query = "${it.groupValues[1]} ${it.groupValues[2]} " +
                "para ${it.groupValues[3]}"
            return NexaCommand.GeneralQuestion(NexaQuestions.KIND_CURRENCY, query)
        }
        val quotePatterns = listOf(
            Regex("""^quanto (?:vale|esta|custa|e) (?:um |uma |o |a )?($currencyAlt)(?: hoje| agora)?$"""),
            Regex("""^(?:cotacao|preco|valor) (?:do|da|de) ($currencyAlt)(?: hoje| agora)?$"""),
            Regex("""^como esta (?:o |a )?($currencyAlt)(?: hoje| agora)?$"""),
            Regex("""^($currencyAlt) (?:hoje|agora)$""")
        )
        for (pattern in quotePatterns) {
            val match = pattern.matchEntire(text) ?: continue
            val currency = CURRENCIES[match.groupValues[1]] ?: continue
            return NexaCommand.GeneralQuestion(NexaQuestions.KIND_CURRENCY, currency)
        }

        // Conversão de unidade. Texto normalizado perde a vírgula decimal
        // ("2,5 km" vira "2 5 km"), por isso tenta também o cru.
        NexaQuestions.parseConversion(text)?.let { return it }
        NexaQuestions.parseConversion(raw)?.let { return it }

        // Calculadora. A expressão sai do texto cru dobrado (sem acento,
        // mas com %, parênteses e vírgula decimal preservados).
        val folded = foldedRaw(raw)
        val trigger = Regex(
            """^(quanto e|quanto da|quanto fica|quanto sao|calcula|calcule|calcular|""" +
                """me calcula|faz a conta de|faz conta de|faz a conta|""" +
                """qual e o resultado de|resultado de)[: ]+(.+)$"""
        ).matchEntire(folded)
        if (trigger != null) {
            val expression = trigger.groupValues[2].trim()
                .removeSuffix(" igual a quanto").removeSuffix(" da quanto")
                .trim().trimEnd('?', '!', '.')
            if (expression.isNotEmpty()) {
                val result = NexaQuestions.calculate(expression)
                val explicitCalc = trigger.groupValues[1] in setOf(
                    "calcula", "calcule", "calcular", "me calcula",
                    "faz a conta de", "faz conta de", "faz a conta"
                )
                if (result != null || explicitCalc ||
                    NexaQuestions.looksLikeMath(expression)
                ) {
                    return NexaCommand.Calculator(expression, result)
                }
            }
            // "quanto é a bateria/o volume": não é conta, segue a cadeia.
            return null
        }
        // Expressão solta ("2 mais 2", "15% de 200", "raiz de 144"): só se a
        // frase inteira for vocabulário matemático.
        if (NexaQuestions.isMathPhrase(folded)) {
            return NexaCommand.Calculator(folded, NexaQuestions.calculate(folded))
        }
        return null
    }

    /** Clima com contexto; query = quando/onde ("hoje" por padrão). */
    private fun parseWeather(text: String): NexaCommand? {
        // "quero saber se vai chover" -> stripAffixes -> "se vai chover".
        val t = text.removePrefix("se ")
        fun question(rest: String?): NexaCommand? {
            val cleaned = (rest ?: "").trim()
                .removePrefix("de ").removePrefix("para ").removePrefix("pra ")
                .trim()
            // "como está o tempo de duração/falta": não é clima.
            if (cleaned.startsWith("duracao") || cleaned.startsWith("falta")) return null
            return NexaCommand.GeneralQuestion(
                NexaQuestions.KIND_WEATHER, cleaned.ifEmpty { "hoje" }
            )
        }
        val patterns = listOf(
            Regex("""^(?:vai|ira) (?:chover|nevar)(?: (.+))?$"""),
            Regex("""^(?:esta|ta) (?:chovendo|nevando|fazendo sol|fazendo calor|fazendo frio)(?: (.+))?$"""),
            Regex("""^(?:como esta|como ta|qual e|qual) (?:o |a )?(?:clima|tempo|temperatura)(?: (.+))?$"""),
            Regex("""^previsao (?:do tempo|do clima|de tempo|de clima)(?: (.+))?$"""),
            Regex("""^(?:vai fazer|faz) (?:sol|calor|frio)(?: (.+))?$"""),
            Regex("""^que tempo (?:faz|esta fazendo)(?: (.+))?$"""),
            Regex("""^(?:o )?clima(?: (em .+|de .+|para .+))?$""")
        )
        for (pattern in patterns) {
            val match = pattern.matchEntire(t) ?: continue
            return question(match.groupValues.getOrNull(1))
        }
        // "tempo hoje/amanhã/agora", "clima de amanhã em Curitiba".
        Regex("""^(?:clima|tempo|temperatura) (hoje|amanha|agora|de hoje|de amanha)(?: (.+))?$""")
            .matchEntire(t)?.let {
                val whenPart = it.groupValues[1].removePrefix("de ")
                val rest = it.groupValues.getOrNull(2)?.trim().orEmpty()
                return question(if (rest.isEmpty()) whenPart else "$whenPart $rest")
            }
        return null
    }

    /**
     * Texto cru dobrado para extrair a expressão da calculadora: minúsculas
     * sem acento e sem cortesia nas pontas, mas preservando %, parênteses,
     * operadores e vírgula decimal (que [normalize] apagaria).
     */
    private fun foldedRaw(raw: String): String {
        var text = NexaQuestions.fold(raw).trim()
        val lead = Regex(
            """^(ei nexa|oi nexa|ola nexa|nexa|por favor|por gentileza|""" +
                """eu gostaria de saber|gostaria de saber|eu queria saber|""" +
                """queria saber|quero saber|voce pode|voce consegue|""" +
                """voce poderia|quero que voce|eu gostaria de|gostaria de|""" +
                """eu queria|queria|eu quero|quero|me diz|me fala|me conta|""" +
                """pode|consegue|da pra|da para|entao|olha|escuta|ai)[ ,:]+"""
        )
        while (true) {
            val stripped = text.replaceFirst(lead, "")
            if (stripped == text) break
            text = stripped.trim()
        }
        text = text.trimEnd('?', '!', '.', ' ')
        for (suffix in listOf(" por favor", " por gentileza")) {
            if (text.endsWith(suffix)) text = text.removeSuffix(suffix).trim()
        }
        return text.trimEnd('?', '!', '.', ' ')
    }

    /**
     * Fallback de frase livre: só roda quando a cadeia estrita recusou.
     * Confiança alta por construção — cada regra exige ALVO + AÇÃO juntos,
     * frase negada ("não liga a tv") e pergunta ("como ligo a tv?") nunca
     * viram ação, e alvo ambíguo continua Unknown ("apaga a luz" sem
     * "lanterna", app desconhecido "na tv", "liga" sozinho).
     */
    private fun parseFreePhrase(text: String, raw: String): NexaCommand? {
        val tokens = text.split(' ')
        if (tokens.any { it in setOf("nao", "nunca", "jamais") }) return null
        if (tokens[0] in setOf("como", "qual", "quando", "onde", "porque", "sera") ||
            text.startsWith("o que ")
        ) return null

        // Filler no início: "me abre o whatsapp", "ai, pausa",
        // "então aumenta o volume" — tenta a cadeia estrita sem ele.
        if (tokens.size > 1 && tokens[0] in setOf("me", "ai", "entao", "olha", "escuta")) {
            val retry = parseStrict(tokens.drop(1).joinToString(" "), raw)
            if (retry != null && retry !is NexaCommand.Unknown) return retry
        }

        val hasTv = "tv" in tokens || "televisao" in tokens
        val tvApp = when {
            "netflix" in tokens -> "netflix"
            "youtube" in tokens -> "youtube"
            "prime" in tokens || "amazon" in tokens -> "prime"
            else -> null
        }

        // Pausa/play com alvo de mídia explícito ("pausa a netflix na tv").
        val mediaTarget = hasTv || tvApp != null ||
            tokens.any { it in setOf("video", "filme", "reproducao") }
        if (mediaTarget && tokens.any { it in setOf("pausa", "pausar", "pause") }) {
            return NexaCommand.TvPause
        }
        if (mediaTarget &&
            tokens.any { it in setOf("continua", "continuar", "retoma", "play") }
        ) return NexaCommand.TvPlay

        // App conhecido na TV com verbo de assistir/abrir:
        // "quero assistir netflix na tv" (estrito), "me mostra a netflix
        // na televisão", "entra na netflix na tv". App desconhecido na TV
        // não abre no celular: continua Unknown.
        if (hasTv && tvApp != null && tokens.any {
                it in setOf(
                    "assistir", "assiste", "ver", "abre", "abrir", "coloca",
                    "poe", "toca", "inicia", "mostra", "entra", "quero"
                )
            }
        ) return NexaCommand.TvOpenApp(tvApp)

        // Volume da TV: direção explícita + alvo (volume/som/tv). "Som"
        // vira volume aqui porque há direção e nenhum qualificador de
        // celular (esse caso a cadeia estrita já resolveu). Um passo só,
        // salvo número explícito ("aumenta o som da tv em 5"): fallback
        // não adivinha quantidade de "um pouco"/"muito".
        val volumeTarget = hasTv || "volume" in tokens || "som" in tokens
        val phoneTarget = tokens.any { it in setOf("celular", "telefone", "midia", "toque") }
        if (volumeTarget && !phoneTarget) {
            val up = tokens.any { it in setOf("aumenta", "aumentar", "sobe", "subir") } ||
                text.contains("mais alto") || text.contains("mais alta")
            val down = tokens.any {
                it in setOf("diminui", "diminuir", "abaixa", "abaixar", "baixa", "baixar")
            } || text.contains("mais baixo") || text.contains("mais baixa")
            if (up xor down) {
                val explicit = Regex("""\b(?:em|de) (\d+)\b""").find(text)
                    ?.groupValues?.get(1)?.toIntOrNull()
                val steps = (explicit ?: 1).coerceIn(1, 100)
                return if (up) NexaCommand.TvVolumeUp(steps)
                else NexaCommand.TvVolumeDown(steps)
            }
            if (up && down) return null // direção contraditória: não chuta
        }

        // Liga/desliga a TV com verbo fora do início ("a tv pode desligar").
        // Outro alvo na frase (luz/lanterna/celular) veta a regra.
        if (hasTv && !tokens.any { it in setOf("luz", "lanterna", "celular") }) {
            val turnOff = tokens.any {
                it in setOf("desliga", "desligar", "desligue", "apaga", "apagar")
            }
            val turnOn = tokens.any {
                it in setOf("liga", "ligar", "ligue", "acende", "acender")
            }
            if (turnOff xor turnOn) return NexaCommand.TvPower(turnOn)
            if (turnOff && turnOn) return null
        }

        // Canal com palavras extras ("troca pro próximo canal por favor"
        // já é estrito; aqui: "me põe no canal seguinte").
        if ("canal" in tokens || "canais" in tokens) {
            if (tokens.any { it in setOf("proximo", "seguinte") }) {
                return NexaCommand.TvChannelUp(1)
            }
            if (tokens.any { it in setOf("anterior", "passado") }) {
                return NexaCommand.TvChannelDown(1)
            }
        }

        // Lanterna exige a palavra "lanterna": "apaga a luz da lanterna"
        // desliga a lanterna, mas "apaga a luz" sozinho continua Unknown.
        if ("lanterna" in tokens && !hasTv) {
            return when {
                tokens.any { it in setOf("apaga", "apagar", "desliga", "desligar") } ->
                    NexaCommand.Flashlight(false)
                tokens.any { it in setOf("acende", "acender", "liga", "ligar") } ->
                    NexaCommand.Flashlight(true)
                else -> null
            }
        }

        // Música com palavras extras: "quero ouvir uma música",
        // "coloca música do Legião pra tocar". Na TV não é arquivo local.
        if (!hasTv && tvApp == null &&
            tokens.any { it in setOf("musica", "musicas") } &&
            tokens.any {
                it in setOf("toca", "tocar", "coloca", "poe", "reproduz",
                    "ouvir", "escutar", "quero")
            }
        ) {
            val query = Regex("""musicas? (?:de|do|da) (.+)$""")
                .find(text)?.groupValues?.get(1)
                ?.removeSuffix(" pra tocar")?.trim()
            return NexaCommand.PlayMusic(query?.ifEmpty { null })
        }

        // Bateria com palavras extras ("me mostra quanto tem de bateria"
        // já é estrito; aqui: "dá uma olhada na bateria pra mim").
        if ("bateria" in tokens && tokens.any {
                it in setOf("quanto", "nivel", "mostra", "mostrar", "como",
                    "ver", "carga", "olhada", "confere", "checa")
            }
        ) return NexaCommand.BatteryInfo

        // Abrir app com verbo alternativo: "entra no whatsapp".
        Regex("""^(?:entra|entrar) (?:no|na|em) (.+)$""").matchEntire(text)?.let {
            val name = stripLeadingWords(
                it.groupValues[1].split(' '), setOf("o", "a", "os", "as")
            )
            val blocked = setOf(
                "tv", "televisao", "luz", "lanterna", "volume", "canal",
                "porta", "janela", "modo"
            )
            if (name.isNotEmpty() && name.size <= 3 && name[0] !in blocked) {
                return NexaCommand.OpenApp(name.joinToString(" "))
            }
        }
        return null
    }

    // ------------------------------------------- controle de tela/sistema

    /**
     * Controle de tela em qualquer app, sem IA. Só frases inequívocas:
     * "mais rápido/devagar" sozinhos continuam sendo a voz do Nexa
     * (a velocidade da rolagem exige falar da rolagem — ou estar com a
     * auto rolagem ligada, caso que o executor intercepta antes), e
     * "toca música"/"toca o primeiro resultado" não são roubados.
     */
    private fun parseScreenControl(text: String, raw: String): NexaCommand? {
        fun screen(action: String, value: String? = null, number: Int? = null) =
            NexaCommand.ScreenControl(action, value, number)
        val tokens = text.split(' ')
        // Frases da TV continuam no parser da TV.
        if ("tv" in tokens || "televisao" in tokens) return null

        // Auto rolagem primeiro: "rola sozinho" não é "rola pra baixo".
        if (text in setOf(
                "para de rolar", "parar de rolar", "para a rolagem",
                "parar a rolagem", "desliga a auto rolagem",
                "desliga a autorolagem", "para a auto rolagem",
                "para a autorolagem"
            )
        ) return screen(NexaScreenControl.AUTO_SCROLL_STOP)
        if (text in setOf(
                "auto rolagem", "autorolagem", "rola sozinho",
                "rolar sozinho", "rola automaticamente",
                "rolagem automatica", "liga a auto rolagem",
                "liga a autorolagem", "comeca a rolar", "comecar a rolar",
                "rola sem parar", "rolagem continua"
            )
        ) return screen(NexaScreenControl.AUTO_SCROLL_START)
        if (text in setOf(
                "rola mais rapido", "rolar mais rapido",
                "aumenta a velocidade da rolagem",
                "velocidade da rolagem mais rapido",
                "auto rolagem mais rapido", "autorolagem mais rapido"
            )
        ) return screen(NexaScreenControl.AUTO_SCROLL_FASTER)
        if (text in setOf(
                "rola mais devagar", "rolar mais devagar",
                "diminui a velocidade da rolagem",
                "velocidade da rolagem mais devagar",
                "auto rolagem mais devagar", "autorolagem mais devagar"
            )
        ) return screen(NexaScreenControl.AUTO_SCROLL_SLOWER)

        // Rolar uma vez / até o fim ou topo.
        if (text in setOf(
                "rola ate o fim", "rolar ate o fim", "rola ate embaixo",
                "rola ate o final", "vai ate o fim da tela",
                "vai ate o fim", "fim da tela", "final da tela"
            )
        ) return screen(NexaScreenControl.SCROLL_END)
        if (text in setOf(
                "rola ate o topo", "rolar ate o topo", "rola ate em cima",
                "rola ate o comeco", "rola ate o inicio",
                "vai ate o topo", "topo da tela", "comeco da tela"
            )
        ) return screen(NexaScreenControl.SCROLL_TOP)
        if (text in setOf(
                "rola pra baixo", "rola para baixo", "rolar pra baixo",
                "rolar para baixo", "rola a tela pra baixo",
                "rola a tela para baixo", "desce a tela", "descer a tela",
                "rola pra baixo a tela", "pagina pra baixo"
            )
        ) return screen(NexaScreenControl.SCROLL_DOWN)
        if (text in setOf(
                "rola pra cima", "rola para cima", "rolar pra cima",
                "rolar para cima", "rola a tela pra cima",
                "rola a tela para cima", "sobe a tela", "subir a tela",
                "rola pra cima a tela", "pagina pra cima"
            )
        ) return screen(NexaScreenControl.SCROLL_UP)

        // Ler a tela só sob pedido explícito (nunca por conta própria).
        if (text in setOf(
                "le a tela", "ler a tela", "leia a tela", "le a tela pra mim",
                "le o que esta na tela", "ler o que esta na tela",
                "o que esta escrito na tela", "le os itens da tela",
                "le a lista", "ler a lista"
            )
        ) return screen(NexaScreenControl.READ_SCREEN)

        // Rotação.
        if (text in setOf(
                "trava a rotacao", "travar a rotacao", "bloqueia a rotacao",
                "bloquear a rotacao", "fixa a orientacao",
                "trava a orientacao da tela"
            )
        ) return screen(NexaScreenControl.ROTATION_LOCK)
        if (text in setOf(
                "destrava a rotacao", "destravar a rotacao",
                "desbloqueia a rotacao", "rotacao automatica",
                "liga a rotacao automatica", "libera a rotacao"
            )
        ) return screen(NexaScreenControl.ROTATION_UNLOCK)
        if (text in setOf(
                "gira a tela", "girar a tela", "vira a tela",
                "virar a tela", "rotaciona a tela"
            )
        ) return screen(NexaScreenControl.ROTATE_SCREEN)

        // Energia: desligar/reiniciar pedem confirmação no executor e
        // abrem o menu de energia (app comum não desliga direto).
        if (text in setOf(
                "desliga o celular", "desligar o celular",
                "desliga o aparelho", "desligar o aparelho",
                "desliga o telefone", "desligar o telefone"
            )
        ) return screen(NexaScreenControl.POWER_OFF)
        if (text in setOf(
                "reinicia o celular", "reiniciar o celular",
                "reinicia o aparelho", "reiniciar o aparelho",
                "reinicia o telefone", "reiniciar o telefone"
            )
        ) return screen(NexaScreenControl.REBOOT)
        if (text in setOf(
                "abre o menu de energia", "abrir o menu de energia",
                "menu de energia", "abre o menu de desligar"
            )
        ) return screen(NexaScreenControl.POWER_MENU)

        // Campo focado: selecionar/copiar/colar/apagar.
        if (text in setOf(
                "seleciona tudo", "selecionar tudo", "seleciona o texto todo",
                "seleciona todo o texto"
            )
        ) return screen(NexaScreenControl.SELECT_ALL)
        if (text in setOf(
                "copia", "copiar", "copia isso", "copia o texto",
                "copia o texto selecionado", "copiar texto"
            )
        ) return screen(NexaScreenControl.COPY)
        if (text in setOf(
                "cola", "colar", "cola aqui", "cola o texto", "colar texto"
            )
        ) return screen(NexaScreenControl.PASTE)
        if (text in setOf(
                "apaga o texto", "apagar o texto", "apaga o campo",
                "limpa o campo", "limpar o campo", "apaga tudo do campo",
                "apaga o que eu digitei"
            )
        ) return screen(NexaScreenControl.DELETE_TEXT)

        // Digitar no campo focado, preservando o texto como falado.
        for (verb in listOf("digita", "digitar")) {
            if (text == verb) return screen(NexaScreenControl.TYPE_TEXT, "")
            if (text.startsWith("$verb ")) {
                val spoken = extractSpokenAfterVerb(raw, verb)
                    ?: text.removePrefix("$verb ").trim()
                if (spoken.isNotBlank()) {
                    return screen(NexaScreenControl.TYPE_TEXT, spoken)
                }
            }
        }

        // Tocar item por número numa lista visível. Exige item/opção/
        // número para não roubar "toca o primeiro resultado" (YouTube).
        val ordinals = mapOf(
            "primeiro" to 1, "primeira" to 1, "segundo" to 2,
            "segunda" to 2, "terceiro" to 3, "terceira" to 3,
            "quarto" to 4, "quarta" to 4, "quinto" to 5, "quinta" to 5,
            "sexto" to 6, "sexta" to 6, "setimo" to 7, "setima" to 7,
            "oitavo" to 8, "oitava" to 8, "nono" to 9, "nona" to 9,
            "decimo" to 10, "decima" to 10
        )
        Regex(
            """^(?:toca|tocar|escolhe|escolher|abre|abrir|clica|clicar) """ +
                """(?:no |na |o |a )?(?:item|opcao|numero) (.+)$"""
        ).matchEntire(text)?.let { match ->
            val rest = match.groupValues[1].split(' ')
            val number = ordinals[rest.firstOrNull()]
                ?: parseNumberAt(rest, 0)?.first
            if (number != null && number in 1..50) {
                return screen(NexaScreenControl.TAP_ITEM, number = number)
            }
        }
        Regex(
            """^(?:toca|tocar|escolhe|escolher|abre|abrir|clica|clicar) """ +
                """(?:no |na |o |a )?(\w+) (?:item|opcao)$"""
        ).matchEntire(text)?.let { match ->
            val number = ordinals[match.groupValues[1]]
            if (number != null) {
                return screen(NexaScreenControl.TAP_ITEM, number = number)
            }
        }

        // Tocar em botão pelo nome, em qualquer app. "Toca em parar"
        // acha o Parar do cronômetro; sem o "em/no/na" não casa, para
        // "toca música" continuar sendo música.
        Regex(
            """^(?:toca|tocar|clica|clicar|aperta|apertar|pressiona|pressionar) """ +
                """(?:em|no|na|nos|nas) (?:o |a |os |as )?(.+)$"""
        ).matchEntire(text)?.let { match ->
            val label = match.groupValues[1].trim()
            if (label.isNotBlank() && label.length <= 60) {
                return screen(NexaScreenControl.TAP_LABEL, label)
            }
        }
        return null
    }

    /** Texto depois do verbo no raw, com caixa/pontuação como falado. */
    private fun extractSpokenAfterVerb(raw: String, verb: String): String? {
        val lower = raw.lowercase()
        val variants = when (verb) {
            "digita" -> listOf("digita", "digite")
            else -> listOf("digitar")
        }
        for (variant in variants) {
            val idx = lower.indexOf(variant)
            if (idx >= 0) {
                val rest = raw.substring(idx + variant.length)
                    .trim().trimStart(':', '-', '“', '"').trim()
                if (rest.isNotBlank()) return rest
            }
        }
        return null
    }

    // ------------------------------------------------------- hora/data/ajuda

    /**
     * Formas inequívocas de forçar a IA: "pergunta pra IA ...",
     * "pergunta para a inteligência artificial ...", "pensa ..." e
     * "Nexa, pensa ..." (o "nexa" inicial já sai no stripAffixes).
     * Sem resto depois do gatilho não é pedido: continua o fluxo normal.
     */
    private fun parseAskAi(text: String): NexaCommand? {
        val prefixes = listOf(
            "pergunta pra inteligencia artificial",
            "pergunta para a inteligencia artificial",
            "pergunta pra ia", "pergunta para a ia", "pergunta a ia",
            "fala com a ia", "pensa ai", "pensa"
        )
        for (prefix in prefixes) {
            if (text == prefix) return null
            if (text.startsWith("$prefix ")) {
                val prompt = text.removePrefix(prefix).trim()
                    .removePrefix("sobre ").trim()
                if (prompt.isNotEmpty()) return NexaCommand.AskAi(prompt)
            }
        }
        return null
    }

    private fun parseInfo(text: String): NexaCommand? {
        val help = setOf(
            "ajuda", "me ajuda", "me ajudar", "preciso de ajuda", "comandos",
            "quais comandos", "quais sao os comandos", "lista de comandos",
            "o que voce sabe fazer", "o que voce pode fazer", "o que voce faz",
            "quais comandos voce sabe", "quais comandos voce conhece"
        )
        if (text in help) return NexaCommand.Help
        if (text.startsWith("quais comandos") || text.startsWith("o que voce sabe")) return NexaCommand.Help

        // Dia da semana antes de data: "que dia da semana é hoje" != "que dia é hoje".
        if ("dia da semana" in text && (text.startsWith("que") || text.startsWith("qual"))) {
            return NexaCommand.WhatDay
        }
        val timePhrases = listOf(
            "que horas sao", "que horas e", "que hora e", "qual a hora", "qual e a hora",
            "me diz as horas", "me fala as horas", "me diz que horas", "que horas",
            "as horas", "horas"
        )
        if (timePhrases.any { text == it || text.startsWith("$it ") }) return NexaCommand.WhatTime
        val datePhrases = listOf(
            "qual a data de hoje", "qual e a data de hoje", "qual a data", "qual e a data",
            "que data e hoje", "que dia e hoje", "data de hoje", "que dia e"
        )
        if (datePhrases.any { text == it || text.startsWith("$it ") }) return NexaCommand.WhatDate
        return null
    }

    // ----------------------------------------------------------------- busca

    private fun parseSearch(text: String, raw: String): NexaCommand? {
        val tokens = text.split(' ').toMutableList()
        // "faz uma pesquisa por x" / "faz uma busca por x"
        if (tokens.size >= 3 && tokens[0] == "faz" && tokens[1] in setOf("uma", "um") &&
            tokens[2] in setOf("pesquisa", "busca", "procura")
        ) {
            tokens.subList(0, 2).clear()
            tokens[0] = "pesquisa"
        }
        val verbs = setOf(
            "pesquisa", "pesquisar", "pesquise", "procura", "procurar", "procure",
            "busca", "buscar", "busque", "googleia", "googla"
        )
        if (tokens[0] == "google" && tokens.size > 1) {
            return NexaCommand.WebSearch(tokens.drop(1).joinToString(" "))
        }
        if (tokens[0] !in verbs) return null
        var rest = tokens.drop(1)
        var youtube = false
        when {
            rest.size >= 2 && rest[0] == "no" && rest[1] == "youtube" -> { youtube = true; rest = rest.drop(2) }
            rest.size >= 2 && rest[0] == "no" && rest[1] == "google" -> rest = rest.drop(2)
            rest.size >= 2 && rest[0] == "na" && rest[1] in setOf("internet", "web") -> rest = rest.drop(2)
            rest.size >= 2 && rest[rest.size - 2] == "no" && rest.last() == "youtube" -> {
                youtube = true; rest = rest.dropLast(2)
            }
            rest.size >= 2 && rest[rest.size - 2] == "no" && rest.last() == "google" -> rest = rest.dropLast(2)
            rest.size >= 2 && rest[rest.size - 2] == "na" && rest.last() in setOf("internet", "web") ->
                rest = rest.dropLast(2)
        }
        rest = stripLeadingWords(rest, setOf("por"))
        if (rest.isEmpty()) return NexaCommand.Unknown(raw)
        val query = rest.joinToString(" ")
        return if (youtube) NexaCommand.YoutubeSearch(query) else NexaCommand.WebSearch(query)
    }


    // ------------------------------------------------------------- celular

    private fun parsePhone(text: String, raw: String): NexaCommand? {
        val tokens = text.split(' ')
        // Frases da TV continuam no parser da TV ("home da tv", "volume da tv").
        if ("tv" in tokens || "televisao" in tokens) return null
        fun has(vararg words: String) = words.any { it in tokens }
        fun phrase(vararg phrases: String) = phrases.any { text == it || text.contains(it) }

        // Contato antes de busca web: "pesquisa contato Maria".
        Regex("""^(pesquisa|pesquisar|procura|procurar|busca|buscar) (o |a )?(contato )?(de |da |do )?(.+)$""")
            .matchEntire(text)?.takeIf { "contato" in tokens }?.let {
                val name = stripLeadingWords(it.groupValues.last().split(' '), setOf("o","a","meu","minha"))
                if (name.isNotEmpty()) return NexaCommand.SearchContact(name.joinToString(" "))
            }
        Regex("""^(mostra|mostrar|abre|abrir) (o |a )?contato (de |da |do )?(.+)$""").matchEntire(text)?.let {
            val name = stripLeadingWords(it.groupValues.last().split(' '), setOf("o","a","meu","minha"))
            if (name.isNotEmpty()) return NexaCommand.SearchContact(name.joinToString(" "))
        }

        // SMS: "manda sms pra Maria dizendo chego já" / "envia mensagem para João: oi"
        Regex("""^(manda|mandar|mande|envia|enviar|envie) (um |uma )?(sms|mensagem) (pra|para|pro) (.+?)( dizendo| falando| com a mensagem| com o texto| que) (.+)$""")
            .matchEntire(text)?.let {
                val name = stripLeadingWords(it.groupValues[5].split(' '), setOf("o","a","meu","minha"))
                if (name.isNotEmpty()) return NexaCommand.SendSms(name.joinToString(" "), it.groupValues[7])
            }
        Regex("""^(manda|mandar|mande|envia|enviar|envie) (um |uma )?(sms|mensagem) (pra|para|pro) (.+)$""")
            .matchEntire(text)?.let {
                val name = stripLeadingWords(it.groupValues[5].split(' '), setOf("o","a","meu","minha"))
                if (name.isNotEmpty()) return NexaCommand.SendSms(name.joinToString(" "), null)
            }

        // Lanterna.
        if (has("lanterna")) {
            return when {
                phrase("desliga", "desligar", "apaga", "apagar", "fecha") -> NexaCommand.Flashlight(false)
                phrase("liga", "ligar", "acende", "acender", "abre", "ativa") -> NexaCommand.Flashlight(true)
                else -> NexaCommand.Flashlight(null)
            }
        }

        // Bateria / carregamento.
        if (has("bateria") && phrase("nivel", "quanto", "como esta", "estado", "carregando", "carga", "bateria")) {
            if (phrase("economia de bateria")) return NexaCommand.OpenSettings("battery_saver")
            return NexaCommand.BatteryInfo
        }
        if (phrase("esta carregando", "ta carregando", "carregando o celular")) return NexaCommand.BatteryInfo

        // Brilho.
        if (has("brilho")) {
            val n = firstNumber(tokens)
            return when {
                phrase("maximo") -> NexaCommand.Brightness(null, 100)
                phrase("minimo") -> NexaCommand.Brightness(null, 5)
                n != null && phrase("para", "pra", "em", "no", "a") && tokens.first() !in setOf("aumenta","diminui","abaixa","sobe","desce") ->
                    if (n in 0..100) NexaCommand.Brightness(null, n) else NexaCommand.Unknown(raw)
                phrase("aumenta", "aumentar", "sobe", "subir", "mais brilho") ->
                    NexaCommand.Brightness((n ?: 20).coerceIn(1,100), null)
                phrase("diminui", "diminuir", "abaixa", "abaixar", "desce", "menos brilho") ->
                    NexaCommand.Brightness(-(n ?: 20).coerceIn(1,100), null)
                n != null && n in 0..100 -> NexaCommand.Brightness(null, n)
                else -> NexaCommand.Unknown(raw)
            }
        }

        // Volume do celular (qualificado). Sem qualificador continua TV.
        val phoneVolume = phrase("volume do celular", "volume da midia", "volume de midia", "volume do toque",
            "volume da chamada", "volume do telefone", "som do celular", "volume do aparelho")
        if (phoneVolume || (has("volume") && has("celular"))) {
            val stream = when {
                has("toque", "chamada", "telefone") && !has("celular") -> "ring"
                has("midia") -> "media"
                else -> "media"
            }
            val n = firstNumber(tokens)
            return when {
                phrase("mudo", "silencia") -> NexaCommand.PhoneMute
                phrase("maximo") -> NexaCommand.PhoneVolume(stream, null, 100)
                n != null && phrase("para", "pra", "em", "no") && tokens.first() !in setOf("aumenta","diminui","abaixa","sobe","desce") ->
                    if (n in 0..100) NexaCommand.PhoneVolume(stream, null, n) else NexaCommand.Unknown(raw)
                phrase("aumenta", "aumentar", "sobe", "subir", "mais alto") ->
                    NexaCommand.PhoneVolume(stream, (n ?: 1).coerceIn(1,20), null)
                phrase("diminui", "diminuir", "abaixa", "abaixar", "desce", "mais baixo") ->
                    NexaCommand.PhoneVolume(stream, -(n ?: 1).coerceIn(1,20), null)
                n != null && n in 0..100 -> NexaCommand.PhoneVolume(stream, null, n)
                else -> NexaCommand.Unknown(raw)
            }
        }
        if (phrase("silencia o celular", "celular no mudo", "coloca o celular no mudo")) return NexaCommand.PhoneMute

        // Modos de toque / não perturbe.
        if (phrase("modo vibracao", "ativa a vibracao", "ativar vibracao", "coloca no vibrar", "modo vibrar"))
            return NexaCommand.RingerMode("vibrate")
        if (phrase("modo silencioso", "ativa o silencioso", "celular silencioso"))
            return NexaCommand.RingerMode("silent")
        if (phrase("modo normal de toque", "tira do silencioso", "sai do silencioso", "volume normal do toque"))
            return NexaCommand.RingerMode("normal")
        if (phrase("desativa o nao perturbe", "desligar nao perturbe", "desliga o nao perturbe", "tira o nao perturbe"))
            return NexaCommand.RingerMode("dnd_off")
        if (phrase("nao perturbe", "modo nao perturbe")) return NexaCommand.RingerMode("dnd")

        // Acessibilidade / notificações (fase seguinte). Frases com "tv"
        // já retornaram no início de parsePhone, então "volta na tv" e
        // "tela inicial da tv" continuam TV; sem "tv", é o celular.
        // Ler/limpar/abrir notificação antes do painel e das telas de
        // configurações ("notificacoes" casaria com a tela do sistema).
        if (phrase("le as notificacoes", "ler as notificacoes", "leia as notificacoes",
                "ler notificacoes", "quais notificacoes", "quais sao as notificacoes",
                "tem notificacao", "tem alguma notificacao", "notificacoes recentes",
                "consulta as notificacoes", "consultar notificacoes"))
            return NexaCommand.ReadNotifications
        if (phrase("limpa as notificacoes", "limpar as notificacoes", "limpar notificacoes",
                "descarta as notificacoes", "descartar notificacoes",
                "apaga as notificacoes", "apagar notificacoes"))
            return NexaCommand.ClearNotifications
        if (phrase("abre a ultima notificacao", "abrir a ultima notificacao",
                "abre a notificacao mais recente", "abre a notificacao", "abrir a notificacao"))
            return NexaCommand.OpenLatestNotification
        if (phrase("configuracoes rapidas", "painel rapido", "ajustes rapidos"))
            return NexaCommand.GlobalAction("quick_settings")
        if (phrase("painel de notificacoes", "abre as notificacoes", "mostra as notificacoes",
                "mostrar notificacoes", "barra de notificacoes"))
            return NexaCommand.GlobalAction("notifications")
        if (phrase("captura a tela", "capturar a tela", "captura de tela", "tira print",
                "tirar print", "tira um print", "print da tela", "screenshot"))
            return NexaCommand.GlobalAction("screenshot")
        if (phrase("bloqueia a tela", "bloquear a tela", "trava a tela", "travar a tela",
                "bloqueia o celular", "bloquear o celular"))
            return NexaCommand.GlobalAction("lock")
        if (phrase("divide a tela", "dividir a tela", "tela dividida", "dividir tela"))
            return NexaCommand.GlobalAction("split_screen")
        if (phrase("aplicativos recentes", "apps recentes", "abre os recentes",
                "mostra os recentes", "alternar aplicativo", "alterna o aplicativo",
                "troca de aplicativo") || text == "recentes")
            return NexaCommand.GlobalAction("recents")
        // Home/voltar do celular: frases exatas para não roubar
        // "volta o canal" (TV), "volta a música" (mídia) etc.
        // "tela inicial" por contenção é seguro aqui: frase com "tv" já
        // retornou no início de parsePhone ("tela inicial da tv" é TV).
        if (phrase("tela inicial", "pagina inicial", "botao home") ||
            text in setOf("home", "vai pra home", "vai para a home", "abre a home"))
            return NexaCommand.GlobalAction("home")
        if (text in setOf("volta", "voltar", "aperte voltar", "aperta voltar",
                "botao voltar", "volta pra tela anterior", "volta para a tela anterior"))
            return NexaCommand.GlobalAction("back")

        // Assistente padrão: abre a tela do sistema para escolher o
        // Nexa (quem escolhe é o Fernando; sem root não dá para forçar).
        if (phrase("vira assistente", "seja meu assistente", "seja o assistente") ||
            (phrase("assistente padrao", "assistencia digital") &&
                phrase(
                    "abre", "abrir", "abra", "vira", "virar", "escolhe",
                    "escolher", "configura", "configurar", "muda", "mudar",
                    "troca", "trocar", "quero", "coloca", "colocar"
                ))
        ) {
            return NexaCommand.OpenSettings("assistant")
        }

        // Telas de configurações / conectividade (abrir a tela; alternar direto é bloqueado).
        val settingsScreens = listOf(
            listOf("wi fi", "wifi", "rede sem fio") to "wifi",
            listOf("bluetooth") to "bluetooth",
            listOf("modo aviao", "aviao") to "airplane",
            listOf("dados moveis", "dados do celular", "internet movel", "rede movel") to "mobile_data",
            listOf("economia de bateria", "poupanca de bateria") to "battery_saver",
            listOf("ponto de acesso", "roteador", "compartilhar internet", "hotspot") to "hotspot",
            listOf("nfc") to "nfc",
            listOf("localizacao", "gps") to "location_settings",
            listOf("permissoes") to "permissions",
            listOf("seguranca") to "security",
            listOf("atualizacoes", "atualizacao do sistema", "verificar atualizacoes") to "system_update",
            listOf("notificacoes") to "notifications",
            listOf("tela", "display") to "display",
            listOf("som", "audio") to "sound",
            listOf("armazenamento") to "storage_settings",
            listOf("bateria") to "battery",
            listOf("acessibilidade") to "accessibility",
            listOf("aplicativos", "apps") to "apps"
        )
        val settingsVerb = tokens.first() in setOf("abre","abrir","abra","mostra","mostrar","vai","ativa","ativar","desativa","desativar","liga","desliga","conecta","desconecta","verifica","verificar") ||
            phrase("configuracoes de", "configuracao de", "tela de")
        if (settingsVerb) {
            for ((keys, screen) in settingsScreens) {
                if (keys.any { text.contains(it) }) {
                    // "abre o bluetooth" pode ser app; aqui tratamos como tela do sistema.
                    return NexaCommand.OpenSettings(screen)
                }
            }
        }

        // Apps instalados / desinstalar.
        if (phrase("quais aplicativos", "quais apps", "lista de aplicativos", "lista os aplicativos", "listar aplicativos",
                "aplicativos instalados", "apps instalados", "mostra os aplicativos", "mostrar aplicativos"))
            return NexaCommand.ListApps
        Regex("""^(desinstala|desinstalar|desinstale|remove|remover) (o |a |os |as )?(aplicativo |app )?(.+)$""")
            .matchEntire(text)?.let {
                val name = stripLeadingWords(it.groupValues.last().split(' '), setOf("o","a"))
                if (name.isNotEmpty()) return NexaCommand.UninstallApp(name.joinToString(" "))
            }

        // Mídia do celular (explícito; pausa/play sozinhos continuam TV).
        if (phrase("proxima musica", "proxima faixa", "pula a musica", "pular musica", "passa a musica"))
            return NexaCommand.MediaControl("next")
        if (phrase("musica anterior", "faixa anterior", "volta a musica", "musica passada"))
            return NexaCommand.MediaControl("previous")
        if (phrase("pausa a musica", "pausar a musica", "pausa o audio", "para a musica"))
            return NexaCommand.MediaControl("pause")
        if (phrase("reproduz musica", "reproduzir musica", "toca musica", "tocar musica", "continua a musica", "da play na musica", "play na musica"))
            return NexaCommand.MediaControl("play")
        if (phrase("avanca o audio", "avancar audio", "avanca a musica")) return NexaCommand.MediaControl("ff")
        if (phrase("retrocede o audio", "retroceder audio", "volta o audio")) return NexaCommand.MediaControl("rw")

        // Tema.
        if (phrase("modo escuro", "tema escuro", "modo noturno")) return NexaCommand.DarkMode(true)
        if (phrase("modo claro", "tema claro")) return NexaCommand.DarkMode(false)

        // Arquivos / armazenamento.
        if (phrase("quanto de armazenamento", "espaco livre", "armazenamento disponivel", "quanto espaco", "memoria livre"))
            return NexaCommand.StorageInfo
        if (phrase("gerenciador de arquivos", "abre os arquivos", "abrir arquivos", "meus arquivos"))
            return NexaCommand.OpenFiles

        // Localização / mapas / rota.
        Regex("""^(tracar rota|traca rota|rota|como chego|me leva|navega|navegar) (para|pra|pro|ate|a) (.+)$""")
            .matchEntire(text)?.let { return NexaCommand.RouteTo(it.groupValues.last()) }
        Regex("""^(abre|abrir|mostra|mostrar) (o |a |os |as )?(mapas|mapa)( de| do| da| para| pra)? ?(.*)$""")
            .matchEntire(text)?.let {
                val q = it.groupValues.last().trim()
                return NexaCommand.OpenMaps(q.ifEmpty { null })
            }
        if (phrase("onde estou", "minha localizacao", "qual minha localizacao", "qual e minha localizacao", "consultar localizacao"))
            return NexaCommand.CurrentLocation

        // Sistema / sensores.
        if (phrase("informacoes do aparelho", "informacoes do celular", "sobre o aparelho", "sobre o celular",
                "modelo do celular", "versao do android", "qual o android"))
            return NexaCommand.DeviceInfo
        if (phrase("sensores", "quais sensores", "lista de sensores")) return NexaCommand.SensorsInfo

        return null
    }

    // -------------------------------------------------------------- app na TV

    private fun parseTvApp(text: String, raw: String): NexaCommand? {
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

    // ---------------------------------------------------------------- alarme

    private val ALARM_NOUN = Regex(
        """^((cria|criar|crie|coloca|colocar|coloque|poe|por|ponha|define|definir|defina|agenda|agendar|agende|marca|marcar|marque|ativa|ativar|ative|preciso de) )?(um |uma |o |a )?(alarme|despertador)\b.*"""
    )

    private fun isAlarmTrigger(text: String): Boolean =
        ALARM_NOUN.matches(text) ||
            Regex("""^(me acorda|me desperta|acorda me|desperta me)\b.*""").matches(text) ||
            Regex("""^(acorda|desperta) (as|pras|para|amanha|hoje)\b.*""").matches(text)

    private fun parseAlarm(text: String): NexaCommand? {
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
        // "alarme/despertador/acorda" (evita pegar o "um" de "um alarme pras 7").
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

    // ----------------------------------------------------------------- timer

    private val TIMER_NOUN = Regex(
        """^((cria|criar|crie|coloca|colocar|coloque|poe|por|ponha|define|definir|defina|inicia|iniciar|inicie|comeca|comecar|comece|ativa|ativar|ative) )?(um |uma |o |a )?(timer|temporizador|cronometro|contagem( regressiva)?)\b.*"""
    )

    private fun isTimerTrigger(text: String): Boolean =
        TIMER_NOUN.matches(text) ||
            Regex("""^(me avisa|me lembra|avisa me|lembra me) (em|daqui)\b.*""").matches(text)

    private fun parseTimer(text: String): NexaCommand? {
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

    // -------------------------------------------------------------------- TV

    private fun parseTv(text: String, raw: String): NexaCommand? {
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

    // ------------------------------------------------------------ abrir app

    private fun parseOpenApp(text: String, raw: String): NexaCommand? {
        val match = Regex("""^(abre|abrir|abra|inicia|iniciar|inicie|executa|executar) (.+)$""")
            .matchEntire(text) ?: return null
        var name = match.groupValues[2].split(' ')
        // "abre o whatsapp agora/ai" -> whatsapp
        while (name.size > 1 && name.last() in setOf("agora", "ai")) {
            name = name.dropLast(1)
        }
        // "abre o whatsapp no celular" -> whatsapp
        val suffixes = listOf(
            listOf("no", "meu", "celular"), listOf("no", "celular"),
            listOf("no", "telefone"), listOf("no", "smartphone")
        )
        for (suffix in suffixes) {
            if (name.size > suffix.size && name.takeLast(suffix.size) == suffix) {
                name = name.dropLast(suffix.size); break
            }
        }
        name = stripLeadingWords(name, setOf("o", "a", "os", "as", "um", "uma"))
        // "abre o app do whatsapp" -> whatsapp
        if (name.size >= 3 && name[0] == "app" && name[1] in setOf("do", "da", "de")) {
            name = name.drop(2)
        }
        if (name.isEmpty() || name == listOf("tv") || name == listOf("televisao")) {
            return NexaCommand.Unknown(raw)
        }
        return NexaCommand.OpenApp(name.joinToString(" "))
    }

    // ----------------------------------------------------------------- ligar

    private fun parseCall(text: String, raw: String): NexaCommand? {
        val match = Regex("""^(liga|ligar|ligue|telefona|telefonar|telefone) (pra|para|pro) (.+)$""")
            .matchEntire(text)
            ?: Regex("""^faz (uma )?(ligacao|chamada) (pra|para|pro) (.+)$""").matchEntire(text)
            ?: return null
        var name = match.groupValues.last().split(' ')
        val suffixes = listOf(
            listOf("pelo", "whatsapp"), listOf("no", "whatsapp"),
            listOf("pelo", "celular"), listOf("pelo", "telefone")
        )
        for (suffix in suffixes) {
            if (name.size > suffix.size && name.takeLast(suffix.size) == suffix) {
                name = name.dropLast(suffix.size); break
            }
        }
        name = stripLeadingWords(
            name, setOf("o", "a", "os", "as", "um", "uma", "meu", "minha", "meus", "minhas")
        )
        if (name.isEmpty() || name == listOf("tv") || name == listOf("televisao")) {
            return NexaCommand.Unknown(raw)
        }
        return NexaCommand.CallContact(name.joinToString(" "))
    }
}
