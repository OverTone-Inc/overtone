package inc.overtone.mobile

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.util.AtomicFile
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class Playback(
    val current: Track? = null,
    val playing: Boolean = false,
    val wave: Boolean = false,
    val position: Long = 0,
    val duration: Long = 0,
    val queue: List<Track> = emptyList(),
    val index: Int = 0,
    val shuffle: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF,
    val volume: Float = 1f,
    val sleepUntil: Long = 0L,
    val bands: List<Int> = emptyList(),
    val gains: List<Int> = emptyList(),
    val error: String? = null
)

// Use the same ID in MediaStore/SAF, the session, the queue and the library.
internal fun Track.asItem(wave: Boolean = false): MediaItem {
    val metadata = MediaMetadata.Builder()
        .setTitle(title).setArtist(artist).setAlbumTitle(album)
        .setDurationMs(duration.coerceAtLeast(0))
        .setArtworkUri(art?.let { Uri.fromFile(File(it)) })
        .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
        .setExtras(Bundle().apply { putBoolean("favorite", favorite); putBoolean("overtoneWave", wave) })
        .build()
    return MediaItem.Builder().setMediaId(uri).setUri(uri).setMediaMetadata(metadata).build()
}

private fun MediaItem?.isWave() = this?.mediaMetadata?.extras?.getBoolean("overtoneWave") == true

internal fun MediaItem.asTrack(): Track = with(mediaMetadata) {
    Track(mediaId, title?.toString().orEmpty(), artist?.toString().orEmpty(),
        albumTitle?.toString().orEmpty(), durationMs ?: 0L, artworkUri?.path,
        extras?.getBoolean("favorite") == true)
}

private val adjustAudio = SessionCommand("inc.overtone.mobile.ADJUST_AUDIO", Bundle.EMPTY)

/** Main-thread client. The service remains the single playback owner, including after close(). */
// Service and controllers share the application's main looper. Keep no Context reference.
private var sessionAlive = false

class Audio(context: Context) : Player.Listener, MediaController.Listener {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val playback = MutableStateFlow(Playback())
    val state: StateFlow<Playback> = playback.asStateFlow()
    private var en = false
    private var controller: MediaController? = null
    private var connection: ListenableFuture<MediaController>? = null
    private val requests = Channel<suspend MediaController.() -> Unit>(Channel.UNLIMITED)
    private var worker: Job? = null
    private var queueDirty = false

    init {
        scope.launch { app.settings.collect { en = it.en } }
        scope.launch {
            // No progress polling while the Activity is stopped or playback is paused.
            combine(playback.subscriptionCount, playback) { subscribers, p ->
                subscribers > 0 && p.playing
            }.distinctUntilChanged().collectLatest { active ->
                while (active) {
                    delay(150)
                    val player = controller ?: break
                    playback.value = playback.value.copy(position = player.currentPosition.coerceAtLeast(0))
                }
            }
        }
        // An empty first launch has no reason to construct ExoPlayer or request a
        // service binding. send() connects on demand and drains pending commands.
        scope.launch {
            if (sessionAlive || withContext(Dispatchers.IO) { PlaybackStore(app).hasQueue() }) {
                connect()
            }
        }
    }

    private fun connect() {
        if (connection != null || !scope.isActive) return
        val future = runCatching {
            val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
            MediaController.Builder(app, token).setListener(this).buildAsync()
        }.getOrElse {
            while (requests.tryReceive().isSuccess) { /* discard stale commands */ }
            showError()
            return
        }
        connection = future
        future.addListener({
            if (!scope.isActive || connection !== future) return@addListener
            val remote = runCatching { future.get() }.getOrNull()
            if (remote == null || !remote.isConnected) {
                connection = null
                while (requests.tryReceive().isSuccess) { /* discard stale commands */ }
                showError()
                return@addListener
            }
            controller = remote
            remote.addListener(this)
            onExtrasChanged(remote, remote.sessionExtras)
            refresh(remote, true)
            worker = scope.launch {
                for (request in requests) {
                    try {
                        request(remote)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        showError()
                    }
                }
            }
        }, app.mainExecutor)
    }

