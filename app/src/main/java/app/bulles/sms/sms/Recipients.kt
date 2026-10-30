package app.bulles.sms.sms

import android.net.Uri

/** Analyse des liens sms:, smsto:, mms:, mmsto:. */
object Recipients {
    fun fromUri(uri: Uri?): String? {
        val ssp = uri?.schemeSpecificPart ?: return null
        return ssp.substringBefore('?')
            .split(',', ';')
            .firstOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    fun bodyFromUri(uri: Uri?): String? {
        val query = uri?.schemeSpecificPart?.substringAfter('?', "") ?: return null
        return query.split('&')
            .firstOrNull { it.startsWith("body=") }
            ?.removePrefix("body=")
    }
}
