package com.phoneagent.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Full-screen voice call with the assistant: a pulsing orb that shows listening / thinking / speaking. */
@Composable
fun CallScreen(vm: ChatViewModel) {
    val phase by vm.callPhase.collectAsState()
    val status by vm.status.collectAsState()
    val messages by vm.messages.collectAsState()

    val lastReply = messages.lastOrNull { it.role == "assistant" }?.text.orEmpty()
    val lastUser = messages.lastOrNull { it.role == "user" }?.text.orEmpty()

    val transition = rememberInfiniteTransition(label = "orb")
    val pulse by transition.animateFloat(
        initialValue = 1f,
        targetValue = if (phase == "speaking") 1.22f else 1.1f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (phase == "thinking") 650 else 1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )

    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF0A0716))) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("PhoneAgent", color = Color(0xFFC4B5FD), fontSize = 14.sp, letterSpacing = 3.sp)
            Spacer(Modifier.height(10.dp))
            Text(
                text = when (phase) {
                    "thinking" -> "Thinking..."
                    "speaking" -> "Speaking..."
                    else -> "Listening..."
                },
                color = Color(0xFFF5F0FF),
                fontSize = 26.sp
            )
            if (phase == "thinking" && status.isNotBlank() && status != "Idle") {
                Spacer(Modifier.height(6.dp))
                Text(status, color = Color(0xFF9A8BC7), fontSize = 13.sp, textAlign = TextAlign.Center)
            }

            MediaPanel()

            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier.size(250.dp).graphicsLayer { scaleX = pulse; scaleY = pulse }
                        .alpha(0.55f).background(Color(0xFF2B1659), CircleShape)
                )
                Box(
                    modifier = Modifier.size(180.dp).graphicsLayer { scaleX = 1f + (pulse - 1f) * 0.7f; scaleY = 1f + (pulse - 1f) * 0.7f }
                        .background(Color(0xFF5B2BC4), CircleShape)
                )
                Box(
                    modifier = Modifier.size(108.dp).background(Color(0xFFA855F7), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (phase == "speaking") Icons.Default.GraphicEq else Icons.Default.Mic,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(44.dp)
                    )
                }
            }

            if (lastUser.isNotBlank()) {
                Text(
                    text = "You: $lastUser",
                    color = Color(0xFF9A8BC7),
                    fontSize = 13.sp,
                    maxLines = 2,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
            }
            if (lastReply.isNotBlank()) {
                Text(
                    text = lastReply,
                    color = Color(0xFFEDE9FE),
                    fontSize = 15.sp,
                    maxLines = 5,
                    textAlign = TextAlign.Center
                )
            }
            Spacer(Modifier.height(28.dp))
            Box(
                modifier = Modifier.size(68.dp).background(Color(0xFFE5484D), CircleShape).clickable { vm.endCall() },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.CallEnd, contentDescription = "End call", tint = Color.White, modifier = Modifier.size(30.dp))
            }
        }
    }
}
