package com.cet6listen.app

import android.app.ActivityManager
import android.content.ComponentName
import android.os.Bundle
import androidx.lifecycle.Lifecycle
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.cet6listen.app.data.PlaybackBookmark
import com.cet6listen.app.data.SavedWord
import com.cet6listen.app.data.WordGroup
import com.cet6listen.app.playback.PlaybackService
import com.cet6listen.app.playback.SpeechRenderer
import com.cet6listen.app.playback.SET_TIMER
import com.cet6listen.app.playback.START_PLAYBACK
import com.cet6listen.app.playback.STOP_PLAYBACK
import com.cet6listen.app.playback.selectionBundle
import com.cet6listen.app.playback.timerBundle
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaSessionTest {
    @Suppress("DEPRECATION")
    @Test fun sessionCanKeepPlayingInBackgroundAndPauseAndSkipFromAController() = runBlocking<Unit> {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as Cet6Application
        val settings = app.preferences.settings.first()
        val bookmark = app.preferences.bookmark.first()
        val factory = app.speechRendererFactory
        val groupName = "模拟器验收 " + System.currentTimeMillis()
        val groupId = app.wordbook.insertGroup(WordGroup(name = groupName))
        val names = listOf("cet6playbackalpha", "cet6playbackbeta")
        val now = System.currentTimeMillis()
        app.wordbook.importWords(names.mapIndexed { index, name ->
            SavedWord(name, name, "", "", "示例词", cet6 = false, addedAt = now + index, lastLookedUpAt = now + index)
        }, groupId)
        app.preferences.changeSettings { it.copy(repeats = 1, stepGapMs = 600, timerMinutes = 0, boost = false) }
        app.speechRendererFactory = { SpeechRenderer(app, instrumentation.context.packageName) }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val future = withContext(Dispatchers.Main) {
                    MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java))).buildAsync()
                }
                val controller = future.get(10, TimeUnit.SECONDS)
                try {
                    val result = withContext(Dispatchers.Main) {
                        controller.sendCustomCommand(SessionCommand(START_PLAYBACK, Bundle.EMPTY),
                            selectionBundle(PlaybackBookmark(group = groupName)))
                    }.get(10, TimeUnit.SECONDS)
                    assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
                    val initial = withTimeout(45_000) { app.playback.first { it.playing } }
                    assertEquals(names[0], initial.currentWord)
                    scenario.moveToState(Lifecycle.State.CREATED)
                    withTimeout(8_000) { app.playback.first { it.playing && it.positionMs > 350 } }
                    val service = app.getSystemService(ActivityManager::class.java)
                        .getRunningServices(10).first { it.service.className == PlaybackService::class.java.name }
                    assertTrue(service.foreground)
                    withContext(Dispatchers.Main) { controller.pause() }
                    val paused = withTimeout(7_000) { app.playback.first { !it.playing && it.total > 0 } }
                    delay(550)
                    assertTrue(app.playback.value.positionMs - paused.positionMs < 150)
                    withContext(Dispatchers.Main) { controller.seekToNextMediaItem() }
                    withTimeout(7_000) { app.playback.first { it.currentWord == names[1] } }
                    withContext(Dispatchers.Main) { controller.seekToPreviousMediaItem() }
                    withTimeout(7_000) { app.playback.first { it.currentWord == names[0] } }
                    val timer = withContext(Dispatchers.Main) {
                        controller.sendCustomCommand(SessionCommand(SET_TIMER, Bundle.EMPTY), timerBundle(1))
                    }.get(10, TimeUnit.SECONDS)
                    assertEquals(SessionResult.RESULT_SUCCESS, timer.resultCode)
                    withContext(Dispatchers.Main) { controller.play() }
                    withTimeout(10_000) { app.playback.first { it.playing && it.timerRemainingMs != null } }
                    withTimeout(70_000) {
                        app.playback.first { !it.playing && it.message == "定时播放已结束" }
                    }
                    val end = withContext(Dispatchers.Main) {
                        controller.sendCustomCommand(SessionCommand(STOP_PLAYBACK, Bundle.EMPTY), Bundle.EMPTY)
                    }
                    end.get(10, TimeUnit.SECONDS)
                } finally {
                    withContext(Dispatchers.Main) { MediaController.releaseFuture(future) }
                }
            }
        } finally {
            app.speechRendererFactory = factory
            for (name in names) app.wordbook.deleteWord(name)
            app.wordbook.deleteGroup(groupId)
            app.preferences.restore(settings, bookmark)
        }
    }
}
