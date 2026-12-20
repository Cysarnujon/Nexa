package com.nexus.nexa

/**
 * Normalização de texto em português para comparação de comandos por regra.
 *
 * Transforma qualquer frase em minúsculas, remove acentos, substitui
 * pontuação por espaços e colapsa espaços múltiplos.
 *
 * Ex.: "Você pode LIGAR a TV?!"  -> "voce pode ligar a tv"
 *      "7:30"                    -> "7 30"
 *      "prime-video"             -> "prime video"
 *
 * Público para reusar ao casar nome de app/contato, que também são
 * normalizados antes da comparação.
 */
object TextNormalizer {

    private val ACCENTS: Map<Char, Char> = buildMap {
        for (c in "àáâãäå") put(c, 'a')
        for (c in "èéêë") put(c, 'e')
        for (c in "ìíîï") put(c, 'i')
        for (c in "òóôõö") put(c, 'o')
        for (c in "ùúûü") put(c, 'u')
        put('ç', 'c'); put('ñ', 'n'); put('ý', 'y'); put('ÿ', 'y')
    }

    /**
     * Minúsculas, sem acentos, pontuação vira espaço, espaços colapsados.
     */
    fun normalize(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text.lowercase()) {
            val plain = ACCENTS[ch] ?: ch
            sb.append(if (plain.isLetterOrDigit()) plain else ' ')
        }
        return sb.toString().split(' ').filter { it.isNotEmpty() }.joinToString(" ")
    }
}
