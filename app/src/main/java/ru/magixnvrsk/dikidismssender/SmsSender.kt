package ru.magixnvrsk.dikidismssender

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

data class SmsSendResult(val success: Boolean, val error: String = "")

object SmsSender {
    private val requestCodes = AtomicInteger(1000)

    fun send(context: Context, phone: String, text: String): SmsSendResult {
        if (context.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            return SmsSendResult(false, "Нет разрешения SEND_SMS")
        }
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) {
            return SmsSendResult(false, "Устройство не поддерживает SMS")
        }
        if (phone.isBlank()) return SmsSendResult(false, "Пустой номер получателя")
        if (text.isBlank()) return SmsSendResult(false, "Пустой текст SMS")

        val smsManager: SmsManager? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java)
        } else {
            @Suppress("DEPRECATION")
            SmsManager.getDefault()
        }
        if (smsManager == null) return SmsSendResult(false, "SmsManager недоступен")

        val parts: ArrayList<String> = try {
            smsManager.divideMessage(text)
        } catch (_: Exception) {
            arrayListOf(text)
        }
        if (parts.isEmpty()) parts.add(text)
        val expected = parts.size
        val received = AtomicInteger(0)
        val failed = AtomicInteger(0)
        val lastError = AtomicReference("")
        val latch = CountDownLatch(1)
        val action = "${context.packageName}.SMS_SENT.${UUID.randomUUID()}"

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val code = resultCode
                if (code != Activity.RESULT_OK) {
                    failed.incrementAndGet()
                    lastError.compareAndSet("", "SMS не отправлено (код $code)")
                }
                if (received.incrementAndGet() >= expected) {
                    latch.countDown()
                }
            }
        }

        val filter = IntentFilter(action)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                context.registerReceiver(receiver, filter)
            }
        } catch (e: Exception) {
            return SmsSendResult(false, "Не удалось зарегистрировать приём отчёта SMS: ${e.javaClass.simpleName}")
        }

        try {
            val baseCode = requestCodes.incrementAndGet() and 0x7fffffff
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val sentIntents = ArrayList<PendingIntent>()
            for (i in 0 until expected) {
                val intent = Intent(action).setPackage(context.packageName)
                sentIntents.add(PendingIntent.getBroadcast(context, baseCode + i, intent, flags))
            }
            if (expected == 1) {
                smsManager.sendTextMessage(phone, null, text, sentIntents[0], null)
            } else {
                smsManager.sendMultipartTextMessage(phone, null, parts, sentIntents, null)
            }
            if (!latch.await(60, TimeUnit.SECONDS)) {
                return SmsSendResult(false, "Нет отчёта об отправке SMS (таймаут)")
            }
            return if (failed.get() == 0) {
                SmsSendResult(true)
            } else {
                SmsSendResult(false, lastError.get().ifBlank { "SMS не отправлено" })
            }
        } catch (_: SecurityException) {
            return SmsSendResult(false, "Нет разрешения на отправку SMS")
        } catch (e: Exception) {
            return SmsSendResult(false, "Ошибка отправки SMS: ${e.javaClass.simpleName}")
        } finally {
            try {
                context.unregisterReceiver(receiver)
            } catch (_: Exception) {
            }
        }
    }
}
