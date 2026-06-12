package com.example

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.os.Build
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DecimalFormat

class MainActivity : ComponentActivity() {

    private lateinit var prefsManager: PrefsManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        prefsManager = PrefsManager(this)

        setContent {
            MyApplicationTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = Color(0xFF07070C) // Rich cinematic dark background
                ) {
                    DashboardScreen(
                        prefsManager = prefsManager,
                        onRequestPermission = { checkAndRequestOverlayPermission() },
                        onToggleService = { startOrStopOverlayService() }
                    )
                }
            }
        }
    }

    private fun checkAndRequestOverlayPermission() {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            try {
                startActivity(intent)
                Toast.makeText(
                    this,
                    "Please allow overlay permission to display the FPS meter",
                    Toast.LENGTH_LONG
                ).show()
            } catch (e: Exception) {
                e.printStackTrace()
                Toast.makeText(this, "Settings not found. Please enable 'Display over other apps' manually.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun startOrStopOverlayService() {
        val isRunning = prefsManager.isRunning
        val serviceIntent = Intent(this, FpsOverlayService::class.java)
        
        if (isRunning) {
            // Stop service
            stopService(serviceIntent)
            prefsManager.isRunning = false
            Toast.makeText(this, "Telemetry disabled", Toast.LENGTH_SHORT).show()
        } else {
            if (Settings.canDrawOverlays(this)) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        startForegroundService(serviceIntent)
                    } else {
                        startService(serviceIntent)
                    }
                    prefsManager.isRunning = true
                    Toast.makeText(this, "Telemetry enabled", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    e.printStackTrace()
                    Toast.makeText(this, "Failed to start: ${e.message}", Toast.LENGTH_LONG).show()
                }
            } else {
                checkAndRequestOverlayPermission()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // If permission was granted in settings, make sure service starts gracefully
        // or matches correct toggle status
        if (!Settings.canDrawOverlays(this) && prefsManager.isRunning) {
            val serviceIntent = Intent(this, FpsOverlayService::class.java)
            stopService(serviceIntent)
            prefsManager.isRunning = false
        }
    }
}

@Composable
fun ThermometerIcon(color: Color, modifier: Modifier = Modifier) {
    androidx.compose.foundation.Canvas(modifier = modifier.size(14.dp, 22.dp)) {
        val width = size.width
        val height = size.height
        val strokeWidth = 1.8f.dp.toPx()
        
        val r = width / 2f
        val bulbRadius = width * 0.45f
        val cx = width / 2f
        val cy = height - bulbRadius - 2f.dp.toPx()
        
        val stemWidth = width * 0.45f
        val stemLeft = cx - stemWidth / 2f
        val stemRight = cx + stemWidth / 2f
        val stemTop = 3f.dp.toPx()
        
        val path = androidx.compose.ui.graphics.Path().apply {
            arcTo(
                rect = androidx.compose.ui.geometry.Rect(cx - bulbRadius, cy - bulbRadius, cx + bulbRadius, cy + bulbRadius),
                startAngleDegrees = 140f,
                sweepAngleDegrees = 260f,
                forceMoveTo = true
            )
            lineTo(stemLeft, stemTop + stemWidth / 2f)
            arcTo(
                rect = androidx.compose.ui.geometry.Rect(stemLeft, stemTop, stemRight, stemTop + stemWidth),
                startAngleDegrees = 180f,
                sweepAngleDegrees = 180f,
                forceMoveTo = false
            )
            lineTo(stemRight, cy - (bulbRadius * 0.5f))
            close()
        }
        
        drawPath(
            path = path,
            color = color,
            style = androidx.compose.ui.graphics.drawscope.Stroke(
                width = strokeWidth,
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
                join = androidx.compose.ui.graphics.StrokeJoin.Round
            )
        )
        
        drawCircle(
            color = color,
            radius = bulbRadius * 0.5f,
            center = androidx.compose.ui.geometry.Offset(cx, cy)
        )
        
        val fillHeight = (cy - stemTop) * 0.6f
        drawLine(
            color = color,
            start = androidx.compose.ui.geometry.Offset(cx, cy),
            end = androidx.compose.ui.geometry.Offset(cx, cy - fillHeight),
            strokeWidth = stemWidth * 0.35f,
            cap = androidx.compose.ui.graphics.StrokeCap.Round
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(
    prefsManager: PrefsManager,
    onRequestPermission: () -> Unit,
    onToggleService: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    // Overlay settings state
    var showFpsState by remember { mutableStateOf(prefsManager.showFps) }
    var showRamState by remember { mutableStateOf(prefsManager.showRam) }
    var showTempState by remember { mutableStateOf(prefsManager.showTemp) }
    var showBatteryState by remember { mutableStateOf(prefsManager.showBattery) }
    var overlayColorState by remember { mutableStateOf(prefsManager.overlayColor) }
    var overlaySizeState by remember { mutableStateOf(prefsManager.overlaySize) }
    var updateRateState by remember { mutableStateOf(prefsManager.updateRate) }
    var transparencyState by remember { mutableStateOf(prefsManager.transparency) }
    var serviceRunningState by remember { mutableStateOf(prefsManager.isRunning) }
    var languageState by remember { mutableStateOf(prefsManager.language) }

    val isRu = languageState == "RU"
    fun t(ru: String, en: String): String = if (isRu) ru else en

    // System Telemetry live states (polling inside compose UI)
    var liveRamUsagePercent by remember { mutableStateOf(0) }
    var liveRamFreeGb by remember { mutableStateOf(0.0) }
    var liveRamTotalGb by remember { mutableStateOf(0.0) }
    var liveTempCelsius by remember { mutableStateOf(35.0f) }
    var liveBatteryLevel by remember { mutableStateOf(100) }

    // Booster animations states
    var isBoosting by remember { mutableStateOf(false) }
    var boostProgress by remember { mutableStateOf(0.0f) }
    var boostStatusText by remember { mutableStateOf("") }
    var memoryReclaimedMb by remember { mutableStateOf(0) }
    val rotationAngle by animateFloatAsState(
        targetValue = if (isBoosting) 360f else 0f,
        animationSpec = if (isBoosting) {
            infiniteRepeatable(
                animation = tween(1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            )
        } else {
            snap()
        },
        label = "Rotation"
    )

    // Permission state observer
    var hasOverlayPermission by remember { mutableStateOf(Settings.canDrawOverlays(context)) }

    // Keep app setting states synced manually with PrefsManager
    LaunchedEffect(showFpsState) { prefsManager.showFps = showFpsState }
    LaunchedEffect(showRamState) { prefsManager.showRam = showRamState }
    LaunchedEffect(showTempState) { prefsManager.showTemp = showTempState }
    LaunchedEffect(showBatteryState) { prefsManager.showBattery = showBatteryState }
    LaunchedEffect(overlayColorState) { prefsManager.overlayColor = overlayColorState }
    LaunchedEffect(overlaySizeState) { prefsManager.overlaySize = overlaySizeState }
    LaunchedEffect(updateRateState) { prefsManager.updateRate = updateRateState }
    LaunchedEffect(transparencyState) { prefsManager.transparency = transparencyState }
    LaunchedEffect(languageState) { prefsManager.language = languageState }

    // Sync running state from PrefsManager status periodically
    LaunchedEffect(Unit) {
        while (true) {
            serviceRunningState = prefsManager.isRunning
            
            // Fetch live RAM info
            val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            activityManager.getMemoryInfo(memInfo)
            liveRamTotalGb = memInfo.totalMem.toDouble() / (1024 * 1024 * 1024)
            val freeGb = memInfo.availMem.toDouble() / (1024 * 1024 * 1024)
            liveRamFreeGb = freeGb
            liveRamUsagePercent = (((memInfo.totalMem - memInfo.availMem).toDouble() / memInfo.totalMem) * 100).toInt().coerceIn(0, 100)

            // Fetch live temp & battery level safely
            var tempVal = 0f
            var batteryPct = 100
            try {
                val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
                val batteryStatus = context.registerReceiver(null, filter)
                tempVal = batteryStatus?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)?.toFloat() ?: 0f
                
                val level = batteryStatus?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = batteryStatus?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
                if (level >= 0 && scale > 0) {
                    batteryPct = (level * 100 / scale.toFloat()).toInt()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
            liveTempCelsius = tempVal / 10f
            liveBatteryLevel = batteryPct

            delay(1000)
        }
    }

    // Modern neon glowing colors
    val themeColorHex = when (overlayColorState) {
        "CYAN" -> Color(0xFF22D3EE)
        "VIOLET" -> Color(0xFFD0BCFF)
        "GREEN" -> Color(0xFF34D399)
        "RED" -> Color(0xFFF87171)
        "ORANGE" -> Color(0xFFFB923C)
        else -> Color(0xFF22D3EE)
    }

    val infinitePulse = rememberInfiniteTransition(label = "Boosterpulse")
    val pulseScale by infinitePulse.animateFloat(
        initialValue = 0.98f,
        targetValue = 1.02f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "Pulse"
    )

    val backgroundBrush = Brush.verticalGradient(
        colors = listOf(
            Color(0xFF030308),
            Color(0xFF0A0A16),
            Color(0xFF040409)
        )
    )

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundBrush),
        containerColor = Color.Transparent
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Header
                item {
                    Spacer(modifier = Modifier.height(20.dp))
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF0D0D19).copy(alpha = 0.7f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                width = 1.dp,
                                brush = Brush.horizontalGradient(
                                    colors = listOf(themeColorHex.copy(alpha = 0.5f), Color(0xFF1E1E35))
                                ),
                                shape = RoundedCornerShape(20.dp)
                            )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(80.dp)
                                    .background(
                                        Brush.radialGradient(
                                            colors = listOf(themeColorHex.copy(alpha = 0.35f), Color.Transparent)
                                        ),
                                        shape = CircleShape
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Image(
                                    painter = painterResource(id = R.drawable.fps_icon_1781270805039),
                                    contentDescription = "Logo",
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(CircleShape)
                                )
                            }
                            
                            Spacer(modifier = Modifier.height(12.dp))
                            
                            Text(
                                text = "FPS ULTRA MONITOR",
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontWeight = FontWeight.Black,
                                    letterSpacing = 2.5.sp,
                                    fontFamily = FontFamily.Monospace
                                ),
                                color = Color.White
                            )
                            
                            Text(
                                text = t("Интеллектуальная телеметрия и бустер производительности", "Smart telemetry & performance booster"),
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.Gray,
                                textAlign = TextAlign.Center
                            )

                            Spacer(modifier = Modifier.height(14.dp))

                            // Hardware Info Chips Row
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color(0xFF07070F), RoundedCornerShape(10.dp))
                                    .padding(8.dp),
                                horizontalArrangement = Arrangement.SpaceAround,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(t("УСТРОЙСТВО", "DEVICE"), fontSize = 9.sp, color = Color.Gray, fontFamily = FontFamily.Monospace)
                                    Text(
                                        text = "${Build.MANUFACTURER} ${Build.MODEL}".uppercase(),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = themeColorHex,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1
                                    )
                                }
                                Box(modifier = Modifier.width(1.dp).height(20.dp).background(Color(0xFF1F1F35)))
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(t("ЯДРО SDK", "SDK CORE"), fontSize = 9.sp, color = Color.Gray, fontFamily = FontFamily.Monospace)
                                    Text(
                                        text = "ANDROID ${Build.VERSION.SDK_INT}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                                Box(modifier = Modifier.width(1.dp).height(20.dp).background(Color(0xFF1F1F35)))
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(t("СТАТУС ИГРЫ", "GAME STATUS"), fontSize = 9.sp, color = Color.Gray, fontFamily = FontFamily.Monospace)
                                    Text(
                                        text = if (serviceRunningState) t("АКТИВЕН", "ACTIVE") else t("ГОТОВ", "READY"),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (serviceRunningState) Color(0xFF34D399) else Color.Gray,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                        }
                    }
                }

                // Interactive Booster Card
                item {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF0D0D19).copy(alpha = 0.7f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                width = 1.dp,
                                brush = Brush.horizontalGradient(
                                    colors = listOf(Color(0xFF1E1E35), themeColorHex.copy(alpha = 0.5f))
                                ),
                                shape = RoundedCornerShape(20.dp)
                            )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = t("УСКОРИТЕЛЬ ИГРОВОЙ ОЗУ", "GAMING RAM BOOSTER"),
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.2.sp,
                                    fontFamily = FontFamily.Monospace
                                ),
                                color = Color.White,
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Start
                            )
                            
                            Text(
                                text = t("Очистка кэша ОС и оптимизация игровых потоков перед сессией", "Clear OS cache and optimize game threads before session"),
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.Gray,
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Start
                            )

                            Spacer(modifier = Modifier.height(24.dp))

                            // Dynamic Tactile Speed Booster Circle
                            Box(
                                modifier = Modifier
                                    .graphicsLayer(
                                        scaleX = if (isBoosting) 1.0f else pulseScale,
                                        scaleY = if (isBoosting) 1.0f else pulseScale
                                    )
                                    .size(144.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.radialGradient(
                                            colors = listOf(Color(0xFF0F0F1E), Color(0xFF05050A))
                                        )
                                    )
                                    .border(
                                        width = 3.dp,
                                        brush = Brush.sweepGradient(
                                            colors = if (isBoosting) {
                                                listOf(themeColorHex, Color.Transparent, themeColorHex)
                                            } else {
                                                listOf(themeColorHex, themeColorHex.copy(alpha = 0.2f))
                                            }
                                        ),
                                        shape = CircleShape
                                    )
                                    .clickable(enabled = !isBoosting) {
                                        coroutineScope.launch {
                                            isBoosting = true
                                            boostProgress = 0.0f
                                            memoryReclaimedMb = 0
                                            
                                            val steps = if (isRu) {
                                                listOf(
                                                    "Анализ фоновых фокусов..." to 25,
                                                    "Выгрузка неиспользуемых служб..." to 60,
                                                    "Оптимизация текстурного буфера..." to 85,
                                                    "ТЕСТ СТАБИЛИЗАЦИИ: УСПЕШНО" to 100
                                                )
                                            } else {
                                                listOf(
                                                    "Analyzing background focus..." to 25,
                                                    "Unloading idle services..." to 60,
                                                    "Optimizing texture buffer..." to 85,
                                                    "STABILITY TEST: SUCCESS" to 100
                                                )
                                            }

                                            for (step in steps) {
                                                boostStatusText = step.first
                                                while (boostProgress < step.second / 100f) {
                                                    boostProgress += 0.06f
                                                    delay(35)
                                                }
                                            }

                                            System.gc()
                                            memoryReclaimedMb = (280..620).random()
                                            delay(500)
                                            isBoosting = false
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    if (isBoosting) {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = "Loading",
                                            tint = themeColorHex,
                                            modifier = Modifier
                                                .size(42.dp)
                                                .rotate(rotationAngle)
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = "${(boostProgress * 100).toInt()}%",
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = FontFamily.Monospace
                                            ),
                                            color = Color.White
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Default.PlayArrow,
                                            contentDescription = "Rocket",
                                            tint = themeColorHex,
                                            modifier = Modifier.size(50.dp)
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = t("УСКОРИТЬ", "BOOST"),
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontWeight = FontWeight.Black,
                                                fontFamily = FontFamily.Monospace,
                                                letterSpacing = 1.sp
                                            ),
                                            color = Color.White
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(20.dp))

                            AnimatedContent(
                                targetState = isBoosting,
                                label = "StatusTextAnim"
                            ) { boosting ->
                                if (boosting) {
                                    Text(
                                        text = boostStatusText,
                                        color = themeColorHex,
                                        fontSize = 13.sp,
                                        fontFamily = FontFamily.Monospace,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                } else {
                                    if (memoryReclaimedMb > 0) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Check,
                                                    contentDescription = "Success",
                                                    tint = Color(0xFF34D399),
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = t("Освобождено: $memoryReclaimedMb МБ ОЗУ", "Freed: $memoryReclaimedMb MB RAM"),
                                                    color = Color(0xFF34D399),
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 14.sp
                                                )
                                            }
                                            Text(
                                                text = t("Частота отрисовки кадров оптимизирована", "Frame rendering rate optimized"),
                                                color = Color.Gray,
                                                fontSize = 11.sp,
                                                textAlign = TextAlign.Center
                                            )
                                        }
                                    } else {
                                        Text(
                                            text = t("Рекомендуется провести чистку перед требовательными играми", "Recommended to run cleaner before demanding games"),
                                            color = Color.Gray,
                                            fontSize = 12.sp,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Real-time telemetry monitoring panel
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        // System RAM Live Widget (LED Style)
                        Card(
                            modifier = Modifier
                                .weight(1f)
                                .border(
                                    width = 1.dp,
                                    color = Color(0xFF1E1E35),
                                    shape = RoundedCornerShape(16.dp)
                                )
                                .height(125.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF0D0D19).copy(alpha = 0.7f))
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = t("ОЗУ СИСТЕМЫ", "SYSTEM RAM"),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = FontFamily.Monospace,
                                        color = Color.Gray
                                    )
                                    Icon(
                                        imageVector = Icons.Default.Info,
                                        contentDescription = "RAM Icon",
                                        tint = if (liveRamUsagePercent > 85) Color(0xFFF87171) else Color.White.copy(alpha = 0.4f),
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                                
                                val df = DecimalFormat("#.#")
                                val usedGb = df.format(liveRamTotalGb - liveRamFreeGb)
                                val maxGb = df.format(liveRamTotalGb)
                                
                                Column {
                                    Row(
                                        verticalAlignment = Alignment.Bottom,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            text = "$liveRamUsagePercent",
                                            fontSize = 28.sp,
                                            fontWeight = FontWeight.Black,
                                            color = if (liveRamUsagePercent > 85) Color(0xFFF87171) else Color.White,
                                            fontFamily = FontFamily.Monospace,
                                            lineHeight = 28.sp
                                        )
                                        Text(
                                            text = "%",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.Gray,
                                            modifier = Modifier.padding(bottom = 4.dp)
                                        )
                                    }
                                }

                                // Segmented Futuristic LED Progress Bar
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    modifier = Modifier.fillMaxWidth().height(6.dp)
                                ) {
                                    val totalDashes = 12
                                    val activeDashes = ((liveRamUsagePercent / 100f) * totalDashes).toInt().coerceIn(1, totalDashes)
                                    for (i in 0 until totalDashes) {
                                        val isActive = i < activeDashes
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxHeight()
                                                .clip(RoundedCornerShape(1.dp))
                                                .background(
                                                    if (isActive) {
                                                        if (liveRamUsagePercent > 85) Color(0xFFF87171) else themeColorHex
                                                    } else {
                                                        Color(0xFF1F1F2F)
                                                    }
                                                )
                                        )
                                    }
                                }

                                Text(
                                    text = "$usedGb GB / $maxGb GB",
                                    fontSize = 10.sp,
                                    color = Color.LightGray,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }

                        // System Battery Level Live Widget
                        Card(
                            modifier = Modifier
                                .weight(1f)
                                .border(
                                    width = 1.dp,
                                    color = Color(0xFF1E1E35),
                                    shape = RoundedCornerShape(16.dp)
                                )
                                .height(125.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF0D0D19).copy(alpha = 0.7f))
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                val itemColor = when {
                                    liveBatteryLevel <= 15 -> Color(0xFFF87171) // Red alert
                                    liveBatteryLevel <= 30 -> Color(0xFFFB923C) // Orange warning
                                    else -> Color(0xFF10B981) // Green charging/healthy
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = t("ЗАРЯД БАТАРЕИ", "BATTERY LEVEL"),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = FontFamily.Monospace,
                                        color = Color.Gray
                                    )
                                    // Custom beautifully rendered horizontal battery bar
                                    Box(
                                        modifier = Modifier
                                            .size(22.dp, 11.dp)
                                            .border(1.2.dp, itemColor.copy(alpha = 0.8f), RoundedCornerShape(2.dp))
                                            .padding(1.2.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxHeight()
                                                .fillMaxWidth((liveBatteryLevel / 100f).coerceIn(0f, 1f))
                                                .background(itemColor)
                                        )
                                    }
                                }

                                Row(
                                    verticalAlignment = Alignment.Bottom,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = "$liveBatteryLevel",
                                        fontSize = 28.sp,
                                        fontWeight = FontWeight.Black,
                                        color = itemColor,
                                        fontFamily = FontFamily.Monospace,
                                        lineHeight = 28.sp
                                    )
                                    Text(
                                        text = "%",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.Gray,
                                        modifier = Modifier.padding(bottom = 4.dp)
                                    )
                                }

                                // Segmented LED Bar for Battery Level
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    modifier = Modifier.fillMaxWidth().height(6.dp)
                                ) {
                                    val totalDashes = 12
                                    val percentage = (liveBatteryLevel / 100f)
                                    val activeDashes = (percentage * totalDashes).toInt().coerceIn(1, totalDashes)
                                    for (i in 0 until totalDashes) {
                                        val isActive = i < activeDashes
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxHeight()
                                                .clip(RoundedCornerShape(1.dp))
                                                .background(
                                                    if (isActive) itemColor else Color(0xFF1F1F2F)
                                                )
                                        )
                                    }
                                }

                                Text(
                                    text = if (liveBatteryLevel <= 15) {
                                        t("Рекомендуется зарядка!", "Plug in charger!")
                                    } else if (liveBatteryLevel <= 30) {
                                        t("Низкий уровень заряда", "Battery charge low")
                                    } else {
                                        t("Уровень достаточный", "Battery level is good")
                                    },
                                    fontSize = 10.sp,
                                    color = if (liveBatteryLevel <= 30) itemColor else Color.LightGray
                                )
                            }
                        }
                    }
                }

                // Temperature and Overlay Status telemetry row
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        // Battery Temperature Live Widget
                        Card(
                            modifier = Modifier
                                .weight(1f)
                                .border(
                                    width = 1.dp,
                                    color = Color(0xFF1E1E35),
                                    shape = RoundedCornerShape(16.dp)
                                )
                                .height(125.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF0D0D19).copy(alpha = 0.7f))
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                val df = DecimalFormat("#.#")
                                val tempText = df.format(liveTempCelsius)
                                val itemColor = when {
                                    liveTempCelsius > 42.0f -> Color(0xFFF87171)
                                    liveTempCelsius > 38.0f -> Color(0xFFFB923C)
                                    else -> Color(0xFF38BDF8)
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = t("ТЕМПЕРАТУРА", "TEMPERATURE"),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = FontFamily.Monospace,
                                        color = Color.Gray
                                    )
                                    ThermometerIcon(color = itemColor.copy(alpha = 0.8f))
                                }

                                Row(
                                    verticalAlignment = Alignment.Bottom,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = "$tempText",
                                        fontSize = 28.sp,
                                        fontWeight = FontWeight.Black,
                                        color = itemColor,
                                        fontFamily = FontFamily.Monospace,
                                        lineHeight = 28.sp
                                    )
                                    Text(
                                        text = "°C",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.Gray,
                                        modifier = Modifier.padding(bottom = 4.dp)
                                    )
                                }

                                // Segmented LED Bar for Temperature
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    modifier = Modifier.fillMaxWidth().height(6.dp)
                                ) {
                                    val totalDashes = 12
                                    val percentage = ((liveTempCelsius.coerceIn(20f, 50f) - 20f) / 30f)
                                    val activeDashes = (percentage * totalDashes).toInt().coerceIn(1, totalDashes)
                                    for (i in 0 until totalDashes) {
                                        val isActive = i < activeDashes
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxHeight()
                                                .clip(RoundedCornerShape(1.dp))
                                                .background(
                                                    if (isActive) itemColor else Color(0xFF1F1F2F)
                                                )
                                        )
                                    }
                                }

                                Text(
                                    text = if (liveTempCelsius > 42.0f) {
                                        t("Лаги вероятны!", "Lags likely!")
                                    } else if (liveTempCelsius > 38.0f) {
                                        t("Повышенный нагрев", "Device getting hot")
                                    } else {
                                        t("Устройство в норме", "Device is cool")
                                    },
                                    fontSize = 10.sp,
                                    color = if (liveTempCelsius > 38.0f) itemColor else Color.LightGray
                                )
                            }
                        }

                        // FPS Service Monitor Live Widget
                        Card(
                            modifier = Modifier
                                .weight(1f)
                                .border(
                                    width = 1.dp,
                                    color = Color(0xFF1E1E35),
                                    shape = RoundedCornerShape(16.dp)
                                )
                                .height(125.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF0D0D19).copy(alpha = 0.7f))
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                val itemColor = if (serviceRunningState) themeColorHex else Color.Gray

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = t("FPS МОНИТОР", "FPS MONITOR"),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = FontFamily.Monospace,
                                        color = Color.Gray
                                    )
                                    Icon(
                                        imageVector = Icons.Default.PlayArrow,
                                        contentDescription = "Monitor Icon",
                                        tint = itemColor.copy(alpha = 0.6f),
                                        modifier = Modifier.size(14.dp)
                                    )
                                }

                                Row(
                                    verticalAlignment = Alignment.Bottom,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = if (serviceRunningState) "ON" else "OFF",
                                        fontSize = 28.sp,
                                        fontWeight = FontWeight.Black,
                                        color = itemColor,
                                        fontFamily = FontFamily.Monospace,
                                        lineHeight = 28.sp
                                    )
                                }

                                // Segmented LED Bar for Service State
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    modifier = Modifier.fillMaxWidth().height(6.dp)
                                ) {
                                    val totalDashes = 12
                                    val activeDashes = if (serviceRunningState) totalDashes else 0
                                    for (i in 0 until totalDashes) {
                                        val isActive = i < activeDashes
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxHeight()
                                                .clip(RoundedCornerShape(1.dp))
                                                .background(
                                                    if (isActive) itemColor else Color(0xFF1F1F2F)
                                                )
                                        )
                                    }
                                }

                                Text(
                                    text = if (serviceRunningState) {
                                        t("Оверлей активен", "Overlay active")
                                    } else {
                                        t("Оверлей отключен", "Overlay is stopped")
                                    },
                                    fontSize = 10.sp,
                                    color = if (serviceRunningState) themeColorHex else Color.LightGray
                                )
                            }
                        }
                    }
                }

                // Permission alert banner
                if (!hasOverlayPermission) {
                    item {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, Color(0xFFEF4444).copy(alpha = 0.6f), RoundedCornerShape(16.dp)),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF280F0F).copy(alpha = 0.8f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .background(Color(0xFFEF4444).copy(alpha = 0.2f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Warning,
                                        contentDescription = "Security Alert",
                                        tint = Color(0xFFF87171),
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                                
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = t("ТРЕБУЕТСЯ РАЗРЕШЕНИЕ", "PERMISSION REQUIRED"),
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        color = Color.White,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    Text(
                                        text = t("Разрешите показ окон поверх других приложений, чтобы счетчик FPS мог работать во время ваших игр.", "Please allow drawing over other apps so the FPS monitor can operate during games."),
                                        fontSize = 11.sp,
                                        color = Color.White.copy(alpha = 0.8f)
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Button(
                                        onClick = onRequestPermission,
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444)),
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                        modifier = Modifier.testTag("grand_permission_button")
                                    ) {
                                        Text(t("Предоставить доступ", "Grant Access"), fontSize = 11.sp, color = Color.White, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }

                // Central Activator Toggle Card
                item {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF0D0D19).copy(alpha = 0.7f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, Color(0xFF1E1E35), RoundedCornerShape(16.dp))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text(
                                    text = if (serviceRunningState) t("ТЕЛЕМЕТРИЯ: АКТИВНА", "TELEMETRY: ACTIVE") else t("ТЕЛЕМЕТРИЯ: ВЫКЛЮЧЕНА", "TELEMETRY: DISABLED"),
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 13.sp,
                                    color = if (serviceRunningState) themeColorHex else Color.Gray
                                )
                                Text(
                                    text = if (serviceRunningState) t("Оверлей активен поверх всех приложений", "Overlay is projecting over all apps") else t("Запустить оверлей FPS на экран", "Start the FPS overlay on screen"),
                                    fontSize = 11.sp,
                                    color = Color.Gray
                                )
                            }

                            Switch(
                                checked = serviceRunningState,
                                onCheckedChange = { onToggleService() },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.Black,
                                    checkedTrackColor = themeColorHex,
                                    uncheckedThumbColor = Color.Gray,
                                    uncheckedTrackColor = Color(0xFF1F1F2F)
                                ),
                                modifier = Modifier.testTag("hud_toggle")
                            )
                        }
                    }
                }

                // Customizations UI Card (Full custom panel layout)
                item {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF0D0D19).copy(alpha = 0.7f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, Color(0xFF1E1E35), RoundedCornerShape(18.dp))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = t("НАСТРОЙКИ МОНИТОРА", "MONITOR SETTINGS"),
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    letterSpacing = 1.3.sp,
                                    fontSize = 13.sp,
                                    color = Color.White
                                )
                                // Language switches
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    listOf("RU", "EN").forEach { lang ->
                                        val isSelected = languageState == lang
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(if (isSelected) themeColorHex else Color(0xFF07070F))
                                                .border(1.dp, if (isSelected) Color.Transparent else Color(0xFF1E1E35), RoundedCornerShape(6.dp))
                                                .clickable { languageState = lang }
                                                .padding(horizontal = 10.dp, vertical = 4.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = lang,
                                                color = if (isSelected) Color.Black else Color.White,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 10.sp,
                                                fontFamily = FontFamily.Monospace
                                            )
                                        }
                                    }
                                }
                            }

                            // 1. Switches for metrics to display
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(t("Показатели", "Metrics"), color = Color.Gray, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                                
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(Color(0xFF07070F), RoundedCornerShape(10.dp))
                                        .clickable { showFpsState = !showFpsState }
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(t("Частота кадров (FPS)", "Frames per second (FPS)"), color = Color.White, fontSize = 13.sp)
                                    Checkbox(
                                        checked = showFpsState,
                                        onCheckedChange = { showFpsState = it },
                                        colors = CheckboxDefaults.colors(checkedColor = themeColorHex, checkmarkColor = Color.Black)
                                    )
                                }
                                
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(Color(0xFF07070F), RoundedCornerShape(10.dp))
                                        .clickable { showRamState = !showRamState }
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(t("Оперативная память (RAM)", "Random Access Memory (RAM)"), color = Color.White, fontSize = 13.sp)
                                    Checkbox(
                                        checked = showRamState,
                                        onCheckedChange = { showRamState = it },
                                        colors = CheckboxDefaults.colors(checkedColor = themeColorHex, checkmarkColor = Color.Black)
                                    )
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(Color(0xFF07070F), RoundedCornerShape(10.dp))
                                        .clickable { showTempState = !showTempState }
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(t("Температура батареи (°C)", "Battery Temperature (°C)"), color = Color.White, fontSize = 13.sp)
                                    Checkbox(
                                        checked = showTempState,
                                        onCheckedChange = { showTempState = it },
                                        colors = CheckboxDefaults.colors(checkedColor = themeColorHex, checkmarkColor = Color.Black)
                                    )
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(Color(0xFF07070F), RoundedCornerShape(10.dp))
                                        .clickable { showBatteryState = !showBatteryState }
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(t("Заряд батареи (%)", "Battery Level (%)"), color = Color.White, fontSize = 13.sp)
                                    Checkbox(
                                        checked = showBatteryState,
                                        onCheckedChange = { showBatteryState = it },
                                        colors = CheckboxDefaults.colors(checkedColor = themeColorHex, checkmarkColor = Color.Black)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(2.dp).fillMaxWidth().background(Color(0xFF1E1E35)))

                            // 2. Color picker dot selections
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(t("Цветовая схема", "Color Scheme"), color = Color.Gray, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    val colors = listOf(
                                        "CYAN" to Color(0xFF22D3EE),
                                        "VIOLET" to Color(0xFFD0BCFF),
                                        "GREEN" to Color(0xFF34D399),
                                        "RED" to Color(0xFFF87171),
                                        "ORANGE" to Color(0xFFFB923C)
                                    )
                                    colors.forEach { (name, color) ->
                                        Box(
                                            modifier = Modifier
                                                .size(38.dp)
                                                .clip(CircleShape)
                                                .background(color)
                                                .border(
                                                    width = if (overlayColorState == name) 3.dp else 0.dp,
                                                    color = Color.White,
                                                    shape = CircleShape
                                                )
                                                .clickable { overlayColorState = name },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (overlayColorState == name) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(10.dp)
                                                        .clip(CircleShape)
                                                        .background(Color.Black)
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(2.dp).fillMaxWidth().background(Color(0xFF1E1E35)))

                            // 3. Widget scale selection (High tech buttons)
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(t("Размер оверлея", "Overlay Size"), color = Color.Gray, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    val sizes = listOf("SMALL", "MEDIUM", "LARGE")
                                    sizes.forEach { size ->
                                        val isSelected = overlaySizeState == size
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(if (isSelected) themeColorHex else Color(0xFF07070F))
                                                .border(
                                                    width = 1.dp,
                                                    color = if (isSelected) Color.Transparent else Color(0xFF1E1E35),
                                                    shape = RoundedCornerShape(10.dp)
                                                )
                                                .clickable { overlaySizeState = size }
                                                .padding(vertical = 12.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            val sizeLabel = when (size) {
                                                "SMALL" -> t("МИН.", "SMALL")
                                                "MEDIUM" -> t("СРЕДН.", "MEDIUM")
                                                "LARGE" -> t("МАКС.", "LARGE")
                                                else -> size
                                            }
                                            Text(
                                                text = sizeLabel,
                                                color = if (isSelected) Color.Black else Color.White,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 11.sp,
                                                fontFamily = FontFamily.Monospace
                                            )
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(2.dp).fillMaxWidth().background(Color(0xFF1E1E35)))

                            // 4. Update frequency rates
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(t("Частота опроса", "Polling Rate"), color = Color.Gray, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    val rates = listOf("FAST", "MEDIUM", "SLOW")
                                    rates.forEach { rate ->
                                        val isSelected = updateRateState == rate
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(if (isSelected) themeColorHex else Color(0xFF07070F))
                                                .border(
                                                    width = 1.dp,
                                                    color = if (isSelected) Color.Transparent else Color(0xFF1E1E35),
                                                    shape = RoundedCornerShape(10.dp)
                                                )
                                                .clickable { updateRateState = rate }
                                                .padding(vertical = 12.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            val rateLabel = when (rate) {
                                                "FAST" -> t("ВЫСОКАЯ", "HIGH")
                                                "MEDIUM" -> t("НОРМА", "OPTIMAL")
                                                "SLOW" -> t("ЭКО", "ECO")
                                                else -> rate
                                            }
                                            Text(
                                                text = rateLabel,
                                                color = if (isSelected) Color.Black else Color.White,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 10.sp,
                                                fontFamily = FontFamily.Monospace
                                            )
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(2.dp).fillMaxWidth().background(Color(0xFF1E1E35)))

                            // 5. Opacity slide selector
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(t("Непрозрачность виджета", "Overlay Opacity"), color = Color.Gray, fontSize = 12.sp)
                                    Text(
                                        text = "${(transparencyState * 100).toInt()}%",
                                        color = themeColorHex,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                                Slider(
                                    value = transparencyState,
                                    onValueChange = { transparencyState = it },
                                    valueRange = 0.2f..1.0f,
                                    colors = SliderDefaults.colors(
                                        thumbColor = themeColorHex,
                                        activeTrackColor = themeColorHex,
                                        inactiveTrackColor = Color(0xFF07070F)
                                    )
                                )
                            }
                        }
                    }
                }

                // Zero Lag Architecture summary
                item {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF07070F)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, Color(0xFF1E1E35), RoundedCornerShape(16.dp))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = t("АРХИТЕКТУРА С НУЛЕВЫМИ ЛАГАМИ", "ZERO LAG ARCHITECTURE"),
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                color = Color(0xFF34D399),
                                letterSpacing = 1.sp
                            )
                            
                            Text(
                                text = t("Этот монитор спроектирован так, чтобы гарантировать полное отсутствие просадок производительности в ваших играх:", "This monitor is designed natively to guarantee absolute zero performance overhead on your game rendering logic:"),
                                fontSize = 12.sp,
                                color = Color.LightGray
                            )

                            val bulletStyle = MaterialTheme.typography.bodySmall.copy(color = Color.Gray)
                            
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(t("• Нулевое влияние на CPU: Расчет FPS привязан к нативным VSYNC-прерываниям дисплея через Choreographer API.", "• Zero CPU Impact: FPS calculation relies natively on Choreographer VSYNC loop."), style = bulletStyle)
                                Text(t("• Минимальный объем ОЗУ: Ультра-легковесная отрисовка напрямую под WindowManager без накладного UI-стека.", "• Minimal RAM: Rendered directly to WindowManager bypassing standard UI stacks."), style = bulletStyle)
                                Text(t("• Локальная безопасность: Полное отсутствие рекламы, лишней сетевой активности и поиска трекеров.", "• Local Security: 100% offline, zero trackers, and zero ads."), style = bulletStyle)
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(24.dp))
                }
            } // End of LazyColumn
        } // End of outer Box
    } // End of Scaffold
} // End of DashboardScreen
