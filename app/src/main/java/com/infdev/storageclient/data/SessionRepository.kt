package com.infdev.storageclient.data

class SessionRepository(
    private val credentialStore: SecureCredentialStore,
    private val networkClient: NetworkClient
) {
    private var sessionToken: String? = null

    /** True when the last login failed only because the server could not be reached (not bad credentials). */
    @Volatile var lastFailureWasOffline: Boolean = false
        private set

    /**
     * Logs in using the stored api_key + login_code (only ever called after
     * a successful biometric check) and caches the session token in memory
     * for the rest of the app session. Never persisted to disk.
     */
    suspend fun login(): Result<Unit> {
        val apiKey = credentialStore.getApiKey()
        val loginCode = credentialStore.getLoginCode()

        if (apiKey == null || loginCode == null) {
            return Result.failure(IllegalStateException("Not paired yet - set up credentials first."))
        }

        return try {
            val api = networkClient.getWorkingApi()
            val response = api.login(LoginRequest(apiKey, loginCode))
            lastFailureWasOffline = false
            if (response.isSuccessful && response.body() != null) {
                sessionToken = response.body()!!.access_token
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

    fun getBearerToken(): String? = sessionToken?.let { "Bearer $it" }

    fun isLoggedIn(): Boolean = sessionToken != null

    fun logout() {
        sessionToken = null
    }
}
