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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** M1.1: foreground lifecycle, NSD advertisement and a short-lived one-time pairing-code gate. */
class ReceiverService : Service() {
    private val active = AtomicBoolean(false)
    private val io = Executors.newFixedThreadPool(4)
    private val pairingLock = Any()
    private val failedAttempts = ConcurrentHashMap<String, AttemptWindow>()
    @Volatile private var serverSocket: ServerSocket? = null
    private var nsdManager: NsdManager? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    @Volatile private var serviceName = "UDR"
    @Volatile private var pairingCode = ""
    @Volatile private var pairingExpiresAtMs = 0L
    @Volatile private var pairingCodeUsed = false
    @Volatile private var serverPort = 0
    @Volatile private var pendingRequestId = ""
    @Volatile private var pendingRemoteIp = ""
    @Volatile private var pendingDeviceName = ""
    @Volatile private var pendingExpiresAtMs = 0L
    @Volatile private var approvalState = STATE_NONE
    @Volatile private var sessionToken = ""
    @Volatile private var sessionExpiresAtMs = 0L

    private data class AttemptWindow(var startedAtMs: Long, var count: Int)

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        nsdManager = getSystemService(NSD_SERVICE) as NsdManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_APPROVE -> { approvePendingRequest(); return START_NOT_STICKY }
            ACTION_REJECT -> { rejectPendingRequest(); return START_NOT_STICKY }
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
            .putBoolean(KEY_RUNNING, false)
            .putInt(KEY_PORT, 0)
            .putString(KEY_PAIR_CODE, "------")
            .putLong(KEY_PAIR_EXPIRES_AT, 0L)
            .putBoolean(KEY_PAIR_USED, false)
            .putString(KEY_APPROVAL_STATE, STATE_NONE)
            .putString(KEY_PENDING_IP, "")
            .putString(KEY_PENDING_DEVICE, "")
            .putLong(KEY_PENDING_EXPIRES_AT, 0L)
            .apply()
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
                synchronized(pairingLock) {
                    pairingCode = newPairingCode()
                    pairingExpiresAtMs = System.currentTimeMillis() + PAIR_CODE_TTL_MS
                    pairingCodeUsed = false
                    pendingRequestId = ""
                    pendingRemoteIp = ""
                    pendingDeviceName = ""
                    pendingExpiresAtMs = 0L
                    approvalState = STATE_NONE
                    sessionToken = ""
                    sessionExpiresAtMs = 0L
                }
                failedAttempts.clear()
                serviceName = "UDR-${Build.MODEL.take(18).replace(Regex("[^A-Za-z0-9_-]"), "")}"
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean(KEY_RUNNING, true)
                    .putInt(KEY_PORT, serverPort)
                    .putString(KEY_PAIR_CODE, pairingCode)
                    .putLong(KEY_PAIR_EXPIRES_AT, pairingExpiresAtMs)
                    .putBoolean(KEY_PAIR_USED, false)
                    .putString(KEY_SERVICE_NAME, serviceName)
                    .putString(KEY_APPROVAL_STATE, STATE_NONE)
                    .putString(KEY_PENDING_IP, "")
                    .putString(KEY_PENDING_DEVICE, "")
                    .putLong(KEY_PENDING_EXPIRES_AT, 0L)
                    .apply()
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
            setAttribute("pairing", "six-digit-one-time-code")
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
            val peer = socket.inetAddress
            if (!(peer.isSiteLocalAddress || peer.isLinkLocalAddress || peer.isLoopbackAddress)) {
                writeResponse(socket.getOutputStream(), 403, """{"error":"local-network-only"}""")
                return
            }
            val input = socket.getInputStream().bufferedReader(Charsets.UTF_8)
            val output = socket.getOutputStream()
            val requestLine = input.readLine() ?: return
            if (requestLine.length > 2048) return
            val headers = mutableMapOf<String, String>()
            var headerBytes = 0
            while (true) {
                val line = input.readLine() ?: break
                headerBytes += line.length
                if (headerBytes > 8192) return
                if (line.isEmpty()) break
                val split = line.indexOf(':')
                if (split > 0) headers[line.substring(0, split).trim().lowercase()] =
                    line.substring(split + 1).trim()
            }
            val methodAndPath = requestLine.split(" ")
            val method = methodAndPath.getOrNull(0) ?: "GET"
            val path = methodAndPath.getOrNull(1) ?: "/"
            val rawLength = headers["content-length"]?.toIntOrNull() ?: 0
            if (rawLength < 0 || rawLength > MAX_REQUEST_BODY_BYTES) {
                writeResponse(output, 413, """{"error":"request-too-large"}""")
                return
            }
            val body = if (method == "POST" && rawLength > 0) {
                val chars = CharArray(rawLength)
                var offset = 0
                while (offset < rawLength) {
                    val count = input.read(chars, offset, rawLength - offset)
                    if (count < 0) break
                    offset += count
                }
                if (offset != rawLength) return
                String(chars)
            } else ""
            val response = when {
                method == "GET" && path == ReceiverProtocol.INFO_PATH -> {
                    val remaining = ((pairingExpiresAtMs - System.currentTimeMillis()).coerceAtLeast(0L) / 1000L)
                    200 to """{"name":"$serviceName","protocol":"udr-v1","port":$serverPort,"video":"not-enabled","pairingExpiresInSeconds":$remaining,"pairingAvailable":${!pairingCodeUsed && remaining > 0}}"""
                }
                method == "POST" && path == ReceiverProtocol.PAIR_PATH -> handlePairRequest(socket, body)
                method == "GET" && path.startsWith(ReceiverProtocol.PAIR_STATUS_PATH) -> handlePairStatus(socket, path)
                else -> 404 to """{"error":"not-found"}"""
            }
            writeResponse(output, response.first, response.second)
        }
    }

    private fun handlePairRequest(socket: Socket, body: String): Pair<Int, String> {
        val remote = socket.inetAddress?.hostAddress ?: "unknown"
        val now = System.currentTimeMillis()
        synchronized(pairingLock) {
            val window = failedAttempts[remote]
            if (window != null && now - window.startedAtMs < RATE_WINDOW_MS && window.count >= MAX_FAILED_ATTEMPTS) {
                return 429 to """{"status":"rate-limited"}"""
            }
            val supplied = Regex("\"code\"\\s*:\\s*\"([0-9]{6})\"")
                .find(body)?.groupValues?.getOrNull(1)
            val device = Regex("\"deviceName\"\\s*:\\s*\"([^\"]{1,64})\"")
                .find(body)?.groupValues?.getOrNull(1)?.replace(Regex("[\\r\\n]"), "") ?: "未知设备"
            if (pairingCodeUsed) return 410 to """{"status":"code-used"}"""
            if (now >= pairingExpiresAtMs) return 410 to """{"status":"code-expired"}"""
            if (supplied == null || supplied != pairingCode) {
                val current = failedAttempts[remote]
                if (current == null || now - current.startedAtMs >= RATE_WINDOW_MS) {
                    failedAttempts[remote] = AttemptWindow(now, 1)
                } else current.count += 1
                return 403 to """{"status":"rejected","message":"invalid pairing code"}"""
            }
            if (approvalState == STATE_PENDING || (approvalState == STATE_APPROVED && now < sessionExpiresAtMs)) {
                return 409 to """{"status":"receiver-busy"}"""
            }
            pairingCodeUsed = true
            pendingRequestId = randomHex(16)
            pendingRemoteIp = remote
            pendingDeviceName = device
            pendingExpiresAtMs = now + APPROVAL_TTL_MS
            approvalState = STATE_PENDING
            sessionToken = ""
            sessionExpiresAtMs = 0L
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(KEY_PAIR_USED, true)
                .putString(KEY_PAIR_CODE, "USED")
                .putString(KEY_APPROVAL_STATE, STATE_PENDING)
                .putString(KEY_PENDING_IP, remote)
                .putString(KEY_PENDING_DEVICE, device)
                .putLong(KEY_PENDING_EXPIRES_AT, pendingExpiresAtMs)
                .apply()
            return 202 to """{"status":"pending-approval","requestId":"$pendingRequestId","expiresInSeconds":120}"""
        }
    }

    private fun handlePairStatus(socket: Socket, path: String): Pair<Int, String> {
        val requestId = path.substringAfter("?id=", "").substringBefore("&")
        if (!requestId.matches(Regex("[a-f0-9]{32}"))) return 400 to """{"status":"invalid-request-id"}"""
        synchronized(pairingLock) {
            if (socket.inetAddress?.hostAddress != pendingRemoteIp || requestId != pendingRequestId) {
                return 403 to """{"status":"not-authorized"}"""
            }
            val now = System.currentTimeMillis()
            if (approvalState == STATE_PENDING && now >= pendingExpiresAtMs) {
                approvalState = STATE_EXPIRED
                persistApprovalState()
            }
            if (approvalState == STATE_APPROVED && now >= sessionExpiresAtMs) {
                approvalState = STATE_EXPIRED
                sessionToken = ""
                persistApprovalState()
            }
            return when (approvalState) {
                STATE_PENDING -> 200 to """{"status":"pending-approval"}"""
                STATE_APPROVED -> 200 to """{"status":"approved","sessionToken":"$sessionToken"}"""
                STATE_REJECTED -> 403 to """{"status":"rejected"}"""
                STATE_EXPIRED -> 410 to """{"status":"expired"}"""
                else -> 404 to """{"status":"unknown"}"""
            }
        }
    }

    private fun approvePendingRequest() {
        synchronized(pairingLock) {
            if (approvalState != STATE_PENDING || System.currentTimeMillis() >= pendingExpiresAtMs) return
            sessionToken = randomHex(32)
            sessionExpiresAtMs = System.currentTimeMillis() + SESSION_TTL_MS
            approvalState = STATE_APPROVED
            persistApprovalState()
        }
    }

    private fun rejectPendingRequest() {
        synchronized(pairingLock) {
            if (approvalState != STATE_PENDING) return
            approvalState = STATE_REJECTED
            sessionToken = ""
            sessionExpiresAtMs = 0L
            persistApprovalState()
        }
    }

    private fun persistApprovalState() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString(KEY_APPROVAL_STATE, approvalState)
            .putString(KEY_PENDING_IP, pendingRemoteIp)
            .putString(KEY_PENDING_DEVICE, pendingDeviceName)
            .putLong(KEY_PENDING_EXPIRES_AT, pendingExpiresAtMs)
            .apply()
    }

    private fun randomHex(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun writeResponse(output: java.io.OutputStream, status: Int, body: String) {
        val reason = when (status) {
            200 -> "OK"
            202 -> "Accepted"
            403 -> "Forbidden"
            410 -> "Gone"
            413 -> "Payload Too Large"
            429 -> "Too Many Requests"
            else -> "Not Found"
        }
        val bytes = body.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 $status $reason\r\n" +
            "Content-Type: application/json; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        output.write(header.toByteArray(Charsets.UTF_8))
        output.write(bytes)
        output.flush()
    }

    private fun newPairingCode(): String =
        (100000 + SecureRandom().nextInt(900000)).toString()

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
        const val ACTION_APPROVE = "com.mascgaici.udr.action.APPROVE"
        const val ACTION_REJECT = "com.mascgaici.udr.action.REJECT"
        const val PREFS = "udr_receiver_state"
        const val KEY_RUNNING = "running"
        const val KEY_PORT = "port"
        const val KEY_PAIR_CODE = "pair_code"
        const val KEY_PAIR_EXPIRES_AT = "pair_expires_at"
        const val KEY_PAIR_USED = "pair_used"
        const val KEY_SERVICE_NAME = "service_name"
        const val KEY_APPROVAL_STATE = "approval_state"
        const val KEY_PENDING_IP = "pending_ip"
        const val KEY_PENDING_DEVICE = "pending_device"
        const val KEY_PENDING_EXPIRES_AT = "pending_expires_at"
        const val STATE_NONE = "none"
        const val STATE_PENDING = "pending"
        const val STATE_APPROVED = "approved"
        const val STATE_REJECTED = "rejected"
        const val STATE_EXPIRED = "expired"
        private const val APPROVAL_TTL_MS = 2 * 60 * 1000L
        private const val SESSION_TTL_MS = 10 * 60 * 1000L
        private const val PAIR_CODE_TTL_MS = 5 * 60 * 1000L
        private const val RATE_WINDOW_MS = 60 * 1000L
        private const val MAX_FAILED_ATTEMPTS = 5
        private const val MAX_REQUEST_BODY_BYTES = 4096
        private const val CHANNEL_ID = "udr_receiver"
        private const val NOTIFICATION_ID = 3001
    }
}
