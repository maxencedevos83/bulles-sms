package app.bulles.sms.sms

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.bulles.sms.MainActivity
import app.bulles.sms.R
import app.bulles.sms.data.Contacts
import app.bulles.sms.data.Phone
import app.bulles.sms.data.Settings
import app.bulles.sms.security.AppLock

object Notifications {
    private const val CHANNEL_MESSAGES = "messages_v2"
    private const val MMS_NOTIFICATION_ID = 1
    const val EXTRA_ADDRESS = "address"
    const val ACTION_REPLY = "app.bulles.sms.REPLY"
    const val ACTION_MARK_READ = "app.bulles.sms.MARK_READ"
    const val KEY_REPLY = "reply"
    private const val ACCENT = 0xFF0A84FF.toInt()

    fun createChannel(context: Context) {
        val sound = android.net.Uri.parse("android.resource://${context.packageName}/${R.raw.bulles_receive}")
        val channel = NotificationChannel(CHANNEL_MESSAGES, "Messages", NotificationManager.IMPORTANCE_HIGH).apply {
            lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
            setSound(
                sound,
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION_COMMUNICATION_INSTANT)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.deleteNotificationChannel("messages") // ancien canal, avec le son par défaut
        manager.createNotificationChannel(channel)
    }

    private fun canNotify(context: Context) =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun showIncoming(context: Context, address: String, body: String, sender: String? = null) {
        if (!canNotify(context)) return
        val key = Phone.key(address)
        if (AppLock.isForeground && AppLock.visibleThreadKey == key) {
            Sounds.playReceive(context)
            return
        }

        val info = runCatching { app.bulles.sms.BullesApp.repo(context).threadInfo(key) }.getOrNull()
        // Conversation en sourdine ou expéditeur inconnu filtré : pas de notification.
        if (info != null && (info.muted || info.unknown)) return

        val hide = Settings(context).hideNotificationContent
        val group = Phone.isGroup(address)
        val title = when {
            hide -> "Nouveau message"
            group && info?.name != null -> info.name
            group -> Phone.split(address).joinToString(", ") { Contacts.name(context, it) ?: it }
            else -> Contacts.name(context, address) ?: address
        }
        val text = when {
            hide -> "Ouvrez Bulles pour le lire"
            group && sender != null -> "${Contacts.name(context, sender) ?: sender} : $body"
            else -> body
        }

        val open = PendingIntent.getActivity(
            context,
            key.hashCode(),
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_ADDRESS, address)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val publicVersion = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_stat_message)
            .setColor(ACCENT)
            .setContentTitle("Nouveau message")
            .build()
        val notification = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_stat_message)
            .setColor(ACCENT)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(replyAction(context, address, key))
            .addAction(markReadAction(context, address, key))
            .build()
        NotificationManagerCompat.from(context).notify(key.hashCode(), notification)
    }

    /** Réponse tapée directement dans la notification (téléphone déverrouillé obligatoire). */
    private fun replyAction(context: Context, address: String, key: String): NotificationCompat.Action {
        val intent = PendingIntent.getBroadcast(
            context,
            key.hashCode() * 31 + 1,
            Intent(context, NotificationActionReceiver::class.java)
                .setAction(ACTION_REPLY)
                .putExtra(EXTRA_ADDRESS, address),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val input = androidx.core.app.RemoteInput.Builder(KEY_REPLY).setLabel("Message").build()
        return NotificationCompat.Action.Builder(R.drawable.ic_stat_message, "Répondre", intent)
            .addRemoteInput(input)
            .setAllowGeneratedReplies(false)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            .setAuthenticationRequired(true)
            .build()
    }

    private fun markReadAction(context: Context, address: String, key: String): NotificationCompat.Action {
        val intent = PendingIntent.getBroadcast(
            context,
            key.hashCode() * 31 + 2,
            Intent(context, NotificationActionReceiver::class.java)
                .setAction(ACTION_MARK_READ)
                .putExtra(EXTRA_ADDRESS, address),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Action.Builder(R.drawable.ic_stat_message, "Marquer comme lu", intent)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setShowsUserInterface(false)
            .build()
    }

    @SuppressLint("MissingPermission")
    fun showReaction(context: Context, address: String, emoji: String, target: String, sender: String? = null) {
        if (!canNotify(context)) return
        val key = Phone.key(address)
        if (AppLock.isForeground && AppLock.visibleThreadKey == key) return
        val hide = Settings(context).hideNotificationContent
        val who = Contacts.name(context, sender ?: address) ?: (sender ?: address)
        val quoted = if (target.length > 40) target.take(40) + "…" else target
        val notification = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_stat_message)
            .setColor(ACCENT)
            .setContentTitle(if (hide) "Nouvelle réaction" else who)
            .setContentText(if (hide) "Ouvrez Bulles pour la voir" else "A réagi $emoji à « $quoted »")
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(
                PendingIntent.getActivity(
                    context,
                    key.hashCode(),
                    Intent(context, MainActivity::class.java)
                        .putExtra(EXTRA_ADDRESS, address)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(key.hashCode(), notification)
    }

    /** Rappel « répondre plus tard » posé sur un message. */
    @SuppressLint("MissingPermission")
    fun showReminder(context: Context, reminderId: Long, address: String, body: String) {
        if (!canNotify(context)) return
        val key = Phone.key(address)
        val hide = Settings(context).hideNotificationContent
        val who = Contacts.name(context, address) ?: address
        val quoted = if (body.length > 80) body.take(80) + "…" else body
        val notification = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_stat_message)
            .setColor(ACCENT)
            .setContentTitle(if (hide) "Rappel" else "Rappel : répondre à $who")
            .setContentText(if (hide) "Ouvrez Bulles pour le voir" else quoted)
            .setStyle(NotificationCompat.BigTextStyle().bigText(if (hide) "Ouvrez Bulles pour le voir" else quoted))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(
                PendingIntent.getActivity(
                    context,
                    key.hashCode(),
                    Intent(context, MainActivity::class.java)
                        .putExtra(EXTRA_ADDRESS, address)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
            .setAutoCancel(true)
            .addAction(replyAction(context, address, key))
            .build()
        NotificationManagerCompat.from(context).notify(("reminder$reminderId").hashCode(), notification)
    }

    @SuppressLint("MissingPermission")
    fun showMmsDownloadFailed(context: Context) {
        if (!canNotify(context)) return
        val notification = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_stat_message)
            .setColor(ACCENT)
            .setContentTitle("MMS non téléchargé")
            .setContentText("Activez les données mobiles puis touchez le message pour réessayer.")
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(MMS_NOTIFICATION_ID, notification)
    }

    fun cancel(context: Context, threadKey: String) {
        NotificationManagerCompat.from(context).cancel(threadKey.hashCode())
    }
}
