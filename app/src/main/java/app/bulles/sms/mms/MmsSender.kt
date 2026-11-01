package app.bulles.sms.mms

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telephony.SmsManager
import app.bulles.sms.BullesApp
import app.bulles.sms.data.Kind
import app.bulles.sms.data.NewAttachment
import app.bulles.sms.data.Phone
import app.bulles.sms.data.Status
import java.util.UUID

object MmsSender {
    const val ACTION_SENT = "app.bulles.sms.MMS_SENT"
    const val ACTION_DOWNLOADED = "app.bulles.sms.MMS_DOWNLOADED"
    const val ACTION_NOTIFY_RESP_SENT = "app.bulles.sms.MMS_NOTIFY_RESP_SENT"
    const val EXTRA_MESSAGE_ID = "message_id"
    const val EXTRA_FILE = "file"

    private const val DEFAULT_MAX_SIZE = 300 * 1024

    /** Téléchargement et accusés : SIM par défaut (celle qui reçoit les données). */
    fun smsManager(context: Context): SmsManager = app.bulles.sms.sms.Sim.defaultManager(context)

    /** Taille maximale d'un MMS chez l'opérateur (300 Ko si inconnue). */
    fun maxMessageSize(context: Context): Int = try {
        @Suppress("DEPRECATION")
        smsManager(context).carrierConfigValues.getInt(SmsManager.MMS_CONFIG_MAX_MESSAGE_SIZE, DEFAULT_MAX_SIZE)
            .takeIf { it > 0 } ?: DEFAULT_MAX_SIZE
    } catch (e: Exception) {
        DEFAULT_MAX_SIZE
    }

    /**
     * Envoie un MMS (texte et/ou photos, un ou plusieurs destinataires). Les photos doivent
     * déjà être compressées. À appeler hors du thread principal.
     */
    fun send(
        context: Context,
        addresses: String,
        body: String,
        images: List<NewAttachment>,
        store: Boolean = true,
        replyTo: Long? = null,
        quote: String? = null,
        subId: Int? = null,
    ) {
        val repo = BullesApp.repo(context)
        val sim = app.bulles.sms.sms.Sim.resolve(context, subId)
        // [store] = false : envoi technique (réaction dans un groupe) sans bulle affichée.
        val id = if (!store) -(System.currentTimeMillis() % 1_000_000_000L) - 2 else repo.insert(
            address = addresses,
            body = body,
            date = System.currentTimeMillis(),
            outgoing = true,
            status = Status.PENDING,
            read = true,
            kind = Kind.MMS,
            attachments = images,
            replyTo = replyTo,
            subId = sim,
        )
        if (id == -1L) return

        try {
            val parts = ArrayList<Pdu.OutgoingPart>()
            images.forEachIndexed { i, img ->
                val ext = MediaKind.extension(img.mime)
                parts += Pdu.OutgoingPart(img.mime, "part$i.$ext", "part$i", img.data)
            }
            val wire = if (quote != null) "$quote\n$body" else body
            if (wire.isNotEmpty()) {
                parts += Pdu.OutgoingPart("text/plain", "text0.txt", "text0", wire.toByteArray(Charsets.UTF_8))
            }
            val transactionId = "T" + UUID.randomUUID().toString().replace("-", "").take(12)
            val pdu = Pdu.encodeSendRequest(Phone.split(addresses), parts, transactionId)
            val file = MmsFiles.newFile(context).apply { writeBytes(pdu) }
            val sent = PendingIntent.getBroadcast(
                context,
                id.toInt(),
                Intent(context, MmsStatusReceiver::class.java)
                    .setAction(ACTION_SENT)
                    .putExtra(EXTRA_MESSAGE_ID, id)
                    .putExtra(EXTRA_FILE, file.name),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            app.bulles.sms.sms.Sim.managerFor(context, sim).sendMultimediaMessage(context, MmsFiles.uriFor(context, file), null, null, sent)
        } catch (e: Exception) {
            repo.updateStatus(id, Status.FAILED)
        }
    }

    /** Demande au système de télécharger un MMS annoncé (message en attente [messageId]). */
    fun download(context: Context, messageId: Long) {
        val repo = BullesApp.repo(context)
        val (url, _) = repo.pendingMms(messageId) ?: return
        repo.updateStatus(messageId, Status.PENDING)
        try {
            val file = MmsFiles.newFile(context)
            val intent = PendingIntent.getBroadcast(
                context,
                messageId.toInt(),
                Intent(context, MmsStatusReceiver::class.java)
                    .setAction(ACTION_DOWNLOADED)
                    .putExtra(EXTRA_MESSAGE_ID, messageId)
                    .putExtra(EXTRA_FILE, file.name),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            // Téléchargement par la SIM qui a reçu l'annonce du MMS.
            app.bulles.sms.sms.Sim.managerFor(context, repo.subIdOf(messageId)).downloadMultimediaMessage(context, url, MmsFiles.uriFor(context, file), null, intent)
        } catch (e: Exception) {
            repo.updateStatus(messageId, Status.FAILED)
        }
    }

    /** Confirme à l'opérateur que le MMS a bien été récupéré. */
    fun sendNotifyResponse(context: Context, transactionId: String) {
        try {
            val file = MmsFiles.newFile(context).apply { writeBytes(Pdu.encodeNotifyResponse(transactionId)) }
            val intent = PendingIntent.getBroadcast(
                context,
                transactionId.hashCode(),
                Intent(context, MmsStatusReceiver::class.java)
                    .setAction(ACTION_NOTIFY_RESP_SENT)
                    .putExtra(EXTRA_FILE, file.name),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            smsManager(context).sendMultimediaMessage(context, MmsFiles.uriFor(context, file), null, null, intent)
        } catch (e: Exception) {
            // Non bloquant : au pire l'opérateur renverra la notification.
        }
    }
}
