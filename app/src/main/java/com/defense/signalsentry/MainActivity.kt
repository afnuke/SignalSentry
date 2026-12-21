package com.defense.signalsentry

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * SignalSentry — IMSI-catcher anomaly watch (UI).
 *
 * V0.3 (Dec 12, 2026): the scan engine moved out of this Activity into
 * SentryEngine (see SentryEngine.kt for the full behavior spec and the
 * V0.1–V0.2.2 fix history). This Activity is now only the screen: it reads
 * the shared engine's state and forwards taps. SentryService drives the
 * same engine in the background while AUTO SCAN is on, so the watch — and
 * the notebook and history it writes — keeps going when the app is closed
 * (Bryan's ask while field-testing V0.2.2: store the data "before you
 * need it").
 *
 * V0.3.1 (Dec 12, 2026): Bryan's approved battery line now stands where
 * the app explains the watch — in the intro, and under the auto-scan
 * controls on the dashboard. The verdict and notebook-persistence fixes
 * live in SentryEngine (see its header).
 *
 * V0.3.3 (Dec 14, 2026): the guide bubbles land — a first-run stepped
 * sequence (watchman welcome / first session / how training works), the
 * standing "What's going on" bubble and one-time verdict bubbles on the
 * dashboard, a "How training works" page collecting all of it, and the
 * all-time scan counter beside the session count. The battery line is
 * reworded to Bryan's neutral form (spec, Dec 13): "it'll use battery…
 * let it work." All bubble state and copy live in SentryEngine /
 * GuideCopy; this file only renders them.
 *
 * V0.3.4 (Bryan's build note, Dec 19, 2026): the standing bubble's
 * rotating training tip renders only while training — tipText is now
 * nullable, null once the notebook is reliable (see SentryEngine's
 * currentTip()). Rendering only; nothing else on this screen changed.
 *
 * No ViewModel classes — the engine holds the state, as in Bryan's
 * original design; the AndroidViewModel constructor trap does not apply.
 *
 * Root: public Android telephony APIs only. Runs identically on rooted or
 * unrooted phones; no root features are required or assumed.
 * Nothing the app sees ever leaves the phone.
 */
class MainActivity : ComponentActivity() {

    private val engine: SentryEngine by lazy { SentryCore.engine(this) }

    // Screen state: intro overlay (replay), history view, the V0.3.3
    // "How training works" page, and the first-run guide sequence.
    private var showIntro by mutableStateOf(false)
    private var showHistory by mutableStateOf(false)
    private var showGuide by mutableStateOf(false)
    private var guideStep by mutableStateOf(0)
    private var introIsFirstRun = false
    private var guideIsFirstRun = false

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        if (permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
            engine.scanCellNetwork()
        } else {
            engine.onPermissionDenied()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("signalsentry", MODE_PRIVATE)
        introIsFirstRun = !prefs.getBoolean("intro_seen", false)
        // V0.3.3: the first launch under the guide shows the stepped
        // watchman sequence instead of the old static intro (which stays
        // available on replay). An upgraded install sees the sequence
        // once too — the trainer should meet the new teaching layer.
        guideIsFirstRun = !prefs.getBoolean("guide_seq_seen", false)
        showIntro = introIsFirstRun && !guideIsFirstRun

        setContent {
            when {
                guideIsFirstRun -> GuideSequenceScreen(
                    step = guideStep,
                    onNext = {
                        if (guideStep < 2) {
                            guideStep++
                        } else {
                            prefs.edit()
                                .putBoolean("guide_seq_seen", true)
                                .putBoolean("intro_seen", true)
                                .apply()
                            guideIsFirstRun = false
                            introIsFirstRun = false
                            checkAndRequestPermissions()
                        }
                    }
                )
                showIntro -> IntroScreen(
                    isFirstRun = introIsFirstRun,
                    onDismiss = {
                        if (introIsFirstRun) {
                            prefs.edit().putBoolean("intro_seen", true).apply()
                            introIsFirstRun = false
                            showIntro = false
                            checkAndRequestPermissions()
                        } else {
                            showIntro = false
                        }
                    }
                )
                showHistory -> HistoryScreen(
                    records = engine.historyRecords,
                    onBack = { showHistory = false }
                )
                showGuide -> GuideScreen(
                    onBack = { showGuide = false }
                )
                else -> DashboardScreen(
                    scanningFirst = engine.scanInProgress && engine.scanCount == 0,
                    scanInProgress = engine.scanInProgress,
                    status = engine.status,
                    threatReason = engine.threatReason,
                    statusMeaning = engine.statusMeaning,
                    isDowngradeThreat = engine.isDowngradeThreat,
                    towerId = engine.currentTowerId,
                    networkType = engine.networkType,
                    neighbors = engine.neighborCount,
                    scanCount = engine.scanCount,
                    allTimeScanCount = engine.totalScanCount,
                    standingText = engine.standingText(),
                    tipText = engine.currentTip(),
                    bubbleText = engine.activeBubble?.let { GuideCopy.textFor(it) },
                    onDismissBubble = { engine.dismissBubble() },
                    onOpenGuide = { showGuide = true },
                    servingIdentityState = engine.servingIdentityState,
                    baselineCount = engine.baselineCount,
                    autoScanOn = engine.autoScanOn,
                    autoIntervalSec = engine.autoIntervalSec,
                    autoCountdown = engine.autoCountdown,
                    lastScanTimeText = engine.lastScanTimeText,
                    onRefreshClick = { engine.scanCellNetwork() },
                    onToggleAutoScan = { applyAutoScan(!engine.autoScanOn) },
                    onSelectInterval = { engine.setAutoInterval(it) },
                    onOpenHistory = { showHistory = true },
                    onReplayIntro = { showIntro = true }
                )
            }
        }

        // On a first run the guide sequence goes first; the permission ask
        // follows it (the sequence's last step triggers the ask itself).
        if (!introIsFirstRun && !guideIsFirstRun) {
            checkAndRequestPermissions()
        }

        // Reattach to a background watch that is already running (e.g. the
        // app was reopened while the service kept scanning).
        if (engine.autoScanOn) {
            startWatchService()
        }
    }

    /**
     * The AUTO SCAN toggle is the one switch for both halves of the watch:
     * it flips the engine's timer and starts/stops the foreground service
     * that keeps that timer alive while the UI is closed.
     */
    private fun applyAutoScan(on: Boolean) {
        engine.setAutoScan(on)
        if (on) {
            startWatchService()
        } else {
            stopService(Intent(this, SentryService::class.java))
        }
    }

    private fun startWatchService() {
        try {
            ContextCompat.startForegroundService(
                this, Intent(this, SentryService::class.java)
            )
        } catch (e: Exception) {
            // A foreground-service start can be refused (e.g. permission
            // state changed). The engine's timer still runs while the app
            // is open; the dashboard stays honest about what it sees.
        }
    }

    private fun checkAndRequestPermissions() {
        val fineLocationGranted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (!fineLocationGranted) {
            val requested = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
            // V0.3: the background watch shows a persistent notification;
            // Android 13+ needs its own permission for that notification
            // to appear. Asked for alongside location, once.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requested.add(Manifest.permission.POST_NOTIFICATIONS)
            }
            requestPermissionLauncher.launch(requested.toTypedArray())
        } else {
            engine.scanCellNetwork()
        }
    }
}

@Composable
fun DashboardScreen(
    scanningFirst: Boolean,
    scanInProgress: Boolean,
    status: SentryStatus,
    threatReason: String,
    statusMeaning: String,
    isDowngradeThreat: Boolean,
    towerId: String,
    networkType: String,
    neighbors: Int,
    scanCount: Int,
    allTimeScanCount: Long,
    standingText: String,
    tipText: String?,
    bubbleText: String?,
    onDismissBubble: () -> Unit,
    onOpenGuide: () -> Unit,
    servingIdentityState: String,
    baselineCount: Int,
    autoScanOn: Boolean,
    autoIntervalSec: Int,
    autoCountdown: Int,
    lastScanTimeText: String,
    onRefreshClick: () -> Unit,
    onToggleAutoScan: () -> Unit,
    onSelectInterval: (Int) -> Unit,
    onOpenHistory: () -> Unit,
    onReplayIntro: () -> Unit
) {
    // V0.2.1: until the first FRESH scan of this session lands, the screen
    // says SCANNING — never a leftover verdict, never a guessed one.
    val backgroundColor = if (scanningFirst) {
        Color(0xFF37474F) // slate
    } else {
        when (status) {
            SentryStatus.THREAT -> Color(0xFFB71C1C) // dark red
            SentryStatus.WATCH -> Color(0xFF8D6E00) // dark amber
            SentryStatus.SECURE -> Color(0xFF1B5E20) // dark green
            SentryStatus.IDLE, SentryStatus.NO_PERMISSION -> Color(0xFF37474F) // slate
        }
    }
    val statusHeader = if (scanningFirst) {
        "SCANNING…"
    } else {
        when (status) {
            // Honest wording (Bryan-approved Dec 11): claim only what the phone
            // can prove. Red stays red.
            SentryStatus.THREAT -> if (isDowngradeThreat) "DOWNGRADE DETECTED" else "POSSIBLE ISOLATED TOWER"
            SentryStatus.WATCH -> "WATCH — UNCONFIRMED"
            SentryStatus.SECURE -> "CELLULAR BASELINE SECURE"
            SentryStatus.IDLE -> "NO SERVING CELL"
            SentryStatus.NO_PERMISSION -> "PERMISSION NEEDED"
        }
    }
    val statusGlyph = when {
        scanningFirst -> "📡"
        status == SentryStatus.THREAT -> "⚠️"
        status == SentryStatus.WATCH -> "👁️"
        else -> "🛡️"
    }
    val displayReason = if (scanningFirst) {
        "Asking the modem for a fresh look at your tower…"
    } else {
        threatReason
    }
    val displayMeaning = if (scanningFirst) {
        "What this means: the first check since you opened the app is still " +
            "running. This screen never shows a leftover verdict from last time."
    } else {
        statusMeaning
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundColor)
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(12.dp))

        Box(
            modifier = Modifier
                .size(110.dp)
                .background(Color.White.copy(alpha = 0.15f), shape = RoundedCornerShape(55.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = statusGlyph,
                fontSize = 50.sp
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        Text(
            text = statusHeader,
            color = Color.White,
            fontSize = 22.sp,
            fontWeight = FontWeight.Black
        )

        Text(
            text = displayReason,
            color = Color.White.copy(alpha = 0.85f),
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(top = 4.dp)
        )

        Text(
            text = displayMeaning,
            color = Color.White.copy(alpha = 0.75f),
            fontSize = 13.sp,
            modifier = Modifier.padding(top = 6.dp)
        )

        // V0.3.3 guide bubbles. A one-time verdict bubble (amber / red /
        // 2G / empty notebook) takes the top slot the first time its
        // verdict fires; below it, the standing "What's going on" bubble
        // always tells the current state in the watchman's voice, with
        // the session's rotating training tip (V0.3.4: the tip renders
        // only while training — tipText is null once the notebook is
        // reliable). The standing bubble is the only permanent one —
        // it carries no ×.
        if (bubbleText != null) {
            Spacer(modifier = Modifier.height(16.dp))
            GuideBubbleCard(
                text = bubbleText,
                dismissible = true,
                onDismiss = onDismissBubble
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        GuideBubbleCard(
            text = standingText,
            tip = tipText,
            dismissible = false,
            onDismiss = {}
        )

        Spacer(modifier = Modifier.height(26.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.White.copy(alpha = 0.12f), shape = RoundedCornerShape(16.dp))
                .padding(18.dp)
        ) {
            Text(
                "WHAT YOUR PHONE SEES",
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(14.dp))

            TelemetryRow(
                label = "Network Protocol:",
                value = networkType,
                caption = "the kind of signal your phone is using right now"
            )
            TelemetryRow(
                label = "Serving Tower ID:",
                value = towerId,
                caption = "the tower you're connected to — TAC is that tower's area code"
            )
            TelemetryRow(
                label = "Neighbor Nodes:",
                value = "$neighbors visible",
                caption = "other towers your phone can see — a real tower neighborhood has several"
            )
            TelemetryRow(
                label = "Scans This Session:",
                value = "$scanCount",
                caption = "checks run since you opened the app"
            )
            TelemetryRow(
                label = "Scans All Time:",
                value = "$allTimeScanCount",
                caption = "every check since the watch was first installed — the total never resets"
            )
            TelemetryRow(
                label = "Serving Tower:",
                value = servingIdentityState,
                caption = "whether this tower is already in the phone's notebook of known towers"
            )
            TelemetryRow(
                label = "Known Towers:",
                value = "$baselineCount",
                caption = "towers written in the notebook so far"
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = "Mode: Standard — public radio APIs only. Works the same rooted or unrooted; no root features are used.",
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 4.dp)
        )

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = "Baseline rule: a tower can't raise a red alert until it has been seen in an earlier session — the first runs build the baseline.",
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 4.dp)
        )

        Spacer(modifier = Modifier.height(24.dp))

        Button(
            onClick = onRefreshClick,
            colors = ButtonDefaults.buttonColors(containerColor = Color.White),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().height(50.dp)
        ) {
            Text(
                text = if (scanInProgress) "SCANNING…" else "REFRESH RADIO SCAN",
                color = Color.Black,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Button(
            onClick = onToggleAutoScan,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (autoScanOn) Color(0xFFFFD54F) else Color.White.copy(alpha = 0.85f)
            ),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().height(50.dp)
        ) {
            Text(
                text = if (autoScanOn) "AUTO SCAN: ON — NEXT IN ${autoCountdown}s" else "AUTO SCAN: OFF — TAP TO START",
                color = Color.Black,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Check every:",
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 13.sp,
                modifier = Modifier.padding(end = 8.dp)
            )
            listOf(15, 30, 60).forEach { seconds ->
                val selected = autoIntervalSec == seconds
                Button(
                    onClick = { onSelectInterval(seconds) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (selected) Color.White else Color.White.copy(alpha = 0.3f)
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.padding(horizontal = 3.dp)
                ) {
                    Text(
                        text = "${seconds}s",
                        color = if (selected) Color.Black else Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }
            }
        }

        Text(
            text = "Last scan: $lastScanTimeText",
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 6.dp)
        )

        Text(
            text = if (autoScanOn) {
                "Auto scan is on: SignalSentry keeps watching in the background — " +
                    "even when the app is closed — and stores every scan."
            } else {
                "With auto scan on, SignalSentry keeps watching in the background — " +
                    "even when the app is closed — and stores every scan."
            },
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 2.dp)
        )

        Text(
            text = "A good watch takes power — it'll use battery to do the job right. " +
                "Long watch ahead? Bring a battery pack and let it work.",
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 2.dp)
        )

        Spacer(modifier = Modifier.height(16.dp))

        Button(
            onClick = onOpenHistory,
            colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.85f)),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().height(50.dp)
        ) {
            Text(
                text = "VIEW SCAN HISTORY",
                color = Color.Black,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp
            )
        }

        TextButton(onClick = onOpenGuide) {
            Text(
                text = "How training works",
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 13.sp
            )
        }

        TextButton(onClick = onReplayIntro) {
            Text(
                text = "What is this app? (replay the intro)",
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 13.sp
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
fun TelemetryRow(label: String, value: String, caption: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, color = Color.White.copy(alpha = 0.9f), fontSize = 13.sp)
            Text(
                text = caption,
                color = Color.White.copy(alpha = 0.55f),
                fontSize = 10.sp,
                modifier = Modifier.padding(end = 10.dp)
            )
        }
        Text(text = value, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    }
}

@Composable
fun IntroScreen(isFirstRun: Boolean, onDismiss: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF263238))
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(24.dp))

        Text(text = "🛡️", fontSize = 54.sp)

        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = "SIGNALSENTRY",
            color = Color.White,
            fontSize = 24.sp,
            fontWeight = FontWeight.Black
        )
        Text(
            text = "A watchman for your phone's tower.",
            color = Color.White.copy(alpha = 0.8f),
            fontSize = 14.sp,
            modifier = Modifier.padding(top = 4.dp)
        )

        Spacer(modifier = Modifier.height(24.dp))

        IntroLine("Your phone is always talking to a cell tower. This app watches that tower.")
        IntroLine(
            "It looks for two tricks: a FAKE TOWER (called an IMSI catcher) that pretends " +
                "to be a real one so phones connect to it, and a forced drop down to old, unsafe 2G."
        )
        IntroLine("🟢 GREEN — normal. Your tower has other towers around it, like houses on a real street.")
        IntroLine("🟡 AMBER — watch. Something is unclear. That is not proof of a problem.")
        IntroLine(
            "🔴 RED — possible isolated tower: a tower standing all alone that we've never " +
                "seen before. It can be a fake tower — or just fringe signal. Stay aware."
        )
        IntroLine(
            "Turn on AUTO SCAN and the watch keeps running in the background, even with " +
                "the app closed — every scan is stored on the phone, ready before you need it."
        )
        IntroLine(
            "A good watch takes power — it'll use battery to do the job right. " +
                "Long watch ahead? Bring a battery pack and let it work."
        )
        IntroLine(
            "The app only reports what your phone can actually see. It never guesses — " +
                "and nothing it sees ever leaves your phone."
        )

        Spacer(modifier = Modifier.height(28.dp))

        Button(
            onClick = onDismiss,
            colors = ButtonDefaults.buttonColors(containerColor = Color.White),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().height(50.dp)
        ) {
            Text(
                text = if (isFirstRun) "GOT IT — START WATCHING" else "BACK",
                color = Color.Black,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp
            )
        }

        if (isFirstRun) {
            Text(
                text = "This intro shows once. You can replay it anytime from the main page.",
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 10.dp)
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
fun IntroLine(text: String) {
    Text(
        text = text,
        color = Color.White.copy(alpha = 0.9f),
        fontSize = 14.sp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
    )
}

@Composable
fun HistoryScreen(records: List<ScanRecord>, onBack: () -> Unit) {
    val timeFormat = remember { SimpleDateFormat("MMM d, h:mm:ss a", Locale.US) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF263238))
            .padding(20.dp)
    ) {
        TextButton(onClick = onBack) {
            Text(text = "← BACK TO WATCH", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }

        Text(
            text = "SCAN HISTORY",
            color = Color.White,
            fontSize = 22.sp,
            fontWeight = FontWeight.Black,
            modifier = Modifier.padding(top = 4.dp)
        )
        Text(
            text = "Every check the app has run, newest first. Kept on this phone only — the last $HISTORY_CAP scans.",
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 4.dp, bottom = 14.dp)
        )

        if (records.isEmpty()) {
            Text(
                text = "No scans yet — run a scan and it will show up here.",
                color = Color.White.copy(alpha = 0.8f),
                fontSize = 14.sp
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(records) { record ->
                    HistoryItem(record = record, timeFormat = timeFormat)
                }
            }
        }
    }
}

