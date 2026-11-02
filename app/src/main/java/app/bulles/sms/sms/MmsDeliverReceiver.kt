package app.bulles.sms.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import app.bulles.sms.BullesApp
import app.bulles.sms.data.Kind
import app.bulles.sms.data.Status
import app.bulles.sms.mms.MmsSender
import app.bulles.sms.mms.Pdu
import kotlin.concurrent.thread

/**
 * L'opérateur annonce un MMS (M-Notification.ind) : on crée un message « en attente »
 * puis on demande au système de le télécharger.
 */
class MmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION) return
        val data = intent.getByteArrayExtra("data") ?: return
        val subId = Sim.fromIntent(intent)
        val pending = goAsync()
        thread {
            try {
                val pdu = try {
                    Pdu.parse(data)
                } catch (e: Exception) {
                    null
                }
                val url = pdu?.contentLocation
                if (pdu != null && pdu.type == Pdu.TYPE_NOTIFICATION_IND && url != null) {
                    val repo = BullesApp.repo(context)
                    if (pdu.from != null && repo.isBlocked(pdu.from)) return@thread
                    if (pdu.transactionId == null || !repo.hasMmsTransaction(pdu.transactionId)) {
                        val id = repo.insert(
                            address = pdu.from ?: "Inconnu",
                            body = "",
                            date = System.currentTimeMillis(),
                            outgoing = false,
                            status = Status.PENDING,
                            read = false,
                            kind = Kind.MMS_PENDING,
                            sender = pdu.from,
                            mmsUrl = url,
                            mmsTransactionId = pdu.transactionId,
                            subId = subId,
                        )
                        if (id != -1L) {
                            pdu.from?.let { UnknownFilter.apply(context, it) }
                            Notifications.showMmsArriving(context, id, pdu.from)
                            MmsSender.download(context, id)
                        }
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
