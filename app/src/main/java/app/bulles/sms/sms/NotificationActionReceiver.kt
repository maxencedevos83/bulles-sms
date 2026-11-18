package app.bulles.sms.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import app.bulles.sms.BullesApp
import app.bulles.sms.data.Phone
import kotlin.concurrent.thread

/** Boutons « Répondre », « Copier le code » et « Marquer comme lu » des notifications. */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val address = intent.getStringExtra(Notifications.EXTRA_ADDRESS) ?: return
        if (intent.action == Notifications.ACTION_COPY_CODE) {
            intent.getStringExtra(Notifications.EXTRA_CODE)?.let { code ->
                OtpCodes.copy(context, code)
                android.widget.Toast.makeText(context, "Code $code copié", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        val reply = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(Notifications.KEY_REPLY)
            ?.toString()
            ?.trim()
        val pending = goAsync()
        thread {
            try {
                val repo = BullesApp.repo(context)
                val key = Phone.key(address)
                when (intent.action) {
                    Notifications.ACTION_REPLY -> if (!reply.isNullOrEmpty()) {
                        Outbox.send(context, address, reply)
                        Sounds.playSend(context)
                    }
                    Notifications.ACTION_MARK_READ -> Unit
                }
                repo.markRead(key)
                Notifications.cancel(context, key)
            } finally {
                pending.finish()
            }
        }
    }
}
