package app.bulles.sms.data

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

/** Base SQLCipher (AES-256) : les messages ne sont jamais stockés en clair sur le disque. */
object SecureDatabase {
    private const val NAME = "bulles.db"
    private const val VERSION = 7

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
                    upgradeToV2(db)
                    upgradeToV3(db)
                    upgradeToV4(db)
                    upgradeToV5(db)
                    upgradeToV6(db)
                    upgradeToV7(db)
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                    if (oldVersion < 2) upgradeToV2(db)
                    if (oldVersion < 3) upgradeToV3(db)
                    if (oldVersion < 4) upgradeToV4(db)
                    if (oldVersion < 5) upgradeToV5(db)
                    if (oldVersion < 6) upgradeToV6(db)
                    if (oldVersion < 7) upgradeToV7(db)
                }
            })
            .build()
        return SupportOpenHelperFactory(DatabaseKey.get(context)).create(config).writableDatabase
    }

    /** MMS : expéditeur dans les groupes, téléchargement en attente, pièces jointes chiffrées. */
    private fun upgradeToV2(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE messages ADD COLUMN sender TEXT")
        db.execSQL("ALTER TABLE messages ADD COLUMN kind INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE messages ADD COLUMN mms_url TEXT")
        db.execSQL("ALTER TABLE messages ADD COLUMN mms_txid TEXT")
        db.execSQL(
            """
            CREATE TABLE attachments (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                message_id INTEGER NOT NULL REFERENCES messages(id) ON DELETE CASCADE,
                mime TEXT NOT NULL,
                data BLOB NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_attachments_message ON attachments(message_id)")
    }

    /** Réactions (❤️ 👍 …) posées sur un message, une par personne. "" = moi. */
    private fun upgradeToV3(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE reactions (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                message_id INTEGER NOT NULL,
                sender TEXT NOT NULL,
                emoji TEXT NOT NULL,
                UNIQUE(message_id, sender)
            )
            """.trimIndent()
        )
    }

    /** Conversations épinglées ou archivées, numéros bloqués, recherche dans les messages. */
    private fun upgradeToV4(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE threads (thread_key TEXT PRIMARY KEY, pinned INTEGER NOT NULL DEFAULT 0, archived INTEGER NOT NULL DEFAULT 0)"
        )
        db.execSQL("CREATE TABLE blocked (key TEXT PRIMARY KEY, address TEXT NOT NULL)")
    }

    /** SIM qui a reçu ou envoyé chaque message (onglets Perso / Travail). */
    private fun upgradeToV6(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE messages ADD COLUMN sub_id INTEGER")
    }

    /** Citations, brouillons, sourdine, nom et photo de groupe, expéditeurs inconnus, rappels. */
    private fun upgradeToV5(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE messages ADD COLUMN reply_to INTEGER")
        db.execSQL("ALTER TABLE threads ADD COLUMN draft TEXT")
        db.execSQL("ALTER TABLE threads ADD COLUMN muted INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE threads ADD COLUMN name TEXT")
        db.execSQL("ALTER TABLE threads ADD COLUMN photo BLOB")
        db.execSQL("ALTER TABLE threads ADD COLUMN unknown INTEGER NOT NULL DEFAULT 0")
        db.execSQL(
            "CREATE TABLE reminders (id INTEGER PRIMARY KEY AUTOINCREMENT, address TEXT NOT NULL, message_id INTEGER NOT NULL, at INTEGER NOT NULL)"
        )
    }

    /**
     * Corbeille « Récemment supprimés » (les pièces jointes et réactions restent en place,
     * liées au même identifiant), conversations masquées et codes de validation éphémères.
     */
    private fun upgradeToV7(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE messages ADD COLUMN expires_at INTEGER")
        db.execSQL("ALTER TABLE threads ADD COLUMN hidden INTEGER NOT NULL DEFAULT 0")
        db.execSQL(
            """
            CREATE TABLE trash (
                id INTEGER PRIMARY KEY,
                thread_key TEXT NOT NULL,
                address TEXT NOT NULL,
                body TEXT NOT NULL,
                date INTEGER NOT NULL,
                outgoing INTEGER NOT NULL,
                status INTEGER NOT NULL,
                read INTEGER NOT NULL,
                sender TEXT,
                kind INTEGER NOT NULL DEFAULT 0,
                mms_url TEXT,
                mms_txid TEXT,
                reply_to INTEGER,
                sub_id INTEGER,
                expires_at INTEGER,
                deleted_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }
}
