package app.bulles.sms.mms

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset

/**
 * Encodage et décodage minimal des PDU MMS (OMA MMS Encapsulation + WSP).
 * Couvre ce dont une app SMS a besoin : M-Notification.ind, M-Retrieve.conf,
 * M-Send.req et M-NotifyResp.ind.
 */
object Pdu {
    // Codes d'en-têtes (sans le bit de poids fort).
    const val BCC = 0x01
    const val CC = 0x02
    const val CONTENT_LOCATION = 0x03
    const val CONTENT_TYPE = 0x04
    const val DATE = 0x05
    const val FROM = 0x09
    const val MESSAGE_CLASS = 0x0A
    const val MESSAGE_TYPE = 0x0C
    const val MMS_VERSION = 0x0D
    const val STATUS = 0x15
    const val SUBJECT = 0x16
    const val TO = 0x17
    const val TRANSACTION_ID = 0x18

    const val TYPE_SEND_REQ = 0x80
    const val TYPE_NOTIFICATION_IND = 0x82
    const val TYPE_NOTIFYRESP_IND = 0x83
    const val TYPE_RETRIEVE_CONF = 0x84

    private const val VERSION_1_2 = 0x92
    private const val CHARSET_UTF8 = 106

    private val wellKnownTypes = mapOf(
        0x01 to "text/*",
        0x02 to "text/html",
        0x03 to "text/plain",
        0x06 to "text/x-vcalendar",
        0x07 to "text/x-vcard",
        0x1C to "image/*",
        0x1D to "image/gif",
        0x1E to "image/jpeg",
        0x1F to "image/tiff",
        0x20 to "image/png",
        0x21 to "image/vnd.wap.wbmp",
        0x22 to "application/vnd.wap.multipart.*",
        0x23 to "application/vnd.wap.multipart.mixed",
        0x24 to "application/vnd.wap.multipart.form-data",
        0x25 to "application/vnd.wap.multipart.byteranges",
        0x26 to "application/vnd.wap.multipart.alternative",
        0x33 to "application/vnd.wap.multipart.related",
    )

    class Part(val contentType: String, val charset: Int?, val data: ByteArray) {
        fun text(): String = decodeText(data, charset ?: CHARSET_UTF8)
    }

    class Message(
        val type: Int,
        val transactionId: String?,
        val contentLocation: String?,
        val from: String?,
        val to: List<String>,
        val cc: List<String>,
        val date: Long?,
        val subject: String?,
        val contentType: String?,
        val parts: List<Part>,
    )

    // ---------------------------------------------------------------- Décodage

    fun parse(bytes: ByteArray): Message {
        val r = Reader(bytes)
        var type = 0
        var transactionId: String? = null
        var contentLocation: String? = null
        var from: String? = null
        val to = ArrayList<String>()
        val cc = ArrayList<String>()
        var date: Long? = null
        var subject: String? = null
        var contentType: String? = null
        var parts: List<Part> = emptyList()

        while (r.hasMore()) {
            val field = r.u8()
            if (field and 0x80 == 0) {
                // En-tête applicatif "nom: valeur" en texte : on l'ignore.
                r.text()
                r.text()
                continue
            }
            when (field and 0x7F) {
                MESSAGE_TYPE -> type = r.u8()
                TRANSACTION_ID -> transactionId = r.text()
                CONTENT_LOCATION -> contentLocation = r.text()
                FROM -> from = r.from()
                TO -> to += cleanAddress(r.encodedString())
                CC -> cc += cleanAddress(r.encodedString())
                DATE -> date = r.longInteger()
                SUBJECT -> subject = r.encodedString()
                CONTENT_TYPE -> {
                    contentType = r.contentType().first
                    // Le corps suit toujours l'en-tête Content-Type.
                    if (contentType.startsWith("application/vnd.wap.multipart")) {
                        parts = r.multipart()
                    } else if (r.hasMore()) {
                        parts = listOf(Part(contentType, null, r.rest()))
                    }
                    break
                }
                else -> r.skipValue()
            }
        }
        return Message(type, transactionId, contentLocation, from, to, cc, date, subject, contentType, parts)
    }

    private fun cleanAddress(raw: String): String = raw.substringBefore("/TYPE=").trim()

    private class Reader(private val b: ByteArray, private var pos: Int = 0, private val end: Int = b.size) {
        fun hasMore() = pos < end
        fun u8(): Int {
            if (pos >= end) throw IllegalArgumentException("PDU tronqué")
            return b[pos++].toInt() and 0xFF
        }
        fun peek(): Int = b[pos].toInt() and 0xFF

        fun bytes(n: Int): ByteArray {
            if (n < 0 || pos + n > end) throw IllegalArgumentException("PDU tronqué")
            return b.copyOfRange(pos, pos + n).also { pos += n }
        }

        fun rest(): ByteArray = bytes(end - pos)

