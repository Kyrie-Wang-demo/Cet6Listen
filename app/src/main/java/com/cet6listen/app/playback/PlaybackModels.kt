package com.cet6listen.app.playback

import com.cet6listen.app.data.Familiarity
import com.cet6listen.app.data.PlaybackBookmark
import com.cet6listen.app.data.SavedWord
import com.cet6listen.app.data.WordbookSnapshot
import kotlin.random.Random

enum class SpokenStep(val label: String) {
    WORD("读英文"), SPELLING("拼写"), MEANING("读中文"), PAUSE("停顿");
}

data class Phase(val step: SpokenStep, val round: Int, val endsMs: Long)

data class VoiceAvailability(val english: Boolean, val chinese: Boolean, internal val enginePackage: String? = null) {
    val ready get() = english && chinese
    val missingLabel get() = when {
        !english && !chinese -> "英语和普通话"
        !english -> "英语"
        !chinese -> "普通话"
        else -> ""
    }
}

data class PlaybackStatus(
    val currentWord: String = "",
    val display: String = "",
    val meaning: String = "",
    val positionMs: Long = 0,
    val phase: Phase? = null,
    val repeats: Int = 3,
    val index: Int = 0,
    val total: Int = 0,
    val playing: Boolean = false,
    val preparing: Boolean = false,
    val timerRemainingMs: Long? = null,
    val message: String? = null,
    val voices: VoiceAvailability? = null,
    val preview: Boolean = false,
    val selection: PlaybackBookmark? = null,
)

internal fun playbackQueue(
    snapshot: WordbookSnapshot,
    selection: PlaybackBookmark,
    boost: Boolean,
): List<SavedWord> {
    val groupId = snapshot.groups.firstOrNull { it.name == selection.group }?.id
    if (selection.group.isNotEmpty() && groupId == null) return emptyList()
    val groupWords = snapshot.memberships.asSequence()
        .filter { it.groupId == groupId }.map { it.word }.toHashSet()
    val initial = snapshot.words.filter {
        (groupId == null || it.word in groupWords) &&
            (!selection.onlyUnfamiliar || Familiarity.from(it.familiarity) != Familiarity.KNOWN)
    }
    val random = Random(selection.seed)
    val firstPass = if (selection.random) initial.shuffled(random) else initial
    if (!boost) return firstPass
    val bonus = firstPass.filter { Familiarity.from(it.familiarity) != Familiarity.KNOWN }
    return firstPass + if (selection.random) bonus.shuffled(random) else bonus
}

internal fun resumeIndex(queue: List<SavedWord>, bookmark: PlaybackBookmark): Int {
    if (queue.getOrNull(bookmark.index)?.word == bookmark.word) return bookmark.index
    return queue.indexOfFirst { it.word == bookmark.word }.coerceAtLeast(0)
}

internal fun spellingLetters(word: String) = word.filter { it in 'a'..'z' || it in 'A'..'Z' }
    .map { it.uppercaseChar().toString() }

// End punctuation keeps A and F as standalone letters. The other names are plain text for engines
// that ignore Android speech spans.
private val englishLetterNames = listOf(
    "A.", "bee", "see", "dee", "ee", "F.", "gee", "aitch", "eye", "jay", "kay", "ell", "em",
    "en", "oh", "pee", "cue", "are", "ess", "tee", "you", "vee", "double you", "ex", "why", "zee",
)

internal fun spokenLetterName(letter: String): String = englishLetterNames[letter.single() - 'A']
