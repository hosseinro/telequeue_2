package ir.telequeue.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import kotlin.math.abs

class FloatingOverlayService : Service(), QueueStateCoordinator.Listener {

    private lateinit var windowManager: WindowManager
    private lateinit var overlayView: View
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var db: QueueDbHelper

    private lateinit var tvBubbleQueueName: TextView
    private lateinit var tvBubbleStatus: TextView
    private lateinit var overlayPanel: LinearLayout
    private lateinit var spinnerQueues: Spinner

    private var queuesCache: List<QueueEntity> = emptyList()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        db = QueueDbHelper(this)
        createNotificationChannel()
        startForeground(101, buildNotification())

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        overlayView = LayoutInflater.from(this).inflate(R.layout.overlay_floating_bubble, null)

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 40
            y = 260
        }

        setupViews()
        windowManager.addView(overlayView, params)
        QueueStateCoordinator.addListener(this)
        refreshBubbleUi()
    }

    private fun setupViews() {
        val bubbleCircle = overlayView.findViewById<LinearLayout>(R.id.bubbleCircle)
        tvBubbleQueueName = overlayView.findViewById(R.id.tvBubbleQueueName)
        tvBubbleStatus = overlayView.findViewById(R.id.tvBubbleStatus)
        overlayPanel = overlayView.findViewById(R.id.overlayPanel)
        spinnerQueues = overlayView.findViewById(R.id.spinnerOverlayQueues)

        val btnStart = overlayView.findViewById<Button>(R.id.btnOverlayStart)
        val btnStop = overlayView.findViewById<Button>(R.id.btnOverlayStop)
        val btnClose = overlayView.findViewById<Button>(R.id.btnOverlayClose)

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        bubbleCircle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - initialTouchX).toInt()
                    params.y = initialY + (event.rawY - initialTouchY).toInt()
                    windowManager.updateViewLayout(overlayView, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val moved = abs(event.rawX - initialTouchX) > 12 || abs(event.rawY - initialTouchY) > 12
                    if (!moved) {
                        overlayPanel.visibility =
                            if (overlayPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                        if (overlayPanel.visibility == View.VISIBLE) {
                            reloadQueueSpinner()
                        }
                    }
                    true
                }
                else -> false
            }
        }

        btnStart.setOnClickListener {
            val service = TelegramPasteAccessibilityService.instance
            if (service == null) {
                Toast.makeText(this, "لطفاً سرویس دسترسی تله‌صف را در تنظیمات فعال کنید", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            val firstMsg = QueueStateCoordinator.start(this)
            if (firstMsg == null) {
                Toast.makeText(this, "صف فعال خالی است", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val pasted = service.pasteNow(firstMsg)
            if (!pasted) {
                QueueStateCoordinator.stop()
                Toast.makeText(this, "ابتدا وارد چت تلگرام شوید و فیلد تایپ را باز کنید", Toast.LENGTH_SHORT).show()
            }
            overlayPanel.visibility = View.GONE
            refreshBubbleUi()
        }

        btnStop.setOnClickListener {
            TelegramPasteAccessibilityService.instance?.stopWatching()
            QueueStateCoordinator.stop()
            refreshBubbleUi()
        }

        btnClose.setOnClickListener {
            TelegramPasteAccessibilityService.instance?.stopWatching()
            QueueStateCoordinator.stop()
            stopSelf()
        }
    }

    private fun reloadQueueSpinner() {
        queuesCache = db.getAllQueues()
        val names = queuesCache.map { it.name }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, names)
        spinnerQueues.adapter = adapter
        val activeIdx = queuesCache.indexOfFirst { it.isActive }.coerceAtLeast(0)
        spinnerQueues.setSelection(activeIdx, false)

        spinnerQueues.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val chosen = queuesCache.getOrNull(position) ?: return
                if (!chosen.isActive) {
                    db.setActiveQueue(chosen.id)
                    QueueStateCoordinator.stop()
                    refreshBubbleUi()
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    override fun onStateChanged() {
        overlayView.post { refreshBubbleUi() }
    }

    private fun refreshBubbleUi() {
        val active = db.getActiveQueue()
        val total = if (active != null) db.getMessages(active.id).size else 0
        tvBubbleQueueName.text = active?.name ?: "بدون صف"
        tvBubbleStatus.text = if (QueueStateCoordinator.isRunning) {
            "${QueueStateCoordinator.currentIndex + 1}/$total در حال اجرا"
        } else {
            "$total پیام"
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "telequeue_overlay",
                "دکمه شناور تله‌صف",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, "telequeue_overlay")
            .setContentTitle("تله‌صف فعال است")
            .setContentText("دکمه شناور برای چت تلگرام آماده است")
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        super.onDestroy()
        QueueStateCoordinator.removeListener(this)
        if (::overlayView.isInitialized) {
            windowManager.removeView(overlayView)
        }
    }
}
