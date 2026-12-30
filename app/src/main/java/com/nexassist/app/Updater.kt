package com.nexassist.app

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.CacheControl
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.concurrent.thread

data class Release(val code: Int, val name: String, val notes: String, val url: String, val sha256: String)

sealed interface UpdateState {
    data object None : UpdateState
    data class Available(val r: Release) : UpdateState
    data class Downloading(val r: Release, val percent: Int) : UpdateState
    data class NeedsPermission(val r: Release) : UpdateState
    data class Installing(val r: Release) : UpdateState
    data class Failed(val r: Release, val why: String) : UpdateState
}

/** Finds new versions on the repository's downloads branch, downloads them inside the app and installs them. */
object Updater {
    private const val INFO = "https://raw.githubusercontent.com/${BuildConfig.REPO}/downloads/${BuildConfig.UPDATE_FILE}"
    val state = MutableStateFlow<UpdateState>(UpdateState.None)
    /** How the last look for an update went, for the Settings page. */
    val looked = MutableStateFlow("Check now")
    private var checkedAt = -1L

    fun check(asked: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (state.value != UpdateState.None || (!asked && checkedAt >= 0 && now - checkedAt < 10 * 60_000)) return
        checkedAt = now
        looked.value = "Checking"
        thread(name = "update-check") {
            runCatching {
                val req = Request.Builder().url(INFO).cacheControl(CacheControl.FORCE_NETWORK).build()
                val o = App.http.newCall(req).execute().use {
                    if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
                    JSONObject(it.body!!.string())
                }
                val r = release(o, Build.SUPPORTED_ABIS)
                if (r.code > BuildConfig.VERSION_CODE && r.url.startsWith("https://")) state.value = UpdateState.Available(r)
                looked.value = "Up to date"
            }.onFailure { checkedAt = -1; looked.value = "Try again" }
        }
    }

    /** Most phones can take the smaller file made for 64-bit chips. The main one works everywhere. */
    internal fun release(o: JSONObject, chips: Array<String>): Release {
        val f = o.optJSONObject("arm64")?.takeIf { "arm64-v8a" in chips } ?: o
        return Release(o.getInt("versionCode"), o.getString("versionName"), o.optString("notes"), f.getString("url"), f.getString("sha256"))
    }

    private fun file(c: Context) = File(c.cacheDir, "update.apk")

    fun download(c: Context, r: Release) {
        if (state.value is UpdateState.Downloading) return
        state.value = UpdateState.Downloading(r, 0)
        val app = c.applicationContext
        thread(name = "update-download") {
            try {
                val sha = MessageDigest.getInstance("SHA-256")
                App.http.newCall(Request.Builder().url(r.url).build()).execute().use { res ->
                    if (!res.isSuccessful) throw IOException("HTTP ${res.code}")
                    val body = res.body!!
                    val total = body.contentLength()
                    var done = 0L
                    var shown = 0
                    file(app).outputStream().use { out ->
                        body.byteStream().use { input ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                sha.update(buf, 0, n)
                                done += n
                                val pct = if (total > 0) (done * 100 / total).toInt() else 0
                                if (pct != shown) { shown = pct; state.value = UpdateState.Downloading(r, pct) }
                            }
                        }
                    }
                }
                if (!sha.digest().joinToString("") { "%02x".format(it) }.equals(r.sha256, true)) throw IOException("checksum")
                onMain { install(app, r) }
            } catch (e: Exception) {
                file(app).delete()
                state.value = UpdateState.Failed(r, "The download didn't finish. Check your internet connection and try again.")
            }
        }
    }

    /** Called again when the user returns from the "install unknown apps" setting. */
    fun resume(c: Context) {
        val s = state.value
        if (s is UpdateState.NeedsPermission && c.packageManager.canRequestPackageInstalls()) install(c, s.r)
    }

    private fun install(c: Context, r: Release) {
        if (!c.packageManager.canRequestPackageInstalls()) {
            state.value = UpdateState.NeedsPermission(r)
            return
        }
        state.value = UpdateState.Installing(r)
        val app = c.applicationContext
        thread(name = "update-install") {
            try {
                val pi = app.packageManager.packageInstaller
                pi.mySessions.forEach { runCatching { pi.abandonSession(it.sessionId) } }
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(app.packageName)
                    // From Android 12 this lets an app update itself without another prompt once it installed itself before.
                    if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                pi.openSession(pi.createSession(params)).use { session ->
                    val apk = file(app)
                    session.openWrite("base.apk", 0, apk.length()).use { out ->
                        apk.inputStream().use { it.copyTo(out) }
                        session.fsync(out)
                    }
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                    session.commit(
                        PendingIntent.getBroadcast(app, 7, Intent(app, UpdateReceiver::class.java).setAction(UpdateReceiver.STATUS), flags).intentSender
                    )
                }
            } catch (e: Exception) {
                failed("The update couldn't be installed. Try again.")
            }
        }
    }

    fun failed(why: String) {
        val r = when (val s = state.value) {
            is UpdateState.Installing -> s.r
            is UpdateState.Downloading -> s.r
            else -> return
        }
        state.value = UpdateState.Failed(r, why)
    }
}

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            File(c.cacheDir, "update.apk").delete()
            val allowed = Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            if (allowed) c.getSystemService(NotificationManager::class.java).notify(
                4, c.notification(CHANNEL_REQUEST, "${c.getString(R.string.app_name)} is up to date", "Version ${BuildConfig.VERSION_NAME} is ready. Tap to open.", MainActivity::class.java)
                    .setAutoCancel(true).build()
            )
            return
        }
        if (i.action != STATUS) return
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION ->
                IntentCompat.getParcelableExtra(i, Intent.EXTRA_INTENT, Intent::class.java)
                    ?.let { runCatching { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
            PackageInstaller.STATUS_SUCCESS -> {}
            PackageInstaller.STATUS_FAILURE_ABORTED -> Updater.failed("The update was cancelled.")
            PackageInstaller.STATUS_FAILURE_STORAGE -> Updater.failed("There isn't enough free space for the update.")
            else -> Updater.failed("The update couldn't be installed. Try again.")
        }
    }

    companion object { const val STATUS = "com.nexassist.app.INSTALL_STATUS" }
}
