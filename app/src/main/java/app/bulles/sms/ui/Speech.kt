package app.bulles.sms.ui

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Toast
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Lecture à voix haute d'un message avec le moteur de synthèse vocale installé sur le téléphone.
 * Le texte est passé au moteur local ; Bulles n'a aucune permission Internet.
 */
object Speech {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: Pair<Long, String>? = null

    private val _speaking = MutableStateFlow<Long?>(null)
    /** Identifiant du message en cours de lecture, ou null. */
    val speaking: StateFlow<Long?> = _speaking

    fun speak(context: Context, id: Long, text: String) {
        if (text.isBlank()) return
        val engine = tts
        if (engine != null && ready) {
            say(engine, id, text)
            return
        }
        pending = id to text
        if (engine != null) return
        val app = context.applicationContext
        tts = TextToSpeech(app) { status ->
            val t = tts ?: return@TextToSpeech
            if (status != TextToSpeech.SUCCESS) {
                tts = null
                pending = null
                Toast.makeText(app, "Aucune voix disponible. Installez un moteur de synthèse vocale dans les réglages du téléphone.", Toast.LENGTH_LONG).show()
                return@TextToSpeech
            }
            ready = true
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String) {
                    _speaking.value = utteranceId.toLongOrNull()
                }
                override fun onDone(utteranceId: String) = finished(utteranceId)
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String) = finished(utteranceId)
                override fun onError(utteranceId: String, errorCode: Int) = finished(utteranceId)
                override fun onStop(utteranceId: String, interrupted: Boolean) = finished(utteranceId)
            })
            pending?.let { (pid, ptext) -> say(t, pid, ptext) }
            pending = null
        }
    }

    private fun finished(utteranceId: String) {
        if (_speaking.value == utteranceId.toLongOrNull()) _speaking.value = null
    }

    private fun say(engine: TextToSpeech, id: Long, text: String) {
        _speaking.value = id
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id.toString())
    }

    fun stop() {
        pending = null
        tts?.stop()
        _speaking.value = null
    }
}
