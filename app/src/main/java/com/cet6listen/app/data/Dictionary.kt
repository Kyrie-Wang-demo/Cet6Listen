package com.cet6listen.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import java.text.Normalizer
import java.util.Locale

@Entity(tableName = "entries", indices = [Index("reverseWord")])
data class DictionaryEntry(
    @PrimaryKey val word: String,
    val display: String,
    val phonetic: String,
    val translation: String,
    val pos: String,
    val cet6: Boolean,
    val frequency: Int,
    val reverseWord: String,
    val lemma: String,
)

@Entity(tableName = "forms", primaryKeys = ["form", "lemma"])
data class Inflection(val form: String, val lemma: String, val rank: Int)

@Dao
interface DictionaryDao {
    @Query("SELECT * FROM entries WHERE word = :word")
    suspend fun entry(word: String): DictionaryEntry?

    @Query("""
        SELECT e.* FROM forms f JOIN entries e ON e.word = f.lemma
        WHERE f.form = :word ORDER BY f.rank, e.frequency, e.word LIMIT 12
    """)
    suspend fun roots(word: String): List<DictionaryEntry>

    @Query("SELECT * FROM entries WHERE word IN (:words)")
    suspend fun candidates(words: List<String>): List<DictionaryEntry>

    @Query("SELECT * FROM entries WHERE word >= :lower AND word < :upper LIMIT :limit")
    suspend fun prefix(lower: String, upper: String, limit: Int): List<DictionaryEntry>

    @Query("SELECT * FROM entries WHERE reverseWord >= :lower AND reverseWord < :upper LIMIT :limit")
    suspend fun suffix(lower: String, upper: String, limit: Int): List<DictionaryEntry>
}

@Database(entities = [DictionaryEntry::class, Inflection::class], version = 1)
abstract class DictionaryDatabase : RoomDatabase() {
    abstract fun dictionary(): DictionaryDao

    companion object {
        fun open(context: Context) = Room.databaseBuilder(
            context, DictionaryDatabase::class.java, "ecdict-v1.db"
        ).createFromAsset("dictionary/ecdict.db").build()
    }
}

data class DictionaryResult(
    val matches: List<DictionaryEntry> = emptyList(),
    val suggestions: List<DictionaryEntry> = emptyList(),
)

private val whitespace = Regex("\\s+")
private val wordInput = Regex("[a-z][a-z0-9 '.-]{0,79}")

fun normalizeWord(input: String): String = Normalizer.normalize(input, Normalizer.Form.NFKC)
    .replace('\u2019', '\'').replace('\u02bc', '\'')
    .replace('\u2010', '-').replace('\u2011', '-').replace('\u2013', '-')
    .lowercase(Locale.ROOT).trim().replace(whitespace, " ")

fun validWord(word: String) = wordInput.matches(word) && word.last().isLetterOrDigit()

class DictionaryRepository(private val dao: DictionaryDao) {
    suspend fun lookup(word: String): DictionaryResult {
        val matches = lookupForImport(word)
        return if (matches.isEmpty()) DictionaryResult(suggestions = suggest(word))
        else DictionaryResult(matches = matches)
    }

    suspend fun lookupForImport(word: String): List<DictionaryEntry> {
        val exact = dao.entry(word)
        val roots = dao.roots(word).filter { validWord(it.word) }
        return when {
            exact == null || exact.lemma.isNotEmpty() -> roots.ifEmpty { listOfNotNull(exact) }
            else -> (listOf(exact) + roots).distinctBy { it.word }
        }
    }

    private suspend fun suggest(word: String): List<DictionaryEntry> {
        val candidates = LinkedHashMap<String, DictionaryEntry>()
        if (word.length <= 32) {
            for (chunk in oneEditVariants(word).chunked(250)) {
                dao.candidates(chunk).forEach { candidates[it.word] = it }
            }
        }
        val ends = minOf(4, maxOf(2, word.length / 2))
        val prefix = word.take(ends)
        val suffix = word.takeLast(ends).reversed()
        dao.prefix(prefix, prefix + '\uffff', 450).forEach { candidates[it.word] = it }
        dao.suffix(suffix, suffix + '\uffff', 450).forEach { candidates[it.word] = it }
        val allowedDistance = if (word.length < 5) 1 else 2
        val closest = candidates.values
            .asSequence()
            .filter { validWord(it.word) && kotlin.math.abs(it.word.length - word.length) <= allowedDistance }
            .map { it to editDistance(word, it.word) }
            .filter { it.second <= allowedDistance }
            .sortedWith(compareBy({ it.second }, { it.first.frequency }, { it.first.word }))
            .map { it.first }
            .take(8)
            .toList()
        return closest.ifEmpty {
            if (word.length >= 2) dao.prefix(word, word + '\uffff', 16).filter { validWord(it.word) }.take(8)
            else emptyList()
        }
    }
}

