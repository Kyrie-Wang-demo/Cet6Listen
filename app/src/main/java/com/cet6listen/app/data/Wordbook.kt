package com.cet6listen.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

enum class Familiarity(val label: String) {
    KNOWN("认识"), UNSURE("模糊"), UNKNOWN("不认识");

    companion object {
        fun from(value: String) = entries.firstOrNull { it.name == value } ?: UNKNOWN
    }
}

@Entity(tableName = "saved_words")
data class SavedWord(
    @PrimaryKey val word: String,
    val display: String,
    val phonetic: String,
    val partsOfSpeech: String,
    val translation: String,
    val customMeaning: String = "",
    val cet6: Boolean,
    val familiarity: String = Familiarity.UNKNOWN.name,
    val addedAt: Long,
    val lastLookedUpAt: Long,
) {
    val meaning: String get() = customMeaning.ifBlank { translation }

    companion object {
        fun from(entry: DictionaryEntry, now: Long = System.currentTimeMillis()) = SavedWord(
            entry.word, entry.display, entry.phonetic, entry.partsOfSpeech(), entry.translation,
            cet6 = entry.cet6, addedAt = now, lastLookedUpAt = now,
        )
    }
}

@Entity(tableName = "word_groups", indices = [Index("name", unique = true)])
data class WordGroup(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String)

@Entity(
    tableName = "memberships",
    primaryKeys = ["word", "groupId"],
    foreignKeys = [
        ForeignKey(entity = SavedWord::class, parentColumns = ["word"], childColumns = ["word"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = WordGroup::class, parentColumns = ["id"], childColumns = ["groupId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("groupId")],
)
data class Membership(val word: String, val groupId: Long)

data class WordbookSnapshot(
    val words: List<SavedWord> = emptyList(),
    val groups: List<WordGroup> = emptyList(),
    val memberships: List<Membership> = emptyList(),
)

@Dao
abstract class WordbookDao {
    @Query("SELECT * FROM saved_words ORDER BY addedAt DESC, word")
    abstract fun observeWords(): Flow<List<SavedWord>>

    @Query("SELECT * FROM word_groups ORDER BY name")
    abstract fun observeGroups(): Flow<List<WordGroup>>

    @Query("SELECT * FROM memberships")
    abstract fun observeMemberships(): Flow<List<Membership>>

    @Query("SELECT * FROM saved_words ORDER BY addedAt, word")
    abstract suspend fun words(): List<SavedWord>

    @Query("SELECT * FROM word_groups ORDER BY name")
    abstract suspend fun groups(): List<WordGroup>

    @Query("SELECT * FROM memberships")
    abstract suspend fun memberships(): List<Membership>

    @Query("SELECT * FROM saved_words WHERE word = :word")
    abstract suspend fun word(word: String): SavedWord?

    @Query("SELECT * FROM word_groups WHERE name = :name")
    abstract suspend fun groupByName(name: String): WordGroup?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertWord(word: SavedWord): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertGroup(group: WordGroup): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertMembership(membership: Membership)

    @Query("UPDATE saved_words SET lastLookedUpAt = :time WHERE word = :word")
    abstract suspend fun touch(word: String, time: Long)

    @Query("UPDATE saved_words SET customMeaning = :meaning, familiarity = :familiarity WHERE word = :word")
    abstract suspend fun edit(word: String, meaning: String, familiarity: String)

    @Query("DELETE FROM memberships WHERE word = :word")
    abstract suspend fun clearMemberships(word: String)

    @Query("DELETE FROM saved_words WHERE word = :word")
    abstract suspend fun deleteWord(word: String)

    @Query("UPDATE OR IGNORE word_groups SET name = :name WHERE id = :id")
    abstract suspend fun renameGroup(id: Long, name: String): Int

    @Query("DELETE FROM word_groups WHERE id = :id")
    abstract suspend fun deleteGroup(id: Long)

    @Transaction
    open suspend fun saveLookup(word: SavedWord) {
        if (insertWord(word) < 0) touch(word.word, word.lastLookedUpAt)
    }

    @Transaction
    open suspend fun editWord(word: String, meaning: String, status: Familiarity, groups: Set<Long>) {
        edit(word, meaning, status.name)
        clearMemberships(word)
        val existing = groups().mapTo(HashSet()) { it.id }
        for (id in groups.intersect(existing)) insertMembership(Membership(word, id))
    }

    @Transaction
    open suspend fun importWords(words: List<SavedWord>, groupId: Long?): Int {
        var added = 0
        val target = groupId?.takeIf { id -> groups().any { it.id == id } }
        for (word in words) {
            if (insertWord(word) >= 0) added++
            if (target != null) insertMembership(Membership(word.word, target))
        }
        return added
    }

    @Transaction
    open suspend fun snapshot() = WordbookSnapshot(words(), groups(), memberships())

    @Transaction
    open suspend fun merge(snapshot: WordbookSnapshot): Int {
        val groupIds = HashMap<Long, Long>()
        for (group in snapshot.groups) {
            val id = insertGroup(WordGroup(name = group.name))
            groupIds[group.id] = if (id >= 0) id else checkNotNull(groupByName(group.name)).id
        }
        var added = 0
        for (word in snapshot.words) if (insertWord(word) >= 0) added++
        for (membership in snapshot.memberships) {
            val groupId = groupIds.getValue(membership.groupId)
            insertMembership(Membership(membership.word, groupId))
        }
        return added
    }
}

@Database(entities = [SavedWord::class, WordGroup::class, Membership::class], version = 1)
abstract class WordbookDatabase : RoomDatabase() {
    abstract fun wordbook(): WordbookDao

    companion object {
        fun open(context: Context) = Room.databaseBuilder(
            context, WordbookDatabase::class.java, "wordbook.db"
        ).build()
    }
}
