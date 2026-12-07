package com.cet6listen.app.playback

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.PhoneStateListener
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat

internal class CallMonitor(private val context: Context, private val interrupt: () -> Unit) {
    private val activeStates = HashMap<Int, Int>()
    private val callbacks = ArrayList<() -> Unit>()
    val inCall get() = activeStates.values.any { it != TelephonyManager.CALL_STATE_IDLE }

    @Suppress("DEPRECATION")
    fun refresh() {
        close()
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return
        val telephony = context.getSystemService(TelephonyManager::class.java) ?: return
        val subscriptions = context.getSystemService(SubscriptionManager::class.java)
        val ids = runCatching { subscriptions?.activeSubscriptionInfoList.orEmpty().map { it.subscriptionId } }
            .getOrDefault(emptyList())
        val sources = ids.map { it to telephony.createForSubscriptionId(it) }
            .ifEmpty { listOf(-1 to telephony) }
        for ((id, manager) in sources) {
            runCatching {
                if (Build.VERSION.SDK_INT >= 31) {
                    update(id, if (id >= 0) manager.callStateForSubscription else manager.callState)
                    val callback = ModernCallback { update(id, it) }
                    manager.registerTelephonyCallback(context.mainExecutor, callback)
                    callbacks += { manager.unregisterTelephonyCallback(callback) }
                } else {
                    update(id, manager.callState)
                    val listener = object : PhoneStateListener() {
                        override fun onCallStateChanged(state: Int, incomingNumber: String?) = update(id, state)
                    }
                    manager.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
                    callbacks += { manager.listen(listener, PhoneStateListener.LISTEN_NONE) }
                }
            }
        }
    }

    private fun update(id: Int, state: Int) {
        activeStates[id] = state
        if (state != TelephonyManager.CALL_STATE_IDLE) interrupt()
    }

    fun close() {
        callbacks.forEach { runCatching { it() } }
        callbacks.clear()
        activeStates.clear()
    }

    @androidx.annotation.RequiresApi(31)
    private class ModernCallback(private val changed: (Int) -> Unit) :
        TelephonyCallback(), TelephonyCallback.CallStateListener {
        override fun onCallStateChanged(state: Int) = changed(state)
    }
}
