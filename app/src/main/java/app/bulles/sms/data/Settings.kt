package app.bulles.sms.data

import android.content.Context

/** Préférences non sensibles (aucun contenu de message ici). */
class Settings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var lockEnabled: Boolean
        get() = prefs.getBoolean("lock_enabled", false)
        set(value) = prefs.edit().putBoolean("lock_enabled", value).apply()

    var hideNotificationContent: Boolean
        get() = prefs.getBoolean("hide_notification_content", true)
        set(value) = prefs.edit().putBoolean("hide_notification_content", value).apply()

    var blockScreenshots: Boolean
        get() = prefs.getBoolean("block_screenshots", true)
        set(value) = prefs.edit().putBoolean("block_screenshots", value).apply()

    /** Import complet (SMS + MMS) déjà effectué une fois. */
    var importDone: Boolean
        get() = prefs.getBoolean("import_done_v2", false)
        set(value) = prefs.edit().putBoolean("import_done_v2", value).apply()

    /** Anciens textes de réaction déjà convertis en emojis. */
    var reactionsConverted: Boolean
        get() = prefs.getBoolean("reactions_converted_v3", false)
        set(value) = prefs.edit().putBoolean("reactions_converted_v3", value).apply()

    /** SIM utilisée pour envoyer (-1 = celle choisie par Android). */
    var simSubscriptionId: Int
        get() = prefs.getInt("sim_subscription_id", -1)
        set(value) = prefs.edit().putInt("sim_subscription_id", value).apply()

    var sounds: Boolean
        get() = prefs.getBoolean("sounds", true)
        set(value) = prefs.edit().putBoolean("sounds", value).apply()
}
