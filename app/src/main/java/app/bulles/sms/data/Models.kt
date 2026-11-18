package app.bulles.sms.data

data class Attachment(val id: Long, val mime: String)

data class Message(
    val id: Long,
    val address: String,
    val body: String,
    val date: Long,
    val outgoing: Boolean,
    val status: Int,
    val read: Boolean,
    val kind: Int = Kind.SMS,
    val sender: String? = null,
    val attachments: List<Attachment> = emptyList(),
    val reactions: List<Reaction> = emptyList(),
    /** Message cité (réponse à un message précis). */
    val replyTo: Long? = null,
    val replyBody: String? = null,
)

/** [mine] : réaction posée par moi. */
data class Reaction(val emoji: String, val mine: Boolean)

data class Conversation(
    val key: String,
    val address: String,
    val lastBody: String,
    val lastDate: Long,
    val lastOutgoing: Boolean,
    val unread: Int,
    val lastHasImage: Boolean = false,
    val lastMime: String? = null,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val muted: Boolean = false,
    val groupName: String? = null,
    val draft: String? = null,
    val unknown: Boolean = false,
    /** SIM de la conversation (dernier message dont la SIM est connue). */
    val subId: Int? = null,
    /** Conversation masquée : visible seulement après déverrouillage. */
    val hidden: Boolean = false,
)

/** Message de la corbeille « Récemment supprimés ». */
data class TrashedMessage(
    val id: Long,
    val address: String,
    val body: String,
    val date: Long,
    val outgoing: Boolean,
    val deletedAt: Long,
    val attachmentMime: String?,
)

/** Photo, vidéo ou lien échangé dans une conversation (écran « Infos »). */
data class SharedMedia(val attachmentId: Long, val mime: String, val date: Long, val outgoing: Boolean)
data class SharedLink(val url: String, val date: Long, val outgoing: Boolean)

data class Reminder(val id: Long, val address: String, val messageId: Long, val at: Long)

/** Réglages propres à une conversation. */
data class ThreadInfo(
    val draft: String? = null,
    val muted: Boolean = false,
    val name: String? = null,
    val unknown: Boolean = false,
    val hidden: Boolean = false,
)

/** Résultat de la recherche dans le texte des messages. */
data class SearchHit(val id: Long, val address: String, val body: String, val date: Long, val outgoing: Boolean)

object Status {
    const val RECEIVED = 0
    const val PENDING = 1
    const val SENT = 2
    const val DELIVERED = 3
    const val FAILED = 4

    /** Envoi programmé : la date du message est l'heure d'envoi prévue. */
    const val SCHEDULED = 5
}

object Kind {
    const val SMS = 0
    const val MMS = 1

    /** MMS annoncé par l'opérateur mais pas encore téléchargé. */
    const val MMS_PENDING = 2
}

/** Pièce jointe prête à être enregistrée ou envoyée. */
class NewAttachment(val mime: String, val data: ByteArray)

object Phone {
    /** Plusieurs destinataires sont stockés dans une seule chaîne, séparés par des virgules. */
    fun split(addresses: String): List<String> =
        addresses.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    fun join(addresses: Collection<String>): String {
        val seen = HashSet<String>()
        return addresses.filter { seen.add(singleKey(it)) }.joinToString(",")
    }

    fun isGroup(addresses: String) = split(addresses).size > 1

    /**
     * Clé de regroupement des conversations : "+33 6 12 34 56 78" et "0612345678"
     * aboutissent à la même conversation (9 derniers chiffres). Pour un groupe,
     * les clés des participants sont triées et jointes.
     */
    fun key(addresses: String): String {
        val parts = split(addresses)
        if (parts.size <= 1) return singleKey(addresses)
        return parts.map(::singleKey).distinct().sorted().joinToString(",")
    }

    fun singleKey(address: String): String {
        val digits = address.filter { it.isDigit() }
        return if (digits.length >= 9 && address.none { it.isLetter() }) {
            digits.takeLast(9)
        } else {
            address.trim().lowercase()
        }
    }
}
