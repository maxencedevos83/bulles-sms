package app.bulles.sms.data

data class Message(
    val id: Long,
    val address: String,
    val body: String,
    val date: Long,
    val outgoing: Boolean,
    val status: Int,
    val read: Boolean,
)

data class Conversation(
    val key: String,
    val address: String,
    val lastBody: String,
    val lastDate: Long,
    val lastOutgoing: Boolean,
    val unread: Int,
)

object Status {
    const val RECEIVED = 0
    const val PENDING = 1
    const val SENT = 2
    const val DELIVERED = 3
    const val FAILED = 4
}

object Phone {
    /**
     * Clé de regroupement des conversations : "+33 6 12 34 56 78" et "0612345678"
     * aboutissent à la même conversation (9 derniers chiffres).
     */
    fun key(address: String): String {
        val digits = address.filter { it.isDigit() }
        return if (digits.length >= 9 && address.none { it.isLetter() }) {
            digits.takeLast(9)
        } else {
            address.trim().lowercase()
        }
    }
}
