package app.bulles.sms.data

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

/** Base SQLCipher (AES-256) : les messages ne sont jamais stockés en clair sur le disque. */
object SecureDatabase {
    private const val NAME = "bulles.db"
    private const val VERSION = 1

    fun open(context: Context): SupportSQLiteDatabase {
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(NAME)
            .callback(object : SupportSQLiteOpenHelper.Callback(VERSION) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE messages (
                            id INTEGER PRIMARY KEY AUTOINCREMENT,
                            thread_key TEXT NOT NULL,
                            address TEXT NOT NULL,
                            body TEXT NOT NULL,
                            date INTEGER NOT NULL,
                            outgoing INTEGER NOT NULL,
                            status INTEGER NOT NULL,
                            read INTEGER NOT NULL
                        )
                        """.trimIndent()
                    )
                    db.execSQL("CREATE INDEX idx_messages_thread ON messages(thread_key, date)")
                    db.execSQL(
                        "CREATE UNIQUE INDEX idx_messages_dedup ON messages(thread_key, date, outgoing, body)"
                    )
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        return SupportOpenHelperFactory(DatabaseKey.get(context)).create(config).writableDatabase
    }
}
