package com.nexassist.app

import android.Manifest
import android.app.Activity
import android.content.Context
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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.ScreenShare
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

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

private enum class Screen { Home, GetHelp, GiveHelp, Operator, ControlGuide }

@Composable
private fun Root() {
    val host by HostService.state.collectAsStateWithLifecycle()
    var screen by rememberSaveable { mutableStateOf(if (host.phase != HostPhase.Idle) Screen.GetHelp else Screen.Home) }
    var controlFrom by rememberSaveable { mutableStateOf(Screen.GetHelp) }
    LaunchedEffect(host.phase == HostPhase.Requested) { if (host.phase == HostPhase.Requested) screen = Screen.GetHelp }
    val back = {
        screen = when (screen) {
            Screen.Operator -> Screen.GiveHelp
            Screen.ControlGuide -> controlFrom
            else -> Screen.Home
        }
    }
    BackHandler(screen != Screen.Home) { back() }
    AnimatedContent(screen, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "screen") { s ->
        when (s) {
            Screen.Home -> Home(host, { screen = Screen.GetHelp }, { screen = if (Prefs.operatorKey.isEmpty()) Screen.Operator else Screen.GiveHelp })
            Screen.GetHelp -> GetHelp(host, back) { controlFrom = Screen.GetHelp; screen = Screen.ControlGuide }
            Screen.GiveHelp -> GiveHelp(back) { screen = Screen.Operator }
            Screen.Operator -> Operator({ screen = if (Prefs.operatorKey.isEmpty()) Screen.Home else Screen.GiveHelp }) { screen = Screen.GiveHelp }
            Screen.ControlGuide -> ControlGuide(back)
        }
    }
}

// Shared pieces

@Composable
private fun Page(title: String?, onBack: (() -> Unit)?, action: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (onBack != null) Row(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Text(title.orEmpty(), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).padding(start = 4.dp))
            action()
        }
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            content = content,
        )
    }
}

@Composable
private fun Panel(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.surface, content: @Composable ColumnScope.() -> Unit) =
    Surface(
        modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = color,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) { Column(Modifier.padding(20.dp), content = content) }

@Composable
private fun Primary(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, modifier.fillMaxWidth().heightIn(min = 54.dp), enabled, shape = MaterialTheme.shapes.medium) { Text(text) }

@Composable
private fun Quiet(text: String, modifier: Modifier = Modifier, danger: Boolean = false, onClick: () -> Unit) =
    OutlinedButton(
        onClick, modifier.fillMaxWidth().heightIn(min = 54.dp), shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) { Text(text) }

@Composable
private fun Notice(text: String, icon: ImageVector = Icons.Rounded.Info) = Surface(
    color = MaterialTheme.colorScheme.tertiaryContainer, contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth(),
) {
    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, Modifier.size(20.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Logo(size: Int) = Box(
    Modifier.size(size.dp).clip(RoundedCornerShape((size * 0.28f).dp)).background(Brush.linearGradient(listOf(Color(0xFF3566FF), Color(0xFF1736A8)))),
    contentAlignment = Alignment.Center,
) { Image(painterResource(R.drawable.ic_mark), null, Modifier.size((size * 0.68f).dp)) }

@Composable
private fun Gap(h: Int) = Spacer(Modifier.height(h.dp))

// Home

@Composable
private fun Home(host: HostState, getHelp: () -> Unit, giveHelp: () -> Unit) = Page(null, null) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
        Logo(40)
        Text("NexAssist", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 12.dp))
    }
    Gap(20)
    UpdateCard()
    Gap(16)
    Text("Fix it together,\nfrom anywhere", style = MaterialTheme.typography.headlineMedium)
    Gap(8)
    Text("See and control another Android phone over the internet, with its owner's permission.", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
    Gap(28)
    Choice(
        if (host.phase == HostPhase.Idle) "Get help" else "Return to your session",
        "Share a code so someone you trust can fix this phone", Icons.Rounded.PhoneAndroid, colors.primary, colors.onPrimary, getHelp,
    )
    Gap(14)
    Choice("Give help", "Enter a code to see and control their phone", Icons.Rounded.TouchApp, colors.surface, colors.onSurface, giveHelp)
    Gap(28)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(Icons.Rounded.Lock, null, Modifier.size(20.dp), tint = colors.secondary)
        Text("Nothing is shared until the phone's owner taps Allow. They can stop at any time.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
    Gap(20)
    Text("Version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
}

@Composable
private fun Choice(title: String, body: String, icon: ImageVector, color: Color, on: Color, onClick: () -> Unit) = Surface(
    onClick, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = color, contentColor = on,
    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
) {
    Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(52.dp).clip(MaterialTheme.shapes.medium).background(on.copy(alpha = 0.1f)), contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(26.dp)) }
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = on.copy(alpha = 0.82f))
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null)
    }
}

@Composable
private fun UpdateCard() {
    val s by Updater.state.collectAsStateWithLifecycle()
    val c = LocalContext.current
    val r = when (val u = s) {
        UpdateState.None -> return
        is UpdateState.Available -> u.r
        is UpdateState.Downloading -> u.r
        is UpdateState.NeedsPermission -> u.r
        is UpdateState.Installing -> u.r
        is UpdateState.Failed -> u.r
    }
    Panel(color = MaterialTheme.colorScheme.primaryContainer) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.SystemUpdate, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            Text("Version ${r.name} is available", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.padding(start = 12.dp))
        }
        Gap(6)
        val text = when (val u = s) {
            is UpdateState.Downloading -> "Downloading, ${u.percent}%"
            is UpdateState.NeedsPermission -> "Allow NexAssist to install updates, then come back here. You only do this once."
            is UpdateState.Installing -> "Installing. If Android asks, tap Update."
            is UpdateState.Failed -> u.why
            else -> r.notes
        }
        if (text.isNotBlank()) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
        Gap(14)
        when (val u = s) {
            is UpdateState.Downloading -> LinearProgressIndicator({ u.percent / 100f }, Modifier.fillMaxWidth().height(6.dp))
            is UpdateState.Installing -> LinearProgressIndicator(Modifier.fillMaxWidth().height(6.dp))
            is UpdateState.NeedsPermission -> Primary("Allow updates") {
                c.open(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}")))
            }
            is UpdateState.Failed -> Primary("Try again") { Updater.download(c, r) }
            else -> Primary("Download and install") { Updater.download(c, r) }
        }
    }
}

