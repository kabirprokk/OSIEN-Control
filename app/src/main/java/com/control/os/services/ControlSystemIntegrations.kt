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
import androidx.core.app.NotificationManagerCompat
import com.control.os.ControlApplication
import com.control.os.R
import com.control.os.VoiceOverlayActivity
import kotlinx.coroutines.launch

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

    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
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

/** One-tap voice entry from the notification shade without an always-open microphone. */
object ControlReadyNotification {
    const val CHANNEL_ID = "control_voice_shortcut"
    private const val NOTIFICATION_ID = 1001

    fun show(context: Context): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "CONTROL Speak Shortcut", NotificationManager.IMPORTANCE_LOW)
        )
        val speakIntent = PendingIntent.getActivity(
            context, 10,
            Intent(context, VoiceOverlayActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("auto_listen", true)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle("CONTROL is ready")
            .setContentText("Tap to speak from any app")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setContentIntent(speakIntent)
            .addAction(android.R.drawable.ic_btn_speak_now, "Speak now", speakIntent)
            .build()
        return runCatching {
            manager.notify(NOTIFICATION_ID, notification)
            true
        }.getOrDefault(false)
    }

    fun hide(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }
}

/** Restores the optional Speak shortcut after reboot. */
class ControlBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED) {
            val prefs = context.getSharedPreferences("control_bg_prefs", Context.MODE_PRIVATE)
            if (prefs.getBoolean("ready_shortcut_enabled", false)) {
                runCatching { ControlReadyNotification.show(context) }
            }
        }
    }
}

/**
 * Nūs-Companion-style Floating Companion Service (requires SYSTEM_ALERT_WINDOW):
 * 1. Draggable Frosted-Glass Companion Orb ("The Knot") that floats over EVERY Android app.
 * 2. Tap the Orb -> expands a sleek Floating Pill right over your current app (never leaves your app!)
 *    and immediately listens by voice.
 * 3. Visual Screen Pointer & Hands Touch Ripple -> highlights exact (x, y) elements on screen
 *    when pointing ("where is search") or acting with Hands ("tap Send", "click @e3").
 */
