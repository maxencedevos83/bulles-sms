package app.bulles.sms.data

import android.content.Context
import android.provider.Telephony

/**
 * Copie les SMS déjà présents dans le stockage système d'Android vers la base chiffrée.
 * Les doublons sont ignorés, l'import peut donc être relancé sans risque.
 */
object SystemImport {
    fun run(context: Context, repo: MessageRepository): Int {
        val projection = arrayOf(
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.TYPE,
            Telephony.Sms.READ,
        )
        val cursor = context.contentResolver.query(
            Telephony.Sms.CONTENT_URI, projection, null, null, "${Telephony.Sms.DATE} ASC"
        ) ?: return 0
        var count = 0
        cursor.use { c ->
            repo.inTransaction {
                while (c.moveToNext()) {
                    val address = c.getString(0) ?: continue
                    val body = c.getString(1) ?: continue
                    val outgoing = when (c.getInt(3)) {
                        Telephony.Sms.MESSAGE_TYPE_INBOX -> false
                        Telephony.Sms.MESSAGE_TYPE_SENT -> true
                        else -> continue
                    }
                    val id = repo.insert(
                        address = address,
                        body = body,
                        date = c.getLong(2),
                        outgoing = outgoing,
                        status = if (outgoing) Status.SENT else Status.RECEIVED,
                        read = outgoing || c.getInt(4) == 1,
                        notify = false,
                    )
                    if (id != -1L) count++
                }
            }
        }
        return count
    }
}
