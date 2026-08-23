package com.infdev.storageclient.data

import android.app.KeyguardManager
import android.content.Context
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
 *
 * IMPORTANT crash-safety note: combining BIOMETRIC_STRONG with
 * DEVICE_CREDENTIAL in setAllowedAuthenticators() is only valid when the
 * device actually HAS a secure lock screen (PIN/pattern/password) set up.
 * On a device with no secure lock screen at all, requesting that
 * combination throws IllegalArgumentException at prompt-build time on
 * several OEM skins - this was the cause of the post-login crash. The fix
 * below checks KeyguardManager.isDeviceSecure() first and only offers the
 * device-credential fallback when it's genuinely available; otherwise it
 * uses biometric-only with a plain Cancel button, and everything is
 * wrapped in a try/catch that reports failure through onError instead of
 * letting any platform quirk crash the app.
 */
class BiometricAuthHelper(private val activity: FragmentActivity) {

    fun authenticate(
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        try {
            // Guard against calling into FragmentManager (which BiometricPrompt
            // relies on internally) while the Activity is mid-lifecycle-transition -
            // a known source of crashes that a plain try/catch around
            // authenticate() alone doesn't always cover, since FragmentManager
            // can throw from a posted transaction rather than synchronously here.
            if (activity.isFinishing || activity.isDestroyed) {
                onError("App is closing - try again.")
                return
            }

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

            val keyguardManager = activity.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            val deviceHasSecureLock = keyguardManager?.isDeviceSecure == true

            val promptInfoBuilder = BiometricPrompt.PromptInfo.Builder()
                .setTitle("unlock with biometric")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && deviceHasSecureLock) {
                // Safe to combine: the device genuinely has a PIN/pattern/password
                // to fall back to, so this authenticator combination is valid.
                // setNegativeButtonText() must NOT be set in this mode - the
                // system supplies its own "Use PIN" / cancel affordance.
                promptInfoBuilder.setAllowedAuthenticators(
                    BiometricManager.Authenticators.BIOMETRIC_STRONG or
                        BiometricManager.Authenticators.DEVICE_CREDENTIAL
                )
            } else {
                // No secure lock screen available (or pre-API 30) - biometric-only
                // with a plain Cancel button, which is always a valid combination.
                promptInfoBuilder
                    .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                    .setNegativeButtonText("Cancel")
            }

            prompt.authenticate(promptInfoBuilder.build())
        } catch (t: Throwable) {
            // Deliberately catches Throwable, not just Exception: a version
            // mismatch between androidx.biometric and androidx.fragment can
            // surface as a NoSuchMethodError/AbstractMethodError/LinkageError,
            // which are Errors, not Exceptions - a narrower catch would miss
            // them entirely and the app would still crash.
            onError(t.message ?: "Biometric authentication is unavailable on this device.")
        }
    }

    companion object {
        fun isBiometricAvailable(activity: FragmentActivity): Boolean {
            return try {
                val manager = BiometricManager.from(activity)
                manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
                    BiometricManager.BIOMETRIC_SUCCESS
            } catch (t: Throwable) {
                false
            }
        }
    }
}