class ControlOverlayService : Service() {
    private var wm: WindowManager? = null
    private var orbView: View? = null
    private var pillView: android.widget.LinearLayout? = null
    private var pillText: android.widget.TextView? = null
    private var pointerView: android.widget.LinearLayout? = null
    private var pointerLabel: android.widget.TextView? = null
    private val serviceScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main
    )
    private var pointerHideJob: kotlinx.coroutines.Job? = null

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val density = resources.displayMetrics.density
        val sizePx = (58 * density).toInt()

        val orbBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.argb(205, 14, 18, 28))
            setStroke((2.5f * density).toInt(), Color.argb(225, 220, 232, 255))
        }
        val closeBadgeSize = (20 * density).toInt()
        val closeBadge = android.widget.TextView(this).apply {
            text = "✕"
            setTextColor(Color.WHITE)
            textSize = 10f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(235, 255, 82, 99))
            }
            setOnClickListener {
                isRunning = false
                stopSelf()
            }
        }
        val orbCircle = View(this).apply { background = orbBg }
        val orb = android.widget.FrameLayout(this).apply {
            addView(orbCircle, android.widget.FrameLayout.LayoutParams(sizePx, sizePx, Gravity.CENTER))
            addView(
                closeBadge,
                android.widget.FrameLayout.LayoutParams(closeBadgeSize, closeBadgeSize, Gravity.TOP or Gravity.END)
            )
        }
        isRunning = true

        val orbParams = WindowManager.LayoutParams(
            sizePx + (6 * density).toInt(), sizePx + (6 * density).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (resources.displayMetrics.widthPixels - sizePx - (16 * density).toInt()).coerceAtLeast(0)
            y = (resources.displayMetrics.heightPixels * 0.42f).toInt()
        }

        // Smooth drag + tap detection (tap triggers in-place voice pill without leaving current app!)
        var startX = 0; var startY = 0; var touchX = 0f; var touchY = 0f; var moved = false
        orbCircle.setOnTouchListener { _, ev ->
            when (ev.action) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    startX = orbParams.x; startY = orbParams.y
                    touchX = ev.rawX; touchY = ev.rawY; moved = false
                    true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - touchX).toInt()
                    val dy = (ev.rawY - touchY).toInt()
                    if (kotlin.math.abs(dx) > 10 || kotlin.math.abs(dy) > 10) moved = true
                    orbParams.x = startX + dx
                    orbParams.y = startY + dy
                    runCatching { wm?.updateViewLayout(orb, orbParams) }
                    true
                }
                android.view.MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        showFloatingPill("Listening… ask about your screen or give a command")
                        ControlApplication.instance.controller.toggleListening()
                    }
                    true
                }
                else -> false
            }
        }

        orbView = orb
        runCatching { wm?.addView(orb, orbParams) }

        // Observe live assistant state -> update Orb glow & Floating Pill in real time!
        serviceScope.launch {
            ControlApplication.instance.controller.uiState.collect { st ->
                val ringColor = when (st.assistantState) {
                    com.control.os.core.AssistantState.LISTENING -> Color.argb(255, 140, 215, 255)
                    com.control.os.core.AssistantState.EXECUTING,
                    com.control.os.core.AssistantState.MULTITASKING -> Color.argb(255, 108, 229, 177)
                    com.control.os.core.AssistantState.ERROR -> Color.argb(255, 255, 107, 122)
                    else -> Color.argb(225, 220, 232, 255)
                }
                orbBg.setStroke((2.5f * density).toInt(), ringColor)
                if (st.isListening || st.liveTranscript.isNotBlank()) {
                    val header = "CONTROL • ${st.assistantState.name}"
                    val body = st.liveTranscript.ifBlank { st.lastSummary }
                    showFloatingPill("$header\n$body")
                }
            }
        }

        // Observe Visual Screen Pointer & Hands Touch Cues!
        serviceScope.launch {
            com.control.os.context.ScreenIntelligenceBridge.pointerCue.collect { cue ->
                if (cue != null) showPointerRing(cue)
            }
        }
    }

    private fun showFloatingPill(message: String) {
        val density = resources.displayMetrics.density
        if (pillView == null) {
            val tv = android.widget.TextView(this).apply {
                setTextColor(Color.parseColor("#F3F6FA"))
                textSize = 12.5f
                layoutParams = android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val closeOrbBtn = android.widget.TextView(this).apply {
                text = "Close Orb ✕"
                setTextColor(Color.parseColor("#FF6B7A"))
                textSize = 11.5f
                setPadding((10 * density).toInt(), (6 * density).toInt(), (10 * density).toInt(), (6 * density).toInt())
                setOnClickListener {
                    isRunning = false
                    stopSelf()
                }
            }
            val container = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((16 * density).toInt(), (11 * density).toInt(), (12 * density).toInt(), (11 * density).toInt())
                background = GradientDrawable().apply {
                    cornerRadius = 24 * density
                    setColor(Color.argb(220, 12, 16, 24))
                    setStroke((1.5f * density).toInt(), Color.argb(160, 220, 232, 255))
                }
                addView(tv)
                addView(closeOrbBtn)
                setOnClickListener { hideFloatingPill() }
            }
            val p = WindowManager.LayoutParams(
                (resources.displayMetrics.widthPixels * 0.86f).toInt(),
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                y = (42 * density).toInt()
            }
            pillView = container
            pillText = tv
            runCatching { wm?.addView(container, p) }
        }
        pillText?.text = message
    }

    private fun hideFloatingPill() {
        pillView?.let { runCatching { wm?.removeView(it) } }
        pillView = null
        pillText = null
    }

    private fun showPointerRing(cue: com.control.os.context.ScreenPointerCue) {
        val density = resources.displayMetrics.density
        pointerHideJob?.cancel()
        pointerView?.let { runCatching { wm?.removeView(it) } }

        val accent = if (cue.isHandsAction) Color.argb(245, 108, 229, 177) else Color.argb(245, 140, 215, 255)
        val ringSize = (54 * density).toInt()

        val ring = View(this).apply {
            layoutParams = android.widget.LinearLayout.LayoutParams(ringSize, ringSize)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(55, Color.red(accent), Color.green(accent), Color.blue(accent)))
                setStroke((3 * density).toInt(), accent)
            }
        }
        val lbl = android.widget.TextView(this).apply {
            text = cue.label
            setTextColor(Color.WHITE)
            textSize = 11.5f
            setPadding((10 * density).toInt(), (4 * density).toInt(), (10 * density).toInt(), (4 * density).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 14 * density
                setColor(Color.argb(225, 10, 14, 22))
                setStroke((1 * density).toInt(), accent)
            }
        }
        val holder = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(ring)
            addView(lbl)
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (cue.x - ringSize / 2).coerceAtLeast(0)
            y = (cue.y - ringSize / 2).coerceAtLeast(0)
        }
        pointerView = holder
        pointerLabel = lbl
        runCatching { wm?.addView(holder, params) }

        pointerHideJob = serviceScope.launch {
            kotlinx.coroutines.delay(3200L)
            pointerView?.let { runCatching { wm?.removeView(it) } }
            pointerView = null
            com.control.os.context.ScreenIntelligenceBridge.clearPointerCue()
        }
    }

    override fun onDestroy() {
        isRunning = false
        pointerHideJob?.cancel()
        orbView?.let { runCatching { wm?.removeView(it) } }
        hideFloatingPill()
        pointerView?.let { runCatching { wm?.removeView(it) } }
        orbView = null
        pointerView = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        @Volatile
        var isRunning: Boolean = false
    }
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