        fun uintvar(): Int {
            var v = 0
            repeat(5) {
                val o = u8()
                v = (v shl 7) or (o and 0x7F)
                if (o and 0x80 == 0) return v
            }
            throw IllegalArgumentException("uintvar invalide")
        }

        fun valueLength(): Int {
            val o = u8()
            return when {
                o < 31 -> o
                o == 31 -> uintvar()
                else -> throw IllegalArgumentException("longueur invalide")
            }
        }

        /** Text-string terminée par 0 (avec guillemet ou "quote" éventuel). */
        fun textBytes(): ByteArray {
            if (pos < end && (peek() == 0x7F || peek() == 0x22)) pos++
            val start = pos
            while (pos < end && b[pos].toInt() != 0) pos++
            val out = b.copyOfRange(start, pos)
            if (pos < end) pos++
            return out
        }

        fun text(): String = String(textBytes(), Charsets.UTF_8)

        fun integer(): Long {
            val o = peek()
            return if (o and 0x80 != 0) (u8() and 0x7F).toLong() else longInteger()
        }

        fun longInteger(): Long {
            val len = u8()
            var v = 0L
            repeat(len) { v = (v shl 8) or u8().toLong() }
            return v
        }

        fun encodedString(): String {
            val o = peek()
            if (o < 32) {
                val len = valueLength()
                val stop = pos + len
                val charset = integer().toInt()
                val raw = textBytes()
                pos = stop
                return decodeText(raw, charset)
            }
            return text()
        }

        fun from(): String? {
            val len = valueLength()
            val stop = pos + len
            val token = u8()
            val address = if (token == 0x80) cleanAddress(encodedString()) else null
            pos = stop
            return address
        }

        /** Saute n'importe quelle valeur d'en-tête inconnue. */
        fun skipValue() {
            val o = peek()
            when {
                o < 31 -> { val n = u8(); pos += n }
                o == 31 -> { pos++; val len = uintvar(); pos += len }
                o < 128 -> textBytes()
                else -> pos++
            }
        }

        /** Content-Type : renvoie le type et le jeu de caractères éventuel. */
        fun contentType(): Pair<String, Int?> {
            val o = peek()
            if (o and 0x80 != 0) return (wellKnownTypes[u8() and 0x7F] ?: "application/octet-stream") to null
            if (o >= 32) return text().lowercase() to null
            val len = valueLength()
            val stop = pos + len
            val media = if (peek() and 0x80 != 0) {
                wellKnownTypes[u8() and 0x7F] ?: "application/octet-stream"
            } else if (peek() < 32) {
                // Well-known-media en entier long.
                val code = longInteger().toInt()
                wellKnownTypes[code] ?: "application/octet-stream"
            } else {
                text().lowercase()
            }
            var charset: Int? = null
            while (pos < stop) {
                val p = peek()
                if (p and 0x80 != 0) {
                    val code = u8() and 0x7F
                    if (code == 0x01) charset = integer().toInt() else skipValue()
                } else {
                    text() // nom du paramètre
                    if (pos < stop) skipValue()
                }
            }
            pos = stop
            return media to charset
        }

        fun multipart(): List<Part> {
            val count = uintvar()
            val parts = ArrayList<Part>(count)
            repeat(count) {
                val headersLen = uintvar()
                val dataLen = uintvar()
                val headersEnd = pos + headersLen
                val (type, charset) = contentType()
                pos = headersEnd
                parts += Part(type, charset, bytes(dataLen))
            }
            return parts
        }
    }

    fun decodeText(raw: ByteArray, charset: Int): String {
        val name = when (charset) {
            3 -> "US-ASCII"
            4 -> "ISO-8859-1"
            106, 0 -> "UTF-8"
            1000 -> "UTF-16BE"
            1013 -> "UTF-16BE"
            1015 -> "UTF-16"
            else -> "UTF-8"
        }
        return try {
            String(raw, Charset.forName(name))
        } catch (e: Exception) {
            String(raw, Charsets.UTF_8)
        }
    }

    // ---------------------------------------------------------------- Encodage

    private class Writer {
        val out = ByteArrayOutputStream()
        fun u8(v: Int) = out.write(v)
        fun bytes(b: ByteArray) = out.write(b)
        fun text(s: String) {
            val raw = s.toByteArray(Charsets.UTF_8)
            if (raw.isNotEmpty() && (raw[0].toInt() and 0xFF) >= 128) u8(0x7F)
            bytes(raw)
            u8(0)
        }
        fun header(field: Int) = u8(field or 0x80)
        fun uintvar(value: Int) = out.write(encodeUintvar(value))
        fun valueLength(n: Int) {
            if (n < 31) u8(n) else { u8(31); uintvar(n) }
        }
        fun toByteArray(): ByteArray = out.toByteArray()
    }

