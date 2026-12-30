package com.nexassist.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** The app for the helper. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0)) // white icons on black
        setContent { NexTheme { Backdrop { Root() } } }
    }

    override fun onResume() {
        super.onResume()
        Updater.resume(this)
        Updater.check()
    }
}

@Composable
private fun Root() {
    var profile by rememberSaveable { mutableStateOf(Prefs.operatorKey.isEmpty()) }
    val ready = Prefs.operatorKey.isNotEmpty()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    BackHandler(ready && (profile || tab != 0)) { if (profile) profile = false else tab = 0 }
    AnimatedContent(profile, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "screen") { p ->
        if (p) Operator(if (ready) ({ profile = false }) else null) { profile = false }
        else Tabs(listOf(Tab(Icons.Rounded.Home, "Home"), Tab(Icons.Rounded.Settings, "Settings")), tab, { tab = it }) { t ->
            if (t == 0) GiveHelp() else SettingsPage { profile = true }
        }
    }
}

@Composable
private fun SettingsPage(profile: () -> Unit) {
    val v by Viewer.state.collectAsStateWithLifecycle()
    Page(null, null) {
        Gap(8)
        Text("Settings", style = MaterialTheme.typography.headlineMedium)
        if (v.phase == ViewerPhase.Idle) UpdateCard()
        Gap(28)
        Section(
            "Giving help",
            { Setting(Icons.Rounded.ManageAccounts, "Operator profile", Prefs.operatorName, "Your name and the operator key.", profile) },
            { MicSetting { Viewer.micAllowed() } },
        )
        Gap(28)
        AppSettings()
        Gap(12)
    }
}

@Composable
private fun GiveHelp() {
    val c = LocalContext.current
    val v by Viewer.state.collectAsStateWithLifecycle()
    var code by rememberSaveable { mutableStateOf("") }
    val connect = { if (code.length == 6) { Viewer.connect(c, code) } }
    LaunchedEffect(v.phase) {
        if (v.phase == ViewerPhase.Starting) { code = ""; c.startActivity(Intent(c, ViewerActivity::class.java)) }
    }
    Page(null, null) {
        Header()
        if (v.phase == ViewerPhase.Idle) UpdateCard() // an update would end a running session
        Gap(24)
        v.notice?.let { Notice(it); Gap(16) }
        when (v.phase) {
            ViewerPhase.Idle -> {
                Text("Enter their code", style = MaterialTheme.typography.headlineMedium)
                Gap(8)
                Text("Ask them to open NexAssist, tap Get my code and read you the six digits.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                        Modifier.weight(1f).height(64.dp).card(MaterialTheme.shapes.medium)
                            .then(if (here) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.medium) else Modifier),
                        contentAlignment = Alignment.Center,
                    ) { Text(code.getOrNull(i)?.toString().orEmpty(), style = MaterialTheme.typography.headlineMedium) }
                    if (i == 2) Spacer(Modifier.width(6.dp))
                }
            }
        },
    )
}

@Composable
private fun Operator(back: (() -> Unit)?, saved: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(Prefs.operatorName) }
    var key by rememberSaveable { mutableStateOf(Prefs.operatorKey) }
    var show by rememberSaveable { mutableStateOf(false) }
    Page("Operator profile", back) {
        if (back == null) { Header(); UpdateCard(); Gap(24) }
        Text("Giving help needs the operator key, so strangers can't use your server. You enter it once on this phone.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Gap(24)
        Panel {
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
        }
        Gap(24)
        Primary("Save", enabled = name.isNotBlank() && key.length >= 12) {
            Prefs.operatorName = name.trim()
            Prefs.operatorKey = key
            saved()
        }
    }
}
