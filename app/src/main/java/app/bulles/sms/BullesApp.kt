package app.bulles.sms

import android.app.Application
import android.content.Context
import app.bulles.sms.data.MessageRepository
import app.bulles.sms.data.SecureDatabase
import app.bulles.sms.security.AppLock
import app.bulles.sms.sms.Notifications

class BullesApp : Application() {

    lateinit var repository: MessageRepository
        private set

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        System.loadLibrary("sqlcipher")
        repository = MessageRepository(SecureDatabase.open(this))
        Notifications.createChannel(this)
        AppLock.init(this)
        app.bulles.sms.ui.Appearance.load(this)
        // Hors du fil principal pour ne pas retarder l'affichage : sons, fichiers temporaires,
        // corbeille de plus de 30 jours et codes de validation expirés.
        Thread {
            runCatching { app.bulles.sms.sms.Sounds.preload(this) }
            runCatching { app.bulles.sms.ui.MediaFiles.clear(this) }
            runCatching { repository.housekeeping() }
        }.start()
    }

    companion object {
        fun repo(context: Context): MessageRepository =
            (context.applicationContext as BullesApp).repository
    }
}
