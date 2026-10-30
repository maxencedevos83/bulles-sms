package app.bulles.sms.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Les MMS ne sont pas encore pris en charge : on prévient l'utilisateur. */
class MmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Notifications.showMmsUnsupported(context)
    }
}
