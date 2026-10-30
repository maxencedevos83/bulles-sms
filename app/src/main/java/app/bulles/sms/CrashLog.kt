package app.bulles.sms

import android.content.Context
import java.io.File

/**
 * Garde la dernière erreur fatale dans un fichier local, pour l'afficher au lancement suivant.
 * Rien n'est envoyé nulle part.
 */
object CrashLog {
    private const val FILE = "last_crash.txt"

    fun install(context: Context) {
        val file = File(context.filesDir, FILE)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                file.writeText(error.stackTraceToString().take(4000))
            } catch (e: Exception) {
                // Rien à faire.
            }
            previous?.uncaughtException(thread, error)
        }
    }

    fun read(context: Context): String? = File(context.filesDir, FILE).takeIf { it.exists() }?.readText()

    fun clear(context: Context) {
        File(context.filesDir, FILE).delete()
    }
}
