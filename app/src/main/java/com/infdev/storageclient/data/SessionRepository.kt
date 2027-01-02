package com.infdev.storageclient.data

class SessionRepository(
    private val credentialStore: SecureCredentialStore,
    private val networkClient: NetworkClient
) {
    // One token per server, so switching servers never sends the wrong one.
    private val tokens = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** True when the last login failed only because the server could not be reached (not bad credentials). */
    @Volatile var lastFailureWasOffline: Boolean = false
        private set

    /**
     * Logs in using the stored api_key + login_code (only ever called after
     * a successful biometric check) and caches the session token in memory
     * for the rest of the app session. Never persisted to disk.
     */
    suspend fun login(): Result<Unit> {
        val server = credentialStore.profile()
        val apiKey = server?.apiKey
        val loginCode = server?.pin

        if (server == null || apiKey == null || loginCode == null) {
            return Result.failure(IllegalStateException("Not paired yet - set up credentials first."))
        }

        return try {
            val api = networkClient.getWorkingApi()
            val response = api.login(LoginRequest(apiKey, loginCode))
            lastFailureWasOffline = false
            if (response.isSuccessful && response.body() != null) {
                tokens[server.id] = response.body()!!.access_token
                Result.success(Unit)
            } else {
                Result.failure(Exception("Login failed: ${response.code()} ${response.errorBody()?.string()}"))
            }
        } catch (e: Exception) {
            // Unreachable server / DNS / timeout / probe failure => offline, not a credentials problem.
            lastFailureWasOffline = e is java.io.IOException || e is IllegalStateException || e is IllegalArgumentException
            Result.failure(e)
        }
    }

    fun serverId(): String? = credentialStore.profile()?.id

    fun getBearerToken(): String? = credentialStore.profile()?.let { tokens[it.id] }?.let { "Bearer $it" }

    fun isLoggedIn(): Boolean = getBearerToken() != null

    /** Forget the current server's token (after a 401, or when its details change). */
    fun expire() {
        credentialStore.profile()?.let { tokens.remove(it.id) }
    }

    fun logout() {
        tokens.clear()
    }
}
