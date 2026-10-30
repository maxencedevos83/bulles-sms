package app.bulles.sms.sms

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import app.bulles.sms.R
import app.bulles.sms.data.Settings

/** Sons originaux de Bulles : « whoosh » à l'envoi, carillon à la réception. */
object Sounds {
    private var pool: SoundPool? = null
    private var send = 0
    private var receive = 0

    @Synchronized
    private fun pool(context: Context): SoundPool = pool ?: SoundPool.Builder()
        .setMaxStreams(2)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()
        .also { p ->
            send = p.load(context.applicationContext, R.raw.bulles_send, 1)
            receive = p.load(context.applicationContext, R.raw.bulles_receive, 1)
            pool = p
        }

    /** À appeler au démarrage pour que le premier son ne soit pas en retard. */
    fun preload(context: Context) {
        pool(context)
    }

    fun playSend(context: Context) = play(context) { send }

    fun playReceive(context: Context) = play(context) { receive }

    private fun play(context: Context, id: () -> Int) {
        if (!Settings(context).sounds) return
        pool(context).play(id(), 0.8f, 0.8f, 1, 0, 1f)
    }
}