private fun Context.open(i: Intent) { runCatching { startActivity(i) }.onFailure { startActivity(Intent(Settings.ACTION_SETTINGS)) } }

// Get help

@Composable
private fun GetHelp(s: HostState, back: () -> Unit, guide: () -> Unit) {
    val c = LocalContext.current
    val control by ControlService.enabled.collectAsStateWithLifecycle()
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { HostService.start(c) }
    val capture = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { HostService.accept(c, it.resultCode, it.data) }
    val start = {
        if (Build.VERSION.SDK_INT >= 33) notifications.launch(Manifest.permission.POST_NOTIFICATIONS) else HostService.start(c)
    }
    Page("Get help", back) {
        s.notice?.let { Notice(it); Gap(16) }
        when (s.phase) {
            HostPhase.Idle -> {
                Text("Get a code and read it to your helper. You'll be asked before they can see anything.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Gap(20)
                ControlCard(control, guide)
                Gap(20)
                Primary("Get my code", onClick = start)
                Gap(20)
                Notice("Only share a code with someone you contacted yourself. Never share it with a stranger who calls or messages you.", Icons.Rounded.Shield)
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
private fun Busy(text: String) = Column(Modifier.fillMaxWidth().padding(vertical = 72.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    CircularProgressIndicator()
    Gap(20)
    Text(text, style = MaterialTheme.typography.titleMedium)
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

// Give help

@Composable
private fun GiveHelp(back: () -> Unit, profile: () -> Unit) {
    val c = LocalContext.current
    val v by Viewer.state.collectAsStateWithLifecycle()
    var code by rememberSaveable { mutableStateOf("") }
    val connect = { if (code.length == 6) { Viewer.connect(c, code) } }
    LaunchedEffect(v.phase) {
        if (v.phase == ViewerPhase.Starting) { code = ""; c.startActivity(Intent(c, ViewerActivity::class.java)) }
    }
    Page("Give help", back, action = { IconButton(profile) { Icon(Icons.Rounded.ManageAccounts, "Operator profile") } }) {
        v.notice?.let { Notice(it); Gap(16) }
        when (v.phase) {
            ViewerPhase.Idle -> {
                Text("Ask the other person to open NexAssist, tap Get help and read you their code.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Gap(28)
                CodeField(code, { code = it; if (v.notice != null) Viewer.clearNotice() }, connect)
                Gap(28)
                Primary("Connect", enabled = code.length == 6, onClick = connect)
            }
            ViewerPhase.Connecting -> Busy("Connecting")
            ViewerPhase.Asking -> {
                Busy("Waiting for them to tap Allow")
                Quiet("Cancel") { Viewer.end(null) }
            }
            else -> {
                Busy("Session open")
                Primary("Return to session") { c.startActivity(Intent(c, ViewerActivity::class.java)) }
                Gap(12)
                Quiet("End session", danger = true) { Viewer.end(null) }
            }
        }
    }
}

@Composable
private fun CodeField(code: String, onChange: (String) -> Unit, done: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BasicTextField(
        code, { v -> onChange(v.filter { it in '0'..'9' }.take(6)) },
        Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = "Six digit code" },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { done() }),
        textStyle = TextStyle(color = Color.Transparent),
        decorationBox = {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                repeat(6) { i ->
                    val here = i == code.length
                    Box(
                        Modifier.weight(1f).height(64.dp).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surface)
                            .border(if (here) 2.dp else 1.dp, if (here) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium),
                        contentAlignment = Alignment.Center,
                    ) { Text(code.getOrNull(i)?.toString().orEmpty(), style = MaterialTheme.typography.headlineMedium) }
                    if (i == 2) Spacer(Modifier.width(6.dp))
                }
            }
        },
    )
}

@Composable
private fun Operator(back: () -> Unit, saved: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(Prefs.operatorName) }
    var key by rememberSaveable { mutableStateOf(Prefs.operatorKey) }
    var show by rememberSaveable { mutableStateOf(false) }
    Page("Operator profile", back) {
        Text("Giving help needs the operator key, so strangers can't use your server. You enter it once on this phone.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Gap(24)
        OutlinedTextField(
            name, { name = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Your name") }, singleLine = true, shape = MaterialTheme.shapes.medium,
            supportingText = { Text("The other person sees this name when you ask to connect.") }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        )
        Gap(12)
        OutlinedTextField(
            key, { v -> key = v.filter { it in '!'..'~' }.take(200) }, Modifier.fillMaxWidth(), label = { Text("Operator key") }, singleLine = true, shape = MaterialTheme.shapes.medium,
            supportingText = { Text("The password you chose when you set up the server. Don't share it with clients.") },
            visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            trailingIcon = { IconButton({ show = !show }) { Icon(if (show) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (show) "Hide key" else "Show key") } },
        )
        Gap(24)
        Primary("Save", enabled = name.isNotBlank() && key.length >= 12) {
            Prefs.operatorName = name.trim()
            Prefs.operatorKey = key
            saved()
        }
    }
}
