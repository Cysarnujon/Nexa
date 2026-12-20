package com.nexus.nexa

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Perguntas gerais do Nexa — lógica PURA (sem Android, sem rede, sem IA).
 *
 * O que vive aqui:
 * - Calculadora segura: parser de expressão próprio (descida recursiva),
 *   NUNCA eval/reflexão. Aceita `+ - * / ^`, parênteses, `%`, números por
 *   extenso básicos e frases pt-BR ("15% de 200", "raiz de 144",
 *   "dois mais três", "2 elevado a 3", "metade de 10").
 * - Conversão de unidades (comprimento, massa, volume, temperatura, tempo,
 *   velocidade), incluindo milhas e polegadas.
 * - Formatação pt-BR de resultado (vírgula decimal, ponto de milhar).
 *
 * O que NÃO vive aqui: clima, câmbio, notícias e tradução dependem de fonte
 * externa. O parser só classifica a pergunta em
 * [NexaCommand.GeneralQuestion] (kind weather/currency/news/translate) e o
 * executor busca numa fonte gratuita sem chave — taxa de câmbio NÃO é
 * inventada aqui.
 */
object NexaQuestions {

    // Kinds de NexaCommand.GeneralQuestion.
    const val KIND_WEATHER = "weather"
    const val KIND_CURRENCY = "currency"
    const val KIND_NEWS = "news"
    const val KIND_TRANSLATE = "translate"

    // ---------------------------------------------------------- formatação

    /**
     * Número em pt-BR: `1234.5` -> "1.234,5", `30.0` -> "30",
     * `1.0 / 3` -> "0,333333" (corta em [maxDecimals] casas, sem zeros à
     * direita). Não-finito vira "indefinido" (o executor não deve falar NaN).
     */
    fun formatNumber(value: Double, maxDecimals: Int = 6): String {
        if (!value.isFinite()) return "indefinido"
        if (value == 0.0) return "0"
        val scaled = BigDecimal.valueOf(value)
            .setScale(maxDecimals.coerceIn(0, 10), RoundingMode.HALF_UP)
            .stripTrailingZeros()
        if (scaled.compareTo(BigDecimal.ZERO) == 0) return "0"
        val plain = scaled.toPlainString()
        val negative = plain.startsWith("-")
        val unsigned = plain.removePrefix("-")
        val intPart = unsigned.substringBefore('.')
        val fracPart = unsigned.substringAfter('.', "")
        val grouped = intPart.reversed().chunked(3).joinToString(".").reversed()
        val body = if (fracPart.isEmpty()) grouped else "$grouped,$fracPart"
        return if (negative) "-$body" else body
    }

    /** Resposta falável da calculadora (4 casas: voz não lê dízima infinita). */
    fun calculatorAnswer(command: NexaCommand.Calculator): String {
        val result = command.result
            ?: return "Não consegui calcular isso. Tenta de outro jeito, " +
                "por exemplo: quanto é quinze por cento de duzentos."
        return "${spokenExpression(command.expression)} é igual a " +
            "${formatNumber(result, maxDecimals = 4)}."
    }

    /** Resposta falável da conversão, com unidade por extenso no plural certo. */
    fun conversionAnswer(command: NexaCommand.UnitConversion): String {
        val verb = if (abs(command.value) == 1.0) "equivale" else "equivalem"
        return "${formatNumber(command.value, maxDecimals = 4)} " +
            "${unitLabel(command.from, command.value)} $verb a " +
            "${formatNumber(command.result, maxDecimals = 4)} " +
            "${unitLabel(command.to, command.result)}."
    }

