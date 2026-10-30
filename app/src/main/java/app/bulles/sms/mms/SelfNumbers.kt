package app.bulles.sms.mms

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SubscriptionManager
import androidx.core.content.ContextCompat
import app.bulles.sms.data.Phone

/** Numéros de cette carte SIM, pour s'exclure soi-même des conversations de groupe. */
object SelfNumbers {
    private val learned = HashSet<String>()

    fun learn(address: String) {
        if (address.any { it.isDigit() }) synchronized(learned) { learned += Phone.singleKey(address) }
    }

    @SuppressLint("MissingPermission", "HardwareIds")
    fun keys(context: Context): Set<String> {
        val result = HashSet<String>()
        synchronized(learned) { result += learned }
        val allowed = listOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_PHONE_NUMBERS).any {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        if (!allowed) return result
        try {
            val sm = context.getSystemService(SubscriptionManager::class.java)
            for (info in sm.activeSubscriptionInfoList.orEmpty()) {
                val number = if (Build.VERSION.SDK_INT >= 33) {
                    sm.getPhoneNumber(info.subscriptionId)
                } else {
                    @Suppress("DEPRECATION")
                    info.number
                }
                if (!number.isNullOrBlank()) result += Phone.singleKey(number)
            }
        } catch (e: Exception) {
            // Numéro indisponible : on garde ce qu'on a appris.
        }
        return result
    }

    /**
     * Participants d'une conversation à partir des en-têtes d'un MMS reçu :
     * l'expéditeur et les autres destinataires, sans nous-même.
     */
    fun participants(context: Context, from: String?, to: List<String>, cc: List<String>): List<String> {
        val self = keys(context)
        val candidates = listOfNotNull(from) + to + cc
        val others = if (self.isEmpty()) {
            // Notre numéro est inconnu : avec un seul destinataire, c'est forcément nous.
            if (to.size + cc.size <= 1) listOfNotNull(from) else candidates
        } else {
            candidates.filter { Phone.singleKey(it) !in self }
        }
        val seen = HashSet<String>()
        return others.filter { it.isNotBlank() && seen.add(Phone.singleKey(it)) }
            .ifEmpty { listOfNotNull(from) }
    }
}
