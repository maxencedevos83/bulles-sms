package app.bulles.sms.mms

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID

/**
 * Fichiers PDU temporaires échangés avec le service MMS d'Android (qui gère lui-même
 * la connexion données mobiles : Bulles n'a pas besoin de la permission Internet).
 * Ils sont supprimés dès que le message est traité.
 */
object MmsFiles {
    private const val DIR = "mms"

    fun authority(context: Context) = "${context.packageName}.mmsfiles"

    fun newFile(context: Context): File {
        val dir = File(context.cacheDir, DIR).apply { mkdirs() }
        return File(dir, UUID.randomUUID().toString() + ".pdu")
    }

    fun uriFor(context: Context, file: File): Uri = FileProvider.getUriForFile(context, authority(context), file)

    fun file(context: Context, name: String) = File(File(context.cacheDir, DIR), name)
}
