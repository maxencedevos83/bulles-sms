package app.bulles.sms.pc

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Base64
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.bulles.sms.BullesApp
import app.bulles.sms.MainActivity
import app.bulles.sms.R
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * « Bulles sur PC » : le téléphone attend, sur le Wi-Fi local, la connexion du PC associé et
 * lui sert les conversations. Service au premier plan (notification discrète) pour rester
 * joignable. Seules les adresses du réseau local sont acceptées, et tout est chiffré.
 */
class PcLinkService : Service() {

    companion object {
        private const val CHANNEL = "pc_link"
        private const val NOTIFICATION_ID = 7301

        /** État affiché dans les réglages. */
        val status = MutableStateFlow("Arrêté")

        private val sessions = ConcurrentHashMap<String, Session>()
        private var instance: PcLinkService? = null

        /** Adresses IPv4 du téléphone sur le réseau local (affichées dans les réglages). */
        fun localAddresses(): List<String> = try {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .filter { it.isSiteLocalAddress }
                .map { it.hostAddress ?: "" }
                .filter { it.isNotEmpty() }
        } catch (e: Exception) {
            emptyList()
        }

        /** Réseau local uniquement : 10.x, 172.16-31.x, 192.168.x, lien local, ou IPv6 local. */
        fun isLocal(address: InetAddress): Boolean {
            if (address.isSiteLocalAddress || address.isLinkLocalAddress || address.isLoopbackAddress) return true
            val b = address.address
            return b.size == 16 && (b[0].toInt() and 0xfe) == 0xfc
        }

        /** Démarre le service si « Bulles sur PC » est activé (sans effet sinon). */
        fun start(context: Context) {
            if (!PcPairing.isEnabled(context)) return
            try {
                ContextCompat.startForegroundService(context, Intent(context, PcLinkService::class.java))
            } catch (e: Exception) {
                // Android refuse parfois un démarrage en arrière-plan : il sera relancé à l'ouverture de l'app.
                status.value = "En attente de l'ouverture de Bulles"
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PcLinkService::class.java))
        }

