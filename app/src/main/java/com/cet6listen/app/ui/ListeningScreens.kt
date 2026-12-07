@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.cet6listen.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cet6listen.app.data.ListeningSettings
import com.cet6listen.app.data.PlaybackBookmark
import com.cet6listen.app.data.ThemeMode
import com.cet6listen.app.data.WordbookSnapshot
import com.cet6listen.app.data.primaryMeaning
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun PlayerScreen(
    model: AppViewModel,
    book: WordbookSnapshot,
    actions: PlaybackActions,
    connected: Boolean,
    settingsPage: () -> Unit,
) {
    val status by model.playback.collectAsStateWithLifecycle()
    val bookmark by model.bookmark.collectAsStateWithLifecycle()
    val settings by model.settings.collectAsStateWithLifecycle()
    var group by rememberSaveable { mutableStateOf("") }
    var onlyUnfamiliar by rememberSaveable { mutableStateOf(false) }
    var random by rememberSaveable { mutableStateOf(false) }
    var chosen by rememberSaveable { mutableStateOf(false) }
    var timerDialog by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(bookmark) {
        if (!chosen && bookmark.word.isNotBlank()) {
            group = bookmark.group
            onlyUnfamiliar = bookmark.onlyUnfamiliar
            random = bookmark.random
        }
    }
    val scope = group.takeIf { name -> book.groups.any { it.name == name } }.orEmpty()
    val canResume = bookmark.word.isNotBlank() && bookmark.group == scope &&
        bookmark.random == random && bookmark.onlyUnfamiliar == onlyUnfamiliar
    val matchingQueue = status.selection?.let {
        it.group == scope && it.random == random && it.onlyUnfamiliar == onlyUnfamiliar
    } == true && !status.preview
    val active = status.playing || status.preparing
    val last = book.words.firstOrNull { it.word == bookmark.word }
    val timer = status.timerRemainingMs
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SectionTitle("播放范围")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(scope.isEmpty(), onClick = { chosen = true; group = "" }, label = { Text("全部单词") })
                for (item in book.groups) {
                    FilterChip(scope == item.name, onClick = { chosen = true; group = item.name },
                        label = { Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(onlyUnfamiliar, onClick = { chosen = true; onlyUnfamiliar = !onlyUnfamiliar },
                    label = { Text("仅生词") })
                FilterChip(!random, onClick = { chosen = true; random = false }, label = { Text("顺序") })
                FilterChip(random, onClick = { chosen = true; random = true }, label = { Text("随机") })
            }
        }
        item {
            if ((status.display.isBlank() || status.preview) && (last == null || !canResume)) {
                val detail = if (book.words.isEmpty()) "先查词或导入单词，便可开始听记。" else "选好范围后点「开始播放」。"
                EmptyCard(if (book.words.isEmpty()) "没有可播放的单词" else "准备开始", detail)
            } else {
                val showCurrent = status.display.isNotBlank() && !status.preview
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (showCurrent && status.total > 0) WordTag((status.index + 1).toString() + " / " + status.total)
                            val phase = status.phase
                            if (showCurrent && phase != null) WordTag(phase.step.label + " · 第 " + phase.round + " / " + status.repeats + " 遍")
                            else if (showCurrent && !active) WordTag("已暂停")
                            else if (!showCurrent) WordTag("上次播放")
                        }
                        Text(if (showCurrent) status.display else last?.display.orEmpty(),
                            style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                        Text(primaryMeaning(if (showCurrent) status.meaning else last?.meaning.orEmpty()).ifBlank { "暂无主要中文释义" },
                            style = MaterialTheme.typography.titleLarge)
                        if (status.preparing) LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = actions.previous, enabled = connected && status.total > 1 && !status.preview) {
                    Icon(Icons.Default.KeyboardArrowLeft, "上一词")
                }
                Button(onClick = {
                    if (active) actions.pause()
                    else {
                        chosen = true
                        actions.start(PlaybackBookmark(group = scope, onlyUnfamiliar = onlyUnfamiliar, random = random))
                    }
                }, modifier = Modifier.weight(1f), enabled = connected && (book.words.isNotEmpty() || active)) {
                    if (!active) Icon(Icons.Default.PlayArrow, null, Modifier.padding(end = 4.dp))
                    Text(when {
                        active -> "暂停"
                        canResume || (matchingQueue && status.total > 0) -> "继续播放"
                        else -> "开始播放"
                    })
                }
                OutlinedButton(onClick = actions.next, enabled = connected && status.total > 1 && !status.preview) {
                    Icon(Icons.Default.KeyboardArrowRight, "下一词")
                }
            }
        }
        item {
            val label = when {
                timer != null -> "定时剩余 " + ((timer + 59_999) / 60_000) + " 分钟"
                settings.timerMinutes > 0 -> "定时 " + settings.timerMinutes + " 分钟"
                else -> "定时关闭"
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { timerDialog = true }) { Text(label) }
                TextButton(onClick = settingsPage) { Text("播放设置") }
            }
        }
        status.message?.let { item { Supporting(it) } }
        if (status.voices?.ready == false) {
            item { OutlinedButton(onClick = actions.installVoices) { Text("安装语音包") } }
        }
    }
    if (timerDialog) TimerDialog(settings.timerMinutes, { timerDialog = false }) { minutes ->
        model.changeSettings { it.copy(timerMinutes = minutes) }
        if (connected) actions.timer(minutes)
        timerDialog = false
    }
}

