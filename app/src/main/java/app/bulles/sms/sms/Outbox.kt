package app.bulles.sms.sms

import android.content.Context
import android.net.Uri
import app.bulles.sms.BullesApp
import app.bulles.sms.data.Message
import app.bulles.sms.data.NewAttachment
import app.bulles.sms.data.Phone
import app.bulles.sms.data.Reactions
import app.bulles.sms.mms.Images
import app.bulles.sms.mms.MmsSender

/** Choisit SMS ou MMS : MMS dès qu'il y a une photo ou plusieurs destinataires. */
object Outbox {
    fun send(
        context: Context,
        addresses: String,
        body: String,
        images: List<NewAttachment> = emptyList(),
        replyTo: Message? = null,
        subId: Int? = null,
    ) {
        val quote = replyTo?.let { quoteLine(it) }
        // Sans choix explicite : la SIM habituelle de la conversation.
        val sim = subId ?: BullesApp.repo(context).lastSubId(Phone.key(addresses))
        if (images.isEmpty() && !Phone.isGroup(addresses)) {
            SmsSender.send(context, addresses, body, replyTo = replyTo?.id, quote = quote, subId = sim)
        } else {
            MmsSender.send(context, addresses, body, images, replyTo = replyTo?.id, quote = quote, subId = sim)
        }
    }

    /** Ligne de citation lisible par tous les téléphones : ↪ « début du message ». */
    fun quoteLine(message: Message): String {
        val text = message.body.ifBlank { if (message.attachments.isNotEmpty()) "Photo" else "" }
            .replace('\n', ' ')
        val short = if (text.length > 60) text.take(60).trimEnd() + "…" else text
        return "↪ « $short »"
    }

    /** Ma réaction : affichée tout de suite, et envoyée par SMS sous forme de texte lisible. */
    fun react(context: Context, message: Message, emoji: String?) {
        val repo = BullesApp.repo(context)
        repo.setMyReaction(message.id, emoji)
        if (emoji == null) return
        val text = Reactions.outgoingText(emoji, message.body, message.attachments.isNotEmpty())
        if (Phone.isGroup(message.address)) {
            MmsSender.send(context, message.address, text, emptyList(), store = false)
        } else {
            SmsSender.send(context, message.address, text, store = false, subId = BullesApp.repo(context).lastSubId(Phone.key(message.address)))
        }
    }

    fun retry(context: Context, message: Message) {
        val repo = BullesApp.repo(context)
        val images = message.attachments.mapNotNull { a -> repo.attachmentData(a.id)?.let { NewAttachment(a.mime, it) } }
        repo.deleteMessage(message.id)
        send(context, message.address, message.body, images)
    }

    /** Lit et compresse les photos choisies pour qu'elles tiennent ensemble dans un MMS. */
    fun prepareImages(context: Context, uris: List<Uri>): List<NewAttachment> {
        if (uris.isEmpty()) return emptyList()
        val budget = (MmsSender.maxMessageSize(context) * 0.85).toInt() - 4 * 1024
        val perImage = budget / uris.size
        return uris.mapNotNull { uri ->
            Images.read(context, uri)?.let { Images.compress(it, perImage) }?.let { NewAttachment("image/jpeg", it) }
        }
    }
}
