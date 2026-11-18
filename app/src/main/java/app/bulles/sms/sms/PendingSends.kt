package app.bulles.sms.sms

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * « Annuler l'envoi » : un message attend quelques secondes avant de partir. L'attente vit
 * hors de l'écran, donc quitter la conversation n'empêche pas l'envoi.
 */
object PendingSends {
    const val DELAY_MS = 5_000L

    /** [payload] : ce qu'il faut remettre dans la zone de saisie si on annule. */
    class Pending(val id: Long, val threadKey: String, val preview: String, val sendAt: Long, val payload: Any?)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<Long, Job>()
    private val nextId = AtomicLong(1)
    private val _pending = MutableStateFlow<List<Pending>>(emptyList())
    val pending: StateFlow<List<Pending>> = _pending.asStateFlow()

    fun enqueue(threadKey: String, preview: String, payload: Any?, send: suspend () -> Unit) {
        val p = Pending(nextId.getAndIncrement(), threadKey, preview, System.currentTimeMillis() + DELAY_MS, payload)
        _pending.update { it + p }
        jobs[p.id] = scope.launch {
            delay(DELAY_MS)
            _pending.update { list -> list.filterNot { it.id == p.id } }
            jobs.remove(p.id)
            send()
        }
    }

    /** Annule un envoi en attente ; renvoie son contenu, ou null s'il est déjà parti. */
    fun cancel(id: Long): Pending? {
        val job = jobs.remove(id) ?: return null
        job.cancel()
        val p = _pending.value.firstOrNull { it.id == id }
        _pending.update { list -> list.filterNot { it.id == id } }
        return p
    }
}
