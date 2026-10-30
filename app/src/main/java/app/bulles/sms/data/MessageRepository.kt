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

    private fun notifyChanged() = _changes.update { it + 1 }

    @Synchronized
    fun insert(
        address: String,
        body: String,
        date: Long,
        outgoing: Boolean,
        status: Int,
        read: Boolean,
        notify: Boolean = true,
    ): Long {
        val values = ContentValues().apply {
            put("thread_key", Phone.key(address))
            put("address", address)
            put("body", body)
            put("date", date)
            put("outgoing", if (outgoing) 1 else 0)
            put("status", status)
            put("read", if (read) 1 else 0)
        }
        val id = db.insert("messages", SQLiteDatabase.CONFLICT_IGNORE, values)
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
                   (SELECT COUNT(*) FROM messages u WHERE u.thread_key = m.thread_key AND u.read = 0)
            FROM messages m
            WHERE m.id = (SELECT x.id FROM messages x WHERE x.thread_key = m.thread_key
                          ORDER BY x.date DESC, x.id DESC LIMIT 1)
            ORDER BY m.date DESC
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
                        )
                    )
                }
            }
        }
    }

    fun messages(threadKey: String): List<Message> =
        db.query(
            "SELECT id, address, body, date, outgoing, status, read FROM messages " +
                "WHERE thread_key = ? ORDER BY date ASC, id ASC",
            arrayOf(threadKey)
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(
                        Message(
                            id = c.getLong(0),
                            address = c.getString(1),
                            body = c.getString(2),
                            date = c.getLong(3),
                            outgoing = c.getInt(4) == 1,
                            status = c.getInt(5),
                            read = c.getInt(6) == 1,
                        )
                    )
                }
            }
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

    @Synchronized
    fun deleteMessage(id: Long) {
        db.delete("messages", "id = ?", arrayOf(id))
        notifyChanged()
    }

    @Synchronized
    fun deleteConversation(threadKey: String) {
        db.delete("messages", "thread_key = ?", arrayOf(threadKey))
        notifyChanged()
    }
}
