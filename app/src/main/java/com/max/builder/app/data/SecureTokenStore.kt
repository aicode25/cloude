package com.max.builder.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Stores the GitHub Personal Access Token encrypted at rest via the Android
 * Keystore. The token never leaves the device except in the Authorization
 * header of requests the user's own device makes directly to api.github.com,
 * and it is never written to logs.
 */
class SecureTokenStore private constructor(context: Context) {

    private val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        EncryptedSharedPreferences.create(
            context,
            "max_apk_builder_secure",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun saveToken(token: String) {
        prefs.edit().putString(KEY_TOKEN, token).apply()
    }

    fun getToken(): String? = prefs.getString(KEY_TOKEN, null)

    fun clearToken() {
        prefs.edit().remove(KEY_TOKEN).remove(KEY_USER_LOGIN).apply()
    }

    fun saveVerifiedUser(login: String) {
        prefs.edit().putString(KEY_USER_LOGIN, login).apply()
    }

    fun getVerifiedUser(): String? = prefs.getString(KEY_USER_LOGIN, null)

    companion object {
        @Volatile
        private var instance: SecureTokenStore? = null

        /** One shared instance, so the (slow) Keystore setup happens only once per process. */
        fun get(context: Context): SecureTokenStore =
            instance ?: synchronized(this) {
                instance ?: SecureTokenStore(context.applicationContext).also { instance = it }
            }

        /** Touches the encrypted prefs on a background thread so the first screen never waits for the Keystore. */
        fun warmUp(context: Context) {
            Thread { runCatching { get(context).getVerifiedUser() } }.apply { isDaemon = true }.start()
        }

        private const val KEY_TOKEN = "gh_token"
        private const val KEY_USER_LOGIN = "gh_user_login"
    }
}
