package com.cet6listen.app

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.cet6listen.app.data.Backup
import com.cet6listen.app.data.BackupJson
import com.cet6listen.app.data.DictionaryDatabase
import com.cet6listen.app.data.DictionaryRepository
import com.cet6listen.app.data.Familiarity
import com.cet6listen.app.data.ListeningSettings
import com.cet6listen.app.data.PlaybackBookmark
import com.cet6listen.app.data.SavedWord
import com.cet6listen.app.data.WordGroup
import com.cet6listen.app.data.WordbookDatabase
import com.cet6listen.app.data.partsOfSpeech
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineDataTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun packagedDictionarySupportsTagsMorphologyAndTypos() = runBlocking {
        val dictionary = DictionaryDatabase.open(context)
        try {
            val repository = DictionaryRepository(dictionary.dictionary())
            val adapt = repository.lookup("adapt").matches.single()
            assertTrue(adapt.cet6)
            assertTrue(adapt.phonetic.isNotBlank())
            assertTrue(adapt.partsOfSpeech().isNotBlank())
            assertTrue(adapt.translation.isNotBlank())
            assertEquals("adapt", repository.lookup("adapted").matches.single().word)
            assertEquals("child", repository.lookup("children").matches.single().word)
            assertFalse(repository.lookup("resilience").matches.single().cet6)
            assertTrue(setOf("axis", "ax").all { word -> repository.lookup("axes").matches.any { it.word == word } })
            assertTrue(repository.lookup("recieve").suggestions.any { it.word == "receive" })
        } finally {
            dictionary.close()
        }
    }

    @Test fun repeatedLookupKeepsEditsAndBackupMergesGroupsSafely() = runBlocking {
        val first = Room.inMemoryDatabaseBuilder(context, WordbookDatabase::class.java).build()
        val second = Room.inMemoryDatabaseBuilder(context, WordbookDatabase::class.java).build()
        try {
            val dao = first.wordbook()
            val word = SavedWord("adapt", "adapt", "əˈdæpt", "动词", "适应", cet6 = true,
                addedAt = 1, lastLookedUpAt = 1)
            val group = dao.insertGroup(WordGroup(name = "复习"))
            dao.saveLookup(word)
            dao.editWord(word.word, "使适应", Familiarity.UNSURE, setOf(group))
            dao.saveLookup(word.copy(lastLookedUpAt = 9))
            assertEquals(1, dao.words().size)
            assertEquals("使适应", dao.word("adapt")?.customMeaning)
            assertEquals(9L, dao.word("adapt")?.lastLookedUpAt)
            val duplicate = dao.importWords(listOf(word), group)
            assertEquals(0, duplicate)
            val settings = ListeningSettings(repeats = 5)
            val bookmark = PlaybackBookmark(group = "复习", word = "adapt", offsetMs = 750L)
            val original = Backup(dao.snapshot(), settings, bookmark)
            val encoded = BackupJson.encode(original).toString()
            val decoded = BackupJson.decode(JSONObject(encoded))
            assertEquals(original, decoded)
            val receiver = second.wordbook()
            receiver.saveLookup(word.copy(customMeaning = "本机释义"))
            assertEquals(0, receiver.merge(decoded.book))
            assertEquals(0, receiver.merge(decoded.book))
            assertEquals("本机释义", receiver.word("adapt")?.customMeaning)
            assertEquals(1, receiver.groups().size)
            assertEquals(1, receiver.memberships().size)
            receiver.renameGroup(receiver.groups().single().id, "第一组")
            assertNotNull(receiver.groupByName("第一组"))
            receiver.deleteGroup(receiver.groups().single().id)
            assertTrue(receiver.memberships().isEmpty())
            assertNotNull(receiver.word("adapt"))
            receiver.deleteWord("adapt")
            assertTrue(receiver.words().isEmpty())
            assertTrue(runCatching { BackupJson.decode(JSONObject("""{"format":"cet6-listen","version":99}""")) }.isFailure)
        } finally {
            second.close()
            first.close()
        }
    }
}
