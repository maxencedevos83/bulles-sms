package app.bulles.sms.sms

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle

/** Codes de validation (« Votre code est 482913 ») : détection et copie. */
object OtpCodes {
    const val LIFETIME_MS = 24 * 60 * 60 * 1000L

    private val keywords = Regex(
        "code|otp|vérification|verification|validation|confirmation|mot de passe|password|passcode|authentification|sécurité|pin",
        RegexOption.IGNORE_CASE
    )
    private val candidate = Regex("(?<![\\d€$.,:/-])(\\d{3}[ -]?\\d{3}|\\d{4,8})(?![\\d€$%]|[.,]\\d)")

    /** Le code trouvé dans le message, ou null si ce n'est pas un code de validation. */
    fun find(body: String): String? {
        if (body.length > 300 || !keywords.containsMatchIn(body)) return null
        val match = candidate.findAll(body)
            .map { it.groupValues[1] }
            // On écarte les années et les numéros de téléphone.
            .firstOrNull { c -> val digits = c.filter(Char::isDigit); digits.length in 4..8 && !(digits.length == 4 && digits.startsWith("20") && body.contains(digits + " ")) }
        return match?.filter(Char::isDigit)
    }

    fun copy(context: Context, code: String) {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText("Code", code)
        if (Build.VERSION.SDK_INT >= 33) {
            // Code marqué sensible : Android ne l'affiche pas dans l'aperçu du presse-papiers.
            clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        }
        clipboard.setPrimaryClip(clip)
    }
}
