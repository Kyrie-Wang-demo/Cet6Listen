package com.cet6listen.app.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cet6listen.app.Cet6Application
import com.cet6listen.app.data.Backup
import com.cet6listen.app.data.DictionaryEntry
import com.cet6listen.app.data.Familiarity
import com.cet6listen.app.data.ListeningSettings
import com.cet6listen.app.data.PlaybackBookmark
import com.cet6listen.app.data.SavedWord
import com.cet6listen.app.data.WordGroup
import com.cet6listen.app.data.WordbookSnapshot
import com.cet6listen.app.data.normalizeWord
import com.cet6listen.app.data.validWord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class LookupState(
    val query: String = "",
    val loading: Boolean = false,
    val selected: DictionaryEntry? = null,
    val matches: List<DictionaryEntry> = emptyList(),
    val suggestions: List<DictionaryEntry> = emptyList(),
    val message: String? = null,
    val saved: Boolean = false,
)

data class ImportPreview(val words: List<SavedWord>, val unmatched: List<String>, val duplicates: Int)

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as Cet6Application
    private val book = app.wordbook
    private val preferences = app.preferences
    private val notices = Channel<String>(Channel.BUFFERED)
    val messages = notices.receiveAsFlow()
    private val lookupState = MutableStateFlow(LookupState())
    val lookup = lookupState.asStateFlow()
    private var lookupJob: Job? = null
    private var importJob: Job? = null
    private val pendingImport = MutableStateFlow<ImportPreview?>(null)
    val importPreview = pendingImport.asStateFlow()
    private val loadingImport = MutableStateFlow(false)
    val checkingImport = loadingImport.asStateFlow()
    private val pendingBackup = MutableStateFlow<Backup?>(null)
    val backupPreview = pendingBackup.asStateFlow()
    private val runningBackup = MutableStateFlow(false)
    val backupBusy = runningBackup.asStateFlow()
    val playback = app.playback.asStateFlow()

    val wordbook = combine(book.observeWords(), book.observeGroups(), book.observeMemberships(), ::WordbookSnapshot)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WordbookSnapshot())
    val settings = preferences.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ListeningSettings())
    val bookmark = preferences.bookmark.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PlaybackBookmark())

    fun input(text: String, immediate: Boolean = false) {
        lookupJob?.cancel()
        val query = text.take(100)
        val key = normalizeWord(query)
        if (key.isEmpty() || !validWord(key)) {
            lookupState.value = LookupState(query, message = if (key.isEmpty()) null else "请输入英文单词")
            return
        }
        lookupState.value = LookupState(query, loading = true)
        lookupJob = viewModelScope.launch {
            try {
                if (!immediate) delay(430)
                val outcome = app.dictionary.lookup(key)
                when {
                    outcome.matches.size == 1 -> saveResult(query, outcome.matches.single())
                    outcome.matches.isNotEmpty() -> lookupState.value = LookupState(query, matches = outcome.matches)
                    else -> lookupState.value = LookupState(query, suggestions = outcome.suggestions, message = "未找到该词")
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                lookupState.value = LookupState(query, message = "词库暂时无法读取，请重试")
            }
        }
    }

    fun choose(entry: DictionaryEntry, fromSuggestion: Boolean) {
        lookupJob?.cancel()
        val query = if (fromSuggestion) entry.display else lookupState.value.query
        lookupJob = viewModelScope.launch { saveResult(query, entry) }
    }

    private suspend fun saveResult(query: String, entry: DictionaryEntry) {
        lookupState.value = LookupState(query, selected = entry)
        try {
            book.saveLookup(SavedWord.from(entry))
            lookupState.value = LookupState(query, selected = entry, saved = true)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            lookupState.value = LookupState(query, selected = entry, message = "保存失败，可重新查词再试")
        }
    }

    fun saveEdit(word: SavedWord, meaning: String, familiarity: Familiarity, groups: Set<Long>) =
        operation("保存修改失败") {
            book.editWord(word.word, meaning.trim().take(4_000), familiarity, groups)
            notify("已保存修改")
        }

    fun deleteWord(word: SavedWord) = operation("删除单词失败") {
        book.deleteWord(word.word)
        notify("已删除 " + word.display)
    }

    fun saveGroup(existing: WordGroup?, name: String) = operation("保存分组失败") {
        val normalized = name.trim()
        if (normalized.isEmpty() || normalized.length > 40) {
            notify("分组名称须为 1–40 个字符")
            return@operation
        }
        val changed = if (existing == null) book.insertGroup(WordGroup(name = normalized)) >= 0
        else book.renameGroup(existing.id, normalized) > 0
        if (changed && existing != null && existing.name != normalized) {
            val previous = bookmark.value
            if (previous.group == existing.name) preferences.save(previous.copy(group = normalized))
        }
        notify(if (changed) "已保存分组" else "该分组名称已存在")
    }

    fun deleteGroup(group: WordGroup) = operation("删除分组失败") {
        book.deleteGroup(group.id)
        notify("已删除分组")
    }

    fun previewImport(text: String) {
        importJob?.cancel()
        pendingImport.value = null
        loadingImport.value = true
        importJob = viewModelScope.launch {
            try {
                val tokens = text.split(Regex("[\\s,;，；、]+")).filter(String::isNotBlank)
                if (tokens.size > 1_000) {
                    notify("每次最多导入 1000 个词")
                    return@launch
                }
                val known = book.words().mapTo(HashSet()) { it.word }
                val matches = LinkedHashMap<String, SavedWord>()
                val unmatched = linkedSetOf<String>()
                var duplicates = 0
                for (token in tokens) {
                    val normalized = normalizeWord(token)
                    val result = if (validWord(normalized)) app.dictionary.lookupForImport(normalized) else emptyList()
                    val entry = result.singleOrNull()
                    if (entry == null) unmatched.add(token.take(80))
                    else {
                        if (entry.word in matches || entry.word in known) duplicates++
                        matches.putIfAbsent(entry.word, SavedWord.from(entry))
                    }
                }
                pendingImport.value = ImportPreview(matches.values.toList(), unmatched.toList(), duplicates)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                notify("无法读取词库，批量导入未完成")
            } finally {
                loadingImport.value = false
            }
        }
    }

    fun cancelImport() {
        importJob?.cancel()
        pendingImport.value = null
        loadingImport.value = false
    }

    fun importWords(groupId: Long?) {
        val preview = pendingImport.value ?: return
        pendingImport.value = null
        operation("导入单词失败") {
            val added = book.importWords(preview.words, groupId)
            notify("已新增 " + added + " 个单词")
        }
    }

    fun changeSettings(transform: (ListeningSettings) -> ListeningSettings) =
        operation("保存设置失败") { preferences.changeSettings(transform) }

    fun exportBackup(uri: Uri) = backupOperation("备份导出失败") {
        app.backups.export(uri)
        notify("备份已导出")
    }

    fun inspectBackup(uri: Uri) = backupOperation("无法读取备份，请检查文件格式") {
        pendingBackup.value = app.backups.preview(uri)
    }

    fun dismissBackup() { pendingBackup.value = null }

    fun restoreBackup(restoreSettings: Boolean) {
        val backup = pendingBackup.value ?: return
        pendingBackup.value = null
        backupOperation("导入备份失败") {
            val added = app.backups.merge(backup, restoreSettings)
            notify("备份已合并，新增 " + added + " 个单词")
        }
    }

    fun notify(message: String) { notices.trySend(message) }

    private fun backupOperation(failure: String, action: suspend () -> Unit) {
        if (runningBackup.value) return
        runningBackup.value = true
        operation(failure) {
            try { action() } finally { runningBackup.value = false }
        }
    }

    private fun operation(failure: String, action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                notify(failure)
            }
        }
    }
}
