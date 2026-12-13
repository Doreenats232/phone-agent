package com.phoneagent.google

import android.app.PendingIntent
import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** "Sign in with Google" (OAuth) for Gmail and Calendar, using Google Play services' Authorization API. */
object GoogleAccess {

    val SCOPES = listOf(
        "https://www.googleapis.com/auth/gmail.readonly",
        "https://www.googleapis.com/auth/gmail.send",
        "https://www.googleapis.com/auth/calendar",
        "https://www.googleapis.com/auth/drive.readonly",
        "https://www.googleapis.com/auth/drive.file",
        "https://www.googleapis.com/auth/youtube.readonly",
        "https://www.googleapis.com/auth/tasks",
        "https://www.googleapis.com/auth/spreadsheets"
    )

    sealed class AuthResult {
        class Token(val token: String) : AuthResult()
        class NeedsUi(val pendingIntent: PendingIntent) : AuthResult()
        class Failed(val message: String) : AuthResult()
    }

    /** Returns an access token silently when the user already approved, otherwise a consent screen to show. */
    suspend fun authorize(context: Context): AuthResult = suspendCancellableCoroutine { cont ->
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(SCOPES.map { Scope(it) })
            .build()
        Identity.getAuthorizationClient(context)
            .authorize(request)
            .addOnSuccessListener { result ->
                val pi = result.pendingIntent
                val outcome = if (result.hasResolution() && pi != null) {
                    AuthResult.NeedsUi(pi)
                } else {
                    val t = result.accessToken
                    if (t.isNullOrBlank()) AuthResult.Failed("No access token returned") else AuthResult.Token(t)
                }
                if (cont.isActive) cont.resume(outcome)
            }
            .addOnFailureListener { e ->
                if (cont.isActive) cont.resume(AuthResult.Failed(e.message ?: "Google sign-in failed"))
            }
    }
}
