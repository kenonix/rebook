package com.rebook.app.ui.reader

import android.annotation.SuppressLint
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.telephony.TelephonyManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Hides the distracting Android system status bar while reading (EPUB & PDF) and restores it
 * automatically when navigating back to the library. Swiping from the top edge transiently reveals
 * system bars when needed.
 */
@Composable
fun ReaderImmersiveStatusBarEffect() {
    val context = LocalContext.current
    val view = LocalView.current

    DisposableEffect(context, view) {
        val window = (context as? Activity)?.window
        val controller = if (window != null) WindowCompat.getInsetsController(window, view) else null
        controller?.apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.statusBars())
        }
        onDispose {
            controller?.show(WindowInsetsCompat.Type.statusBars())
        }
    }
}

private enum class SignalKind { WIFI, CELLULAR, NONE }

private data class SignalSnapshot(
    val kind: SignalKind,
    val level: Int // 0..4
)

/**
 * Ultra-minimal distraction-free top reader status bar split cleanly across left & right edges:
 * - Left:  Date & Time (e.g. "12/11 (금)  16:17")
 * - Right: Signal strength bars + Battery percentage
 */
@Composable
fun ReaderMiniStatusBar(
    textColor: Color,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val layoutDir = LocalLayoutDirection.current
    val cutout = WindowInsets.displayCutout.asPaddingValues()
    val safeStart = maxOf(16.dp, cutout.calculateLeftPadding(layoutDir) + 8.dp)
    val safeEnd = maxOf(16.dp, cutout.calculateRightPadding(layoutDir) + 8.dp)

    val dateTimeFormat = remember {
        SimpleDateFormat("M/d (E)  HH:mm", Locale.getDefault())
    }
    var dateTimeText by remember { mutableStateOf(dateTimeFormat.format(Date())) }
    var batteryPct by remember { mutableIntStateOf(readBatteryLevel(context).first) }
    var isCharging by remember { mutableStateOf(readBatteryLevel(context).second) }
    var signal by remember { mutableStateOf(readSignalSnapshot(context)) }

    // Live broadcast listeners for time tick & battery changes
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_TIME_TICK,
                    Intent.ACTION_TIME_CHANGED,
                    Intent.ACTION_DATE_CHANGED -> {
                        dateTimeText = dateTimeFormat.format(Date())
                    }
                    Intent.ACTION_BATTERY_CHANGED -> {
                        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                        if (level >= 0) {
                            batteryPct = ((level * 100f) / scale).toInt().coerceIn(0, 100)
                        }
                        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                        isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                            status == BatteryManager.BATTERY_STATUS_FULL
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        }
        runCatching { context.registerReceiver(receiver, filter) }
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    // Periodic lightweight refresh for signal strength & time fallback
    LaunchedEffect(context) {
        while (true) {
            dateTimeText = dateTimeFormat.format(Date())
            signal = readSignalSnapshot(context)
            val (pct, chg) = readBatteryLevel(context)
            if (pct >= 0) {
                batteryPct = pct
                isCharging = chg
            }
            delay(15_000L)
        }
    }

    val tint = textColor.copy(alpha = 0.78f)
    val style = TextStyle(
        color = tint,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        fontFeatureSettings = "tnum"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = safeStart, end = safeEnd, top = 4.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left: Date & Time
        Text(
            text = dateTimeText,
            style = style,
            maxLines = 1
        )

        // Right: Signal Strength + Battery Percentage
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                SignalBarsIcon(
                    level = signal.level,
                    activeColor = tint,
                    inactiveColor = tint.copy(alpha = 0.24f)
                )
                val netLabel = when (signal.kind) {
                    SignalKind.WIFI -> "W"
                    SignalKind.CELLULAR -> "M"
                    SignalKind.NONE -> "×"
                }
                Text(
                    text = netLabel,
                    style = style.copy(fontSize = 9.5.sp),
                    maxLines = 1
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                MiniBatteryIcon(
                    percent = batteryPct,
                    color = tint
                )
                Text(
                    text = if (isCharging) "⚡${batteryPct}%" else "${batteryPct}%",
                    style = style,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun SignalBarsIcon(
    level: Int,
    activeColor: Color,
    inactiveColor: Color
) {
    Canvas(modifier = Modifier.size(width = 14.dp, height = 10.dp)) {
        val bars = 4
        val gap = size.width * 0.12f
        val barW = (size.width - gap * (bars - 1)) / bars
        for (i in 0 until bars) {
            val hFrac = (i + 1) / bars.toFloat()
            val barH = size.height * (0.28f + 0.72f * hFrac)
            val x = i * (barW + gap)
            val y = size.height - barH
            drawRoundRect(
                color = if (i < level) activeColor else inactiveColor,
                topLeft = Offset(x, y),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barW * 0.35f, barW * 0.35f)
            )
        }
    }
}

@Composable
private fun MiniBatteryIcon(
    percent: Int,
    color: Color
) {
    Canvas(modifier = Modifier.size(width = 17.dp, height = 9.dp)) {
        val tipW = size.width * 0.11f
        val bodyW = size.width - tipW - 1.2f
        val strokePx = 1.2f
        drawRoundRect(
            color = color,
            topLeft = Offset(0f, 0f),
            size = Size(bodyW, size.height),
            cornerRadius = CornerRadius(2.2f, 2.2f),
            style = Stroke(width = strokePx)
        )
        // Positive terminal nub
        val tipH = size.height * 0.44f
        drawRoundRect(
            color = color,
            topLeft = Offset(bodyW + 0.8f, (size.height - tipH) / 2f),
            size = Size(tipW, tipH),
            cornerRadius = CornerRadius(1.2f, 1.2f)
        )
        // Inner charge fill
        val pad = strokePx + 1.1f
        val innerMaxW = (bodyW - pad * 2f).coerceAtLeast(0f)
        val innerH = (size.height - pad * 2f).coerceAtLeast(0f)
        val fillW = innerMaxW * (percent.coerceIn(0, 100) / 100f)
        if (fillW > 0.5f) {
            drawRoundRect(
                color = color,
                topLeft = Offset(pad, pad),
                size = Size(fillW, innerH),
                cornerRadius = CornerRadius(1.2f, 1.2f)
            )
        }
    }
}

private fun readBatteryLevel(context: Context): Pair<Int, Boolean> {
    return runCatching {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (intent != null) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val pct = if (level >= 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else 100
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            pct to charging
        } else {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.coerceIn(0, 100) ?: 100
            pct to false
        }
    }.getOrDefault(100 to false)
}

@Suppress("DEPRECATION")
@SuppressLint("MissingPermission")
private fun readSignalSnapshot(context: Context): SignalSnapshot {
    return runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return SignalSnapshot(SignalKind.NONE, 0)
        val activeNet = cm.activeNetwork ?: return SignalSnapshot(SignalKind.NONE, 0)
        val caps = cm.getNetworkCapabilities(activeNet) ?: return SignalSnapshot(SignalKind.NONE, 0)

        when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> {
                val rssi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    caps.signalStrength != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED
                ) {
                    caps.signalStrength
                } else {
                    val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                    wm?.connectionInfo?.rssi ?: -100
                }
                val level = WifiManager.calculateSignalLevel(rssi, 5).coerceIn(0, 4)
                SignalSnapshot(SignalKind.WIFI, level)
            }
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> {
                val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
                val level = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    tm?.signalStrength?.level?.coerceIn(0, 4) ?: 3
                } else {
                    3
                }
                SignalSnapshot(SignalKind.CELLULAR, level)
            }
            else -> SignalSnapshot(SignalKind.NONE, 0)
        }
    }.getOrDefault(SignalSnapshot(SignalKind.NONE, 0))
}
