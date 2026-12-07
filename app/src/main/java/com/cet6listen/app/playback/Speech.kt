package com.cet6listen.app.playback

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.cet6listen.app.data.ListeningSettings
import com.cet6listen.app.data.primaryMeaning
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

internal class SpeechException(message: String) : IOException(message)

internal data class Clip(val file: File, val phases: List<Phase>)
internal data class ClipRequest(val display: String, val meaning: String, val settings: ListeningSettings)

internal class SpeechRenderer(private val context: Context, private val requestedEngine: String? = null) {
    private val lock = Mutex()
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val directory = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "speech-").toFile()
    private val clips = LinkedHashMap<ClipRequest, Clip>(16, 0.75f, true)
    private val letters = LinkedHashMap<Triple<String, Float, String>, ShortArray>(64, 0.75f, true)
    @Volatile private var engine: TextToSpeech? = null
    private var defaultEngine: String? = null

    private val progress = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String) = Unit
        override fun onDone(utteranceId: String) {
            pending[utteranceId]?.complete(Unit)
        }
        @Deprecated("Android requires the legacy callback")
        override fun onError(utteranceId: String) = onError(utteranceId, TextToSpeech.ERROR)
        override fun onError(utteranceId: String, errorCode: Int) {
            pending[utteranceId]?.completeExceptionally(SpeechException("语音合成失败，请检查系统语音包（$errorCode）"))
        }
        override fun onStop(utteranceId: String, interrupted: Boolean) {
            pending[utteranceId]?.completeExceptionally(SpeechException("语音合成已停止"))
        }
    }

    suspend fun availability(): VoiceAvailability = lock.withLock {
        val tts = initialize() ?: return VoiceAvailability(false, false)
        VoiceAvailability(voice(tts, false) != null, voice(tts, true) != null, requestedEngine ?: defaultEngine)
    }

    suspend fun render(request: ClipRequest): Clip = lock.withLock {
        val tts = initialize() ?: throw SpeechException("未找到系统语音引擎，请在设置中安装英语和普通话语音")
        clips[request]?.takeIf { it.file.isFile }?.let { return it }
        val english = voice(tts, false) ?: throw SpeechException("缺少英语离线语音，请到设置安装")
        val mandarin = voice(tts, true) ?: throw SpeechException("缺少普通话离线语音，请到设置安装")
        val options = request.settings
        val word = synthesize(tts, request.display, english, options.englishRate)
        val spelling = spellingLetters(request.display).map { letter ->
            val key = Triple(english.name, options.englishRate, letter)
            letters[key] ?: synthesize(tts, spokenLetterName(letter), english, options.englishRate).also {
                letters[key] = it
                if (letters.size > 96) letters.remove(letters.keys.first())
            }
        }
        val reading = primaryMeaning(request.meaning)
        val meaning = if (reading.isBlank()) ShortArray(0)
        else synthesize(tts, reading, mandarin, options.chineseRate)
        val (samples, phases) = composeClip(word, spelling, meaning, options)
        val file = File(directory, UUID.randomUUID().toString() + ".wav")
        Wav.write(file, samples)
        Clip(file, phases).also { clip ->
            clips[request] = clip
            if (clips.size > 40) {
                val oldest = clips.keys.first()
                clips.remove(oldest)?.file?.delete()
            }
        }
    }

    private suspend fun initialize(): TextToSpeech? {
        engine?.let { current ->
            if (requestedEngine != null || current.defaultEngine == defaultEngine) return current
            engine = null
            current.shutdown()
            // Keep files that the player might still have queued.
            clips.clear()
            letters.clear()
        }
        val ready = CompletableDeferred<Int>()
        val instance = withContext(Dispatchers.Main) {
            val listener = TextToSpeech.OnInitListener { ready.complete(it) }
            if (requestedEngine == null) TextToSpeech(context, listener)
            else TextToSpeech(context, listener, requestedEngine)
        }
        try {
            val selectedEngine = instance.defaultEngine
            if (withTimeout(10_000) { ready.await() } != TextToSpeech.SUCCESS) return null
            instance.setOnUtteranceProgressListener(progress)
            defaultEngine = selectedEngine
            engine = instance
            return instance
        } catch (_: TimeoutCancellationException) {
            return null
        } finally {
            if (engine !== instance) instance.shutdown()
        }
    }

    private fun voice(tts: TextToSpeech, mandarin: Boolean): Voice? {
        val options = runCatching { tts.voices }.getOrNull().orEmpty()
        val eligible = options.filter { voice ->
            !voice.isNetworkConnectionRequired &&
                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in voice.features.orEmpty() &&
                if (mandarin) {
                    voice.locale.language == "cmn" ||
                        (voice.locale.language == "zh" &&
                            (voice.locale.country in setOf("CN", "SG", "") || voice.locale.script == "Hans"))
                } else voice.locale.language == "en"
        }
        return eligible.sortedWith(compareByDescending<Voice> {
            it.locale.country == if (mandarin) "CN" else "US"
        }.thenByDescending { it.quality }.thenBy { it.latency }.thenBy { it.name }).firstOrNull()
    }

    private suspend fun synthesize(tts: TextToSpeech, text: CharSequence, voice: Voice, rate: Float): ShortArray {
        if (tts.setVoice(voice) != TextToSpeech.SUCCESS || tts.setSpeechRate(rate) != TextToSpeech.SUCCESS) {
            throw SpeechException("无法使用所选语音，请在系统设置检查语音包")
        }
        val id = UUID.randomUUID().toString()
        val target = File(directory, "$id.tmp")
        val done = CompletableDeferred<Unit>()
        pending[id] = done
        try {
            if (tts.synthesizeToFile(text.take(TextToSpeech.getMaxSpeechInputLength()), null, target, id) != TextToSpeech.SUCCESS) {
                throw SpeechException("系统语音引擎无法合成音频")
            }
            try {
                withTimeout(15_000) { done.await() }
            } catch (_: TimeoutCancellationException) {
                throw SpeechException("语音合成超时，请检查离线语音包")
            }
            return withContext(Dispatchers.IO) { Wav.read(target) }
        } finally {
            if (!done.isCompleted) tts.stop()
            pending.remove(id)
            target.delete()
        }
    }

    fun close() {
        engine?.shutdown()
        pending.values.forEach { it.cancel() }
        directory.deleteRecursively()
    }
}

