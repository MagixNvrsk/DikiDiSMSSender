package ru.magixnvrsk.dikidismssender

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val store = SecureStore(context)
        val token = store.getString(SecureStore.KEY_TOKEN, "").trim()
        val autoStart = store.getBoolean(SecureStore.KEY_AUTO_START, true)
        val enabled = store.getBoolean(SecureStore.KEY_SERVICE_ENABLED, false)
        if (autoStart && enabled && token.isNotBlank()) {
            GatewayService.sendAction(context, GatewayService.ACTION_START)
        }
    }
}
