package com.infdev.storageclient.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

enum class ConnectionType { LOCAL_WIFI, INTERNET, OFFLINE }

/**
 * Holds two Retrofit clients - one for the LAN address, one for the
 * internet (Cloudflare Tunnel) address - and picks whichever actually
 * responds. LAN is tried first since it's faster and doesn't need
 * internet at all; if it doesn't answer within a short timeout (e.g.
 * you're out of the house), it falls back to the internet URL. If neither
 * responds, connectionType flips to OFFLINE so the UI can show a clear
 * "server is offline" banner instead of silently failing requests.
 *
 * Both URLs are read from SecureCredentialStore, so they can be
 * reconfigured any time from Settings without a rebuild.
 */
class NetworkClient(private val credentialStore: SecureCredentialStore) {

    // Short timeout for the LAN probe - if it's not on the same network,
    // this should fail fast rather than hang.
    private val lanProbeClient = OkHttpClient.Builder()
        .connectTimeout(1500, TimeUnit.MILLISECONDS)
        .readTimeout(1500, TimeUnit.MILLISECONDS)
        .build()

    // Slightly longer probe timeout for the internet path - tunnels/mobile
    // data can be a bit slower to establish than pure LAN.
    private val internetProbeClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .build()

    // Normal timeouts for actual requests once a working base URL is picked.
    private val requestClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    // Exposed so the UI can show "Connected via Local WiFi" / "Connected via
    // Internet" / "Server is offline, waiting for response" under the header.
    private val _connectionType = MutableStateFlow<ConnectionType?>(null)
    val connectionType: StateFlow<ConnectionType?> = _connectionType.asStateFlow()

    private fun normalizeUrl(raw: String?): String? = normalizeServerUrl(raw)

    private fun buildApi(baseUrl: String, client: OkHttpClient): StorageApi {
        val normalized = if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"
        return Retrofit.Builder()
            .baseUrl(normalized)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(StorageApi::class.java)
    }

    /**
     * Returns a working StorageApi instance, preferring LAN. Throws if
     * neither the LAN nor the remote URL responds (e.g. no configuration
     * saved yet, or both are unreachable) - callers should catch this and
     * treat it as "server offline" rather than a hard error.
     */
    suspend fun getWorkingApi(): StorageApi {
        val remoteUrl = normalizeUrl(credentialStore.getRemoteBaseUrl())

        // A server can have several home addresses (Ethernet, Wi-Fi...): take the first that answers.
        for (lanUrl in credentialStore.getLanBaseUrls().mapNotNull { normalizeUrl(it) }) {
            val reachable = try {
                buildApi(lanUrl, lanProbeClient).health().isSuccessful
            } catch (e: Exception) {
                false
            }
            if (reachable) {
                _connectionType.value = ConnectionType.LOCAL_WIFI
                credentialStore.promoteLan(lanUrl)
                // Rebuild with normal timeouts now that we know it's reachable.
                return buildApi(lanUrl, requestClient)
            }
        }

        if (remoteUrl != null) {
            val remoteApi = buildApi(remoteUrl, internetProbeClient)
            val reachable = try {
                remoteApi.health().isSuccessful
            } catch (e: Exception) {
                false
            }
            if (reachable) {
                _connectionType.value = ConnectionType.INTERNET
                return buildApi(remoteUrl, requestClient)
            }
        }

        _connectionType.value = ConnectionType.OFFLINE
        throw IllegalStateException("Server is offline, waiting for response")
    }

    /** Lightweight check used by pull-to-refresh / tab-switch quick sync - doesn't throw, just updates state. */
    suspend fun refreshConnectionStatus() {
        try {
            getWorkingApi()
        } catch (e: Exception) {
            // connectionType already set to OFFLINE inside getWorkingApi()
        }
    }
}

/**
 * Cleans a user-entered address. Returns null for blank/invalid input so it is simply skipped
 * (a blank field used to become "/" and crash Retrofit with "Expected URL scheme 'http' or
 * 'https' but no scheme was found for /"). A missing scheme is filled in: plain http for
 * IPs, localhost, ports and *.local / *.ts.net style private names, https otherwise.
 */
fun normalizeServerUrl(raw: String?): String? {
    var u = raw?.trim().orEmpty().trimEnd('/')
    if (u.isEmpty()) return null
    if (!u.startsWith("http://", true) && !u.startsWith("https://", true)) {
        val host = u.substringBefore('/').substringBefore(':')
        val plain = u.substringBefore('/').contains(':') ||
            host.matches(Regex("""\d{1,3}(\.\d{1,3}){3}""")) ||
            host == "localhost" || host.endsWith(".local") || host.endsWith(".ts.net")
        u = (if (plain) "http://" else "https://") + u
    }
    return if (u.toHttpUrlOrNull() != null) "$u/" else null
}
