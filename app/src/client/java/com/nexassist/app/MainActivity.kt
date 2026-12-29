package com.nexassist.app

import android.Manifest
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ScreenShare
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** The app for the person who needs help. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { NexTheme { Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) { Root() } } }
    }

    override fun onResume() {
        super.onResume()
        Updater.resume(this)
        Updater.check()
    }
}

@Composable
private fun Root() {
    val host by HostService.state.collectAsStateWithLifecycle()
    var guide by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(host.phase == HostPhase.Requested) { if (host.phase == HostPhase.Requested) guide = false }
    BackHandler(guide) { guide = false }
    AnimatedContent(guide, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "screen") { g ->
        if (g) ControlGuide { guide = false } else GetHelp(host) { guide = true }
    }
}

@Composable
private fun GetHelp(s: HostState, guide: () -> Unit) {
    val c = LocalContext.current
    val control by ControlService.enabled.collectAsStateWithLifecycle()
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { HostService.start(c) }
    val capture = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { HostService.accept(c, it.resultCode, it.data) }
    val start = {
        if (Build.VERSION.SDK_INT >= 33) notifications.launch(Manifest.permission.POST_NOTIFICATIONS) else HostService.start(c)
    }
    Page(null, null) {
        Header()
        if (s.phase == HostPhase.Idle) UpdateCard() // an update would end a running session
        Gap(24)
        s.notice?.let { Notice(it); Gap(16) }
        when (s.phase) {
            HostPhase.Idle -> {
                Text("Get help from\nsomeone you trust", style = MaterialTheme.typography.headlineMedium)
                Gap(8)
                Text("Get a code and read it to your helper. You'll be asked before they can see anything.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Gap(20)
                ControlCard(control, guide)
                Gap(20)
                Primary("Get my code", onClick = start)
                Gap(20)
                Notice("Only share a code with someone you contacted yourself. Never share it with a stranger who calls or messages you.", Icons.Rounded.Shield)
                Gap(20)
                Version()
            }
            HostPhase.Connecting -> Busy("Getting your code")
            HostPhase.Waiting, HostPhase.Requested, HostPhase.Starting -> {
                Panel {
                    Text("Your code", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                    Gap(8)
                    Text(
                        s.code.take(3) + " " + s.code.drop(3), style = MaterialTheme.typography.displaySmall, textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = s.code.toList().joinToString(" ") },
                    )
                    Gap(12)
                    Row(Modifier.fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            when {
                                s.phase == HostPhase.Starting -> "Starting the session"
                                s.linkUp -> "Waiting for your helper"
                                else -> "Reconnecting"
                            }, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 10.dp),
                        )
                    }
                }
                Gap(16)
                Text("Read this code to your helper. It works once and expires after 30 minutes.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Gap(20)
                ControlCard(control, guide)
                Gap(20)
                Quiet("Cancel") { HostService.stop(c) }
            }
            HostPhase.Live -> {
                Panel(color = MaterialTheme.colorScheme.secondaryContainer) {
                    Icon(Icons.AutoMirrored.Rounded.ScreenShare, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                    Gap(12)
                    Text(if (s.linkUp) "${s.helper} is helping you" else "Connecting to ${s.helper}", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSecondaryContainer)
                    Gap(4)
                    Text(
                        if (control) "They can see your screen and control this phone. You can leave this app and carry on." else "They can see your screen, but can't control it yet.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
                Gap(16)
                if (!control) { ControlCard(false, guide); Gap(16) }
                Button(
                    { HostService.stop(c) }, Modifier.fillMaxWidth().heightIn(min = 54.dp), shape = MaterialTheme.shapes.medium,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                ) { Text("Stop session") }
            }
        }
    }
    if (s.phase == HostPhase.Requested) AlertDialog(
        onDismissRequest = {},
        icon = { Logo(44) },
        title = { Text("Let ${s.helper} help you?", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center) },
        text = {
            Text(
                (if (control) "They will see everything on your screen and can tap, swipe and type on this phone." else "They will see everything on your screen.") +
                    " Hide anything private first. You can stop at any time.\n\nOn the next screen, choose to share your entire screen.",
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            Button({
                val m = c.getSystemService(MediaProjectionManager::class.java)
                capture.launch(
                    if (Build.VERSION.SDK_INT >= 34) m.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                    else m.createScreenCaptureIntent()
                )
            }, shape = MaterialTheme.shapes.medium) { Text("Allow") }
        },
        dismissButton = { TextButton({ HostService.reject(c) }) { Text("Decline") } },
    )
}

@Composable
private fun ControlCard(on: Boolean, guide: () -> Unit) = Panel {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val c = MaterialTheme.colorScheme
        Icon(if (on) Icons.Rounded.CheckCircle else Icons.Rounded.TouchApp, null, tint = if (on) c.secondary else c.primary)
        Column(Modifier.padding(start = 14.dp).weight(1f)) {
            Text(if (on) "Remote control is on" else "Remote control is off", style = MaterialTheme.typography.titleMedium)
            Text(
                if (on) "Your helper can tap and type for you, but only during a session you allow." else "Your helper can only watch until you turn it on. You do this once.",
                style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant,
            )
        }
    }
    if (!on) { Gap(16); Quiet("Turn on remote control", onClick = guide) }
}

@Composable
private fun ControlGuide(back: () -> Unit) {
    val c = LocalContext.current
    val on by ControlService.enabled.collectAsStateWithLifecycle()
    LaunchedEffect(on) { if (on) { c.startActivity(Intent(c, MainActivity::class.java)); back() } }
    Page("Turn on remote control", back) {
        Text(
            "NexAssist uses Android's Accessibility service to carry out your helper's taps, swipes and typing. It only works during a session you allow, and it doesn't collect what's on your screen.",
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Gap(20)
        Panel {
            Step(1, "Tap Open Accessibility settings below.")
            Step(2, "Tap Installed apps or Downloaded apps, then NexAssist remote control.")
            Step(3, "Turn the switch on and tap Allow. You'll come straight back here.", last = true)
        }
        Gap(16)
        Primary("Open Accessibility settings") { c.open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        if (Build.VERSION.SDK_INT >= 33) {
            Gap(28)
            Text("If Android says \"Restricted setting\"", style = MaterialTheme.typography.titleMedium)
            Gap(4)
            Text("This is normal for apps installed outside the Play Store.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Gap(12)
            Panel {
                Step(1, "Close the message and tap Open app info below.")
                Step(2, "Tap the three dots in the top corner, then Allow restricted settings.")
                Step(3, "Come back and open Accessibility settings again.", last = true)
            }
            Gap(16)
            Quiet("Open app info") { c.open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}"))) }
        }
    }
}

@Composable
private fun Step(n: Int, text: String, last: Boolean = false) = Row(Modifier.padding(bottom = if (last) 0.dp else 16.dp)) {
    Box(Modifier.size(28.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
        Text("$n", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
    }
    Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 14.dp, top = 2.dp))
}
