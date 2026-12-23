package ru.magixnvrsk.dikidismssender

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray

class MainActivity : Activity() {
    private lateinit var store: SecureStore
    private lateinit var urlInput: EditText
    private lateinit var tokenInput: EditText
    private lateinit var deviceInput: EditText
    private lateinit var intervalInput: EditText
    private lateinit var stateView: TextView
    private lateinit var serverView: TextView
    private lateinit var tasksContainer: LinearLayout
    private lateinit var historyContainer: LinearLayout

    private val handler = Handler(Looper.getMainLooper())
    private var lastVersion = -1
    private var firstRender = true
    private var pendingPermissionAction: (() -> Unit)? = null
    private var pendingSmsRequired = false

    private val refreshRunnable = object : Runnable {
        override fun run() {
            refreshState()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = SecureStore(this)
        setContentView(buildUi())
        loadSettings()
    }

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(refreshRunnable)
        handler.post(refreshRunnable)
    }

    override fun onPause() {
        handler.removeCallbacks(refreshRunnable)
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun defaultDeviceName(): String {
        val model = (Build.MODEL ?: "").trim().replace(Regex("[^A-Za-z0-9._-]"), "-").take(40)
        return if (model.isBlank()) "android-phone" else "android-$model"
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    private fun sectionTitle(text: String): TextView {
        val tv = TextView(this)
        tv.text = text
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        tv.setTypeface(null, Typeface.BOLD)
        tv.setTextColor(Color.rgb(21, 101, 192))
        tv.setPadding(0, dp(18), 0, dp(2))
        return tv
    }

    private fun makeInput(inputType: Int): EditText {
        val edit = EditText(this)
        edit.inputType = inputType
        edit.setSingleLine(true)
        edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        edit.setTextColor(Color.rgb(25, 25, 25))
        edit.setBackgroundColor(Color.WHITE)
        edit.setPadding(dp(10), dp(8), dp(10), dp(8))
        return edit
    }

    private fun addField(parent: LinearLayout, label: String, input: EditText) {
        val tv = TextView(this)
        tv.text = label
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        tv.setTextColor(Color.rgb(75, 75, 75))
        parent.addView(tv, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })
        parent.addView(input, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(2) })
    }

    private fun makeButton(text: String, onClick: () -> Unit): Button {
        val button = Button(this)
        button.text = text
        button.isAllCaps = false
        button.setOnClickListener { onClick() }
        return button
    }

    private fun addButtonRow(parent: LinearLayout, vararg buttons: Button) {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.weightSum = buttons.size.toFloat()
        for (button in buttons) {
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            lp.setMargins(dp(2), dp(4), dp(2), dp(4))
            row.addView(button, lp)
        }
        parent.addView(row, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
    }

    private fun addFullButton(parent: LinearLayout, button: Button) {
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.setMargins(dp(2), dp(4), dp(2), dp(4))
        parent.addView(button, lp)
    }

    private fun buildUi(): View {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(16), dp(16), dp(24))
        root.setBackgroundColor(Color.rgb(245, 247, 250))

        val title = TextView(this)
        title.text = "NiNail SMS-шлюз"
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
        title.setTypeface(null, Typeface.BOLD)
        title.setTextColor(Color.rgb(20, 20, 20))
        root.addView(title)

        val subtitle = TextView(this)
        subtitle.text = "Отправка SMS из очереди NiNail по планировщику"
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        subtitle.setTextColor(Color.rgb(90, 90, 90))
        root.addView(subtitle)

        stateView = TextView(this)
        stateView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        stateView.setTextColor(Color.rgb(30, 30, 30))
        stateView.setBackgroundColor(Color.WHITE)
        stateView.setPadding(dp(12), dp(10), dp(12), dp(10))
        stateView.setLineSpacing(0f, 1.15f)
        root.addView(stateView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })

