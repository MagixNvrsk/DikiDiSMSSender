package ru.magixnvrsk.dikidismssender

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SecureStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    private fun getKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    @Synchronized
    fun getString(key: String, default: String = ""): String {
        val raw = prefs.getString(key, null) ?: return default
        return try {
            val data = Base64.decode(raw, Base64.NO_WRAP)
            if (data.size < 13) return default
            val iv = data.copyOfRange(0, 12)
            val encrypted = data.copyOfRange(12, data.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        } catch (e: Exception) {
            Log.w("SecureStore", "Не удалось расшифровать значение (${e.javaClass.simpleName})")
            default
        }
    }

    @Synchronized
    fun putString(key: String, value: String) {
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getKey())
            val iv = cipher.iv
            val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            val combined = iv + encrypted
            prefs.edit().putString(key, Base64.encodeToString(combined, Base64.NO_WRAP)).apply()
        } catch (e: Exception) {
            Log.e("SecureStore", "Не удалось сохранить значение (${e.javaClass.simpleName})")
        }
    }

    fun getInt(key: String, default: Int): Int =
        getString(key, "").toIntOrNull() ?: default

    fun putInt(key: String, value: Int) = putString(key, value.toString())

    fun getBoolean(key: String, default: Boolean): Boolean {
        val raw = getString(key, "")
        return when (raw) {
            "1" -> true
            "0" -> false
            else -> default
        }
    }

    fun putBoolean(key: String, value: Boolean) = putString(key, if (value) "1" else "0")

    fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "ninail_sms_sender_prefs"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val PREFS_NAME = "secure_settings"

        const val KEY_URL = "server_url"
        const val KEY_TOKEN = "gateway_token"
        const val KEY_DEVICE = "device_name"
        const val KEY_INTERVAL = "poll_interval"
        const val KEY_AUTO_START = "auto_start"
        const val KEY_SERVICE_ENABLED = "service_enabled"

        const val KEY_STATUS = "status_text"
        const val KEY_SERVER_STATUS = "server_status"
        const val KEY_LAST_SYNC = "last_sync"
        const val KEY_LAST_PING = "last_ping"
        const val KEY_TASKS_JSON = "tasks_json"
        const val KEY_TASKS_SUPPORTED = "tasks_supported"
        const val KEY_TASKS_FETCHED = "tasks_fetched_at"
        const val KEY_HISTORY_JSON = "history_json"
        const val KEY_PENDING_RESULT = "pending_result"
        const val KEY_SERVER_OFFSET = "server_time_offset"
        const val KEY_VERSION = "state_version"
    }
}
