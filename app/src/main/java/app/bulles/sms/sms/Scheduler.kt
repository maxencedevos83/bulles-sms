package app.bulles.sms.sms

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import app.bulles.sms.BullesApp
import app.bulles.sms.data.NewAttachment
import app.bulles.sms.data.Status
import kotlin.concurrent.thread

/**
 * Envois programmés : le message est enregistré (état « programmé », date = heure d'envoi)
 * et une alarme le transmet au bon moment.
 */
object Scheduler {
    const val ACTION_SEND = "app.bulles.sms.SCHEDULED_SEND"
    const val EXTRA_MESSAGE_ID = "message_id"

    /** Enregistre le message programmé et pose l'alarme. À appeler hors du thread principal. */
    fun schedule(context: Context, address: String, body: String, attachments: List<NewAttachment>, at: Long) {
        val repo = BullesApp.repo(context)
        val id = repo.insert(
            address = address,
            body = body,
            date = at,
            outgoing = true,
            status = Status.SCHEDULED,
            read = true,
            kind = if (attachments.isEmpty() && !app.bulles.sms.data.Phone.isGroup(address)) app.bulles.sms.data.Kind.SMS else app.bulles.sms.data.Kind.MMS,
            attachments = attachments,
        )
        if (id != -1L) setAlarm(context, id, at)
    }

    fun setAlarm(context: Context, id: Long, at: Long) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(
            context,
            id.toInt(),
            Intent(context, ScheduledSendReceiver::class.java).setAction(ACTION_SEND).putExtra(EXTRA_MESSAGE_ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val exact = Build.VERSION.SDK_INT < 31 || runCatching { alarms.canScheduleExactAlarms() }.getOrDefault(false)
        try {
            if (exact) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
            } else {
                // Sans l'autorisation « alarmes exactes », Android peut décaler de quelques minutes.
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
            }
        } catch (e: SecurityException) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        }
    }

    /** Envoie maintenant un message programmé (alarme ou bouton « Envoyer maintenant »). */
    fun sendNow(context: Context, id: Long) {
        val repo = BullesApp.repo(context)
        val message = repo.message(id) ?: return
        if (message.status != Status.SCHEDULED) return
        val attachments = message.attachments.mapNotNull { a -> repo.attachmentData(a.id)?.let { NewAttachment(a.mime, it) } }
        repo.deleteMessage(id)
        Outbox.send(context, message.address, message.body, attachments)
    }

    /** Après un redémarrage, les alarmes sont perdues : on les repose (ou on envoie le retard). */
    fun restore(context: Context) {
        val now = System.currentTimeMillis()
        for ((id, at) in BullesApp.repo(context).scheduled()) {
            if (at <= now) sendNow(context, id) else setAlarm(context, id, at)
        }
    }
}

class ScheduledSendReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(Scheduler.EXTRA_MESSAGE_ID, -1L)
        if (id == -1L) return
        val pending = goAsync()
        thread {
            try {
                Scheduler.sendNow(context, id)
            } finally {
                pending.finish()
            }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        thread {
            try {
                Scheduler.restore(context)
                Reminders.restore(context)
                app.bulles.sms.pc.PcLinkService.start(context)
            } finally {
                pending.finish()
            }
        }
    }
}