@Composable
fun HistoryItem(record: ScanRecord, timeFormat: SimpleDateFormat) {
    val chipColor = when (record.status) {
        SentryStatus.SECURE -> Color(0xFF81C784)
        SentryStatus.WATCH -> Color(0xFFFFD54F)
        SentryStatus.THREAT -> Color(0xFFE57373)
        else -> Color(0xFFB0BEC5)
    }
    val chipText = when (record.status) {
        SentryStatus.SECURE -> "● SECURE"
        SentryStatus.WATCH -> "● WATCH"
        SentryStatus.THREAT -> "● ALERT"
        SentryStatus.IDLE -> "● NO CELL"
        SentryStatus.NO_PERMISSION -> "● NO PERMISSION"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.White.copy(alpha = 0.08f), shape = RoundedCornerShape(10.dp))
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = chipText, color = chipColor, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            Text(
                text = timeFormat.format(Date(record.timeMillis)),
                color = Color.White.copy(alpha = 0.7f),
                fontSize = 12.sp
            )
        }
        Text(
            text = record.tower,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            modifier = Modifier.padding(top = 6.dp)
        )
        Text(
            text = "Network: ${record.network} • Neighbors: ${record.neighbors}",
            color = Color.White.copy(alpha = 0.85f),
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 2.dp)
        )
        Text(
            text = record.reason,
            color = Color.White.copy(alpha = 0.75f),
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 2.dp)
        )
    }
}

