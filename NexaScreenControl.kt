package com.nexus.nexa

/**
 * Controle de tela/sistema por voz, sem IA: constantes das ações e
 * lógica pura (velocidade da auto rolagem e resumo do texto visível)
 * separadas do serviço de acessibilidade para poder testar na JVM.
 *
 * O motor que toca/rola/digita de verdade vive em
 * [NexaAccessibilityService]; aqui só ficam decisões sem Android.
 */
object NexaScreenControl {
    const val SCROLL_DOWN = "scroll_down"
    const val SCROLL_UP = "scroll_up"
    const val SCROLL_END = "scroll_end"
    const val SCROLL_TOP = "scroll_top"
    const val AUTO_SCROLL_START = "auto_scroll_start"
    const val AUTO_SCROLL_STOP = "auto_scroll_stop"
    const val AUTO_SCROLL_FASTER = "auto_scroll_faster"
    const val AUTO_SCROLL_SLOWER = "auto_scroll_slower"
    const val TAP_LABEL = "tap_label"
    const val TAP_ITEM = "tap_item"
    const val TYPE_TEXT = "type_text"
    const val DELETE_TEXT = "delete_text"
    const val SELECT_ALL = "select_all"
    const val COPY = "copy"
    const val PASTE = "paste"
    const val ROTATION_LOCK = "rotation_lock"
    const val ROTATION_UNLOCK = "rotation_unlock"
    const val ROTATE_SCREEN = "rotate_screen"
    const val READ_SCREEN = "read_screen"
    const val POWER_OFF = "power_off"
    const val REBOOT = "reboot"
    const val POWER_MENU = "power_menu"

    /** Velocidades da auto rolagem: nível -> (intervalo ms, fração da tela). */
    val AUTO_SCROLL_SPEEDS: List<Pair<Long, Float>> = listOf(
        2_600L to 0.28f,
        2_000L to 0.36f,
        1_500L to 0.45f,
        1_000L to 0.55f,
        650L to 0.65f
    )

    const val AUTO_SCROLL_DEFAULT_LEVEL = 2

    fun clampSpeedLevel(level: Int): Int =
        level.coerceIn(0, AUTO_SCROLL_SPEEDS.lastIndex)

    fun speedLabel(level: Int): String = when (clampSpeedLevel(level)) {
        0 -> "bem devagar"
        1 -> "devagar"
        2 -> "na velocidade normal"
        3 -> "rápido"
        else -> "bem rápido"
    }

    /**
     * Resumo falável do texto visível: tira repetidos e vazios, corta
     * no limite para não virar leitura infinita. Só é usado quando o
     * Fernando pede "lê a tela" — nunca por conta própria.
     */
    fun summarizeVisibleText(
        texts: List<String>,
        maxChars: Int = 1_200,
        maxItems: Int = 40
    ): String {
        val seen = mutableSetOf<String>()
        val items = mutableListOf<String>()
        for (raw in texts) {
            val text = raw.replace(Regex("\\s+"), " ").trim()
            if (text.length < 2) continue
            val key = CommandParser.normalize(text)
            if (key.isBlank() || !seen.add(key)) continue
            items.add(text)
            if (items.size >= maxItems) break
        }
        if (items.isEmpty()) return ""
        var summary = items.joinToString(". ")
        if (summary.length > maxChars) {
            summary = summary.take(maxChars).substringBeforeLast(' ')
                .trimEnd('.', ',', ';') + "…"
        }
        return summary
    }
}
