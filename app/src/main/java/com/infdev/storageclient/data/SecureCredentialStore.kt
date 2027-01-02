package com.infdev.storageclient.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** One server the app talks to. [name] is chosen on this phone only. */
data class ServerProfile(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String,
    val apiKey: String,
    val pin: String,
    val lanUrls: List<String> = emptyList(),
    val internetUrl: String = ""
)

/**
 * All paired servers, encrypted at rest with an Android Keystore key. The getters without an id
 * answer for the *active* server (or for [fixedId] when one is given), so networking code does
 * not need to know that there can be several.
 */
class SecureCredentialStore(context: Context, private val fixedId: String? = null) {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences = open(appContext)

    fun servers(): List<ServerProfile> = try {
        val a = JSONArray(prefs.getString(KEY_SERVERS, "[]"))
        List(a.length()) { fromJson(a.getJSONObject(it)) }
    } catch (e: Exception) {
        emptyList()
    }

    fun activeId(): String? {
        val all = servers()
        val saved = prefs.getString(KEY_ACTIVE, null)
        return if (all.any { it.id == saved }) saved else all.firstOrNull()?.id
    }

    fun setActive(id: String) = prefs.edit().putString(KEY_ACTIVE, id).apply()

    fun profile(): ServerProfile? {
        val id = fixedId ?: activeId()
        return servers().firstOrNull { it.id == id }
    }

    /** Servers whose photos the Gallery shows. Never empty while a server exists. */
    fun shownIds(): Set<String> {
        val ids = servers().map { it.id }.toSet()
        val saved = (prefs.getStringSet(KEY_SHOWN, null) ?: emptySet()).intersect(ids)
        return if (saved.isEmpty()) setOfNotNull(activeId()) else saved
    }

    fun setShownIds(ids: Set<String>) = prefs.edit().putStringSet(KEY_SHOWN, ids).apply()

    fun upsert(p: ServerProfile) {
        val all = servers().toMutableList()
        val i = all.indexOfFirst { it.id == p.id }
        if (i >= 0) all[i] = p else all.add(p)
        save(all)
    }

    fun remove(id: String) = save(servers().filter { it.id != id })

    /** Moves the address that just answered to the front, so the sync engine uses it too. */
    fun promoteLan(url: String): Boolean {
        val p = profile() ?: return false
        val clean = normalizeServerUrl(url) ?: return false
        val match = p.lanUrls.firstOrNull { normalizeServerUrl(it) == clean } ?: return false
        if (p.lanUrls.firstOrNull() == match) return false
        upsert(p.copy(lanUrls = listOf(match) + (p.lanUrls - match)))
        return true
    }

    fun isPaired(): Boolean = servers().isNotEmpty()
    fun getApiKey(): String? = profile()?.apiKey
    fun getLoginCode(): String? = profile()?.pin
    fun getLanBaseUrl(): String? = profile()?.lanUrls?.firstOrNull()
    fun getLanBaseUrls(): List<String> = profile()?.lanUrls.orEmpty()
    fun getRemoteBaseUrl(): String? = profile()?.internetUrl

    private fun save(all: List<ServerProfile>) {
        val a = JSONArray()
        all.forEach { a.put(toJson(it)) }
        prefs.edit().putString(KEY_SERVERS, a.toString()).apply()
    }

    private fun toJson(p: ServerProfile) = JSONObject()
        .put("id", p.id).put("name", p.name).put("key", p.apiKey).put("pin", p.pin)
        .put("lan", JSONArray(p.lanUrls)).put("net", p.internetUrl)

    private fun fromJson(o: JSONObject): ServerProfile {
        val lan = o.optJSONArray("lan") ?: JSONArray()
        return ServerProfile(
            id = o.getString("id"), name = o.optString("name", "Server"), apiKey = o.getString("key"),
            pin = o.getString("pin"), lanUrls = List(lan.length()) { lan.getString(it) },
            internetUrl = o.optString("net", "")
        )
    }

    companion object {
        private const val KEY_SERVERS = "servers_v4"
        private const val KEY_ACTIVE = "active_server"
        private const val KEY_SHOWN = "shown_servers"

        @Volatile private var cached: SharedPreferences? = null

        private fun open(context: Context): SharedPreferences = cached ?: synchronized(this) {
            cached ?: EncryptedSharedPreferences.create(
                context,
                "secure_credentials",
                MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            ).also { cached = it }
        }

        /** Reads the link inside the server's QR code (localstorage://connect?...). */
        fun parsePairingLink(text: String): ServerProfile? {
            val uri = try { Uri.parse(text.trim()) } catch (e: Exception) { return null }
            if (uri.scheme != "localstorage" || uri.host != "connect") return null
            val key = uri.getQueryParameter("k").orEmpty()
            val pin = uri.getQueryParameter("p").orEmpty()
            val lan = uri.getQueryParameters("lan").mapNotNull { normalizeServerUrl(it) }
            val net = normalizeServerUrl(uri.getQueryParameter("net")).orEmpty()
            if (key.isBlank() || pin.isBlank() || (lan.isEmpty() && net.isEmpty())) return null
            return ServerProfile(
                name = uri.getQueryParameter("n")?.takeIf { it.isNotBlank() } ?: "Server",
                apiKey = key, pin = pin, lanUrls = lan, internetUrl = net
            )
        }
    }
}
