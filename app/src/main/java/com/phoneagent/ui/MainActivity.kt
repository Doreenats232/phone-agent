package com.phoneagent.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import com.phoneagent.ui.theme.PhoneAgentTheme

class MainActivity : ComponentActivity() {

    private val vm: ChatViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyWakeFlags(intent)
        if ((application as com.phoneagent.PhoneAgentApp).settings.bubbleEnabled &&
            android.provider.Settings.canDrawOverlays(this)
        ) {
            com.phoneagent.service.OverlayService.start(this)
        }
        setContent {
            PhoneAgentTheme {
                AppRoot(vm)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        applyWakeFlags(intent)
    }

    /** When opened by the wake word, show over the lock screen and turn the display on. */
    private fun applyWakeFlags(i: Intent?) {
        if (i?.getBooleanExtra(EXTRA_VOICE_WAKE, false) == true && Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
    }

    companion object {
        const val EXTRA_VOICE_WAKE = "com.phoneagent.VOICE_WAKE"
    }
}

enum class Screen { CHAT, SETTINGS, HISTORY }

@Composable
fun AppRoot(vm: ChatViewModel) {
    var screen by rememberSaveable { mutableStateOf(Screen.CHAT) }
    val permissions = remember {
        buildList {
            add(Manifest.permission.RECORD_AUDIO)
            add(Manifest.permission.READ_SMS)
            add(Manifest.permission.SEND_SMS)
            add(Manifest.permission.READ_CONTACTS)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    LaunchedEffect(Unit) { launcher.launch(permissions.toTypedArray()) }

    val inCall by vm.inCall.collectAsState()
    BackHandler(enabled = inCall) { vm.endCall() }
    BackHandler(enabled = screen != Screen.CHAT && !inCall) { screen = Screen.CHAT }

    if (inCall) {
        CallScreen(vm)
    } else when (screen) {
        Screen.CHAT -> ChatScreen(
            vm = vm,
            onSettings = { screen = Screen.SETTINGS },
            onHistory = { screen = Screen.HISTORY }
        )
        Screen.SETTINGS -> SettingsScreen(onBack = { screen = Screen.CHAT })
        Screen.HISTORY -> HistoryScreen(onBack = { screen = Screen.CHAT })
    }

    // Confirmation prompts appear on every screen, not only the chat.
    val pending by vm.confirm.collectAsState()
    pending?.let { p ->
        AlertDialog(
            onDismissRequest = { vm.decide(false) },
            title = { Text(p.title) },
            text = { Text(p.detail) },
            confirmButton = { TextButton(onClick = { vm.decide(true) }) { Text("Allow") } },
            dismissButton = { TextButton(onClick = { vm.decide(false) }) { Text("Deny") } }
        )
    }
}
