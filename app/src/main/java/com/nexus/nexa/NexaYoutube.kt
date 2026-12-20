package com.nexus.nexa

import java.net.URLEncoder

/**
 * Comandos do YouTube no celular: definições puras (sem Android), para o
 * parser, o executor e os testes compartilharem as mesmas regras.
 *
 * Três caminhos reais, nesta ordem de preferência:
 * 1. Deep links/intents do próprio YouTube (abrir, buscar, navegar).
 * 2. Teclas de mídia do Android (reprodução e avanço/retrocesso) e
 *    volume do fluxo de mídia do celular.
 * 3. Acessibilidade tocando no botão visível da tela atual (tela cheia,
 *    legendas, curtir, inscrever-se, compartilhar, velocidade...).
 *    Esse caminho depende da tela: se o botão não estiver visível, o
 *    executor diz isso em vez de fingir que fez.
 */
object NexaYoutube {

    const val PACKAGE = "com.google.android.youtube"

    // Ações (valor de NexaCommand.YoutubeAction.action).
    const val OPEN = "open"
    const val PLAY = "play"
    const val PAUSE = "pause"
    const val NEXT = "next"
    const val PREVIOUS = "previous"
    const val FORWARD = "forward"
    const val BACKWARD = "backward"
    const val RESTART = "restart"
    const val FULLSCREEN_ON = "fullscreen_on"
    const val FULLSCREEN_OFF = "fullscreen_off"
    const val SEARCH = "search"
    const val OPEN_FIRST_RESULT = "open_first_result"
    const val VOLUME_UP = "volume_up"
    const val VOLUME_DOWN = "volume_down"
    const val MUTE = "mute"
    const val UNMUTE = "unmute"
    const val SPEED_UP = "speed_up"
    const val SPEED_DOWN = "speed_down"
    const val SPEED_NORMAL = "speed_normal"
    const val NAVIGATE = "navigate"
    const val REPEAT = "repeat"
    const val SHUFFLE = "shuffle"
    const val SUBSCRIBE = "subscribe"
    const val LIKE = "like"
    const val DISLIKE = "dislike"
    const val SAVE_FAVORITE = "save_favorite"
    const val SHARE = "share"
    const val CAPTIONS_ON = "captions_on"
    const val CAPTIONS_OFF = "captions_off"
    const val DESCRIPTION = "description"
    const val AMBIENT_MODE = "ambient_mode"

    /** Destinos de navegação (query de [NAVIGATE]) -> caminho no YouTube. */
    private val NAVIGATION_PATHS = mapOf(
        "home" to "",
        "shorts" to "shorts",
        "subscriptions" to "feed/subscriptions",
        "history" to "feed/history",
        "library" to "feed/library",
        "playlists" to "feed/playlists",
        "liked" to "playlist?list=LL",
        "downloads" to "feed/downloads",
        "my_channel" to "feed/you"
    )

    val NAVIGATION_LABELS = mapOf(
        "home" to "página inicial do YouTube",
        "shorts" to "Shorts",
        "subscriptions" to "inscrições do YouTube",
        "history" to "histórico do YouTube",
        "library" to "biblioteca do YouTube",
        "playlists" to "playlists do YouTube",
        "liked" to "vídeos curtidos",
        "downloads" to "downloads do YouTube",
        "my_channel" to "seu canal no YouTube"
    )

    fun isNavigationTarget(target: String?): Boolean = target in NAVIGATION_PATHS

    /** URL do deep link de navegação; null se destino desconhecido. */
    fun navigationUrl(target: String?): String? {
        val path = NAVIGATION_PATHS[target] ?: return null
        return if (path.isEmpty()) "https://www.youtube.com"
        else "https://www.youtube.com/$path"
    }

    /**
     * URL de busca. [filter]: null (tudo), "channel", "playlist",
     * "recent" (ordenar por data de envio) ou "music" (só acrescenta
     * "música" à consulta quando ela ainda não diz isso).
     */
    fun searchUrl(query: String, filter: String? = null): String {
        var term = query.trim()
        if (filter == "music" && !term.contains("musica") && !term.contains("música")) {
            term = "$term música"
        }
        val encoded = URLEncoder.encode(term, "UTF-8")
        val sp = when (filter) {
            // Filtros públicos da busca do YouTube (parâmetro sp).
            "channel" -> "&sp=EgIQAg%253D%253D"
            "playlist" -> "&sp=EgIQAw%253D%253D"
            "recent" -> "&sp=CAI%253D"
            else -> ""
        }
        return "https://www.youtube.com/results?search_query=$encoded$sp"
    }