    /** "2 * 3" -> "2 vezes 3" para o TTS não ler símbolo. */
    private fun spokenExpression(expression: String): String = expression
        .replace("*", " vezes ")
        .replace("/", " dividido por ")
        .replace("%", " por cento")
        .replace("^", " elevado a ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .replaceFirstChar { it.uppercase() }

    // --------------------------------------------------------- calculadora

    private class CalcFail : Exception()

    /**
     * Calcula [expression] (texto cru ou normalizado, com ou sem acento).
     * Retorna null para expressão inválida, divisão por zero, raiz de
     * negativo ou resultado não-finito — nunca lança.
     *
     * Gramática: soma/subtração < multiplicação/divisão < potência
     * (associativa à direita) < unário/raiz. `%` é pós-fixo: "15%" = 0,15 e
     * "15% de 200" = 30. Multiplicação implícita só antes de "(" ou "raiz"
     * ("2 (3 + 1)"), nunca entre dois números soltos.
     */
    fun calculate(expression: String): Double? {
        val trimmed = expression.trim().trim('?', '!', '.', ';')
        if (trimmed.isEmpty() || trimmed.length > 200) return null
        val tokens = preprocessCalcTokens(tokenizeCalc(trimmed)) ?: return null
        if (tokens.isEmpty() || tokens.size > 80) return null
        return try {
            val parser = CalcParser(tokens)
            val value = parser.parseExpression()
            if (!parser.atEnd() || !value.isFinite()) null else value
        } catch (e: CalcFail) {
            null
        }
    }

    /**
     * A expressão contém número + operador/função? Usado pelo parser para
     * decidir se "quanto é X" é calculadora ou outra coisa ("quanto é o
     * volume" não é). Não garante que [calculate] aceite.
     */
    fun looksLikeMath(expression: String): Boolean {
        val tokens = tokenizeCalc(expression)
        val hasNumber = tokens.any { isNumberToken(it) || it in NUMBER_WORDS_ALL }
        val hasOperator = tokens.any {
            it in setOf("+", "-", "*", "/", "^", "%", "x", "vezes", "dividido",
                "raiz", "elevado", "quadrado", "cubo", "metade", "dobro", "triplo") ||
                it == "mais" || it == "menos"
        }
        return hasNumber && hasOperator
    }

    /**
     * A frase inteira é só vocabulário matemático? ("10 dividido por zero"
     * sim; "2 mais banana" não.) Usado para aceitar expressão solta sem
     * gatilho ("2 mais 2") sem roubar comando nenhum.
     */
    fun isMathPhrase(expression: String): Boolean {
        if (!looksLikeMath(expression)) return false
        val mathWords = NUMBER_WORDS_ALL + setOf(
            "+", "-", "*", "/", "^", "%", "(", ")", "x", "vezes", "dividido",
            "dividir", "por", "de", "e", "mais", "menos", "raiz", "quadrada",
            "elevado", "a", "ao", "quadrado", "cubo", "potencia", "cento",
            "metade", "dobro", "triplo", "virgula", "meio", "meia", "soma",
            "diferenca", "produto", "divisao", "entre"
        )
        return tokenizeCalc(expression).all { isNumberToken(it) || it in mathWords }
    }

    /**
     * "soma de 2 e 3" / "diferença entre 10 e 3" / "produto de 2 e 3":
     * o "e" vira o operador nomeado. Fora isso, "e" só vive dentro de
     * número por extenso ("vinte e cinco") e não é operador.
     */
    private fun preprocessCalcTokens(tokens: List<String>): List<String>? {
        var rest = tokens
        if (rest.firstOrNull() in setOf("a", "o")) rest = rest.drop(1)
        val head = rest.firstOrNull() ?: return tokens
        val operator = when (head) {
            "soma" -> "+"
            "diferenca" -> "-"
            "produto" -> "*"
            "divisao" -> "/"
            else -> return tokens
        }
        rest = rest.drop(1)
        if (rest.firstOrNull() in setOf("de", "entre")) rest = rest.drop(1)
        if (rest.isEmpty()) return null
        return rest.map { if (it == "e") operator else it }
    }

    private class CalcParser(private val tokens: List<String>) {
        private var pos = 0

        fun atEnd(): Boolean = pos >= tokens.size
        private fun peek(): String? = tokens.getOrNull(pos)
        private fun next(): String = tokens.getOrNull(pos++) ?: throw CalcFail()
        private fun accept(vararg words: String): Boolean {
            val current = peek()
            if (current != null && current in words) { pos++; return true }
            return false
        }

        fun parseExpression(): Double {
            var value = parseTerm()
            while (true) {
                value = when {
                    accept("+", "mais") -> value + parseTerm()
                    accept("-", "menos") -> value - parseTerm()
                    else -> return value
                }
            }
        }

        private fun parseTerm(): Double {
            var value = parseFactor()
            while (true) {
                value = when {
                    accept("*", "x", "vezes") -> value * parseFactor()
                    accept("/") -> divide(value, parseFactor())
                    peek() in setOf("dividido", "dividir") -> {
                        pos++; accept("por"); divide(value, parseFactor())
                    }
                    // "3 por 4" = multiplicação. "15 por cento" já foi
                    // consumido no pós-fixo de porcentagem, não chega aqui.
                    peek() == "por" -> { pos++; value * parseFactor() }
                    // Implícita só antes de "(" ou "raiz": "2 (3 + 1)".
                    peek() in setOf("(", "raiz") -> value * parseFactor()
                    else -> return value
                }
            }
        }

        private fun divide(a: Double, b: Double): Double {
            if (b == 0.0) throw CalcFail()
            return a / b
        }

        private fun parseFactor(): Double {
            val base = parseUnary()
            return when {
                accept("^") -> power(base, parseFactor())
                peek() == "elevado" -> {
                    pos++
                    when {
                        accept("ao") && accept("quadrado") -> power(base, 2.0)
                        accept("ao") && accept("cubo") -> power(base, 3.0)
                        else -> { accept("a", "ao"); power(base, parseFactor()) }
                    }
                }
                peek() == "ao" && tokens.getOrNull(pos + 1) in setOf("quadrado", "cubo") -> {
                    val squared = tokens[pos + 1] == "quadrado"
                    pos += 2
                    power(base, if (squared) 2.0 else 3.0)
                }
                else -> base
            }
        }

        private fun power(base: Double, exponent: Double): Double {
            if (abs(exponent) > 1000.0) throw CalcFail()
            val result = base.pow(exponent)
            if (!result.isFinite()) throw CalcFail()
            return result
        }

        private fun parseUnary(): Double = when {
            accept("-", "menos") -> -parseUnary()
            accept("+", "mais") -> parseUnary()
            peek() == "raiz" -> {
                pos++; accept("quadrada"); accept("de")
                val operand = parseUnary()
                if (operand < 0.0) throw CalcFail()
                sqrt(operand)
            }
            peek() in setOf("metade", "dobro", "triplo") -> {
                val factor = when (next()) {
                    "metade" -> 0.5
                    "dobro" -> 2.0
                    else -> 3.0
                }
                accept("de")
                factor * parseUnary()
            }
            else -> parsePostfix()
        }

        /** Pós-fixo de porcentagem: "15%" = 0,15; "15% de 200" = 30. */
        private fun parsePostfix(): Double {
            var value = parsePrimary()
            val isPercent = accept("%") ||
                (peek() == "por" && tokens.getOrNull(pos + 1) == "cento")
                    .also { if (it) pos += 2 }
            if (isPercent) {
                value /= 100.0
                if (accept("de")) value *= parseFactor()
            }
            return value
        }

        private fun parsePrimary(): Double {
            if (accept("(")) {
                val value = parseExpression()
                if (!accept(")")) throw CalcFail()
                return value
            }
            val (value, used) = parseNumberAt(tokens, pos) ?: throw CalcFail()
            pos += used
            return value
        }
    }

    // ------------------------------------------------------ números falados

    private val SMALL_WORDS: Map<String, Double> = mapOf(
        "zero" to 0.0, "um" to 1.0, "uma" to 1.0, "dois" to 2.0, "duas" to 2.0,
        "tres" to 3.0, "quatro" to 4.0, "cinco" to 5.0, "seis" to 6.0,
        "sete" to 7.0, "oito" to 8.0, "nove" to 9.0, "dez" to 10.0,
        "onze" to 11.0, "doze" to 12.0, "treze" to 13.0, "quatorze" to 14.0,
        "catorze" to 14.0, "quinze" to 15.0, "dezesseis" to 16.0,
        "dezessete" to 17.0, "dezoito" to 18.0, "dezenove" to 19.0
    )
    private val TEN_WORDS: Map<String, Double> = mapOf(
        "vinte" to 20.0, "trinta" to 30.0, "quarenta" to 40.0,
        "cinquenta" to 50.0, "sessenta" to 60.0, "setenta" to 70.0,
        "oitenta" to 80.0, "noventa" to 90.0
    )
    private val HUNDRED_WORDS: Map<String, Double> = mapOf(
        "cem" to 100.0, "cento" to 100.0, "duzentos" to 200.0,
        "duzentas" to 200.0, "trezentos" to 300.0, "trezentas" to 300.0,
        "quatrocentos" to 400.0, "quatrocentas" to 400.0,
        "quinhentos" to 500.0, "quinhentas" to 500.0,
        "seiscentos" to 600.0, "seiscentas" to 600.0,
        "setecentos" to 700.0, "setecentas" to 700.0,
        "oitocentos" to 800.0, "oitocentas" to 800.0,
        "novecentos" to 900.0, "novecentas" to 900.0
    )
    private val SCALE_WORDS: Map<String, Double> = mapOf(
        "mil" to 1_000.0, "milhao" to 1_000_000.0, "milhoes" to 1_000_000.0,
        "bilhao" to 1_000_000_000.0, "bilhoes" to 1_000_000_000.0
    )
    private val NUMBER_WORDS_ALL: Set<String> =
        SMALL_WORDS.keys + TEN_WORDS.keys + HUNDRED_WORDS.keys + SCALE_WORDS.keys

    private fun isNumberToken(token: String): Boolean =
        token.isNotEmpty() && token.all { it.isDigit() || it == '.' || it == ',' } &&
            token.any { it.isDigit() }

    /**
     * Número em dígitos ("2,5", "1.000" = mil em pt-BR) ou por extenso
     * ("vinte e cinco", "cento e vinte e três", "dois mil", "um e meio",
     * "dois vírgula cinco") a partir de [start]. Valor to tokens consumidos.
     *
     * O "e" só entra dentro do número depois de dezena/centena/escala
     * ("vinte e cinco", "mil e cem"); "dois e três" NÃO é um número só.
     */
    internal fun parseNumberAt(tokens: List<String>, start: Int): Pair<Double, Int>? {
        if (start !in tokens.indices) return null
        val first = tokens[start]
        if (isNumberToken(first)) {
            val value = parseDigitToken(first) ?: return null
            return withDecimalPart(value, tokens, start + 1, 1)
        }
        if (first in setOf("meio", "meia")) return 0.5 to 1
        if (first !in NUMBER_WORDS_ALL) return null

        var total = 0.0
        var current = 0.0
        var lastRank = Int.MAX_VALUE // centena 3 > dezena 2 > unidade 1
        var lastScale = Double.MAX_VALUE // "mil mil" não é número
        var i = start
        var consumedAny = false
        while (i < tokens.size) {
            val token = tokens[i]
            when {
                token in HUNDRED_WORDS && lastRank > 3 -> {
                    current += HUNDRED_WORDS.getValue(token); lastRank = 3; i++
                }
                token in TEN_WORDS && lastRank > 2 -> {
                    current += TEN_WORDS.getValue(token); lastRank = 2; i++
                }
                token in SMALL_WORDS && lastRank > 1 -> {
                    current += SMALL_WORDS.getValue(token); lastRank = 1; i++
                }
                token in SCALE_WORDS &&
                    SCALE_WORDS.getValue(token) < lastScale -> {
                    val scale = SCALE_WORDS.getValue(token)
                    lastScale = scale
                    total += (if (current == 0.0) 1.0 else current) * scale
                    current = 0.0; lastRank = Int.MAX_VALUE; i++
                }
                token == "e" && consumedAny && i + 1 < tokens.size &&
                    tokens[i + 1] in NUMBER_WORDS_ALL &&
                    (current >= 20.0 || total > 0.0) -> i++ // "vinte e cinco"
                else -> break
            }
            consumedAny = true
        }
        if (!consumedAny) return null
        var value = total + current
        var used = i - start
        // "um e meio" / "duas e meia" = 1,5 / 2,5.
        if (tokens.getOrNull(i) == "e" &&
            tokens.getOrNull(i + 1) in setOf("meio", "meia")
        ) {
            value += 0.5; used += 2; i += 2
        }
        return withDecimalPart(value, tokens, i, used)
    }

    /** "dois vírgula cinco" = 2,5; "2 vírgula 75" = 2,75. */
    private fun withDecimalPart(
        value: Double, tokens: List<String>, i: Int, used: Int
    ): Pair<Double, Int> {
        if (tokens.getOrNull(i) != "virgula") return value to used
        val fracToken = tokens.getOrNull(i + 1) ?: return value to used
        val fracDigits = when {
            isNumberToken(fracToken) -> fracToken.filter { it.isDigit() }
            fracToken in SMALL_WORDS || fracToken in TEN_WORDS -> {
                val n = (SMALL_WORDS[fracToken] ?: TEN_WORDS[fracToken])!!.toInt()
                // "vírgula cinco" = ,5 ; "vírgula cinquenta" = ,50 (mesmo valor).
                if (n < 10) n.toString() else n.toString()
            }
            else -> return value to used
        }
        val frac = fracDigits.toDoubleOrNull() ?: return value to used
        var divisor = 1.0
        repeat(fracDigits.length) { divisor *= 10.0 }
        return (value + frac / divisor) to (used + 2)
    }

    /** "2,5" -> 2.5; "1.000" -> 1000 (milhar pt-BR); "1.5" -> 1.5 (ASR). */
    private fun parseDigitToken(token: String): Double? {
        val cleaned = when {
            ',' in token -> token.replace(".", "").replace(',', '.')
            token.count { it == '.' } >= 1 &&
                token.substringAfterLast('.').length == 3 &&
                token.substringBefore('.').length in 1..3 ->
                token.replace(".", "")
            else -> token
        }
        return cleaned.toDoubleOrNull()
    }

    // ------------------------------------------------------------ unidades

    private data class UnitDef(val code: String, val dimension: String, val toBase: Double)

    private val UNITS: Map<String, UnitDef> = listOf(
        // comprimento, base = metro
        UnitDef("mm", "length", 0.001), UnitDef("cm", "length", 0.01),
        UnitDef("m", "length", 1.0), UnitDef("km", "length", 1000.0),
        UnitDef("mi", "length", 1609.344), UnitDef("in", "length", 0.0254),
        UnitDef("ft", "length", 0.3048), UnitDef("yd", "length", 0.9144),
        // massa, base = kg
        UnitDef("mg", "mass", 0.000001), UnitDef("g", "mass", 0.001),
        UnitDef("kg", "mass", 1.0), UnitDef("t", "mass", 1000.0),
        UnitDef("lb", "mass", 0.45359237),
        // volume, base = litro
        UnitDef("ml", "volume", 0.001), UnitDef("l", "volume", 1.0),
        // tempo, base = segundo
        UnitDef("s", "time", 1.0), UnitDef("min", "time", 60.0),
        UnitDef("h", "time", 3600.0), UnitDef("d", "time", 86400.0),
        // velocidade, base = m/s
        UnitDef("ms", "speed", 1.0), UnitDef("kmh", "speed", 1.0 / 3.6),
        // temperatura é afim, tratada à parte em convert()
        UnitDef("celsius", "temperature", 1.0),
        UnitDef("fahrenheit", "temperature", 1.0),
        UnitDef("kelvin", "temperature", 1.0)
    ).associateBy { it.code }

    /** Apelidos pt-BR (já sem acento) -> código canônico de [UNITS]. */
    private val UNIT_ALIASES: Map<String, String> = buildMap {
        fun alias(code: String, vararg names: String) {
            put(code, code); names.forEach { put(it, code) }
        }
        alias("mm", "milimetro", "milimetros")
        alias("cm", "centimetro", "centimetros")
        alias("m", "metro", "metros")
        alias("km", "quilometro", "quilometros")
        alias("mi", "milha", "milhas")
        alias("in", "polegada", "polegadas")
        alias("ft", "pe", "pes")
        alias("yd", "jarda", "jardas")
        alias("mg", "miligrama", "miligramas")
        alias("g", "grama", "gramas")
        alias("kg", "quilo", "quilos", "quilograma", "quilogramas")
        alias("t", "tonelada", "toneladas")
        alias("lb", "libra", "libras")
        alias("ml", "mililitro", "mililitros")
        alias("l", "litro", "litros")
        alias("s", "segundo", "segundos", "seg")
        alias("min", "minuto", "minutos")
        alias("h", "hora", "horas")
        alias("d", "dia", "dias")
        alias("ms", "metros por segundo", "metro por segundo")
        alias("kmh", "quilometros por hora", "quilometro por hora", "km por hora")
        alias("celsius", "c", "centigrado", "centigrados", "graus", "grau",
            "graus celsius", "grau celsius")
        alias("fahrenheit", "f", "graus fahrenheit", "grau fahrenheit")
        alias("kelvin", "k", "kelvins")
    }

    /** Código canônico de uma unidade falada/digitada, ou null se desconhecida. */
    fun canonicalUnit(raw: String): String? {
        val folded = fold(raw).trim()
            .removePrefix("graus ").removePrefix("grau ")
        return UNIT_ALIASES[folded] ?: UNIT_ALIASES[fold(raw).trim()]
    }

    /**
     * Converte entre unidades da mesma grandeza. Null se unidade
     * desconhecida ou grandezas incompatíveis (km -> kg não existe).
     * Moeda NÃO é unidade: câmbio é [KIND_CURRENCY], com fonte externa.
     */
    fun convert(value: Double, from: String, to: String): Double? {
        val fromDef = UNITS[canonicalUnit(from) ?: return null] ?: return null
        val toDef = UNITS[canonicalUnit(to) ?: return null] ?: return null
        if (fromDef.dimension != toDef.dimension) return null
        if (fromDef.code == toDef.code) return value
        if (fromDef.dimension == "temperature") {
            val celsius = when (fromDef.code) {
                "celsius" -> value
                "fahrenheit" -> (value - 32.0) * 5.0 / 9.0
                else -> value - 273.15 // kelvin
            }
            return when (toDef.code) {
                "celsius" -> celsius
                "fahrenheit" -> celsius * 9.0 / 5.0 + 32.0
                else -> celsius + 273.15
            }
        }
        return value * fromDef.toBase / toDef.toBase
    }

    /** Unidade por extenso para falar: unitLabel("km", 10.0) = "quilômetros". */
    fun unitLabel(code: String, value: Double = 2.0): String {
        val singular = abs(value) == 1.0
        return when (canonicalUnit(code) ?: code) {
            "mm" -> if (singular) "milímetro" else "milímetros"
            "cm" -> if (singular) "centímetro" else "centímetros"
            "m" -> if (singular) "metro" else "metros"
            "km" -> if (singular) "quilômetro" else "quilômetros"
            "mi" -> if (singular) "milha" else "milhas"
            "in" -> if (singular) "polegada" else "polegadas"
            "ft" -> if (singular) "pé" else "pés"
            "yd" -> if (singular) "jarda" else "jardas"
            "mg" -> if (singular) "miligrama" else "miligramas"
            "g" -> if (singular) "grama" else "gramas"
            "kg" -> if (singular) "quilograma" else "quilogramas"
            "t" -> if (singular) "tonelada" else "toneladas"
            "lb" -> if (singular) "libra" else "libras"
            "ml" -> if (singular) "mililitro" else "mililitros"
            "l" -> if (singular) "litro" else "litros"
            "s" -> if (singular) "segundo" else "segundos"
            "min" -> if (singular) "minuto" else "minutos"
            "h" -> if (singular) "hora" else "horas"
            "d" -> if (singular) "dia" else "dias"
            "ms" -> "metros por segundo"
            "kmh" -> "quilômetros por hora"
            "celsius" -> if (singular) "grau Celsius" else "graus Celsius"
            "fahrenheit" -> if (singular) "grau Fahrenheit" else "graus Fahrenheit"
            "kelvin" -> "kelvin"
            else -> code
        }
    }

    /**
     * Reconhece frase de conversão inteira, crua ou normalizada:
     * "converte 10 km para milhas", "10 km em milhas",
     * "quantos metros tem um quilômetro", "uma hora e meia em minutos",
     * "menos dez graus celsius em fahrenheit", "2,5 kg em gramas".
     * Null para qualquer outra frase (inclusive moeda e grandeza trocada),
     * então o parser pode chamar cedo sem roubar comando: valor + unidade +
     * "para/em" + unidade compatível é exigência completa.
     */
    fun parseConversion(text: String): NexaCommand.UnitConversion? {
        var tokens = tokenizeWords(text)
        tokens = stripConversionAffixes(tokens)
        if (tokens.isEmpty()) return null

        // "quantos metros tem 1 km" / "quantas milhas são 10 km"
        if (tokens[0] in setOf("quantos", "quantas")) {
            val (to, usedTo) = parseUnitAt(tokens, 1) ?: return null
            var i = 1 + usedTo
            if (tokens.getOrNull(i) in setOf("tem", "ha", "sao", "e", "de")) i++
            val parsed = parseValueUnitAt(tokens, i) ?: return null
            if (parsed.end != tokens.size) return null
            return buildConversion(parsed.value, parsed.unit, to)
        }

        val parsed = parseValueUnitAt(tokens, 0) ?: return null
        var i = parsed.end
        if (tokens.getOrNull(i) !in setOf("para", "pra", "em", "a")) return null
        i++
        val (to, usedTo) = parseUnitAt(tokens, i) ?: return null
        if (i + usedTo != tokens.size) return null
        return buildConversion(parsed.value, parsed.unit, to)
    }

    private fun buildConversion(
        value: Double, from: String, to: String
    ): NexaCommand.UnitConversion? {
        val result = convert(value, from, to) ?: return null
        if (!result.isFinite()) return null
        return NexaCommand.UnitConversion(value, from, to, result)
    }

    private data class ValueUnit(val value: Double, val unit: String, val end: Int)

    /** Valor (com sinal opcional) + unidade em [start]; "1 hora e meia" = 1,5 h. */
    private fun parseValueUnitAt(tokens: List<String>, start: Int): ValueUnit? {
        var i = start
        var sign = 1.0
        if (tokens.getOrNull(i) in setOf("-", "menos")) { sign = -1.0; i++ }
        val (number, used) = parseNumberAt(tokens, i) ?: return null
        i += used
        val (unit, usedUnit) = parseUnitAt(tokens, i) ?: return null
        i += usedUnit
        var value = sign * number
        // "uma hora e meia em minutos": o "e meia" vem depois da unidade.
        if (tokens.getOrNull(i) == "e" &&
            tokens.getOrNull(i + 1) in setOf("meio", "meia")
        ) {
            value += sign * 0.5
            i += 2
        }
        return ValueUnit(value, unit, i)
    }

    /** Unidade (frase mais longa primeiro: "graus celsius", "km por hora"). */
    private fun parseUnitAt(tokens: List<String>, start: Int): Pair<String, Int>? {
        for (length in 3 downTo 1) {
            if (start + length > tokens.size) continue
            val phrase = tokens.subList(start, start + length).joinToString(" ")
            UNIT_ALIASES[phrase]?.let { return it to length }
        }
        return null
    }

    /** Tira gatilho/cortesia do início e do fim da frase de conversão. */
    private fun stripConversionAffixes(input: List<String>): List<String> {
        var tokens = input
        val leadPhrases = listOf(
            listOf("por", "gentileza"), listOf("por", "favor"),
            listOf("voce", "pode"), listOf("quero", "saber"),
            listOf("quanto", "e"), listOf("quanto", "da"),
            listOf("quanto", "fica"), listOf("qual", "e"),
            listOf("me", "diz"), listOf("me", "fala")
        )
        val leadWords = setOf(
            "converte", "converter", "converta", "transforma", "transformar",
            "transforme", "passa", "passar", "passe", "muda", "mudar",
            "nexa", "quero", "pode"
        )
        var changed = true
        while (changed && tokens.isNotEmpty()) {
            changed = false
            for (phrase in leadPhrases) {
                if (tokens.size > phrase.size &&
                    tokens.subList(0, phrase.size) == phrase
                ) {
                    tokens = tokens.drop(phrase.size); changed = true; break
                }
            }
            if (!changed && tokens.size > 1 && tokens[0] in leadWords) {
                tokens = tokens.drop(1); changed = true
            }
        }
        while (tokens.size > 2 &&
            tokens.takeLast(2) in listOf(listOf("por", "favor"), listOf("por", "gentileza"))
        ) {
            tokens = tokens.dropLast(2)
        }
        return tokens
    }

    // ------------------------------------------------------------ tokenizar

    private val ACCENT_FOLD: Map<Char, Char> = buildMap {
        for (c in "àáâãäå") put(c, 'a')
        for (c in "èéêë") put(c, 'e')
        for (c in "ìíîï") put(c, 'i')
        for (c in "òóôõö") put(c, 'o')
        for (c in "ùúûü") put(c, 'u')
        put('ç', 'c'); put('ñ', 'n'); put('ý', 'y'); put('ÿ', 'y')
    }

    /** Minúsculas sem acento, preservando dígitos e símbolos de conta. */
    internal fun fold(text: String): String =
        text.lowercase().map { ACCENT_FOLD[it] ?: it }.joinToString("")

    /** Tokens de conta: números (com ,/. interno), palavras e símbolos. */
    private fun tokenizeCalc(text: String): List<String> {
        val folded = fold(text)
            .replace("²", " ao quadrado ")
            .replace("³", " ao cubo ")
            .replace("√", " raiz de ")
            .replace('×', '*').replace('÷', '/').replace('−', '-')
        val tokens = mutableListOf<String>()
        var i = 0
        while (i < folded.length) {
            val ch = folded[i]
            when {
                ch.isWhitespace() -> i++
                ch.isDigit() -> {
                    var j = i
                    while (j < folded.length &&
                        (folded[j].isDigit() ||
                            ((folded[j] == ',' || folded[j] == '.') &&
                                folded.getOrNull(j + 1)?.isDigit() == true))
                    ) j++
                    tokens += folded.substring(i, j); i = j
                }
                ch.isLetter() -> {
                    var j = i
                    while (j < folded.length && folded[j].isLetter()) j++
                    tokens += folded.substring(i, j); i = j
                }
                ch in "+-*/^%()" -> { tokens += ch.toString(); i++ }
                else -> i++ // pontuação restante some
            }
        }
        return tokens
    }

    /** Tokens de frase: palavras e números (com sinal colado "-40", "2,5"). */
    private fun tokenizeWords(text: String): List<String> {
        val folded = fold(text)
            .replace("km/h", " kmh ")
            .replace("m/s", " ms ")
        val tokens = mutableListOf<String>()
        var i = 0
        while (i < folded.length) {
            val ch = folded[i]
            when {
                ch.isWhitespace() -> i++
                ch.isDigit() || (ch == '-' && folded.getOrNull(i + 1)?.isDigit() == true) -> {
                    var j = i + 1
                    while (j < folded.length &&
                        (folded[j].isDigit() ||
                            ((folded[j] == ',' || folded[j] == '.') &&
                                folded.getOrNull(j + 1)?.isDigit() == true))
                    ) j++
                    val raw = folded.substring(i, j)
                    if (raw.startsWith("-")) {
                        tokens += "-"; tokens += raw.drop(1)
                    } else {
                        tokens += raw
                    }
                    i = j
                }
                ch.isLetter() -> {
                    var j = i
                    while (j < folded.length && folded[j].isLetter()) j++
                    tokens += folded.substring(i, j); i = j
                }
                else -> i++
            }
        }
        return tokens
    }
}