internal const val SAMPLE_RATE = 22_050

internal fun composeClip(
    word: ShortArray,
    letters: List<ShortArray>,
    meaning: ShortArray,
    settings: ListeningSettings,
): Pair<ShortArray, List<Phase>> {
    val stepSilence = SAMPLE_RATE * settings.stepGapMs / 1_000
    val letterSilence = SAMPLE_RATE * settings.letterGapMs / 1_000
    val meaningPart = meaning.size + if (meaning.isNotEmpty()) stepSilence else 0
    val spellingSize = letters.sumOf { it.size } + letterSilence * (letters.size - 1).coerceAtLeast(0)
    val roundSize = word.size + stepSilence + spellingSize + stepSilence + meaningPart
    val audio = ShortArray(roundSize * settings.repeats)
    val phases = ArrayList<Phase>(settings.repeats * 6)
    var position = 0
    fun mark(step: SpokenStep, round: Int, size: Int) {
        position += size
        if (size > 0) phases += Phase(step, round, position.toLong() * 1_000 / SAMPLE_RATE)
    }
    for (round in 1..settings.repeats) {
        word.copyInto(audio, position)
        mark(SpokenStep.WORD, round, word.size)
        mark(SpokenStep.PAUSE, round, stepSilence)
        for ((index, letter) in letters.withIndex()) {
            letter.copyInto(audio, position)
            position += letter.size
            if (index < letters.lastIndex) position += letterSilence
        }
        if (spellingSize > 0) phases += Phase(SpokenStep.SPELLING, round, position.toLong() * 1_000 / SAMPLE_RATE)
        mark(SpokenStep.PAUSE, round, stepSilence)
        if (meaning.isNotEmpty()) {
            meaning.copyInto(audio, position)
            mark(SpokenStep.MEANING, round, meaning.size)
            mark(SpokenStep.PAUSE, round, stepSilence)
        }
    }
    return audio to phases
}

