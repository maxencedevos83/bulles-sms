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
    private const val TEST_NOTIFICATION_ID = 2
    private const val PREFS = "notifications"
    const val EXTRA_ADDRESS = "address"
    const val ACTION_REPLY = "app.bulles.sms.REPLY"
    const val ACTION_MARK_READ = "app.bulles.sms.MARK_READ"
    const val ACTION_COPY_CODE = "app.bulles.sms.COPY_CODE"
    const val EXTRA_CODE = "code"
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

    fun hasPermission(context: Context) =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun canNotify(context: Context) = hasPermission(context)

    /**
     * Ce qui empêche Android d'afficher les notifications de Bulles, ou null si tout va bien.
     * (Autorisation refusée, notifications de l'app coupées, ou canal « Messages » bloqué.)
     */
    fun problem(context: Context): String? {
        if (!hasPermission(context)) return "L'autorisation d'afficher des notifications n'est pas accordée."
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return "Les notifications de Bulles sont désactivées dans Android."
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = manager.getNotificationChannel(CHANNEL_MESSAGES)
        if (channel == null) createChannel(context)
        else if (channel.importance == NotificationManager.IMPORTANCE_NONE) return "La catégorie « Messages » est désactivée dans Android."
        return null
    }

    /** Ouvre la page des notifications de Bulles dans les réglages d'Android. */
    fun openSystemSettings(context: Context) {
        val intents = listOf(
            Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName),
            Intent(
                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package", context.packageName, null)
            ),
        )
        for (i in intents) {
            if (runCatching { context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
        }
    }

    /** Dernière décision prise à la réception (affichée dans les réglages, pour comprendre un oubli). */
    fun lastEvent(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("last_event", null)

    private fun log(context: Context, what: String) {
        val time = java.text.SimpleDateFormat("dd/MM HH:mm:ss", java.util.Locale.FRANCE).format(java.util.Date())
        runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("last_event", "$time · $what").apply()
        }
    }

    /** Publie la notification sans jamais faire planter la réception du message. */
    @SuppressLint("MissingPermission")
    private fun post(context: Context, id: Int, notification: android.app.Notification, what: String): Boolean = try {
        // Recrée le canal s'il a disparu (nettoyage du système, restauration…).
        if (context.getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL_MESSAGES) == null) {
            createChannel(context)
        }
        NotificationManagerCompat.from(context).notify(id, notification)
        log(context, problem(context)?.let { "$what : bloquée par Android ($it)" } ?: "$what : notification affichée")
        true
    } catch (e: Exception) {
        log(context, "$what : erreur ${e.javaClass.simpleName} ${e.message.orEmpty()}".take(300))
        false
    }

    /** Notification d'essai, depuis les réglages. */
    fun showTest(context: Context): Boolean {
        if (!canNotify(context)) {
            log(context, "Test : autorisation de notification refusée")
            return false
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_stat_message)
            .setColor(ACCENT)
            .setContentTitle("Bulles")
            .setContentText("Les notifications fonctionnent.")
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        return post(context, TEST_NOTIFICATION_ID, notification, "Test")
    }

    /**
     * Un MMS est annoncé par l'opérateur : on prévient tout de suite, sans attendre la fin du
     * téléchargement (qui peut être long, ou échouer si les données mobiles sont coupées).
     */
    @SuppressLint("MissingPermission")
    fun showMmsArriving(context: Context, pendingId: Long, from: String?): Boolean {
        if (!canNotify(context)) {
            log(context, "MMS : autorisation de notification refusée")
            return false
        }
        if (from != null) {
            val key = Phone.key(from)
            if (AppLock.isForeground && AppLock.visibleThreadKey == key) return false
            val info = runCatching { app.bulles.sms.BullesApp.repo(context).threadInfo(key) }.getOrNull()
            if (info != null && (info.muted || info.unknown)) {
                log(context, "MMS : pas de notification (" + (if (info.muted) "conversation en sourdine" else "expéditeur inconnu filtré") + ")")
                return false
            }
        }
        val hide = Settings(context).hideNotificationContent
        val title = when {
            hide -> "Nouveau message"
            from == null -> "MMS"
            else -> Contacts.name(context, from) ?: from
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_stat_message)
            .setColor(ACCENT)
            .setContentTitle(title)
            .setContentText(if (hide) "Ouvrez Bulles pour le lire" else "MMS en cours de téléchargement…")
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(context, CHANNEL_MESSAGES)
                    .setSmallIcon(R.drawable.ic_stat_message)
                    .setColor(ACCENT)
                    .setContentTitle("Nouveau message")
                    .build()
            )
            .setContentIntent(
                PendingIntent.getActivity(
                    context,
                    pendingNotificationId(pendingId),
                    Intent(context, MainActivity::class.java)
                        .apply { if (from != null) putExtra(EXTRA_ADDRESS, from) }
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
            .setAutoCancel(true)
            .build()
        return post(context, pendingNotificationId(pendingId), notification, "MMS annoncé")
    }

    /** Retire l'annonce du MMS. Vrai si elle était encore affichée. */
    fun cancelMmsArriving(context: Context, pendingId: Long): Boolean {
        val id = pendingNotificationId(pendingId)
        val shown = runCatching {
            context.getSystemService(NotificationManager::class.java).activeNotifications.any { it.id == id }
        }.getOrDefault(false)
        NotificationManagerCompat.from(context).cancel(id)
        return shown
    }

    private fun pendingNotificationId(pendingId: Long) = ("mms-pending$pendingId").hashCode()

    /**
     * @param silent vrai quand une notification sonore a déjà été montrée pour ce message
     * (MMS annoncé puis téléchargé) : on remplace le texte sans sonner une deuxième fois.
     */
    @SuppressLint("MissingPermission")
    fun showIncoming(context: Context, address: String, body: String, sender: String? = null, silent: Boolean = false) {
        if (!canNotify(context)) {
            log(context, "Message reçu : autorisation de notification refusée")
            return
        }
        val key = Phone.key(address)
        if (AppLock.isForeground && AppLock.visibleThreadKey == key) {
            log(context, "Message reçu : conversation ouverte à l'écran, son seulement")
            if (!silent) Sounds.playReceive(context)
            return
        }

        val info = runCatching { app.bulles.sms.BullesApp.repo(context).threadInfo(key) }.getOrNull()
        // Conversation en sourdine ou expéditeur inconnu filtré : pas de notification.
        if (info != null && (info.muted || info.unknown)) {
            log(context, "Message reçu : pas de notification (" + (if (info.muted) "conversation en sourdine" else "expéditeur inconnu filtré") + ")")
            return
        }

        // Conversation masquée : rien ne doit trahir l'expéditeur ni le contenu.
        val hidden = runCatching { app.bulles.sms.BullesApp.repo(context).isHidden(key) }.getOrDefault(false)
        val hide = Settings(context).hideNotificationContent || hidden
        val group = Phone.isGroup(address)
        val code = if (hidden) null else OtpCodes.find(body)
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
            .apply {
                if (code != null) addAction(copyCodeAction(context, address, key, code))
                if (!hidden) addAction(replyAction(context, address, key))
            }
            .addAction(markReadAction(context, address, key))
            .setSilent(silent)
            .build()
        post(context, key.hashCode(), notification, "Message reçu")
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

    private fun copyCodeAction(context: Context, address: String, key: String, code: String): NotificationCompat.Action {
        val intent = PendingIntent.getBroadcast(
            context,
            key.hashCode() * 31 + 3,
            Intent(context, NotificationActionReceiver::class.java)
                .setAction(ACTION_COPY_CODE)
                .putExtra(EXTRA_ADDRESS, address)
                .putExtra(EXTRA_CODE, code),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Action.Builder(R.drawable.ic_stat_message, "Copier $code", intent)
            .setShowsUserInterface(false)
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
        post(context, key.hashCode(), notification, "Réaction reçue")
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
        post(context, ("reminder$reminderId").hashCode(), notification, "Rappel")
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
        post(context, MMS_NOTIFICATION_ID, notification, "MMS non téléchargé")
    }

    /** Retire toutes les notifications de messages (après « Tout marquer comme lu »). */
    fun cancelAll(context: Context) {
        NotificationManagerCompat.from(context).cancelAll()
    }

    fun cancel(context: Context, threadKey: String) {
        NotificationManagerCompat.from(context).cancel(threadKey.hashCode())
    }
}
