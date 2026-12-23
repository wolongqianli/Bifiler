package com.bifiler.files.network

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import java.io.File

class WifiServerService : Service() {
    private var server: WifiHttpServer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopServerInternal()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val rootPath = intent.getStringExtra(EXTRA_ROOT) ?: "/storage/emulated/0"
                val port = intent.getIntExtra(EXTRA_PORT, 8080)
                val token = intent.getStringExtra(EXTRA_TOKEN) ?: ""
                try {
                    startForegroundWithNotification(port)
                } catch (t: Throwable) {
                    lastError = "前台服务启动被系统限制: ${t.message}"
                    isRunning = false
                    stopSelf()
                    return START_NOT_STICKY
                }
                Thread {
                    try {
                        server?.stop()
                        val appCtx = applicationContext
                        val s = WifiHttpServer(port, File(rootPath), token, assetLoader = { rel ->
                            try {
                                appCtx.assets.open("pdfjs/$rel").use { it.readBytes() }
                            } catch (_: Exception) { null }
                        })
                        s.onRequest = { line -> lastRequest = line }
                        s.start()
                        server = s
                        isRunning = true
                        activePort = port
                        activeRoot = rootPath
                        activeToken = token
                    } catch (e: Throwable) {
                        isRunning = false
                        lastError = e.message
                    }
                }.start()
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundWithNotification(port: Int) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Wi-Fi 文件共享", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val pi = PendingIntent.getActivity(
            this, 0,
            Intent(this, com.bifiler.files.net.WifiShareActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Bifiler · Wi-Fi 文件共享已开启")
            .setContentText("端口 $port · 点按管理共享")
            .setSmallIcon(com.bifiler.files.R.drawable.ic_wifi)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1001, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(1001, notification)
        }
    }

    private fun stopServerInternal() {
        try { server?.stop() } catch (_: Exception) {}
        server = null
        isRunning = false
        try { stopForeground(true) } catch (_: Exception) {}
        stopSelf()
    }

    override fun onDestroy() {
        stopServerInternal()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.bifiler.files.action.WIFI_START"
        const val ACTION_STOP = "com.bifiler.files.action.WIFI_STOP"
        const val EXTRA_ROOT = "root"
        const val EXTRA_PORT = "port"
        const val EXTRA_TOKEN = "token"
        private const val CHANNEL_ID = "wifi_share"

        @Volatile var isRunning: Boolean = false
        @Volatile var activePort: Int = 8080
        @Volatile var activeRoot: String = "/storage/emulated/0"
        @Volatile var activeToken: String = ""
        @Volatile var lastRequest: String = ""
        @Volatile var lastError: String? = null

        fun start(context: Context, rootPath: String, port: Int, token: String) {
            val i = Intent(context, WifiServerService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_ROOT, rootPath)
                putExtra(EXTRA_PORT, port)
                putExtra(EXTRA_TOKEN, token)
            }
            try {
                context.startForegroundService(i)
            } catch (t: Throwable) {
                lastError = t.message ?: "系统拦截了后台服务启动"
                isRunning = false
                throw t
            }
        }

        fun stop(context: Context) {
            val i = Intent(context, WifiServerService::class.java).apply { action = ACTION_STOP }
            try { context.startService(i) } catch (_: Exception) { context.stopService(Intent(context, WifiServerService::class.java)) }
        }
    }
}
