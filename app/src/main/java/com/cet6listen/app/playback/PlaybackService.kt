package com.cet6listen.app.playback

import android.app.PendingIntent
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.cet6listen.app.Cet6Application
import com.cet6listen.app.MainActivity
import com.cet6listen.app.data.ListeningSettings
import com.cet6listen.app.data.PlaybackBookmark
import com.cet6listen.app.data.SavedWord
import com.cet6listen.app.data.primaryMeaning
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

internal const val START_PLAYBACK = "cet6.start"
internal const val PAUSE_PLAYBACK = "cet6.pause"
internal const val CHECK_VOICES = "cet6.checkVoices"
internal const val PREVIEW_VOICES = "cet6.preview"
internal const val REFRESH_CALL_MONITOR = "cet6.callPermission"
internal const val STOP_PLAYBACK = "cet6.stop"
internal const val SET_TIMER = "cet6.timer"
private const val TIMER_KEY = "minutes"

internal fun selectionBundle(selection: PlaybackBookmark) = Bundle().apply {
    putString("group", selection.group)
    putBoolean("unfamiliar", selection.onlyUnfamiliar)
    putBoolean("random", selection.random)
}

internal fun timerBundle(minutes: Int) = Bundle().apply { putInt(TIMER_KEY, minutes) }

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private val app get() = application as Cet6Application
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val entries = ConcurrentHashMap<String, QueuedWord>()
    private val phases = ConcurrentHashMap<String, List<Phase>>()
    private lateinit var audioManager: AudioManager
    private lateinit var speech: SpeechRenderer
    private lateinit var player: ExoPlayer
    private lateinit var calls: CallMonitor
    private var session: MediaSession? = null
    private var request: Job? = null
    private var selection: PlaybackBookmark? = null
    private var activeSettings = ListeningSettings()
    private var queueEngine: String? = null
    private var checkingVoices = false
    private var voices: VoiceAvailability? = null
    private var preparingRequest = false
    private var preview = false
    private var message: String? = null
    private var timerDeadline: Long? = null
    private var lastSavedAt = Long.MIN_VALUE
    private var queuedWords = emptyList<SavedWord>()

    private val audioDevices = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            val removedBluetooth = removedDevices.any { it.isSink && isBluetooth(it.type) }
            val stillConnected = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { isBluetooth(it.type) }
            if (removedBluetooth && !stillConnected && player.playWhenReady) pauseFor("蓝牙音频已断开")
        }
    }

    override fun onCreate() {
        super.onCreate()
        speech = app.speechRendererFactory()
        val data = ResolvingDataSource.Factory(FileDataSource.Factory(), object : ResolvingDataSource.Resolver {
            override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
                val key = dataSpec.uri.lastPathSegment ?: throw IOException("播放项目缺失")
                val entry = entries[key] ?: throw IOException("播放项目已更换")
                val clip = try {
                    runBlocking { speech.render(entry.clip) }
                } catch (error: InterruptedException) {
                    throw IOException("语音合成已取消", error)
                } catch (error: CancellationException) {
                    throw IOException("语音合成已取消", error)
                }
                if (entries.containsKey(key)) phases[key] = clip.phases
                return dataSpec.withUri(Uri.fromFile(clip.file))
            }
        })
        val audio = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build()
        player = ExoPlayer.Builder(this).setMediaSourceFactory(DefaultMediaSourceFactory(data))
            .setAudioAttributes(audio, true).setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL).setMaxSeekToPreviousPositionMs(600_000)
            .build().apply {
                repeatMode = Player.REPEAT_MODE_ALL
                addListener(playbackListener)
            }
        audioManager = getSystemService(AudioManager::class.java)
        audioManager.registerAudioDeviceCallback(audioDevices, null)
        calls = CallMonitor(this) { if (player.playWhenReady) pauseFor("来电或通话，已暂停") }
        calls.refresh()
        val openApp = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .putExtra("openPlayback", true), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaSession.Builder(this, player).setSessionActivity(openApp).setCallback(callback).build()
        scope.launch {
            while (isActive) {
                if (timeRemaining()?.let { it <= 0 } == true) {
                    timerDeadline = null
                    pauseFor("定时播放已结束")
                }
                if (player.isPlaying) persist()
                publish()
                delay(250)
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    private val callback = object : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val builder = MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            val playerCommands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                .remove(Player.COMMAND_SET_MEDIA_ITEM)
                .remove(Player.COMMAND_SET_REPEAT_MODE)
                .remove(Player.COMMAND_SET_SHUFFLE_MODE)
                .remove(Player.COMMAND_SET_SPEED_AND_PITCH)
                .build()
            builder.setAvailablePlayerCommands(playerCommands)
            if (controller.uid == applicationInfo.uid && controller.packageName == packageName) {
                val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                for (action in listOf(START_PLAYBACK, PAUSE_PLAYBACK, CHECK_VOICES, PREVIEW_VOICES, REFRESH_CALL_MONITOR, STOP_PLAYBACK, SET_TIMER)) {
                    commands.add(SessionCommand(action, Bundle.EMPTY))
                }
                builder.setAvailableSessionCommands(commands.build())
            }
            return builder.build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                START_PLAYBACK -> begin(PlaybackBookmark(
                    group = args.getString("group").orEmpty(), onlyUnfamiliar = args.getBoolean("unfamiliar"),
                    random = args.getBoolean("random"),
                ))
                PAUSE_PLAYBACK -> {
                    request?.cancel()
                    preparingRequest = false
                    player.pause()
                    persist(force = true)
                    publish()
                }
                CHECK_VOICES -> checkVoices()
                PREVIEW_VOICES -> begin(PlaybackBookmark(), sample = true)
                REFRESH_CALL_MONITOR -> calls.refresh()
                STOP_PLAYBACK -> stopQueue()
                SET_TIMER -> {
                    val minutes = args.getInt(TIMER_KEY).coerceIn(0, 180)
                    timerDeadline = if (queuedWords.isEmpty() || preview) null else deadline(minutes)
                    publish()
                }
                else -> return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val result = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            scope.launch {
                try {
                    check(!calls.inCall) { "通话期间无法恢复播放" }
                    val bookmark = app.preferences.bookmark.first()
                    require(bookmark.word.isNotEmpty()) { "没有可继续的播放记录" }
                    val settings = app.preferences.settings.first()
                    val words = playbackQueue(app.wordbook.snapshot(), bookmark, settings.boost)
                    check(words.isNotEmpty()) { "单词本已无可播放的单词" }
                    val index = resumeIndex(words, bookmark)
                    val items = buildItems(words, settings, bookmark, false)
                    result.set(MediaSession.MediaItemsWithStartPosition(items, index,
                        if (words[index].word == bookmark.word &&
                            bookmark.audioProfile == settings.audioProfile) bookmark.offsetMs else 0))
                } catch (error: Exception) {
                    result.setException(error)
                    if (error is CancellationException) throw error
                }
            }
            return result
        }
    }

    private val playbackListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_PLAY_WHEN_READY_CHANGED,
                    Player.EVENT_POSITION_DISCONTINUITY)) persist(force = true)
            publish()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) {
                message = "耳机或音箱已断开"
            }
            if (playWhenReady && calls.inCall) pauseFor("通话中，已暂停")
        }

        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
            if (playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS &&
                player.playWhenReady) pauseFor("音频被其他应用打断")
        }

        override fun onPlayerError(error: PlaybackException) {
            val cause = generateSequence<Throwable>(error) { it.cause }.filterIsInstance<SpeechException>().firstOrNull()
            pauseFor(cause?.message ?: "播放失败，请重试或检查系统语音")
        }
    }

    private fun begin(target: PlaybackBookmark, sample: Boolean = false) {
        request?.cancel()
        if (calls.inCall) {
            pauseFor("通话中，请稍后播放")
            return
        }
        if (player.playWhenReady) {
            persist(force = true)
            player.pause()
        }
        preparingRequest = true
        message = null
        publish()
        request = scope.launch {
            try {
                val settings = app.preferences.settings.first()
                val previous = app.preferences.bookmark.first()
                val matchesBookmark = target.sameSelection(previous)
                val candidate = target.copy(seed = if (matchesBookmark && previous.seed != 0L) previous.seed else Random.nextLong())
                val words = if (sample) listOf(sampleWord()) else playbackQueue(app.wordbook.snapshot(), candidate, settings.boost)
                if (words.isEmpty()) {
                    message = "当前范围没有可播放的单词"
                    return@launch
                }
                voices = speech.availability()
                if (voices?.ready != true) {
                    message = "缺少" + voices?.missingLabel.orEmpty() + "离线语音，请在设置中安装"
                    return@launch
                }
                if (!sample && !preview && candidate.sameSelection(selection) && queuedWords == words &&
                    queueEngine == voices?.enginePackage && settings.audioMatches(activeSettings) &&
                    player.playerError == null && player.mediaItemCount > 0) {
                    if (timeRemaining() == null) timerDeadline = deadline(settings.timerMinutes)
                    player.play()
                    return@launch
                }
                val index = if (!sample && matchesBookmark) resumeIndex(words, previous) else 0
                val offset = if (!sample && matchesBookmark && words[index].word == previous.word &&
                    previous.audioProfile == settings.audioProfile) previous.offsetMs else 0
                val items = buildItems(words, if (sample) settings.copy(repeats = 1) else settings, candidate, sample)
                player.setMediaItems(items, index, offset)
                player.prepare()
                player.play()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                message = "无法打开播放列表，请重试"
            } finally {
                preparingRequest = false
                publish()
            }
        }
    }

    private fun buildItems(
        words: List<SavedWord>,
        settings: ListeningSettings,
        bookmark: PlaybackBookmark,
        sample: Boolean,
    ): List<MediaItem> {
        player.stop()
        player.clearMediaItems()
        entries.clear()
        phases.clear()
        selection = bookmark
        activeSettings = settings
        queueEngine = voices?.enginePackage
        queuedWords = words
        preview = sample
        timerDeadline = if (sample) null else deadline(settings.timerMinutes)
        player.repeatMode = if (sample) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ALL
        val generation = SystemClock.elapsedRealtimeNanos()
        return words.mapIndexed { index, word ->
            val id = "$generation-$index"
            entries[id] = QueuedWord(word, ClipRequest(word.display, word.meaning, settings))
            MediaItem.Builder().setMediaId(id).setUri("cet6audio://local/$id").setMimeType(MimeTypes.AUDIO_WAV)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(word.display)
                    .setArtist(primaryMeaning(word.meaning).ifBlank { "六级听记" }).build()).build()
        }
    }

    private fun checkVoices() {
        if (checkingVoices) return
        checkingVoices = true
        scope.launch {
            try {
                voices = speech.availability()
            } finally {
                checkingVoices = false
                publish()
            }
        }
    }

    private fun stopQueue() {
        request?.cancel()
        persist(force = true)
        player.pause()
        player.stop()
        player.clearMediaItems()
        entries.clear()
        phases.clear()
        selection = null
        queuedWords = emptyList()
        preparingRequest = false
        preview = false
        message = null
        timerDeadline = null
        publish()
    }

    private fun pauseFor(reason: String) {
        message = reason
        player.pause()
        persist(force = true)
        publish()
    }

    private fun persist(force: Boolean = false) {
        if (preview || !::player.isInitialized) return
        val current = player.currentMediaItem?.mediaId?.let(entries::get) ?: return
        val now = SystemClock.elapsedRealtime()
        if (!force && lastSavedAt != Long.MIN_VALUE && now - lastSavedAt < 2_000) return
        val bookmark = selection ?: return
        lastSavedAt = now
        val snapshot = bookmark.copy(word = current.word.word, index = player.currentMediaItemIndex,
            offsetMs = player.currentPosition.coerceAtLeast(0), audioProfile = activeSettings.audioProfile)
        app.backgroundScope.launch {
            try {
                app.preferences.save(snapshot)
            } catch (_: IOException) {
                // A later playback update can retry the checkpoint.
            }
        }
    }

    private fun publish() {
        val id = player.currentMediaItem?.mediaId
        val current = id?.let(entries::get)
        val position = player.currentPosition.coerceAtLeast(0)
        app.playback.value = PlaybackStatus(
            currentWord = current?.word?.word.orEmpty(), display = current?.word?.display.orEmpty(),
            meaning = current?.word?.meaning.orEmpty(), positionMs = position,
            phase = id?.let(phases::get)?.firstOrNull { it.endsMs > position },
            repeats = activeSettings.repeats, index = player.currentMediaItemIndex.coerceAtLeast(0),
            total = queuedWords.size, playing = player.isPlaying,
            preparing = preparingRequest || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING),
            timerRemainingMs = timeRemaining()?.coerceAtLeast(0), message = message, voices = voices,
            preview = preview, selection = selection,
        )
    }

    private fun deadline(minutes: Int): Long? =
        if (minutes > 0) SystemClock.elapsedRealtime() + minutes * 60_000L else null

    private fun timeRemaining(): Long? = timerDeadline?.minus(SystemClock.elapsedRealtime())

    override fun onDestroy() {
        persist(force = true)
        scope.cancel()
        audioManager.unregisterAudioDeviceCallback(audioDevices)
        calls.close()
        session?.release()
        player.release()
        speech.close()
        app.playback.value = PlaybackStatus(voices = voices)
        super.onDestroy()
    }

    private data class QueuedWord(val word: SavedWord, val clip: ClipRequest)

    private fun PlaybackBookmark.sameSelection(other: PlaybackBookmark?) =
        other != null && group == other.group && onlyUnfamiliar == other.onlyUnfamiliar && random == other.random

    private fun ListeningSettings.audioMatches(other: ListeningSettings) =
        audioProfile == other.audioProfile

    private fun sampleWord() = SavedWord("example", "example", "", "名词", "例子", cet6 = false,
        addedAt = 0L, lastLookedUpAt = 0L)

    private fun isBluetooth(type: Int): Boolean =
        type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            (Build.VERSION.SDK_INT >= 28 && type == AudioDeviceInfo.TYPE_HEARING_AID) ||
            (Build.VERSION.SDK_INT >= 31 &&
                (type == AudioDeviceInfo.TYPE_BLE_HEADSET || type == AudioDeviceInfo.TYPE_BLE_SPEAKER)) ||
            (Build.VERSION.SDK_INT >= 33 && type == AudioDeviceInfo.TYPE_BLE_BROADCAST)
}
