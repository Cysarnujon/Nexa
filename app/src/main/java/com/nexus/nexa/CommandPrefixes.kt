package com.nexus.nexa

/**
 * Remoção de prefixos e sufixos de cortesia antes de parsear o comando.
 *
 * Ex.: "por favor, liga a tv"  -> "liga a tv"
 *      "você pode desligar a televisão?" -> "desligar a televisão"
 *      "ei nexa, abra o whatsapp" -> "abrir o whatsapp"
 *
 * Prefixos são removidos do mais longo para o mais curto
 * (ex.: "quero saber" antes de "quero").
 */
object CommandPrefixes {

    private val PREFIXES = listOf(
        "eu gostaria de saber", "gostaria de saber", "eu queria saber",
        "queria saber", "quero saber", "eu quero que voce", "quero que voce",
        "eu gostaria de", "gostaria de", "eu queria", "queria", "eu quero",
        "voce poderia", "voce pode", "voce consegue", "poderia",
        "da pra", "da para", "me diz", "me fala", "me conta",
        "por favor", "por gentileza", "ei nexa", "oi nexa", "ola nexa",
        "bom dia", "boa tarde", "boa noite",
        "nexa", "pode", "consegue", "quero", "entao", "olha", "escuta"
    )

    private val SUFFIXES = listOf(
        " por favor", " por gentileza", " para mim", " pra mim", " nexa",
        " ai", " viu", " beleza"
    )

    /** Remove prefixos e sufixos de cortesia, devolvendo o núcleo do comando. */
    fun stripAffixes(input: String): String {
        var text = input
        var changed = true
        while (changed && text.isNotEmpty()) {
            changed = false
            for (p in PREFIXES) {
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
            for (s in SUFFIXES) {
                if (text.endsWith(s) && text.length > s.length) {
                    text = text.removeSuffix(s); changed = true; break
                }
            }
        }
        return text.trim()
    }
}
