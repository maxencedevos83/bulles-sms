package app.bulles.sms.sms

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.bulles.sms.BullesApp
import app.bulles.sms.data.Status

/** Met à jour l'état d'un SMS envoyé : envoyé, distribué ou échec. */
class SmsStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(SmsSender.EXTRA_MESSAGE_ID, -1L)
        if (id == -1L) return
        val repo = BullesApp.repo(context)
        when (intent.action) {
            SmsSender.ACTION_SENT ->
                if (resultCode == Activity.RESULT_OK) {
                    repo.updateStatus(id, Status.SENT, onlyIfStatus = Status.PENDING)
                } else {
                    repo.updateStatus(id, Status.FAILED)
                }
            SmsSender.ACTION_DELIVERED ->
                repo.updateStatus(id, Status.DELIVERED, onlyIfStatus = Status.SENT)
        }
    }
}