private const val LETTERS = "abcdefghijklmnopqrstuvwxyz"

internal fun oneEditVariants(word: String): Set<String> = buildSet {
    for (index in word.indices) {
        add(word.removeRange(index, index + 1))
        if (index + 1 < word.length) {
            add(word.substring(0, index) + word[index + 1] + word[index] + word.substring(index + 2))
        }
        for (letter in LETTERS) add(word.replaceRange(index, index + 1, letter.toString()))
    }
    for (index in 0..word.length) {
        for (letter in LETTERS) add(word.substring(0, index) + letter + word.substring(index))
    }
    remove(word)
    remove("")
}

internal fun editDistance(first: String, second: String): Int {
    val distance = Array(first.length + 1) { IntArray(second.length + 1) }
    for (i in 0..first.length) distance[i][0] = i
    for (j in 0..second.length) distance[0][j] = j
    for (i in 1..first.length) {
        for (j in 1..second.length) {
            val cost = if (first[i - 1] == second[j - 1]) 0 else 1
            distance[i][j] = minOf(
                distance[i - 1][j] + 1,
                distance[i][j - 1] + 1,
                distance[i - 1][j - 1] + cost,
            )
            if (i > 1 && j > 1 && first[i - 1] == second[j - 2] && first[i - 2] == second[j - 1]) {
                distance[i][j] = minOf(distance[i][j], distance[i - 2][j - 2] + 1)
            }
        }
    }
    return distance[first.length][second.length]
}

private val posNames = linkedMapOf(
    "n" to "名词", "v" to "动词", "vt" to "及物动词", "vi" to "不及物动词",
    "a" to "形容词", "adj" to "形容词", "ad" to "副词", "adv" to "副词",
    "prep" to "介词", "pron" to "代词", "conj" to "连词", "int" to "感叹词",
    "num" to "数词", "art" to "冠词", "det" to "限定词", "aux" to "助动词",
)
private val posPrefix = Regex(
    "(?im)^\\s*(?:\\[\\s*)?(" + posNames.keys.sortedByDescending { it.length }.joinToString("|") + ")\\."
)
private val speechAnnotations = Regex("\\[[^\\]]*]|【[^】]*】|\\([^)]*\\)|（[^）]*）|〈[^〉]*〉|<[^>]*>")
private val speechSeparator = Regex("[；;，,、。\\n]")


fun DictionaryEntry.partsOfSpeech(): String {
    val matches = pos.split('/').map { it.substringBefore(':').trim().lowercase(Locale.ROOT) } +
        posPrefix.findAll(translation).map { it.groupValues[1].lowercase(Locale.ROOT) }.toList()
    return matches.mapNotNull(posNames::get).distinct().joinToString("、")
}

private val specialistLabel = Regex("^(?:\\s*[A-Za-z]+\\.\\s*)?\\s*(?:\\[[^]]*]|【[^】]*】)")

fun orderedMeanings(translation: String): String = translation.lineSequence().filter(String::isNotBlank)
    .sortedBy { specialistLabel.containsMatchIn(it) }
    .joinToString("\n")

fun primaryMeaning(translation: String): String = orderedMeanings(translation).lineSequence()
    .flatMap { line ->
        val withoutLabels = speechAnnotations.replace(line, "")
        speechSeparator.split(withoutLabels).asSequence()
    }
    .map { posPrefix.replace(it, "").trim(' ', '：', ':', '-', '．', '.') }
    .firstOrNull { phrase ->
        phrase.codePoints().anyMatch { Character.UnicodeScript.of(it) == Character.UnicodeScript.HAN }
    }
    .orEmpty()
    .replace(Regex("[A-Za-z]+\\.?"), "")
    .trim()
