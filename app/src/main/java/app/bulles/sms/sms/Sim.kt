package app.bulles.sms.sms

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import app.bulles.sms.data.Settings

/** Cartes SIM : choix pour l'envoi, SIM des messages reçus, onglets Perso / Travail. */
object Sim {
    data class Card(val subscriptionId: Int, val slot: Int, val label: String)

    @SuppressLint("MissingPermission")
    fun cards(context: Context): List<Card> = try {
        val manager = context.getSystemService(SubscriptionManager::class.java)
        manager?.activeSubscriptionInfoList.orEmpty().map { info ->
            val name = info.displayName?.toString()?.takeIf { it.isNotBlank() } ?: info.carrierName?.toString()
            Card(info.subscriptionId, info.simSlotIndex, "SIM ${info.simSlotIndex + 1}" + (name?.let { " · $it" } ?: ""))
        }.sortedBy { it.slot }
    } catch (e: Exception) {
        emptyList()
    }

    /** SIM ayant reçu un SMS ou un MMS (fournie par Android dans l'intent). */
    fun fromIntent(intent: Intent): Int? {
        val id = intent.getIntExtra(
            "android.telephony.extra.SUBSCRIPTION_INDEX",
            intent.getIntExtra("subscription", SubscriptionManager.INVALID_SUBSCRIPTION_ID)
        )
        return id.takeIf { it >= 0 }
    }

    /**
     * SIM réellement utilisée pour envoyer : celle demandée (conversation), sinon celle des
     * réglages, sinon celle choisie par Android.
     */
    fun resolve(context: Context, requested: Int? = null): Int? {
        val active = cards(context).map { it.subscriptionId }
        if (requested != null && requested in active) return requested
        val chosen = Settings(context).simSubscriptionId
        if (chosen in active) return chosen
        return runCatching { SubscriptionManager.getDefaultSmsSubscriptionId() }.getOrNull()?.takeIf { it >= 0 }
    }

    fun managerFor(context: Context, subId: Int?): SmsManager {
        if (subId != null && subId >= 0) {
            return try {
                if (Build.VERSION.SDK_INT >= 31) {
                    context.getSystemService(SmsManager::class.java).createForSubscriptionId(subId)
                } else {
                    @Suppress("DEPRECATION")
                    SmsManager.getSmsManagerForSubscriptionId(subId)
                }
            } catch (e: Exception) {
                defaultManager(context)
            }
        }
        return defaultManager(context)
    }

    /** Gestionnaire SMS de la SIM choisie dans les réglages, ou celui par défaut. */
    fun smsManager(context: Context): SmsManager = managerFor(context, resolve(context))

    fun defaultManager(context: Context): SmsManager =
        if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(SmsManager::class.java)
        } else {
            @Suppress("DEPRECATION")
            SmsManager.getDefault()
        }
}