    /**
     * Sequência de botões (rótulos visíveis, pt/en) que a acessibilidade
     * deve tocar, em ordem, para a ação. Cada passo é uma lista de
     * alternativas: basta uma casar com texto/descrição de um nó
     * clicável. Lista vazia = ação não é por acessibilidade.
     */
    fun clickSequence(action: String): List<List<String>> = when (action) {
        FULLSCREEN_ON -> listOf(
            listOf("tela cheia", "fullscreen", "full screen", "expandir")
        )
        FULLSCREEN_OFF -> listOf(
            listOf("sair da tela cheia", "exit fullscreen", "exit full screen", "recolher")
        )
        SUBSCRIBE -> listOf(listOf("inscrever se", "inscreva se", "subscribe"))
        LIKE -> listOf(listOf("curtir", "gostei", "like"))
        DISLIKE -> listOf(listOf("nao gostei", "descurtir", "dislike"))
        SHARE -> listOf(listOf("compartilhar", "share"))
        CAPTIONS_ON -> listOf(
            listOf("ativar legendas", "legendas", "subtitles", "captions", "cc")
        )
        CAPTIONS_OFF -> listOf(
            listOf("desativar legendas", "legendas", "subtitles", "captions", "cc")
        )
        DESCRIPTION -> listOf(
            listOf("descricao", "description", "mais informacoes", "mostrar mais", "ler mais")
        )
        SAVE_FAVORITE -> listOf(
            listOf("salvar", "save"),
            listOf("favoritos", "assistir mais tarde", "watch later", "favorites")
        )
        REPEAT -> listOf(listOf("repetir", "repeat"))
        SHUFFLE -> listOf(listOf("aleatorio", "shuffle", "embaralhar"))
        SPEED_UP -> speedSequence(listOf("1 25x", "1,25x", "1 5x", "1,5x"))
        SPEED_DOWN -> speedSequence(listOf("0 75x", "0,75x", "0 5x", "0,5x"))
        SPEED_NORMAL -> speedSequence(listOf("normal", "1x"))
        AMBIENT_MODE -> listOf(
            listOf("configuracoes", "settings"),
            listOf("modo ambiente", "ambient mode")
        )
        else -> emptyList()
    }

    private fun speedSequence(choices: List<String>): List<List<String>> = listOf(
        listOf("configuracoes", "settings"),
        listOf("velocidade de reproducao", "playback speed", "velocidade"),
        choices
    )

    /** A ação depende de botão visível na tela atual do YouTube? */
    fun needsScreen(action: String): Boolean =
        action == OPEN_FIRST_RESULT || clickSequence(action).isNotEmpty()

    /** Frase de sucesso honesta (o que de fato foi feito). */
    fun successText(action: String, query: String? = null, amount: Int? = null): String =
        when (action) {
            OPEN -> "Abrindo o YouTube."
            PLAY -> "Reproduzindo o vídeo."
            PAUSE -> "Vídeo pausado."
            NEXT -> "Próximo vídeo."
            PREVIOUS -> "Vídeo anterior."
            FORWARD -> "Avançando ${amount ?: 10} segundos no vídeo."
            BACKWARD -> "Voltando ${amount ?: 10} segundos no vídeo."
            RESTART -> "Voltando o vídeo para o início."
            FULLSCREEN_ON -> "Tela cheia ativada."
            FULLSCREEN_OFF -> "Saí da tela cheia."
            SEARCH -> "Procurando “${query.orEmpty()}” no YouTube."
            OPEN_FIRST_RESULT -> "Abrindo o primeiro resultado."
            VOLUME_UP -> "Volume do vídeo aumentado."
            VOLUME_DOWN -> "Volume do vídeo diminuído."
            MUTE -> "Vídeo silenciado."
            UNMUTE -> "Som do vídeo ativado."
            SPEED_UP -> "Velocidade do vídeo aumentada."
            SPEED_DOWN -> "Velocidade do vídeo diminuída."
            SPEED_NORMAL -> "Velocidade do vídeo normal."
            NAVIGATE -> "Abrindo ${NAVIGATION_LABELS[query] ?: "o YouTube"}."
            REPEAT -> "Repetição alternada na playlist."
            SHUFFLE -> "Reprodução aleatória alternada na playlist."
            SUBSCRIBE -> "Inscrição feita no canal."
            LIKE -> "Vídeo curtido."
            DISLIKE -> "Vídeo descurtido."
            SAVE_FAVORITE -> "Vídeo salvo nos favoritos."
            SHARE -> "Abrindo o compartilhar do vídeo."
            CAPTIONS_ON -> "Legendas ativadas."
            CAPTIONS_OFF -> "Legendas desativadas."
            DESCRIPTION -> "Mostrando a descrição do vídeo."
            AMBIENT_MODE -> "Modo ambiente alternado."
            else -> "Feito."
        }

    /** Falha honesta: diz o que faltou, nunca finge sucesso. */
    fun failureText(action: String): String = when {
        action == OPEN_FIRST_RESULT ->
            "Não achei um resultado de vídeo visível na tela. " +
                "Abra a busca do YouTube com os resultados na tela e peça de novo."
        action == SAVE_FAVORITE ->
            "Não consegui salvar nos favoritos: o botão Salvar ou a lista " +
                "Favoritos não apareceu na tela atual do YouTube."
        action in setOf(SPEED_UP, SPEED_DOWN, SPEED_NORMAL) ->
            "Não consegui mudar a velocidade: o menu de configurações do " +
                "vídeo não abriu ou a opção de velocidade não apareceu. " +
                "Deixe o vídeo tocando, com os controles visíveis, e peça de novo."
        action == AMBIENT_MODE ->
            "Não achei o modo ambiente nas configurações deste vídeo. " +
                "Ele só existe em alguns vídeos e telas do YouTube."
        action in setOf(CAPTIONS_ON, CAPTIONS_OFF) ->
            "Não achei o botão de legendas na tela atual. " +
                "Deixe o vídeo tocando, com os controles visíveis, e peça de novo."
        needsScreen(action) ->
            "Não achei esse botão na tela atual do YouTube. " +
                "Deixe o vídeo aberto, com os controles visíveis, e peça de novo."
        else -> "Não consegui fazer isso no YouTube agora."
    }
}