/**
 * V0.3.3: one guide bubble — a rounded speech-bubble card in the
 * watchman's voice. Dismissible bubbles (the one-time verdict
 * explanations) carry an ×; the standing state bubble passes
 * dismissible = false and instead carries the rotating tip.
 */
@Composable
fun GuideBubbleCard(
    text: String,
    tip: String? = null,
    dismissible: Boolean,
    onDismiss: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.White.copy(alpha = 0.92f), shape = RoundedCornerShape(16.dp))
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "💬 THE WATCHMAN SAYS",
                color = Color(0xFF37474F),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
            if (dismissible) {
                Text(
                    text = "✕",
                    color = Color(0xFF37474F),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clickable { onDismiss() }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
        Text(
            text = text,
            color = Color(0xFF263238),
            fontSize = 14.sp,
            modifier = Modifier.padding(top = 4.dp)
        )
        if (tip != null) {
            Text(
                text = "Tip: $tip",
                color = Color(0xFF546E7A),
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
    }
}

/**
 * V0.3.3: the first-run sequence — bubbles 1–3, one at a time, one tap
 * advances (spec form). The last tap hands back to the Activity, which
 * marks the sequence seen and runs the permission ask, exactly where
 * the old intro's dismiss used to.
 */
@Composable
fun GuideSequenceScreen(step: Int, onNext: () -> Unit) {
    val texts = listOf(GuideCopy.WELCOME, GuideCopy.FIRST_SESSION, GuideCopy.HOW_TRAINING)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF263238))
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(36.dp))

        Text(text = "🛡️", fontSize = 54.sp)

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "SIGNALSENTRY",
            color = Color.White,
            fontSize = 24.sp,
            fontWeight = FontWeight.Black
        )
        Text(
            text = "A word from your watchman — ${step + 1} of 3.",
            color = Color.White.copy(alpha = 0.8f),
            fontSize = 13.sp,
            modifier = Modifier.padding(top = 4.dp)
        )

        Spacer(modifier = Modifier.height(28.dp))

        GuideBubbleCard(text = texts[step], dismissible = false, onDismiss = {})

        Spacer(modifier = Modifier.height(28.dp))

        Button(
            onClick = onNext,
            colors = ButtonDefaults.buttonColors(containerColor = Color.White),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().height(50.dp)
        ) {
            Text(
                text = if (step < 2) "NEXT" else "START WATCHING",
                color = Color.Black,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp
            )
        }
    }
}

