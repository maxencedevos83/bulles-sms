package app.bulles.sms.pc

import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.util.Base64
import app.bulles.sms.BullesApp
import app.bulles.sms.data.Contacts
import app.bulles.sms.data.Message
import app.bulles.sms.data.NewAttachment
import app.bulles.sms.data.Phone
import app.bulles.sms.data.Settings
import app.bulles.sms.mms.Images
import app.bulles.sms.mms.MmsSender
import app.bulles.sms.sms.Outbox
import app.bulles.sms.sms.Sim
import org.json.JSONArray
import org.json.JSONObject

/**
 * Requêtes du PC. Les conversations masquées ne sont jamais envoyées au PC.
 */
object PcApi {
    private const val MESSAGES_LIMIT = 300

    /** Version des requêtes : 3 = photos vérifiées par leur identifiant (attachmentId). */
    const val API = 3

    fun handle(context: Context, op: String, req: JSONObject): Any? {
        val repo = BullesApp.repo(context)
        return when (op) {
            "ping" -> JSONObject()
            "info" -> info(context)
            "conversations" -> conversations(context)
            "messages" -> {
                val key = req.getString("key")
                if (repo.isHidden(key)) throw IllegalArgumentException("Conversation introuvable")
                JSONObject()
                    .put("key", key)
                    .put("messages", JSONArray().apply { repo.recentMessages(key, MESSAGES_LIMIT).forEach { put(message(context, it)) } })
            }
            "attachment" -> {
                // Le champ « id » de la requête est le numéro de la requête, pas celui de la pièce jointe.
                // Les anciennes versions de Bulles pour Windows n'envoient pas attachmentId : on ne leur
                // renvoie rien plutôt qu'une mauvaise photo.
                if (!req.has("attachmentId")) throw IllegalArgumentException("Mettez à jour Bulles pour Windows")
                val attachmentId = req.getLong("attachmentId")
                val data = repo.attachmentData(attachmentId) ?: throw IllegalArgumentException("Pièce jointe introuvable")
                // Le PC vérifie que la réponse correspond bien à la photo demandée.
                JSONObject().put("data", Base64.encodeToString(data, Base64.NO_WRAP)).put("attachmentId", attachmentId)
            }
            "photo" -> {
                val photo = Contacts.photo(context, req.getString("address"))
                JSONObject().put("data", photo?.let { Base64.encodeToString(it, Base64.NO_WRAP) } ?: JSONObject.NULL)
            }
            "contacts" -> JSONArray().apply {
                Contacts.all(context).forEach { put(JSONObject().put("name", it.name).put("number", it.number).put("label", it.label ?: "")) }
            }
            "read" -> {
                val key = req.getString("key")
                repo.markRead(key)
                runCatching { context.getSystemService(NotificationManager::class.java).cancel(key.hashCode()) }
                JSONObject()
            }
            "send" -> {
                send(context, req)
                JSONObject()
            }
            else -> throw IllegalArgumentException("Opération inconnue : $op")
        }
    }

    private fun info(context: Context): JSONObject {
        val settings = Settings(context)
        val name = runCatching {
            android.provider.Settings.Global.getString(context.contentResolver, android.provider.Settings.Global.DEVICE_NAME)
        }.getOrNull() ?: Build.MODEL
        val sims = JSONArray()
        Sim.cards(context).forEachIndexed { i, card ->
            sims.put(
                JSONObject()
                    .put("subId", card.subscriptionId)
                    .put("slot", card.slot)
                    .put("label", card.label)
                    .put("tab", settings.tabName(i))
            )
        }
        return JSONObject().put("phone", name).put("sims", sims).put("version", PcProtocol.VERSION).put("api", API)
    }

    fun displayName(context: Context, address: String, groupName: String?): String =
        if (Phone.isGroup(address)) {
            groupName ?: Phone.split(address).joinToString(", ") { Contacts.name(context, it) ?: it }
        } else {
            Contacts.name(context, address) ?: address
        }

    private fun conversations(context: Context): JSONArray {
        val repo = BullesApp.repo(context)
        val array = JSONArray()
        repo.conversations().filter { !it.hidden }.forEach { c ->
            array.put(
                JSONObject()
                    .put("key", c.key)
                    .put("address", c.address)
                    .put("name", displayName(context, c.address, c.groupName))
                    .put("group", Phone.isGroup(c.address))
                    .put("lastBody", c.lastBody)
                    .put("lastDate", c.lastDate)
                    .put("lastOutgoing", c.lastOutgoing)
                    .put("lastMime", c.lastMime ?: JSONObject.NULL)
                    .put("unread", c.unread)
                    .put("pinned", c.pinned)
                    .put("archived", c.archived)
                    .put("muted", c.muted)
                    .put("unknown", c.unknown)
                    .put("subId", c.subId ?: JSONObject.NULL)
            )
        }
        return array
    }

    fun message(context: Context, m: Message): JSONObject = JSONObject()
        .put("id", m.id)
        .put("address", m.address)
        .put("body", m.body)
        .put("date", m.date)
        .put("outgoing", m.outgoing)
        .put("status", m.status)
        .put("kind", m.kind)
        .put("sender", m.sender ?: JSONObject.NULL)
        .put("senderName", m.sender?.let { Contacts.name(context, it) ?: it } ?: JSONObject.NULL)
        .put("replyBody", m.replyBody ?: JSONObject.NULL)
        .put("attachments", JSONArray().apply { m.attachments.forEach { put(JSONObject().put("id", it.id).put("mime", it.mime)) } })
        .put("reactions", JSONArray().apply { m.reactions.forEach { put(JSONObject().put("emoji", it.emoji).put("mine", it.mine)) } })

    private fun send(context: Context, req: JSONObject) {
        val address = req.getString("address").trim()
        val body = req.optString("body", "")
        if (address.isEmpty()) throw IllegalArgumentException("Destinataire manquant")
        val subId = if (req.has("subId") && !req.isNull("subId")) req.getInt("subId") else null
        val images = ArrayList<NewAttachment>()
        val list = req.optJSONArray("images")
        if (list != null && list.length() > 0) {
            val budget = (MmsSender.maxMessageSize(context) * 0.85).toInt() - 4 * 1024
            val perImage = budget / list.length()
            for (i in 0 until list.length()) {
                val raw = Base64.decode(list.getJSONObject(i).getString("data"), Base64.DEFAULT)
                val compressed = Images.compress(raw, perImage) ?: throw IllegalArgumentException("Photo illisible ou trop grande")
                images += NewAttachment("image/jpeg", compressed)
            }
        }
        if (body.isBlank() && images.isEmpty()) throw IllegalArgumentException("Message vide")
        val repo = BullesApp.repo(context)
        val replyTo = if (req.has("replyTo") && !req.isNull("replyTo")) repo.message(req.getLong("replyTo")) else null
        Outbox.send(context, address, body, images, replyTo = replyTo, subId = subId)
        repo.markRead(Phone.key(address))
    }

    /** Événement « message reçu » envoyé au PC (notification Windows). */
    fun incomingEvent(context: Context, m: Message): JSONObject? {
        val repo = BullesApp.repo(context)
        val key = Phone.key(m.address)
        if (repo.isHidden(key)) return null
        val info = repo.threadInfo(key)
        return JSONObject()
            .put("event", "incoming")
            .put("key", key)
            .put("name", displayName(context, m.address, info.name))
            .put("message", message(context, m))
            .put("silent", info.muted || info.unknown)
            .put("subId", repo.subIdOf(m.id) ?: JSONObject.NULL)
    }
}
