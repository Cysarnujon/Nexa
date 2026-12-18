package com.nexus.nexa

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.text.Normalizer
import java.util.Locale

/** Uma faixa de música encontrada no aparelho (MediaStore). */
data class NexaTrack(
    val id: Long,
    val title: String,
    val artist: String,
    val uri: String,
    val durationMs: Long
)

/**
 * Player de música interno do Nexa.
 *
 * Toca os arquivos de música do próprio aparelho (MediaStore) com uma fila
 * simples, sem depender de nenhum app externo. Todos os métodos retornam
 * textos em pt-BR prontos para serem falados e nunca lançam exceção para
 * fora: qualquer erro vira um texto claro (ou lista vazia / null, conforme
 * o método).
 */
object NexaMusicPlayer {

    private const val MAX_TRACKS = 2000
    private const val SEEK_STEP_MS = 10_000

    /** Protege todo o estado compartilhado (player, fila, foco de áudio). */
    private val lock = Any()

    private var player: MediaPlayer? = null
    private var queue: List<NexaTrack> = emptyList()
    private var currentIndex: Int = -1
    private var appContext: Context? = null
    private var audioManager: AudioManager? = null

    // Guardado como Any para não referenciar AudioFocusRequest (API 26+)
    // em aparelhos antigos; o cast só acontece dentro do ramo API 26+.
    private var focusRequest: Any? = null

    /** Verdadeiro quando pausamos por perda transitória de foco e devemos retomar. */
    private var resumeOnFocusGain: Boolean = false

    private val audioAttributes: AudioAttributes
        get() = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
        synchronized(lock) {
            try {
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS -> {
                        // Perda definitiva: pausa e não retoma sozinho.
                        resumeOnFocusGain = false
                        pausePlayerLocked()
                    }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                        // Ex.: ligação ou outro app tocando por instantes.
                        val wasPlaying = isPlayingLocked()
                        if (wasPlaying) {
                            pausePlayerLocked()
                            resumeOnFocusGain = true
                        }
                    }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                        // Ex.: aviso sonoro curto: abaixa o volume em vez de pausar.
                        try {
                            player?.setVolume(0.2f, 0.2f)
                        } catch (_: Exception) {
                        }
                    }
                    AudioManager.AUDIOFOCUS_GAIN -> {
                        try {
                            player?.setVolume(1.0f, 1.0f)
                        } catch (_: Exception) {
                        }
                        if (resumeOnFocusGain) {
                            resumeOnFocusGain = false
                            try {
                                player?.start()
                            } catch (_: Exception) {
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // Listener de foco nunca pode derrubar o app.
            }
        }
    }

