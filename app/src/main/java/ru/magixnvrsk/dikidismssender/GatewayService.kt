package ru.magixnvrsk.dikidismssender

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import org.json.JSONObject

class GatewayService : Service() {
    private lateinit var store: SecureStore
    private lateinit var notificationManager: NotificationManager
    private var handlerThread: HandlerThread? = null
    private var handler: Handler? = null
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile
    private var looping = false
    @Volatile
    private var destroyed = false

    private data class GatewayConfig(
        val baseUrl: String,
        val token: String,
        val device: String,
        val intervalSec: Int
    )

    private val loopRunnable = object : Runnable {
        override fun run() {
            if (!looping || destroyed) return
            val delaySec = try {
                pollOnce()
            } catch (e: Exception) {
                GatewayState.setStatus(store, "Ошибка службы: ${e.message ?: e.javaClass.simpleName}")
                30
            }
            schedule(delaySec * 1000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        store = SecureStore(this)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START
        if (action == ACTION_STOP) {
            stopGateway()
            return START_NOT_STICKY
        }
        ensureForeground()
        ensureHandler()
        if (action == ACTION_START) {
            store.putBoolean(SecureStore.KEY_SERVICE_ENABLED, true)
            GatewayState.setStatus(store, "Служба запущена")
            startLoop()
            return START_STICKY
        }
        if (action == ACTION_SYNC_NOW || action == ACTION_EXECUTE_NEXT) {
            val temporary = !store.getBoolean(SecureStore.KEY_SERVICE_ENABLED, false)
            handler?.post {
                try {
                    if (action == ACTION_SYNC_NOW) syncOnly() else executeOne()
                } catch (e: Exception) {
                    GatewayState.setStatus(store, "Ошибка: ${e.message ?: e.javaClass.simpleName}")
                } finally {
                    if (temporary) {
                        stopTemporary()
                    } else if (!looping) {
                        startLoop()
                    }
                }
            }
            return START_NOT_STICKY
        }
        if (store.getBoolean(SecureStore.KEY_SERVICE_ENABLED, false)) {
            startLoop()
        } else {
            stopSelf()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        destroyed = true
        looping = false
        handler?.removeCallbacksAndMessages(null)
        handlerThread?.quitSafely()
        handler = null
        handlerThread = null
        releaseWakeLock()
        isRunning = false
        super.onDestroy()
    }

    private fun ensureHandler() {
        if (handler == null) {
            val thread = HandlerThread("ninail-gateway")
            thread.start()
            handlerThread = thread
            handler = Handler(thread.looper)
        }
    }

    private fun startLoop() {
        if (!looping) {
            looping = true
            acquireWakeLock()
            handler?.removeCallbacks(loopRunnable)
            handler?.post(loopRunnable)
        } else {
            acquireWakeLock()
        }
    }

    private fun schedule(delayMs: Long) {
        if (!looping || destroyed) return
        handler?.removeCallbacks(loopRunnable)
        handler?.postDelayed(loopRunnable, delayMs.coerceAtLeast(1000L))
    }

    private fun stopGateway() {
        looping = false
        store.putBoolean(SecureStore.KEY_SERVICE_ENABLED, false)
        GatewayState.setStatus(store, "Служба остановлена")
        handler?.removeCallbacksAndMessages(null)
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun stopTemporary() {
        if (!store.getBoolean(SecureStore.KEY_SERVICE_ENABLED, false)) {
            looping = false
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun ensureForeground() {
        val notification = buildNotification(currentNotificationText())
        isRunning = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "NiNail SMS-шлюз",
                NotificationManager.IMPORTANCE_LOW
            )
            channel.description = "Фоновая отправка SMS из очереди NiNail"
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun currentNotificationText(): String =
        store.getString(SecureStore.KEY_STATUS, "Служба работает").ifBlank { "Служба работает" }

    private fun buildNotification(text: String): Notification {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
            ?: Intent(this, MainActivity::class.java)
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val contentIntent = PendingIntent.getActivity(
            this, 0, launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, GatewayService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("NiNail SMS-шлюз")
            .setContentText(text.take(120))
            .setStyle(Notification.BigTextStyle().bigText(text.take(400)))
            .setSmallIcon(R.drawable.ic_stat_sms)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .addAction(R.drawable.ic_stat_sms, "Остановить", stopPending)
            .build()
    }

    private fun refreshNotification() {
        if (!isRunning) return
        try {
            notificationManager.notify(NOTIFICATION_ID, buildNotification(currentNotificationText()))
        } catch (_: Exception) {
        }
    }

    private fun acquireWakeLock() {
        try {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "NiNailSms::GatewayWakeLock"
                ).apply { setReferenceCounted(false) }
            }
            if (wakeLock?.isHeld != true) {
                wakeLock?.acquire(24 * 60 * 60 * 1000L)
            }
        } catch (e: Exception) {
            Log.w(TAG, "WakeLock: ${e.message}")
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
    }

    private fun readConfig(): GatewayConfig? {
        val rawUrl = store.getString(SecureStore.KEY_URL, "")
        val token = store.getString(SecureStore.KEY_TOKEN, "").trim()
        if (!GatewayApi.isValidUrl(rawUrl) || token.isBlank()) return null
        val device = store.getString(SecureStore.KEY_DEVICE, "").trim().ifBlank { "android-phone" }
        val interval = store.getInt(SecureStore.KEY_INTERVAL, 300).coerceIn(15, 3600)
        return GatewayConfig(GatewayApi.normalizeBaseUrl(rawUrl), token, device, interval)
    }

    private fun flushPendingResults(cfg: GatewayConfig): Boolean {
        val pending = GatewayState.pendingResults(store)
        if (pending.isEmpty()) return true
        for (obj in pending) {
            val id = obj.optLong("id", 0L)
            val status = obj.optString("status", "failed")
            val error = obj.optString("error", "")
            if (id <= 0L) {
                GatewayState.removePendingResult(store, id)
                continue
            }
            val ok = try {
                GatewayApi.reportResult(cfg.baseUrl, cfg.token, cfg.device, id, status, error)
            } catch (e: Exception) {
                Log.w(TAG, "report result #$id: ${e.message}")
                false
            }
            if (ok) {
                GatewayState.removePendingResult(store, id)
            } else {
                return false
            }
        }
        return GatewayState.pendingResults(store).isEmpty()
    }

    private fun fetchAndSave(cfg: GatewayConfig): StateInfo? {
        val state = GatewayApi.fetchState(cfg.baseUrl, cfg.token, cfg.device)
        if (state == null) {
            GatewayState.saveTasks(store, null, false)
            GatewayState.setStatus(store, "Сервер не поддерживает полный список задач")
            GatewayState.touchLastSync(store)
            refreshNotification()
            return null
        }
        GatewayState.saveState(store, state)
        return state
    }

    private fun hhmmToMinutes(value: String, defaultMinutes: Int): Int {
        val parts = value.trim().split(":")
        if (parts.size < 2) return defaultMinutes
        val hh = parts[0].toIntOrNull() ?: return defaultMinutes
        val mm = parts[1].toIntOrNull() ?: return defaultMinutes
        return (hh * 60 + mm).coerceIn(0, 24 * 60)
    }

    private fun windowOpen(state: StateInfo, nowStamp: String): Boolean {
        val start = hhmmToMinutes(state.windowFrom, 9 * 60)
        val end = hhmmToMinutes(state.windowTo, 19 * 60)
        if (start == end) return true
        if (nowStamp.length < 16) return state.windowOpen
        val hh = nowStamp.substring(11, 13).toIntOrNull() ?: return state.windowOpen
        val mm = nowStamp.substring(14, 16).toIntOrNull() ?: return state.windowOpen
        val cur = hh * 60 + mm
        return if (start < end) cur >= start && cur < end else cur >= start || cur < end
    }

    private fun secondsUntilWindowOpen(state: StateInfo, nowStamp: String): Int {
        val start = hhmmToMinutes(state.windowFrom, 9 * 60)
        val end = hhmmToMinutes(state.windowTo, 19 * 60)
        if (start == end) return 0
        if (nowStamp.length < 19) return 60
        val hh = nowStamp.substring(11, 13).toIntOrNull() ?: return 60
        val mm = nowStamp.substring(14, 16).toIntOrNull() ?: return 60
        val ss = nowStamp.substring(17, 19).toIntOrNull() ?: 0
        val cur = hh * 3600 + mm * 60 + ss
        var target = start * 60
        if (target <= cur) target += 24 * 3600
        return (target - cur).coerceAtLeast(1)
    }

    private fun computeWaitSec(state: StateInfo, interval: Int): Int {
        val nowMs = GatewayState.serverNowMs(store)
        val nowStamp = GatewayState.formatStamp(nowMs)
        var wait = maxOf(interval, state.nextPollAfter)
        val pending = state.tasks.filter { it.status == "pending" }
        val future = pending.filter { it.scheduledAt.isNotBlank() && it.scheduledAt > nowStamp }
        if (future.isNotEmpty()) {
            val earliest = future.mapNotNull { GatewayState.parseStampMs(it.scheduledAt) }.minOrNull()
            if (earliest != null) {
                val secs = ((earliest - nowMs) / 1000L).toInt()
                wait = minOf(wait, secs.coerceAtLeast(5))
            }
        }
        if (!windowOpen(state, nowStamp)) {
            wait = minOf(wait, secondsUntilWindowOpen(state, nowStamp).coerceAtLeast(5))
        }
        return wait.coerceAtLeast(5)
    }

    private fun refreshStateQuietly(cfg: GatewayConfig) {
        try {
            val state = GatewayApi.fetchState(cfg.baseUrl, cfg.token, cfg.device)
            if (state != null) {
                GatewayState.saveState(store, state)
            } else {
                GatewayState.saveTasks(store, null, false)
            }
        } catch (e: ApiException) {
            if (e.statusCode == 401) throw e
            if (e.statusCode != 404) Log.w(TAG, "state: ${e.message}")
        } catch (e: Exception) {
            Log.w(TAG, "state: ${e.message}")
        }
    }

    private fun syncOnly() {
        val cfg = readConfig()
        if (cfg == null) {
            GatewayState.setStatus(store, "Не заданы корректные URL и токен")
            refreshNotification()
            return
        }
        try {
            val state = GatewayApi.fetchState(cfg.baseUrl, cfg.token, cfg.device)
            if (state != null) {
                GatewayState.saveState(store, state)
                val pendingCount = state.tasks.count { it.status == "pending" }
                GatewayState.setStatus(
                    store,
                    "Синхронизировано: задач ${state.tasks.size} (ожидает $pendingCount), напоминаний ${state.reminders.size}"
                )
            } else {
                GatewayState.saveTasks(store, null, false)
                GatewayState.setStatus(store, "Синхронизировано; список задач на сервере недоступен")
            }
            GatewayState.touchLastSync(store)
        } catch (e: ApiException) {
            handleApiError(e)
        } catch (e: Exception) {
            GatewayState.setStatus(store, "Ошибка сети: ${e.message ?: e.javaClass.simpleName}")
        }
        refreshNotification()
    }

    private fun executeOne() {
        val cfg = readConfig()
        if (cfg == null) {
            GatewayState.setStatus(store, "Не заданы корректные URL и токен")
            refreshNotification()
            return
        }
        try {
            processOnce(cfg)
        } catch (e: ApiException) {
            handleApiError(e)
        } catch (e: Exception) {
            GatewayState.setStatus(store, "Ошибка сети: ${e.message ?: e.javaClass.simpleName}")
        }
        refreshNotification()
    }

    private fun pollOnce(): Int {
        val cfg = readConfig()
        if (cfg == null) {
            GatewayState.setStatus(store, "Не заданы корректные URL и токен")
            refreshNotification()
            return 30
        }
        return try {
            processOnce(cfg)
        } catch (e: ApiException) {
            handleApiError(e)
            refreshNotification()
            maxOf(cfg.intervalSec, 30)
        } catch (e: Exception) {
            GatewayState.setStatus(store, "Сеть недоступна: ${e.message ?: e.javaClass.simpleName}")
            refreshNotification()
            15
        }
    }

    private fun processOnce(cfg: GatewayConfig): Int {
        val interval = cfg.intervalSec
        if (!flushPendingResults(cfg)) {
            GatewayState.setStatus(store, "Ожидает отправки отчёт о SMS; повтор через 15 с")
            refreshNotification()
            return 15
        }
        val state = fetchAndSave(cfg) ?: return maxOf(interval, 30)
        if (!state.gatewayEnabled) {
            GatewayState.setStatus(store, "Шлюз на сервере выключен; ожидание")
            GatewayState.touchLastSync(store)
            refreshNotification()
            return maxOf(interval, state.nextPollAfter)
        }
        val nowStamp = GatewayState.serverNowStamp(store)
        val pending = state.tasks.filter { it.status == "pending" }
        if (pending.isEmpty()) {
            val suffix = if (state.reminders.isNotEmpty()) "; напоминаний: ${state.reminders.size}" else ""
            GatewayState.setStatus(store, "Очередь SMS пуста$suffix; ожидание")
            GatewayState.touchLastSync(store)
            refreshNotification()
            return computeWaitSec(state, interval)
        }
        val due = pending.filter { it.scheduledAt.isBlank() || it.scheduledAt <= nowStamp }
        if (due.isEmpty()) {
            val nearest = pending.firstOrNull { it.scheduledAt.isNotBlank() }?.scheduledAt ?: ""
            GatewayState.setStatus(store, "В очереди ${pending.size}; ближайшая SMS на $nearest; ожидание")
            GatewayState.touchLastSync(store)
            refreshNotification()
            return computeWaitSec(state, interval)
        }
        if (!windowOpen(state, nowStamp)) {
            GatewayState.setStatus(store, "Окно SMS закрыто (${state.windowFrom}–${state.windowTo}); ожидание")
            GatewayState.touchLastSync(store)
            refreshNotification()
            return computeWaitSec(state, interval)
        }
        // Перед отправкой повторно получаем актуальные задачи и настройки с сервера.
        val fresh = fetchAndSave(cfg) ?: return maxOf(interval, 30)
        if (!fresh.gatewayEnabled) {
            GatewayState.setStatus(store, "Шлюз на сервере выключен; ожидание")
            GatewayState.touchLastSync(store)
            refreshNotification()
            return maxOf(interval, fresh.nextPollAfter)
        }
        val nowStamp2 = GatewayState.serverNowStamp(store)
        if (!windowOpen(fresh, nowStamp2)) {
            GatewayState.setStatus(store, "Окно SMS закрыто (${fresh.windowFrom}–${fresh.windowTo}); ожидание")
            GatewayState.touchLastSync(store)
            refreshNotification()
            return computeWaitSec(fresh, interval)
        }
        val freshPending = fresh.tasks.filter { it.status == "pending" }
        val freshDue = freshPending.filter { it.scheduledAt.isBlank() || it.scheduledAt <= nowStamp2 }
        if (freshDue.isEmpty()) {
            val suffix = if (freshPending.isEmpty()) "Задача отменена или очередь изменилась" else "Нет задач, время которых подошло"
            val tail = if (fresh.reminders.isNotEmpty()) "; напоминаний: ${fresh.reminders.size}" else ""
            GatewayState.setStatus(store, "$suffix; ожидание$tail")
            GatewayState.touchLastSync(store)
            refreshNotification()
            return maxOf(15, minOf(interval, fresh.nextPollAfter))
        }
        val target = freshDue.first()
        val next = GatewayApi.takeNextSms(cfg.baseUrl, cfg.token, cfg.device, target.id)
        val sms = next.sms
        if (sms == null) {
            val reason = when {
                next.taskUnavailable -> "Задача #${target.id} отменена или уже выполнена"
                next.windowClosed -> "Окно SMS закрыто"
                else -> "Очередь SMS пуста; ожидание"
            }
            refreshStateQuietly(cfg)
            GatewayState.setStatus(store, reason)
            GatewayState.touchLastSync(store)
            refreshNotification()
            return 15
        }
        sendTask(cfg, sms)
        refreshStateQuietly(cfg)
        GatewayState.touchLastSync(store)
        refreshNotification()
        // Сразу проверяем, есть ли ещё готовые задачи.
        return 2
    }

    private fun sendTask(cfg: GatewayConfig, sms: SmsTask) {
        GatewayState.setStatus(store, "Отправка SMS #${sms.id}...")
        refreshNotification()
        val result = SmsSender.send(this, sms.phone, sms.text)
        val status = if (result.success) "sent" else "failed"
        val error = result.error.take(300)
        GatewayState.appendHistory(store, sms, status, error)
        var reported = try {
            GatewayApi.reportResult(cfg.baseUrl, cfg.token, cfg.device, sms.id, status, error)
        } catch (e: Exception) {
            Log.w(TAG, "report result: ${e.message}")
            false
        }
        if (!reported) {
            GatewayState.appendPendingResult(store, sms.id, status, error)
            // Повторяем отчёт сразу, если сеть уже доступна.
            if (flushPendingResults(cfg)) {
                reported = true
            }
        }
        val text = when {
            result.success && reported -> "SMS #${sms.id} отправлено; отчёт принят сервером"
            result.success -> "SMS #${sms.id} отправлено; отчёт будет повторён"
            reported -> "Ошибка SMS #${sms.id}: $error; отчёт принят сервером"
            else -> "Ошибка SMS #${sms.id}: $error; отчёт будет повторён"
        }
        GatewayState.setStatus(store, text)
    }

    private fun handleApiError(e: ApiException) {
        val message = when (e.statusCode) {
            401 -> "Ошибка авторизации: неверный токен"
            404 -> "Ошибка: метод шлюза не найден (404)"
            0 -> "Сеть недоступна: ${e.message ?: "ошибка соединения"}"
            else -> "Ошибка API: ${e.message ?: "HTTP ${e.statusCode}"}"
        }
        GatewayState.setStatus(store, message)
    }

    companion object {
        const val ACTION_START = "ru.magixnvrsk.dikidismssender.action.START"
        const val ACTION_STOP = "ru.magixnvrsk.dikidismssender.action.STOP"
        const val ACTION_SYNC_NOW = "ru.magixnvrsk.dikidismssender.action.SYNC_NOW"
        const val ACTION_EXECUTE_NEXT = "ru.magixnvrsk.dikidismssender.action.EXECUTE_NEXT"
        const val CHANNEL_ID = "ninail_sms_gateway"
        const val NOTIFICATION_ID = 1001
        private const val TAG = "GatewayService"

        @Volatile
        var isRunning: Boolean = false

        fun sendAction(context: Context, action: String) {
            val intent = Intent(context, GatewayService::class.java).setAction(action)
            if (action == ACTION_STOP) {
                context.startService(intent)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
