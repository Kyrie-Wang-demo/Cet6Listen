@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.cet6listen.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cet6listen.app.data.Familiarity
import com.cet6listen.app.data.SavedWord
import com.cet6listen.app.data.WordGroup
import com.cet6listen.app.data.WordbookSnapshot

@Composable
internal fun WordbookScreen(model: AppViewModel, book: WordbookSnapshot) {
    val focus = LocalFocusManager.current
    var search by rememberSaveable { mutableStateOf("") }
    var groupFilter by rememberSaveable { mutableStateOf<Long?>(null) }
    var familiarityFilter by rememberSaveable { mutableStateOf<Familiarity?>(null) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<SavedWord?>(null) }
    var showGroups by rememberSaveable { mutableStateOf(false) }
    var groupEditor by remember { mutableStateOf<WordGroup?>(null) }
    var deletingGroup by remember { mutableStateOf<WordGroup?>(null) }
    var batch by rememberSaveable { mutableStateOf(false) }
    val memberships = remember(book.memberships) { book.memberships.groupBy { it.word } }
    val filtered = remember(book, search, groupFilter, familiarityFilter) {
        val groupId = groupFilter?.takeIf { id -> book.groups.any { it.id == id } }
        book.words.filter { word ->
            val query = search.trim()
            (groupId == null || memberships[word.word]?.any { it.groupId == groupId } == true) &&
                (familiarityFilter == null || Familiarity.from(word.familiarity) == familiarityFilter) &&
                (query.isEmpty() || word.display.contains(query, ignoreCase = true) ||
                    word.meaning.contains(query, ignoreCase = true))
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), label = { Text("搜索单词或释义") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                singleLine = true,
                shape = MaterialTheme.shapes.large,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            )
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = {
                    focus.clearFocus()
                    showGroups = true
                }, Modifier.weight(1f)) { Text("管理分组") }
                Button(onClick = {
                    focus.clearFocus()
                    batch = true
                }, Modifier.weight(1f)) { Text("批量导入") }
            }
        }
        if (book.groups.isNotEmpty()) item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(groupFilter == null || book.groups.none { it.id == groupFilter },
                    onClick = { groupFilter = null }, label = { Text("所有分组") })
                for (group in book.groups) FilterChip(groupFilter == group.id, onClick = { groupFilter = group.id },
                    label = { Text(group.name, maxLines = 1, overflow = TextOverflow.Ellipsis) })
            }
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(familiarityFilter == null, onClick = { familiarityFilter = null }, label = { Text("全部") })
                for (status in Familiarity.entries) FilterChip(familiarityFilter == status,
                    onClick = { familiarityFilter = status }, label = { Text(status.label) })
            }
        }
        item { Supporting("显示 " + filtered.size + " 个单词", Modifier.testTag("wordbook-count")) }
        if (filtered.isEmpty()) item {
            if (book.words.isEmpty()) EmptyCard("单词本是空的", "先查一个单词，或将单词列表粘贴导入。")
            else EmptyCard("没有符合条件的单词", "可以清空搜索或调整筛选条件。")
        }
        items(filtered, key = { it.word }) { word ->
            Card(Modifier.fillMaxWidth().clickable { editing = word.word },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle(word.display, Modifier.weight(1f))
                        if (word.cet6) WordTag("六级", true)
                    }
                    Text(word.meaning.ifBlank { "暂无中文释义" }, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        WordTag(Familiarity.from(word.familiarity).label)
                        val ids = memberships[word.word].orEmpty().mapTo(HashSet()) { it.groupId }
                        for (group in book.groups.filter { it.id in ids }) WordTag(group.name)
                    }
                }
            }
        }
    }

    val selected = book.words.firstOrNull { it.word == editing }
    selected?.let { word ->
        EditWordDialog(word, book.groups, memberships[word.word].orEmpty().mapTo(HashSet()) { it.groupId },
            close = { editing = null }, delete = { editing = null; deleting = word },
            save = { meaning, familiarity, groups ->
                model.saveEdit(word, meaning, familiarity, groups)
                editing = null
            })
    }
    deleting?.let { word -> AlertDialog(onDismissRequest = { deleting = null }, title = { Text("删除单词？") },
        text = { Text("将 " + word.display + " 从单词本中删除。") },
        confirmButton = { TextButton(onClick = { model.deleteWord(word); deleting = null }) { Text("删除") } },
        dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } }) }

    if (showGroups && groupEditor == null && deletingGroup == null) {
        AlertDialog(onDismissRequest = { showGroups = false }, title = { Text("管理分组") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    if (book.groups.isEmpty()) Supporting("还没有分组")
                    for (group in book.groups) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(group.name, Modifier.weight(1f))
                        IconButton(onClick = { groupEditor = group }) { Icon(Icons.Default.Edit, "重命名 " + group.name) }
                        IconButton(onClick = { deletingGroup = group }) { Icon(Icons.Default.Delete, "删除分组 " + group.name) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { groupEditor = WordGroup(name = "") }) { Text("新建分组") } },
            dismissButton = { TextButton(onClick = { showGroups = false }) { Text("关闭") } },
        )
    }

    groupEditor?.let { group ->
        var name by rememberSaveable(group.id) { mutableStateOf(group.name) }
        AlertDialog(onDismissRequest = { groupEditor = null },
            title = { Text(if (group.id == 0L) "新建分组" else "重命名分组") },
            text = { OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("分组名称") }, singleLine = true) },
            confirmButton = { TextButton(onClick = {
                model.saveGroup(group.takeIf { it.id != 0L }, name)
                groupEditor = null
            }, enabled = name.isNotBlank()) { Text("保存") } },
            dismissButton = { TextButton(onClick = { groupEditor = null }) { Text("取消") } },
        )
    }
    deletingGroup?.let { group -> AlertDialog(onDismissRequest = { deletingGroup = null },
        title = { Text("删除「" + group.name + "」？") },
        text = { Text("这个分组中的词仍可在单词本中查看。") },
        confirmButton = { TextButton(onClick = {
            if (groupFilter == group.id) groupFilter = null
            model.deleteGroup(group)
            deletingGroup = null
        }) { Text("删除") } }, dismissButton = {
            TextButton(onClick = { deletingGroup = null }) { Text("取消") }
        }) }
    if (batch) ImportDialog(model, book.groups) { batch = false }
}

