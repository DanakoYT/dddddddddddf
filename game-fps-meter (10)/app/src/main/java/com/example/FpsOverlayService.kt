package com.example

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import java.text.DecimalFormat

class FpsOverlayService : Service(), SharedPreferences.OnSharedPreferenceChangeListener {

    private lateinit var windowManager: WindowManager
    private var overlayView: LinearLayout? = null

    private fun isRu(): Boolean {
        return ::prefsManager.isInitialized && prefsManager.language == "RU"
    }
    private var logoImageView: ImageView? = null
    private lateinit var prefsManager: PrefsManager
    private val handler = Handler(Looper.getMainLooper())

    // Telemetry values
    private var currentFps = 60
    private var currentRamPercentage = 0
    private var currentBatteryLevel = 100
    private var currentTemp = 36.6f

    // Views holding live elements
    private var statsContainer: LinearLayout? = null
    private var menuContainer: LinearLayout? = null

    private var fpsTextView: TextView? = null
    private var ramTextView: TextView? = null
    private var batteryTextView: TextView? = null
    private var tempTextView: TextView? = null
    private var dividerFpsRam: View? = null
    private var dividerRamBattery: View? = null
    private var dividerBatteryTemp: View? = null

    private var fpsIconView: StatsIconView? = null
    private var ramIconView: StatsIconView? = null
    private var batteryIconView: StatsIconView? = null
    private var tempIconView: StatsIconView? = null

