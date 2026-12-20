package com.nexus.nexa

/**
 * Parser de comandos de app do celular (Android).
 *
 * Encapsula "abre o <app>" e "ligar para <contato>".
 */
object AppCommandParser {

    // ------------------------------------------------------------------ abrir app

    /**
     * Detecta "abre o <app>" no celular.
     * Retorna null se não for comando de abrir app.
     */
    fun parseOpenApp(text: String, raw: String): NexaCommand? {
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

    // ------------------------------------------------------------------ ligar

    /**
     * Detecta "liga para <contato>" no celular.
     * Retorna null se não for comando de ligação.
     */
    fun parseCall(text: String, raw: String): NexaCommand? {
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

    // ------------------------------------------------------------------ helpers

    private fun stripLeadingWords(tokens: List<String>, words: Set<String>): List<String> {
        var i = 0
        while (i < tokens.size && tokens[i] in words) i++
        return tokens.drop(i)
    }
}
