package com.nexassist.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

// Pieces both apps use

@Composable
internal fun Page(title: String?, onBack: (() -> Unit)?, action: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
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
internal fun Panel(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.surface, content: @Composable ColumnScope.() -> Unit) =
    Surface(
        modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = color,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) { Column(Modifier.padding(20.dp), content = content) }

@Composable
internal fun Primary(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, modifier.fillMaxWidth().heightIn(min = 54.dp), enabled, shape = MaterialTheme.shapes.medium) { Text(text) }

@Composable
internal fun Quiet(text: String, modifier: Modifier = Modifier, danger: Boolean = false, onClick: () -> Unit) =
    OutlinedButton(
        onClick, modifier.fillMaxWidth().heightIn(min = 54.dp), shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) { Text(text) }

@Composable
internal fun Notice(text: String, icon: ImageVector = Icons.Rounded.Info) = Surface(
    color = MaterialTheme.colorScheme.tertiaryContainer, contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth(),
) {
    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, Modifier.size(20.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun Logo(size: Int) = Box(
    Modifier.size(size.dp).clip(RoundedCornerShape((size * 0.28f).dp)).background(Brush.linearGradient(listOf(colorResource(R.color.logo_start), colorResource(R.color.logo_end)))),
    contentAlignment = Alignment.Center,
) { Image(painterResource(R.drawable.ic_mark), null, Modifier.size((size * 0.68f).dp)) }

@Composable
internal fun Gap(h: Int) = Spacer(Modifier.height(h.dp))

@Composable
internal fun Header(action: @Composable () -> Unit = {}) = Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
    Logo(40)
    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 12.dp).weight(1f))
    action()
}

@Composable
internal fun Version() = Text("Version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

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
    Panel(color = MaterialTheme.colorScheme.primaryContainer) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.SystemUpdate, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            Text("Version ${r.name} is available", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.padding(start = 12.dp))
        }
        Gap(6)
        val text = when (val u = s) {
            is UpdateState.Downloading -> "Downloading, ${u.percent}%"
            is UpdateState.NeedsPermission -> "Allow ${stringResource(R.string.app_name)} to install updates, then come back here. You only do this once."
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

internal fun Context.open(i: Intent) { runCatching { startActivity(i) }.onFailure { startActivity(Intent(Settings.ACTION_SETTINGS)) } }