    /** Permissão de leitura de áudio conforme a versão do Android. */
    fun permissionName(): String {
        return if (Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
    }

    fun hasPermission(context: Context): Boolean {
        return try {
            context.checkSelfPermission(permissionName()) == PackageManager.PERMISSION_GRANTED
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Lista as músicas do aparelho, ordenadas por título.
     *
     * Se [query] for informada, filtra por título, artista ou álbum
     * ignorando acentos e maiúsculas/minúsculas. Sem query, retorna tudo
     * (até [MAX_TRACKS] faixas). Sem permissão ou em qualquer erro,
     * retorna lista vazia.
     */
    fun loadTracks(context: Context, query: String?): List<NexaTrack> {
        val normalizedQuery = query?.let { normalize(it) }.orEmpty()
        val queryTokens = normalizedQuery.split(' ').filter { it.isNotEmpty() }

        // Primeiro tenta filtrando IS_MUSIC; se o provedor do aparelho não
        // tiver essa coluna, tenta de novo sem ela.
        for (useIsMusic in listOf(true, false)) {
            try {
                return queryTracks(context, queryTokens, useIsMusic)
            } catch (_: SecurityException) {
                return emptyList()
            } catch (_: IllegalArgumentException) {
                // Coluna inexistente neste aparelho: tenta sem IS_MUSIC.
                if (!useIsMusic) return emptyList()
            } catch (_: Exception) {
                return emptyList()
            }
        }
        return emptyList()
    }

    private fun queryTracks(
        context: Context,
        queryTokens: List<String>,
        useIsMusic: Boolean
    ): List<NexaTrack> {
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION
        )
        val selection = if (useIsMusic) {
            "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND " +
                "${MediaStore.Audio.Media.DURATION} > 0"
        } else {
            "${MediaStore.Audio.Media.DURATION} > 0"
        }
        val sortOrder = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"

        val tracks = mutableListOf<NexaTrack>()
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            null,
            sortOrder
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val durationColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)

            while (cursor.moveToNext()) {
                val durationMs = cursor.getLong(durationColumn)
                if (durationMs <= 0L) continue

                val title = cursor.getString(titleColumn)?.trim()
                    ?.takeIf { it.isNotEmpty() } ?: "Sem título"
                val rawArtist = cursor.getString(artistColumn)?.trim().orEmpty()
                val artist = if (rawArtist.isEmpty() || rawArtist == "<unknown>") {
                    "artista desconhecido"
                } else {
                    rawArtist
                }
                val album = cursor.getString(albumColumn)?.trim().orEmpty()

                if (queryTokens.isNotEmpty()) {
                    val haystack = normalize("$title $artist $album")
                    if (!queryTokens.all { haystack.contains(it) }) continue
                }

                val id = cursor.getLong(idColumn)
                val uri = ContentUris.withAppendedId(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    id
                ).toString()
                tracks.add(NexaTrack(id, title, artist, uri, durationMs))
                if (tracks.size >= MAX_TRACKS) break
            }
        }
        return tracks
    }

    /**
     * Carrega [tracks] como fila e começa a tocar a partir de [startIndex]
     * (limitado ao intervalo válido da fila). Retorna o texto para falar.
     */
    fun playQueue(context: Context, tracks: List<NexaTrack>, startIndex: Int = 0): String {
        synchronized(lock) {
            return try {
                if (tracks.isEmpty()) {
                    "Não encontrei nenhuma música para tocar."
                } else {
                    appContext = context.applicationContext
                    queue = tracks.toList()
                    currentIndex = startIndex.coerceIn(0, queue.lastIndex)
                    resumeOnFocusGain = false
                    if (!requestAudioFocusLocked(context)) {
                        "Não consegui o foco de áudio para tocar música agora. " +
                            "Tente de novo em instantes."
                    } else {
                        startTrackLocked(context, currentIndex)
                            ?: describePlaying(queue[currentIndex])
                    }
                }
            } catch (_: Exception) {
                "Não consegui tocar a música agora."
            }
        }
    }

