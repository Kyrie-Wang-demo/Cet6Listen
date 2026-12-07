package com.cet6listen.app

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.cet6listen.app.playback.CHECK_VOICES
import com.cet6listen.app.playback.PAUSE_PLAYBACK
import com.cet6listen.app.playback.PREVIEW_VOICES
import com.cet6listen.app.playback.PlaybackService
import com.cet6listen.app.playback.REFRESH_CALL_MONITOR
import com.cet6listen.app.playback.SET_TIMER
import com.cet6listen.app.playback.START_PLAYBACK
import com.cet6listen.app.playback.STOP_PLAYBACK
import com.cet6listen.app.playback.selectionBundle
import com.cet6listen.app.playback.timerBundle
import com.cet6listen.app.ui.AppViewModel
import com.cet6listen.app.ui.Cet6App
import com.cet6listen.app.ui.PlaybackActions
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    private lateinit var model: AppViewModel
    private lateinit var future: ListenableFuture<MediaController>
    private var controller: MediaController? = null
    private val openPlayback = MutableStateFlow(0)
    private val connected = MutableStateFlow(false)
    private val callPermission = MutableStateFlow(false)

    private val requestCallStatus = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        callPermission.value = granted
        if (granted) command(REFRESH_CALL_MONITOR)
        else model.notify("可在系统应用权限中开启来电暂停")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        model = ViewModelProvider(this)[AppViewModel::class.java]
        if (intent.getBooleanExtra("openPlayback", false)) openPlayback.value++
        connect()
        val actions = PlaybackActions(
            start = { command(START_PLAYBACK, selectionBundle(it)) },
            pause = { command(PAUSE_PLAYBACK) },
            previous = { controller?.seekToPreviousMediaItem() },
            next = { controller?.seekToNextMediaItem() },
            stop = { done -> command(STOP_PLAYBACK, done = done) },
            timer = { command(SET_TIMER, timerBundle(it)) },
            checkVoices = { command(CHECK_VOICES) },
            sampleVoices = { command(PREVIEW_VOICES) },
            installVoices = ::installVoiceData,
            enableCalls = { requestCallStatus.launch(Manifest.permission.READ_PHONE_STATE) },
        )
        setContent { Cet6App(model, actions, openPlayback, connected, callPermission, window) }
    }

    private fun connect() {
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        future = MediaController.Builder(this, token).setListener(object : MediaController.Listener {
            override fun onDisconnected(controller: MediaController) {
                this@MainActivity.controller = null
                connected.value = false
            }
        }).buildAsync()
        future.addListener({
            if (!isDestroyed) {
                controller = runCatching { future.get() }.getOrNull()
                connected.value = controller != null
                if (controller == null) model.notify("播放服务暂时无法连接")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("openPlayback", false)) openPlayback.value++
    }

    override fun onResume() {
        super.onResume()
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED
        val changed = granted != callPermission.value
        callPermission.value = granted
        if (connected.value) {
            if (changed) command(REFRESH_CALL_MONITOR)
            command(CHECK_VOICES)
        }
    }

    override fun onDestroy() {
        MediaController.releaseFuture(future)
        super.onDestroy()
    }

    private fun command(name: String, arguments: Bundle = Bundle.EMPTY, done: (() -> Unit)? = null) {
        val playable = controller
        if (playable == null) {
            model.notify("正在连接播放服务，请稍后重试")
            return
        }
        val result = playable.sendCustomCommand(SessionCommand(name, Bundle.EMPTY), arguments)
        if (done != null) result.addListener({
            if (runCatching { result.get().resultCode }.getOrNull() ==
                androidx.media3.session.SessionResult.RESULT_SUCCESS) done()
            else model.notify("无法暂停播放服务，请重试")
        }, ContextCompat.getMainExecutor(this))
    }

    private fun installVoiceData() {
        val settings = runCatching { startActivity(Intent("com.android.settings.TTS_SETTINGS")) }.isSuccess
        if (settings) return
        val installer = runCatching { startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)) }.isSuccess
        if (!installer) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
            model.notify("在系统设置中搜索「文字转语音」，安装英语和普通话语音")
        }
    }
}
