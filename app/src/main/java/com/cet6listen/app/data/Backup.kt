package com.cet6listen.app.data

import android.content.ContentResolver
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException

data class Backup(
    val book: WordbookSnapshot,
    val settings: ListeningSettings,
    val bookmark: PlaybackBookmark,
)

class BackupRepository(
    private val resolver: ContentResolver,
    private val wordbook: WordbookDao,
    private val preferences: PreferencesRepository,
) {
    suspend fun export(uri: Uri) = withContext(Dispatchers.IO) {
        val backup = Backup(wordbook.snapshot(), preferences.settings.first(), preferences.bookmark.first())
        val content = BackupJson.encode(backup).toString(2)
        checkNotNull(resolver.openOutputStream(uri, "wt")) { "无法写入所选文件" }.use {
            it.write(content.toByteArray(Charsets.UTF_8))
        }
    }

    suspend fun preview(uri: Uri): Backup = withContext(Dispatchers.IO) {
        val content = checkNotNull(resolver.openInputStream(uri)) { "无法打开所选文件" }.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(16_384)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (output.size() + read > MAX_BYTES) throw IOException("备份文件超过 25 MB")
                output.write(buffer, 0, read)
            }
            output.toString(Charsets.UTF_8.name()).removePrefix("\uFEFF")
        }
        BackupJson.decode(JSONObject(content))
    }

    suspend fun merge(backup: Backup, restoreSettings: Boolean): Int {
        val added = wordbook.merge(backup.book)
        if (restoreSettings) preferences.restore(backup.settings, backup.bookmark)
        return added
    }

    private companion object {
        const val MAX_BYTES = 25 * 1024 * 1024
    }
}

internal object BackupJson {
    fun encode(backup: Backup) = JSONObject()
        .put("format", "cet6-listen").put("version", 1)
        .put("settings", backup.settings.toJson()).put("bookmark", backup.bookmark.toJson())
        .put("words", JSONArray(backup.book.words.map {
            JSONObject().put("word", it.word).put("display", it.display)
                .put("phonetic", it.phonetic).put("pos", it.partsOfSpeech)
                .put("translation", it.translation).put("customMeaning", it.customMeaning)
                .put("cet6", it.cet6).put("familiarity", it.familiarity)
                .put("addedAt", it.addedAt).put("lastLookedUpAt", it.lastLookedUpAt)
        }))
        .put("groups", JSONArray(backup.book.groups.map {
            JSONObject().put("id", it.id).put("name", it.name)
        }))
        .put("memberships", JSONArray(backup.book.memberships.map {
            JSONObject().put("word", it.word).put("groupId", it.groupId)
        }))

    fun decode(json: JSONObject): Backup {
        require(json.getString("format") == "cet6-listen" && json.getInt("version") == 1) {
            "备份格式或版本不支持"
        }
        val words = json.getJSONArray("words").mapObjects(60_000) { item ->
            val word = normalizeWord(item.getString("word"))
            require(validWord(word)) { "备份有无效单词" }
            SavedWord(
                word, item.getString("display").take(80), item.optString("phonetic").take(200),
                item.optString("pos").take(150), item.optString("translation").take(20_000),
                item.optString("customMeaning").take(4_000), item.optBoolean("cet6"),
                Familiarity.from(item.optString("familiarity")).name,
                item.optLong("addedAt").coerceAtLeast(0), item.optLong("lastLookedUpAt").coerceAtLeast(0),
            )
        }
        val groups = json.getJSONArray("groups").mapObjects(5_000) { item ->
            WordGroup(item.getLong("id"), item.getString("name").trim()).also {
                require(it.id > 0 && it.name.isNotEmpty() && it.name.length <= 40) { "备份有无效分组" }
            }
        }
        val keys = words.mapTo(HashSet()) { it.word }
        val groupIds = groups.mapTo(HashSet()) { it.id }
        require(keys.size == words.size && groupIds.size == groups.size) { "备份有重复条目" }
        val memberships = json.getJSONArray("memberships").mapObjects(250_000) { item ->
            Membership(normalizeWord(item.getString("word")), item.getLong("groupId")).also {
                require(it.word in keys && it.groupId in groupIds) { "备份有无效分组关联" }
            }
        }.distinct()
        return Backup(
            WordbookSnapshot(words, groups, memberships),
            ListeningSettings.from(json.getJSONObject("settings")),
            PlaybackBookmark.from(json.getJSONObject("bookmark")),
        )
    }

    private inline fun <T> JSONArray.mapObjects(limit: Int, transform: (JSONObject) -> T): List<T> {
        require(length() <= limit) { "备份条目数超出支持范围" }
        return List(length()) { transform(getJSONObject(it)) }
    }
}
