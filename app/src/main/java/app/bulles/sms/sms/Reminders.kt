package app.bulles.sms.sms

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import app.bulles.sms.BullesApp
import app.bulles.sms.data.Phone
import app.bulles.sms.data.Settings
import kotlin.concurrent.thread

/** Rappels « répondre plus tard » posés sur un message. */
object Reminders {
    const val EXTRA_ID = "reminder_id"

    fun add(context: Context, address: String, messageId: Long, at: Long) {
        val id = BullesApp.repo(context).addReminder(address, messageId, at)
        if (id != -1L) setAlarm(context, id, at)
    }

    fun setAlarm(context: Context, id: Long, at: Long) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(
            context,
            (id + 500_000).toInt(),
            Intent(context, ReminderReceiver::class.java).putExtra(EXTRA_ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val exact = Build.VERSION.SDK_INT < 31 || runCatching { alarms.canScheduleExactAlarms() }.getOrDefault(false)
        try {
            if (exact) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        } catch (e: SecurityException) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        }
    }

    fun fire(context: Context, id: Long) {
        val repo = BullesApp.repo(context)
        val reminder = repo.reminder(id) ?: return
        repo.deleteReminder(id)
        val body = repo.message(reminder.messageId)?.body.orEmpty()
        Notifications.showReminder(context, id, reminder.address, body)
    }

    fun restore(context: Context) {
        val now = System.currentTimeMillis()
        for (r in BullesApp.repo(context).reminders()) {
            if (r.at <= now) fire(context, r.id) else setAlarm(context, r.id, r.at)
        }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(Reminders.EXTRA_ID, -1L)
        if (id == -1L) return
        val pending = goAsync()
        thread {
            try {
                Reminders.fire(context, id)
            } finally {
                pending.finish()
            }
        }
    }
}

/** Filtre des expéditeurs inconnus : ni dans les contacts, ni déjà écrit par moi. */
object UnknownFilter {
    /** À appeler après l'enregistrement d'un message reçu. Vrai si la conversation est filtrée. */
    fun apply(context: Context, address: String): Boolean {
        if (!Settings(context).filterUnknown || Phone.isGroup(address)) return false
        val repo = BullesApp.repo(context)
        val key = Phone.key(address)
        val info = repo.threadInfo(key)
        if (info.unknown) return true
        if (!app.bulles.sms.data.Contacts.hasPermission(context)) return false
        if (app.bulles.sms.data.Contacts.name(context, address) != null || repo.hasOutgoing(key)) return false
        // Les numéros courts (banque, livraison…) ou alphanumériques restent filtrés aussi.
        repo.setUnknown(key, true)
        return true
    }
}