    /**
     * Controla a reprodução atual. [action] é uma de:
     * "play", "pause", "next", "previous", "ff" (avançar 10s) ou
     * "rw" (voltar 10s). Retorna null se não há nada tocando nem
     * carregado; caso contrário, o texto para falar.
     */
    fun control(context: Context, action: String): String? {
        synchronized(lock) {
            return try {
                if (queue.isEmpty() || currentIndex !in queue.indices) {
                    null
                } else {
                    appContext = context.applicationContext
                    val track = queue[currentIndex]
                    when (action.trim().lowercase(Locale.ROOT)) {
                        "play", "retomar", "continuar" -> {
                            resumeOnFocusGain = false
                            when {
                                isPlayingLocked() -> "Já está tocando: ${describe(track)}."
                                player != null -> {
                                    if (!requestAudioFocusLocked(context)) {
                                        "Não consegui o foco de áudio para retomar a música agora."
                                    } else {
                                        player?.start()
                                        describePlaying(track)
                                    }
                                }
                                else -> {
                                    // Fila carregada, mas o player foi liberado
                                    // (ex.: erro anterior): tenta tocar de novo.
                                    if (!requestAudioFocusLocked(context)) {
                                        "Não consegui o foco de áudio para tocar música agora. " +
                                            "Tente de novo em instantes."
                                    } else {
                                        startTrackLocked(context, currentIndex)
                                            ?: describePlaying(track)
                                    }
                                }
                            }
                        }
                        "pause", "pausar" -> {
                            resumeOnFocusGain = false
                            when {
                                isPlayingLocked() -> {
                                    pausePlayerLocked()
                                    "Música pausada: ${describe(track)}."
                                }
                                player != null -> "A música já está pausada: ${describe(track)}."
                                else -> "Nada está tocando agora."
                            }
                        }
                        "next", "proxima", "próxima" -> {
                            resumeOnFocusGain = false
                            val nextIndex = (currentIndex + 1) % queue.size
                            playAtLocked(context, nextIndex)
                        }
                        "previous", "prev", "anterior" -> {
                            resumeOnFocusGain = false
                            val previousIndex =
                                (currentIndex - 1 + queue.size) % queue.size
                            playAtLocked(context, previousIndex)
                        }
                        "ff", "avancar", "avançar" -> seekLocked(SEEK_STEP_MS, "Avancei")
                        "rw", "voltar", "retroceder" -> seekLocked(-SEEK_STEP_MS, "Voltei")
                        else -> "Não reconheci esse comando de música."
                    }
                }
            } catch (_: Exception) {
                "Não consegui controlar a música agora."
            }
        }
    }

    /** Faixa atual da fila, ou null se nada estiver carregado. */
    fun nowPlaying(): NexaTrack? {
        synchronized(lock) {
            return try {
                if (currentIndex in queue.indices) queue[currentIndex] else null
            } catch (_: Exception) {
                null
            }
        }
    }

    /** Verdadeiro se há uma fila carregada (tocando, pausada ou pronta para retomar). */
    fun isActive(): Boolean {
        synchronized(lock) {
            return queue.isNotEmpty() && currentIndex in queue.indices
        }
    }

    /** Para a reprodução, libera o player e limpa a fila. */
    fun stop() {
        synchronized(lock) {
            try {
                releasePlayerLocked()
                abandonAudioFocusLocked()
            } catch (_: Exception) {
            } finally {
                queue = emptyList()
                currentIndex = -1
                resumeOnFocusGain = false
                appContext = null
            }
        }
    }

    // ------------------------------------------------------------------
    // Internos (sempre chamados com [lock] já adquirido)
    // ------------------------------------------------------------------

    private fun describe(track: NexaTrack): String {
        return if (track.artist.isBlank() || track.artist == "artista desconhecido") {
            track.title
        } else {
            "${track.title} de ${track.artist}"
        }
    }

    private fun describePlaying(track: NexaTrack): String = "Tocando ${describe(track)}."

    private fun isPlayingLocked(): Boolean {
        return try {
            player?.isPlaying == true
        } catch (_: Exception) {
            false
        }
    }

    private fun pausePlayerLocked() {
        try {
            if (player?.isPlaying == true) player?.pause()
        } catch (_: Exception) {
        }
    }

    private fun releasePlayerLocked() {
        try {
            player?.setOnCompletionListener(null)
            player?.setOnErrorListener(null)
            player?.release()
        } catch (_: Exception) {
        } finally {
            player = null
        }
    }

    /** Troca para a faixa [index] da fila e toca. Retorna o texto para falar. */
    private fun playAtLocked(context: Context, index: Int): String {
        currentIndex = index
        if (!requestAudioFocusLocked(context)) {
            return "Não consegui o foco de áudio para tocar música agora. " +
                "Tente de novo em instantes."
        }
        return startTrackLocked(context, index) ?: describePlaying(queue[index])
    }

