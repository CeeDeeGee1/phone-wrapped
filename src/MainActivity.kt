package com.dgbloom.phonewrapped

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

val BG = Color(0xFF080714)
val Ink = Color(0xFFF4F1FF)
val Mute = Color(0xFF9A94C4)
val Line = Color(0xFF2A2650)
val Pink = Color(0xFFFF2E93)
val Cyan = Color(0xFF19F0FF)
val Violet = Color(0xFF9B6BFF)
val Lime = Color(0xFFC6FF3D)

data class AppUse(val label: String, val pkg: String, val ms: Long)

data class Stats(
    val totalMs: Long,
    val apps: List<AppUse>,
    val busyDayLabel: String,
    val busyDayMs: Long,
    val lateDays: Int,
    val latestLate: String,
    val unlocks: Int,
    val days: Int,
)

fun hasAccess(ctx: Context): Boolean {
    val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
    @Suppress("DEPRECATION")
    val mode = ops.checkOpNoThrow(
        AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName
    )
    return mode == AppOpsManager.MODE_ALLOWED
}

fun appLabel(ctx: Context, pkg: String): String = try {
    val pm = ctx.packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
} catch (e: Exception) {
    pkg.substringAfterLast('.')
}

@Suppress("DEPRECATION")
fun loadStats(ctx: Context): Stats? {
    val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    val now = System.currentTimeMillis()
    val dayMs = 24L * 3600 * 1000
    val events = usm.queryEvents(now - 30 * dayMs, now)
    val e = UsageEvents.Event()
    val cal = Calendar.getInstance()

    fun midnight(t: Long): Long {
        cal.timeInMillis = t
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    val started = HashMap<String, Long>()
    val perApp = HashMap<String, Long>()
    val perDay = HashMap<Long, Long>()
    val lateDays = HashSet<Long>()
    var latestLateMin = -1
    var unlocks = 0
    var total = 0L
    var first = now

    while (events.hasNextEvent()) {
        events.getNextEvent(e)
        if (e.timeStamp < first) first = e.timeStamp
        if (e.eventType == 18) { // keyguard hidden = phone unlocked
            unlocks++
            continue
        }
        val pkg = e.packageName ?: continue
        if (pkg == ctx.packageName || pkg == "com.android.systemui" ||
            pkg.contains("launcher")
        ) continue

        when (e.eventType) {
            UsageEvents.Event.MOVE_TO_FOREGROUND -> {
                started[pkg] = e.timeStamp
                cal.timeInMillis = e.timeStamp
                val h = cal.get(Calendar.HOUR_OF_DAY)
                if (h < 5) {
                    val m = h * 60 + cal.get(Calendar.MINUTE)
                    if (m > latestLateMin) latestLateMin = m
                    lateDays.add(midnight(e.timeStamp))
                }
            }
            UsageEvents.Event.MOVE_TO_BACKGROUND -> {
                val s = started.remove(pkg)
                if (s != null && e.timeStamp > s) {
                    val d = e.timeStamp - s
                    perApp[pkg] = (perApp[pkg] ?: 0L) + d
                    val day = midnight(s)
                    perDay[day] = (perDay[day] ?: 0L) + d
                    total += d
                }
            }
        }
    }
    if (total == 0L) return null

    val top = perApp.entries.sortedByDescending { it.value }.take(5)
        .map { AppUse(appLabel(ctx, it.key), it.key, it.value) }
    val busy = perDay.entries.maxByOrNull { it.value }!!
    val latest = if (latestLateMin < 0) "none" else {
        val h = latestLateMin / 60
        String.format("%d:%02d AM", if (h == 0) 12 else h, latestLateMin % 60)
    }
    val days = (((now - first) / dayMs).toInt() + 1).coerceIn(1, 30)
    return Stats(
        total, top,
        SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(busy.key)),
        busy.value, lateDays.size, latest, unlocks, days,
    )
}

fun hm(ms: Long): String {
    val min = ms / 60000
    return if (min >= 60) "${min / 60} h ${min % 60} m" else "$min m"
}

