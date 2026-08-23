package com.infdev.storageclient.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Stores the paired api_key and login_code encrypted at rest, using a key
 * held in the Android Keystore (hardware-backed on most devices).
 *
 * IMPORTANT: this storage is only ever READ after the user has passed a
 * BiometricPrompt check (see BiometricAuthHelper) - the encryption here
 * protects the data at rest, the fingerprint gate controls when the app
 * is willing to read it.
 */
class SecureCredentialStore(context: Context) {

    private val prefs: SharedPreferences

    init {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        prefs = EncryptedSharedPreferences.create(
            context,
            "secure_credentials",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun saveCredentials(apiKey: String, loginCode: String, lanBaseUrl: String, remoteBaseUrl: String) {
        prefs.edit()
            .putString(KEY_API_KEY, apiKey)
            .putString(KEY_LOGIN_CODE, loginCode)
            .putString(KEY_LAN_URL, lanBaseUrl)
            .putString(KEY_REMOTE_URL, remoteBaseUrl)
            .apply()
    }

    fun isPaired(): Boolean = prefs.contains(KEY_API_KEY)

    fun getApiKey(): String? = prefs.getString(KEY_API_KEY, null)
    fun getLoginCode(): String? = prefs.getString(KEY_LOGIN_CODE, null)
    fun getLanBaseUrl(): String? = prefs.getString(KEY_LAN_URL, null)
    fun getRemoteBaseUrl(): String? = prefs.getString(KEY_REMOTE_URL, null)

    /** Called from the Settings screen when the user updates their domain/tunnel URL. */
    fun updateRemoteUrl(url: String) {
        prefs.edit().putString(KEY_REMOTE_URL, url).apply()
    }

    fun updateApiKey(apiKey: String) {
        prefs.edit().putString(KEY_API_KEY, apiKey).apply()
    }

    fun updateLoginCode(loginCode: String) {
        prefs.edit().putString(KEY_LOGIN_CODE, loginCode).apply()
    }

    fun updateLanBaseUrl(url: String) {
        prefs.edit().putString(KEY_LAN_URL, url).apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val KEY_API_KEY = "api_key"
        private const val KEY_LOGIN_CODE = "login_code"
        private const val KEY_LAN_URL = "lan_base_url"
        private const val KEY_REMOTE_URL = "remote_base_url"
    }
}
