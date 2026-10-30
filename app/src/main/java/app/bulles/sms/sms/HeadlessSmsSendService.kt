package app.bulles.sms.sms

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.telephony.TelephonyManager
import kotlin.concurrent.thread

/** "Répondre par SMS" quand on refuse un appel. */
class HeadlessSmsSendService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT)
        val address = Recipients.fromUri(intent?.data)
        if (intent?.action == TelephonyManager.ACTION_RESPOND_VIA_MESSAGE && !text.isNullOrBlank() && address != null) {
            thread {
                SmsSender.send(applicationContext, address, text)
                stopSelf(startId)
            }
        } else {
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }
}
