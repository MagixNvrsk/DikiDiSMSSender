package ru.magixnvrsk.dikidismssender

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object GatewayState {
    private const val STAMP_PATTERN = "yyyy-MM-dd HH:mm:ss"

    fun nowStamp(): String =
        SimpleDateFormat(STAMP_PATTERN, Locale.getDefault()).format(Date())

    fun formatStamp(ms: Long): String =
        SimpleDateFormat(STAMP_PATTERN, Locale.getDefault()).format(Date(ms))

    fun parseStampMs(value: String): Long? {
        val text = value.trim()
        if (text.length < 16) return null
        return try {
            val candidate = if (text.length == 16) "$text:00" else text
            SimpleDateFormat(STAMP_PATTERN, Locale.getDefault()).parse(candidate)?.time
        } catch (_: Exception) {
            null
        }
    }

    private fun saveServerOffset(store: SecureStore, serverTime: String) {
        val serverMs = parseStampMs(serverTime) ?: return
        val offset = serverMs - System.currentTimeMillis()
        store.putString(SecureStore.KEY_SERVER_OFFSET, offset.toString())
    }

    fun serverNowMs(store: SecureStore): Long {
        val offset = store.getString(SecureStore.KEY_SERVER_OFFSET, "0").toLongOrNull() ?: 0L
        return System.currentTimeMillis() + offset
    }

    fun serverNowStamp(store: SecureStore): String = formatStamp(serverNowMs(store))

    private fun bump(store: SecureStore) {
        store.putInt(SecureStore.KEY_VERSION, store.getInt(SecureStore.KEY_VERSION, 0) + 1)
    }

    fun touchLastSync(store: SecureStore) {
        store.putString(SecureStore.KEY_LAST_SYNC, nowStamp())
        bump(store)
    }

    fun setStatus(store: SecureStore, text: String) {
        store.putString(SecureStore.KEY_STATUS, text)
        bump(store)
    }

    fun savePing(store: SecureStore, ping: PingInfo) {
        val window = if (ping.windowOpen) "открыто" else "закрыто"
        val outboxText = if (ping.outbox.isEmpty()) "пусто" else {
            ping.outbox.entries.joinToString(", ") { "${it.key}=${it.value}" }
        }
        val text = buildString {
            append("Сервер: ${ping.serverTime.ifBlank { "—" }}\n")
            append("Окно SMS: ${ping.windowFrom}–${ping.windowTo} ($window)\n")
            append("Шлюз на сервере: ${if (ping.gatewayEnabled) "включён" else "выключен"}\n")
            append("Ожидает SMS: ${ping.pending}; очередь: $outboxText")
        }
        store.putString(SecureStore.KEY_SERVER_STATUS, text)
        store.putString(SecureStore.KEY_LAST_PING, nowStamp())
        bump(store)
    }

    private fun taskJson(task: SmsTask): JSONObject = JSONObject()
        .put("id", task.id)
        .put("phone", task.phone)
        .put("text", task.text)
        .put("attempt", task.attempt)
        .put("status", task.status)
        .put("task_type", task.taskType)
        .put("notification_id", task.notificationId)
        .put("appointment_id", task.appointmentId)
        .put("kind", task.kind)
        .put("created_at", task.createdAt)
        .put("scheduled_at", task.scheduledAt)
        .put("expires_at", task.expiresAt)

    fun saveTasks(store: SecureStore, tasks: List<SmsTask>?, supported: Boolean) {
        val array = JSONArray()
        tasks?.forEach { array.put(taskJson(it)) }
        store.putString(SecureStore.KEY_TASKS_JSON, array.toString())
        store.putBoolean(SecureStore.KEY_TASKS_SUPPORTED, supported)
        store.putString(SecureStore.KEY_TASKS_FETCHED, nowStamp())
        bump(store)
    }

    fun saveState(store: SecureStore, state: StateInfo) {
        saveServerOffset(store, state.serverTime)
        val taskIds = state.tasks.map { it.id }.toSet()
        val combined = ArrayList<SmsTask>()
        combined.addAll(state.tasks)
        state.reminders
            .filter { it.id == 0L || !taskIds.contains(it.id) }
            .forEach { combined.add(it) }
        val array = JSONArray()
        combined.forEach { array.put(taskJson(it)) }
        store.putString(SecureStore.KEY_TASKS_JSON, array.toString())
        store.putBoolean(SecureStore.KEY_TASKS_SUPPORTED, true)
        store.putString(SecureStore.KEY_TASKS_FETCHED, nowStamp())
        val window = if (state.windowOpen) "открыто" else "закрыто"
        val outboxText = if (state.outbox.isEmpty()) "пусто" else {
            state.outbox.entries.joinToString(", ") { "${it.key}=${it.value}" }
        }
        val text = buildString {
            append("Сервер: ${state.serverTime.ifBlank { "—" }}\n")
            append("Окно SMS: ${state.windowFrom}–${state.windowTo} ($window)\n")
            append("Шлюз на сервере: ${if (state.gatewayEnabled) "включён" else "выключен"}\n")
            append("Ожидает SMS: ${state.pending}; задач: ${state.tasks.size}; напоминаний: ${state.reminders.size}\n")
            append("Очередь: $outboxText")
        }
        store.putString(SecureStore.KEY_SERVER_STATUS, text)
        store.putString(SecureStore.KEY_LAST_PING, nowStamp())
        bump(store)
    }

    fun appendHistory(store: SecureStore, task: SmsTask, status: String, error: String) {
        val oldArray = try {
            JSONArray(store.getString(SecureStore.KEY_HISTORY_JSON, "[]"))
        } catch (_: Exception) {
            JSONArray()
        }
        val newArray = JSONArray()
        val entry = JSONObject()
            .put("time", nowStamp())
            .put("id", task.id)
            .put("phone", task.phone)
            .put("text", task.text)
            .put("status", status)
            .put("error", error)
        newArray.put(entry)
        var i = 0
        while (i < oldArray.length() && newArray.length() < 20) {
            val item = oldArray.opt(i)
            if (item != null) newArray.put(item)
            i++
        }
        store.putString(SecureStore.KEY_HISTORY_JSON, newArray.toString())
        bump(store)
    }

    private fun readPendingArray(store: SecureStore): JSONArray {
        val raw = store.getString(SecureStore.KEY_PENDING_RESULT, "")
        if (raw.isBlank()) return JSONArray()
        return try {
            val trimmed = raw.trim()
            if (trimmed.startsWith("[")) JSONArray(trimmed) else JSONArray().put(JSONObject(trimmed))
        } catch (_: Exception) {
            JSONArray()
        }
    }

    fun pendingResults(store: SecureStore): List<JSONObject> {
        val array = readPendingArray(store)
        val result = ArrayList<JSONObject>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            result.add(obj)
        }
        return result
    }

    fun appendPendingResult(store: SecureStore, id: Long, status: String, error: String) {
        val old = readPendingArray(store)
        val out = JSONArray()
        for (i in 0 until old.length()) {
            val obj = old.optJSONObject(i) ?: continue
            if (obj.optLong("id", 0L) == id) continue
            out.put(obj)
        }
        out.put(
            JSONObject()
                .put("id", id)
                .put("status", status)
                .put("error", error.take(300))
        )
        store.putString(SecureStore.KEY_PENDING_RESULT, out.toString())
        bump(store)
    }

    fun removePendingResult(store: SecureStore, id: Long) {
        val old = readPendingArray(store)
        val out = JSONArray()
        for (i in 0 until old.length()) {
            val obj = old.optJSONObject(i) ?: continue
            if (obj.optLong("id", 0L) == id) continue
            out.put(obj)
        }
        if (out.length() == 0) {
            store.remove(SecureStore.KEY_PENDING_RESULT)
        } else {
            store.putString(SecureStore.KEY_PENDING_RESULT, out.toString())
        }
        bump(store)
    }

    fun clearPendingResult(store: SecureStore) {
        store.remove(SecureStore.KEY_PENDING_RESULT)
        bump(store)
    }
}
