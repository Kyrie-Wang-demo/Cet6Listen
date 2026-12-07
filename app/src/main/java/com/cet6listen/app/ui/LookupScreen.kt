package com.cet6listen.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cet6listen.app.data.DictionaryEntry
import com.cet6listen.app.data.normalizeWord
import com.cet6listen.app.data.orderedMeanings
import com.cet6listen.app.data.partsOfSpeech

@Composable
internal fun LookupScreen(model: AppViewModel) {
    val state by model.lookup.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            OutlinedTextField(
                state.query, { model.input(it) }, Modifier.fillMaxWidth().testTag("lookup-input"),
                label = { Text("输入英文单词") },
                placeholder = { Text("例如 adapt") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = if (state.query.isNotEmpty()) ({
                    IconButton(onClick = { model.input("") }) { Icon(Icons.Default.Close, "清空") }
                }) else null,
                singleLine = true,
                shape = MaterialTheme.shapes.large,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    model.input(state.query, immediate = true)
                    focus.clearFocus()
                }),
            )
        }
        if (state.loading) {
            item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        }
        state.selected?.let { entry -> item { EntryCard(entry, state.query, state.saved) } }
        state.message?.let { message -> item { Supporting(message) } }
        if (state.matches.isNotEmpty()) {
            item { SectionTitle("选择要保存的词条") }
            items(state.matches, key = { it.word }) {
                MatchRow(it) { focus.clearFocus(); model.choose(it, fromSuggestion = false) }
            }
        }
        if (state.suggestions.isNotEmpty()) {
            item { SectionTitle("你可能想查") }
            items(state.suggestions, key = { it.word }) {
                MatchRow(it) { focus.clearFocus(); model.choose(it, fromSuggestion = true) }
            }
        }
        if (state.query.isBlank()) {
            item {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("离线英汉词典", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text("查到的单词会自动存入单词本。", style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            for (example in listOf("adapt", "children", "receive")) {
                                TextButton(onClick = { focus.clearFocus(); model.input(example, immediate = true) }) {
                                    Text(example)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EntryCard(entry: DictionaryEntry, query: String, saved: Boolean) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                WordTag(if (entry.cet6) "六级词汇" else "未标注六级", entry.cet6)
                if (saved) WordTag("已存入单词本", true)
            }
            Text(entry.display, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            val pronunciation = entry.phonetic.ifBlank { "词典暂无音标" }
            Supporting(if (entry.phonetic.isBlank()) pronunciation else "/$pronunciation/")
            if (normalizeWord(query) != entry.word) Supporting("输入词形 " + query.trim())
            val parts = entry.partsOfSpeech()
            Supporting(parts.ifBlank { "词典暂无词性" })
            Text(orderedMeanings(entry.translation).ifBlank { "词典暂无中文释义" }, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun MatchRow(entry: DictionaryEntry, choose: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = choose),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                SectionTitle(entry.display)
                Supporting(entry.translation.lineSequence().firstOrNull().orEmpty())
            }
            if (entry.cet6) WordTag("六级", true)
        }
    }
}
