package com.beardesk.mobile

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

/**
 * Local-network pairing only. A peer is never considered connected until the
 * receiving device explicitly accepts the incoming request.
 */
class LanPairingManager(
    context: Context,
    private val callbacks: Callbacks
) {
    interface Callbacks {
        fun onStatus(message: String)
        fun onIncomingRequest(controllerId: String)
        fun onPaired(peerId: String, isController: Boolean)
        fun onError(message: String)
    }

    private val appContext = context.applicationContext
    private val nsd = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newCachedThreadPool()
    private var server: ServerSocket? = null
    private var pendingSocket: Socket? = null
    private var pendingPeerId: String = ""
    private var activeSocket: Socket? = null
    private var registration: NsdManager.RegistrationListener? = null
    private var discovery: NsdManager.DiscoveryListener? = null
    private var ownId: String = ""
    @Volatile private var closed = false

    fun start(deviceId: String) {
        ownId = deviceId
        closed = false
        executor.execute {
            try {
                val socketServer = ServerSocket(0)
                server = socketServer
                publish(deviceId, socketServer.localPort)
                while (!closed) {
                    val socket = socketServer.accept()
                    executor.execute { handleIncoming(socket) }
                }
            } catch (e: Exception) {
                if (!closed) postError("Не удалось запустить локальное подключение: ${e.message}")
            }
        }
    }

    private fun publish(id: String, port: Int) {
        val info = NsdServiceInfo().apply {
            serviceName = "BearDesk-$id"
            serviceType = SERVICE_TYPE
            setPort(port)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                postError("Не удалось объявить устройство в Wi-Fi сети (код $errorCode)")
            }
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                postStatus("Ожидание подключений в этой Wi-Fi сети")
            }
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
        }
        registration = listener
        try {
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            postError("Ошибка обнаружения устройств: ${e.message}")
        }
    }

    private fun handleIncoming(socket: Socket) {
        try {
            socket.soTimeout = 30_000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
            val request = reader.readLine() ?: throw IllegalStateException("Пустой запрос")
            val parts = request.split("|")
            if (parts.size != 2 || parts[0] != "PAIR" || !parts[1].matches(Regex("\\d{6}"))) {
                writer.write("REJECT\n")
                writer.flush()
                socket.close()
                return
            }
            val controllerId = parts[1]
            pendingSocket?.close()
            pendingSocket = socket
            pendingPeerId = controllerId
            postIncoming(controllerId)
        } catch (e: Exception) {
            try { socket.close() } catch (_: Exception) { }
        }
    }

    fun acceptIncoming() {
        val socket = pendingSocket ?: return
        executor.execute {
            try {
                val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
                writer.write("ACCEPT\n")
                writer.flush()
                activeSocket = socket
                pendingSocket = null
                postPaired(pendingPeerId, false)
            } catch (e: Exception) {
                postError("Не удалось подтвердить подключение")
                try { socket.close() } catch (_: Exception) { }
            }
        }
    }

    fun rejectIncoming() {
        val socket = pendingSocket ?: return
        pendingSocket = null
        executor.execute {
            try {
                val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
                writer.write("REJECT\n")
                writer.flush()
            } catch (_: Exception) { }
            try { socket.close() } catch (_: Exception) { }
        }
    }

    fun connect(targetId: String) {
        if (!targetId.matches(Regex("\\d{6}"))) {
            postError("Введите шестизначный ID")
            return
        }
        postStatus("Поиск устройства $targetId в этой Wi-Fi сети…")
        lateinit var listener: NsdManager.DiscoveryListener\n        listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                stopDiscovery(this)
                postError("Не удалось начать поиск устройств (код $errorCode)")
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                stopDiscovery(this)
            }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceName == "BearDesk-$targetId") {
                    try {
                        nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                                stopDiscovery(listener)
                                postError("Не удалось найти устройство (код $errorCode)")
                            }
                            override fun onServiceResolved(info: NsdServiceInfo) {
                                stopDiscovery(listener)
                                connectResolved(info)
                            }
                        })
                    } catch (e: Exception) {
                        stopDiscovery(listener)
                        postError("Ошибка поиска устройства: ${e.message}")
                    }
                }
            }
        }
        discovery = listener
        try {
            nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            stopDiscovery(listener)
            postError("Не удалось начать поиск: ${e.message}")
        }
    }

    private fun connectResolved(info: NsdServiceInfo) {
        executor.execute {
            try {
                val socket = Socket(info.host, info.port)
                socket.soTimeout = 30_000
                val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                writer.write("PAIR|$ownId\n")
                writer.flush()
                postStatus("Запрос отправлен. Подтвердите его на втором телефоне.")
                val response = reader.readLine()
                if (response == "ACCEPT") {
                    activeSocket = socket
                    postPaired(info.serviceName.removePrefix("BearDesk-"), true)
                } else {
                    socket.close()
                    postStatus("Подключение отклонено")
                }
            } catch (e: Exception) {
                postError("Не удалось подключиться. Проверьте, что оба телефона в одной Wi-Fi сети.")
            }
        }
    }

    private fun stopDiscovery(listener: NsdManager.DiscoveryListener) {
        try { nsd.stopServiceDiscovery(listener) } catch (_: Exception) { }
    }

    fun close() {
        closed = true
        try { pendingSocket?.close() } catch (_: Exception) { }
        try { activeSocket?.close() } catch (_: Exception) { }
        try { server?.close() } catch (_: Exception) { }
        registration?.let { try { nsd.unregisterService(it) } catch (_: Exception) { } }
        discovery?.let { stopDiscovery(it) }
        executor.shutdownNow()
    }

    private fun postStatus(value: String) = main.post { callbacks.onStatus(value) }
    private fun postIncoming(id: String) = main.post { callbacks.onIncomingRequest(id) }
    private fun postPaired(id: String, controller: Boolean) = main.post { callbacks.onPaired(id, controller) }
    private fun postError(value: String) = main.post { callbacks.onError(value) }

    companion object {
        private const val SERVICE_TYPE = "_beardesk._tcp."
    }
}