    /**
     * Cria um MediaPlayer novo para a faixa [index] e começa a tocar.
     * Retorna null em caso de sucesso ou o texto de erro para falar.
     */
    private fun startTrackLocked(context: Context, index: Int): String? {
        val track = queue.getOrNull(index)
            ?: return "Não encontrei essa música na fila."
        releasePlayerLocked()

        val newPlayer = MediaPlayer()
        return try {
            newPlayer.setAudioAttributes(audioAttributes)
            newPlayer.setDataSource(context, Uri.parse(track.uri))
            newPlayer.setOnCompletionListener {
                synchronized(lock) {
                    onTrackCompletedLocked()
                }
            }
            newPlayer.setOnErrorListener { _, _, _ ->
                synchronized(lock) {
                    // Mantém a fila carregada para "play"/"next" poderem
                    // tentar de novo; só libera o player que falhou.
                    releasePlayerLocked()
                }
                true
            }
            newPlayer.prepare()
            newPlayer.start()
            player = newPlayer
            currentIndex = index
            null
        } catch (_: Exception) {
            try {
                newPlayer.release()
            } catch (_: Exception) {
            }
            player = null
            currentIndex = index
            "Não consegui reproduzir ${describe(track)}. " +
                "O arquivo pode estar danificado ou em um formato não suportado."
        }
    }

    /** Fim natural da faixa: avança para a próxima ou para no fim da fila. */
    private fun onTrackCompletedLocked() {
        try {
            val context = appContext
            val nextIndex = currentIndex + 1
            if (context == null || nextIndex !in queue.indices) {
                // Fim da fila: para de verdade e limpa o estado.
                releasePlayerLocked()
                abandonAudioFocusLocked()
                queue = emptyList()
                currentIndex = -1
                resumeOnFocusGain = false
                appContext = null
                return
            }
            // Se a próxima faixa falhar, tenta as seguintes até o fim da
            // fila, para uma faixa danificada não travar a reprodução.
            var index = nextIndex
            while (index in queue.indices) {
                if (startTrackLocked(context, index) == null) return
                index++
            }
            releasePlayerLocked()
            abandonAudioFocusLocked()
            queue = emptyList()
            currentIndex = -1
            resumeOnFocusGain = false
            appContext = null
        } catch (_: Exception) {
            releasePlayerLocked()
        }
    }

    private fun seekLocked(deltaMs: Int, verb: String): String {
        val currentPlayer = player ?: return "Nada está tocando agora."
        val track = queue[currentIndex]
        return try {
            val durationMs = try {
                currentPlayer.duration
            } catch (_: Exception) {
                -1
            }.takeIf { it > 0 } ?: track.durationMs.toInt()
            val target = (currentPlayer.currentPosition + deltaMs)
                .coerceIn(0, maxOf(0, durationMs - 500))
            currentPlayer.seekTo(target)
            "$verb 10 segundos. ${describePlaying(track)}"
        } catch (_: Exception) {
            "Não consegui ${if (deltaMs > 0) "avançar" else "voltar"} a música agora."
        }
    }

    private fun requestAudioFocusLocked(context: Context): Boolean {
        return try {
            val manager = audioManager
                ?: (context.applicationContext
                    .getSystemService(Context.AUDIO_SERVICE) as? AudioManager)
                    ?.also { audioManager = it }
                ?: return false

            val result = if (Build.VERSION.SDK_INT >= 26) {
                val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(audioAttributes)
                    .setOnAudioFocusChangeListener(focusChangeListener)
                    .build()
                focusRequest = request
                manager.requestAudioFocus(request)
            } else {
                @Suppress("DEPRECATION")
                manager.requestAudioFocus(
                    focusChangeListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN
                )
            }
            result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } catch (_: Exception) {
            false
        }
    }

    private fun abandonAudioFocusLocked() {
        try {
            val manager = audioManager ?: return
            if (Build.VERSION.SDK_INT >= 26) {
                (focusRequest as? AudioFocusRequest)?.let {
                    manager.abandonAudioFocusRequest(it)
                }
            } else {
                @Suppress("DEPRECATION")
                manager.abandonAudioFocus(focusChangeListener)
            }
        } catch (_: Exception) {
        } finally {
            focusRequest = null
        }
    }

    /** Remove acentos, baixa a caixa e normaliza espaços para a busca. */
    private fun normalize(text: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
