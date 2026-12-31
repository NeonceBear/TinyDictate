package com.tinydictate.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import kotlin.math.abs

class FloatingMicService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var overlayView: View
    private lateinit var micButton: View
    private lateinit var micIcon: ImageView
    private lateinit var langChip: TextView
    private lateinit var previewPill: TextView
    private lateinit var engine: TinyAsrEngine
    private lateinit var params: WindowManager.LayoutParams

    @Volatile
    private var activeTarget: DictationAccessibilityService.TargetWindow? = null

    private val engineListener = object : TinyAsrEngine.Listener {
        override fun onStateChanged(recording: Boolean, lang: String) {
            updateMicAppearance(recording, lang)
            if (!recording) {
                previewPill.visibility = View.GONE
            }
        }

        override fun onPartial(text: String) {
            previewPill.text = text
            previewPill.visibility = View.VISIBLE
        }

        override fun onCommit(text: String) {
            when (DictationAccessibilityService.insertText(text, activeTarget)) {
                DictationAccessibilityService.InsertResult.INSERTED -> Unit
                DictationAccessibilityService.InsertResult.PASSWORD_BLOCKED -> {
                    Toast.makeText(
                        this@FloatingMicService,
                        "Blocked on password field for safety",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                DictationAccessibilityService.InsertResult.WINDOW_CHANGED -> {
                    Toast.makeText(
                        this@FloatingMicService,
                        "App changed — text discarded for privacy",
                        Toast.LENGTH_SHORT
                    ).show()
                    engine.stopListening()
                }
                else -> {
                    Toast.makeText(
                        this@FloatingMicService,
                        "Tap a text box & enable Accessibility to auto-type",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            previewPill.visibility = View.GONE
        }

        override fun onEndOfTurn() {
            previewPill.visibility = View.GONE
        }

        override fun onError(message: String) {
            Toast.makeText(this@FloatingMicService, message, Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        engine = TinyAsrEngine.getInstance(this)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        setupOverlay()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    @SuppressLint("ClickableViewAccessibility", "InflateParams")
    private fun setupOverlay() {
        overlayView = LayoutInflater.from(this).inflate(R.layout.overlay_mic, null)
        micButton = overlayView.findViewById(R.id.floating_mic_button)
        micIcon = overlayView.findViewById(R.id.floating_mic_icon)
        langChip = overlayView.findViewById(R.id.floating_lang_chip)
        previewPill = overlayView.findViewById(R.id.floating_preview_pill)

        val currentLang = DictationPrefs.getLanguage(this)
        langChip.text = DictationPrefs.displayLabel(currentLang)

        langChip.setOnClickListener {
            val next = DictationPrefs.toggleLanguage(this)
            langChip.text = DictationPrefs.displayLabel(next)
            Toast.makeText(
                this,
                if (next == DictationPrefs.LANG_HI) "TinyDictate: Hindi" else "TinyDictate: English",
                Toast.LENGTH_SHORT
            ).show()
            if (engine.isListening()) {
                engine.stopListening()
            } else {
                engine.preloadModel(next)
            }
        }

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 24
            y = 500
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var moved = false

        micButton.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (initialTouchX - event.rawX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) {
                        moved = true
                        params.x = (initialX + dx).coerceAtLeast(0)
                        params.y = (initialY + dy).coerceAtLeast(80)
                        windowManager.updateViewLayout(overlayView, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        toggleDictation()
                    }
                    true
                }
                else -> false
            }
        }

        windowManager.addView(overlayView, params)
    }

    private fun toggleDictation() {
        if (engine.isListening()) {
            engine.stopListening()
        } else {
            // Lock dictation strictly to the currently focused non-password input window
            val target = DictationAccessibilityService.captureTarget()
            if (DictationAccessibilityService.isConnected() && target == null) {
                Toast.makeText(
                    this,
                    "Tap a non-password text field first",
                    Toast.LENGTH_SHORT
                ).show()
                return
            }
            activeTarget = target
            val lang = DictationPrefs.getLanguage(this)
            engine.startListening(lang, engineListener, autoStopOnEou = true)
        }
    }

    private fun updateMicAppearance(recording: Boolean, lang: String) {
        micButton.setBackgroundResource(
            if (recording) R.drawable.bg_mic_recording else R.drawable.bg_mic_idle
        )
        langChip.text = DictationPrefs.displayLabel(lang)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, FloatingMicService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(getString(R.string.app_name))
            .setContentText("Offline floating mic active (100% on-device)")
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopIntent)
            .build()
    }

    override fun onDestroy() {
        isRunning = false
        engine.stopListening()
        if (::overlayView.isInitialized && overlayView.isAttachedToWindow) {
            windowManager.removeView(overlayView)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "tinydictate_overlay"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_STOP = "com.tinydictate.app.STOP_OVERLAY"

        @Volatile
        var isRunning: Boolean = false
            private set
    }
}
