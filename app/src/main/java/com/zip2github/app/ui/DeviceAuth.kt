package com.zip2github.app.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/** Nach einer Entsperrung bleibt der Tresor kurz offen, damit nicht jeder Tipp erneut fragt. */
private const val UNLOCK_GRACE_MS = 2 * 60 * 1000L

private var lastUnlockElapsedMs: Long? = null

/**
 * Liefert eine Funktion, die eine Aktion erst nach Biometrie oder Geräte-PIN ausführt.
 * Ohne eingerichtete Bildschirmsperre gibt es nichts abzufragen – dann läuft sie direkt.
 */
@Composable
fun rememberDeviceAuth(): (title: String, action: () -> Unit) -> Unit {
    val context = LocalContext.current
    val pending = remember { arrayOfNulls<() -> Unit>(1) }

    val credentialLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val action = pending[0]
        pending[0] = null
        if (result.resultCode == Activity.RESULT_OK && action != null) {
            lastUnlockElapsedMs = SystemClock.elapsedRealtime()
            action()
        }
    }

    return remember(context) {
        { title, action ->
            val keyguard = context.getSystemService(KeyguardManager::class.java)
            val unlockedRecently = lastUnlockElapsedMs
                ?.let { SystemClock.elapsedRealtime() - it < UNLOCK_GRACE_MS } == true
            if (!keyguard.isDeviceSecure || unlockedRecently) {
                action()
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                showBiometricPrompt(context, title) {
                    lastUnlockElapsedMs = SystemClock.elapsedRealtime()
                    action()
                }
            } else {
                @Suppress("DEPRECATION")
                val intent = keyguard.createConfirmDeviceCredentialIntent("Zip2GitHub", title)
                if (intent == null) {
                    action()
                } else {
                    pending[0] = action
                    credentialLauncher.launch(intent)
                }
            }
        }
    }
}

@RequiresApi(Build.VERSION_CODES.R)
private fun showBiometricPrompt(context: Context, title: String, onSuccess: () -> Unit) {
    BiometricPrompt.Builder(context)
        .setTitle(title)
        .setSubtitle("Bitte mit Biometrie oder Geräte-PIN bestätigen")
        .setAllowedAuthenticators(
            BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        )
        .build()
        .authenticate(
            CancellationSignal(),
            context.mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) = onSuccess()
            }
        )
}

/** Sperrt Screenshots und die App-Vorschau, solange dieser Inhalt sichtbar ist (Dialoge erben das). */
@Composable
fun SecureScreen() {
    val context = LocalContext.current
    DisposableEffect(context) {
        val window = context.findActivity()?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