    override fun onDisconnected(controller: MediaController) {
        if (this.controller !== controller) return
        worker?.cancel()
        this.controller = null
        connection = null
        if (scope.isActive) showError()
    }

    fun close() {
        scope.cancel()
        requests.cancel()
        controller?.removeListener(this)
        connection?.let { MediaController.releaseFuture(it) }
        connection = null
        controller = null
    }

    override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
        playback.value = playback.value.copy(
            volume = extras.getFloat("gain", 1f),
            sleepUntil = extras.getLong("sleep"),
            bands = extras.getIntArray("bands")?.toList().orEmpty(),
            gains = extras.getIntArray("gains")?.toList().orEmpty()
        )
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        // Resolving the duration of a source does not change song identities.
        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) queueDirty = true
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.size() == 1 && events.contains(Player.EVENT_VOLUME_CHANGED)) return
        refresh(player, queueDirty)
        queueDirty = false
    }

    private fun refresh(player: Player, queueChanged: Boolean) {
        val old = playback.value
        val queue = if (queueChanged || player.mediaItemCount != old.queue.size) {
            List(player.mediaItemCount) { player.getMediaItemAt(it).asTrack() }
        } else old.queue
        val index = player.currentMediaItemIndex
        val current = queue.getOrNull(index)
        playback.value = old.copy(
            current = current, queue = queue, index = index,
            playing = player.isPlaying, wave = player.currentMediaItem.isWave(),
            position = player.currentPosition.coerceAtLeast(0L),
            duration = player.duration.takeIf { it > 0 } ?: current?.duration ?: 0L,
            shuffle = player.shuffleModeEnabled, repeat = player.repeatMode
        )
    }

    override fun onPlayerError(error: PlaybackException) {
        playback.value = playback.value.copy(error = if (en)
            "Can't play this file. Check access and audio format."
        else "Не удалось воспроизвести файл. Проверьте доступ и формат записи.")
    }

    private fun showError() {
        playback.value = playback.value.copy(playing = false, error = if (en)
            "Playback service unavailable. Please try again."
        else "Плеер недоступен. Попробуйте ещё раз.")
    }

    fun clearError() { playback.value = playback.value.copy(error = null) }

    private fun send(action: suspend MediaController.() -> Unit) {
        if (requests.trySend(action).isSuccess) connect()
    }

    private fun MediaController.startPlayback() {
        if (mediaItemCount == 0) return
        if (playbackState == Player.STATE_ENDED) seekToDefaultPosition(0)
        if (playbackState == Player.STATE_IDLE) prepare()
        play()
    }

    fun wave(tracks: List<Track>, history: List<Listen>) = send {
        val recent = listOfNotNull(currentMediaItem?.mediaId)
        val items = withContext(Dispatchers.Default) {
            waveBatch(tracks, history, recent).map { it.asItem(wave = true) }
        }
        if (items.isEmpty()) return@send
        shuffleModeEnabled = false
        repeatMode = Player.REPEAT_MODE_ALL
        setMediaItems(items, 0, 0)
        prepare()
        play()
    }

    fun play(tracks: List<Track>, index: Int) = send {
        if (index !in tracks.indices) return@send
        val items = withContext(Dispatchers.Default) { tracks.map { it.asItem() } }
        if (currentMediaItem.isWave()) repeatMode = Player.REPEAT_MODE_OFF
        setMediaItems(items, index, 0)
        prepare()
        play()
    }

    fun toggle() = send {
        if (playWhenReady && playbackState != Player.STATE_ENDED && playerError == null) pause()
        else startPlayback()
    }

    fun next() = send {
        if (mediaItemCount == 0) return@send
        if (hasNextMediaItem()) seekToNextMediaItem() else seekToDefaultPosition(0)
        if (playerError != null) startPlayback()
    }

    fun previous() = send {
        if (mediaItemCount == 0) return@send
        if (hasPreviousMediaItem() && currentPosition < 3000) seekToPreviousMediaItem()
        else seekTo(0)
        if (playerError != null) startPlayback()
    }

    fun seek(ms: Long) = send {
        if (mediaItemCount > 0) seekTo(ms.coerceIn(0L, duration.takeIf { it > 0 } ?: Long.MAX_VALUE))
    }

    fun shuffle() = send { shuffleModeEnabled = !shuffleModeEnabled }

    fun repeat() = send {
        repeatMode = when (repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    fun jump(index: Int) = send {
        if (index !in 0 until mediaItemCount) return@send
        seekToDefaultPosition(index)
        startPlayback()
    }

    fun enqueue(track: Track) = send { addMediaItem(track.asItem()) }

    fun remove(index: Int) = send {
        if (index !in 0 until mediaItemCount) return@send
        if (mediaItemCount == 1) pause()
        removeMediaItem(index)
    }

    fun volume(value: Float) = send {
        sendCustomCommand(adjustAudio, Bundle().apply { putFloat("gain", value.coerceIn(0f, 1f)) })
    }

    fun sleep(minutes: Int) = send {
        sendCustomCommand(adjustAudio, Bundle().apply { putInt("minutes", minutes) })
    }

    fun equalize(index: Int, db: Int) = send {
        sendCustomCommand(adjustAudio, Bundle().apply { putInt("band", index); putInt("db", db) })
    }

    fun resetHistory() = send {
        sendCustomCommand(adjustAudio, Bundle().apply { putBoolean("reset", true) })
    }
}

/** One upsert key per actual play. Seeking and buffering never add wall-clock time. */
internal class ListeningClock {
    data class Sample(val uri: String, val at: Long, val ms: Long)

    private var uri: String? = null
    private var started = 0L
    private var lastTick: Long? = null
    private var total = 0L

    fun update(
        item: String?, playing: Boolean, transition: Boolean,
        elapsed: Long = SystemClock.elapsedRealtime(), now: Long = System.currentTimeMillis()
    ): Sample? {
        lastTick?.let { total += (elapsed - it).coerceAtLeast(0) }
        val finished = uri?.takeIf { total >= 1000 }?.let { Sample(it, started, total) }
        if (transition || uri != item) reset()
        if (playing && item != null && uri == null) {
            uri = item
            started = now
        }
        lastTick = elapsed.takeIf { playing && item != null }
        return finished
    }

    fun reset() {
        uri = null
        lastTick = null
        total = 0L
    }
}

// One writer across service lifetimes. No Android components are retained by the scope.
private val audioIO = Dispatchers.IO.limitedParallelism(1)
private val disk = CoroutineScope(SupervisorJob() + audioIO)

internal data class Checkpoint(
    val index: Int, val uri: String?, val position: Long,
    val shuffle: Boolean, val repeat: Int, val gain: Float
)

internal class PlaybackStore(private val app: Context) {
    private val queueFile get() = AtomicFile(File(app.noBackupFilesDir, "queue.json"))
    private val prefs get() = app.getSharedPreferences("transport", Context.MODE_PRIVATE)

    // A compact empty array is two bytes. Avoid parsing the queue twice on launch.
    fun hasQueue() = queueFile.baseFile.length() > 2L

    fun save(items: List<MediaItem>?, point: Checkpoint) {
        // Only rewrite the full queue when its contents change.
        if (items != null) {
            val file = queueFile
            val stream = file.startWrite()
            try {
                val rows = JSONArray()
                items.forEach { media ->
                    val t = media.asTrack()
                    rows.put(JSONObject().put("uri", t.uri).put("title", t.title)
                        .put("artist", t.artist).put("album", t.album).put("duration", t.duration)
                        .put("wave", media.isWave()).put("art", t.art).put("favorite", t.favorite))
                }
                stream.write(rows.toString().toByteArray())
                file.finishWrite(stream)
            } catch (e: Exception) {
                file.failWrite(stream)
                throw e
            }
        }
        prefs.edit().putString("uri", point.uri).putInt("index", point.index)
            .putLong("position", point.position).putFloat("gain", point.gain)
            .putBoolean("shuffle", point.shuffle).putInt("repeat", point.repeat).apply()
    }

    fun load(): Pair<List<MediaItem>, Checkpoint> {
        val p = prefs
        val rows = runCatching { JSONArray(queueFile.readFully().decodeToString()) }.getOrNull()
        val items = buildList {
            for (i in 0 until (rows?.length() ?: 0)) {
                val r = rows?.optJSONObject(i) ?: continue
                val uri = r.optString("uri")
                if (Uri.parse(uri).scheme != "content") continue
                add(Track(uri, r.optString("title"), r.optString("artist"), r.optString("album"),
                    r.optLong("duration"), r.optString("art").ifEmpty { null },
                    r.optBoolean("favorite")).asItem(r.optBoolean("wave")))
            }
        }
        val id = p.getString("uri", null)
        val index = p.getInt("index", 0).takeIf { items.getOrNull(it)?.mediaId == id }
            ?: items.indexOfFirst { it.mediaId == id }.coerceAtLeast(0)
        val position = if (id == items.getOrNull(index)?.mediaId) p.getLong("position", 0L) else 0L
        return items to Checkpoint(index, id, position.coerceAtLeast(0),
            p.getBoolean("shuffle", false), p.getInt("repeat", 0).coerceIn(0, 2),
            p.getFloat("gain", 1f).coerceIn(0f, 1f))
    }
}

/** All calls into a vendor's Equalizer implementation run in order on a worker thread. */
private class ToneControls(private val app: Context) {
    private val prefs get() = app.getSharedPreferences("equalizer", Context.MODE_PRIVATE)
    private var effect: Equalizer? = null
    private var bands = intArrayOf()
    private var gains = intArrayOf()

    fun attach(id: Int) {
        release()
        // Session zero would affect other apps.
        if (id <= 0) return
        val eq = Equalizer(0, id)
        effect = eq
        bands = IntArray(eq.numberOfBands.toInt()) { eq.getCenterFreq(it.toShort()) / 1000 }
        gains = IntArray(bands.size)
        for (i in bands.indices) applyGain(eq, i, prefs.getInt(bands[i].toString(), 0))
        eq.enabled = gains.any { it != 0 }
    }

    fun adjust(index: Int, db: Int) {
        val eq = effect ?: return
        if (index !in bands.indices) return
        applyGain(eq, index, db)
        eq.enabled = gains.any { it != 0 }
        prefs.edit().putInt(bands[index].toString(), gains[index]).apply()
    }

    private fun applyGain(eq: Equalizer, index: Int, db: Int) {
        val range = eq.bandLevelRange
        val level = (db.coerceIn(-12, 12) * 100).coerceIn(range[0].toInt(), range[1].toInt())
        eq.setBandLevel(index.toShort(), level.toShort())
        gains[index] = eq.getBandLevel(index.toShort()).toInt() / 100
    }

    fun values() = bands.copyOf() to gains.copyOf()

    fun release() {
        runCatching { effect?.release() }
        effect = null
        bands = intArrayOf()
        gains = intArrayOf()
    }
}

internal const val FADE_MS = 800L

internal fun fadeLevel(position: Long, duration: Long): Float {
    if (duration < 2 * FADE_MS) return 1f
    return (minOf(position, duration - position).toFloat() / FADE_MS).coerceIn(0f, 1f)
}

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService(), Player.Listener {
    private lateinit var player: ExoPlayer
    private lateinit var session: MediaSession
    private lateinit var store: PlaybackStore
    private lateinit var tone: ToneControls
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val clock = ListeningClock()
    private var restored = false
    private var applyingSnapshot = false
    private var stats = false
    private var audio = false
    private var fade = false
    private var gain = 1f
    private var sleepUntil = 0L
    private var gains = intArrayOf()
    private var bands = intArrayOf()
    private var sleepTask: Job? = null
    private var ramp: Job? = null
    private var checkpointTask: Job? = null
    private var gainSave: Job? = null

    override fun onCreate() {
        super.onCreate()
        val app = applicationContext
        store = PlaybackStore(app)
        tone = ToneControls(app)
        player = ExoPlayer.Builder(this)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setHandleAudioBecomingNoisy(true)
            .build()
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaSession.Builder(this, player)
            .setSessionActivity(open)
            .setCallback(controls)
            .build()
        sessionAlive = true
        player.addListener(this)
        scope.launch {
            val saved = withContext(audioIO) { runCatching { store.load() }.getOrNull() }
            // A tap on a track while reading storage takes priority over restoration.
            if (saved != null && !restored && player.mediaItemCount == 0) {
                val (items, point) = saved
                gain = point.gain
                player.volume = gain
                player.shuffleModeEnabled = point.shuffle
                player.repeatMode = point.repeat
                // Keep ExoPlayer idle until play is requested. This also keeps the service
                // out of the foreground while browsing a previously saved queue.
                applyingSnapshot = true
                if (items.isNotEmpty()) player.setMediaItems(items, point.index, point.position)
                applyingSnapshot = false
                publishControls()
            }
            restored = true
        }
        scope.launch {
            app.settings.collect { prefs ->
                if (prefs.stats != stats) {
                    stats = prefs.stats
                    resetClock()
                }
                if (audio != prefs.audio) {
                    audio = prefs.audio
                    if (!audio) sleep(0)
                    onAudioSessionIdChanged(player.audioSessionId)
                }
                if (fade != (audio && prefs.fade)) {
                    fade = audio && prefs.fade
                    updateRamp()
                }
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = session

    private val controls = object : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val result = MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            if (controller.uid == Process.myUid()) {
                result.setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                    .buildUpon().add(adjustAudio).build())
            } else {
                // Transport controls remain available to Bluetooth, System UI and the lock screen.
                result.setAvailablePlayerCommands(MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS
                    .buildUpon().remove(Player.COMMAND_SET_MEDIA_ITEM)
                    .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS).build())
            }
            return result.build()
        }

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand, args: Bundle
        ): ListenableFuture<SessionResult> {
            if (customCommand != adjustAudio || controller.uid != Process.myUid()) {
                return super.onCustomCommand(session, controller, customCommand, args)
            }
            when {
                args.containsKey("gain") -> {
                    gain = args.getFloat("gain").coerceIn(0f, 1f)
                    updateRamp()
                    publishControls()
                    gainSave?.cancel()
                    gainSave = scope.launch {
                        delay(300)
                        checkpoint()
                    }
                }
                args.getBoolean("reset") -> resetClock()
                audio && args.containsKey("minutes") -> sleep(args.getInt("minutes"))
                audio && args.containsKey("band") -> changeEqualizer {
                    adjust(args.getInt("band"), args.getInt("db"))
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    private fun publishControls() {
        session.sessionExtras = Bundle().apply {
            putFloat("gain", gain)
            putLong("sleep", sleepUntil)
            putIntArray("bands", bands)
            putIntArray("gains", gains)
        }
    }

    private fun sleep(minutes: Int) {
        sleepTask?.cancel()
        val ms = minutes.coerceIn(0, 24 * 60) * 60_000L
        sleepUntil = if (ms > 0) System.currentTimeMillis() + ms else 0L
        publishControls()
        if (ms > 0) sleepTask = scope.launch {
            delay(ms)
            sleepUntil = 0
            player.pause()
            publishControls()
        }
    }

    override fun onAudioSessionIdChanged(audioSessionId: Int) {
        val id = if (audio) audioSessionId else 0
        changeEqualizer { attach(id) }
    }

    private fun changeEqualizer(change: ToneControls.() -> Unit) {
        scope.launch {
            val values = withContext(audioIO) {
                runCatching { tone.change() }.onFailure { tone.release() }
                tone.values()
            }
            bands = values.first
            gains = values.second
            publishControls()
        }
    }

    /** Schedule just the two edges. Between them there are no gain updates. */
    private fun updateRamp() {
        ramp?.cancel()
        if (!fade || !player.isPlaying || player.duration < FADE_MS * 2) {
            player.volume = gain
            return
        }
        ramp = scope.launch {
            while (isActive && player.isPlaying) {
                val position = player.currentPosition
                val duration = player.duration
                player.volume = gain * fadeLevel(position, duration)
                if (duration < 2 * FADE_MS || position >= duration) break
                delay(if (position < FADE_MS) 32L else (duration - FADE_MS - position).coerceAtLeast(32))
            }
        }
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        if (applyingSnapshot || reason != Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) return
        restored = true
        checkpoint(List(player.mediaItemCount) { player.getMediaItemAt(it) })
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED,
                Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_PLAYBACK_STATE_CHANGED)) {
            extendWave()
            listen(events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION))
            updateRamp()
            checkpoint()
        } else if (events.containsAny(Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED)) {
            checkpoint()
        }
        if (events.contains(Player.EVENT_IS_PLAYING_CHANGED)) {
            checkpointTask?.cancel()
            if (player.isPlaying) checkpointTask = scope.launch {
                while (isActive) {
                    delay(15_000)
                    listen(false)
                    checkpoint()
                }
            }
        }
    }

    private var refill: Job? = null

    private fun extendWave() {
        val last = player.mediaItemCount - 1
        if (!player.isPlaying || last < 0 || player.currentMediaItemIndex != last ||
            !player.currentMediaItem.isWave() || player.repeatMode != Player.REPEAT_MODE_ALL ||
            player.shuffleModeEnabled || refill?.isActive == true) return
        val recent = (maxOf(0, last - 5)..last).map { player.getMediaItemAt(it).mediaId }
        val snapshot = player.currentTimeline
        val includeHistory = stats
        refill = scope.launch {
            val next = runCatching {
                withContext(Dispatchers.IO) {
                    val db = Library.get(applicationContext)
                    val tracks = db.tracks.first()
                    val heard = if (includeHistory) db.history.first() else emptyList()
                    waveBatch(tracks, heard, recent).map { it.asItem(wave = true) }
                }
            }.getOrNull() ?: return@launch
            if (next.size < 2 || snapshot != player.currentTimeline ||
                player.currentMediaItemIndex != last || player.repeatMode != Player.REPEAT_MODE_ALL ||
                player.shuffleModeEnabled || !player.currentMediaItem.isWave()) return@launch
            player.addMediaItems(next)
            if (last > 23) player.removeMediaItems(0, last - 23)
        }
    }

    private fun resetClock() {
        clock.reset()
        listen(false)
    }

    private fun listen(transition: Boolean) {
        if (!stats) return
        val play = clock.update(player.currentMediaItem?.mediaId, player.isPlaying, transition) ?: return
        val app = applicationContext
        disk.launch {
            runCatching { Library.get(app).record(play.uri, play.at, play.ms) }
        }
    }

    private fun checkpoint(queue: List<MediaItem>? = null) {
        if (!restored) return
        val target = store
        val point = Checkpoint(player.currentMediaItemIndex, player.currentMediaItem?.mediaId,
            if (player.playbackState == Player.STATE_ENDED) 0 else player.currentPosition,
            player.shuffleModeEnabled, player.repeatMode, gain)
        disk.launch { runCatching { target.save(queue, point) } }
    }

    override fun onDestroy() {
        sessionAlive = false
        listen(false)
        checkpoint()
        scope.cancel()
        val oldEffect = tone
        disk.launch { oldEffect.release() }
        player.removeListener(this)
        player.release()
        session.release()
        super.onDestroy()
    }
}