    private fun encodeUintvar(value: Int): ByteArray {
        var v = value
        val tmp = ArrayList<Int>()
        tmp += v and 0x7F
        v = v ushr 7
        while (v > 0) {
            tmp += (v and 0x7F) or 0x80
            v = v ushr 7
        }
        return tmp.reversed().map { it.toByte() }.toByteArray()
    }

    private fun wellKnownCode(mime: String): Int? = wellKnownTypes.entries.firstOrNull { it.value == mime }?.key

    /** Content-Type d'une partie, avec jeu de caractères pour le texte. */
    private fun partContentType(mime: String, name: String?, utf8: Boolean): ByteArray {
        val inner = Writer()
        val code = wellKnownCode(mime)
        if (code != null) inner.u8(code or 0x80) else inner.text(mime)
        if (utf8) {
            inner.u8(0x81)
            inner.u8(CHARSET_UTF8 or 0x80)
        }
        if (name != null) {
            inner.u8(0x85)
            inner.text(name)
        }
        val body = inner.toByteArray()
        return Writer().apply { valueLength(body.size); bytes(body) }.toByteArray()
    }

    class OutgoingPart(val mime: String, val name: String, val contentId: String, val data: ByteArray)

    /** M-Send.req multipart/related avec une présentation SMIL. */
    fun encodeSendRequest(recipients: List<String>, parts: List<OutgoingPart>, transactionId: String): ByteArray {
        val w = Writer()
        w.header(MESSAGE_TYPE); w.u8(TYPE_SEND_REQ)
        w.header(TRANSACTION_ID); w.text(transactionId)
        w.header(MMS_VERSION); w.u8(VERSION_1_2)
        w.header(FROM); w.u8(1); w.u8(0x81) // insert-address-token : l'opérateur met notre numéro
        for (r in recipients) {
            val address = if (r.contains('@')) r else r.filter { it.isDigit() || it == '+' } + "/TYPE=PLMN"
            w.header(TO); w.text(address)
        }
        w.header(MESSAGE_CLASS); w.u8(0x80) // personnel

        // Content-Type: application/vnd.wap.multipart.related; start=<smil>; type=application/smil
        val ct = Writer().apply {
            u8(0x33 or 0x80)
            u8(0x8A); text("<smil>")
            u8(0x89); text("application/smil")
        }.toByteArray()
        w.header(CONTENT_TYPE); w.valueLength(ct.size); w.bytes(ct)

        val smil = buildSmil(parts).toByteArray(Charsets.UTF_8)
        val all = listOf(OutgoingPart("application/smil", "smil.xml", "smil", smil)) + parts
        w.uintvar(all.size)
        for (p in all) {
            val isText = p.mime.startsWith("text/") || p.mime == "application/smil"
            val headers = Writer().apply {
                bytes(partContentType(p.mime, p.name, isText))
                u8(0xC0); u8(0x22); bytes("<${p.contentId}>".toByteArray()); u8(0) // Content-ID
                u8(0x8E); text(p.name) // Content-Location
            }.toByteArray()
            w.uintvar(headers.size)
            w.uintvar(p.data.size)
            w.bytes(headers)
            w.bytes(p.data)
        }
        return w.toByteArray()
    }

    private fun buildSmil(parts: List<OutgoingPart>): String {
        val body = StringBuilder()
        for (p in parts) {
            val tag = when {
                p.mime.startsWith("image/") -> "<img src=\"${p.name}\" region=\"Image\"/>"
                p.mime.startsWith("video/") -> "<video src=\"${p.name}\" region=\"Image\"/>"
                p.mime.startsWith("audio/") -> "<audio src=\"${p.name}\"/>"
                p.mime.contains("vcard") -> "<ref src=\"${p.name}\"/>"
                p.mime.startsWith("text/") -> "<text src=\"${p.name}\" region=\"Text\"/>"
                else -> continue
            }
            body.append("<par dur=\"5000ms\">").append(tag).append("</par>")
        }
        return "<smil><head><layout><root-layout/>" +
            "<region id=\"Image\" fit=\"meet\" top=\"0\" left=\"0\" height=\"80%\" width=\"100%\"/>" +
            "<region id=\"Text\" top=\"80%\" left=\"0\" height=\"20%\" width=\"100%\"/>" +
            "</layout></head><body>$body</body></smil>"
    }

    /** Accusé « MMS récupéré » envoyé à l'opérateur après le téléchargement. */
    fun encodeNotifyResponse(transactionId: String): ByteArray {
        val w = Writer()
        w.header(MESSAGE_TYPE); w.u8(TYPE_NOTIFYRESP_IND)
        w.header(TRANSACTION_ID); w.text(transactionId)
        w.header(MMS_VERSION); w.u8(VERSION_1_2)
        w.header(STATUS); w.u8(0x81) // retrieved
        return w.toByteArray()
    }
}
