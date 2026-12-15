package com.beardesk.mobile

import android.os.Bundle
import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

private val Canvas = Color(0xFF171411)
private val Surface = Color(0xFF25201B)
private val SurfaceHigh = Color(0xFF302820)
private val Amber = Color(0xFFE9A66C)
private val Cream = Color(0xFFF5EDE4)
private val Muted = Color(0xFFB9AA9A)
private val Green = Color(0xFFA5C99A)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { BearDeskTheme { BearDeskHome() } }
    }
}

@Composable
private fun BearDeskTheme(content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        primary = Amber, onPrimary = Color(0xFF38200D),
        secondary = Color(0xFFD6BFA9), background = Canvas,
        surface = Surface, surfaceVariant = SurfaceHigh,
        onBackground = Cream, onSurface = Cream,
        onSurfaceVariant = Muted, outline = Color(0xFF625448)
    )
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
private fun BearDeskHome() {
    val context = LocalContext.current
    var deviceId by remember { mutableStateOf((100000..999999).random().toString()) }
    var targetId by remember { mutableStateOf("") }
    var showInfo by remember { mutableStateOf(false) }
    var incomingId by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("Запуск локальной службы…") }
    var error by remember { mutableStateOf<String?>(null) }
    var connectedPeer by remember { mutableStateOf<String?>(null) }
    var isController by remember { mutableStateOf(false) }
    var remoteFrame by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    val frameDecoder = remember { Executors.newSingleThreadExecutor() }
    val pendingFrame = remember { AtomicReference<ByteArray?>(null) }
    val decodingFrame = remember { AtomicBoolean(false) }

    val manager = remember(deviceId) {
        LanPairingManager(context, object : LanPairingManager.Callbacks {
            override fun onStatus(message: String) { status = message }
            override fun onIncomingRequest(controllerId: String) { incomingId = controllerId }
            override fun onPaired(peerId: String, controller: Boolean) {
                connectedPeer = peerId
                isController = controller
                incomingId = null
                status = if (controller) "Подключено. Ожидается трансляция экрана." else "Подключено. Можно начать трансляцию."
            }
            override fun onFrame(bytes: ByteArray) {
                pendingFrame.set(bytes)
                if (decodingFrame.compareAndSet(false, true)) {
                    frameDecoder.execute {
                        try {
                            while (true) {
                                val latest = pendingFrame.getAndSet(null) ?: break
                                val decoded = BitmapFactory.decodeByteArray(latest, 0, latest.size) ?: continue
                                context.mainExecutor.execute { remoteFrame = decoded.asImageBitmap() }
                            }
                        } finally {
                            decodingFrame.set(false)
                            if (pendingFrame.get() != null && decodingFrame.compareAndSet(false, true)) {
                                frameDecoder.execute {
                                    try {
                                        while (true) {
                                            val latest = pendingFrame.getAndSet(null) ?: break
                                            val decoded = BitmapFactory.decodeByteArray(latest, 0, latest.size) ?: continue
                                            context.mainExecutor.execute { remoteFrame = decoded.asImageBitmap() }
                                        }
                                    } finally { decodingFrame.set(false) }
                                }
                            }
                        }
                    }
                }
            }
            override fun onError(message: String) { error = message; status = message }
        })
    }
    DisposableEffect(manager) {
        manager.start(deviceId)
        onDispose { manager.close(); ScreenCaptureService.frameSink = null; frameDecoder.shutdownNow(); pendingFrame.set(null) }
    }

    val projectionManager = remember { context.getSystemService(android.content.Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager }
    val projectionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            ScreenCaptureService.frameSink = { bytes -> manager.sendFrame(bytes) }
            val serviceIntent = Intent(context, ScreenCaptureService::class.java).apply {
                putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(ScreenCaptureService.EXTRA_DATA, data)
            }
            if (android.os.Build.VERSION.SDK_INT >= 26) context.startForegroundService(serviceIntent) else context.startService(serviceIntent)
            status = "Трансляция экрана запущена"
        } else {
            status = "Разрешение на трансляцию не выдано"
        }
    }

    if (connectedPeer != null && isController) {
        Box(
            modifier = Modifier.fillMaxSize().background(Color.Black)
                .pointerInput(connectedPeer) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val x = down.position.x / size.width
                        val y = down.position.y / size.height
                        // Send the press as soon as the finger touches the viewer.
                        manager.sendGesture(x, y, x, y, 50)
                    }
                }
                .pointerInput(connectedPeer) {
                    var previous = androidx.compose.ui.geometry.Offset.Zero
                    detectDragGestures(
                        onDragStart = { previous = it },
                        onDrag = { change, _ ->
                            val current = change.position
                            // Send short movement segments continuously, not only on finger-up.
                            manager.sendGesture(
                                previous.x / size.width, previous.y / size.height,
                                current.x / size.width, current.y / size.height, 60
                            )
                            previous = current
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            if (remoteFrame != null) Image(bitmap = remoteFrame!!, contentDescription = "Экран удалённого устройства", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            else Text("Ожидание изображения…", color = Color.White.copy(alpha = .7f))
            Surface(modifier = Modifier.align(Alignment.TopStart).padding(12.dp), color = Color(0x99000000), shape = RoundedCornerShape(24.dp)) {
                Text("BearDesk • $connectedPeer", color = Color.White, modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp), fontSize = 12.sp)
            }
            FilledTonalButton(onClick = {
                manager.disconnect()
                connectedPeer = null
                remoteFrame = null
                status = "Сеанс завершён"
            }, modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)) { Text("Остановить") }
        }
    } else Scaffold(containerColor = Canvas) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(46.dp).background(Amber, RoundedCornerShape(15.dp)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Cable, null, tint = Color(0xFF38200D), modifier = Modifier.size(26.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("BearDesk", fontSize = 23.sp, fontWeight = FontWeight.Bold, color = Cream)
                    Text("Удалённый доступ • одна Wi-Fi сеть", fontSize = 12.sp, color = Muted)
                }
                IconButton(onClick = { showInfo = true }) { Icon(Icons.Default.Info, "О приложении", tint = Muted) }
            }

            Surface(color = Surface, shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Wifi, null, tint = Green)
                        Spacer(Modifier.width(8.dp))
                        Text("ВАША СЕТЬ", color = Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
                        Spacer(Modifier.weight(1f))
                        Surface(color = Green.copy(alpha = .14f), shape = CircleShape) {
                            Text("ЛОКАЛЬНО", color = Green, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                        }
                    }
                    Text("Ваш ID устройства", color = Muted, fontSize = 14.sp)
                    Text(deviceId, fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Cream, letterSpacing = 3.sp)
                    Text("Введите этот ID на другом телефоне в той же Wi-Fi сети.", color = Muted, fontSize = 12.sp)
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Подключиться к устройству", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Cream)
                OutlinedTextField(
                    value = targetId,
                    onValueChange = { targetId = it.filter(Char::isDigit).take(6) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("ID второго устройства") },
                    placeholder = { Text("Например, 482193") },
                    leadingIcon = { Icon(Icons.Default.DesktopWindows, null) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp)
                )
                Button(
                    onClick = { error = null; manager.connect(targetId) },
                    enabled = targetId.length == 6 && connectedPeer == null,
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Color(0xFF38200D))
                ) {
                    Icon(Icons.Default.Link, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Найти и подключиться", fontWeight = FontWeight.Bold)
                }
            }

            if (connectedPeer != null && !isController) {
                Button(
                    onClick = { projectionLauncher.launch(projectionManager.createScreenCaptureIntent()) },
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    shape = RoundedCornerShape(16.dp)
                ) { Text("Начать трансляцию экрана") }
                Text("Android покажет системный запрос. Трансляция начнётся только после твоего разрешения.", color = Muted, fontSize = 12.sp)
                TextButton(onClick = { context.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
                    Text("Включить службу управления в настройках Android")
                }
                Text("Для управления нужно вручную включить BearDesk в специальных возможностях Android.", color = Muted, fontSize = 12.sp)
                OutlinedButton(onClick = {
                    context.stopService(Intent(context, ScreenCaptureService::class.java))
                    ScreenCaptureService.frameSink = null
                    manager.disconnect()
                    connectedPeer = null
                    remoteFrame = null
                    status = "Сеанс завершён"
                }, modifier = Modifier.fillMaxWidth()) { Text("Остановить сеанс") }
            }

            Surface(color = SurfaceHigh, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (connectedPeer != null) Icons.Default.CheckCircle else Icons.Default.WifiTethering, null, tint = if (connectedPeer != null) Green else Amber, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(if (connectedPeer != null) "Устройство подключено" else "Состояние", color = Cream, fontWeight = FontWeight.SemiBold)
                        Text(status, color = Muted, fontSize = 12.sp)
                        if (connectedPeer != null) {
                            Text(if (isController) "Роль: управляющее устройство" else "Роль: устройство, которое передаёт экран", color = Green, fontSize = 12.sp)
                        }
                    }
                }
            }

            Text(
                "Доступны подключение по Wi-Fi и отправка кадров экрана после системного разрешения. Передача файлов ещё не реализована.",
                color = Muted, fontSize = 12.sp
            )
            Text("BearDesk • версия 0.2.0", color = Muted.copy(alpha = .7f), fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
        }
    }

    if (incomingId != null) {
        AlertDialog(
            onDismissRequest = { manager.rejectIncoming(); incomingId = null },
            title = { Text("Запрос на подключение") },
            text = { Text("Устройство с ID $incomingId хочет подключиться к вашему телефону. Разрешить подключение?") },
            confirmButton = {
                TextButton(onClick = { manager.acceptIncoming(); incomingId = null }) { Text("Разрешить") }
            },
            dismissButton = {
                TextButton(onClick = { manager.rejectIncoming(); incomingId = null }) { Text("Отклонить") }
            },
            containerColor = Surface, titleContentColor = Cream, textContentColor = Muted
        )
    }

    if (error != null) {
        AlertDialog(
            onDismissRequest = { error = null },
            title = { Text("Не удалось подключиться") },
            text = { Text(error.orEmpty()) },
            confirmButton = { TextButton(onClick = { error = null }) { Text("ОК") } },
            containerColor = Surface, titleContentColor = Cream, textContentColor = Muted
        )
    }

    if (showInfo) {
        AlertDialog(
            onDismissRequest = { showInfo = false },
            title = { Text("BearDesk") },
            text = { Text("Версия 0.2.0 умеет находить устройства BearDesk в одной Wi-Fi сети и запрашивать разрешение на подключение. Передача экрана, управление и обмен файлами пока не реализованы. Для каждого подключения требуется явное подтверждение на принимающем телефоне.") },
            confirmButton = { TextButton(onClick = { showInfo = false }) { Text("Понятно") } },
            containerColor = Surface, titleContentColor = Cream, textContentColor = Muted
        )
    }
}
