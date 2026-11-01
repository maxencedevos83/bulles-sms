package app.bulles.sms.sms

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import app.bulles.sms.data.Settings

/** Choix de la carte SIM utilisée pour envoyer (téléphones double SIM). */
object Sim {
    data class Card(val subscriptionId: Int, val label: String)

    @SuppressLint("MissingPermission")
    fun cards(context: Context): List<Card> = try {
        val manager = context.getSystemService(SubscriptionManager::class.java)
        manager?.activeSubscriptionInfoList.orEmpty().map { info ->
            val name = info.displayName?.toString()?.takeIf { it.isNotBlank() } ?: info.carrierName?.toString()
            Card(info.subscriptionId, "SIM ${info.simSlotIndex + 1}" + (name?.let { " · $it" } ?: ""))
        }
    } catch (e: Exception) {
        emptyList()
    }

    /** Gestionnaire SMS de la SIM choisie dans les réglages, ou celui par défaut. */
    fun smsManager(context: Context): SmsManager {
        val chosen = Settings(context).simSubscriptionId
        if (chosen != SubscriptionManager.INVALID_SUBSCRIPTION_ID && cards(context).any { it.subscriptionId == chosen }) {
            return if (Build.VERSION.SDK_INT >= 31) {
                context.getSystemService(SmsManager::class.java).createForSubscriptionId(chosen)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getSmsManagerForSubscriptionId(chosen)
            }
        }
        return defaultManager(context)
    }

    fun defaultManager(context: Context): SmsManager =
        if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(SmsManager::class.java)
        } else {
            @Suppress("DEPRECATION")
            SmsManager.getDefault()
        }
}
