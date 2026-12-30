package com.nexassist.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

// Pieces both apps use

@Composable
internal fun Page(title: String?, onBack: (() -> Unit)?, action: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (onBack != null) Row(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", 44.dp, onClick = onBack)
            Text(title.orEmpty(), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).padding(start = 14.dp))
            action()
        }
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            content = content,
        )
    }
}

@Composable
internal fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().card().padding(20.dp), content = content)

@Composable
internal fun Notice(text: String, icon: ImageVector = Icons.Rounded.Info) = Row(
    Modifier.fillMaxWidth().card(RoundedCornerShape(20.dp)).padding(16.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Icon(icon, null, Modifier.size(20.dp), tint = Lime)
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
}

@Composable
internal fun Logo(size: Int) = RoundedCornerShape((size * 0.3f).dp).let { shape ->
    Box(Modifier.size(size.dp).clip(shape).background(colorResource(R.color.logo_bg)).border(1.dp, Line, shape), contentAlignment = Alignment.Center) {
        Image(painterResource(R.drawable.ic_mark), null, Modifier.size(size.dp))
    }
}

@Composable
internal fun Gap(h: Int) = Spacer(Modifier.height(h.dp))

@Composable
internal fun Header(action: @Composable () -> Unit = {}) = Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
    Logo(40)
    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 12.dp).weight(1f))
    action()
}

@Composable
internal fun Busy(text: String) = Column(Modifier.fillMaxWidth().padding(vertical = 72.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    CircularProgressIndicator()
    Gap(20)
    Text(text, style = MaterialTheme.typography.titleMedium)
}

@Composable
internal fun UpdateCard() {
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
    Gap(16)
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.SystemUpdate, null, tint = Lime)
            Text("Version ${r.name} is available", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 12.dp))
        }
        Gap(6)
        val text = when (val u = s) {
            is UpdateState.Downloading -> "Downloading, ${u.percent}%"
            is UpdateState.NeedsPermission -> "Allow ${stringResource(R.string.app_name)} to install updates, then come back here. You only do this once."
            is UpdateState.Installing -> "Installing. If Android asks, tap Update."
            is UpdateState.Failed -> u.why
            else -> r.notes
        }
        if (text.isNotBlank()) Text(text, style = MaterialTheme.typography.bodyMedium, color = Dim)
        Gap(14)
        when (val u = s) {
            is UpdateState.Downloading -> LinearProgressIndicator({ u.percent / 100f }, Modifier.fillMaxWidth().height(6.dp), trackColor = Raised, drawStopIndicator = {})
            is UpdateState.Installing -> LinearProgressIndicator(Modifier.fillMaxWidth().height(6.dp))
            is UpdateState.NeedsPermission -> Primary("Allow updates") {
                c.open(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}")))
            }
            is UpdateState.Failed -> Primary("Try again") { Updater.download(c, r) }
            else -> Primary("Download and install") { Updater.download(c, r) }
        }
    }
}

/** The pages of an app above the floating bar. The bar steps aside while the keyboard is open. */
@Composable
internal fun Tabs(tabs: List<Tab>, now: Int, go: (Int) -> Unit, page: @Composable (Int) -> Unit) = Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
    val bar = WindowInsets.ime.getBottom(LocalDensity.current) == 0
    Box(Modifier.weight(1f).then(if (bar) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier)) {
        AnimatedContent(now, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "tab") { page(it) }
    }
    if (bar) Box(Modifier.navigationBarsPadding()) { FloatingBar(tabs, now, go) }
}

/** Whether the microphone is allowed, with a tap to change it. */
@Composable
internal fun MicSetting(allowed: () -> Unit) {
    val c = LocalContext.current
    var on by remember { mutableStateOf(c.micAllowed()) }
    LifecycleResumeEffect(Unit) { on = c.micAllowed(); onPauseOrDispose {} }
    val details = { c.open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}"))) }
    val ask = rememberMic { if (c.micAllowed()) { on = true; allowed() } else details() }
    Setting(Icons.Rounded.Mic, "Microphone", if (on) "Allowed" else "Not allowed", "Only used while you talk in a session.") { if (on) details() else ask() }
}

@Composable
internal fun AppSettings() {
    val s by Updater.state.collectAsStateWithLifecycle()
    val looked by Updater.looked.collectAsStateWithLifecycle()
    Section(
        "App",
        { Setting(Icons.Rounded.SystemUpdate, "Updates", if (s == UpdateState.None) looked else "Available") { Updater.check(asked = true) } },
        { Setting(Icons.Rounded.Info, "Version", BuildConfig.VERSION_NAME) },
    )
}

internal fun Context.open(i: Intent) { runCatching { startActivity(i) }.onFailure { startActivity(Intent(Settings.ACTION_SETTINGS)) } }