@Composable
internal fun SettingsScreen(
    model: AppViewModel,
    settings: ListeningSettings,
    actions: PlaybackActions,
    connected: Boolean,
    granted: Boolean,
) {
    val status by model.playback.collectAsStateWithLifecycle()
    val busy by model.backupBusy.collectAsStateWithLifecycle()
    val preview by model.backupPreview.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var timerDialog by rememberSaveable { mutableStateOf(false) }
    var aboutDialog by rememberSaveable { mutableStateOf(false) }
    var restoreSettings by rememberSaveable { mutableStateOf(false) }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        if (it != null) model.exportBackup(it)
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) {
            restoreSettings = false
            model.inspectBackup(it)
        }
    }
    LaunchedEffect(connected) { if (connected) actions.checkVoices() }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SettingsCard("播放参数") {
                RateSlider("英语语速", settings.englishRate, .5f..1.25f, 14,
                    { String.format(Locale.ROOT, "%.2f×", it) }) { rate -> model.changeSettings { it.copy(englishRate = rate) } }
                RateSlider("普通话语速", settings.chineseRate, .5f..1.25f, 14,
                    { String.format(Locale.ROOT, "%.2f×", it) }) { rate -> model.changeSettings { it.copy(chineseRate = rate) } }
                RateSlider("字母间隔", settings.letterGapMs.toFloat(), 0f..1000f, 19,
                    { it.roundToInt().toString() + " 毫秒" }) { gap -> model.changeSettings { it.copy(letterGapMs = gap.roundToInt()) } }
                RateSlider("步骤间停顿", settings.stepGapMs.toFloat(), 0f..3000f, 29,
                    { it.roundToInt().toString() + " 毫秒" }) { gap -> model.changeSettings { it.copy(stepGapMs = gap.roundToInt()) } }
                RateSlider("每个词重复次数", settings.repeats.toFloat(), 1f..6f, 4,
                    { it.roundToInt().toString() + " 遍" }) { count -> model.changeSettings { it.copy(repeats = count.roundToInt()) } }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("增加生词播放频率", Modifier.weight(1f))
                    Switch(settings.boost, onCheckedChange = { checked -> model.changeSettings { it.copy(boost = checked) } })
                }
                Supporting("生词包括「模糊」和「不认识」。调整语音参数后，下次开始播放时生效。")
                TextButton(onClick = { timerDialog = true }) {
                    Text(if (settings.timerMinutes > 0) "定时关闭 · " + settings.timerMinutes + " 分钟" else "设置定时关闭")
                }
            }
        }
        item {
            SettingsCard("离线语音") {
                val voices = status.voices
                Supporting(when {
                    voices == null -> "正在检测英语和普通话语音"
                    voices.ready -> "英语和普通话语音均可离线使用"
                    else -> "缺少" + voices.missingLabel + "离线语音"
                })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = actions.installVoices) { Text("安装语音包") }
                    TextButton(onClick = actions.checkVoices, enabled = connected) { Text("重新检测") }
                    TextButton(onClick = actions.sampleVoices, enabled = connected && voices?.ready == true && !status.preparing) {
                        Text("试听")
                    }
                }
                if (status.preview) status.message?.let { Supporting(it) }
            }
        }
        item {
            SettingsCard("来电暂停") {
                Supporting(if (granted) "已授权检测系统通话状态" else "授权后，检测到电话响铃或通话时暂停播放。")
                if (!granted) OutlinedButton(onClick = actions.enableCalls) { Text("开启来电暂停") }
            }
        }
        item {
            SettingsCard("备份") {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { create.launch("六级听记-" + LocalDate.now() + ".json") }, enabled = !busy) {
                        Text("导出备份")
                    }
                    OutlinedButton(onClick = { open.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
                        enabled = !busy) { Text("导入备份") }
                }
            }
        }
        item {
            SettingsCard("外观") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (theme in ThemeMode.entries) FilterChip(theme == settings.theme,
                        onClick = { model.changeSettings { it.copy(theme = theme) } }, label = { Text(theme.label) })
                }
            }
        }
        item { TextButton(onClick = { aboutDialog = true }) { Text("词典来源与许可") } }
    }
    if (timerDialog) TimerDialog(settings.timerMinutes, { timerDialog = false }) { minutes ->
        model.changeSettings { it.copy(timerMinutes = minutes) }
        if (connected) actions.timer(minutes)
        timerDialog = false
    }
    if (aboutDialog) {
        val license = remember {
            runCatching { context.assets.open("dictionary/ECDICT-LICENSE.txt").bufferedReader().use { it.readText() } }
                .getOrDefault("ECDICT · MIT License")
        }
        AlertDialog(onDismissRequest = { aboutDialog = false }, title = { Text("ECDICT") },
            text = {
                Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("开源英汉词典，内置 770,611 个词条")
                    Supporting("github.com/skywind3000/ECDICT")
                    Supporting(license)
                }
            },
            confirmButton = { TextButton(onClick = { aboutDialog = false }) { Text("关闭") } })
    }
    preview?.let { backup ->
        AlertDialog(onDismissRequest = model::dismissBackup, title = { Text("合并备份？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("备份包含 " + backup.book.words.size + " 个单词、" + backup.book.groups.size + " 个分组。")
                    Supporting("同一个词保留本机的编辑内容，合并备份中的分组。")
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("同时恢复设置和播放位置", Modifier.weight(1f))
                        Switch(restoreSettings, { restoreSettings = it })
                    }
                }
            },
            confirmButton = { TextButton(onClick = {
                if (restoreSettings && connected) actions.stop { model.restoreBackup(true) }
                else model.restoreBackup(restoreSettings)
            }) { Text("合并") } },
            dismissButton = { TextButton(onClick = model::dismissBackup) { Text("取消") } })
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            SectionTitle(title)
            content()
        }
    }
}

