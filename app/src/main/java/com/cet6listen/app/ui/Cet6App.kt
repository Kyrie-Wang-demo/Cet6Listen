package com.cet6listen.app.ui

import android.view.Window
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cet6listen.app.data.PlaybackBookmark
import com.cet6listen.app.data.ThemeMode
import kotlinx.coroutines.flow.StateFlow

data class PlaybackActions(
    val start: (PlaybackBookmark) -> Unit,
    val pause: () -> Unit,
    val previous: () -> Unit,
    val next: () -> Unit,
    val stop: (() -> Unit) -> Unit,
    val timer: (Int) -> Unit,
    val checkVoices: () -> Unit,
    val sampleVoices: () -> Unit,
    val installVoices: () -> Unit,
    val enableCalls: () -> Unit,
)

private enum class AppTab(val title: String, val icon: ImageVector) {
    LOOKUP("查词", Icons.Default.Search), BOOK("单词本", Icons.Default.List),
    PLAYER("播放", Icons.Default.PlayArrow), SETTINGS("设置", Icons.Default.Settings);
}

private val lightColors = lightColorScheme(
    primary = Color(0xFF225C4F), onPrimary = Color.White, primaryContainer = Color(0xFFD9EFE6),
    onPrimaryContainer = Color(0xFF113E33), background = Color(0xFFF6F8F3), onBackground = Color(0xFF19231D),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF19231D),
    surfaceVariant = Color(0xFFEDF2EB), onSurfaceVariant = Color(0xFF47574D),
    outline = Color(0xFF718177), outlineVariant = Color(0xFFD4DED4),
    secondaryContainer = Color(0xFFE6EBDD), onSecondaryContainer = Color(0xFF26382B),
)

private val darkColors = darkColorScheme(
    primary = Color(0xFFA4D6C4), onPrimary = Color(0xFF153B31), primaryContainer = Color(0xFF244E40),
    onPrimaryContainer = Color(0xFFD8F2E8), background = Color(0xFF131C17), onBackground = Color(0xFFE4ECE4),
    surface = Color(0xFF1D2A23), onSurface = Color(0xFFE4ECE4),
    surfaceVariant = Color(0xFF26352C), onSurfaceVariant = Color(0xFFC4D3C8),
    outline = Color(0xFF8D9D93), outlineVariant = Color(0xFF435349),
    secondaryContainer = Color(0xFF34483C), onSecondaryContainer = Color(0xFFDCEBDF),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Cet6App(
    model: AppViewModel,
    actions: PlaybackActions,
    openPlayback: StateFlow<Int>,
    connection: StateFlow<Boolean>,
    callPermission: StateFlow<Boolean>,
    window: Window,
) {
    val settings by model.settings.collectAsStateWithLifecycle()
    val dark = when (settings.theme) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val connected by connection.collectAsStateWithLifecycle()
    val granted by callPermission.collectAsStateWithLifecycle()
    val open by openPlayback.collectAsStateWithLifecycle()
    val book by model.wordbook.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(AppTab.LOOKUP) }
    var lastOpen by rememberSaveable { mutableStateOf(0) }
    val pageStates = rememberSaveableStateHolder()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(open) {
        if (open > lastOpen) {
            lastOpen = open
            tab = AppTab.PLAYER
        }
    }
    LaunchedEffect(model) { model.messages.collect { snackbar.showSnackbar(it) } }
    SideEffect {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }

    MaterialTheme(colorScheme = if (dark) darkColors else lightColors) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(if (tab == AppTab.LOOKUP) "六级听记" else tab.title,
                            fontWeight = FontWeight.Bold)
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                )
            },
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    AppTab.entries.forEach { item ->
                        NavigationBarItem(tab == item, onClick = { tab = item },
                            icon = { Icon(item.icon, contentDescription = null) }, label = { Text(item.title) })
                    }
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { insets ->
            Box(
                Modifier.fillMaxSize()
                    .padding(insets)
                    .consumeWindowInsets(insets)
                    .imePadding(),
            ) {
                pageStates.SaveableStateProvider(tab.name) {
                    when (tab) {
                        AppTab.LOOKUP -> LookupScreen(model)
                        AppTab.BOOK -> WordbookScreen(model, book)
                        AppTab.PLAYER -> PlayerScreen(model, book, actions, connected) { tab = AppTab.SETTINGS }
                        AppTab.SETTINGS -> SettingsScreen(model, settings, actions, connected, granted)
                    }
                }
            }
        }
    }
}

internal val PagePadding = PaddingValues(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 20.dp)

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
}

@Composable
internal fun Supporting(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun EmptyCard(title: String, detail: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionTitle(title)
            Supporting(detail)
        }
    }
}

@Composable
internal fun WordTag(label: String, emphasized: Boolean = false) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = if (emphasized) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceVariant,
        contentColor = if (emphasized) MaterialTheme.colorScheme.onPrimaryContainer
            else MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Text(label, Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium)
    }
}
