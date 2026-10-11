package com.ycna.pan123

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONObject

/**
 * 登录令牌与小量账号信息的本地存储。
 * 优先使用 Android Keystore 支撑的 EncryptedSharedPreferences；不可用时回退到普通私有偏好。
 */
class TokenStore(context: Context) {
    private val prefs: SharedPreferences = runCatching {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "pan123_auth",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }.getOrElse {
        context.getSharedPreferences("pan123_auth_fallback", Context.MODE_PRIVATE)
    }

    var token: String?
        get() = prefs.getString(KEY_TOKEN, null)
        set(value) = prefs.edit().putString(KEY_TOKEN, value).apply()

    var account: String?
        get() = prefs.getString(KEY_ACCOUNT, null)
        set(value) = prefs.edit().putString(KEY_ACCOUNT, value).apply()

    var nickname: String?
        get() = prefs.getString(KEY_NICKNAME, null)
        set(value) = prefs.edit().putString(KEY_NICKNAME, value).apply()

    var avatar: String?
        get() = prefs.getString(KEY_AVATAR, null)
        set(value) = prefs.edit().putString(KEY_AVATAR, value).apply()

    fun clear() {
        prefs.edit().clear().apply()
    }

    fun isValidToken(value: String?): Boolean {
        if (value.isNullOrBlank()) return false
        return try {
            val payload = value.split('.').getOrNull(1) ?: return true
            val decoded = Base64.decode(
                payload,
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
            )
            val exp = JSONObject(String(decoded, Charsets.UTF_8)).optLong("exp", 0L)
            exp <= 0L || exp * 1000L > System.currentTimeMillis() + 60_000L
        } catch (_: Exception) {
            true
        }
    }

    private companion object {
        const val KEY_TOKEN = "token"
        const val KEY_ACCOUNT = "account"
        const val KEY_NICKNAME = "nickname"
        const val KEY_AVATAR = "avatar"
    }
}