@Composable
private fun RateSlider(
    label: String, value: Float, range: ClosedFloatingPointRange<Float>, ticks: Int,
    format: (Float) -> String, save: (Float) -> Unit,
) {
    var preview by remember(value) { mutableFloatStateOf(value) }
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Supporting(format(preview))
        }
        Slider(value = preview, onValueChange = { preview = it }, modifier = Modifier.fillMaxWidth(),
            valueRange = range, steps = ticks, onValueChangeFinished = { save(preview) })
    }
}

@Composable
private fun TimerDialog(current: Int, close: () -> Unit, apply: (Int) -> Unit) {
    var typed by rememberSaveable { mutableStateOf(current.takeIf { it > 0 }?.toString().orEmpty()) }
    val minutes = typed.toIntOrNull()?.takeIf { it in 1..180 }
    AlertDialog(onDismissRequest = close, title = { Text("定时关闭") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    for (value in listOf(15, 30, 45, 60)) FilterChip(minutes == value,
                        onClick = { typed = value.toString() }, label = { Text(value.toString() + " 分钟") })
                }
                OutlinedTextField(typed, { typed = it.filter(Char::isDigit).take(3) }, Modifier.fillMaxWidth(),
                    label = { Text("分钟数（1–180）") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
        },
        confirmButton = { TextButton(onClick = { minutes?.let(apply) }, enabled = minutes != null) { Text("设置") } },
        dismissButton = {
            Row {
                TextButton(onClick = close) { Text("取消") }
                TextButton(onClick = { apply(0) }) { Text("关闭定时") }
            }
        })
}
