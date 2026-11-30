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

    /** Range à part les messages des numéros absents des contacts. */
    var filterUnknown: Boolean
        get() = prefs.getBoolean("filter_unknown", false)
        set(value) = prefs.edit().putBoolean("filter_unknown", value).apply()

    /** 0 = comme le téléphone, 1 = clair, 2 = sombre. */
    var theme: Int
        get() = prefs.getInt("theme", 0)
        set(value) = prefs.edit().putInt("theme", value).apply()

    /** Couleur des bulles envoyées (index dans la palette). */
    var bubbleColor: Int
        get() = prefs.getInt("bubble_color", 0)
        set(value) = prefs.edit().putInt("bubble_color", value).apply()

    /** Taille du texte : 0 petit, 1 normal, 2 grand, 3 très grand. */
    var textSize: Int
        get() = prefs.getInt("text_size", 1)
        set(value) = prefs.edit().putInt("text_size", value).apply()

    fun tabName(index: Int): String =
        prefs.getString("tab_name_$index", null) ?: if (index == 0) "Perso" else "Travail"

    fun setTabName(index: Int, name: String) = prefs.edit().putString("tab_name_$index", name.trim()).apply()

    /** SIM des messages déjà importés complétée une fois. */
    var simBackfillDone: Boolean
        get() = prefs.getBoolean("sim_backfill_done", false)
        set(value) = prefs.edit().putBoolean("sim_backfill_done", value).apply()

    var sounds: Boolean
        get() = prefs.getBoolean("sounds", true)
        set(value) = prefs.edit().putBoolean("sounds", value).apply()

    /** Codes de validation effacés après 24 h. */
    var expireCodes: Boolean
        get() = prefs.getBoolean("expire_codes", true)
        set(value) = prefs.edit().putBoolean("expire_codes", value).apply()

    /** Délai de 5 secondes pour annuler un envoi. */
    var undoSend: Boolean
        get() = prefs.getBoolean("undo_send", true)
        set(value) = prefs.edit().putBoolean("undo_send", value).apply()

    /** Réponses rapides, une par ligne. */
    var quickReplies: List<String>
        get() = prefs.getString("quick_replies", null)?.split('\n')?.filter { it.isNotBlank() } ?: DEFAULT_QUICK_REPLIES
        set(value) = prefs.edit().putString("quick_replies", value.map { it.replace('\n', ' ').trim() }.filter { it.isNotEmpty() }.joinToString("\n")).apply()

    /** Garde Bulles en mémoire (service discret) pour une ouverture instantanée. */
    var keepAlive: Boolean
        get() = prefs.getBoolean("keep_alive", true)
        set(value) = prefs.edit().putBoolean("keep_alive", value).apply()

    companion object {
        val DEFAULT_QUICK_REPLIES = listOf(
            "J'arrive 🚗",
            "Je te rappelle dès que possible",
            "En réunion, je te réponds plus tard",
            "D'accord 👍",
            "Merci beaucoup !",
            "Bien arrivé(e) 🙂",
        )
    }
}
