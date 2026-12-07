package com.cet6listen.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.cet6listen.app.data.ListeningSettings
import com.cet6listen.app.playback.ClipRequest
import com.cet6listen.app.playback.SAMPLE_RATE
import com.cet6listen.app.playback.SpeechRenderer
import com.cet6listen.app.playback.SpokenStep
import com.cet6listen.app.playback.Wav
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SpeechIntegrationTest {
    @Test fun systemSynthesisCombinesDifferentOfflineVoicesAndActualSilence() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val speech = SpeechRenderer(instrumentation.targetContext, instrumentation.context.packageName)
        try {
            val options = ListeningSettings(repeats = 3, letterGapMs = 100, stepGapMs = 100)
            assertTrue(speech.availability().ready)
            val clip = speech.render(ClipRequest("ax", "n. 斧头；斧子", options))
            val audio = Wav.read(clip.file)
            val phases = clip.phases
            fun peak(start: Int, end: Int) = audio.asSequence().drop(start + 30)
                .take((end - start - 60).coerceAtLeast(0)).maxOfOrNull { abs(it.toInt()) } ?: 0
            val peaks = phases.mapIndexed { index, phase ->
                val start = ((phases.getOrNull(index - 1)?.endsMs ?: 0) * SAMPLE_RATE / 1_000).toInt()
                val end = (phase.endsMs * SAMPLE_RATE / 1_000).toInt()
                if (phase.step == SpokenStep.SPELLING) {
                    val middle = (start + end) / 2
                    assertTrue(peak(start, middle) in 2_400..2_500)
                    assertTrue(peak(middle, end) in 3_900..4_000)
                }
                peak(start, end)
            }
            assertEquals(3, phases.count { it.step == SpokenStep.WORD })
            assertEquals(3, phases.count { it.step == SpokenStep.SPELLING })
            assertEquals(3, phases.count { it.step == SpokenStep.MEANING })
            for ((index, phase) in phases.withIndex()) {
                when (phase.step) {
                    SpokenStep.PAUSE -> assertEquals(0, peaks[index])
                    SpokenStep.MEANING -> assertTrue(peaks[index] in 7_900..8_000)
                    SpokenStep.WORD -> assertTrue(peaks[index] in 3_400..3_500)
                    SpokenStep.SPELLING -> Unit
                }
            }
        } finally {
            speech.close()
        }
    }
}
