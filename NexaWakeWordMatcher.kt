package com.nexus.nexa

import java.util.Locale

/**
 * Extrai o comando que vem depois da palavra de ativação.
 * Retorna "" quando a frase contém apenas a palavra-chave e null
 * quando a frase não começa com uma forma reconhecida de ativação.
 */
object NexaWakeWordMatcher {
    private val wakePrefix = Regex(
        """^(?:(?:ei|hey|ok|oi)\s+)?nexa\b[\s,:;.!?\-]*""",
        RegexOption.IGNORE_CASE
    )

    fun extractCommand(transcript: String): String? {
        val trimmed = transcript.trim()
        val match = wakePrefix.find(trimmed) ?: return null
        return trimmed.substring(match.range.last + 1).trim().lowercase(Locale.ROOT)
    }

    fun isWakeOnly(transcript: String): Boolean =
        extractCommand(transcript)?.isEmpty() == true
}
