package com.nexassist.app

import android.Manifest
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay

// Calls and files, as both apps show them

@Composable
internal fun callTime(since: Long): String {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(since) { while (true) { now = SystemClock.elapsedRealtime(); delay(1000 - (now - since).coerceAtLeast(0) % 1000) } }
    return clock(now - since)
}

internal fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s < 3600) "%d:%02d".format(java.util.Locale.US, s / 60, s % 60) else "%d:%02d:%02d".format(java.util.Locale.US, s / 3600, s / 60 % 60, s % 60)
}

/** Asks for the microphone if needed, then goes on either way: without it the person can still listen. */
@Composable
internal fun rememberMic(then: () -> Unit): () -> Unit {
    val c = LocalContext.current
    val go by rememberUpdatedState(then)
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { go() }
    return { if (c.micAllowed()) go() else ask.launch(Manifest.permission.RECORD_AUDIO) }
}

/** The whole call: who, how long, and the round buttons. */
@Composable
internal fun CallCard(name: String, t: TalkState, answer: () -> Unit, mute: () -> Unit, allowMic: () -> Unit) = Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    Avatar(name, Icons.Rounded.PhoneAndroid, 84.dp, ring = t.phase != TalkPhase.Off)
    Gap(20)
    Text(name.ifEmpty { "Their phone" }, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Gap(2)
    Text(
        when (t.phase) {
            TalkPhase.Calling -> "Calling"
            TalkPhase.Ringing -> "Wants to talk with you"
            TalkPhase.On -> callTime(t.since)
            TalkPhase.Off -> "Voice call"
        },
        style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val hint = when {
        t.phase == TalkPhase.Off -> t.notice
        t.phase != TalkPhase.On -> null
        t.micTaken -> "Another call is also using the microphone. End it so you can hear each other."
        t.listenOnly -> "You can hear them, but they can't hear you yet."
        !t.theirMic -> "Their microphone is off."
        else -> null
    }
    if (hint != null) { Gap(10); Text(hint, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    Gap(22)
    Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
        when (t.phase) {
            TalkPhase.Ringing -> {
                CallButton(Icons.Rounded.CallEnd, "Decline", Red) { Talk.hangUp() }
                CallButton(Icons.Rounded.Call, "Answer", Green, answer)
            }
            TalkPhase.Calling -> CallButton(Icons.Rounded.CallEnd, "Cancel", Red) { Talk.hangUp() }
            TalkPhase.On -> {
                if (t.listenOnly) CallButton(Icons.Rounded.MicOff, "Allow mic", null, allowMic)
                else CallButton(if (t.muted) Icons.Rounded.MicOff else Icons.Rounded.Mic, if (t.muted) "Unmute" else "Mute", if (t.muted) Color.Unspecified else null, mute)
                CallButton(Icons.AutoMirrored.Rounded.VolumeUp, "Speaker", if (t.loud) Color.Unspecified else null) { Talk.loud(!t.loud) }
                CallButton(Icons.Rounded.CallEnd, "Hang up", Red) { Talk.hangUp() }
            }
            TalkPhase.Off -> {}
        }
    }
}

@Composable
private fun CallButton(icon: ImageVector, label: String, color: Color?, click: () -> Unit) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    RoundButton(icon, label, 64.dp, color = color, onClick = click)
    Text(label, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Lets the person choose files. [picked] is not called when they choose nothing. */
@Composable
internal fun rememberPicker(picked: (List<Uri>) -> Unit): () -> Unit {
    val c = LocalContext.current
    val go by rememberUpdatedState(picked)
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { if (it.isNotEmpty()) go(it) }
    return { runCatching { pick.launch("*/*") }.onFailure { toast(c, "This phone has no app for choosing files") } }
}

internal fun toast(c: Context, text: String) = android.widget.Toast.makeText(c, text, android.widget.Toast.LENGTH_LONG).show()

@Composable
internal fun FileList(accept: (Transfer) -> Unit, modifier: Modifier = Modifier) {
    val all by Share.list.collectAsStateWithLifecycle()
    Column(modifier, Arrangement.spacedBy(10.dp)) { all.forEach { t -> key(t.key) { FileRow(t, accept) } } }
}

@Composable
private fun FileRow(t: Transfer, accept: (Transfer) -> Unit) {
    val c = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val first = t.saved.firstOrNull()
    Column(
        Modifier.fillMaxWidth().glass(RoundedCornerShape(20.dp), shadow = 6.dp)
            .then(if (first != null) Modifier.clickable { if (!Share.open(c, first)) toast(c, "No app on this phone opens this file") } else Modifier)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(colors.primary.copy(alpha = .16f)), contentAlignment = Alignment.Center) {
                Icon(fileIcon(t.names[0], t.names.size), null, Modifier.size(22.dp), tint = colors.primary)
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(t.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val size = sizeText(t.total)
                Text(
                    when (t.stage) {
                        Stage.Asking -> if (t.mine) "Waiting for them to accept" else listOf("Wants to send you this", size).filter { it.isNotEmpty() }.joinToString(", ")
                        Stage.Moving -> (if (t.mine) "Sending" else "Receiving") + ", " + if (t.total > 0) "${t.moved * 100 / t.total}% of $size" else sizeText(t.moved)
                        Stage.Done -> if (t.mine) "Sent" else "Saved in Downloads. Tap to open."
                        Stage.Refused -> if (t.mine) "They declined" else "Declined"
                        Stage.Stopped -> "Stopped"
                        Stage.Failed -> t.why.orEmpty()
                    },
                    style = MaterialTheme.typography.bodySmall, color = if (t.stage == Stage.Failed) colors.error else colors.onSurfaceVariant,
                )
            }
            when {
                t.stage == Stage.Done -> Icon(Icons.Rounded.CheckCircle, null, tint = colors.secondary)
                t.open -> RoundButton(Icons.Rounded.Close, if (t.stage == Stage.Asking && !t.mine) "Decline" else "Stop", 36.dp) { Share.stop(t) }
            }
        }
        if (t.stage == Stage.Moving) {
            Gap(12)
            val line = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape)
            if (t.total > 0) LinearProgressIndicator({ (t.moved.toFloat() / t.total).coerceIn(0f, 1f) }, line, trackColor = Color.White.copy(alpha = .22f), gapSize = 0.dp, drawStopIndicator = {}) else LinearProgressIndicator(line)
        }
        if (t.stage == Stage.Asking && !t.mine) { Gap(12); Primary("Accept") { accept(t) } }
    }
}

internal fun fileIcon(name: String, count: Int): ImageVector = if (count > 1) Icons.Rounded.FileCopy else when (name.substringAfterLast('.').lowercase()) {
    "jpg", "jpeg", "png", "webp", "gif", "heic", "bmp" -> Icons.Rounded.Image
    "mp4", "mkv", "mov", "webm", "3gp", "avi" -> Icons.Rounded.Movie
    "mp3", "m4a", "wav", "ogg", "aac", "flac", "opus" -> Icons.Rounded.MusicNote
    "apk", "apks", "xapk" -> Icons.Rounded.Android
    "zip", "rar", "7z", "tar", "gz" -> Icons.Rounded.FolderZip
    else -> Icons.AutoMirrored.Rounded.InsertDriveFile
}

internal fun offerText(t: Transfer): String {
    val size = sizeText(t.total)
    val what = (if (t.names.size == 1) t.names[0] else t.names.take(3).joinToString(", ") + if (t.names.size > 3) " and ${t.names.size - 3} more" else "") +
        if (size.isEmpty()) "" else "\n$size"
    return what + if (t.hasApp) "\n\nThis includes an app. Only accept it if you know this person and asked for it." else ""
}

/** The sheet behind the Files button. */
@Composable
internal fun FilesDialog(accept: (Transfer) -> Unit, choose: () -> Unit, close: () -> Unit) {
    val all by Share.list.collectAsStateWithLifecycle()
    GlassDialog(close, wide = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Files", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
            RoundButton(Icons.Rounded.Close, "Close", 36.dp, onClick = close)
        }
        Gap(12)
        if (all.isEmpty()) Text(
            "Send photos, videos or any other file to their phone. They accept it first, and it's saved in their Downloads.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        ) else FileList(accept, Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 4.dp))
        Gap(18)
        Primary("Choose files", icon = Icons.Rounded.AttachFile, onClick = choose)
    }
}
