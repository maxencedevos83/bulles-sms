package app.bulles.sms.mms

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.bulles.sms.BullesApp
import app.bulles.sms.data.Kind
import app.bulles.sms.data.NewAttachment
import app.bulles.sms.data.Phone
import app.bulles.sms.data.Reactions
import app.bulles.sms.data.Status
import app.bulles.sms.sms.Notifications
import kotlin.concurrent.thread

/** Résultats d'envoi et de téléchargement des MMS renvoyés par le système. */
class MmsStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(MmsSender.EXTRA_MESSAGE_ID, -1L)
        val file = intent.getStringExtra(MmsSender.EXTRA_FILE)?.let { MmsFiles.file(context, it) }
        val ok = resultCode == Activity.RESULT_OK
        val pending = goAsync()
        thread {
            try {
                val repo = BullesApp.repo(context)
                when (intent.action) {
                    MmsSender.ACTION_SENT -> if (id != -1L) repo.updateStatus(id, if (ok) Status.SENT else Status.FAILED)
                    MmsSender.ACTION_DOWNLOADED -> if (id != -1L) {
                        val bytes = if (ok) file?.takeIf { it.exists() }?.readBytes() else null
                        if (bytes == null || !store(context, id, bytes)) {
                            Notifications.cancelMmsArriving(context, id)
                            repo.updateStatus(id, Status.FAILED)
                            Notifications.showMmsDownloadFailed(context)
                        }
                    }
                }
            } finally {
                file?.delete()
                pending.finish()
            }
        }
    }

    /** Remplace le MMS en attente par son contenu téléchargé. */
    private fun store(context: Context, pendingId: Long, bytes: ByteArray): Boolean {
        val repo = BullesApp.repo(context)
        val (_, transactionId) = repo.pendingMms(pendingId) ?: return false
        val pdu = try {
            Pdu.parse(bytes)
        } catch (e: Exception) {
            return false
        }
        if (pdu.type != Pdu.TYPE_RETRIEVE_CONF) return false

        val participants = SelfNumbers.participants(context, pdu.from, pdu.to, pdu.cc)
        val content = MmsContent.from(pdu.parts, pdu.subject)
        val address = Phone.join(participants)
        if (address.isEmpty()) return false

        val subId = repo.subIdOf(pendingId)
        repo.deleteMessage(pendingId)
        // L'annonce « MMS en cours de téléchargement » a déjà sonné : on la remplace sans resonner.
        val announced = Notifications.cancelMmsArriving(context, pendingId)
        val reaction = if (content.images.isEmpty()) Reactions.parse(content.text) else null
        val target = reaction?.let { repo.applyReaction(Phone.key(address), pdu.from ?: address, it) }
        if (reaction != null && target != null) {
            (pdu.transactionId ?: transactionId)?.let { MmsSender.sendNotifyResponse(context, it) }
            if (!reaction.removed) Notifications.showReaction(context, address, reaction.emoji, target, sender = pdu.from)
            return true
        }
        repo.insert(
            address = address,
            body = content.text,
            date = pdu.date?.let { it * 1000 } ?: System.currentTimeMillis(),
            outgoing = false,
            status = Status.RECEIVED,
            read = false,
            kind = Kind.MMS,
            sender = pdu.from,
            attachments = content.images,
            subId = subId,
        )
        (pdu.transactionId ?: transactionId)?.let { MmsSender.sendNotifyResponse(context, it) }
        app.bulles.sms.sms.UnknownFilter.apply(context, address)
        Notifications.showIncoming(context, address, content.preview, sender = pdu.from, silent = announced)
        return true
    }
}

/** Texte et pièces jointes (photos, vidéos, audio, cartes de contact) d'un MMS. */
class MmsContent(val text: String, val images: List<NewAttachment>) {
    val preview: String
        get() = text.ifBlank { MediaKind.preview(images.map { it.mime }) }

    companion object {
        private const val MAX_STORED_IMAGE = 1024 * 1024
        private const val MAX_STORED_MEDIA = 8 * 1024 * 1024

        fun from(parts: List<Pdu.Part>, subject: String?): MmsContent {
            val text = StringBuilder()
            subject?.takeIf { it.isNotBlank() }?.let { text.append(it) }
            val images = ArrayList<NewAttachment>()
            val unsupported = HashSet<String>()
            for (p in parts) {
                when {
                    p.contentType == "application/smil" -> Unit
                    p.contentType.startsWith("text/plain") -> {
                        if (text.isNotEmpty()) text.append('\n')
                        text.append(p.text())
                    }
                    p.contentType.startsWith("image/") -> {
                        val data = if (p.data.size <= MAX_STORED_IMAGE && p.contentType != "image/vnd.wap.wbmp") {
                            p.data
                        } else {
                            Images.compress(p.data, MAX_STORED_IMAGE)
                        }
                        if (data != null) images += NewAttachment(p.contentType, data) else unsupported += "image"
                    }
                    MediaKind.of(p.contentType) != MediaKind.OTHER && p.data.size <= MAX_STORED_MEDIA ->
                        images += NewAttachment(MediaKind.normalizeMime(p.contentType), p.data)
                    p.contentType.startsWith("video/") -> unsupported += "vidéo"
                    p.contentType.startsWith("audio/") -> unsupported += "audio"
                    else -> Unit
                }
            }
            for (u in unsupported) {
                if (text.isNotEmpty()) text.append('\n')
                text.append("[Pièce jointe $u non prise en charge]")
            }
            return MmsContent(text.toString().trim(), images)
        }
    }
}