/**
 * V0.3.3: the "How training works" page — every bubble in one place, for
 * anyone who dismissed the one-time explanations or wants the whole
 * teaching again. Pure copy; the words are GuideCopy's.
 */
@Composable
fun GuideScreen(onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF263238))
            .verticalScroll(rememberScrollState())
            .padding(20.dp)
    ) {
        TextButton(onClick = onBack) {
            Text(text = "← BACK TO WATCH", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }

        Text(
            text = "HOW TRAINING WORKS",
            color = Color.White,
            fontSize = 22.sp,
            fontWeight = FontWeight.Black,
            modifier = Modifier.padding(top = 4.dp)
        )
        Text(
            text = "Everything the watchman says, collected in one place — the same words the bubbles use on the watch screen.",
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
        )

        GuideSection("THE WHOLE IDEA", GuideCopy.HOW_TRAINING)
        GuideSection("WHEN WE FIRST MEET", GuideCopy.WELCOME)
        GuideSection("YOUR FIRST SESSION", GuideCopy.FIRST_SESSION)
        GuideSection(
            "WHILE I'M LEARNING",
            "“Still learning: session N · notebook holds X towers. My verdicts stay careful until my notebook earns confidence.”"
        )
        GuideSection(
            "WHEN MY NOTEBOOK'S RELIABLE",
            "“My notebook's reliable now: N sessions · X towers known. A stranger will stand out when I see one.”"
        )
        GuideSection("AMBER — SOMETHING CHANGED", GuideCopy.AMBER)
        GuideSection("RED — A TOWER I DON'T KNOW, ALONE", GuideCopy.RED)
        GuideSection("A FORCED DROP TO 2G", GuideCopy.DOWNGRADE)
        GuideSection("KNOWN GROUND", GuideCopy.KNOWN_GROUND)
        GuideSection("TRAINING TIPS", GuideCopy.TIPS.joinToString(separator = "\n\n"))
        GuideSection("IF MY NOTEBOOK EMPTIES", GuideCopy.EMPTY_NOTEBOOK)

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
fun GuideSection(header: String, body: String) {
    Text(
        text = header,
        color = Color.White.copy(alpha = 0.6f),
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 14.dp)
    )
    Text(
        text = body,
        color = Color.White.copy(alpha = 0.9f),
        fontSize = 14.sp,
        modifier = Modifier.padding(top = 4.dp)
    )
}