fun persona(s: Stats): String {
    val top = s.apps.first().pkg.lowercase()
    fun any(vararg k: String) = k.any { top.contains(it) }
    return when {
        s.lateDays * 100 / s.days >= 40 -> "The Night Owl Scroller"
        any("tiktok", "musically", "instagram", "facebook", "snapchat", "twitter", "reddit") -> "The Social Scroller"
        any("whatsapp", "telegram", "messag", "signal") -> "The Chat Champion"
        any("youtube", "netflix", "video", "spotify") -> "The Binge Watcher"
        any("chrome", "browser", "firefox") -> "The Tab Hoarder"
        else -> "The Balanced User"
    }
}

class MainActivity : ComponentActivity() {
    private var granted by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = 0xFF080714.toInt()
        window.navigationBarColor = 0xFF080714.toInt()
        setContent {
            WrappedApp(granted) {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }
        }
    }

    override fun onResume() {
        super.onResume()
        granted = hasAccess(this)
    }
}

@Composable
fun WrappedApp(granted: Boolean, onGrant: () -> Unit) {
    val ctx = LocalContext.current
    var stats by remember { mutableStateOf<Stats?>(null) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(granted) {
        if (granted) {
            stats = withContext(Dispatchers.Default) { loadStats(ctx) }
            loaded = true
        }
    }
    Box(Modifier.fillMaxSize().background(BG)) {
        val s = stats
        when {
            !granted -> Message(
                "Allow usage access",
                "Phone Wrapped reads how long you use each app. Everything stays on your phone. Open settings, tap Phone Wrapped, and switch on Permit usage access.",
                "Open settings", onGrant,
            )
            !loaded -> Message("Reading your usage", "One moment.", null, {})
            s == null -> Message(
                "Not enough data yet",
                "Use your phone a little, then open Phone Wrapped again.", null, {},
            )
            else -> Story(s)
        }
    }
}

@Composable
fun Message(title: String, body: String, button: String?, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(28.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Heading(title, Pink)
        Note(body)
        if (button != null) {
            Button(
                onClick = onClick,
                modifier = Modifier.padding(top = 26.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Pink, contentColor = BG),
            ) { Text(button, fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
fun Small(t: String) =
    Text(t, color = Mute, fontSize = 17.sp, modifier = Modifier.padding(bottom = 10.dp))

@Composable
fun Note(t: String) =
    Text(t, color = Mute, fontSize = 16.sp, lineHeight = 23.sp, modifier = Modifier.padding(top = 16.dp))

@Composable
fun UnitText(t: String) =
    Text(t, color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 12.dp))

@Composable
fun Heading(t: String, c: Color) =
    Text(
        t, color = Ink, fontSize = 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.Black,
        style = TextStyle(shadow = Shadow(color = c.copy(alpha = 0.5f), blurRadius = 30f)),
    )

@Composable
fun BigNum(t: String, c: Color) =
    Text(
        t, color = c, fontSize = 72.sp, lineHeight = 74.sp, fontWeight = FontWeight.Black,
        style = TextStyle(shadow = Shadow(color = c, blurRadius = 40f)),
    )

@Composable
fun CountBig(target: Int, c: Color) {
    var go by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { go = true }
    val v by animateIntAsState(if (go) target else 0, tween(1200), label = "count")
    BigNum(String.format("%,d", v), c)
}

@Composable
fun AppBar(name: String, ms: Long, frac: Float, c: Color) {
    var go by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { go = true }
    val w by animateFloatAsState(if (go) frac else 0f, tween(1000), label = "bar")
    Column(Modifier.padding(top = 16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(name, color = Ink, fontWeight = FontWeight.Medium)
            Text(hm(ms), color = Mute)
        }
        Box(
            Modifier.padding(top = 6.dp).fillMaxWidth().height(12.dp)
                .clip(RoundedCornerShape(6.dp)).background(Line)
        ) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(w).background(c))
        }
    }
}

@Composable
fun Story(s: Stats) {
    val n = 7
    var index by remember { mutableIntStateOf(0) }
    val accent = listOf(Pink, Cyan, Violet, Lime, Pink, Cyan, Violet)[index]
    val progress = remember(index) { Animatable(0f) }
    LaunchedEffect(index) {
        progress.animateTo(1f, tween(7000, easing = LinearEasing))
        if (index < n - 1) index++
    }

    Box(
        Modifier.fillMaxSize()
            .drawBehind {
                drawRect(
                    Brush.radialGradient(
                        listOf(accent.copy(alpha = 0.3f), Color.Transparent),
                        center = Offset(size.width, 0f), radius = size.width * 1.1f,
                    )
                )
            }
            .pointerInput(Unit) {
                detectTapGestures { off ->
                    if (off.x < size.width * 0.3f) {
                        if (index > 0) index--
                    } else if (index < n - 1) index++
                }
            }
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(top = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (k in 0 until n) {
                    Box(Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(2.dp)).background(Line)) {
                        val f = if (k < index) 1f else if (k == index) progress.value else 0f
                        Box(Modifier.fillMaxHeight().fillMaxWidth(f).background(accent))
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("PHONE WRAPPED", color = Ink, fontWeight = FontWeight.Black, fontSize = 13.sp)
                Text("So far", color = Mute, fontSize = 13.sp)
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().padding(bottom = 24.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                when (index) {
                    0 -> {
                        Small("Your phone, so far")
                        Heading("Here are your last ${s.days} days on screen.", accent)
                        Note("Tap to move through. This uses the history your phone still keeps.")
                    }
                    1 -> {
                        Small("Total screen time")
                        val hours = (s.totalMs / 3600000).toInt()
                        if (hours >= 1) {
                            CountBig(hours, accent); UnitText("hours")
                        } else {
                            CountBig((s.totalMs / 60000).toInt(), accent); UnitText("minutes")
                        }
                        Note("About ${hm(s.totalMs / s.days)} a day.")
                    }
                    2 -> {
                        Small("Your top apps")
                        Heading("${s.apps[0].label} took ${hm(s.apps[0].ms)}.", accent)
                        val colors = listOf(Pink, Cyan, Violet, Lime, Pink)
                        s.apps.forEachIndexed { i, a ->
                            AppBar(a.label, a.ms, a.ms.toFloat() / s.apps[0].ms, colors[i])
                        }
                    }
                    3 -> {
                        Small("Your busiest day")
                        BigNum(s.busyDayLabel, accent)
                        UnitText("${hm(s.busyDayMs)} on screen")
                    }
                    4 -> {
                        Small("After midnight")
                        CountBig(s.lateDays, accent)
                        UnitText("nights on your phone between midnight and 5 AM")
                        Note(
                            if (s.lateDays > 0) "Your latest scroll hit ${s.latestLate}."
                            else "No late-night scrolling at all."
                        )
                    }
                    5 -> {
                        Small("Phone pickups")
                        CountBig(s.unlocks, accent)
                        UnitText("times you unlocked it")
                        Note(
                            if (s.unlocks > 0) "About ${s.unlocks / s.days} a day."
                            else "Your phone does not report unlocks."
                        )
                    }
                    else -> {
                        Small("Your phone personality")
                        Heading(persona(s), accent)
                        val chips = listOf(
                            "Top app: ${s.apps[0].label}",
                            "${hm(s.totalMs / s.days)} a day",
                            "${s.lateDays} late nights",
                        )
                        Column(Modifier.padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            chips.forEach {
                                Text(
                                    it, color = Ink, fontWeight = FontWeight.Medium,
                                    modifier = Modifier
                                        .border(1.5.dp, accent, RoundedCornerShape(50))
                                        .padding(horizontal = 14.dp, vertical = 9.dp),
                                )
                            }
                        }
                        Button(
                            onClick = { index = 0 },
                            modifier = Modifier.padding(top = 26.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = BG),
                        ) { Text("Replay Wrapped", fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }
    }
}
