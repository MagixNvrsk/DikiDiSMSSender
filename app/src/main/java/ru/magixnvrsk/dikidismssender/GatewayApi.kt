package ru.magixnvrsk.dikidismssender

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class ApiException(val statusCode: Int, message: String) : Exception(message)

data class SmsTask(
    val id: Long,
    val phone: String,
    val text: String,
    val attempt: Int = 0,
    val status: String = "pending",
    val createdAt: String = "",
    val expiresAt: String = ""
)

data class PingInfo(
    val serverTime: String,
    val windowOpen: Boolean,
    val windowFrom: String,
    val windowTo: String,
    val pending: Int,
    val gatewayEnabled: Boolean,
    val outbox: Map<String, Int>
)

data class TasksInfo(
    val tasks: List<SmsTask>,
    val pending: Int,
    val outbox: Map<String, Int>
)

data class NextSmsResult(
    val sms: SmsTask?,
    val windowClosed: Boolean,
    val nextPollAfter: Int
)

object GatewayApi {
    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val READ_TIMEOUT_MS = 25_000

    fun normalizeBaseUrl(raw: String): String = raw.trim().trimEnd('/')

    fun isValidUrl(raw: String): Boolean {
        val value = normalizeBaseUrl(raw)
        if (!value.startsWith("http://") && !value.startsWith("https://")) return false
        return try {
            val url = URL(value)
            !url.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

    private fun requestJson(
        method: String,
        fullUrl: String,
        token: String,
        device: String,
        body: JSONObject? = null
    ): JSONObject {
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(fullUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                setRequestProperty("X-Gateway-Token", token)
                setRequestProperty("X-Device-Name", device)
                setRequestProperty("Accept", "application/json")
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    val bytes = body.toString().toByteArray(Charsets.UTF_8)
                    setFixedLengthStreamingMode(bytes.size)
                    outputStream.use { it.write(bytes) }
                }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                throw ApiException(code, "HTTP $code: ${text.take(300)}")
            }
            if (text.isBlank()) return JSONObject()
            return JSONObject(text)
        } catch (e: ApiException) {
            throw e
        } catch (e: Exception) {
            throw ApiException(0, e.message ?: e.javaClass.simpleName)
        } finally {
            connection?.disconnect()
        }
    }

    private fun parseOutbox(obj: JSONObject?): Map<String, Int> {
        val result = linkedMapOf<String, Int>()
        if (obj == null) return result
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            result[key] = obj.optInt(key, 0)
        }
        return result
    }

    private fun parseTask(obj: JSONObject, defaultStatus: String): SmsTask {
        val rawId = obj.opt("id")
        val id = when (rawId) {
            is Number -> rawId.toLong()
            is String -> rawId.toLongOrNull() ?: 0L
            else -> 0L
        }
        return SmsTask(
            id = id,
            phone = obj.optString("phone", "").trim(),
            text = obj.optString("text", ""),
            attempt = obj.optInt("attempt", obj.optInt("attempts", 0)),
            status = obj.optString("status", defaultStatus).ifBlank { defaultStatus },
            createdAt = obj.optString("created_at", ""),
            expiresAt = obj.optString("expires_at", "")
        )
    }

    fun ping(baseUrl: String, token: String, device: String): PingInfo {
        val url = "${normalizeBaseUrl(baseUrl)}/gateway/ping"
        val data = requestJson("GET", url, token, device)
        val window = data.optJSONObject("window")
        return PingInfo(
            serverTime = data.optString("time", ""),
            windowOpen = data.optBoolean("window_open", false),
            windowFrom = window?.optString("from", "09:00") ?: "09:00",
            windowTo = window?.optString("to", "19:00") ?: "19:00",
            pending = data.optInt("pending", 0),
            gatewayEnabled = data.optBoolean("gateway_enabled", false),
            outbox = parseOutbox(data.optJSONObject("outbox"))
        )
    }

    fun fetchTasks(baseUrl: String, token: String, device: String, limit: Int = 50): TasksInfo? {
        val url = "${normalizeBaseUrl(baseUrl)}/gateway/tasks?limit=${limit.coerceIn(1, 100)}"
        val data = try {
            requestJson("GET", url, token, device)
        } catch (e: ApiException) {
            if (e.statusCode == 404 || e.statusCode == 405) return null
            throw e
        }
        val array = data.optJSONArray("tasks") ?: return null
        val tasks = ArrayList<SmsTask>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            tasks.add(parseTask(obj, "pending"))
        }
        return TasksInfo(
            tasks = tasks,
            pending = data.optInt("pending", tasks.count { it.status == "pending" }),
            outbox = parseOutbox(data.optJSONObject("outbox"))
        )
    }

    fun takeNextSms(baseUrl: String, token: String, device: String): NextSmsResult {
        val url = "${normalizeBaseUrl(baseUrl)}/gateway/sms/next"
        val body = JSONObject().put("device", device)
        val data = requestJson("POST", url, token, device, body)
        val smsObj = data.optJSONObject("sms")
        val sms = smsObj?.let { parseTask(it, "taken") }
        return NextSmsResult(
            sms = sms,
            windowClosed = data.optBoolean("window_closed", false),
            nextPollAfter = data.optInt("next_poll_after", 300).coerceAtLeast(15)
        )
    }

    fun reportResult(
        baseUrl: String,
        token: String,
        device: String,
        outboxId: Long,
        status: String,
        error: String
    ): Boolean {
        val url = "${normalizeBaseUrl(baseUrl)}/gateway/sms/result"
        val body = JSONObject()
            .put("id", outboxId)
            .put("status", status)
            .put("error", error.take(300))
            .put("device", device)
        val data = requestJson("POST", url, token, device, body)
        return data.optBoolean("ok", false)
    }
}
