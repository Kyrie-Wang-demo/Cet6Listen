package com.cet6listen.app

import com.cet6listen.app.data.Familiarity
import com.cet6listen.app.data.ListeningSettings
import com.cet6listen.app.data.Membership
import com.cet6listen.app.data.PlaybackBookmark
import com.cet6listen.app.data.SavedWord
import com.cet6listen.app.data.WordGroup
import com.cet6listen.app.data.WordbookSnapshot
import com.cet6listen.app.data.editDistance
import com.cet6listen.app.data.normalizeWord
import com.cet6listen.app.data.oneEditVariants
import com.cet6listen.app.data.orderedMeanings
import com.cet6listen.app.data.primaryMeaning
import com.cet6listen.app.data.validWord
import com.cet6listen.app.playback.SAMPLE_RATE
import com.cet6listen.app.playback.SpokenStep
import com.cet6listen.app.playback.Wav
import com.cet6listen.app.playback.composeClip
import com.cet6listen.app.playback.playbackQueue
import com.cet6listen.app.playback.resumeIndex
import com.cet6listen.app.playback.spellingLetters
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LookupAndPlaybackTest {
    @Test fun spellingAndNormalization() {
        assertEquals("don't", normalizeWord("  ＤＯＮ’Ｔ  "))
        assertTrue(validWord("well-being"))
        assertFalse(validWord("单词"))
        assertEquals(1, editDistance("recieve", "receive"))
        assertTrue("receive" in oneEditVariants("recieve"))
        assertTrue("adapt" in oneEditVariants("dapt"))
        assertTrue("children" in oneEditVariants("chilldren"))
    }

    @Test fun meaningsPutGeneralUsageFirstAndRemoveSpeechAnnotations() {
        val translation = "n. [电] 接点\nvt. （使）适应，改编；改写"
        assertTrue(orderedMeanings(translation).startsWith("vt."))
        assertEquals("适应", primaryMeaning(translation))
        assertEquals("邀请", primaryMeaning("v. 邀请；招待"))
        assertEquals("", primaryMeaning("n. [law] e.g."))
    }

    @Test fun threeRoundsContainRealSpellingGapsAndChineseAudio() {
        val second = ShortArray(SAMPLE_RATE) { 11 }
        val a = ShortArray(SAMPLE_RATE) { 22 }
        val b = ShortArray(SAMPLE_RATE) { 33 }
        val meaning = ShortArray(SAMPLE_RATE) { 44 }
        val (audio, phases) = composeClip(second, listOf(a, b), meaning,
            ListeningSettings(stepGapMs = 1_000, letterGapMs = 1_000))
        assertEquals(SAMPLE_RATE * 24, audio.size)
        assertEquals(listOf(SpokenStep.WORD, SpokenStep.SPELLING, SpokenStep.MEANING).let { it + it + it },
            phases.filter { it.step != SpokenStep.PAUSE }.map { it.step })
        assertEquals(listOf(1, 2, 3), phases.filter { it.step == SpokenStep.MEANING }.map { it.round })
        assertEquals(22, audio[SAMPLE_RATE * 2].toInt())
        assertEquals(0, audio[SAMPLE_RATE * 3].toInt())
        assertEquals(33, audio[SAMPLE_RATE * 4].toInt())
        assertEquals(44, audio[SAMPLE_RATE * 6].toInt())
        assertEquals(listOf("C", "O", "O", "P"), spellingLetters("co-op"))
    }

    @Test fun renderedWavSurvivesDecode() {
        val audio = shortArrayOf(0, 500, -1000, 32767, -32768)
        val temp = Files.createTempFile("cet6-audio", ".wav").toFile()
        try {
            Wav.write(temp, audio)
            assertArrayEquals(audio, Wav.read(temp))
        } finally { temp.delete() }
    }

    @Test fun scopeWeightShuffleAndRememberedOccurrenceWorkTogether() {
        val words = listOf(word("adapt", Familiarity.KNOWN), word("child", Familiarity.UNKNOWN),
            word("receive", Familiarity.UNSURE))
        val book = WordbookSnapshot(words, listOf(WordGroup(12, "复习")),
            listOf(Membership("adapt", 12), Membership("child", 12)))
        val options = PlaybackBookmark(seed = 343, group = "复习")
        assertEquals(listOf("adapt", "child", "child"), playbackQueue(book, options, true).map { it.word })
        assertEquals(listOf("child"), playbackQueue(book, options.copy(onlyUnfamiliar = true), false).map { it.word })
        assertTrue(playbackQueue(book, options.copy(group = "无"), false).isEmpty())
        val random = options.copy(group = "", random = true)
        val queue = playbackQueue(book, random, true)
        assertEquals(queue, playbackQueue(book, random, true))
        val last = queue.last()
        assertEquals(queue.lastIndex, resumeIndex(queue, random.copy(index = queue.lastIndex, word = last.word, offsetMs = 700)))
        assertEquals(setOf("child", "receive"), queue.groupingBy { it.word }.eachCount().filterValues { it == 2 }.keys)
    }

    private fun word(word: String, status: Familiarity) = SavedWord(word, word, "", "", "释义",
        cet6 = true, familiarity = status.name, addedAt = 0, lastLookedUpAt = 0)
}
