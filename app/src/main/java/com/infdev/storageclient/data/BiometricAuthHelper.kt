package com.infdev.storageclient.data

import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * Wraps BiometricPrompt so a fingerprint/face check gates access to the
 * stored credentials, with an automatic fallback to the device's own
 * screen lock (PIN/pattern/password) if biometric hardware is unavailable
 * or fails. The fingerprint/PIN itself never leaves the phone - a
 * successful prompt just unlocks permission to read from
 * SecureCredentialStore.
 */
class BiometricAuthHelper(private val activity: FragmentActivity) {

    fun authenticate(
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        val executor = ContextCompat.getMainExecutor(activity)

        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                onError(errString.toString())
            }

            override fun onAuthenticationFailed() {
                // Called on a single failed attempt (e.g. wrong finger) - the
                // prompt stays open for retries, so no action needed here.
            }
        }

        val prompt = BiometricPrompt(activity, executor, callback)

        // BIOMETRIC_STRONG or DEVICE_CREDENTIAL means: try biometric first,
        // and if it's unavailable/not enrolled, the system prompt itself
        // offers PIN/pattern/password as a fallback - no extra code needed
        // beyond setting both flags. Note: setNegativeButtonText() can't be
        // combined with DEVICE_CREDENTIAL (the system supplies its own
        // "Use PIN" / cancel affordance in that mode).
        val promptInfoBuilder = BiometricPrompt.PromptInfo.Builder()
            .setTitle("unlock with biometric")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            promptInfoBuilder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
        } else {
            // DEVICE_CREDENTIAL as a combined flag needs API 30+; on older
            // versions, fall back to a plain negative button and let
            // onAuthenticationError surface the "not available" case.
            promptInfoBuilder
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                .setNegativeButtonText("Cancel")
        }

        prompt.authenticate(promptInfoBuilder.build())
    }

    companion object {
        fun isBiometricAvailable(activity: FragmentActivity): Boolean {
            val manager = BiometricManager.from(activity)
            return manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
                BiometricManager.BIOMETRIC_SUCCESS
        }
    }
}
