package com.phoneagent.ui

import androidx.activity.result.IntentSenderRequest
import com.google.android.gms.auth.api.identity.Identity
import com.phoneagent.google.GoogleAccess
import com.phoneagent.google.GoogleApi

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.foundation.clickable
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.phoneagent.PhoneAgentApp
import com.phoneagent.ai.OpenAiClient
import com.phoneagent.core.Permissions
import com.phoneagent.data.PinVault
import com.phoneagent.service.OverlayService
import com.phoneagent.voice.ModelDownloader
import com.phoneagent.voice.VoiceService
import kotlinx.coroutines.launch
import java.io.File

private const val OEM_GUIDE =
    "Android kills background voice listeners aggressively. Do all of these once:\n" +
        "• Stock / Pixel: Settings > Apps > PhoneAgent > Battery > Unrestricted.\n" +
        "• Xiaomi / Redmi / POCO (MIUI, HyperOS): Settings > Apps > Manage apps > PhoneAgent > Autostart ON, Battery saver > No restrictions, and lock the app in Recents.\n" +
        "• Samsung (One UI): Settings > Apps > PhoneAgent > Battery > Unrestricted. Device care > Battery > Background usage limits: make sure PhoneAgent is NOT in Sleeping or Deep sleeping apps.\n" +
        "• Tecno / Infinix (HiOS, XOS): Phone Manager > Startup manager > PhoneAgent ON, and Settings > Apps > PhoneAgent > Battery > Unrestricted.\n" +
        "• Oppo / Realme / OnePlus (ColorOS, Realme UI): Settings > Battery > App battery management > PhoneAgent > Allow background activity and Auto launch ON.\n" +
        "• Huawei / Honor: Settings > Apps > Launch > PhoneAgent > manage manually and enable all three switches."

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as PhoneAgentApp
    val s = app.settings
    val vault = remember { PinVault(ctx) }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    // Re-read permission state whenever the screen resumes (user returns from system settings).
    var tick by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) tick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val perms = remember(tick) { Permissions.items(ctx) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }

    var baseUrl by remember { mutableStateOf(s.baseUrl) }
    var apiKey by remember { mutableStateOf(s.apiKey) }
    var model by remember { mutableStateOf(s.model) }
    var picoKey by remember { mutableStateOf(s.picovoiceKey) }
    var wakeLabel by remember { mutableStateOf(s.wakeLabel) }
    var preset by remember { mutableStateOf(s.wakePreset) }
    var customKw by remember { mutableStateOf(s.customKeyword) }
    var denylist by remember { mutableStateOf(s.denylist) }
    var voiceOn by remember { mutableStateOf(s.voiceEnabled) }
    var bootOn by remember { mutableStateOf(s.bootAutostart) }
    var voskOn by remember { mutableStateOf(s.useVosk) }
    var autoSend by remember { mutableStateOf(s.autoSend) }
    var vision by remember { mutableStateOf(s.sendScreenshots) }
    var speak by remember { mutableStateOf(s.speakReplies) }
    var pinOn by remember { mutableStateOf(s.pinEnabled) }
    var pinInput by remember { mutableStateOf("") }
    var passInput by remember { mutableStateOf("") }
    val hasPin by remember(tick) { mutableStateOf(vault.hasPin()) }
    var pinStored by remember { mutableStateOf(hasPin) }
    var hasPass by remember(tick) { mutableStateOf(s.hasPassphrase()) }
    var voskStatus by remember {
        mutableStateOf(if (File(ctx.filesDir, "vosk-model").isDirectory) "Installed" else "Not installed")
    }
    var downloading by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }

    fun saveText() {
        s.baseUrl = baseUrl
        s.apiKey = apiKey
        s.model = model
        s.picovoiceKey = picoKey
        s.wakeLabel = wakeLabel
        s.wakePreset = preset
        s.customKeyword = customKw
        s.denylist = denylist
    }

    fun toast(message: String) {
        scope.launch { snackbar.showSnackbar(message) }
    }

    var dailyOn by remember { mutableStateOf(s.dailyHeadsUp) }
    var alertMail by remember { mutableStateOf(s.alertEmail) }
    var alertCall by remember { mutableStateOf(s.alertCalls) }
    var alertBat by remember { mutableStateOf(s.alertBattery) }
    var spoken by remember { mutableStateOf(s.spokenAlerts) }
    var quiet by remember { mutableStateOf(s.quietHours) }
    var qStart by remember { mutableStateOf(s.quietStart.toString()) }
    var qEnd by remember { mutableStateOf(s.quietEnd.toString()) }
    var callName by remember { mutableStateOf(s.callName) }
    var memories by remember { mutableStateOf(com.phoneagent.memory.MemoryStore.all(ctx)) }
    var logNotifs by remember { mutableStateOf(s.logNotifications) }
    var country by remember { mutableStateOf(s.countryCode) }
    var natural by remember { mutableStateOf(s.naturalVoice) }
    var accurate by remember { mutableStateOf(s.accurateListening) }
    var voiceName by remember { mutableStateOf(s.voiceName) }
    var gOn by remember { mutableStateOf(s.googleConnected) }
    var gEmail by remember { mutableStateOf(s.googleEmail) }

    fun markGoogle(token: String) {
        scope.launch {
            val mail = GoogleApi.email(token)
            s.googleConnected = true
            s.googleEmail = mail
            gOn = true
            gEmail = mail
            toast("Google connected")
        }
    }

    val googleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val token = runCatching {
            Identity.getAuthorizationClient(ctx).getAuthorizationResultFromIntent(res.data).accessToken
        }.getOrNull()
        if (token != null) markGoogle(token) else toast("Google sign-in was cancelled")
    }

    fun connectGoogle() {
        scope.launch {
            when (val r = GoogleAccess.authorize(ctx)) {
                is GoogleAccess.AuthResult.Token -> markGoogle(r.token)
                is GoogleAccess.AuthResult.NeedsUi ->
                    googleLauncher.launch(IntentSenderRequest.Builder(r.pendingIntent.intentSender).build())
                is GoogleAccess.AuthResult.Failed -> toast("Google: ${r.message}")
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            GroupLabel("VOICE")
            SectionCard("Voice & wake word") {
                SwitchRow(
                    title = "Always-listening voice",
                    subtitle = "Foreground service with a notification. Works with the screen off.",
                    checked = voiceOn
                ) { on ->
                    voiceOn = on
                    s.voiceEnabled = on
                    if (on) {
                        VoiceService.start(ctx)
                    } else {
                        ctx.stopService(Intent(ctx, VoiceService::class.java))
                    }
                }
                SwitchRow(
                    title = "Start after reboot",
                    subtitle = "Restarts the listener after boot or an app update.",
                    checked = bootOn
                ) {
                    bootOn = it
                    s.bootAutostart = it
                }
                OutlinedTextField(
                    value = picoKey,
                    onValueChange = { picoKey = it },
                    label = { Text("Picovoice AccessKey (free at console.picovoice.ai)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = wakeLabel,
                    onValueChange = { wakeLabel = it },
                    label = { Text("Your wake word: type any English words, e.g. Hey Titan") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = preset,
                    onValueChange = { preset = it },
                    label = { Text("Built-in wake word: JARVIS, COMPUTER, ALEXA, BUMBLEBEE, PORCUPINE...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = customKw,
                    onValueChange = { customKw = it },
                    label = { Text("Custom keyword file (.ppn) for Hey Phone") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "To use \"Hey Phone\": train it at console.picovoice.ai (Android platform), then copy the .ppn to\n" +
                        VoiceService.wakeDir(ctx).absolutePath +
                        "\n(adb push works). Without the file, the built-in word above is used.",
                    style = MaterialTheme.typography.bodySmall
                )
                SwitchRow(
                    title = "Vosk offline fallback",
                    subtitle = "Used when Porcupine has no key or fails. Matches the wake phrase.",
                    checked = voskOn
                ) {
                    voskOn = it
                    s.useVosk = it
                }
                Text("Offline Vosk model: $voskStatus", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(
                    enabled = !downloading,
                    onClick = {
                        downloading = true
                        voskStatus = "Downloading about 40 MB..."
                        scope.launch {
                            val result = runCatching { ModelDownloader.download(ctx) }
                            downloading = false
                            voskStatus = result.fold(
                                onSuccess = { "Installed" },
                                onFailure = { "Failed: ${it.message}" }
                            )
                        }
                    }
                ) { Text(if (downloading) "Downloading..." else "Download offline Vosk model") }
            }

            GroupLabel("BRAIN")
            SectionCard("AI brain (OpenAI-compatible)") {
                Text(
                    "Any Chat Completions endpoint with function calling works: OpenAI, OpenRouter, Groq, Together, or a local server such as LM Studio.",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("Base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text("Model (must support tool calling)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = {
                        saveText()
                        toast("Saved")
                    }) { Text("Save") }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        enabled = !testing,
                        onClick = {
                            saveText()
                            testing = true
                            testResult = "Testing..."
                            scope.launch {
                                testResult = runCatching { OpenAiClient(s).testConnection() }.fold(
                                    onSuccess = { "Connected: $it" },
                                    onFailure = { "Failed: ${it.message}" }
                                )
                                testing = false
                            }
                        }
                    ) { Text("Test connection") }
                }
                if (testResult.isNotEmpty()) {
                    Text(testResult, style = MaterialTheme.typography.bodySmall)
                }
            }

            SectionCard("Memory and notification log") {
                Text(
                    if (memories.isEmpty()) "Nothing remembered yet. Tell the agent things like \"my mum is Grace\" or \"I prefer short answers\"."
                    else "Remembered (${memories.size}):\n" + memories.takeLast(12).joinToString("\n") { "- ${it.text}" },
                    style = MaterialTheme.typography.bodySmall
                )
                if (memories.isNotEmpty()) {
                    Button(onClick = {
                        com.phoneagent.memory.MemoryStore.clear(ctx)
                        memories = emptyList()
                        toast("Memory cleared")
                    }) { Text("Clear memory") }
                }
                SwitchRow(
                    title = "Keep a notification log",
                    subtitle = "Lets you ask \"what did I miss?\". Stays on this phone.",
                    checked = logNotifs
                ) {
                    logNotifs = it
                    s.logNotifications = it
                }
                Button(onClick = {
                    com.phoneagent.messaging.NotifLog.clear(ctx)
                    toast("Notification log cleared")
                }) { Text("Clear notification log") }
            }

            GroupLabel("AUTOMATION")
            SectionCard("Reminders & special days") {
                SwitchRow(
                    title = "Daily heads-up (8:00 AM)",
                    subtitle = "A notification like \"Tomorrow is Christmas\" plus your coming calendar events.",
                    checked = dailyOn
                ) {
                    dailyOn = it
                    s.dailyHeadsUp = it
                }
                OutlinedTextField(
                    value = country,
                    onValueChange = {
                        country = it.uppercase().take(2)
                        s.countryCode = country
                    },
                    label = { Text("Country code for public holidays (blank = auto)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "Ask the agent to set reminders, e.g. \"remind me on 24 Dec at 9am to buy gifts\".",
                    style = MaterialTheme.typography.bodySmall
                )
            }

            SectionCard("Alerts (Titan speaks up)") {
                OutlinedTextField(
                    value = callName,
                    onValueChange = { callName = it; s.callName = it },
                    label = { Text("What should Titan call you?") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                SwitchRow("New email", "Checks Gmail about every 15 minutes. Needs Google connected.", alertMail) { alertMail = it; s.alertEmail = it }
                SwitchRow("Missed calls", "Needs Notification access on.", alertCall) { alertCall = it; s.alertCalls = it }
                SwitchRow("Battery low and full", "Warns around 15% and when it is fully charged.", alertBat) { alertBat = it; s.alertBattery = it }
                SwitchRow("Speak alerts out loud", "Only when the phone is not on silent or in a call.", spoken) { spoken = it; s.spokenAlerts = it }
                SwitchRow("Quiet hours", "No speaking and no alert sounds in this window.", quiet) { quiet = it; s.quietHours = it }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = qStart,
                        onValueChange = { qStart = it.filter(Char::isDigit).take(2); qStart.toIntOrNull()?.let { v -> s.quietStart = v } },
                        label = { Text("From hour (0-23)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = qEnd,
                        onValueChange = { qEnd = it.filter(Char::isDigit).take(2); qEnd.toIntOrNull()?.let { v -> s.quietEnd = v } },
                        label = { Text("To hour (0-23)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Text(
                    "Ask Titan: \"email Sam at 6pm tomorrow\", \"text Mum at 8am\", \"note this down\". You approve once and it sends on time.",
                    style = MaterialTheme.typography.bodySmall
                )
            }

            SectionCard("Automation & safety") {
                SwitchRow(
                    title = "Auto-send",
                    subtitle = "Skip confirmations for sends, replies and risky taps. Payments always ask.",
                    checked = autoSend
                ) {
                    autoSend = it
                    s.autoSend = it
                }
                SwitchRow(
                    title = "Send screenshots to the model",
                    subtitle = "Needed for vision-capable models. Uses more tokens.",
                    checked = vision
                ) {
                    vision = it
                    s.sendScreenshots = it
                }
                SwitchRow(
                    title = "Speak replies",
                    subtitle = "Read answers to voice commands aloud.",
                    checked = speak
                ) {
                    speak = it
                    s.speakReplies = it
                }
                SwitchRow(
                    title = "Accurate listening (Gemini)",
                    subtitle = "Gemini transcribes what you say, using your contact and app names as hints. Needs internet and the Gemini endpoint; otherwise the phone's recognizer is used.",
                    checked = accurate
                ) {
                    accurate = it
                    s.accurateListening = it
                }
                SwitchRow(
                    title = "Natural voice (Gemini)",
                    subtitle = "Human-sounding speech. Works when your AI brain is the Gemini endpoint; otherwise the phone's voice is used.",
                    checked = natural
                ) {
                    natural = it
                    s.naturalVoice = it
                }
                OutlinedTextField(
                    value = voiceName,
                    onValueChange = {
                        voiceName = it
                        s.voiceName = it
                    },
                    label = { Text("Voice name (Kore, Puck, Charon, Aoede, Zephyr...)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            GroupLabel("ACCOUNTS")
            SectionCard("Google account (Gmail and Calendar)") {
                Text(
                    if (gOn) "Connected${if (gEmail.isNotBlank()) ": $gEmail" else ""}" else "Not connected",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    "Lets the agent read your calendar and mail, add events, and send email (always asks you first unless auto-send is on).",
                    style = MaterialTheme.typography.bodySmall
                )
                Button(onClick = { connectGoogle() }) { Text(if (gOn) "Reconnect Google" else "Sign in with Google") }
                if (gOn) {
                    Button(onClick = {
                        s.googleConnected = false
                        s.googleEmail = ""
                        gOn = false
                        gEmail = ""
                        toast("Disconnected. To fully revoke, remove PhoneAgent at myaccount.google.com/permissions")
                    }) { Text("Disconnect") }
                }
            }

            GroupLabel("SECURITY")
            SectionCard("Unlock (security warning)") {
                Text(
                    "Warning: PIN unlock lets PhoneAgent unlock this phone when asked. Anyone who can speak the wake word near it could use that. Keep it off unless you need it, and set a passphrase. The PIN is encrypted with the Android Keystore. Off by default.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
                SwitchRow(
                    title = "Enable PIN unlock",
                    subtitle = "Swipes up, types the PIN, and presses OK.",
                    checked = pinOn
                ) {
                    pinOn = it
                    s.pinEnabled = it
                }
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { pinInput = it.filter { c -> c.isDigit() }.take(12) },
                    label = { Text(if (pinStored) "New PIN (4-12 digits)" else "PIN (4-12 digits)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = {
                        if (pinInput.length < 4) {
                            toast("PIN must be 4-12 digits")
                        } else {
                            runCatching { vault.save(pinInput) }
                                .onSuccess {
                                    pinInput = ""
                                    pinStored = true
                                    toast("PIN saved")
                                }
                                .onFailure { toast("Keystore error: ${it.message}") }
                        }
                    }) { Text("Save PIN") }
                    if (pinStored) {
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = {
                            vault.clear()
                            pinStored = false
                            toast("PIN removed")
                        }) { Text("Forget PIN") }
                    }
                }
                OutlinedTextField(
                    value = passInput,
                    onValueChange = { passInput = it },
                    label = { Text("Optional passphrase (agent must hear it first)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        enabled = passInput.length >= 4,
                        onClick = {
                            s.setPassphrase(passInput)
                            passInput = ""
                            hasPass = true
                            toast("Passphrase set")
                        }
                    ) { Text("Set passphrase") }
                    if (hasPass) {
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = {
                            s.clearPassphrase()
                            hasPass = false
                            toast("Passphrase removed")
                        }) { Text("Remove") }
                    }
                }
                Text(
                    if (hasPass) "A passphrase is set (stored as a salted PBKDF2 hash)." else "No passphrase set.",
                    style = MaterialTheme.typography.bodySmall
                )
            }

            SectionCard("Denylist (never automated)") {
                OutlinedTextField(
                    value = denylist,
                    onValueChange = { denylist = it },
                    label = { Text("Comma-separated package fragments") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "Default: banking, payment and wallet apps (bank, paypal, venmo, wallet, paytm, phonepe, gpay...). Matches are case-insensitive substrings of the package name. Save to apply.",
                    style = MaterialTheme.typography.bodySmall
                )
            }

            GroupLabel("PHONE")
            SectionCard("Installed apps") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = {
                        scope.launch {
                            val n = app.apps.describeMissing()
                            toast("Described $n apps")
                        }
                    }) { Text("Describe apps with AI") }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = {
                        scope.launch {
                            val fresh = app.apps.sync()
                            toast("Synced. ${fresh.size} new app(s)")
                        }
                    }) { Text("Sync list") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = {
                        if (Settings.canDrawOverlays(ctx)) {
                            OverlayService.start(ctx)
                        } else {
                            ctx.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    android.net.Uri.parse("package:${ctx.packageName}")
                                )
                            )
                        }
                    }) { Text("Show bubble") }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { OverlayService.stop(ctx) }) { Text("Hide bubble") }
                }
            }

            SectionCard("Permission checklist") {
                perms.forEach { item ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                (if (item.granted) "✅ " else "⬜ ") + item.title,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(item.why, style = MaterialTheme.typography.bodySmall)
                        }
                        if (!item.granted) {
                            Spacer(Modifier.width(8.dp))
                            OutlinedButton(onClick = {
                                val runtime = item.runtime
                                if (runtime != null) {
                                    permLauncher.launch(runtime)
                                } else {
                                    item.intent?.let { intent ->
                                        runCatching { ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                    }
                                }
                            }) { Text(if (item.runtime != null) "Grant" else "Open") }
                        }
                    }
                }
                OutlinedButton(onClick = {
                    runCatching {
                        ctx.startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                android.net.Uri.parse("package:${ctx.packageName}")
                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }) { Text("Open app details") }
            }

            SectionCard("Keep it alive (battery & autostart)") {
                Text(OEM_GUIDE, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = {
                    runCatching {
                        ctx.startActivity(
                            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }) { Text("Open battery settings") }
            }

            Button(
                onClick = {
                    saveText()
                    toast("Settings saved")
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Save settings") }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun GroupLabel(label: String) {
    Text(
        label,
        color = MaterialTheme.colorScheme.primary,
        fontSize = 12.sp,
        letterSpacing = 3.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 4.dp, top = 10.dp)
    )
}

@Composable
private fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    var open by remember { mutableStateOf(title.startsWith("Voice") || title.startsWith("AI brain")) }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable { open = !open }
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(if (open) "\u2304" else "\u203A", color = MaterialTheme.colorScheme.primary, fontSize = 20.sp)
            }
            if (open) content()
        }
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title)
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
