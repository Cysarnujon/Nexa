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

    /**
     * Velocidades da auto rolagem: nível -> (pausa ms entre roladas,
     * fração da altura da tela arrastada em cada gesto).
     *
     * Correção do YouTube (2026-12-19): a rolagem antiga preferia
     * ACTION_SCROLL_FORWARD no nó rolável; no feed ele avança só um
     * item ("dá só uma mexida") e a fração pedida era ignorada. Agora
     * cada rolada é um arrastar de verdade, grande (70% da tela no
     * nível normal), e a pausa dá tempo de o conteúdo carregar.
     */
    val AUTO_SCROLL_SPEEDS: List<Pair<Long, Float>> = listOf(
        3_200L to 0.45f,
        2_600L to 0.55f,
        2_100L to 0.70f,
        1_600L to 0.78f,
        1_150L to 0.85f
    )

    const val AUTO_SCROLL_DEFAULT_LEVEL = 2

    /** Fração da tela arrastada numa rolada simples ("rola pra baixo"). */
    const val SCROLL_FRACTION = 0.70f

    /** Teto da fração ao escalar quando a primeira rolada não mexeu. */
    const val SCROLL_FRACTION_MAX = 0.88f

    /** Fração seguinte quando o conteúdo não mudou: gesto maior. */
    fun escalatedFraction(fraction: Float): Float =
        (fraction + 0.18f).coerceAtMost(SCROLL_FRACTION_MAX)

    /**
     * Duração do arrastar: gesto grande precisa de tempo para ser
     * arrastar (e não toque/fling curto que o feed ignora ou que
     * dispara longe demais). 70% da tela -> ~440 ms.
     */
    fun swipeDurationMs(fraction: Float): Long =
        (300f + fraction.coerceIn(0f, 1f) * 200f).toLong()
            .coerceIn(340L, 500L)

    /**
     * Pontuação de um nó rolável candidato: privilegia área E altura,
     * para o feed vertical (alto) vencer fileiras horizontais de
     * chips/carrosséis (largas, mas baixas). -1 = pequeno demais para
     * ser a rolagem principal da tela.
     */
    fun scrollableScore(
        width: Int,
        height: Int,
        screenWidth: Int,
        screenHeight: Int
    ): Long {
        if (screenWidth <= 0 || screenHeight <= 0) return -1L
        if (width < screenWidth * 0.35f) return -1L
        if (height < screenHeight * 0.18f) return -1L
        return width.toLong() * height.toLong() * height.toLong()
    }

    /** Geometria pura do arrastar, em pixels da tela. */
    data class SwipeGeometry(
        val startX: Float,
        val startY: Float,
        val endX: Float,
        val endY: Float
    )

    /**
     * Arrastar dentro dos limites do maior nó rolável (ex.: o feed,
     * sem passar por cima do vídeo fixo no topo), ou na tela toda se
     * os limites forem inválidos/pequenos. A distância é [fraction]
     * da altura da TELA, limitada a 86% da altura útil dos limites,
     * com margem nas bordas para não cair em gesto do sistema
     * (status em cima, navegação embaixo). [forward] = rolar para
     * baixo (dedo sobe).
     */
    fun swipeGeometry(
        boundsLeft: Int,
        boundsTop: Int,
        boundsRight: Int,
        boundsBottom: Int,
        screenWidth: Int,
        screenHeight: Int,
        fraction: Float,
        forward: Boolean
    ): SwipeGeometry {
        val usable = boundsRight - boundsLeft >= screenWidth * 0.35f &&
            boundsBottom - boundsTop >= screenHeight * 0.18f
        val left = if (usable) boundsLeft.coerceIn(0, screenWidth)
        else 0
        val right = if (usable) boundsRight.coerceIn(0, screenWidth)
        else screenWidth
        val top = if (usable) boundsTop.coerceIn(0, screenHeight)
        else (screenHeight * 0.10f).toInt()
        val bottom = if (usable) boundsBottom.coerceIn(0, screenHeight)
        else (screenHeight * 0.92f).toInt()
        val availHeight = (bottom - top).coerceAtLeast(1).toFloat()
        val distance = minOf(
            fraction.coerceIn(0.1f, SCROLL_FRACTION_MAX) * screenHeight,
            availHeight * 0.86f
        )
        val centerX = (left + right) / 2f
        val centerY = (top + bottom) / 2f
        val lowY = (centerY + distance / 2f)
            .coerceAtMost(bottom - availHeight * 0.04f)
        val highY = (centerY - distance / 2f)
            .coerceAtLeast(top + availHeight * 0.04f)
        return if (forward) {
            SwipeGeometry(centerX, lowY, centerX, highY)
        } else {
            SwipeGeometry(centerX, highY, centerX, lowY)
        }
    }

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