        fun disconnect(pcId: String) {
            sessions[pcId]?.close()
        }
    }

    @Volatile
    private var stopped = false
    private var server: ServerSocket? = null
    private var discovery: DatagramSocket? = null
    private var serverThread: Thread? = null
    private var discoveryThread: Thread? = null
    private var multicastLock: android.net.wifi.WifiManager.MulticastLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    private fun phoneName(context: Context) = runCatching {
        android.provider.Settings.Global.getString(context.contentResolver, android.provider.Settings.Global.DEVICE_NAME)
    }.getOrNull() ?: Build.MODEL

    override fun onCreate() {
        super.onCreate()
        instance = this
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Bulles sur PC", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Indique que le téléphone reste joignable par votre PC"
                setShowBadge(false)
            }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification(),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
            )
        } catch (e: Exception) {
            status.value = "Impossible de démarrer la liaison"
            stopSelf()
            return START_NOT_STICKY
        }
        if (!PcPairing.isEnabled(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (serverThread?.isAlive != true) {
            stopped = false
            serverThread = thread(name = "bulles-pc-server") { serve() }
        }
        if (discoveryThread?.isAlive != true) {
            discoveryThread = thread(name = "bulles-pc-discovery") { answerDiscovery() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopped = true
        runCatching { server?.close() }
        runCatching { discovery?.close() }
        runCatching { multicastLock?.release() }
        sessions.values.forEach { it.close() }
        sessions.clear()
        PcPairing.connected.value = emptySet()
        status.value = "Arrêté"
        instance = null
        super.onDestroy()
    }

    private fun notification(): android.app.Notification {
        val names = PcPairing.connected.value
        val text = if (names.isEmpty()) "En attente de votre PC (Wi-Fi)" else "Relié à " + names.joinToString(", ")
        val open = PendingIntent.getActivity(
            this, NOTIFICATION_ID,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_message)
            .setContentTitle("Bulles sur PC")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun refreshNotification() {
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification()) }
        val names = PcPairing.connected.value
        status.value = if (names.isEmpty()) "En attente du PC" else "Relié à " + names.joinToString(", ")
    }

    private fun serve() {
        while (!stopped) {
            try {
                val socket = ServerSocket()
                socket.reuseAddress = true
                socket.bind(InetSocketAddress(PcProtocol.TCP_PORT))
                server = socket
                refreshNotification()
                while (!stopped) {
                    val client = socket.accept()
                    if (!isLocal(client.inetAddress)) {
                        // Jamais d'accès depuis Internet : seul le réseau local est accepté.
                        runCatching { client.close() }
                        continue
                    }
                    thread(name = "bulles-pc-session") { Session(this, client).run() }
                }
            } catch (e: IOException) {
                runCatching { server?.close() }
                if (!stopped) {
                    status.value = "Réseau indisponible, nouvel essai…"
                    Thread.sleep(3000)
                }
            }
        }
    }

    /** Répond aux PC qui cherchent le téléphone sur le Wi-Fi (diffusion UDP). */
    private fun answerDiscovery() {
        runCatching {
            val wifi = applicationContext.getSystemService(android.net.wifi.WifiManager::class.java)
            multicastLock = wifi?.createMulticastLock("bulles-pc")?.apply { setReferenceCounted(false); acquire() }
        }
        while (!stopped) {
            try {
                val socket = DatagramSocket(null)
                socket.reuseAddress = true
                socket.broadcast = true
                socket.bind(InetSocketAddress(PcProtocol.DISCOVERY_PORT))
                discovery = socket
                val buffer = ByteArray(512)
                while (!stopped) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    socket.receive(packet)
                    if (!isLocal(packet.address)) continue
                    val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    if (text.trim() != PcProtocol.DISCOVERY_REQUEST) continue
                    val reply = JSONObject()
                        .put("bulles", PcProtocol.VERSION)
                        .put("id", PcPairing.phoneId(applicationContext))
                        .put("name", phoneName(applicationContext))
                        .put("port", PcProtocol.TCP_PORT)
                        .toString().toByteArray(Charsets.UTF_8)
                    socket.send(DatagramPacket(reply, reply.size, packet.address, packet.port))
                }
            } catch (e: IOException) {
                runCatching { discovery?.close() }
                if (!stopped) Thread.sleep(3000)
            }
        }
    }

    /** Une connexion d'un PC : association ou authentification, puis requêtes chiffrées. */
    private class Session(val service: PcLinkService, val socket: Socket) {
        private val framer = PcProtocol.Framer(socket.inputStream, socket.outputStream)
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val worker = Executors.newSingleThreadExecutor()
        private var pc: PcPairing.Pc? = null

        @Volatile
        private var lastIncoming = 0L

        fun close() {
            scope.cancel()
            worker.shutdownNow()
            runCatching { socket.close() }
        }

        fun run() {
            try {
                // Le PC envoie un « ping » toutes les 25 s : sans nouvelles pendant 90 s, on coupe.
                socket.soTimeout = 90_000
                socket.tcpNoDelay = true
                if (!handshake()) return
                val pc = pc ?: return
                sessions.put(pc.id, this)?.close()
                PcPairing.connected.value = PcPairing.connected.value + pc.name
                service.refreshNotification()
                watchChanges()
                while (true) {
                    val req = framer.read()
                    worker.execute { answer(req) }
                }
            } catch (e: Exception) {
                // Connexion fermée par le PC ou perdue.
            } finally {
                close()
                pc?.let { p ->
                    sessions.remove(p.id, this)
                    if (sessions.values.none { it.pc?.name == p.name }) {
                        PcPairing.connected.value = PcPairing.connected.value - p.name
                    }
                    if (!service.stopped) service.refreshNotification()
                }
            }
        }

        private fun error(message: String) = JSONObject().put("ok", false).put("error", message)

        private fun handshake(): Boolean {
            val context = service.applicationContext
            while (true) {
                val msg = framer.read()
                when (msg.optString("op")) {
                    "pair" -> {
                        if (!PcPairing.isWindowOpen()) {
                            framer.write(error("Sur le téléphone, ouvrez Bulles › Réglages › Bulles sur PC et touchez « Associer un PC »."))
                            continue
                        }
                        val pcPublic = runCatching { Base64.decode(msg.getString("key"), Base64.NO_WRAP) }.getOrNull()
                        val pairing = pcPublic?.let { runCatching { PcProtocol.pair(it) }.getOrNull() }
                        if (pairing == null) {
                            framer.write(error("Clé invalide"))
                            return false
                        }
                        val pcName = msg.optString("name", "PC").take(60)
                        val request = PcPairing.Request(pcName, pairing.code)
                        if (!PcPairing.submit(request)) {
                            framer.write(error("Une autre demande d'association est en cours sur le téléphone."))
                            continue
                        }
                        try {
                            framer.write(
                                JSONObject().put("ok", true)
                                    .put("key", Base64.encodeToString(pairing.phonePublic, Base64.NO_WRAP))
                                    .put("phone", service.phoneName(context))
                                    .put("id", PcPairing.phoneId(context))
                            )
                            // Vous comparez le code affiché sur les deux écrans, puis acceptez sur le téléphone.
                            val accepted = kotlinx.coroutines.runBlocking {
                                kotlinx.coroutines.withTimeoutOrNull(120_000) { request.answer.await() }
                            } == true
                            if (accepted) {
                                PcPairing.add(context, msg.getString("pc"), pcName, pairing.secret)
                                framer.write(JSONObject().put("ok", true))
                            } else {
                                framer.write(error("Association refusée sur le téléphone."))
                            }
                        } finally {
                            PcPairing.clear(request)
                        }
                    }
                    "hello" -> {
                        val found = PcPairing.find(context, msg.optString("pc"))
                        if (found == null) {
                            framer.write(error("unpaired"))
                            continue
                        }
                        val nonceC = Base64.decode(msg.getString("nonce"), Base64.NO_WRAP)
                        if (nonceC.size != 16) return false
                        val nonceS = PcProtocol.randomBytes(16)
                        framer.write(JSONObject().put("ok", true).put("nonce", Base64.encodeToString(nonceS, Base64.NO_WRAP)))
                        val proof = framer.read()
                        val expected = PcProtocol.hmac(found.secret, "bulles-pc".toByteArray(), nonceC, nonceS)
                        val given = runCatching { Base64.decode(proof.optString("mac"), Base64.NO_WRAP) }.getOrDefault(ByteArray(0))
                        if (proof.optString("op") != "proof" || !PcProtocol.equalsConstantTime(expected, given)) {
                            framer.write(error("Authentification refusée"))
                            return false
                        }
                        val mine = PcProtocol.hmac(found.secret, "bulles-phone".toByteArray(), nonceC, nonceS)
                        framer.write(JSONObject().put("ok", true).put("mac", Base64.encodeToString(mine, Base64.NO_WRAP)))
                        framer.startEncryption(PcProtocol.hmac(found.secret, "bulles-key".toByteArray(), nonceC, nonceS))
                        pc = found
                        return true
                    }
                    else -> {
                        framer.write(error("Non authentifié"))
                        return false
                    }
                }
            }
        }

        private fun answer(req: JSONObject) {
            val id = req.opt("id")
            val response = try {
                val data = PcApi.handle(service.applicationContext, req.optString("op"), req)
                JSONObject().put("re", id).put("ok", true).put("data", data ?: JSONObject.NULL)
            } catch (e: Exception) {
                JSONObject().put("re", id).put("ok", false).put("error", e.message ?: e.javaClass.simpleName)
            }
            send(response)
        }

        private fun send(json: JSONObject) {
            try {
                framer.write(json)
            } catch (e: IOException) {
                close()
            }
        }

        /** Prévient le PC à chaque changement (nouveau message, accusé, lecture…). */
        private fun watchChanges() {
            val context = service.applicationContext
            val repo = BullesApp.repo(context)
            lastIncoming = repo.maxMessageId()
            scope.launch {
                repo.changes.collectLatest {
                    delay(300)
                    try {
                        val fresh = repo.incomingAfter(lastIncoming)
                        fresh.forEach { m ->
                            lastIncoming = maxOf(lastIncoming, m.id)
                            PcApi.incomingEvent(context, m)?.let { send(it) }
                        }
                        send(JSONObject().put("event", "changed"))
                    } catch (e: Exception) {
                        // Ignoré : la prochaine modification renverra l'état.
                    }
                }
            }
        }
    }
}