    // State indicators
    private var isMenuExpanded = false
    private var isMinimizedMode = false
    private var frameCount = 0
    private var fpsCalculationStartNanos = 0L
    private var isServiceRunning = false

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!isServiceRunning) return

            if (fpsCalculationStartNanos == 0L) {
                fpsCalculationStartNanos = frameTimeNanos
            } else {
                frameCount++
                val elapsedNanos = frameTimeNanos - fpsCalculationStartNanos
                val intervalNanos = getIntervalNanos()
                
                if (elapsedNanos >= intervalNanos) {
                    val calculatedFps = (frameCount * 1_000_000_000L).toDouble() / elapsedNanos
                    currentFps = calculatedFps.toInt().coerceIn(1, 240) // clamp values
                    
                    updateFpsDisplay()
                    
                    frameCount = 0
                    fpsCalculationStartNanos = frameTimeNanos
                }
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    // Periodic tasks for RAM and Temp
    private val telemetryRunnable = object : Runnable {
        override fun run() {
            if (!isServiceRunning) return
            
            try {
                updateRamUsage()
                updateBatteryAndTemperature()
            } catch (e: Exception) {
                e.printStackTrace()
            }
            
            val intervalMs = when (prefsManager.updateRate) {
                "FAST" -> 250L
                "MEDIUM" -> 500L
                "SLOW" -> 1000L
                else -> 500L
            }
            handler.postDelayed(this, intervalMs)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_NOT_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        try {
            isServiceRunning = true
            prefsManager = PrefsManager(this)
            windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            
            // Listen to preference changes
            getSharedPreferences("gaming_fps_prefs", Context.MODE_PRIVATE)
                .registerOnSharedPreferenceChangeListener(this)

            startForegroundServiceNotification()
            createOverlayWindow()
            
            // Start FPS tracking
            Choreographer.getInstance().postFrameCallback(frameCallback)
            
            // Start RAM and Temp tracking
            handler.post(telemetryRunnable)
        } catch (e: Exception) {
            e.printStackTrace()
            stopSelf()
        }
    }

    private fun getIntervalNanos(): Long {
        return when (prefsManager.updateRate) {
            "FAST" -> 250_000_000L   // 250ms
            "MEDIUM" -> 500_000_000L  // 500ms
            "SLOW" -> 1000_000_000L  // 1000ms
            else -> 500_000_000L
        }
    }

    private fun startForegroundServiceNotification() {
        val channelId = "fps_counter_service_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                if (isRu()) "Служба счетчика FPS" else "FPS Counter Background Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = if (isRu()) "Запускает ультра-легкий оверлей FPS с быстрым меню." else "Runs the ultra-lightweight FPS Overlay monitor with Quick Menu."
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }

        val notificationIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            notificationIntent,
            PendingIntent.FLAG_IMMUTABLE
        )

        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle(if (isRu()) "Оверлей FPS активен" else "FPS overlay Active")
            .setContentText(if (isRu()) "Монитор FPS, RAM и температуры с быстрым меню работает." else "FPS, RAM, & Temp monitor overlay with Quick Menu is running.")
            .setSmallIcon(android.R.drawable.ic_dialog_info) 
            .setContentIntent(pendingIntent)
            .build()

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    1337,
                    notification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(1337, notification)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun createOverlayWindow() {
        if (overlayView != null) {
            try {
                windowManager.removeView(overlayView)
            } catch (e: Exception) {
                // Ignore if not added
            }
        }

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val sizeMetrics = getDimensionsForSize(prefsManager.overlaySize)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 100
            y = 150
        }

        val context = this
        // Main container
        overlayView = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            
            // Set padding
            val pX = sizeMetrics.paddingX
            val pY = sizeMetrics.paddingY
            setPadding(pX, pY, pX, pY)

            // Setup dynamic theme styling
            updateOverlayStyle(this)
        }

        // Stats Container
        statsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        // Initialize branding logo image representing the lightning speedometer selected by user
        val density = resources.displayMetrics.density
        val iconSizePx = (sizeMetrics.textSizeSp * 1.35f * density).toInt()

        logoImageView = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(iconSizePx, iconSizePx).apply {
                setMargins(0, 0, sizeMetrics.margin, 0)
            }
            setImageResource(R.drawable.ic_launcher_foreground)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }

        // Initialize dynamic custom vector-drawn icons
        fpsIconView = StatsIconView(context, StatsIconType.FPS).apply {
            val d = resources.displayMetrics.density
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                rightMargin = (4 * d).toInt()
            }
            visibility = if (prefsManager.showFps) View.VISIBLE else View.GONE
        }

        ramIconView = StatsIconView(context, StatsIconType.RAM).apply {
            val d = resources.displayMetrics.density
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                rightMargin = (4 * d).toInt()
            }
            visibility = if (prefsManager.showRam && !isMinimizedMode) View.VISIBLE else View.GONE
        }

        batteryIconView = StatsIconView(context, StatsIconType.BATTERY).apply {
            val d = resources.displayMetrics.density
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                rightMargin = (4 * d).toInt()
            }
            visibility = if (prefsManager.showBattery && !isMinimizedMode) View.VISIBLE else View.GONE
        }

        tempIconView = StatsIconView(context, StatsIconType.TEMPERATURE).apply {
            val d = resources.displayMetrics.density
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                rightMargin = (4 * d).toInt()
            }
            visibility = if (prefsManager.showTemp && !isMinimizedMode) View.VISIBLE else View.GONE
        }

        // Initialize display sub-elements
        fpsTextView = TextView(context).apply {
            textSize = sizeMetrics.textSizeSp
            setTextColor(Color.WHITE)
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            text = "--- FPS"
            visibility = if (prefsManager.showFps) View.VISIBLE else View.GONE
        }

        dividerFpsRam = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(sizeMetrics.dividerWidth, sizeMetrics.dividerHeight).apply {
                setMargins(sizeMetrics.margin, 0, sizeMetrics.margin, 0)
            }
            setBackgroundColor(Color.argb(80, 255, 255, 255))
            visibility = if (prefsManager.showFps && prefsManager.showRam && !isMinimizedMode) View.VISIBLE else View.GONE
        }

        ramTextView = TextView(context).apply {
            textSize = sizeMetrics.textSizeSp
            setTextColor(Color.WHITE)
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            text = if (isRu()) "ОЗУ: --%" else "RAM: --%"
            visibility = if (prefsManager.showRam && !isMinimizedMode) View.VISIBLE else View.GONE
        }

        dividerRamBattery = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(sizeMetrics.dividerWidth, sizeMetrics.dividerHeight).apply {
                setMargins(sizeMetrics.margin, 0, sizeMetrics.margin, 0)
            }
            setBackgroundColor(Color.argb(80, 255, 255, 255))
            visibility = if ((prefsManager.showFps || prefsManager.showRam) && prefsManager.showBattery && !isMinimizedMode) View.VISIBLE else View.GONE
        }

        batteryTextView = TextView(context).apply {
            textSize = sizeMetrics.textSizeSp
            setTextColor(Color.WHITE)
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            text = "--%"
            visibility = if (prefsManager.showBattery && !isMinimizedMode) View.VISIBLE else View.GONE
        }

        dividerBatteryTemp = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(sizeMetrics.dividerWidth, sizeMetrics.dividerHeight).apply {
                setMargins(sizeMetrics.margin, 0, sizeMetrics.margin, 0)
            }
            setBackgroundColor(Color.argb(80, 255, 255, 255))
            visibility = if ((prefsManager.showFps || prefsManager.showRam || prefsManager.showBattery) && prefsManager.showTemp && !isMinimizedMode) View.VISIBLE else View.GONE
        }

        tempTextView = TextView(context).apply {
            textSize = sizeMetrics.textSizeSp
            setTextColor(Color.WHITE)
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            text = "--.-°C"
            visibility = if (prefsManager.showTemp && !isMinimizedMode) View.VISIBLE else View.GONE
        }

        // Add to stats layout container
        statsContainer?.apply {
            logoImageView?.let { addView(it) }
            fpsIconView?.let { addView(it) }
            addView(fpsTextView)
            addView(dividerFpsRam)
            ramIconView?.let { addView(it) }
            addView(ramTextView)
            addView(dividerRamBattery)
            batteryIconView?.let { addView(it) }
            addView(batteryTextView)
            addView(dividerBatteryTemp)
            tempIconView?.let { addView(it) }
            addView(tempTextView)
        }

        // Slide-out Menu Container
        menuContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE // Hidden initially, pops up on widget click
            
            // Separator line between stats and buttons
            val sep = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(sizeMetrics.dividerWidth * 2, sizeMetrics.dividerHeight).apply {
                    setMargins(sizeMetrics.margin * 2, 0, sizeMetrics.margin * 2, 0)
                }
                setBackgroundColor(Color.argb(120, 255, 255, 255))
            }
            addView(sep)

            // Button 1: Boost RAM
            val btnBoost = createMiniMenuButton(MenuButtonType.BOOST) {
                System.gc()
                Runtime.getRuntime().gc()
                val msg = if (isRu()) "Очистка: ОЗУ оптимизировано!" else "Optimization: RAM cleared!"
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                // Auto collapse menu after action
                toggleMiniMenu()
            }
            addView(btnBoost)

            // Button 2: Minimize Toggle (Turns telemetry on/off, keeps ONLY raw fps)
            val btnMin = createMiniMenuButton(MenuButtonType.MINIMIZE) {
                isMinimizedMode = !isMinimizedMode
                val msg = if (isMinimizedMode) {
                    if (isRu()) "Мини-режим (только FPS)" else "Mini Mode (FPS only)"
                } else {
                    if (isRu()) "Полный режим" else "Full Mode"
                }
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                applyMinimizedToggle()
                toggleMiniMenu()
            }
            addView(btnMin)

            // Button 3: Shutdown
            val btnStop = createMiniMenuButton(MenuButtonType.SHUTDOWN) {
                prefsManager.isRunning = false
                stopSelf()
            }
            addView(btnStop)
        }

        // Add everything to main layout container
        overlayView?.apply {
            statsContainer?.let { addView(it) }
            menuContainer?.let { addView(it) }
        }

        // Setup flawless dragging movement + click dispatcher
        setupDragTouchListener(params)

        try {
            windowManager.addView(overlayView, params)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    enum class MenuButtonType {
        BOOST, MINIMIZE, SHUTDOWN
    }

    private inner class MenuIconButton(
        context: Context,
        val buttonType: MenuButtonType,
        var isMinimized: Boolean = false
    ) : View(context) {

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            isClickable = true
            isFocusable = true
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val density = resources.displayMetrics.density
            val buttonSizeDp = when (prefsManager.overlaySize) {
                "SMALL" -> 30
                "LARGE" -> 42
                else -> 36
            }
            val sizePx = (buttonSizeDp * density).toInt()
            setMeasuredDimension(sizePx, sizePx)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val density = resources.displayMetrics.density
            val cx = width / 2f
            val cy = height / 2f
            val radius = Math.min(cx, cy) - (1.5f * density)

            // Draw base background circle
            paint.style = Paint.Style.FILL
            paint.color = Color.parseColor("#121220") // Slate/dark container background
            canvas.drawCircle(cx, cy, radius, paint)

            // Draw circular border
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.5f * density
            paint.color = getThemeColorHex()
            canvas.drawCircle(cx, cy, radius, paint)

            // Draw icon inside
            paint.color = Color.WHITE
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.2f * density
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND

            // Adjust icon bounds based on overlay size
            val size = when (prefsManager.overlaySize) {
                "SMALL" -> 4.5f * density
                "LARGE" -> 6.5f * density
                else -> 5.5f * density
            }

            when (buttonType) {
                MenuButtonType.BOOST -> {
                    // Modern upward chevron arrow + line
                    val path = Path().apply {
                        moveTo(cx, cy - size)
                        lineTo(cx - size * 0.9f, cy)
                        moveTo(cx, cy - size)
                        lineTo(cx + size * 0.9f, cy)
                        moveTo(cx, cy - size)
                        lineTo(cx, cy + size * 0.8f)
                        
                        // Action/Speed line beneath
                        moveTo(cx - size * 0.8f, cy + size * 1.3f)
                        lineTo(cx + size * 0.8f, cy + size * 1.3f)
                    }
                    canvas.drawPath(path, paint)
                }
                MenuButtonType.MINIMIZE -> {
                    if (isMinimized) {
                        // Maximize/Expand symbol: plus '+' style
                        val path = Path().apply {
                            moveTo(cx, cy - size)
                            lineTo(cx, cy + size)
                            moveTo(cx - size, cy)
                            lineTo(cx + size, cy)
                        }
                        canvas.drawPath(path, paint)
                    } else {
                        // Minimize/Shrink symbol: minus '-' style
                        val path = Path().apply {
                            moveTo(cx - size, cy)
                            lineTo(cx + size, cy)
                        }
                        canvas.drawPath(path, paint)
                    }
                }
                MenuButtonType.SHUTDOWN -> {
                    // Clean elegant 'X' close line
                    val path = Path().apply {
                        moveTo(cx - size, cy - size)
                        lineTo(cx + size, cy + size)
                        moveTo(cx + size, cy - size)
                        lineTo(cx - size, cy + size)
                    }
                    canvas.drawPath(path, paint)
                }
            }
        }
    }

    enum class StatsIconType {
        FPS, RAM, BATTERY, TEMPERATURE
    }

    private inner class StatsIconView(context: Context, val iconType: StatsIconType) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        var iconColor: Int = Color.WHITE
            set(value) {
                field = value
                invalidate()
            }

        var batteryLevelPercent: Int = 100
            set(value) {
                field = value
                invalidate()
            }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val density = resources.displayMetrics.density
            val sizeMetrics = getDimensionsForSize(prefsManager.overlaySize)
            val h = (sizeMetrics.textSizeSp * 1.05f * density).toInt()
            val w = when (iconType) {
                StatsIconType.BATTERY -> (h * 1.6f).toInt()
                StatsIconType.TEMPERATURE -> (h * 0.7f).toInt()
                StatsIconType.RAM -> h
                StatsIconType.FPS -> h
            }
            setMeasuredDimension(w, h)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val density = resources.displayMetrics.density
            val w = width.toFloat()
            val h = height.toFloat()
            paint.color = iconColor
            
            when (iconType) {
                StatsIconType.BATTERY -> {
                    val stroke = 1.2f * density
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = stroke
                    
                    val tipW = 3.5f * density
                    val padX = stroke / 2f
                    val padY = stroke / 2f
                    val bodyRight = w - tipW
                    val bodyBottom = h - padY
                    
                    val rx = 2f * density
                    canvas.drawRoundRect(padX, padY, bodyRight, bodyBottom, rx, rx, paint)
                    
                    paint.style = Paint.Style.FILL
                    val tipTop = h * 0.32f
                    val tipBottom = h * 0.68f
                    canvas.drawRect(bodyRight, tipTop, w, tipBottom, paint)
                    
                    val innerL = padX + stroke + (1.2f * density)
                    val innerR = bodyRight - stroke - (1.2f * density)
                    val innerT = padY + stroke + (1.0f * density)
                    val innerB = bodyBottom - stroke - (1.0f * density)
                    
                    val fillPercent = (batteryLevelPercent / 100f).coerceIn(0f, 1f)
                    val fillTo = innerL + (innerR - innerL) * fillPercent
                    canvas.drawRect(innerL, innerT, fillTo, innerB, paint)
                }
                StatsIconType.TEMPERATURE -> {
                    val stroke = 1.0f * density
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = stroke
                    
                    val cx = w / 2f
                    val bulbRadius = h * 0.22f
                    val cy = h - bulbRadius - stroke
                    
                    val stemWidth = h * 0.22f
                    val stemLeft = cx - stemWidth / 2f
                    val stemRight = cx + stemWidth / 2f
                    val stemTop = stroke + (1f * density)
                    
                    val path = Path().apply {
                        val rectF = android.graphics.RectF(cx - bulbRadius, cy - bulbRadius, cx + bulbRadius, cy + bulbRadius)
                        arcTo(rectF, 125f, 290f, true)
                        lineTo(stemLeft, stemTop + stemWidth / 2f)
                        val topRectF = android.graphics.RectF(stemLeft, stemTop, stemRight, stemTop + stemWidth)
                        arcTo(topRectF, 180f, 180f, false)
                        close()
                    }
                    canvas.drawPath(path, paint)
                    
                    paint.style = Paint.Style.FILL
                    canvas.drawCircle(cx, cy, bulbRadius * 0.45f, paint)
                    
                    paint.strokeWidth = stemWidth * 0.3f
                    paint.strokeCap = Paint.Cap.ROUND
                    canvas.drawLine(cx, cy, cx, stemTop + stemWidth * 1.2f, paint)
                }
                StatsIconType.RAM -> {
                    val stroke = 1.2f * density
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = stroke
                    
                    val size = Math.min(w, h)
                    val cx = w / 2f
                    val cy = h / 2f
                    val half = (size / 2f) - (2.5f * density)
                    
                    val left = cx - half
                    val right = cx + half
                    val top = cy - half
                    val bottom = cy + half
                    
                    canvas.drawRect(left, top, right, bottom, paint)
                    
                    paint.style = Paint.Style.FILL
                    val coreR = half * 0.45f
                    canvas.drawRect(cx - coreR, cy - coreR, cx + coreR, cy + coreR, paint)
                    
                    paint.strokeWidth = 1.2f * density
                    val pinLen = 2f * density
                    
                    canvas.drawLine(cx - half * 0.4f, top, cx - half * 0.4f, top - pinLen, paint)
                    canvas.drawLine(cx + half * 0.4f, top, cx + half * 0.4f, top - pinLen, paint)
                    
                    canvas.drawLine(cx - half * 0.4f, bottom, cx - half * 0.4f, bottom + pinLen, paint)
                    canvas.drawLine(cx + half * 0.4f, bottom, cx + half * 0.4f, bottom + pinLen, paint)
                    
                    canvas.drawLine(left, cy - half * 0.4f, left - pinLen, cy - half * 0.4f, paint)
                    canvas.drawLine(left, cy + half * 0.4f, left - pinLen, cy + half * 0.4f, paint)
                    
                    canvas.drawLine(right, cy - half * 0.4f, right + pinLen, cy - half * 0.4f, paint)
                    canvas.drawLine(right, cy + half * 0.4f, right + pinLen, cy + half * 0.4f, paint)
                }
                StatsIconType.FPS -> {
                    val stroke = 1.2f * density
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = stroke
                    
                    val cx = w / 2f
                    val cy = h / 2f
                    val r = Math.min(w, h) / 2f - stroke
                    
                    val rectF = android.graphics.RectF(cx - r, cy - r, cx + r, cy + r)
                    canvas.drawArc(rectF, 140f, 260f, false, paint)
                    
                    paint.strokeWidth = 1.5f * density
                    paint.style = Paint.Style.STROKE
                    paint.strokeCap = Paint.Cap.ROUND
                    
                    canvas.drawLine(cx, cy, cx + r * 0.65f, cy - r * 0.65f, paint)
                }
            }
        }
    }

    private fun createMiniMenuButton(type: MenuButtonType, onClick: () -> Unit): MenuIconButton {
        val density = resources.displayMetrics.density
        return MenuIconButton(this, type, isMinimizedMode).apply {
            // Nice touch margins
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                leftMargin = (5 * density).toInt()
                rightMargin = (5 * density).toInt()
            }
            setOnClickListener {
                onClick()
            }
        }
    }

    private fun toggleMiniMenu() {
        isMenuExpanded = !isMenuExpanded
        handler.post {
            menuContainer?.visibility = if (isMenuExpanded) View.VISIBLE else View.GONE
            // Highlight container border when menu is open
            overlayView?.let { updateOverlayStyle(it) }
        }
    }

    private fun applyMinimizedToggle() {
        handler.post {
            val showRam = prefsManager.showRam && !isMinimizedMode
            val showBattery = prefsManager.showBattery && !isMinimizedMode
            val showTemp = prefsManager.showTemp && !isMinimizedMode

            fpsIconView?.visibility = if (prefsManager.showFps) View.VISIBLE else View.GONE
            ramIconView?.visibility = if (showRam) View.VISIBLE else View.GONE
            batteryIconView?.visibility = if (showBattery) View.VISIBLE else View.GONE
            tempIconView?.visibility = if (showTemp) View.VISIBLE else View.GONE

            ramTextView?.visibility = if (showRam) View.VISIBLE else View.GONE
            batteryTextView?.visibility = if (showBattery) View.VISIBLE else View.GONE
            tempTextView?.visibility = if (showTemp) View.VISIBLE else View.GONE

            dividerFpsRam?.visibility = if (prefsManager.showFps && showRam) View.VISIBLE else View.GONE
            dividerRamBattery?.visibility = if ((prefsManager.showFps || showRam) && showBattery) View.VISIBLE else View.GONE
            dividerBatteryTemp?.visibility = if ((prefsManager.showFps || showRam || showBattery) && showTemp) View.VISIBLE else View.GONE

            // Re-render menu toggle button state next time it is displayed
            val btnMin = menuContainer?.getChildAt(2) as? MenuIconButton
            btnMin?.isMinimized = isMinimizedMode
            btnMin?.invalidate()

            overlayView?.let { updateOverlayStyle(it) }
        }
    }

    private fun setupDragTouchListener(params: WindowManager.LayoutParams) {
        overlayView?.setOnTouchListener(object : View.OnTouchListener {
            private var initialX = 0
            private var initialY = 0
            private var initialTouchX = 0f
            private var initialTouchY = 0f
            private var startTime = 0L

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                // Allows buttons in overlay to receive standard clicks properly
                if (isMenuExpanded && event.x > (statsContainer?.width ?: 0)) {
                    // Let the default touch system handle child clicks if inside menu area
                    v.onTouchEvent(event)
                }

                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x
                        initialY = params.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        startTime = System.currentTimeMillis()
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val deltaX = event.rawX - initialTouchX
                        val deltaY = event.rawY - initialTouchY
                        params.x = initialX + deltaX.toInt()
                        params.y = initialY + deltaY.toInt()
                        try {
                            windowManager.updateViewLayout(overlayView, params)
                        } catch (e: Exception) {
                            // Suppress errors during rotation or system interruptions
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        val deltaX = event.rawX - initialTouchX
                        val deltaY = event.rawY - initialTouchY
                        val duration = System.currentTimeMillis() - startTime
                        
                        // Treat as tap click if we barely moved and lifted in under 300ms
                        if (Math.abs(deltaX) < 15 && Math.abs(deltaY) < 15 && duration < 300) {
                            // Check if click was inside stats area (prevent eating button hits)
                            if (event.x < (statsContainer?.width ?: 0)) {
                                toggleMiniMenu()
                            } else if (!isMenuExpanded) {
                                toggleMiniMenu()
                            }
                        }
                        return true
                    }
                }
                return false
            }
        })
    }

    private fun getThemeColorHex(): Int {
        return when (prefsManager.overlayColor) {
            "CYAN" -> 0xFF22D3EE.toInt()
            "VIOLET" -> 0xFFD0BCFF.toInt()
            "GREEN" -> 0xFF34D399.toInt()
            "RED" -> 0xFFF87171.toInt()
            "ORANGE" -> 0xFFFB923C.toInt()
            else -> 0xFF22D3EE.toInt()
        }
    }

    private fun updateOverlayStyle(layout: LinearLayout) {
        val colorHex = getThemeColorHex()
        val sizeMetrics = getDimensionsForSize(prefsManager.overlaySize)
        val alphaVal = (prefsManager.transparency * 255).toInt().coerceIn(0, 255)
        
        // Dark premium gaming background (solid black or high opacity dark blue)
        val backgroundColor = Color.argb(alphaVal, 10, 10, 15)

        // Highlight border neon green or cyan when menu is expanded as interactive status indicator
        val strokeColor = if (isMenuExpanded) {
            0xFFFFD700.toInt() // Gold glow while configuring
        } else {
            colorHex
        }
        
        val shape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = sizeMetrics.radiusPx
            setColor(backgroundColor)
            setStroke(sizeMetrics.strokeWidth, strokeColor)
        }
        layout.background = shape
    }

    // Dynamic metrics helper
    private fun updateFpsDisplay() {
        val fps = currentFps
        val colorHex = getThemeColorHex()

        handler.post {
            val c = if (fps < 30) {
                Color.parseColor("#EF4444") // Emergency red
            } else if (fps < 50) {
                Color.parseColor("#F59E0B") // Thermal drop alert
            } else {
                colorHex
            }
            fpsIconView?.iconColor = c
            fpsTextView?.apply {
                text = "$fps FPS"
                setTextColor(c)
            }
            
            val showRam = prefsManager.showRam && !isMinimizedMode
            val showBattery = prefsManager.showBattery && !isMinimizedMode
            val showTemp = prefsManager.showTemp && !isMinimizedMode

            dividerFpsRam?.visibility = if (prefsManager.showFps && showRam) View.VISIBLE else View.GONE
            dividerRamBattery?.visibility = if ((prefsManager.showFps || showRam) && showBattery) View.VISIBLE else View.GONE
            dividerBatteryTemp?.visibility = if ((prefsManager.showFps || showRam || showBattery) && showTemp) View.VISIBLE else View.GONE
        }
    }

    private fun updateRamUsage() {
        val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val memoryInfo = android.app.ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        
        val total = memoryInfo.totalMem.toDouble()
        val available = memoryInfo.availMem.toDouble()
        val percent = (((total - available) / total) * 100).toInt().coerceIn(0, 100)
        
        currentRamPercentage = percent

        handler.post {
            val c = if (percent > 85) {
                Color.parseColor("#EF4444") 
            } else {
                Color.WHITE
            }
            ramIconView?.iconColor = c
            ramTextView?.apply {
                text = if (isRu()) "ОЗУ: $percent%" else "RAM: $percent%"
                setTextColor(c)
            }
            
            val showRam = prefsManager.showRam && !isMinimizedMode
            val showBattery = prefsManager.showBattery && !isMinimizedMode
            val showTemp = prefsManager.showTemp && !isMinimizedMode

            dividerFpsRam?.visibility = if (prefsManager.showFps && showRam) View.VISIBLE else View.GONE
            dividerRamBattery?.visibility = if ((prefsManager.showFps || showRam) && showBattery) View.VISIBLE else View.GONE
            dividerBatteryTemp?.visibility = if ((prefsManager.showFps || showRam || showBattery) && showTemp) View.VISIBLE else View.GONE
        }
    }

    private fun updateBatteryAndTemperature() {
        var batteryPct = 100
        var tempVal = 0.0f
        try {
            val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val batteryStatus = registerReceiver(null, filter)
            
            // 1. Get Battery percentage
            val level = batteryStatus?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = batteryStatus?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            if (level >= 0 && scale > 0) {
                batteryPct = (level * 100 / scale.toFloat()).toInt()
            }
            
            // 2. Get Battery temperature
            val rawTemp = batteryStatus?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
            tempVal = rawTemp / 10f
        } catch (e: Exception) {
            e.printStackTrace()
        }
        
        currentBatteryLevel = batteryPct
        currentTemp = tempVal

        handler.post {
            // Update Battery
            val bColor = if (batteryPct <= 15) {
                Color.parseColor("#EF4444") // Alert emergency red
            } else if (batteryPct <= 30) {
                Color.parseColor("#FB923C") // Battery warning orange
            } else {
                Color.parseColor("#10B981") // Battery healthy neon green
            }
            batteryIconView?.batteryLevelPercent = batteryPct
            batteryIconView?.iconColor = bColor
            batteryTextView?.apply {
                text = "$batteryPct%"
                setTextColor(bColor)
            }
            
            // Update Temperature
            val df = DecimalFormat("#.#")
            val formattedTemp = df.format(tempVal)
            val tColor = if (tempVal > 42.0f) {
                Color.parseColor("#EF4444") 
            } else if (tempVal > 38.0f) {
                Color.parseColor("#FB923C") 
            } else {
                Color.parseColor("#38BDF8")
            }
            tempIconView?.iconColor = tColor
            tempTextView?.apply {
                text = "${formattedTemp}°C"
                setTextColor(tColor)
            }
            
            val showRam = prefsManager.showRam && !isMinimizedMode
            val showBattery = prefsManager.showBattery && !isMinimizedMode
            val showTemp = prefsManager.showTemp && !isMinimizedMode

            dividerRamBattery?.visibility = if ((prefsManager.showFps || showRam) && showBattery) View.VISIBLE else View.GONE
            dividerBatteryTemp?.visibility = if ((prefsManager.showFps || showRam || showBattery) && showTemp) View.VISIBLE else View.GONE
        }
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        if (key == "language") {
            updateRamUsage()
        }
        handler.post {
            val sizeMetrics = getDimensionsForSize(prefsManager.overlaySize)
            
            val showRam = prefsManager.showRam && !isMinimizedMode
            val showBattery = prefsManager.showBattery && !isMinimizedMode
            val showTemp = prefsManager.showTemp && !isMinimizedMode

            val density = resources.displayMetrics.density
            val iconSizePx = (sizeMetrics.textSizeSp * 1.35f * density).toInt()
            
            logoImageView?.apply {
                layoutParams = (layoutParams as LinearLayout.LayoutParams).apply {
                    width = iconSizePx
                    height = iconSizePx
                    setMargins(0, 0, sizeMetrics.margin, 0)
                }
            }

            fpsIconView?.apply {
                visibility = if (prefsManager.showFps) View.VISIBLE else View.GONE
                requestLayout()
                invalidate()
            }

            fpsTextView?.apply {
                textSize = sizeMetrics.textSizeSp
                visibility = if (prefsManager.showFps) View.VISIBLE else View.GONE
            }
            
            ramIconView?.apply {
                visibility = if (showRam) View.VISIBLE else View.GONE
                requestLayout()
                invalidate()
            }

            ramTextView?.apply {
                textSize = sizeMetrics.textSizeSp
                visibility = if (showRam) View.VISIBLE else View.GONE
            }

            batteryIconView?.apply {
                visibility = if (showBattery) View.VISIBLE else View.GONE
                requestLayout()
                invalidate()
            }

            batteryTextView?.apply {
                textSize = sizeMetrics.textSizeSp
                visibility = if (showBattery) View.VISIBLE else View.GONE
            }
            
            tempIconView?.apply {
                visibility = if (showTemp) View.VISIBLE else View.GONE
                requestLayout()
                invalidate()
            }

            tempTextView?.apply {
                textSize = sizeMetrics.textSizeSp
                visibility = if (showTemp) View.VISIBLE else View.GONE
            }

            dividerFpsRam?.apply {
                layoutParams = (layoutParams as LinearLayout.LayoutParams).apply {
                    width = sizeMetrics.dividerWidth
                    height = sizeMetrics.dividerHeight
                    setMargins(sizeMetrics.margin, 0, sizeMetrics.margin, 0)
                }
                visibility = if (prefsManager.showFps && showRam) View.VISIBLE else View.GONE
            }

            dividerRamBattery?.apply {
                layoutParams = (layoutParams as LinearLayout.LayoutParams).apply {
                    width = sizeMetrics.dividerWidth
                    height = sizeMetrics.dividerHeight
                    setMargins(sizeMetrics.margin, 0, sizeMetrics.margin, 0)
                }
                visibility = if ((prefsManager.showFps || showRam) && showBattery) View.VISIBLE else View.GONE
            }

            dividerBatteryTemp?.apply {
                layoutParams = (layoutParams as LinearLayout.LayoutParams).apply {
                    width = sizeMetrics.dividerWidth
                    height = sizeMetrics.dividerHeight
                    setMargins(sizeMetrics.margin, 0, sizeMetrics.margin, 0)
                }
                visibility = if ((prefsManager.showFps || showRam || showBattery) && showTemp) View.VISIBLE else View.GONE
            }

            // Sync menu buttons sizes too
            menuContainer?.let {
                for (i in 1 until it.childCount) {
                    val btn = it.getChildAt(i) as? MenuIconButton
                    btn?.apply {
                        requestLayout()
                        invalidate()
                    }
                }
            }

            overlayView?.apply {
                val pX = sizeMetrics.paddingX
                val pY = sizeMetrics.paddingY
                setPadding(pX, pY, pX, pY)
                updateOverlayStyle(this)
            }
        }
    }

    class SizeMetrics(
        val paddingX: Int,
        val paddingY: Int,
        val margin: Int,
        val textSizeSp: Float,
        val dividerWidth: Int,
        val dividerHeight: Int,
        val radiusPx: Float,
        val strokeWidth: Int
    )

    private fun getDimensionsForSize(size: String): SizeMetrics {
        val density = resources.displayMetrics.density
        return when (size) {
            "SMALL" -> SizeMetrics(
                paddingX = (8 * density).toInt(),
                paddingY = (5 * density).toInt(),
                margin = (6 * density).toInt(),
                textSizeSp = 12f,
                dividerWidth = (1 * density).toInt(),
                dividerHeight = (12 * density).toInt(),
                radiusPx = 8 * density,
                strokeWidth = (1.5 * density).toInt()
            )
            "LARGE" -> SizeMetrics(
                paddingX = (18 * density).toInt(),
                paddingY = (11 * density).toInt(),
                margin = (12 * density).toInt(),
                textSizeSp = 17f,
                dividerWidth = (2 * density).toInt(),
                dividerHeight = (18 * density).toInt(),
                radiusPx = 16 * density,
                strokeWidth = (2.5 * density).toInt()
            )
            else -> SizeMetrics( // MEDIUM
                paddingX = (13 * density).toInt(),
                paddingY = (8 * density).toInt(),
                margin = (9 * density).toInt(),
                textSizeSp = 14f,
                dividerWidth = (1.5 * density).toInt(),
                dividerHeight = (15 * density).toInt(),
                radiusPx = 12 * density,
                strokeWidth = (2 * density).toInt()
            )
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        isServiceRunning = false
        getSharedPreferences("gaming_fps_prefs", Context.MODE_PRIVATE)
            .unregisterOnSharedPreferenceChangeListener(this)
        
        handler.removeCallbacksAndMessages(null)
        
        if (overlayView != null) {
            try {
                windowManager.removeView(overlayView)
            } catch (e: Exception) {
                // Ignore if not present
            }
        }
    }
}
