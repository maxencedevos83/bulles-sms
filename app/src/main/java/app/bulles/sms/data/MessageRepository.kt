package app.bulles.sms.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class MessageRepository(private val db: SupportSQLiteDatabase) {

    private val _changes = MutableStateFlow(0L)

    /** Incrémenté à chaque modification : l'interface recharge ses données. */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    fun notifyChanged() = _changes.update { it + 1 }

    @Synchronized
    fun insert(
        address: String,
        body: String,
        date: Long,
        outgoing: Boolean,
        status: Int,
        read: Boolean,
        notify: Boolean = true,
        kind: Int = Kind.SMS,
        sender: String? = null,
        attachments: List<NewAttachment> = emptyList(),
        mmsUrl: String? = null,
        mmsTransactionId: String? = null,
        replyTo: Long? = null,
        subId: Int? = null,
        expiresAt: Long? = null,
    ): Long {
        val values = ContentValues().apply {
            put("thread_key", Phone.key(address))
            put("address", address)
            put("body", body)
            put("date", date)
            put("outgoing", if (outgoing) 1 else 0)
            put("status", status)
            put("read", if (read) 1 else 0)
            put("kind", kind)
            put("sender", sender)
            put("mms_url", mmsUrl)
            put("mms_txid", mmsTransactionId)
            put("reply_to", replyTo)
            put("sub_id", subId)
            put("expires_at", expiresAt)
        }
        db.beginTransaction()
        val id: Long
        try {
            id = db.insert("messages", SQLiteDatabase.CONFLICT_IGNORE, values)
            if (id != -1L) {
                for (a in attachments) {
                    db.insert("attachments", SQLiteDatabase.CONFLICT_NONE, ContentValues().apply {
                        put("message_id", id)
                        put("mime", a.mime)
                        put("data", a.data)
                    })
                }
            }
            // Un nouveau message reçu fait réapparaître une conversation archivée.
            if (id != -1L && !outgoing) {
                db.execSQL("UPDATE threads SET archived = 0 WHERE thread_key = ?", arrayOf(Phone.key(address)))
            }
            // Répondre à un expéditeur inconnu l'accepte.
            if (id != -1L && outgoing) {
                db.execSQL("UPDATE threads SET unknown = 0 WHERE thread_key = ?", arrayOf(Phone.key(address)))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (notify) notifyChanged()
        return id
    }

    fun <T> inTransaction(block: () -> T): T {
        db.beginTransaction()
        try {
            val result = block()
            db.setTransactionSuccessful()
            return result
        } finally {
            db.endTransaction()
            notifyChanged()
        }
    }

    fun conversations(): List<Conversation> {
        val sql = """
            SELECT m.thread_key, m.address, m.body, m.date, m.outgoing,
                   (SELECT COUNT(*) FROM messages u WHERE u.thread_key = m.thread_key AND u.read = 0),
                   (SELECT a.mime FROM attachments a WHERE a.message_id = m.id ORDER BY a.id LIMIT 1),
                   COALESCE(t.pinned, 0), COALESCE(t.archived, 0),
                   COALESCE(t.muted, 0), t.name, t.draft, COALESCE(t.unknown, 0),
                   (SELECT s.sub_id FROM messages s WHERE s.thread_key = m.thread_key AND s.sub_id IS NOT NULL
                    ORDER BY s.date DESC LIMIT 1),
                   COALESCE(t.hidden, 0)
            FROM messages m
            LEFT JOIN threads t ON t.thread_key = m.thread_key
            WHERE m.id = (SELECT x.id FROM messages x WHERE x.thread_key = m.thread_key
                          ORDER BY x.date DESC, x.id DESC LIMIT 1)
            ORDER BY COALESCE(t.pinned, 0) DESC, m.date DESC
        """.trimIndent()
        return db.query(sql, emptyArray<Any?>()).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(
                        Conversation(
                            key = c.getString(0),
                            address = c.getString(1),
                            lastBody = c.getString(2),
                            lastDate = c.getLong(3),
                            lastOutgoing = c.getInt(4) == 1,
                            unread = c.getInt(5),
                            lastHasImage = c.getString(6)?.startsWith("image/") == true,
                            lastMime = c.getString(6),
                            pinned = c.getInt(7) == 1,
                            archived = c.getInt(8) == 1,
                            muted = c.getInt(9) == 1,
                            groupName = c.getString(10),
                            draft = c.getString(11),
                            unknown = c.getInt(12) == 1,
                            subId = if (c.isNull(13)) null else c.getInt(13),
                            hidden = c.getInt(14) == 1,
                        )
                    )
                }
            }
        }
    }

    fun messages(threadKey: String): List<Message> = loadMessages("m.thread_key = ?", arrayOf(threadKey))

    fun message(id: Long): Message? = loadMessages("m.id = ?", arrayOf(id)).firstOrNull()

    /** Messages programmés : (id, heure d'envoi). */
    fun scheduled(): List<Pair<Long, Long>> =
        db.query("SELECT id, date FROM messages WHERE status = ?", arrayOf(Status.SCHEDULED)).use { c ->
            buildList { while (c.moveToNext()) add(c.getLong(0) to c.getLong(1)) }
        }

    private fun loadMessages(where: String, args: Array<Any>): List<Message> =
        db.query(
            """
            SELECT m.id, m.address, m.body, m.date, m.outgoing, m.status, m.read, m.kind, m.sender,
                   (SELECT group_concat(a.id || ':' || a.mime, '|') FROM attachments a WHERE a.message_id = m.id),
                   (SELECT group_concat((CASE WHEN r.sender = '' THEN '1' ELSE '0' END) || r.emoji, '|') FROM reactions r WHERE r.message_id = m.id),
                   m.reply_to, (SELECT q.body FROM messages q WHERE q.id = m.reply_to)
            FROM messages m WHERE $where ORDER BY m.date ASC, m.id ASC
            """.trimIndent(),
            args
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val attachments = c.getString(9).orEmpty()
                        .split('|')
                        .filter { it.isNotEmpty() }
                        .map { Attachment(it.substringBefore(':').toLong(), it.substringAfter(':')) }
                    add(
                        Message(
                            id = c.getLong(0),
                            address = c.getString(1),
                            body = c.getString(2),
                            date = c.getLong(3),
                            outgoing = c.getInt(4) == 1,
                            status = c.getInt(5),
                            read = c.getInt(6) == 1,
                            kind = c.getInt(7),
                            sender = c.getString(8),
                            attachments = attachments,
                            reactions = c.getString(10).orEmpty().split('|').filter { it.length > 1 }
                                .map { Reaction(it.substring(1), it[0] == '1') },
                            replyTo = if (c.isNull(11)) null else c.getLong(11),
                            replyBody = c.getString(12),
                        )
                    )
                }
            }
        }

    /** Derniers messages d'une conversation (pour Bulles sur PC). */
    fun recentMessages(threadKey: String, limit: Int): List<Message> =
        loadMessages(
            "m.thread_key = ? AND m.id IN (SELECT r.id FROM messages r WHERE r.thread_key = ? ORDER BY r.date DESC, r.id DESC LIMIT $limit)",
            arrayOf(threadKey, threadKey)
        )

    /** Messages reçus après [id] (pour prévenir le PC). */
    fun incomingAfter(id: Long): List<Message> = loadMessages("m.id > ? AND m.outgoing = 0", arrayOf(id))

    fun maxMessageId(): Long =
        db.query("SELECT COALESCE(MAX(id), 0) FROM messages", emptyArray<Any?>()).use { if (it.moveToFirst()) it.getLong(0) else 0L }

    /** Messages dont le texte contient [query] (sans tenir compte des majuscules). */
    fun search(query: String, limit: Int = 200): List<SearchHit> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        val pattern = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        return db.query(
            "SELECT id, address, body, date, outgoing FROM messages WHERE body LIKE ? ESCAPE '\\' ORDER BY date DESC LIMIT $limit",
            arrayOf(pattern)
        ).use { c ->
            buildList {
                while (c.moveToNext()) add(SearchHit(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3), c.getInt(4) == 1))
            }
        }
    }

    @Synchronized
    fun setPinned(threadKey: String, pinned: Boolean) = setThreadFlag(threadKey, "pinned", pinned)

    @Synchronized
    fun setArchived(threadKey: String, archived: Boolean) = setThreadFlag(threadKey, "archived", archived)

    private fun setThreadFlag(threadKey: String, column: String, value: Boolean) =
        setThreadValue(threadKey, column, if (value) 1 else 0)

    private fun setThreadValue(threadKey: String, column: String, value: Any?, notify: Boolean = true) {
        db.execSQL("INSERT OR IGNORE INTO threads (thread_key) VALUES (?)", arrayOf(threadKey))
        db.execSQL("UPDATE threads SET $column = ? WHERE thread_key = ?", arrayOf(value, threadKey))
        if (notify) notifyChanged()
    }

    /** SIM de la conversation : celle de son dernier message dont la SIM est connue. */
    fun lastSubId(threadKey: String): Int? =
        db.query(
            "SELECT sub_id FROM messages WHERE thread_key = ? AND sub_id IS NOT NULL ORDER BY date DESC LIMIT 1",
            arrayOf(threadKey)
        ).use { if (it.moveToFirst()) it.getInt(0) else null }

    fun subIdOf(messageId: Long): Int? =
        db.query("SELECT sub_id FROM messages WHERE id = ?", arrayOf(messageId)).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getInt(0) else null
        }

    /** Complète la SIM d'un message déjà importé (sans toucher au reste). */
    fun fillSubId(address: String, date: Long, subId: Int) {
        db.execSQL(
            "UPDATE messages SET sub_id = ? WHERE thread_key = ? AND date = ? AND sub_id IS NULL",
            arrayOf<Any>(subId, Phone.key(address), date)
        )
    }

    /** MMS : la date (à la seconde) suffit pour les retrouver. */
    fun fillSubIdByDate(date: Long, subId: Int) {
        db.execSQL("UPDATE messages SET sub_id = ? WHERE date = ? AND kind = ? AND sub_id IS NULL", arrayOf<Any>(subId, date, Kind.MMS))
    }

    @Synchronized
    fun setMuted(threadKey: String, muted: Boolean) = setThreadFlag(threadKey, "muted", muted)

    @Synchronized
    fun setUnknown(threadKey: String, unknown: Boolean) = setThreadFlag(threadKey, "unknown", unknown)

    @Synchronized
    fun setDraft(threadKey: String, draft: String?) {
        val current = threadInfo(threadKey).draft
        val value = draft?.takeIf { it.isNotBlank() }
        if (current != value) setThreadValue(threadKey, "draft", value)
    }

    @Synchronized
    fun setGroupName(threadKey: String, name: String?) = setThreadValue(threadKey, "name", name?.trim()?.takeIf { it.isNotEmpty() })

    @Synchronized
    fun setGroupPhoto(threadKey: String, photo: ByteArray?) = setThreadValue(threadKey, "photo", photo)

    fun groupPhoto(threadKey: String): ByteArray? =
        db.query("SELECT photo FROM threads WHERE thread_key = ?", arrayOf(threadKey)).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getBlob(0) else null
        }

    fun threadInfo(threadKey: String): ThreadInfo =
        db.query("SELECT draft, muted, name, unknown, hidden FROM threads WHERE thread_key = ?", arrayOf(threadKey)).use { c ->
            if (c.moveToFirst()) ThreadInfo(c.getString(0), c.getInt(1) == 1, c.getString(2), c.getInt(3) == 1, c.getInt(4) == 1) else ThreadInfo()
        }

    /** Vrai si j'ai déjà écrit dans cette conversation (l'expéditeur n'est donc pas un inconnu). */
    fun hasOutgoing(threadKey: String): Boolean =
        db.query("SELECT 1 FROM messages WHERE thread_key = ? AND outgoing = 1 LIMIT 1", arrayOf(threadKey)).use { it.moveToFirst() }

    @Synchronized
    fun addReminder(address: String, messageId: Long, at: Long): Long =
        db.insert("reminders", SQLiteDatabase.CONFLICT_NONE, ContentValues().apply {
            put("address", address)
            put("message_id", messageId)
            put("at", at)
        })

    /** Rappels en attente : (id, adresse, id du message, heure). */
    fun reminders(): List<Reminder> =
        db.query("SELECT id, address, message_id, at FROM reminders", emptyArray<Any?>()).use { c ->
            buildList { while (c.moveToNext()) add(Reminder(c.getLong(0), c.getString(1), c.getLong(2), c.getLong(3))) }
        }

    fun reminder(id: Long): Reminder? = reminders().firstOrNull { it.id == id }

    @Synchronized
    fun deleteReminder(id: Long) {
        db.delete("reminders", "id = ?", arrayOf(id))
    }

    fun isBlocked(address: String): Boolean =
        db.query("SELECT 1 FROM blocked WHERE key = ?", arrayOf(Phone.singleKey(address))).use { it.moveToFirst() }

    @Synchronized
    fun block(address: String) {
        db.insert("blocked", SQLiteDatabase.CONFLICT_REPLACE, ContentValues().apply {
            put("key", Phone.singleKey(address))
            put("address", address)
        })
        notifyChanged()
    }

    @Synchronized
    fun unblock(key: String) {
        db.delete("blocked", "key = ?", arrayOf(key))
        notifyChanged()
    }

    /** Numéros bloqués : (clé, numéro tel que saisi). */
    fun blockedNumbers(): List<Pair<String, String>> =
        db.query("SELECT key, address FROM blocked ORDER BY address", emptyArray<Any?>()).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0) to c.getString(1)) }
        }

    /** Parcourt tous les messages (hors MMS non téléchargés) pour la sauvegarde. */
    fun forEachMessageForBackup(block: (BackupMessage) -> Unit) {
        var lastId = 0L
        while (true) {
            // Par pages, pour ne jamais garder toutes les photos en mémoire.
            val page = db.query(
                "SELECT id, address, body, date, outgoing, status, read, kind, sender FROM messages WHERE id > ? AND kind != ? ORDER BY id LIMIT 200",
                arrayOf(lastId, Kind.MMS_PENDING)
            ).use { c ->
                buildList {
                    while (c.moveToNext()) {
                        add(listOf(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3), c.getInt(4) == 1, c.getInt(5), c.getInt(6) == 1, c.getInt(7), c.getString(8)))
                    }
                }
            }
            if (page.isEmpty()) return
            for (r in page) {
                val id = r[0] as Long
                lastId = id
                val attachments = db.query("SELECT mime, data FROM attachments WHERE message_id = ? ORDER BY id", arrayOf(id)).use { c ->
                    buildList { while (c.moveToNext()) add(NewAttachment(c.getString(0), c.getBlob(1))) }
                }
                val reactions = db.query("SELECT sender, emoji FROM reactions WHERE message_id = ?", arrayOf(id)).use { c ->
                    buildList { while (c.moveToNext()) add(c.getString(0) to c.getString(1)) }
                }
                block(
                    BackupMessage(
                        address = r[1] as String, body = r[2] as String, date = r[3] as Long, outgoing = r[4] as Boolean,
                        status = r[5] as Int, read = r[6] as Boolean, kind = r[7] as Int, sender = r[8] as String?,
                        attachments = attachments, reactions = reactions,
                    )
                )
            }
        }
    }

    /** Conversations épinglées / archivées : clé → (épinglée, archivée). */
    fun threadFlags(): List<Pair<String, Pair<Boolean, Boolean>>> =
        db.query("SELECT thread_key, pinned, archived FROM threads", emptyArray<Any?>()).use { c ->
            buildList { while (c.moveToNext()) add(Pair(c.getString(0), Pair(c.getInt(1) == 1, c.getInt(2) == 1))) }
        }

    @Synchronized
    fun restoreReaction(messageId: Long, sender: String, emoji: String) {
        db.insert("reactions", SQLiteDatabase.CONFLICT_REPLACE, ContentValues().apply {
            put("message_id", messageId)
            put("sender", sender)
            put("emoji", emoji)
        })
    }

    fun attachmentData(id: Long): ByteArray? =
        db.query("SELECT data FROM attachments WHERE id = ?", arrayOf(id)).use { c ->
            if (c.moveToFirst()) c.getBlob(0) else null
        }

    /** Adresse de téléchargement d'un MMS en attente. */
    fun pendingMms(id: Long): Pair<String, String?>? =
        db.query("SELECT mms_url, mms_txid FROM messages WHERE id = ? AND kind = ?", arrayOf(id, Kind.MMS_PENDING)).use { c ->
            if (c.moveToFirst() && c.getString(0) != null) c.getString(0) to c.getString(1) else null
        }

    fun hasMmsTransaction(transactionId: String): Boolean =
        db.query("SELECT 1 FROM messages WHERE mms_txid = ? LIMIT 1", arrayOf(transactionId)).use { it.moveToFirst() }

    @Synchronized
    fun markAllRead(): Int {
        val values = ContentValues().apply { put("read", 1) }
        val n = db.update("messages", SQLiteDatabase.CONFLICT_NONE, values, "read = 0", emptyArray<Any?>())
        if (n > 0) notifyChanged()
        return n
    }

    @Synchronized
    fun markRead(threadKey: String) {
        val values = ContentValues().apply { put("read", 1) }
        val n = db.update("messages", SQLiteDatabase.CONFLICT_NONE, values, "thread_key = ? AND read = 0", arrayOf(threadKey))
        if (n > 0) notifyChanged()
    }

    @Synchronized
    fun updateStatus(id: Long, status: Int, onlyIfStatus: Int? = null) {
        val values = ContentValues().apply { put("status", status) }
        if (onlyIfStatus == null) {
            db.update("messages", SQLiteDatabase.CONFLICT_NONE, values, "id = ?", arrayOf(id))
        } else {
            db.update("messages", SQLiteDatabase.CONFLICT_NONE, values, "id = ? AND status = ?", arrayOf(id, onlyIfStatus))
        }
        notifyChanged()
    }

    /**
     * Trouve le message visé par une réaction reçue dans [threadKey] (le plus récent dont le
     * texte correspond, ou la dernière photo), puis enregistre ou retire la réaction.
     * Renvoie le texte du message visé, ou null si rien ne correspond.
     */
    @Synchronized
    fun applyReaction(
        threadKey: String,
        sender: String,
        parsed: Reactions.Parsed,
        mine: Boolean = false,
        excludeId: Long = -1L,
    ): String? {
        val candidates = db.query(
            """
            SELECT m.id, m.body, EXISTS (SELECT 1 FROM attachments a WHERE a.message_id = m.id)
            FROM messages m WHERE m.thread_key = ? AND m.kind != ? AND m.id != ? ORDER BY m.date DESC, m.id DESC LIMIT 300
            """.trimIndent(),
            arrayOf(threadKey, Kind.MMS_PENDING, excludeId)
        ).use { c ->
            buildList { while (c.moveToNext()) add(Triple(c.getLong(0), c.getString(1), c.getInt(2) == 1)) }
        }
        val target = candidates.firstOrNull { (_, body, hasImage) ->
            if (parsed.targetIsImage) hasImage else parsed.target != null && Reactions.matches(body, parsed.target)
        } ?: return null
        val who = if (mine) "" else sender
        db.delete("reactions", "message_id = ? AND sender = ?", arrayOf(target.first, who))
        if (!parsed.removed) {
            db.insert("reactions", SQLiteDatabase.CONFLICT_REPLACE, ContentValues().apply {
                put("message_id", target.first)
                put("sender", who)
                put("emoji", parsed.emoji)
            })
        }
        notifyChanged()
        return target.second.ifBlank { "une photo" }
    }

    /** Transforme les anciens messages « A aimé « … » » déjà importés en réactions. */
    fun convertReactionTexts(): Int {
        val rows = db.query(
            "SELECT id, thread_key, address, sender, outgoing, body FROM messages WHERE kind != ? ORDER BY date ASC",
            arrayOf(Kind.MMS_PENDING)
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val body = c.getString(5)
                    if (body.length < 400 && (body.contains('«') || body.contains('“') || body.contains('"') || body.contains(" image") || body.contains(" photo"))) {
                        add(listOf(c.getLong(0), c.getString(1), c.getString(3) ?: c.getString(2), c.getInt(4) == 1, body))
                    }
                }
            }
        }
        var count = 0
        for (r in rows) {
            val parsed = Reactions.parse(r[4] as String) ?: continue
            val id = r[0] as Long
            if (applyReaction(r[1] as String, r[2] as String, parsed, mine = r[3] as Boolean, excludeId = id) != null) {
                deleteMessage(id)
                count++
            }
        }
        return count
    }

    @Synchronized
    fun setMyReaction(messageId: Long, emoji: String?) {
        db.delete("reactions", "message_id = ? AND sender = ''", arrayOf(messageId))
        if (emoji != null) {
            db.insert("reactions", SQLiteDatabase.CONFLICT_REPLACE, ContentValues().apply {
                put("message_id", messageId)
                put("sender", "")
                put("emoji", emoji)
            })
        }
        notifyChanged()
    }

    @Synchronized
    fun deleteMessage(id: Long) {
        db.delete("reactions", "message_id = ?", arrayOf(id))
        db.delete("attachments", "message_id = ?", arrayOf(id))
        db.delete("messages", "id = ?", arrayOf(id))
        notifyChanged()
    }

    @Synchronized
    fun deleteConversation(threadKey: String) {
        db.delete("reactions", "message_id IN (SELECT id FROM messages WHERE thread_key = ?)", arrayOf(threadKey))
        db.delete("attachments", "message_id IN (SELECT id FROM messages WHERE thread_key = ?)", arrayOf(threadKey))
        db.delete("messages", "thread_key = ?", arrayOf(threadKey))
        db.delete("threads", "thread_key = ?", arrayOf(threadKey))
        notifyChanged()
    }

    // ---------------------------------------------------------------- Récemment supprimés

    private val trashColumns = "id, thread_key, address, body, date, outgoing, status, read, sender, kind, " +
        "mms_url, mms_txid, reply_to, sub_id, expires_at"

    /** Met un message à la corbeille (récupérable pendant 30 jours). */
    @Synchronized
    fun trashMessage(id: Long) {
        moveToTrash("id = ?", arrayOf(id))
        notifyChanged()
    }

    /** Met toute une conversation à la corbeille. */
    @Synchronized
    fun trashConversation(threadKey: String) {
        moveToTrash("thread_key = ?", arrayOf(threadKey))
        db.delete("threads", "thread_key = ?", arrayOf(threadKey))
        notifyChanged()
    }

    private fun moveToTrash(where: String, args: Array<Any>) {
        db.beginTransaction()
        try {
            db.execSQL(
                "INSERT OR REPLACE INTO trash ($trashColumns, deleted_at) " +
                    "SELECT $trashColumns, ${System.currentTimeMillis()} FROM messages WHERE $where",
                args
            )
            db.execSQL("DELETE FROM messages WHERE $where", args)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun trashed(): List<TrashedMessage> =
        db.query(
            """
            SELECT t.id, t.address, t.body, t.date, t.outgoing, t.deleted_at,
                   (SELECT a.mime FROM attachments a WHERE a.message_id = t.id ORDER BY a.id LIMIT 1)
            FROM trash t ORDER BY t.deleted_at DESC, t.date DESC
            """.trimIndent(),
            emptyArray<Any?>()
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(TrashedMessage(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3), c.getInt(4) == 1, c.getLong(5), c.getString(6)))
                }
            }
        }

    /** Remet des messages de la corbeille dans leur conversation. */
    @Synchronized
    fun restore(ids: List<Long>) {
        if (ids.isEmpty()) return
        db.beginTransaction()
        try {
            for (id in ids) {
                db.execSQL("INSERT OR IGNORE INTO messages ($trashColumns) SELECT $trashColumns FROM trash WHERE id = ?", arrayOf(id))
                db.execSQL("DELETE FROM trash WHERE id = ?", arrayOf(id))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        notifyChanged()
    }

    /** Supprime définitivement des messages de la corbeille, avec leurs pièces jointes. */
    @Synchronized
    fun purgeTrash(ids: List<Long>) {
        db.beginTransaction()
        try {
            for (id in ids) {
                db.delete("reactions", "message_id = ?", arrayOf(id))
                db.delete("attachments", "message_id = ?", arrayOf(id))
                db.delete("trash", "id = ?", arrayOf(id))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        notifyChanged()
    }

    /**
     * Ménage : corbeille de plus de 30 jours, et codes de validation arrivés à expiration.
     * Appelé au démarrage et à chaque message reçu.
     */
    fun housekeeping(now: Long = System.currentTimeMillis()) {
        val old = db.query("SELECT id FROM trash WHERE deleted_at < ?", arrayOf(now - TRASH_DAYS * 86_400_000L)).use { c ->
            buildList { while (c.moveToNext()) add(c.getLong(0)) }
        }
        if (old.isNotEmpty()) purgeTrash(old)
        val expired = db.query("SELECT id FROM messages WHERE expires_at IS NOT NULL AND expires_at < ?", arrayOf(now)).use { c ->
            buildList { while (c.moveToNext()) add(c.getLong(0)) }
        }
        for (id in expired) deleteMessage(id)
    }

    // ---------------------------------------------------------------- Conversations masquées

    @Synchronized
    fun setHidden(threadKey: String, hidden: Boolean) = setThreadFlag(threadKey, "hidden", hidden)

    fun isHidden(threadKey: String): Boolean =
        db.query("SELECT hidden FROM threads WHERE thread_key = ?", arrayOf(threadKey)).use { c ->
            c.moveToFirst() && c.getInt(0) == 1
        }

    fun hiddenKeys(): Set<String> =
        db.query("SELECT thread_key FROM threads WHERE hidden = 1", emptyArray<Any?>()).use { c ->
            buildSet { while (c.moveToNext()) add(c.getString(0)) }
        }

    // ---------------------------------------------------------------- Infos de la conversation

    fun sharedMedia(threadKey: String): List<SharedMedia> =
        db.query(
            """
            SELECT a.id, a.mime, m.date, m.outgoing FROM attachments a JOIN messages m ON m.id = a.message_id
            WHERE m.thread_key = ? AND (a.mime LIKE 'image/%' OR a.mime LIKE 'video/%')
            ORDER BY m.date DESC, a.id DESC
            """.trimIndent(),
            arrayOf(threadKey)
        ).use { c ->
            buildList { while (c.moveToNext()) add(SharedMedia(c.getLong(0), c.getString(1), c.getLong(2), c.getInt(3) == 1)) }
        }

    fun sharedLinks(threadKey: String): List<SharedLink> =
        db.query(
            "SELECT body, date, outgoing FROM messages WHERE thread_key = ? AND (body LIKE '%http%' OR body LIKE '%www.%') ORDER BY date DESC",
            arrayOf(threadKey)
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    for (url in app.bulles.sms.ui.MessageLinks.urls(c.getString(0))) add(SharedLink(url, c.getLong(1), c.getInt(2) == 1))
                }
            }
        }

    companion object {
        const val TRASH_DAYS = 30
    }
}
