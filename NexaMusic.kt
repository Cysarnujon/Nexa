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
import java.io.File
import java.text.Normalizer
import java.util.Locale

/** Uma faixa de música encontrada no aparelho (MediaStore). */
data class NexaTrack(
    val id: Long,
    val title: String,
    val artist: String,
    val uri: String,
    val durationMs: Long,
    /** Caminho do arquivo (coluna DATA), usado só como reserva se a URI falhar. */
    val dataPath: String? = null
)

/**
 * Player de música interno do Nexa.
 *
 * Toca os arquivos de música do próprio aparelho (MediaStore) com uma fila
 * simples, sem depender de nenhum app externo.
 *
 * A reprodução é assíncrona e confirmada: [playQueue]/[control] retornam
 * "Carregando…" e o "Tocando…" só é anunciado pelo callback
 * [onPlaybackEvent] depois que o MediaPlayer preparou, deu start e
 * confirmou `isPlaying`. Erro de reprodução nunca é silencioso: vira texto
 * com o código do erro (what/extra), tenta o caminho do arquivo como
 * reserva e depois a próxima faixa uma vez.
 *
 * Quem chama NÃO deve falar (TTS) por cima do início da música: a voz rouba
 * o foco de áudio e pausa/abaixa o player. Por isso o evento "Tocando…"
 * vem com `speak=false` (mostrar na tela; a própria música é o retorno) e
 * só erros vêm com `speak=true`.
 */
object NexaMusicPlayer {

    private const val MAX_TRACKS = 2000
    private const val SEEK_STEP_MS = 10_000

    /** Protege todo o estado compartilhado (player, fila, foco de áudio). */
    private val lock = Any()

    /**
     * Eventos assíncronos de reprodução: (texto, deveFalar).
     * "Tocando…"/"Tentando…" → deveFalar=false; erro final → true.
     */
    @Volatile
    var onPlaybackEvent: ((String, Boolean) -> Unit)? = null

    private var player: MediaPlayer? = null
    private var queue: List<NexaTrack> = emptyList()
    private var currentIndex: Int = -1
    private var appContext: Context? = null
    private var audioManager: AudioManager? = null

    /** Incrementado a cada troca de faixa; callbacks antigos são ignorados. */
    private var generation: Int = 0

    /** Verdadeiro entre o prepareAsync e o onPrepared/onError. */
    private var preparing: Boolean = false

    /** Intenção do usuário: tocar (true) ou ficar pausado (false). */
    private var wantPlaying: Boolean = false

