package app.bulles.sms.data

/**
 * Les SMS ne transportent pas de vraies réactions : iPhone et Google Messages envoient
 * un texte comme « A aimé « Bonjour » » ou « Reacted 👍 to “Bonjour” ». On reconnaît
 * ces textes pour les afficher en emoji sur la bulle visée.
 */
object Reactions {
    /** Emojis proposés par l'appui long. */
    val choices = listOf("❤️", "👍", "👎", "😂", "‼️", "❓")

    class Parsed(val emoji: String, val target: String?, val targetIsImage: Boolean, val removed: Boolean)

    private val verbs = listOf(
        "a adoré" to "❤️", "loved" to "❤️",
        "n'a pas aimé" to "👎", "disliked" to "👎",
        "a aimé" to "👍", "liked" to "👍",
        "a ri de" to "😂", "a ri à" to "😂", "laughed at" to "😂", "s'est esclaffé de" to "😂", "s'est esclaffée de" to "😂",
        "a mis en évidence" to "‼️", "a souligné" to "‼️", "a insisté sur" to "‼️", "emphasized" to "‼️", "emphasised" to "‼️",
        "a mis en question" to "❓", "a questionné" to "❓", "s'est interrogé sur" to "❓", "s'est interrogée sur" to "❓", "questioned" to "❓",
    )
    private val generic = Regex("^(?:a réagi(?: avec)?|reacted(?: with)?)\\s+(\\S+)\\s+(?:à|a|to)$", RegexOption.IGNORE_CASE)
    private val imageWords = setOf("une image", "une photo", "an image", "a photo", "une pièce jointe", "an attachment")

    fun parse(body: String): Parsed? {
        val text = body.trim().replace('’', '\'')
        if (text.length > 1000) return null
        val open = text.indexOfFirst { it == '«' || it == '“' || it == '"' }
        val prefix: String
        val target: String?
        var image = false
        if (open > 0) {
            val close = when (text[open]) {
                '«' -> text.lastIndexOf('»')
                '“' -> text.lastIndexOf('”')
                else -> text.lastIndexOf('"')
            }
            if (close <= open || close < text.length - 1) return null
            prefix = text.substring(0, open).trim()
            target = text.substring(open + 1, close).trim()
        } else {
            val word = imageWords.firstOrNull { text.lowercase().endsWith(" $it") } ?: return null
            prefix = text.dropLast(word.length).trim()
            target = null
            image = true
        }
        val p = prefix.lowercase()
        if (p.startsWith("removed") || p.startsWith("a retiré") || p.startsWith("a supprimé")) {
            return Parsed("", target, image, removed = true)
        }
        verbs.firstOrNull { it.first == p }?.let { return Parsed(it.second, target, image, removed = false) }
        generic.find(prefix)?.let { return Parsed(it.groupValues[1], target, image, removed = false) }
        return null
    }

    /** Texte envoyé par SMS, lisible par tout le monde et reconnu par Bulles. */
    fun outgoingText(emoji: String, body: String, hasImage: Boolean): String {
        if (body.isBlank() && hasImage) return "A réagi avec $emoji à une image"
        val quoted = if (body.length > 60) body.take(60).trimEnd() + "…" else body
        return "A réagi avec $emoji à « $quoted »"
    }

    fun matches(body: String, target: String): Boolean {
        val b = body.normalize()
        val t = target.normalize()
        if (b == t) return true
        val truncated = t.removeSuffix("…").removeSuffix("...").trimEnd()
        return truncated.length != t.length && truncated.isNotEmpty() && b.startsWith(truncated)
    }

    private fun String.normalize() = trim().replace('’', '\'').replace(Regex("\\s+"), " ")
}
