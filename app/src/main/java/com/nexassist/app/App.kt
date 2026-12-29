package com.nexassist.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

const val CHANNEL_SESSION = "session"
const val CHANNEL_REQUEST = "request"

val mainHandler = Handler(Looper.getMainLooper())
fun onMain(block: () -> Unit) { mainHandler.post(block) }

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_SESSION, "Support session", NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_REQUEST, "Help requests and updates", NotificationManager.IMPORTANCE_HIGH)
        )
    }

    companion object {
        val http: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(12, TimeUnit.SECONDS)
                .pingInterval(15, TimeUnit.SECONDS)
                .build()
        }
    }
}

object Prefs {
    private lateinit var p: android.content.SharedPreferences
    fun init(c: Context) { p = c.getSharedPreferences("nexassist", Context.MODE_PRIVATE) }

    var operatorName: String
        get() = p.getString("name", "")!!
        set(v) = p.edit().putString("name", v).apply()
    var operatorKey: String
        get() = p.getString("key", "")!!
        set(v) = p.edit().putString("key", v).apply()
    var server: String
        get() = p.getString("server", "")!!
        set(v) = p.edit().putString("server", v).apply()
}

fun Context.notification(channel: String, title: String, text: String, target: Class<*>): NotificationCompat.Builder =
    NotificationCompat.Builder(this, channel)
        .setSmallIcon(R.drawable.ic_stat)
        .setColor(0xFF2F5BFF.toInt())
        .setContentTitle(title)
        .setContentText(text)
        .setContentIntent(
            PendingIntent.getActivity(
                this, target.name.hashCode(),
                Intent(this, target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        )
