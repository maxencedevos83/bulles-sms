package app.bulles.sms.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import app.bulles.sms.BullesApp
import app.bulles.sms.data.Phone
import app.bulles.sms.data.Reactions
import app.bulles.sms.data.Status
import kotlin.concurrent.thread

/**
 * Reçoit les SMS entrants. Ils sont écrits uniquement dans la base chiffrée de Bulles,
 * pas dans le stockage SMS système d'Android (que d'autres apps ou la sauvegarde Google
 * pourraient lire).
 */
class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (parts.isNullOrEmpty()) return
        val address = parts[0].displayOriginatingAddress ?: parts[0].originatingAddress ?: return
        val body = parts.joinToString("") { it.displayMessageBody ?: "" }
        val subId = Sim.fromIntent(intent)

        val pending = goAsync()
        thread {
            try {
                val repo = BullesApp.repo(context)
                // Numéro bloqué : le message est ignoré, sans notification.
                if (repo.isBlocked(address)) return@thread
                // Réaction (« A aimé « … » ») : on l'affiche sur la bulle au lieu d'un nouveau message.
                val reaction = Reactions.parse(body)
                val target = reaction?.let { repo.applyReaction(Phone.key(address), address, it) }
                if (reaction != null && target != null) {
                    if (!reaction.removed) Notifications.showReaction(context, address, reaction.emoji, target)
                    return@thread
                }
                repo.insert(
                    address = address,
                    body = body,
                    date = System.currentTimeMillis(),
                    outgoing = false,
                    status = Status.RECEIVED,
                    read = false,
                    subId = subId,
                    // Code de validation : effacé automatiquement au bout de 24 h (réglable).
                    expiresAt = if (OtpCodes.find(body) != null && app.bulles.sms.data.Settings(context).expireCodes) {
                        System.currentTimeMillis() + OtpCodes.LIFETIME_MS
                    } else null,
                )
                repo.housekeeping()
                UnknownFilter.apply(context, address)
                Notifications.showIncoming(context, address, body)
            } finally {
                pending.finish()
            }
        }
    }
}