        serverView = TextView(this)
        serverView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        serverView.setTextColor(Color.rgb(45, 45, 45))
        serverView.setBackgroundColor(Color.WHITE)
        serverView.setPadding(dp(12), dp(10), dp(12), dp(10))
        serverView.setLineSpacing(0f, 1.15f)
        root.addView(serverView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        root.addView(sectionTitle("Подключение"))
        urlInput = makeInput(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        tokenInput = makeInput(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        deviceInput = makeInput(InputType.TYPE_CLASS_TEXT)
        intervalInput = makeInput(InputType.TYPE_CLASS_NUMBER)
        addField(root, "Адрес сервера (http:// или https://)", urlInput)
        addField(root, "Токен шлюза (X-Gateway-Token)", tokenInput)
        addField(root, "Имя устройства для сервера", deviceInput)
        addField(root, "Интервал опроса, секунд (15–3600)", intervalInput)
        addFullButton(root, makeButton("💾 Сохранить и проверить связь") { saveAndTest() })

        root.addView(sectionTitle("Служба"))
        addButtonRow(
            root,
            makeButton("▶ Запустить службу") { startGateway() },
            makeButton("■ Остановить") { stopGateway() }
        )
        addFullButton(root, makeButton("🔋 Разрешить работу в фоне (батарея)") {
            requestIgnoreBatteryOptimizations()
        })
        addFullButton(root, makeButton("⚙ Настройки приложения") { openAppSettings() })

        root.addView(sectionTitle("Задачи планировщика"))
        addButtonRow(
            root,
            makeButton("🔄 Синхронизировать") { syncNow() },
            makeButton("▶ Выполнить сейчас") { executeNow() }
        )
        tasksContainer = LinearLayout(this)
        tasksContainer.orientation = LinearLayout.VERTICAL
        root.addView(tasksContainer, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        root.addView(sectionTitle("Последние выполнения"))
        historyContainer = LinearLayout(this)
        historyContainer.orientation = LinearLayout.VERTICAL
        root.addView(historyContainer, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        val help = TextView(this)
        help.text = "Приложение работает как foreground-сервис и опрашивает шлюз NiNail. " +
            "Для стабильной работы разрешите отправку SMS и уведомления, отключите оптимизацию батареи " +
            "и при возможности разрешите автозапуск в настройках телефона. Токен хранится в зашифрованном виде."
        help.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        help.setTextColor(Color.rgb(100, 100, 100))
        help.setLineSpacing(0f, 1.15f)
        root.addView(help, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(18) })

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(Color.rgb(245, 247, 250))
        scroll.addView(root)
        return scroll
    }

    private fun loadSettings() {
        urlInput.setText(store.getString(SecureStore.KEY_URL, DEFAULT_SERVER_URL))
        tokenInput.setText(store.getString(SecureStore.KEY_TOKEN, ""))
        deviceInput.setText(store.getString(SecureStore.KEY_DEVICE, defaultDeviceName()))
        intervalInput.setText(store.getInt(SecureStore.KEY_INTERVAL, 300).toString())
    }

    private fun saveSettings(showToast: Boolean): Boolean {
        val rawUrl = urlInput.text.toString().trim()
        if (!GatewayApi.isValidUrl(rawUrl)) {
            toast("URL должен начинаться с http:// или https://")
            return false
        }
        val token = tokenInput.text.toString().trim()
        if (token.isBlank()) {
            toast("Укажите токен шлюза")
            return false
        }
        val device = deviceInput.text.toString().trim().ifBlank { defaultDeviceName() }
        val interval = intervalInput.text.toString().trim().toIntOrNull()?.coerceIn(15, 3600) ?: 300
        store.putString(SecureStore.KEY_URL, GatewayApi.normalizeBaseUrl(rawUrl))
        store.putString(SecureStore.KEY_TOKEN, token)
        store.putString(SecureStore.KEY_DEVICE, device)
        store.putInt(SecureStore.KEY_INTERVAL, interval)
        intervalInput.setText(interval.toString())
        if (showToast) {
            val warning = if (rawUrl.startsWith("http://")) " (HTTP; для защиты лучше HTTPS)" else ""
            toast("Настройки сохранены$warning")
        }
        return true
    }

    private fun saveAndTest() {
        if (!saveSettings(true)) return
        GatewayState.setStatus(store, "Проверка подключения...")
        refreshState()
        ensurePermissions(false) {
            GatewayService.sendAction(this, GatewayService.ACTION_SYNC_NOW)
            toast("Проверка запущена")
        }
    }

    private fun syncNow() {
        if (!saveSettings(false)) return
        GatewayState.setStatus(store, "Синхронизация...")
        refreshState()
        ensurePermissions(false) {
            GatewayService.sendAction(this, GatewayService.ACTION_SYNC_NOW)
        }
    }

    private fun executeNow() {
        if (!saveSettings(false)) return
        ensurePermissions(true) {
            GatewayState.setStatus(store, "Выполнение следующей задачи...")
            refreshState()
            GatewayService.sendAction(this, GatewayService.ACTION_EXECUTE_NEXT)
        }
    }

    private fun startGateway() {
        if (!saveSettings(false)) return
        ensurePermissions(true) {
            store.putBoolean(SecureStore.KEY_SERVICE_ENABLED, true)
            GatewayState.setStatus(store, "Запуск службы...")
            refreshState()
            GatewayService.sendAction(this, GatewayService.ACTION_START)
            toast("Служба запущена")
        }
    }

    private fun stopGateway() {
        store.putBoolean(SecureStore.KEY_SERVICE_ENABLED, false)
        GatewayService.sendAction(this, GatewayService.ACTION_STOP)
        toast("Служба остановлена")
        refreshState()
    }

    private fun ensurePermissions(requireSms: Boolean, onGranted: () -> Unit) {
        val needed = ArrayList<String>()
        if (requireSms && checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.SEND_SMS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (needed.isEmpty()) {
            onGranted()
            return
        }
        pendingPermissionAction = onGranted
        pendingSmsRequired = requireSms
        requestPermissions(needed.toTypedArray(), REQUEST_PERMISSIONS)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_PERMISSIONS) return
        val action = pendingPermissionAction
        pendingPermissionAction = null
        if (action == null) return
        val smsGranted =
            checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
        if (pendingSmsRequired && !smsGranted) {
            toast("Без разрешения на отправку SMS работа невозможна")
            return
        }
        action()
    }

    private fun requestIgnoreBatteryOptimizations() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            toast("Оптимизация батареи уже отключена для приложения")
            return
        }
        try {
            startActivity(Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:$packageName")
            ))
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                toast("Откройте настройки батареи вручную")
            }
        }
    }

    private fun openAppSettings() {
        try {
            startActivity(Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName")
            ))
        } catch (_: Exception) {
            toast("Не удалось открыть настройки приложения")
        }
    }

    private fun statusLabel(status: String): String = when (status.lowercase()) {
        "scheduled" -> "запланировано"
        "pending" -> "ожидает"
        "queued" -> "в очереди"
        "taken" -> "выполняется"
        "sent" -> "отправлено"
        "failed" -> "ошибка"
        "cancelled" -> "отменена"
        "delivered" -> "доставлено"
        else -> status.ifBlank { "—" }
    }

    private fun addNote(container: LinearLayout, text: String) {
        val tv = TextView(this)
        tv.text = text
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        tv.setTextColor(Color.rgb(100, 100, 100))
        tv.setPadding(dp(4), dp(8), dp(4), dp(8))
        container.addView(tv, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
    }

    private fun renderTasks() {
        tasksContainer.removeAllViews()
        val supported = store.getBoolean(SecureStore.KEY_TASKS_SUPPORTED, true)
        val array = try {
            JSONArray(store.getString(SecureStore.KEY_TASKS_JSON, "[]"))
        } catch (_: Exception) {
            JSONArray()
        }
        if (array.length() == 0) {
            addNote(
                tasksContainer,
                if (supported) "Очередь задач пуста." else
                    "Сервер не поддерживает список задач (/gateway/tasks). Доступны статус очереди и кнопка выполнения."
            )
            return
        }
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optLong("id", 0L)
            val taskType = obj.optString("task_type", "outbox")
            val notificationId = obj.optLong("notification_id", 0L)
            val phone = obj.optString("phone", "").ifBlank { "—" }
            val text = obj.optString("text", "").take(500)
            val status = statusLabel(obj.optString("status", "pending"))
            val attempt = obj.optInt("attempt", 0)
            val scheduledAt = obj.optString("scheduled_at", "")
            val kind = obj.optString("kind", "")
            val tv = TextView(this)
            tv.text = buildString {
                if (taskType == "reminder" || (id == 0L && notificationId > 0L)) {
                    append("Напоминание #$notificationId · $phone · $status")
                    if (scheduledAt.isNotBlank()) append(" · $scheduledAt")
                    if (kind.isNotBlank()) append(" · $kind")
                } else {
                    append("#$id · $phone · $status")
                    if (attempt > 0) append(" · попытка $attempt")
                    if (scheduledAt.isNotBlank()) append(" · $scheduledAt")
                }
                append("\n")
                append(text)
            }
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            tv.setTextColor(Color.rgb(30, 30, 30))
            tv.setPadding(dp(10), dp(8), dp(10), dp(8))
            tv.setBackgroundColor(Color.WHITE)
            tv.setLineSpacing(0f, 1.15f)
            tasksContainer.addView(tv, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) })
        }
    }

    private fun renderHistory() {
        historyContainer.removeAllViews()
        val array = try {
            JSONArray(store.getString(SecureStore.KEY_HISTORY_JSON, "[]"))
        } catch (_: Exception) {
            JSONArray()
        }
        if (array.length() == 0) {
            addNote(historyContainer, "Пока нет выполненных задач.")
            return
        }
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val time = obj.optString("time", "")
            val id = obj.optLong("id", 0L)
            val phone = obj.optString("phone", "").ifBlank { "—" }
            val status = statusLabel(obj.optString("status", ""))
            val error = obj.optString("error", "")
            val tv = TextView(this)
            tv.text = "$time · #$id → $phone: $status" + if (error.isNotBlank()) "\n$error" else ""
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            tv.setTextColor(Color.rgb(45, 45, 45))
            tv.setPadding(dp(10), dp(7), dp(10), dp(7))
            tv.setBackgroundColor(Color.WHITE)
            historyContainer.addView(tv, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(5) })
        }
    }

    private fun refreshState() {
        val running = GatewayService.isRunning
        val desired = store.getBoolean(SecureStore.KEY_SERVICE_ENABLED, false)
        val serviceText = when {
            running -> "работает"
            desired -> "остановлена / запускается"
            else -> "остановлена"
        }
        val status = store.getString(SecureStore.KEY_STATUS, "Готово к настройке").ifBlank { "—" }
        val lastSync = store.getString(SecureStore.KEY_LAST_SYNC, "—").ifBlank { "—" }
        stateView.text = "Служба: $serviceText\nПоследняя синхронизация: $lastSync\n$status"
        val server = store.getString(SecureStore.KEY_SERVER_STATUS, "").trim()
        serverView.text = if (server.isBlank()) "Статус сервера: ещё не запрашивался" else server
        val version = store.getInt(SecureStore.KEY_VERSION, 0)
        if (firstRender || version != lastVersion) {
            firstRender = false
            lastVersion = version
            renderTasks()
            renderHistory()
        }
    }

    companion object {
        private const val REQUEST_PERMISSIONS = 100
        private const val DEFAULT_SERVER_URL = "http://195.209.219.29:8088"
    }
}
