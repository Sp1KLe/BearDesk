package com.beardesk.mobile

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Consent-based LAN pairing and framed screen-image transport. */
class LanPairingManager(context: Context, private val callbacks: Callbacks) {
    interface Callbacks {
        fun onStatus(message: String)
        fun onIncomingRequest(controllerId: String)
        fun onPaired(peerId: String, isController: Boolean)
        fun onFrame(bytes: ByteArray)
        fun onError(message: String)
    }

    private val appContext = context.applicationContext
    private val nsd = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newCachedThreadPool()
    private val gestureExecutor = Executors.newSingleThreadExecutor()
    private val frameExecutor = Executors.newSingleThreadExecutor()
    private val latestFrame = AtomicReference<ByteArray?>(null)
    private val frameWriterRunning = AtomicBoolean(false)
    private var server: ServerSocket? = null
    @Volatile private var pendingSocket: Socket? = null
    @Volatile private var pendingPeerId = ""
    @Volatile private var activeSocket: Socket? = null
    @Volatile private var input: DataInputStream? = null
    @Volatile private var output: DataOutputStream? = null
    @Volatile private var registration: NsdManager.RegistrationListener? = null
    @Volatile private var discovery: NsdManager.DiscoveryListener? = null
    private var ownId = ""
    @Volatile private var closed = false
    private val writeLock = Any()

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
                if (!closed) postError("Не удалось запустить локальную службу: ${e.message}")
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
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) { postError("Ошибка объявления устройства: $errorCode") }
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) { postStatus("Ожидание подключений в Wi-Fi") }
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
        }
        registration = listener
        try { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
        catch (e: Exception) { postError("Ошибка обнаружения: ${e.message}") }
    }

    private fun readLine(socket: Socket): String {
        val bytes = ArrayList<Byte>()
        while (bytes.size < 128) {
            val b = socket.getInputStream().read()
            if (b < 0 || b == 10) break
            if (b != 13) bytes.add(b.toByte())
        }
        return bytes.toByteArray().toString(Charsets.UTF_8)
    }

    private fun writeLine(socket: Socket, value: String) {
        socket.getOutputStream().write((value + "\n").toByteArray(Charsets.UTF_8))
        socket.getOutputStream().flush()
    }

    private fun handleIncoming(socket: Socket) {
        try {
            socket.soTimeout = 30_000
            val request = readLine(socket).split("|")
            if (request.size != 2 || request[0] != "PAIR" || !request[1].matches(Regex("\\d{6}"))) {
                writeLine(socket, "REJECT"); socket.close(); return
            }
            pendingSocket?.close()
            pendingSocket = socket
            pendingPeerId = request[1]
            postIncoming(request[1])
        } catch (_: Exception) { try { socket.close() } catch (_: Exception) { } }
    }

    fun acceptIncoming() {
        val socket = pendingSocket ?: return
        executor.execute {
            try {
                writeLine(socket, "ACCEPT")
                activate(socket)
                pendingSocket = null
                postPaired(pendingPeerId, false)
                startInputReader()
            } catch (e: Exception) {
                postError("Не удалось подтвердить подключение: ${e.message}")
                try { socket.close() } catch (_: Exception) { }
            }
        }
    }

    fun rejectIncoming() {
        val socket = pendingSocket ?: return
        pendingSocket = null
        executor.execute {
            try { writeLine(socket, "REJECT") } catch (_: Exception) { }
            try { socket.close() } catch (_: Exception) { }
        }
    }

    fun connect(targetId: String) {
        if (!targetId.matches(Regex("\\d{6}"))) { postError("Введите шестизначный ID"); return }
        postStatus("Поиск устройства $targetId…")
        lateinit var listener: NsdManager.DiscoveryListener
        listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { stopDiscovery(this); postError("Ошибка поиска: $errorCode") }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = stopDiscovery(this)
            override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceName == "BearDesk-$targetId") {
                    try {
                        nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) { stopDiscovery(listener); postError("Устройство не найдено: $errorCode") }
                            override fun onServiceResolved(info: NsdServiceInfo) { stopDiscovery(listener); connectResolved(info) }
                        })
                    } catch (e: Exception) { stopDiscovery(listener); postError("Ошибка поиска: ${e.message}") }
                }
            }
        }
        discovery = listener
        try { nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
        catch (e: Exception) { stopDiscovery(listener); postError("Не удалось начать поиск: ${e.message}") }
    }

    private fun connectResolved(info: NsdServiceInfo) {
        executor.execute {
            try {
                val socket = Socket(info.host, info.port)
                socket.soTimeout = 30_000
                writeLine(socket, "PAIR|$ownId")
                postStatus("Запрос отправлен. Подтвердите его на втором телефоне.")
                if (readLine(socket) == "ACCEPT") {
                    activate(socket)
                    postPaired(info.serviceName.removePrefix("BearDesk-"), true)
                    startFrameReader()
                } else {
                    socket.close(); postStatus("Подключение отклонено")
                }
            } catch (e: Exception) { postError("Не удалось подключиться. Проверьте общую Wi-Fi сеть.") }
        }
    }

    private fun activate(socket: Socket) {
        socket.soTimeout = 0
        activeSocket = socket
        input = DataInputStream(socket.getInputStream())
        output = DataOutputStream(socket.getOutputStream())
    }

    /** Receiver sends JPEG frames; controller reads bounded length-prefixed packets. */
    fun sendFrame(jpeg: ByteArray) {
        if (jpeg.isEmpty() || jpeg.size > MAX_FRAME_BYTES) return
        // Keep only the newest waiting frame: old frames are useless for live viewing.
        latestFrame.set(jpeg)
        if (frameWriterRunning.compareAndSet(false, true)) {
            frameExecutor.execute {
                try {
                    while (true) {
                        val frame = latestFrame.getAndSet(null) ?: break
                        val out = output ?: break
                        out.writeInt(frame.size)
                        out.write(frame)
                        out.flush()
                    }
                } catch (e: Exception) {
                    postError("Потеряно соединение: ${e.message}")
                } finally {
                    frameWriterRunning.set(false)
                    // Close the race where a new frame arrived as the writer was stopping.
                    if (latestFrame.get() != null && frameWriterRunning.compareAndSet(false, true)) {
                        frameExecutor.execute { drainLatestFrames() }
                    }
                }
            }
        }
    }

    private fun drainLatestFrames() {
        try {
            while (true) {
                val frame = latestFrame.getAndSet(null) ?: break
                val out = output ?: break
                out.writeInt(frame.size)
                out.write(frame)
                out.flush()
            }
        } catch (e: Exception) {
            postError("Потеряно соединение: ${e.message}")
        } finally {
            frameWriterRunning.set(false)
            if (latestFrame.get() != null && frameWriterRunning.compareAndSet(false, true)) {
                frameExecutor.execute { drainLatestFrames() }
            }
        }
    }

    fun sendGesture(startX: Float, startY: Float, endX: Float, endY: Float, durationMs: Int) {
        gestureExecutor.execute {
            try {
                synchronized(writeLock) {
                    val out = output ?: return@execute
                    out.writeInt(-1)
                    out.writeFloat(startX.coerceIn(0f, 1f))
                    out.writeFloat(startY.coerceIn(0f, 1f))
                    out.writeFloat(endX.coerceIn(0f, 1f))
                    out.writeFloat(endY.coerceIn(0f, 1f))
                    out.writeInt(durationMs.coerceIn(50, 1500))
                    out.flush()
                }
            } catch (e: Exception) { postError("Не удалось отправить касание: ${e.message}") }
        }
    }

    private fun startInputReader() {
        executor.execute {
            try {
                val stream = input ?: return@execute
                while (!closed && activeSocket?.isClosed == false) {
                    val marker = stream.readInt()
                    if (marker != -1) throw IllegalStateException("Неизвестный пакет управления")
                    val sx = stream.readFloat()
                    val sy = stream.readFloat()
                    val ex = stream.readFloat()
                    val ey = stream.readFloat()
                    val duration = stream.readInt()
                    RemoteControlAccessibilityService.performRemoteGesture(sx, sy, ex, ey, duration)
                }
            } catch (e: Exception) {
                if (!closed) postError("Канал управления закрыт: ${e.message}")
            }
        }
    }

    private fun startFrameReader() {
        executor.execute {
            try {
                val stream = input ?: return@execute
                while (!closed && activeSocket?.isClosed == false) {
                    val size = stream.readInt()
                    if (size <= 0 || size > MAX_FRAME_BYTES) throw IllegalStateException("Некорректный размер кадра")
                    val frame = ByteArray(size)
                    stream.readFully(frame)
                    main.post { callbacks.onFrame(frame) }
                }
            } catch (e: Exception) {
                if (!closed) postError("Трансляция прервана: ${e.message}")
            }
        }
    }

    fun disconnect() {
        try { activeSocket?.close() } catch (_: Exception) { }
        activeSocket = null
        input = null
        output = null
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
        gestureExecutor.shutdownNow()
        frameExecutor.shutdownNow()
        latestFrame.set(null)
    }

    private fun postStatus(value: String) = main.post { callbacks.onStatus(value) }
    private fun postIncoming(id: String) = main.post { callbacks.onIncomingRequest(id) }
    private fun postPaired(id: String, controller: Boolean) = main.post { callbacks.onPaired(id, controller) }
    private fun postError(value: String) = main.post { callbacks.onError(value) }

    companion object {
        private const val SERVICE_TYPE = "_beardesk._tcp."
        private const val MAX_FRAME_BYTES = 2 * 1024 * 1024
    }
}
