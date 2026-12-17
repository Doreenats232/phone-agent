package com.phoneagent.ui

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.phoneagent.core.AgentHub
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import com.phoneagent.ui.theme.Violet
import com.phoneagent.ui.theme.VioletDeep
import com.phoneagent.ui.theme.VioletSoft
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.phoneagent.core.ChatLine

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(vm: ChatViewModel, onSettings: () -> Unit, onHistory: () -> Unit) {
    val messages by vm.messages.collectAsState()
    val status by vm.status.collectAsState()
    val running by vm.running.collectAsState()
    val listening by vm.listening.collectAsState()
    val attached by vm.attached.collectAsState()
    val hostCtx = androidx.compose.ui.platform.LocalContext.current
    val phoneApp = hostCtx.applicationContext as com.phoneagent.PhoneAgentApp
    var standby by remember { mutableStateOf(phoneApp.settings.voiceEnabled) }
    var settingUp by remember { mutableStateOf(false) }
    val uiScope = androidx.compose.runtime.rememberCoroutineScope()
    fun turnOnHandsFree() {
        uiScope.launch {
            settingUp = true
            val ok = com.phoneagent.voice.HandsFree.enable(phoneApp) { AgentHub.log("system", it) }
            standby = ok && phoneApp.settings.voiceEnabled
            settingUp = false
            if (ok) {
                if (!android.provider.Settings.canDrawOverlays(hostCtx)) {
                    AgentHub.log("system", "One more step: allow \"Display over other apps\" so the assistant bar can appear.")
                    runCatching {
                        hostCtx.startActivity(
                            android.content.Intent(
                                android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                android.net.Uri.parse("package:${hostCtx.packageName}")
                            )
                        )
                    }
                } else if (!hostCtx.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(hostCtx.packageName)) {
                    runCatching {
                        hostCtx.startActivity(
                            android.content.Intent(
                                android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                android.net.Uri.parse("package:${hostCtx.packageName}")
                            )
                        )
                    }
                }
            }
        }
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) turnOnHandsFree() else AgentHub.log("system", "Hands-free needs the microphone permission.")
    }
    val files by vm.files.collectAsState()
    var menuOpen by remember { mutableStateOf(false) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.attachFile(uri) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) vm.attachImage(uri) }
    var input by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("PhoneAgent", fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onBackground) },
                colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                actions = {
                    IconButton(onClick = { vm.startCall() }) {
                        Icon(Icons.Default.Call, contentDescription = "Voice call", tint = MaterialTheme.colorScheme.primary)
                    }
                    IconButton(onClick = onHistory) {
                        Icon(Icons.Default.History, contentDescription = "History")
                    }
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFF0C1524), Color(0xFF05080F), Color(0xFF05080F))))) {
            StatusBar(status = status, running = running, onStop = { vm.stop() })
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (standby) "Hands-free is on" else "Hands-free is off",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (standby) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            if (standby) "Say \"${phoneApp.settings.wakeLabel}\" from any screen." else "Turn on, then just say \"${phoneApp.settings.wakeLabel}\" anywhere.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    androidx.compose.material3.Button(
                        enabled = !settingUp,
                        onClick = {
                            if (standby) {
                                com.phoneagent.voice.HandsFree.disable(phoneApp)
                                standby = false
                            } else if (androidx.core.content.ContextCompat.checkSelfPermission(
                                    hostCtx, android.Manifest.permission.RECORD_AUDIO
                                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                            ) {
                                turnOnHandsFree()
                            } else {
                                micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
                            }
                        }
                    ) { Text(if (settingUp) "Setting up..." else if (standby) "Turn off" else "Turn on") }
                }
            }
            MediaPanel(onAsk = { vm.attachBase64(it) })

            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                if (messages.isEmpty()) {
                    item { EmptyHint(onExample = { vm.send(it) }) }
                }
                items(messages) { line -> Bubble(line) }
            }

            if (files.isNotEmpty()) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp).horizontalScroll(androidx.compose.foundation.rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    files.forEach { f ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.clickable { vm.removeFile(f) }
                        ) {
                            Text("$f  ✕", modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            val thumb = rememberThumb(attached)
            if (thumb != null) {
                Box(modifier = Modifier.padding(start = 14.dp, top = 6.dp)) {
                    Image(
                        bitmap = thumb,
                        contentDescription = "Attached image",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(72.dp).clip(RoundedCornerShape(14.dp))
                    )
                    Box(
                        modifier = Modifier.align(Alignment.TopEnd).size(22.dp)
                            .background(Color(0xFF000000).copy(alpha = 0.65f), androidx.compose.foundation.shape.CircleShape)
                            .clickable { vm.clearAttachment() },
                        contentAlignment = Alignment.Center
                    ) { Icon(Icons.Default.Close, contentDescription = "Remove image", tint = Color.White, modifier = Modifier.size(14.dp)) }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant, androidx.compose.foundation.shape.CircleShape)
                        .border(1.dp, MaterialTheme.colorScheme.outline, androidx.compose.foundation.shape.CircleShape)
                        .clickable { menuOpen = true },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Attach", tint = MaterialTheme.colorScheme.primary)
                    androidx.compose.material3.DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("Photo") },
                            onClick = {
                                menuOpen = false
                                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            }
                        )
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("File") },
                            onClick = {
                                menuOpen = false
                                filePicker.launch(arrayOf("*/*"))
                            }
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Ask me to do anything...", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                    maxLines = 4,
                    shape = RoundedCornerShape(28.dp),
                    colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                        cursorColor = MaterialTheme.colorScheme.primary
                    )
                )
                Spacer(Modifier.width(8.dp))
                val goldBrush = androidx.compose.ui.graphics.Brush.linearGradient(listOf(VioletSoft, Violet, VioletDeep))
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .background(if (listening) androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFFFF8A8A), Color(0xFFD94F4F))) else goldBrush, androidx.compose.foundation.shape.CircleShape)
                        .clickable { vm.toggleMic() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (listening) Icons.Default.MicOff else Icons.Default.Mic,
                        contentDescription = "Voice input",
                        tint = Color.White
                    )
                }
                Spacer(Modifier.width(8.dp))
                val canSend = (input.isNotBlank() || attached != null || files.isNotEmpty()) && !running
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant, androidx.compose.foundation.shape.CircleShape)
                        .border(1.dp, if (canSend) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, androidx.compose.foundation.shape.CircleShape)
                        .clickable(enabled = canSend) {
                            val text = input.trim()
                            if (text.isNotEmpty() || attached != null || files.isNotEmpty()) {
                                vm.send(text)
                                input = ""
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send",
                        tint = if (canSend) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusBar(status: String, running: Boolean, onStop: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = status,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.weight(1f),
                maxLines = 2
            )
            if (running) {
                Button(
                    onClick = onStop,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Stop")
                }
            }
        }
        if (running) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        }
    }
}

