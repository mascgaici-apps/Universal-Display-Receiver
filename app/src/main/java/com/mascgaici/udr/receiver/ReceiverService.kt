package com.mascgaici.udr.receiver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.mascgaici.udr.R
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** M1: foreground lifecycle, NSD advertisement, local info and pairing-code endpoint. */
class ReceiverService : Service() {
    private val active = AtomicBoolean(false)
    private val io = Executors.newCachedThreadPool()
    private var serverSocket: ServerSocket? = null
    private var nsdManager: NsdManager? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var serviceName = "UDR"
    private var pairingCode = ""
    private var serverPort = 0

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        nsdManager = getSystemService(NSD_SERVICE) as NsdManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (active.compareAndSet(false, true)) {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
            startLocalEndpoint()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        active.set(false)
        unregisterNsd()
        try { serverSocket?.close() } catch (_: Exception) { }
        serverSocket = null
        io.shutdownNow()
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_RUNNING, false).putInt(KEY_PORT, 0)
            .putString(KEY_PAIR_CODE, "------").apply()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startLocalEndpoint() {
        io.execute {
            try {
                val listener = ServerSocket(0)
                serverSocket = listener
                serverPort = listener.localPort
                pairingCode = newPairingCode()
                serviceName = "UDR-${Build.MODEL.take(18).replace(Regex("[^A-Za-z0-9_-]"), "")}"
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean(KEY_RUNNING, true).putInt(KEY_PORT, serverPort)
                    .putString(KEY_PAIR_CODE, pairingCode).putString(KEY_SERVICE_NAME, serviceName).apply()
                registerNsd(serverPort, serviceName)
                while (active.get() && !listener.isClosed) {
                    val client = listener.accept()
                    io.execute { handleClient(client) }
                }
            } catch (_: Exception) {
                if (active.get()) stopSelf()
            }
        }
    }

    private fun registerNsd(port: Int, name: String) {
        val info = NsdServiceInfo().apply {
            serviceName = name
            serviceType = ReceiverProtocol.SERVICE_TYPE
            setPort(port)
            setAttribute("protocol", ReceiverProtocol.PROTOCOL_VERSION)
            setAttribute("pairing", "one-time-code")
        }
        try {
            nsdManager?.registerService(info, NsdManager.PROTOCOL_DNS_SD,
                object : NsdManager.RegistrationListener {
                    override fun onServiceRegistered(registered: NsdServiceInfo) {
                        serviceName = registered.serviceName
                        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putString(KEY_SERVICE_NAME, serviceName).apply()
                    }
                    override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) { }
                    override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) { }
                    override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) { }
                }.also { registrationListener = it })
        } catch (_: Exception) { }
    }

    private fun unregisterNsd() {
        try { registrationListener?.let { nsdManager?.unregisterService(it) } } catch (_: Exception) { }
        registrationListener = null
    }

    private fun handleClient(client: Socket) {
        client.use { socket ->
            socket.soTimeout = 4000
            val input = socket.getInputStream().bufferedReader(Charsets.UTF_8)
            val output = socket.getOutputStream().bufferedWriter(Charsets.UTF_8)
            val requestLine = input.readLine() ?: return
            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = input.readLine() ?: break
                if (line.isEmpty()) break
                val split = line.indexOf(':')
                if (split > 0) headers[line.substring(0, split).trim().lowercase()] = line.substring(split + 1).trim()
            }
            val methodAndPath = requestLine.split(" ")
            val method = methodAndPath.getOrNull(0) ?: "GET"
            val path = methodAndPath.getOrNull(1) ?: "/"
            val length = (headers["content-length"] ?: "0").toIntOrNull()?.coerceIn(0, 4096) ?: 0
            val body = if (method == "POST" && length > 0) {
                CharArray(length).also { input.read(it, 0, length) }.concatToString()
            } else ""
            val response = when {
                method == "GET" && path == ReceiverProtocol.INFO_PATH ->
                    200 to """{"name":"$serviceName","protocol":"udr-v1","port":$serverPort,"video":"not-enabled-in-m1"}"""
                method == "POST" && path == ReceiverProtocol.PAIR_PATH -> {
                    val supplied = Regex(""""code"\s*:\s*"([0-9]{6})"""").find(body)?.groupValues?.getOrNull(1)
                    if (supplied != null && supplied == pairingCode)
                        202 to """{"status":"code-valid","message":"M1 handshake accepted; media is not enabled yet"}"""
                    else 403 to """{"status":"rejected","message":"invalid pairing code"}"""
                }
                else -> 404 to """{"error":"not-found"}"""
            }
            val reason = when (response.first) { 200 -> "OK"; 202 -> "Accepted"; 403 -> "Forbidden"; else -> "Not Found" }
            val bytes = response.second.toByteArray(Charsets.UTF_8)
            output.write("HTTP/1.1 ${response.first} $reason\r\n")
            output.write("Content-Type: application/json; charset=utf-8\r\n")
            output.write("Content-Length: ${bytes.size}\r\n")
            output.write("Connection: close\r\n\r\n")
            output.flush()
            socket.getOutputStream().write(bytes)
            socket.getOutputStream().flush()
        }
    }

    private fun newPairingCode(): String = (100000 + SecureRandom().nextInt(900000)).toString()

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "UDR 接收服务", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("UDR 无线显示接收器")
            .setContentText("局域网发现服务正在运行")
            .setOngoing(true).build()

    companion object {
        const val ACTION_START = "com.mascgaici.udr.action.START"
        const val ACTION_STOP = "com.mascgaici.udr.action.STOP"
        const val PREFS = "udr_receiver_state"
        const val KEY_RUNNING = "running"
        const val KEY_PORT = "port"
        const val KEY_PAIR_CODE = "pair_code"
        const val KEY_SERVICE_NAME = "service_name"
        private const val CHANNEL_ID = "udr_receiver"
        private const val NOTIFICATION_ID = 3001
    }
}