@Composable
private fun EditWordDialog(
    word: SavedWord,
    groups: List<WordGroup>,
    originalGroups: Set<Long>,
    close: () -> Unit,
    delete: () -> Unit,
    save: (String, Familiarity, Set<Long>) -> Unit,
) {
    var meaning by rememberSaveable(word.word) { mutableStateOf(word.customMeaning) }
    var familiarity by rememberSaveable(word.word) { mutableStateOf(Familiarity.from(word.familiarity)) }
    var selected by remember(word.word) { mutableStateOf(originalGroups) }
    AlertDialog(onDismissRequest = close, title = { Text(word.display) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(meaning, { meaning = it.take(4_000) }, Modifier.fillMaxWidth(),
                    label = { Text("自定义中文释义") }, placeholder = { Text("留空使用原释义") },
                    minLines = 2, maxLines = 5)
                Supporting(word.translation.ifBlank { "词典暂无中文释义" })
                SectionTitle("熟悉度")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    for (status in Familiarity.entries) FilterChip(status == familiarity,
                        onClick = { familiarity = status }, label = { Text(status.label) })
                }
                if (groups.isNotEmpty()) SectionTitle("分组")
                for (group in groups) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(group.id in selected, onCheckedChange = {
                        selected = if (it) selected + group.id else selected - group.id
                    })
                    Text(group.name)
                }
                TextButton(onClick = delete) { Text("删除单词", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = { save(meaning, familiarity, selected) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } },
    )
}

@Composable
private fun ImportDialog(model: AppViewModel, groups: List<WordGroup>, close: () -> Unit) {
    var pasted by rememberSaveable { mutableStateOf("") }
    var groupId by rememberSaveable { mutableStateOf<Long?>(null) }
    val preview by model.importPreview.collectAsStateWithLifecycle()
    val loading by model.checkingImport.collectAsStateWithLifecycle()
    val leave = { model.cancelImport(); close() }
    AlertDialog(onDismissRequest = leave, title = { Text("批量导入") },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(pasted, { pasted = it.take(80_000); model.cancelImport() }, Modifier.fillMaxWidth(),
                    label = { Text("粘贴英文单词") }, placeholder = { Text("每行一个，也可用空格、逗号分隔") },
                    minLines = 3, maxLines = 6, enabled = !loading)
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                preview?.let {
                    Supporting("可导入 " + it.words.size + " 个，重复 " + it.duplicates + " 个")
                    if (it.unmatched.isNotEmpty()) {
                        Supporting("未匹配或需选择词形 " + it.unmatched.size + " 个")
                        Text(it.unmatched.take(20).joinToString("、"), style = MaterialTheme.typography.bodySmall)
                    }
                    if (groups.isNotEmpty()) {
                        SectionTitle("加入分组")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            FilterChip(groupId == null, onClick = { groupId = null }, label = { Text("暂不分组") })
                            for (group in groups) FilterChip(groupId == group.id, onClick = { groupId = group.id },
                                label = { Text(group.name) })
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (preview != null) TextButton(onClick = { model.importWords(groupId); close() },
                enabled = preview?.words?.isNotEmpty() == true) { Text("确认导入") }
            else TextButton(onClick = { model.previewImport(pasted) }, enabled = pasted.isNotBlank() && !loading) { Text("预览") }
        },
        dismissButton = { TextButton(onClick = leave) { Text("取消") } },
    )
}
