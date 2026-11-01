package app.bulles.sms.mms

/** Types de pièces jointes gérées en plus des photos. */
enum class MediaKind {
    IMAGE, VIDEO, AUDIO, CONTACT, OTHER;

    companion object {
        fun of(mime: String): MediaKind {
            val m = mime.lowercase()
            return when {
                m.startsWith("image/") -> IMAGE
                m.startsWith("video/") -> VIDEO
                m.startsWith("audio/") || m == "application/ogg" -> AUDIO
                m.contains("vcard") || m == "text/directory" -> CONTACT
                else -> OTHER
            }
        }

        fun normalizeMime(mime: String): String {
            val m = mime.lowercase().substringBefore(';').trim()
            return if (of(m) == CONTACT) "text/x-vcard" else m
        }

        fun extension(mime: String): String = when (val m = mime.lowercase()) {
            "image/jpeg", "image/jpg" -> "jpg"
            "image/png" -> "png"
            "image/gif" -> "gif"
            "video/3gpp", "audio/3gpp" -> "3gp"
            "video/mp4", "audio/mp4" -> "mp4"
            "audio/amr" -> "amr"
            "audio/aac" -> "aac"
            "audio/mpeg" -> "mp3"
            "audio/ogg", "application/ogg" -> "ogg"
            else -> when (of(m)) {
                CONTACT -> "vcf"
                IMAGE -> "jpg"
                VIDEO -> "mp4"
                AUDIO -> "m4a"
                OTHER -> "bin"
            }
        }

        fun label(mime: String): String = when (of(mime)) {
            IMAGE -> "Photo"
            VIDEO -> "Vidéo"
            AUDIO -> "Message vocal"
            CONTACT -> "Contact"
            OTHER -> "Pièce jointe"
        }

        fun preview(mimes: List<String>): String {
            if (mimes.isEmpty()) return "MMS"
            val kinds = mimes.map(::of)
            if (kinds.all { it == IMAGE } && kinds.size > 1) return "${kinds.size} photos"
            return label(mimes.first())
        }

        /** Nom affiché d'une carte de contact (champ FN du vCard). */
        fun contactName(data: ByteArray): String? =
            String(data, Charsets.UTF_8).lineSequence()
                .firstOrNull { it.startsWith("FN", ignoreCase = true) && it.contains(':') }
                ?.substringAfter(':')?.trim()?.takeIf { it.isNotEmpty() }
    }
}
