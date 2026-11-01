package app.bulles.sms.data

import android.content.Context
import android.net.Uri
import android.provider.Telephony
import app.bulles.sms.mms.Images
import app.bulles.sms.mms.SelfNumbers

/**
 * Copie tous les messages déjà présents dans le stockage système d'Android (SMS et MMS,
 * photos comprises) vers la base chiffrée. Les doublons sont ignorés, l'import peut donc
 * être relancé sans risque.
 */
object SystemImport {
    private const val MAX_STORED_IMAGE = 1024 * 1024

    // Types d'adresses MMS (PduHeaders).
    private const val ADDR_FROM = 137
    private const val ADDR_TO = 151
    private const val ADDR_CC = 130
    private const val ADDR_BCC = 129
    private const val INSERT_ADDRESS_TOKEN = "insert-address-token"

    /** Vrai pendant un import : l'interface affiche un bandeau. */
    val running = kotlinx.coroutines.flow.MutableStateFlow(false)

    fun run(context: Context, repo: MessageRepository): Int {
        running.value = true
        try {
            val sms = importSms(context, repo)
            val mms = runCatching { importMms(context, repo) }.getOrDefault(0)
            return sms + mms
        } finally {
            running.value = false
            repo.notifyChanged()
        }
    }

    /**
     * Messages importés avant la gestion des onglets SIM : on retrouve leur SIM dans le
     * stockage système, sans rien réimporter (un message supprimé dans Bulles ne revient pas).
     */
    fun backfillSims(context: Context, repo: MessageRepository) {
        repo.inTransaction {
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.DATE, Telephony.Sms.SUBSCRIPTION_ID),
                null, null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    val address = c.getString(0) ?: continue
                    if (c.isNull(2) || c.getInt(2) < 0) continue
                    repo.fillSubId(address, c.getLong(1), c.getInt(2))
                }
            }
        }
        runCatching {
            val rows = ArrayList<Triple<Long, Long, Int>>()
            context.contentResolver.query(
                Telephony.Mms.CONTENT_URI,
                arrayOf(Telephony.Mms._ID, Telephony.Mms.DATE, Telephony.Mms.SUBSCRIPTION_ID),
                null, null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    if (c.isNull(2) || c.getInt(2) < 0) continue
                    rows += Triple(c.getLong(0), c.getLong(1) * 1000, c.getInt(2))
                }
            }
            repo.inTransaction {
                for ((id, date, sub) in rows) {
                    repo.fillSubIdByDate(date, sub)
                }
            }
        }
    }

    private fun importSms(context: Context, repo: MessageRepository): Int {
        val projection = arrayOf(
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.TYPE,
            Telephony.Sms.READ,
            Telephony.Sms.SUBSCRIPTION_ID,
        )
        val cursor = context.contentResolver.query(
            Telephony.Sms.CONTENT_URI, projection, null, null, "${Telephony.Sms.DATE} ASC"
        ) ?: return 0
        var count = 0
        cursor.use { c ->
            repo.inTransaction {
                while (c.moveToNext()) {
                    val address = c.getString(0) ?: continue
                    val body = c.getString(1) ?: continue
                    val outgoing = when (c.getInt(3)) {
                        Telephony.Sms.MESSAGE_TYPE_INBOX -> false
                        Telephony.Sms.MESSAGE_TYPE_SENT -> true
                        else -> continue
                    }
                    val reaction = Reactions.parse(body)
                    if (reaction != null && repo.applyReaction(Phone.key(address), address, reaction, mine = outgoing) != null) {
                        continue
                    }
                    val id = repo.insert(
                        address = address,
                        body = body,
                        date = c.getLong(2),
                        outgoing = outgoing,
                        status = if (outgoing) Status.SENT else Status.RECEIVED,
                        read = outgoing || c.getInt(4) == 1,
                        notify = false,
                        subId = if (c.isNull(5)) null else c.getInt(5).takeIf { it >= 0 },
                    )
                    if (id != -1L) count++
                }
            }
        }
        return count
    }

    private class MmsRow(val id: Long, val date: Long, val outgoing: Boolean, val read: Boolean, val subject: String?, val subId: Int?)

    private fun importMms(context: Context, repo: MessageRepository): Int {
        val rows = ArrayList<MmsRow>()
        context.contentResolver.query(
            Telephony.Mms.CONTENT_URI,
            arrayOf(Telephony.Mms._ID, Telephony.Mms.DATE, Telephony.Mms.MESSAGE_BOX, Telephony.Mms.READ, Telephony.Mms.SUBJECT, Telephony.Mms.SUBSCRIPTION_ID),
            null, null, "${Telephony.Mms.DATE} ASC"
        )?.use { c ->
            while (c.moveToNext()) {
                val outgoing = when (c.getInt(2)) {
                    Telephony.Mms.MESSAGE_BOX_INBOX -> false
                    Telephony.Mms.MESSAGE_BOX_SENT -> true
                    else -> continue
                }
                rows += MmsRow(c.getLong(0), c.getLong(1) * 1000, outgoing, c.getInt(3) == 1, c.getString(4), if (c.isNull(5)) null else c.getInt(5).takeIf { it >= 0 })
            }
        } ?: return 0

        // Les MMS envoyés nous apprennent notre propre numéro (champ « De »).
        val addresses = rows.associate { it.id to addresses(context, it.id) }
        for (row in rows) {
            if (row.outgoing) addresses[row.id]?.firstOrNull { it.second == ADDR_FROM }?.first
                ?.takeIf { it != INSERT_ADDRESS_TOKEN }?.let(SelfNumbers::learn)
        }

        var count = 0
        for (row in rows) {
            val addr = addresses[row.id].orEmpty().filter { it.first != INSERT_ADDRESS_TOKEN }
            val from = addr.firstOrNull { it.second == ADDR_FROM }?.first
            val recipients = addr.filter { it.second == ADDR_TO || it.second == ADDR_CC || it.second == ADDR_BCC }.map { it.first }
            val participants = if (row.outgoing) {
                recipients
            } else {
                SelfNumbers.participants(
                    context, from,
                    addr.filter { it.second == ADDR_TO }.map { it.first },
                    addr.filter { it.second == ADDR_CC }.map { it.first },
                )
            }
            val address = Phone.join(participants)
            if (address.isEmpty()) continue

            val (text, images) = parts(context, row.id)
            val body = listOfNotNull(row.subject?.takeIf { it.isNotBlank() && !text.contains(it) }, text.ifBlank { null })
                .joinToString("\n")
            if (body.isEmpty() && images.isEmpty()) continue

            val id = repo.insert(
                address = address,
                body = body,
                date = row.date,
                outgoing = row.outgoing,
                status = if (row.outgoing) Status.SENT else Status.RECEIVED,
                read = row.outgoing || row.read,
                notify = false,
                kind = Kind.MMS,
                sender = if (row.outgoing) null else from,
                attachments = images,
                subId = row.subId,
            )
            if (id != -1L) count++
        }
        return count
    }

    private fun addresses(context: Context, mmsId: Long): List<Pair<String, Int>> =
        context.contentResolver.query(
            Uri.parse("content://mms/$mmsId/addr"),
            arrayOf(Telephony.Mms.Addr.ADDRESS, Telephony.Mms.Addr.TYPE),
            null, null, null
        )?.use { c ->
            buildList {
                while (c.moveToNext()) {
                    val a = c.getString(0) ?: continue
                    add(a to c.getInt(1))
                }
            }
        }.orEmpty()

    private fun parts(context: Context, mmsId: Long): Pair<String, List<NewAttachment>> {
        val text = StringBuilder()
        val images = ArrayList<NewAttachment>()
        context.contentResolver.query(
            Uri.parse("content://mms/part"),
            arrayOf(Telephony.Mms.Part._ID, Telephony.Mms.Part.CONTENT_TYPE, Telephony.Mms.Part.TEXT),
            "${Telephony.Mms.Part.MSG_ID} = ?", arrayOf(mmsId.toString()), null
        )?.use { c ->
            while (c.moveToNext()) {
                val partId = c.getLong(0)
                val type = c.getString(1)?.lowercase() ?: continue
                when {
                    type == "text/plain" -> {
                        val t = c.getString(2) ?: continue
                        if (text.isNotEmpty()) text.append('\n')
                        text.append(t)
                    }
                    type.startsWith("image/") -> {
                        val raw = Images.read(context, Uri.parse("content://mms/part/$partId")) ?: continue
                        val data = if (raw.size <= MAX_STORED_IMAGE) raw else Images.compress(raw, MAX_STORED_IMAGE)
                        if (data != null) images += NewAttachment(type, data)
                    }
                    app.bulles.sms.mms.MediaKind.of(type) != app.bulles.sms.mms.MediaKind.OTHER -> {
                        val raw = Images.read(context, Uri.parse("content://mms/part/$partId")) ?: continue
                        if (raw.size <= 8 * 1024 * 1024) images += NewAttachment(app.bulles.sms.mms.MediaKind.normalizeMime(type), raw)
                    }
                }
            }
        }
        return text.toString() to images
    }
}
