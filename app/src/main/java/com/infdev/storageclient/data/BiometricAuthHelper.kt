package com.infdev.storageclient.data

import android.app.KeyguardManager
import android.content.Context
import androidx.biometric.BiometricManager.Authenticators
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * Face, fingerprint or the phone's screen lock gate access to the stored credentials.
 *
 * Crash-safety: DEVICE_CREDENTIAL is only requested when the phone really has a screen lock, and
 * everything is wrapped so that a platform quirk is reported through onError instead of crashing.
 */
class BiometricAuthHelper(private val activity: FragmentActivity) {

    private var showing = false

    /**
     * [passwordOnly] asks for the screen-lock PIN, pattern or password instead of face/fingerprint
     * (before Android 11 the system offers both in one prompt).
     */
    fun authenticate(passwordOnly: Boolean = false, onSuccess: () -> Unit, onError: (String) -> Unit) {
        try {
            if (showing) return
            if (activity.isFinishing || activity.isDestroyed) {
                onError("App is closing - try again.")
                return
            }
            val callback = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    showing = false
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    showing = false
                    onError(errString.toString())
                }
            }
            val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback)
            val secure = (activity.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isDeviceSecure == true
            val info = BiometricPrompt.PromptInfo.Builder().setTitle("Unlock localStorage")
            if (secure) {
                val allowed = if (passwordOnly && android.os.Build.VERSION.SDK_INT >= 30) {
                    Authenticators.DEVICE_CREDENTIAL
                } else {
                    // "Weak" includes the face unlock most phones have.
                    Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL
                }
                info.setAllowedAuthenticators(allowed)
            } else {
                info.setAllowedAuthenticators(Authenticators.BIOMETRIC_WEAK).setNegativeButtonText("Cancel")
            }
            showing = true
            prompt.authenticate(info.build())
        } catch (t: Throwable) {
            showing = false
            onError(t.message ?: "Authentication is unavailable on this device.")
        }
    }
}