    /** Aviso pendente (ex.: volume da mídia estava zerado e foi subido). */
    private var pendingNote: String? = null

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
                        // Perda definitiva (outro app assumiu): pausa e não
                        // retoma sozinho. Se ainda estava carregando, a
                        // intenção continua e o onPrepared tenta tocar.
                        resumeOnFocusGain = false
                        if (!preparing) {
                            wantPlaying = false
                            pausePlayerLocked()
                        }
                    }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                        // Ex.: ligação ou aviso sonoro. Pausa e retoma ao
                        // recuperar o foco — inclusive se a perda veio da
                        // própria voz do Nexa falando por cima.
                        if (wantPlaying && (isPlayingLocked() || preparing)) {
                            pausePlayerLocked()
                            resumeOnFocusGain = true
                        }
                    }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                        // Aviso curto: abaixa o volume em vez de pausar.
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
                        if (resumeOnFocusGain && wantPlaying && !preparing) {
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
            MediaStore.Audio.Media.DURATION,
            // Caminho do arquivo: reserva se tocar pela URI falhar.
            // Em alguns aparelhos/versões pode vir nulo — tudo bem.
            @Suppress("DEPRECATION") MediaStore.Audio.Media.DATA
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
            val dataColumn = cursor.getColumnIndex(
                @Suppress("DEPRECATION") MediaStore.Audio.Media.DATA
            )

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
                val dataPath = if (dataColumn >= 0) {
                    cursor.getString(dataColumn)?.trim()?.takeIf { it.isNotEmpty() }
                } else {
                    null
                }
                tracks.add(NexaTrack(id, title, artist, uri, durationMs, dataPath))
                if (tracks.size >= MAX_TRACKS) break
            }
        }
        return tracks
    }

    /**
     * Carrega [tracks] como fila e começa a tocar a partir de [startIndex].
     * Retorna "Carregando…" (o "Tocando…" confirmado vem depois pelo
     * [onPlaybackEvent], sem voz) ou o texto de erro imediato para falar.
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
                    wantPlaying = true
                    if (!requestAudioFocusLocked(context)) {
                        wantPlaying = false
                        "Não consegui o foco de áudio para tocar música agora. " +
                            "Tente de novo em instantes."
                    } else {
                        pendingNote = ensureAudibleVolumeLocked(context)
                        startTrackLocked(context, currentIndex, errorStreak = 0)
                            ?: "Carregando ${describe(queue[currentIndex])}…"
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
     * carregado; caso contrário, o texto para mostrar/falar.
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
                                preparing -> {
                                    wantPlaying = true
                                    "Carregando ${describe(track)}…"
                                }
                                player != null -> {
                                    if (!requestAudioFocusLocked(context)) {
                                        "Não consegui o foco de áudio para retomar a música agora."
                                    } else {
                                        pendingNote = ensureAudibleVolumeLocked(context)
                                        wantPlaying = true
                                        player?.setVolume(1.0f, 1.0f)
                                        player?.start()
                                        if (isPlayingLocked()) {
                                            describePlaying(track) + noteSuffixLocked()
                                        } else {
                                            wantPlaying = false
                                            "Não consegui retomar ${describe(track)}."
                                        }
                                    }
                                }
                                else -> {
                                    // Fila carregada, mas o player foi liberado
                                    // (ex.: erro anterior): tenta tocar de novo.
                                    if (!requestAudioFocusLocked(context)) {
                                        "Não consegui o foco de áudio para tocar música agora. " +
                                            "Tente de novo em instantes."
                                    } else {
                                        pendingNote = ensureAudibleVolumeLocked(context)
                                        wantPlaying = true
                                        startTrackLocked(context, currentIndex, errorStreak = 0)
                                            ?: "Carregando ${describe(track)}…"
                                    }
                                }
                            }
                        }
                        "pause", "pausar" -> {
                            resumeOnFocusGain = false
                            wantPlaying = false
                            when {
                                isPlayingLocked() -> {
                                    pausePlayerLocked()
                                    "Música pausada: ${describe(track)}."
                                }
                                preparing ->
                                    "Carregamento pausado: ${describe(track)} não vai tocar."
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
                generation++
                preparing = false
                wantPlaying = false
                releasePlayerLocked()
                abandonAudioFocusLocked()
            } catch (_: Exception) {
            } finally {
                queue = emptyList()
                currentIndex = -1
                resumeOnFocusGain = false
                pendingNote = null
                appContext = null
            }
        }
    }

    // ------------------------------------------------------------------
    // Lógica pura (testável sem Android)
    // ------------------------------------------------------------------

    /**
     * Se o volume da mídia está zerado, o nível audível para subir
     * (~40% do máximo, no mínimo 1); null se já está audível.
     */
    internal fun audibleVolumeTarget(current: Int, max: Int): Int? {
        if (max <= 0 || current > 0) return null
        return (max * 2 / 5).coerceAtLeast(1).coerceAtMost(max)
    }

    /** Texto do erro do MediaPlayer (what/extra) em pt-BR, com os códigos. */
    internal fun playbackErrorText(what: Int, extra: Int): String {
        val whatText = when (what) {
            MediaPlayer.MEDIA_ERROR_UNKNOWN -> "erro desconhecido"
            MediaPlayer.MEDIA_ERROR_SERVER_DIED -> "o serviço de mídia do aparelho morreu"
            else -> "erro $what"
        }
        val extraText = when (extra) {
            MediaPlayer.MEDIA_ERROR_IO -> "falha ao ler o arquivo"
            MediaPlayer.MEDIA_ERROR_MALFORMED -> "arquivo malformado"
            MediaPlayer.MEDIA_ERROR_UNSUPPORTED -> "formato não suportado"
            MediaPlayer.MEDIA_ERROR_TIMED_OUT -> "tempo esgotado ao abrir o arquivo"
            else -> "detalhe $extra"
        }
        return "$whatText, $extraText (códigos $what/$extra)"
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

    private fun noteSuffixLocked(): String {
        val note = pendingNote ?: return ""
        pendingNote = null
        return " $note"
    }

    private fun emitEvent(text: String, speak: Boolean) {
        try {
            onPlaybackEvent?.invoke(text, speak)
        } catch (_: Exception) {
            // Callback da tela nunca pode derrubar o player.
        }
    }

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
            player?.setOnPreparedListener(null)
            player?.setOnCompletionListener(null)
            player?.setOnErrorListener(null)
            player?.release()
        } catch (_: Exception) {
        } finally {
            player = null
            preparing = false
        }
    }

    private fun audioManagerLocked(context: Context): AudioManager? {
        return audioManager
            ?: (context.applicationContext
                .getSystemService(Context.AUDIO_SERVICE) as? AudioManager)
                ?.also { audioManager = it }
    }

    /**
     * Garante volume de mídia audível: se estiver zerado/mudo, sobe para
     * ~40% e devolve o aviso para mostrar. Modo silencioso e Não Perturbe
     * NÃO bloqueiam o stream de mídia, então não são mexidos.
     */
    private fun ensureAudibleVolumeLocked(context: Context): String? {
        return try {
            val manager = audioManagerLocked(context) ?: return null
            if (Build.VERSION.SDK_INT >= 23 &&
                manager.isStreamMute(AudioManager.STREAM_MUSIC)
            ) {
                manager.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_UNMUTE,
                    0
                )
            }
            val current = manager.getStreamVolume(AudioManager.STREAM_MUSIC)
            val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val target = audibleVolumeTarget(current, max) ?: return null
            manager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            "O volume da mídia estava zerado, subi para você ouvir."
        } catch (_: Exception) {
            null
        }
    }

    /** Troca para a faixa [index] da fila e toca. Retorna o texto imediato. */
    private fun playAtLocked(context: Context, index: Int): String {
        currentIndex = index
        wantPlaying = true
        if (!requestAudioFocusLocked(context)) {
            wantPlaying = false
            return "Não consegui o foco de áudio para tocar música agora. " +
                "Tente de novo em instantes."
        }
        pendingNote = ensureAudibleVolumeLocked(context)
        return startTrackLocked(context, index, errorStreak = 0)
            ?: "Carregando ${describe(queue[index])}…"
    }

    /**
     * Cria um MediaPlayer novo para a faixa [index] e prepara de forma
     * assíncrona. Retorna null se o carregamento começou (o resultado vem
     * pelo [onPlaybackEvent]) ou o texto de erro imediato para falar.
     *
     * [forceDataPath]: tocar pelo caminho do arquivo em vez da URI
     * (reserva quando a URI falha). [errorStreak]: quantas faixas seguidas
     * já falharam — tenta no máximo uma próxima faixa automaticamente.
     */
    private fun startTrackLocked(
        context: Context,
        index: Int,
        errorStreak: Int,
        forceDataPath: Boolean = false
    ): String? {
        val track = queue.getOrNull(index)
            ?: return "Não encontrei essa música na fila."
        releasePlayerLocked()
        generation++
        val gen = generation
        currentIndex = index

        val newPlayer = MediaPlayer()
        player = newPlayer
        preparing = true
        return try {
            // Atributos ANTES da fonte/preparo: mídia/música, para sair no
            // stream certo (alto-falante/fone) e não no de chamada/alarme.
            newPlayer.setAudioAttributes(audioAttributes)
            val dataPath = track.dataPath?.takeIf { File(it).exists() }
            if (forceDataPath && dataPath != null) {
                newPlayer.setDataSource(dataPath)
            } else {
                try {
                    newPlayer.setDataSource(context, Uri.parse(track.uri))
                } catch (e: Exception) {
                    // URI recusada na hora: reserva pelo caminho do arquivo.
                    if (dataPath == null) throw e
                    newPlayer.reset()
                    newPlayer.setAudioAttributes(audioAttributes)
                    newPlayer.setDataSource(dataPath)
                }
            }
            newPlayer.setOnPreparedListener {
                synchronized(lock) {
                    if (gen != generation) return@synchronized
                    preparing = false
                    onPreparedLocked(context, track)
                }
            }
            newPlayer.setOnCompletionListener {
                synchronized(lock) {
                    if (gen != generation) return@synchronized
                    onTrackCompletedLocked()
                }
            }
            newPlayer.setOnErrorListener { _, what, extra ->
                synchronized(lock) {
                    if (gen == generation) {
                        onPlaybackErrorLocked(
                            context, index, track, what, extra,
                            errorStreak, forceDataPath
                        )
                    }
                }
                true
            }
            newPlayer.prepareAsync()
            null
        } catch (e: Exception) {
            // Falha imediata ao abrir (antes do preparo assíncrono).
            releasePlayerLocked()
            val reason = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            failTrackLocked(
                context, index, track,
                "não consegui abrir o arquivo ($reason)", errorStreak
            )
        }
    }

    /** Preparo concluído: só aqui dá start e anuncia "Tocando" confirmado. */
    private fun onPreparedLocked(context: Context, track: NexaTrack) {
        val current = player ?: return
        if (!wantPlaying) {
            // Usuário pausou enquanto carregava: fica pronto, sem tocar.
            return
        }
        if (!requestAudioFocusLocked(context)) {
            wantPlaying = false
            emitEvent(
                "Carreguei ${describe(track)}, mas não consegui o foco de " +
                    "áudio para tocar agora. Diga “continua a música” para tentar.",
                speak = true
            )
            return
        }
        try {
            current.setVolume(1.0f, 1.0f)
            current.start()
        } catch (e: Exception) {
            val reason = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            releasePlayerLocked()
            emitEvent(
                "Não consegui reproduzir ${describe(track)}: $reason.",
                speak = true
            )
            return
        }
        if (isPlayingLocked()) {
            // Confirmado tocando. Sem voz: falar por cima roubaria o foco.
            emitEvent(describePlaying(track) + noteSuffixLocked(), speak = false)
        } else {
            emitEvent(
                "Dei play em ${describe(track)}, mas o aparelho não " +
                    "confirmou a reprodução. Tente “próxima música”.",
                speak = true
            )
        }
    }

    /** Erro assíncrono do MediaPlayer: reserva por caminho, depois próxima. */
    private fun onPlaybackErrorLocked(
        context: Context,
        index: Int,
        track: NexaTrack,
        what: Int,
        extra: Int,
        errorStreak: Int,
        forceDataPath: Boolean
    ) {
        releasePlayerLocked()
        // Primeira reserva: mesmo arquivo pelo caminho (DATA), se houver.
        if (!forceDataPath && track.dataPath?.let { File(it).exists() } == true) {
            val immediateError =
                startTrackLocked(context, index, errorStreak, forceDataPath = true)
            if (immediateError == null) return
            emitEvent(immediateError, speak = true)
            return
        }
        val message = failTrackLocked(
            context, index, track, playbackErrorText(what, extra), errorStreak
        )
        if (message != null) emitEvent(message, speak = true)
    }

    /**
     * Faixa falhou de vez: tenta a próxima uma vez (se houver) e devolve
     * null (resultado vem por evento), ou devolve o texto de erro final.
     */
    private fun failTrackLocked(
        context: Context,
        index: Int,
        track: NexaTrack,
        reason: String,
        errorStreak: Int
    ): String? {
        val nextIndex = index + 1
        if (errorStreak < 1 && nextIndex in queue.indices && wantPlaying) {
            val next = queue[nextIndex]
            emitEvent(
                "Não consegui reproduzir ${describe(track)}: $reason. " +
                    "Tentando a próxima: ${describe(next)}…",
                speak = false
            )
            return startTrackLocked(context, nextIndex, errorStreak + 1)
        }
        wantPlaying = false
        return "Não consegui reproduzir ${describe(track)}: $reason. " +
            "Diga “próxima música” para tentar outra faixa."
    }

    /** Fim natural da faixa: avança para a próxima ou para no fim da fila. */
    private fun onTrackCompletedLocked() {
        try {
            val context = appContext
            val nextIndex = currentIndex + 1
            if (context == null || nextIndex !in queue.indices || !wantPlaying) {
                // Fim da fila: para de verdade e limpa o estado.
                generation++
                releasePlayerLocked()
                abandonAudioFocusLocked()
                queue = emptyList()
                currentIndex = -1
                resumeOnFocusGain = false
                wantPlaying = false
                pendingNote = null
                appContext = null
                return
            }
            // Próxima faixa da fila; se ela falhar, o tratamento de erro
            // tenta mais uma e avisa — nunca silêncio sem explicação.
            val immediateError = startTrackLocked(context, nextIndex, errorStreak = 0)
            if (immediateError != null) emitEvent(immediateError, speak = true)
        } catch (_: Exception) {
            releasePlayerLocked()
        }
    }

    private fun seekLocked(deltaMs: Int, verb: String): String {
        val currentPlayer = player ?: return "Nada está tocando agora."
        if (preparing) return "Ainda estou carregando a música; tente de novo em instantes."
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
            val manager = audioManagerLocked(context) ?: return false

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
            result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED ||
                result == AudioManager.AUDIOFOCUS_REQUEST_DELAYED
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