internal object Wav {
    fun read(file: File): ShortArray {
        val bytes = file.readBytes()
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        requireWav(bytes.size >= 44 && bytes.copyOfRange(0, 4).decodeToString() == "RIFF")
        requireWav(bytes.copyOfRange(8, 12).decodeToString() == "WAVE")
        var format = 0
        var rate = 0
        var bits = 0
        var channels = 0
        var dataStart = 0
        var dataSize = 0
        var offset = 12
        while (offset <= bytes.size - 8) {
            val type = bytes.copyOfRange(offset, offset + 4).decodeToString()
            val size = buffer.getInt(offset + 4)
            val start = offset + 8
            requireWav(size >= 0 && size <= bytes.size - start)
            if (type == "fmt " && size >= 16) {
                format = buffer.getShort(start).toInt()
                if (format == 0xfffe.toShort().toInt() && size >= 40) format = buffer.getShort(start + 24).toInt()
                channels = buffer.getShort(start + 2).toInt()
                rate = buffer.getInt(start + 4)
                bits = buffer.getShort(start + 14).toInt()
            } else if (type == "data") {
                dataStart = start
                dataSize = size
            }
            offset = start + size + (size and 1)
        }
        requireWav(channels in 1..8 && rate in 8_000..192_000 &&
            ((format == 1 && bits in setOf(8, 16, 24, 32)) || (format == 3 && bits == 32)))
        val sampleBytes = bits / 8
        val frameBytes = channels * sampleBytes
        val frames = dataSize / frameBytes
        requireWav(frames > 0 && frames <= rate * 120)
        fun sample(frame: Int): Int {
            var sum = 0
            for (channel in 0 until channels) {
                val i = dataStart + frame * frameBytes + channel * sampleBytes
                sum += when {
                    format == 3 -> (buffer.getFloat(i).coerceIn(-1f, 1f) * 32767).toInt()
                    bits == 8 -> ((bytes[i].toInt() and 0xff) - 128) shl 8
                    bits == 16 -> buffer.getShort(i).toInt()
                    bits == 24 -> (bytes[i + 2].toInt() shl 8) or (bytes[i + 1].toInt() and 0xff)
                    else -> buffer.getInt(i) shr 16
                }
            }
            return sum / channels
        }
        val length = (frames.toDouble() * SAMPLE_RATE / rate).roundToInt()
        return ShortArray(length) { index ->
            val position = index.toDouble() * rate / SAMPLE_RATE
            val left = position.toInt().coerceAtMost(frames - 1)
            val right = (left + 1).coerceAtMost(frames - 1)
            (sample(left) + (sample(right) - sample(left)) * (position - left)).roundToInt().toShort()
        }
    }

    fun write(file: File, samples: ShortArray) {
        val buffer = ByteBuffer.allocate(44 + samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        fun label(value: String) { buffer.put(value.toByteArray(Charsets.US_ASCII)) }
        label("RIFF")
        buffer.putInt(36 + samples.size * 2)
        label("WAVE")
        label("fmt ")
        buffer.putInt(16).putShort(1).putShort(1).putInt(SAMPLE_RATE).putInt(SAMPLE_RATE * 2).putShort(2).putShort(16)
        label("data")
        buffer.putInt(samples.size * 2)
        for (sample in samples) buffer.putShort(sample)
        file.writeBytes(buffer.array())
    }

    private fun requireWav(condition: Boolean) {
        if (!condition) throw SpeechException("系统语音引擎返回了无法播放的音频")
    }
}
