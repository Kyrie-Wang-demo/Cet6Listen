package com.cet6listen.app.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import java.io.IOException

private val Context.store by preferencesDataStore(name = "cet6_settings")

enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"), LIGHT("浅色"), DARK("深色");
}

data class ListeningSettings(
    val englishRate: Float = 0.85f,
    val chineseRate: Float = 0.85f,
    val letterGapMs: Int = 250,
    val stepGapMs: Int = 700,
    val repeats: Int = 3,
    val timerMinutes: Int = 0,
    val boost: Boolean = false,
    val theme: ThemeMode = ThemeMode.SYSTEM,
) {
    val audioProfile: String get() = listOf(englishRate, chineseRate, letterGapMs, stepGapMs, repeats).joinToString("/")

    fun toJson() = JSONObject()
        .put("englishRate", englishRate.toDouble()).put("chineseRate", chineseRate.toDouble())
        .put("letterGapMs", letterGapMs).put("stepGapMs", stepGapMs).put("repeats", repeats)
        .put("timerMinutes", timerMinutes).put("boost", boost).put("theme", theme.name)

    companion object {
        fun from(json: JSONObject) = ListeningSettings(
            json.optDouble("englishRate", 0.85).toFloat().coerceIn(0.5f, 1.25f),
            json.optDouble("chineseRate", 0.85).toFloat().coerceIn(0.5f, 1.25f),
            json.optInt("letterGapMs", 250).coerceIn(0, 1000),
            json.optInt("stepGapMs", 700).coerceIn(0, 3000),
            json.optInt("repeats", 3).coerceIn(1, 6),
            json.optInt("timerMinutes", 0).coerceIn(0, 180),
            json.optBoolean("boost"),
            ThemeMode.entries.firstOrNull { it.name == json.optString("theme") } ?: ThemeMode.SYSTEM,
        )
    }
}

data class PlaybackBookmark(
    val group: String = "",
    val onlyUnfamiliar: Boolean = false,
    val random: Boolean = false,
    val seed: Long = 0L,
    val word: String = "",
    val index: Int = 0,
    val offsetMs: Long = 0L,
    val audioProfile: String = "",
) {
    fun toJson() = JSONObject()
        .put("group", group).put("onlyUnfamiliar", onlyUnfamiliar).put("random", random)
        .put("seed", seed).put("word", word).put("index", index).put("offsetMs", offsetMs)
        .put("audioProfile", audioProfile)

    companion object {
        fun from(json: JSONObject) = PlaybackBookmark(
            json.optString("group").take(40),
            json.optBoolean("onlyUnfamiliar"), json.optBoolean("random"),
            json.optLong("seed"), json.optString("word").take(80),
            json.optInt("index").coerceAtLeast(0),
            json.optLong("offsetMs").coerceIn(0L, 600_000L),
            json.optString("audioProfile").take(100),
        )
    }
}

class PreferencesRepository(context: Context) {
    private val dataStore = context.applicationContext.store
    private val settingsKey = stringPreferencesKey("listening")
    private val bookmarkKey = stringPreferencesKey("bookmark")
    private val data = dataStore.data.catch { cause ->
        if (cause is IOException) emit(androidx.datastore.preferences.core.emptyPreferences()) else throw cause
    }

    val settings = data.map { ListeningSettings.from(it.json(settingsKey)) }.distinctUntilChanged()
    val bookmark = data.map { PlaybackBookmark.from(it.json(bookmarkKey)) }.distinctUntilChanged()

    suspend fun changeSettings(transform: (ListeningSettings) -> ListeningSettings) {
        dataStore.edit {
            it[settingsKey] = transform(ListeningSettings.from(it.json(settingsKey))).toJson().toString()
        }
    }

    suspend fun save(bookmark: PlaybackBookmark) {
        dataStore.edit { it[bookmarkKey] = bookmark.toJson().toString() }
    }

    suspend fun restore(settings: ListeningSettings, bookmark: PlaybackBookmark) {
        dataStore.edit {
            it[settingsKey] = settings.toJson().toString()
            it[bookmarkKey] = bookmark.toJson().toString()
        }
    }

    private fun Preferences.json(key: Preferences.Key<String>): JSONObject =
        runCatching { JSONObject(this[key].orEmpty()) }.getOrDefault(JSONObject())
}
