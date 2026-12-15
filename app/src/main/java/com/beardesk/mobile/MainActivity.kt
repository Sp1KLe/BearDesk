package com.beardesk.mobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.random.Random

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
    var deviceId by remember { mutableStateOf((100000..999999).random().toString()) }
    var targetId by remember { mutableStateOf("") }
    var showInfo by remember { mutableStateOf(false) }

    Scaffold(containerColor = Canvas) { padding ->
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
                    Text("Удалённый доступ • локальная сеть", fontSize = 12.sp, color = Muted)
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
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(deviceId, fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Cream, letterSpacing = 3.sp, modifier = Modifier.weight(1f))
                        IconButton(onClick = { deviceId = (100000..999999).random().toString() }) {
                            Icon(Icons.Default.Refresh, "Обновить ID", tint = Amber)
                        }
                    }
                    Text("Показывайте ID только человеку, которому доверяете.", color = Muted, fontSize = 12.sp)
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Новое подключение", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Cream)
                OutlinedTextField(
                    value = targetId,
                    onValueChange = { targetId = it.filter(Char::isDigit).take(6) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("ID удалённого устройства") },
                    placeholder = { Text("Например, 482193") },
                    leadingIcon = { Icon(Icons.Default.DesktopWindows, null) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp)
                )
                Button(
                    onClick = { },
                    enabled = targetId.length == 6,
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Color(0xFF38200D))
                ) {
                    Icon(Icons.Default.Link, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Подключиться", fontWeight = FontWeight.Bold)
                }
                Text("Подключение появится после настройки защищённого обмена и подтверждения на втором устройстве.", color = Muted, fontSize = 12.sp)
            }

            Surface(color = SurfaceHigh, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Shield, null, tint = Amber, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("Подключение только с разрешения", color = Cream, fontWeight = FontWeight.SemiBold)
                        Text("На принимающем устройстве будет виден запрос, который нужно подтвердить.", color = Muted, fontSize = 12.sp)
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.History, null, tint = Muted)
                Spacer(Modifier.width(8.dp))
                Text("История подключений", color = Cream, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                Text("Пока пусто", color = Muted, fontSize = 12.sp)
            }
            Spacer(Modifier.height(8.dp))
            Text("BearDesk  •  версия 0.1.0", color = Muted.copy(alpha = .7f), fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
        }
    }

    if (showInfo) {
        AlertDialog(
            onDismissRequest = { showInfo = false },
            title = { Text("BearDesk") },
            text = { Text("Первая версия интерфейса Android. Подключение будет работать в локальной Wi-Fi сети, с явным подтверждением на принимающем устройстве. Сейчас сетевой обмен ещё не реализован.") },
            confirmButton = { TextButton(onClick = { showInfo = false }) { Text("Понятно") } },
            containerColor = Surface,
            titleContentColor = Cream,
            textContentColor = Muted
        )
    }
}
