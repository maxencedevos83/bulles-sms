package app.bulles.sms.security

import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.bulles.sms.data.Settings

/**
 * Verrouillage de l'app par empreinte, visage ou code de l'appareil.
 * L'app se reverrouille après 30 secondes en arrière-plan.
 */
object AppLock {
    private const val RELOCK_AFTER_MS = 30_000L

    var unlocked by mutableStateOf(true)
        private set

    @Volatile
    var isForeground = false
        private set

    @Volatile
    var visibleThreadKey: String? = null

    private var backgroundSince = 0L
    private lateinit var settings: Settings

    fun init(context: Context) {
        settings = Settings(context)
        unlocked = !settings.lockEnabled
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                isForeground = true
                if (settings.lockEnabled && SystemClock.elapsedRealtime() - backgroundSince > RELOCK_AFTER_MS) {
                    unlocked = false
                }
            }

            override fun onStop(owner: LifecycleOwner) {
                isForeground = false
                backgroundSince = SystemClock.elapsedRealtime()
            }
        })
    }

    private val authenticators =
        if (Build.VERSION.SDK_INT >= 30) BIOMETRIC_STRONG or DEVICE_CREDENTIAL
        else BIOMETRIC_WEAK or DEVICE_CREDENTIAL

    /** Vrai si l'appareil a un code, schéma, empreinte ou visage configuré. */
    fun isAvailable(context: Context) =
        BiometricManager.from(context).canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS

    fun authenticate(activity: FragmentActivity, title: String, onSuccess: () -> Unit) {
        if (!isAvailable(activity)) {
            // Plus aucun verrou d'écran sur l'appareil : on ne bloque pas l'accès aux messages.
            onSuccess()
            return
        }
        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onSuccess()
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setAllowedAuthenticators(authenticators)
            .build()
        prompt.authenticate(info)
    }

    fun unlock(activity: FragmentActivity) {
        if (unlocked) return
        authenticate(activity, "Déverrouiller Bulles") { unlocked = true }
    }

    fun setEnabled(enabled: Boolean) {
        settings.lockEnabled = enabled
        if (!enabled) unlocked = true
    }
}
