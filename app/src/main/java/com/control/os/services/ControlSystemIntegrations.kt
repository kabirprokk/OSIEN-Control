package com.control.os.services

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import com.control.os.ControlApplication
import com.control.os.R
import com.control.os.VoiceOverlayActivity

/**
 * Quick Settings Tile — tap from anywhere in Android to summon CONTROL's floating voice overlay.
 */
class ControlTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_ACTIVE
            label = "CONTROL"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val intent = Intent(this, VoiceOverlayActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra("auto_listen", true)
        }
        if (Build.VERSION.SDK_INT >= 34) {
            val pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}

/**
 * Always-Ready Background Microphone Foreground Service for "Hey Control" wake-word detection.
 * Keeps the local acoustic VAD/wake-word engine active while you are in ANY other app.
 */
class ControlForegroundService : Service() {

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            ControlApplication.instance.controller.toggleBackgroundListening(false)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        ensureChannel()
        val speakIntent = PendingIntent.getActivity(
            this, 10,
            Intent(this, VoiceOverlayActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("auto_listen", true)
            },
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 11,
            Intent(this, ControlForegroundService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("CONTROL Listening in Background")
            .setContentText("Say \"Hey Control\" from any app, or tap to speak.")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setContentIntent(speakIntent)
            .addAction(android.R.drawable.ic_btn_speak_now, "Speak Now", speakIntent)
            .addAction(android.R.drawable.ic_media_pause, "Pause", stopIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1001, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(1001, notif)
        }

        // Start always-ready on-device wake-word listener inside the foreground microphone service
        ControlApplication.instance.controller.wakeWordEngine.start()
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { ControlApplication.instance.controller.wakeWordEngine.stop() }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(CHANNEL_ID, "CONTROL Background Voice", NotificationManager.IMPORTANCE_LOW)
        nm.createNotificationChannel(ch)
    }

    companion object {
        const val CHANNEL_ID = "control_always_ready"
        const val ACTION_STOP = "com.control.os.ACTION_STOP_BG_LISTENING"

        fun start(context: Context) {
            val intent = Intent(context, ControlForegroundService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ControlForegroundService::class.java))
        }
    }
}

/**
 * Restarts background "Hey Control" service after device reboot if user enabled it.
 */
class ControlBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED) {
            val prefs = context.getSharedPreferences("control_bg_prefs", Context.MODE_PRIVATE)
            if (prefs.getBoolean("bg_listening_enabled", false)) {
                runCatching { ControlForegroundService.start(context) }
            }
        }
    }
}

/**
 * Floating Frosted-Glass Assistant Orb Overlay (requires SYSTEM_ALERT_WINDOW).
 */
class ControlOverlayService : Service() {
    private var wm: WindowManager? = null
    private var orbView: View? = null

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val sizePx = (56 * resources.displayMetrics.density).toInt()
        val orb = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(190, 16, 22, 34))
                setStroke(3, Color.argb(210, 220, 232, 255))
            }
            setOnClickListener {
                val i = Intent(this@ControlOverlayService, VoiceOverlayActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra("auto_listen", true)
                }
                startActivity(i)
            }
        }
        val params = WindowManager.LayoutParams(
            sizePx, sizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            x = 24
        }
        orbView = orb
        runCatching { wm?.addView(orb, params) }
    }

    override fun onDestroy() {
        orbView?.let { runCatching { wm?.removeView(it) } }
        orbView = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

/**
 * Home Screen Widget for one-tap voice overlay activation from the Android launcher.
 */
class ControlAssistantWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val listenIntent = Intent(context, VoiceOverlayActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra("auto_listen", true)
        }
        val pi = PendingIntent.getActivity(context, 0, listenIntent, PendingIntent.FLAG_IMMUTABLE)
        for (id in appWidgetIds) {
            val views = RemoteViews(context.packageName, R.layout.widget_control).apply {
                setOnClickPendingIntent(R.id.widget_root, pi)
            }
            appWidgetManager.updateAppWidget(id, views)
        }
    }
}
