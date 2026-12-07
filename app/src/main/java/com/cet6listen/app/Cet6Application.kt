package com.cet6listen.app

import android.app.Application
import com.cet6listen.app.data.BackupRepository
import com.cet6listen.app.data.DictionaryDatabase
import com.cet6listen.app.data.DictionaryRepository
import com.cet6listen.app.data.PreferencesRepository
import com.cet6listen.app.data.WordbookDatabase
import com.cet6listen.app.playback.PlaybackStatus
import com.cet6listen.app.playback.SpeechRenderer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow

class Cet6Application : Application() {
    val dictionary by lazy { DictionaryRepository(DictionaryDatabase.open(this).dictionary()) }
    val wordbook by lazy { WordbookDatabase.open(this).wordbook() }
    val preferences by lazy { PreferencesRepository(this) }
    val backups by lazy { BackupRepository(contentResolver, wordbook, preferences) }
    val playback = MutableStateFlow(PlaybackStatus())
    internal var speechRendererFactory: () -> SpeechRenderer = { SpeechRenderer(this) }
    val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
}