@Composable
private fun Bubble(line: ChatLine) {
    val isUser = line.role == "user"
    val isTool = line.role == "tool"
    val isSystem = line.role == "system"
    val container = when {
        isUser -> MaterialTheme.colorScheme.primaryContainer
        isTool -> Color.Transparent
        isSystem -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val textColor = if (isTool) {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = if (isUser) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Surface(
            color = container,
            shape = RoundedCornerShape(
                topStart = 20.dp, topEnd = 20.dp,
                bottomStart = if (isUser) 20.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 20.dp
            ),
            border = if (isTool) null else androidx.compose.foundation.BorderStroke(
                1.dp,
                if (isUser) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant
            ),
            modifier = Modifier.widthIn(max = 320.dp)
        ) {
            Column {
                val pic = rememberThumb(line.image, 2)
                var showFull by remember { mutableStateOf(false) }
                if (showFull && line.image != null) {
                    EnlargedPicture(com.phoneagent.core.GalleryImage("Photo", line.image), null) { showFull = false }
                }
                if (pic != null) {
                    Image(
                        bitmap = pic,
                        contentDescription = "Sent image",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.padding(8.dp).widthIn(max = 220.dp).clip(RoundedCornerShape(14.dp)).clickable { showFull = true }
                    )
                }
                Text(
                    text = line.text,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
                    style = if (isTool) {
                        MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                    } else {
                        MaterialTheme.typography.bodyMedium
                    },
                    color = textColor
                )
            }
        }
    }
}

@Composable
private fun EmptyHint(onExample: (String) -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("How can I help?", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(8.dp))
        Text(
            "Type, talk, or send a photo. Tap the call icon to talk hands-free:",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        listOf(
            "Open WhatsApp and read my latest messages",
            "Read my last three text messages",
            "Find a music app and open it",
            "What is the weather like in my area?"
        ).forEach { example ->
            TextButton(onClick = { onExample(example) }) { Text(example) }
        }
    }
}


@Composable
private fun rememberThumb(b64: String?, sample: Int = 4): ImageBitmap? = remember(b64) {
    if (b64 == null) {
        null
    } else {
        runCatching {
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
        }.getOrNull()
    }
}
