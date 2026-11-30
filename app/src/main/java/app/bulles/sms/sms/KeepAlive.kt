package app.bulles.sms.sms

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import app.bulles.sms.MainActivity
import app.bulles.sms.R
import app.bulles.sms.data.Settings
import kotlin.concurrent.thread

/**
 * Garde Bulles en mémoire pour qu'elle s'ouvre instantanément : un service de premier plan,
 * avec une notification discrète (importance minimale, sans son ni icône dans la barre d'état).
 * Les messages sont préchargés au démarrage du service.
 */
class KeepAliveService : Service() {

    private var prewarmed = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Toujours passer au premier plan d'abord : Android l'exige après startForegroundService.
        val ok = runCatching {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                KeepAlive.notification(this),
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
            )
        }.isSuccess
        if (!ok || !Settings(this).keepAlive) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        // Liste des conversations et noms des contacts prêts avant même d'ouvrir l'app.
        if (!prewarmed) {
            prewarmed = true
            thread(name = "bulles-prewarm") { runCatching { app.bulles.sms.ui.prewarmConversations(applicationContext) } }
        }
        return START_STICKY
    }

    companion object {
        const val NOTIFICATION_ID = 7301
    }
}

object KeepAlive {
    private const val CHANNEL = "keep_alive"

    /** Démarre le service si l'option est activée. Sans effet (ni plantage) si Android refuse. */
    fun start(context: Context) {
        if (!Settings(context).keepAlive) return
        createChannel(context)
        runCatching {
            context.startForegroundService(Intent(context, KeepAliveService::class.java))
        }
    }

    fun stop(context: Context) {
        context.stopService(Intent(context, KeepAliveService::class.java))
    }

    private fun createChannel(context: Context) {
        val channel = NotificationChannel(CHANNEL, "Bulles en arrière-plan", NotificationManager.IMPORTANCE_MIN).apply {
            description = "Garde Bulles prête pour une ouverture instantanée. Vous pouvez masquer ce canal."
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    fun notification(context: Context): Notification {
        createChannel(context)
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_message)
            .setContentTitle("Bulles est prête")
            .setContentText("Ouverture instantanée et réception fiable des messages")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setOngoing(true)
            .setShowWhen(false)
            .setSilent(true)
            .setContentIntent(open)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
            .build()
    }

    /** Vrai si Android laisse Bulles tourner sans restriction de batterie. */
    fun ignoresBatteryOptimizations(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    /** Demande à Android de ne plus limiter Bulles en arrière-plan (fenêtre système Oui/Non). */
    fun requestBatteryExemption(context: Context) {
        val intents = listOf(
            Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")),
            Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
        )
        for (intent in intents) {
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (e: Exception) {
                // Écran suivant.
            }
        }
    }

    /** Fiche de l'app (OnePlus : Utilisation de la batterie > Autoriser l'activité en arrière-plan). */
    fun openAppDetails(context: Context) {
        runCatching {
            context.startActivity(
                Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
