package app.bulles.sms.sms

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telephony.SmsManager
import app.bulles.sms.BullesApp
import app.bulles.sms.data.Status

object SmsSender {
    const val ACTION_SENT = "app.bulles.sms.SENT"
    const val ACTION_DELIVERED = "app.bulles.sms.DELIVERED"
    const val EXTRA_MESSAGE_ID = "message_id"

    /** Enregistre le message (chiffré) puis l'envoie. À appeler hors du thread principal. */
    /** [store] = false pour un envoi technique (réaction) qui n'apparaît pas comme une bulle. */
    fun send(
        context: Context,
        address: String,
        body: String,
        store: Boolean = true,
        replyTo: Long? = null,
        quote: String? = null,
        subId: Int? = null,
    ) {
        val repo = BullesApp.repo(context)
        val sim = Sim.resolve(context, subId)
        val id = if (store) {
            repo.insert(
                address = address,
                body = body,
                date = System.currentTimeMillis(),
                outgoing = true,
                status = Status.PENDING,
                read = true,
                replyTo = replyTo,
                subId = sim,
            )
        } else {
            // Identifiant négatif : les accusés d'envoi seront ignorés.
            -(System.currentTimeMillis() % 1_000_000_000L) - 2
        }
        if (id == -1L) return

        try {
            val manager = Sim.managerFor(context, sim)
            // La citation n'est ajoutée qu'au texte envoyé : la bulle l'affiche à part.
            val wire = if (quote != null) "$quote\n$body" else body
            val parts = manager.divideMessage(wire)
            val sent = ArrayList<PendingIntent>()
            val delivered = ArrayList<PendingIntent?>()
            for (i in parts.indices) {
                sent += statusIntent(context, ACTION_SENT, id, i)
                delivered += if (i == parts.lastIndex) statusIntent(context, ACTION_DELIVERED, id, i) else null
            }
            if (parts.size > 1) {
                manager.sendMultipartTextMessage(address, null, parts, sent, delivered)
            } else {
                manager.sendTextMessage(address, null, wire, sent[0], delivered[0])
            }
        } catch (e: Exception) {
            repo.updateStatus(id, Status.FAILED)
        }
    }


    private fun statusIntent(context: Context, action: String, id: Long, part: Int): PendingIntent {
        val intent = Intent(context, SmsStatusReceiver::class.java)
            .setAction(action)
            .putExtra(EXTRA_MESSAGE_ID, id)
        val requestCode = (id * 16 + part).toInt()
        return PendingIntent.getBroadcast(
            context, requestCode, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }
}
