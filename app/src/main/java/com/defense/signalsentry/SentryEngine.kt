package com.defense.signalsentry

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.telephony.CellIdentityNr
import android.telephony.CellInfo
import android.telephony.CellInfoCdma
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoTdscdma
import android.telephony.CellInfoWcdma
import android.telephony.TelephonyManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * SignalSentry scan engine — the ONE source of truth for scanning, the
 * tower notebook (identity baseline), scan history, and verdicts.
 *
 * V0.3 (Dec 12, 2026): this engine used to live inside MainActivity, so the
 * watch died with the UI. Bryan, field-testing V0.2.2 at the mall, asked
 * for the data to be stored "before you need it" — so the engine now lives
 * on its own and is shared by the Activity (screen) and SentryService (a
 * foreground service that keeps the scan loop running while the app is
 * closed). Same logic, same files, same rules — two drivers, one engine.
 * No state is duplicated: the service and the screen read and write the
 * very fields below.
 *
 * Behavior spec (unchanged from V0.1–V0.2.2; the BUILD-LOG is the record):
 *
 * Carries all V0.1 false-alarm fixes from AGENT-REVIEW-2026-10-13:
 *  (2) CellInfoWcdma (3G) is its own network type, never a legacy downgrade;
 *      only CellInfoGsm counts as legacy 2G. CDMA/TD-SCDMA likewise not legacy.
 *  (3) Cell identity values equal to CellInfo.UNAVAILABLE display
 *      "not reported" instead of the raw 2147483647.
 *  (5) The downgrade rule is evaluated BEFORE the isolation rule, so a forced
 *      2G connection reports the downgrade, not the lesser isolation flag.
 *  (4) Scans use requestCellInfoUpdate() (fresh data) when available, falling
 *      back to the cached allCellInfo. Wording says "0 neighbors reported"
 *      — what the phone actually knows — not "the tower is isolated."
 *  (8) READ_PHONE_STATE dropped: not needed for getAllCellInfo; only fine
 *      location is requested.
 *
 * V0.2 additions (Bryan's orders, Dec 11, 2026):
 *  (6) IDENTITY BASELINE — the primary discriminator. Field finding that same
 *      night (Bryan, Pixel 7a, at his motel): V0.1 went red on a CONSTANT
 *      home serving cell (LTE CI 39171366) whose neighbor reporting merely
 *      flickered 0/1 in fringe coverage — red, green, amber on one tower.
 *      Neighbor count alone can't tell a fringe tower from a catcher;
 *      identity can. Every serving-cell identity seen (RAT + CI/NCI +
 *      TAC/LAC) is persisted in a plain local file. A serving identity seen
 *      in any EARLIER session is a "known tower." RED (possible isolated
 *      tower) requires 0 neighbors on 3+ consecutive scans on the same
 *      identity AND that identity being new/unseen OR changed mid-session.
 *      A known tower with flickering neighbors is amber at most — worded as
 *      fringe coverage on a known tower, never red.
 *  (7a) AUTO SCAN — a toggle on the main page (Bryan: one page only, "we're
 *      only looking at one thing"). While on, scans re-trigger every
 *      15/30/60 seconds (default 30) and feed the same verdict, baseline and
 *      history. (V0.2 ran this in-app only; V0.3 moves the timer into this
 *      engine so the foreground service drives the same loop.)
 *  SCAN HISTORY — every scan is logged (time, serving identity, neighbors,
 *      verdict + reason) to a local file, newest first, capped at 500, and
 *      viewable from a button on the main page. Survives restarts.
 *  HONEST RED WORDING (afnuke's call, Bryan-approved Dec 11, 9:25 PM): the
 *      red headline is "POSSIBLE ISOLATED TOWER," not "THREAT DETECTED" —
 *      headlines claim only what the phone can prove. Red color and alarm
 *      weight stay.
 *
 * V0.2.1 fix (Bryan's field report, Dec 12, 2026: "just stays green over and
 * over or red over and over upon restarts"):
 *  (a) NR identity guard used the wrong "unavailable" sentinel (Long NCI vs
 *      the Int constant), minting a phantom identity in NSA. Fixed:
 *      Long.MAX_VALUE is treated as not-reported everywhere, and legacy
 *      phantom entries are purged from the baseline on load.
 *  (b) The scan loop let the LAST registered cell in the modem's list win.
 *      Fixed: ONE serving cell is chosen deterministically (fixed radio
 *      preference, first cell with a usable identity).
 *  (c) "Identity changed mid-session" latched. Fixed: an identity must be
 *      seen on 2 scans to be "established," and a different identity counts
 *      as "changed" only once it too has persisted for 2 scans. One-scan
 *      anomalies can neither establish nor accuse.
 *  (d) No scan ever showed as "in progress." Fixed: a scanning state and a
 *      10-second timeout that falls back to the cached cell list.
 *
 * V0.2.2 fix (Bryan's field video, Dec 12, 2026, 5:19 AM — fresh install):
 * when the baseline loaded at session start is EMPTY (a first-run learning
 * session), red is suppressed for the whole session; the lone-new-tower
 * pattern caps at amber, worded "still learning this tower — a red alert
 * needs a baseline from an earlier session." The 2G downgrade red is NOT
 * suppressed — a downgrade is provable on first sight.
 *
 * V0.3.1 fixes (Bryan's orders, Dec 12, 2026 evening — V0.3 field data,
 * beta log Entry 1):
 *  (1) KNOWN-TOWER-AT-HOME: near the motel, neighbor count drops to 0 and
 *      the already-known home tower (LTE CI 39171366) escalated WATCH to
 *      red "POSSIBLE ISOLATED TOWER." Two roads led there: a mid-session
 *      handover TO a known tower set the "changed" flag (suspicion was
 *      new-OR-changed, and the fringe amber required NOT-changed), and a
 *      damaged notebook (see (2)) could make a known tower read "new."
 *      Fixed: isolation suspicion now requires the identity to be OUTSIDE
 *      the learned baseline, full stop — a notebook tower caps at the
 *      fringe amber however the phone arrived at it. Being alone is only
 *      alarming for a tower the notebook doesn't know. Red still fires
 *      for a never-seen lone tower in a later session at streak 3, still
 *      never in a first-run learning session, and the 2G downgrade red
 *      is still evaluated first and never suppressed.
 *  (2) NOTEBOOK PERSISTENCE: saves are atomic (temp file + rename) and
 *      mirrored to a backup file; loads union BOTH files, validate every
 *      line's format, and heal the main file from the union when they
 *      disagree. Field trigger: the notebook file rewrote Dec 12, 7:58 PM
 *      and a known tower read as "new" after — the old in-place writeText
 *      truncated the file before writing, so a process death mid-save
 *      could cut the notebook short. An interrupted save can no longer
 *      un-teach a learned tower. (History saves use the same atomic
 *      write.)
 *
 * V0.3.3 additions (Bubbles spec, Bryan's design order Dec 13, 2026;
 * wording delegated in full Dec 14, 2026 — "keep it simple"):
 *  GUIDE BUBBLES — the training mechanic is invisible without teaching, so
 *      the watchman explains itself in its own voice: a first-run sequence
 *      (welcome / first session / how training works), a standing "What's
 *      going on" state bubble (learning vs reliable forms, live session
 *      and notebook counts), one-time explanations the first time each
 *      verdict appears (amber, red, 2G), a known-ground line, rotating
 *      training tips, and an empty-notebook warning. Guide state (session
 *      count, first-seen flags) persists in sentry_state.txt with the
 *      same atomic-save discipline as the notebook. The reliability voice
 *      reads the SAME session/baseline facts the verdicts use — no
 *      parallel rule.
 *  ALL-TIME SCAN COUNTER (Bryan's addendum, Dec 14, 2026): every completed
 *      scan also increments a persistent total in sentry_state.txt, so the
 *      count survives restarts and force-stops; the dashboard shows it
 *      beside the per-session count. The verdict rules, thresholds, and
 *      baseline format are UNCHANGED in this version.
 *
 * V0.3.4 (Bryan's build note, Dec 19, 2026 — one change only):
 *  TIP QUIET AFTER TRAINING — the standing bubble's rotating training
 *      tip (the map-fill teaching: the notebook only fills where you
 *      walk) now shows only while training. Once notebookReliable —
 *      the same trained state the reliability voice reads — currentTip()
 *      returns null and the dashboard drops the tip line. Training, the
 *      guide sequence, the tips' wording, and the "How training works"
 *      page are UNCHANGED; the teaching still lives there in full.
 *      Verdict rules, thresholds, and file formats are UNCHANGED.
 *
 * Root: public Android telephony APIs only. Runs identically on rooted or
 * unrooted phones; no root features are required or assumed.
 * Nothing the app sees ever leaves the phone.
 */

enum class SentryStatus { SECURE, WATCH, THREAT, IDLE, NO_PERMISSION }

/** One logged scan (history). Persisted pipe-delimited in scan_history.txt. */
data class ScanRecord(
    val timeMillis: Long,
    val network: String,
    val tower: String,
    val neighbors: Int,
    val status: SentryStatus,
    val reason: String
)

const val HISTORY_CAP = 500

/** V0.3.3: which one-time guide bubble is waiting on the dashboard. */
enum class GuideBubble { AMBER, RED, DOWNGRADE, EMPTY_NOTEBOOK }

/**
 * V0.3.3 guide-bubble copy — the watchman's voice: first person, no
 * gender, plain words, one idea per bubble (Bryan's simplicity rule,
 * Dec 14, 2026: "keep it simple — the app is either green or not").
 * Base text is the Dec 13 spec draft as approved Dec 14; two lines were
 * tightened toward plainer/shorter under that delegation (FIRST_SESSION
 * and AMBER — noted in the V0.3.3 build-log entry).
 */
object GuideCopy {
    const val WELCOME =
        "Hi — I'm your watchman. I don't know your towers yet. Carry me on " +
            "your normal days and I'll learn them. That's the whole training: " +
            "you live, I watch."
    const val FIRST_SESSION =
        "Session 1 — I'm learning. Every tower is new today, so I won't cry " +
            "wolf: amber is my strongest warning. That's by design, not by doubt."
    const val HOW_TRAINING =
        "I keep a notebook of the towers you live among. The more sessions I " +
            "watch, the more reliable my notebook gets — and the sharper my " +
            "warnings. A few normal days teach me more than one long day."
    const val AMBER =
        "Amber means something changed but I can't be sure yet — a tower " +
            "acting new, or known ground seen from a strange angle. Keep me " +
            "with you; certainty comes from watching."
    const val RED =
        "Red means this tower is in nothing I've learned, and it stood alone " +
            "too long. That's the pattern worth your attention. I can't prove " +
            "what it is — I can prove it's not your normal."
    const val DOWNGRADE =
        "A forced drop to 2G is the one sign I never soften. Old networks ask " +
            "fewer questions. When I see it, I say so at full strength, " +
            "trained or not."
    const val KNOWN_GROUND = "This tower's in my notebook. Known ground."
    const val EMPTY_NOTEBOOK =
        "My notebook's empty — I'm back to Session 1 rules until I relearn " +
            "your ground. Nothing's broken; I'm just new again."
    val TIPS = listOf(
        "Train me on your real routes — home, work, the store. I learn the " +
            "towers you actually live among.",
        "New place? Open me when you get there. New ground teaches me fastest.",
        "Reliability comes from sessions, not minutes — closing and " +
            "reopening me on a new day starts a fresh lesson."
    )

    fun learning(session: Int, towers: Int): String =
        "Still learning: session $session · notebook holds $towers towers. " +
            "My verdicts stay careful until my notebook earns confidence."

    fun reliable(sessions: Int, towers: Int): String =
        "My notebook's reliable now: $sessions sessions · $towers towers " +
            "known. A stranger will stand out when I see one."

    fun textFor(bubble: GuideBubble): String = when (bubble) {
        GuideBubble.AMBER -> AMBER
        GuideBubble.RED -> RED
        GuideBubble.DOWNGRADE -> DOWNGRADE
        GuideBubble.EMPTY_NOTEBOOK -> EMPTY_NOTEBOOK
    }
}

/**
 * Process-wide holder for the single engine instance. The Activity and the
 * foreground service both drive the engine obtained here — one notebook,
 * one history, one verdict state.
 */
object SentryCore {
    @Volatile
    private var instance: SentryEngine? = null

    fun engine(context: Context): SentryEngine =
        instance ?: synchronized(this) {
            instance ?: SentryEngine(context.applicationContext).also { instance = it }
        }
}

class SentryEngine(private val context: Context) {

    var currentTowerId by mutableStateOf("Scanning...")
    var networkType by mutableStateOf("Unknown")
    var neighborCount by mutableStateOf(0)
    var status by mutableStateOf(SentryStatus.IDLE)
    var threatReason by mutableStateOf("System Normal")
    var statusMeaning by mutableStateOf(
        "What this means: no tower is answering right now — airplane mode, or no signal where you're standing."
    )
    var isDowngradeThreat by mutableStateOf(false)
    var scanCount by mutableStateOf(0)
    var lastScanTimeText by mutableStateOf("never")

    // V0.2 baseline display state.
    var servingIdentityState by mutableStateOf("—")
    var baselineCount by mutableStateOf(0)

    // Consecutive scans that reported 0 neighbors on the SAME serving
    // identity. The streak restarts when the serving identity changes.
    private var zeroNeighborStreak = 0
    private var streakIdentity: String? = null

    // Identity baseline (review item 6). Stored as lines "RAT|ID|AREA" in a
    // plain file in internal storage — no database, nothing leaves the phone.
    private val baselineFileName = "tower_baseline.txt"
    // Declared BEFORE init on purpose: loadBaseline() runs inside init, and a
    // property declared after the init block is still null while init runs
    // (the V0.3.1 launch crash — File(dir, null) NPE, fixed in V0.3.2).
    private val baselineBackupFileName = "tower_baseline.txt.bak"
    private var baselineLoaded = false
    private val baseline = mutableSetOf<String>()

    // Snapshot of the baseline as loaded at app start (earlier sessions only).
    // "New" is judged against this snapshot, so a tower first seen during
    // THIS session stays "new" until the next session — that is what keeps a
    // first-run tower from ever being treated as known mid-session.
    private var priorBaseline: Set<String> = emptySet()

    // V0.2.2: true when the baseline loaded at session start was EMPTY — a
    // first-run learning session. On a first visit every tower is "new,"
    // so "new" carries no information and can never be the suspicion half
    // of a red alert: red is suppressed for the whole session and the
    // verdict caps at amber while the notebook is being written. Set once,
    // in loadBaseline(), alongside the priorBaseline snapshot.
    private var learningSession = false

    // Session identity tracking (V0.2.1). An identity must be seen on 2
    // scans to become this session's ESTABLISHED identity; a different
    // identity counts as "changed mid-session" only once it has also
    // persisted for 2 scans.
    private val sessionIdentityCounts = mutableMapOf<String, Int>()
    private var establishedIdentity: String? = null

    // Scan freshness (V0.2.1, header note (d)): true while a modem scan is
    // in flight. Starts true so a fresh launch paints SCANNING, never a
    // leftover or guessed verdict, until the first fresh scan lands.
    var scanInProgress by mutableStateOf(true)
    private var scanSeq = 0

    // Scan history (newest first), persisted in scan_history.txt.
    private val historyFileName = "scan_history.txt"
    val historyRecords = mutableStateListOf<ScanRecord>()

    // V0.3.3 guide state: session count, the all-time scan counter, and the
    // first-seen flags for the one-time verdict bubbles. Kept in its own
    // small plain file with the same atomic-save discipline as the
    // notebook (V0.3.1), so an interrupted save loses nothing already
    // counted. Declared ABOVE init on purpose — init reads and writes this
    // state (the V0.3.1 init-order trap: a property declared after init is
    // still null while init runs).
    private val guideStateFileName = "sentry_state.txt"
    private var totalSessions = 0
    var sessionNumber by mutableStateOf(1)
        private set
    var totalScanCount by mutableStateOf(0L)
        private set
    private var seenAmber = false
    private var seenRed = false
    private var seenDowngrade = false
    private var seenEmptyNotebook = false

    // The one-time bubble currently waiting on the dashboard, if any. Set
    // the moment its verdict first fires (the flag persists at the same
    // moment, so the explanation can never repeat); the UI clears it on
    // dismissal via dismissBubble().
    var activeBubble by mutableStateOf<GuideBubble?>(null)
        private set

    // Whether the tower on screen right now is a notebook tower — set by
    // the identity bookkeeping in evaluateScan; drives the standing
    // bubble's known-ground line.
    private var currentServingKnown = false

    /**
     * V0.3.3: the standing bubble's "reliable" voice. No parallel rule —
     * it reads the same session/baseline facts the verdicts use: the
     * notebook was NOT empty when this session started (priorBaseline,
     * the earlier-session snapshot) and this is at least the third
     * session the watch has run (spec: reliability language unlocks once
     * the notebook holds towers across ≥3 sessions).
     */
    val notebookReliable: Boolean
        get() = sessionNumber >= 3 && priorBaseline.isNotEmpty()

    /** The standing "What's going on" bubble's current text. */
    fun standingText(): String = when {
        status == SentryStatus.SECURE && currentServingKnown -> GuideCopy.KNOWN_GROUND
        notebookReliable -> GuideCopy.reliable(sessionNumber, baselineCount)
        else -> GuideCopy.learning(sessionNumber, baselineCount)
    }

    /**
     * Training tips rotate one per session in the standing bubble —
     * V0.3.4: only while training. The tips carry the map-fill teaching
     * (the notebook only fills where you walk — "Train me on your real
     * routes… I learn the towers you actually live among"), and in
     * V0.3.3 that line repeated every session forever, trained or not.
     * Once the notebook is reliable (notebookReliable — the app's own
     * trained state, read off the same session/baseline facts), the
     * tip stops: a tutorial step is done once, then it lets you be
     * (Bryan's build note, Dec 19, 2026). The tips themselves are
     * unchanged and stay collected on the "How training works" page,
     * and the standing bubble's live state text is unaffected.
     */
    fun currentTip(): String? =
        if (notebookReliable) null
        else GuideCopy.TIPS[(sessionNumber - 1).coerceAtLeast(0) % GuideCopy.TIPS.size]

    fun dismissBubble() {
        activeBubble = null
    }

    // Auto scan. V0.3: the timer lives in the engine (not the Activity), so
    // the foreground service drives the identical loop while the UI is
    // closed. The on/off choice and the interval persist in preferences,
    // so a service restarted by the system resumes the watch on its own.
    var autoScanOn by mutableStateOf(false)
        private set
    var autoIntervalSec by mutableStateOf(30)
        private set
    var autoCountdown by mutableStateOf(0)
        private set
    private val mainHandler = Handler(Looper.getMainLooper())
    private val autoTick = object : Runnable {
        override fun run() {
            if (!autoScanOn) return
            autoCountdown--
            if (autoCountdown <= 0) {
                if (status != SentryStatus.NO_PERMISSION) scanCellNetwork()
                autoCountdown = autoIntervalSec
            }
            mainHandler.postDelayed(this, 1000)
        }
    }

    // Non-UI listeners (the foreground service) that need a nudge when the
    // verdict or last-scan time changes, e.g. to refresh the notification.
    var onStateChanged: (() -> Unit)? = null

    private val prefs by lazy {
        context.getSharedPreferences("signalsentry", Context.MODE_PRIVATE)
    }

    init {
        loadGuideState()
        totalSessions++
        sessionNumber = totalSessions
        saveGuideState()
        loadBaseline()
        // V0.3.3 (bubble 11): earlier sessions happened — the counters and
        // the scan total prove the watch ran before — but the notebook
        // loaded EMPTY (install moved, or data partly cleared). Say so
        // once, in the watchman's voice. A genuine first install has
        // totalSessions == 1 and never lands here.
        if (learningSession && totalSessions > 1 && totalScanCount > 0 && !seenEmptyNotebook) {
            seenEmptyNotebook = true
            saveGuideState()
            activeBubble = GuideBubble.EMPTY_NOTEBOOK
        }
        loadHistory()
        autoIntervalSec = prefs.getInt("auto_interval_sec", 30)
        if (prefs.getBoolean("auto_scan_on", false)) {
            // Resume a watch that was on when the process last died.
            setAutoScan(true)
        }
    }

    // --- Auto scan control ---

    fun setAutoScan(on: Boolean) {
        autoScanOn = on
        prefs.edit().putBoolean("auto_scan_on", on).apply()
        mainHandler.removeCallbacks(autoTick)
        if (on) {
            autoCountdown = autoIntervalSec
            mainHandler.postDelayed(autoTick, 1000)
        }
        onStateChanged?.invoke()
    }

    fun setAutoInterval(seconds: Int) {
        autoIntervalSec = seconds
        prefs.edit().putInt("auto_interval_sec", seconds).apply()
        if (autoScanOn) autoCountdown = seconds
    }

    /** Plain headline for the current verdict — the notification's words. */
    fun headline(): String = when (status) {
        SentryStatus.THREAT -> if (isDowngradeThreat) "DOWNGRADE DETECTED" else "POSSIBLE ISOLATED TOWER"
        SentryStatus.WATCH -> "WATCH — UNCONFIRMED"
        SentryStatus.SECURE -> "CELLULAR BASELINE SECURE"
        SentryStatus.IDLE -> "NO SERVING CELL"
        SentryStatus.NO_PERMISSION -> "PERMISSION NEEDED"
    }

    fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

    // --- Identity baseline persistence (plain file, internal storage) ---

    // V0.3.1: the notebook is kept in TWO files — the main file and a
    // backup mirror — and every save is atomic (write a temp file, then
    // rename it over the target; a rename either happens whole or not at
    // all). The pre-V0.3.1 save truncated the file in place first, so a
    // process death mid-save could leave the notebook cut short.

    /** Atomic file replace: write the temp sibling, then rename over. */
    private fun writeFileAtomically(file: File, text: String) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            // Rename refused (rare): fall back to a direct write rather
            // than losing the data entirely.
            file.writeText(text)
            tmp.delete()
        }
    }

    /** One notebook line, checked: "RAT|numeric-id|area-or-na", nothing else. */
    private fun isValidBaselineLine(line: String): Boolean {
        val parts = line.split("|")
        if (parts.size != 3) return false
        if (parts[0] !in setOf("LTE", "NR", "WCDMA", "GSM", "CDMA", "TDSCDMA")) return false
        if (parts[1].isEmpty() || !parts[1].all { it.isDigit() }) return false
        return parts[2] == "na" || (parts[2].isNotEmpty() && parts[2].all { it.isDigit() })
    }

    private fun readBaselineFile(file: File): Set<String> {
        if (!file.exists()) return emptySet()
        return try {
            file.readLines()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                // V0.2.1: drop phantom NR identities minted by the old
                // sentinel bug (an "identity" whose ID is the Long
                // unavailable marker was never a real tower).
                .filter { !it.startsWith("NR|${Long.MAX_VALUE}|") }
                // V0.3.1: drop malformed lines (e.g. the cut-off tail of
                // an interrupted save) instead of trusting them.
                .filter { isValidBaselineLine(it) }
                .toSet()
        } catch (e: Exception) {
            // Unreadable file = contributes nothing; never crash the watch.
            emptySet()
        }
    }

    private fun loadBaseline() {
        if (baselineLoaded) return
        baselineLoaded = true
        // V0.3.1: UNION of the main notebook and its backup mirror — a
        // tower learned in either file is learned, full stop. One damaged
        // file can no longer un-teach a tower the other still remembers.
        baseline.addAll(readBaselineFile(File(context.filesDir, baselineFileName)))
        baseline.addAll(readBaselineFile(File(context.filesDir, baselineBackupFileName)))
        priorBaseline = baseline.toSet()
        // V0.2.2: an empty notebook at session start = first-run learning
        // session; red stays suppressed until a later session (see field).
        learningSession = priorBaseline.isEmpty()
        baselineCount = baseline.size
        // V0.3.1: heal-on-load — if the backup rescued entries the main
        // file had lost, rewrite both files clean from the union so the
        // notebook on disk matches what the app remembers.
        if (baseline.isNotEmpty() &&
            readBaselineFile(File(context.filesDir, baselineFileName)) != baseline
        ) {
            saveBaseline()
        }
    }

    private fun saveBaseline() {
        try {
            val text = baseline.joinToString(separator = "\n")
            writeFileAtomically(File(context.filesDir, baselineFileName), text)
            writeFileAtomically(File(context.filesDir, baselineBackupFileName), text)
        } catch (e: Exception) {
            // Non-fatal: the in-memory baseline still covers this session.
        }
    }

    // --- Guide state persistence (V0.3.3; plain file, atomic saves) ---

    private fun loadGuideState() {
        try {
            val file = File(context.filesDir, guideStateFileName)
            if (file.exists()) {
                file.readLines().forEach { line ->
                    val parts = line.split("=", limit = 2)
                    if (parts.size != 2) return@forEach
                    when (parts[0].trim()) {
                        "total_sessions" ->
                            totalSessions = parts[1].trim().toIntOrNull() ?: 0
                        "total_scans" ->
                            totalScanCount = parts[1].trim().toLongOrNull() ?: 0L
                        "seen_amber" -> seenAmber = parts[1].trim() == "1"
                        "seen_red" -> seenRed = parts[1].trim() == "1"
                        "seen_downgrade" -> seenDowngrade = parts[1].trim() == "1"
                        "seen_empty_notebook" -> seenEmptyNotebook = parts[1].trim() == "1"
                    }
                }
            }
        } catch (e: Exception) {
            // Unreadable guide state = counters start fresh; never crash
            // the watch over a teaching aid.
        }
    }

    private fun saveGuideState() {
        try {
            val text = listOf(
                "total_sessions=$totalSessions",
                "total_scans=$totalScanCount",
                "seen_amber=${if (seenAmber) 1 else 0}",
                "seen_red=${if (seenRed) 1 else 0}",
                "seen_downgrade=${if (seenDowngrade) 1 else 0}",
                "seen_empty_notebook=${if (seenEmptyNotebook) 1 else 0}"
            ).joinToString(separator = "\n")
            writeFileAtomically(File(context.filesDir, guideStateFileName), text)
        } catch (e: Exception) {
            // Non-fatal: the counters are a record, not the watch itself.
        }
    }

    private fun recordIdentity(key: String) {
        if (baseline.add(key)) {
            baselineCount = baseline.size
            saveBaseline()
        }
    }

    // --- Scan history persistence (plain file, internal storage) ---

    private fun cleanField(text: String): String =
        text.replace("|", "/").replace("\n", " ")

    private fun loadHistory() {
        try {
            val file = File(context.filesDir, historyFileName)
            if (file.exists()) {
                val loaded = file.readLines().mapNotNull { line ->
                    val parts = line.split("|", limit = 6)
                    if (parts.size < 6) return@mapNotNull null
                    val parsedStatus = try {
                        SentryStatus.valueOf(parts[4])
                    } catch (e: Exception) {
                        SentryStatus.IDLE
                    }
                    ScanRecord(
                        timeMillis = parts[0].toLongOrNull() ?: return@mapNotNull null,
                        network = parts[1],
                        tower = parts[2],
                        neighbors = parts[3].toIntOrNull() ?: 0,
                        status = parsedStatus,
                        reason = parts[5]
                    )
                }
                historyRecords.clear()
                historyRecords.addAll(loaded.take(HISTORY_CAP))
            }
        } catch (e: Exception) {
            // Unreadable history = start fresh; the watch matters more.
        }
    }

    private fun recordScan(record: ScanRecord) {
        historyRecords.add(0, record)
        while (historyRecords.size > HISTORY_CAP) {
            historyRecords.removeAt(historyRecords.lastIndex)
        }
        try {
            val text = historyRecords.joinToString(separator = "\n") { r ->
                listOf(
                    r.timeMillis.toString(),
                    cleanField(r.network),
                    cleanField(r.tower),
                    r.neighbors.toString(),
                    r.status.name,
                    cleanField(r.reason)
                ).joinToString(separator = "|")
            }
            // V0.3.1: same atomic write as the notebook — an interrupted
            // save can no longer truncate the history either.
            writeFileAtomically(File(context.filesDir, historyFileName), text)
        } catch (e: Exception) {
            // Non-fatal: history is a record, not the watch itself.
        }
    }

    fun scanCellNetwork() {
        if (!hasLocationPermission()) {
            onPermissionDenied()
            return
        }
        val telephonyManager =
            context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager

        // V0.2.1 freshness: every scan is a fresh modem request, tagged with
        // a sequence number. The screen shows SCANNING while it runs; if the
        // modem callback never fires (it happens), a 10-second timeout falls
        // back to the cached list so the dashboard can never sit on a stale
        // verdict forever. Late callbacks for a superseded scan are ignored.
        val seq = ++scanSeq
        scanInProgress = true
        mainHandler.postDelayed({
            if (seq == scanSeq && scanInProgress) {
                scanSeq++ // invalidate the still-pending callback
                try {
                    evaluateScan(telephonyManager.allCellInfo)
                } catch (e: SecurityException) {
                    onPermissionDenied()
                }
            }
        }, 10_000)

        // Review fix (4): ask the modem for a FRESH scan instead of only
        // reading the cached allCellInfo list. requestCellInfoUpdate needs
        // API 29+; older devices fall back to the cache.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                telephonyManager.requestCellInfoUpdate(
                    ContextCompat.getMainExecutor(context),
                    object : TelephonyManager.CellInfoCallback() {
                        override fun onCellInfo(cellInfo: MutableList<CellInfo>) {
                            if (seq != scanSeq) return
                            evaluateScan(cellInfo)
                        }

                        override fun onError(errorCode: Int, detail: Throwable?) {
                            if (seq != scanSeq) return
                            // Fresh scan failed (modem busy, etc.) — fall back
                            // to whatever the cache holds rather than failing.
                            try {
                                evaluateScan(telephonyManager.allCellInfo)
                            } catch (e: SecurityException) {
                                onPermissionDenied()
                            }
                        }
                    }
                )
            } catch (e: SecurityException) {
                onPermissionDenied()
            }
        } else {
            try {
                evaluateScan(telephonyManager.allCellInfo)
            } catch (e: SecurityException) {
                onPermissionDenied()
            }
        }
    }

    fun onPermissionDenied() {
        scanInProgress = false
        status = SentryStatus.NO_PERMISSION
        isDowngradeThreat = false
        currentTowerId = "Permission Denied"
        threatReason = "Location permission is required for a telephony scan. " +
            "SignalSentry cannot read cell info without it — nothing is being monitored right now."
        statusMeaning = "What this means: Android won't share tower info without location " +
            "permission, so nothing is being watched right now."
        onStateChanged?.invoke()
    }

    /** Review fix (3): never print the raw UNAVAILABLE sentinel. */
    private fun fmtId(value: Int): String =
        if (value == CellInfo.UNAVAILABLE) "not reported" else value.toString()

    private fun fmtId(value: Long): String =
        // V0.2.1: a missing Long identity (e.g. NR NCI) is Long.MAX_VALUE,
        // not CellInfo.UNAVAILABLE — check both sentinels.
        if (value == CellInfo.UNAVAILABLE.toLong() || value == Long.MAX_VALUE) {
            "not reported"
        } else {
            value.toString()
        }

    /** Baseline key area component: raw number, or "na" when not reported. */
    private fun areaPart(value: Int): String =
        if (value == CellInfo.UNAVAILABLE) "na" else value.toString()

    private fun resetStreak() {
        zeroNeighborStreak = 0
        streakIdentity = null
    }

    /** One registered cell, described: display strings + baseline key. */
    private data class ServingChoice(
        val preference: Int,
        val displayId: String,
        val network: String,
        val key: String?,
        val legacy: Boolean
    )

    private fun describeCell(cell: CellInfo): ServingChoice = when (cell) {
        is CellInfoNr -> {
            val nrIdentity = cell.cellIdentity as CellIdentityNr
            // V0.2.1 sentinel fix: a missing NCI is Long.MAX_VALUE. The old
            // guard compared only against CellInfo.UNAVAILABLE.toLong()
            // (2147483647), so an identity-less NSA NR entry minted a
            // phantom baseline key. It now yields no key at all.
            val key = if (nrIdentity.nci != Long.MAX_VALUE &&
                nrIdentity.nci != CellInfo.UNAVAILABLE.toLong()
            ) {
                "NR|${nrIdentity.nci}|${areaPart(nrIdentity.tac)}"
            } else {
                null
            }
            ServingChoice(
                1,
                "5G NCI: ${fmtId(nrIdentity.nci)} (TAC: ${fmtId(nrIdentity.tac)})",
                "5G (NR)", key, false
            )
        }
        is CellInfoLte -> {
            val lteIdentity = cell.cellIdentity
            val key = if (lteIdentity.ci != CellInfo.UNAVAILABLE) {
                "LTE|${lteIdentity.ci}|${areaPart(lteIdentity.tac)}"
            } else {
                null
            }
            ServingChoice(
                0,
                "LTE CI: ${fmtId(lteIdentity.ci)} (TAC: ${fmtId(lteIdentity.tac)})",
                "4G (LTE)", key, false
            )
        }
        is CellInfoWcdma -> {
            // Review fix (2): 3G is its own type — NOT a downgrade.
            val wcdmaIdentity = cell.cellIdentity
            val key = if (wcdmaIdentity.cid != CellInfo.UNAVAILABLE) {
                "WCDMA|${wcdmaIdentity.cid}|${areaPart(wcdmaIdentity.lac)}"
            } else {
                null
            }
            ServingChoice(
                2,
                "3G CID: ${fmtId(wcdmaIdentity.cid)} (LAC: ${fmtId(wcdmaIdentity.lac)})",
                "3G (WCDMA)", key, false
            )
        }
        is CellInfoGsm -> {
            // Only GSM is legacy 2G (review fix 2).
            val gsmIdentity = cell.cellIdentity
            val key = if (gsmIdentity.cid != CellInfo.UNAVAILABLE) {
                "GSM|${gsmIdentity.cid}|${areaPart(gsmIdentity.lac)}"
            } else {
                null
            }
            ServingChoice(
                3,
                "GSM CID: ${fmtId(gsmIdentity.cid)} (LAC: ${fmtId(gsmIdentity.lac)})",
                "2G (GSM Legacy)", key, true
            )
        }
        is CellInfoCdma -> {
            val key = if (cell.cellIdentity.networkId != CellInfo.UNAVAILABLE) {
                "CDMA|${cell.cellIdentity.networkId}|${cell.cellIdentity.systemId}"
            } else {
                null
            }
            ServingChoice(
                5,
                "CDMA Cell: ${fmtId(cell.cellIdentity.networkId)}",
                "CDMA", key, false
            )
        }
        is CellInfoTdscdma -> {
            val tdIdentity = cell.cellIdentity
            val key = if (tdIdentity.cid != CellInfo.UNAVAILABLE) {
                "TDSCDMA|${tdIdentity.cid}|${areaPart(tdIdentity.lac)}"
            } else {
                null
            }
            ServingChoice(
                4,
                "TD-SCDMA CID: ${fmtId(tdIdentity.cid)} (LAC: ${fmtId(tdIdentity.lac)})",
                "3G (TD-SCDMA)", key, false
            )
        }
        else -> ServingChoice(6, "Connected (Non-Standard)", "Unknown Protocol", null, false)
    }

    private fun evaluateScan(cellInfoList: List<CellInfo>?) {
        loadBaseline()
        scanInProgress = false

        var neighbors = 0
        val registeredChoices = mutableListOf<ServingChoice>()
        cellInfoList?.forEach { cell ->
            if (cell.isRegistered) {
                registeredChoices.add(describeCell(cell))
            } else {
                neighbors++
            }
        }

        // V0.2.1: choose ONE serving cell deterministically — the first, in
        // fixed radio preference order, that reports a usable identity;
        // if none does, the first registered cell in the same order (for
        // display only, key stays null). V0.2 let every registered cell
        // overwrite the last, so in NSA the "serving identity" was whatever
        // the modem happened to list last — LTE anchor one scan, identity-
        // less NR entry the next.
        val serving = registeredChoices.filter { it.key != null }.minByOrNull { it.preference }
            ?: registeredChoices.minByOrNull { it.preference }
        val servingCellFound = serving != null
        val servingKey: String? = serving?.key
        val legacyDetected = serving?.legacy == true
        if (serving != null) {
            currentTowerId = serving.displayId
            networkType = serving.network
        }

        neighborCount = neighbors
        scanCount++
        // V0.3.3: the all-time counter rides the same increment — every
        // completed scan counts once, in this session and in the total,
        // and the total is persisted on the spot (atomic save), so it
        // survives restarts and force-stops.
        totalScanCount++
        saveGuideState()

        // --- Identity bookkeeping (before the rules read it) ---
        // isNew: not present in the baseline loaded at app start (i.e. never
        // seen in any earlier session). isChanged (V0.2.1): differs from this
        // session's ESTABLISHED identity (first identity seen on 2 scans)
        // AND has itself persisted for 2 scans — a one-scan anomaly can
        // neither establish nor accuse. A null key (identity not reported)
        // is neither — the modem gave us nothing to judge, so it can never
        // be the identity half of a red alert.
        var isNewIdentity = false
        var isChangedIdentity = false
        currentServingKnown = false
        if (servingCellFound) {
            val key = servingKey
            if (key == null) {
                servingIdentityState = "Not reported by modem"
            } else {
                val seenCount = (sessionIdentityCounts[key] ?: 0) + 1
                sessionIdentityCounts[key] = seenCount
                if (establishedIdentity == null && seenCount >= 2) {
                    establishedIdentity = key
                }
                isNewIdentity = key !in priorBaseline
                isChangedIdentity = establishedIdentity != null &&
                    key != establishedIdentity && seenCount >= 2
                servingIdentityState = when {
                    isNewIdentity -> "New — not in the notebook yet"
                    else -> "Known — seen in an earlier session"
                }
                currentServingKnown = !isNewIdentity
                recordIdentity(key)
            }
        }

        // Heuristic evaluation. Review fix (5): DOWNGRADE is checked BEFORE
        // isolation — it is the more serious condition and must not be masked.
        when {
            servingCellFound && legacyDetected -> {
                resetStreak()
                status = SentryStatus.THREAT
                isDowngradeThreat = true
                threatReason = "DOWNGRADE ANOMALY: Legacy 2G / unsecured radio active"
                statusMeaning = "What this means: your phone got pushed onto old 2G — " +
                    "real modern towers almost never do that. Treat it as a warning."
            }
            servingCellFound && neighbors == 0 -> {
                isDowngradeThreat = false
                // V0.2: the 0-neighbor streak counts consecutive scans on the
                // SAME serving identity; an identity change restarts it.
                val streakId = servingKey ?: "UNREPORTED"
                if (streakId == streakIdentity) {
                    zeroNeighborStreak++
                } else {
                    zeroNeighborStreak = 1
                    streakIdentity = streakId
                }

                // V0.3.1 (Bryan's order, Dec 12 field data): suspicion
                // requires the tower to be OUTSIDE the learned baseline.
                // A notebook tower can never be the identity half of a
                // red alert — not even when the phone handed over to it
                // mid-session (the Dec 12 evening pattern: arriving home,
                // the known motel tower read "changed" against the day's
                // first tower and went red standing alone in fringe
                // coverage). Being alone is only alarming for a tower
                // the notebook doesn't know. A never-seen tower still
                // qualifies on its own newness, whether it was there from
                // the session's first scan or took over mid-session.
                val identitySuspicious = servingKey != null && isNewIdentity
                when {
                    // RED: 3+ straight 0-neighbor scans AND a suspicious
                    // identity — V0.3.1: suspicious means NOT in the learned
                    // baseline (new/unseen), never merely "changed": a
                    // handover to a KNOWN tower is not suspicion. Wording
                    // claims only what the phone can prove (Bryan-approved).
                    // V0.2.2: never in a first-run learning session — with
                    // an empty notebook every tower is "new," so newness
                    // proves nothing until an earlier session exists.
                    zeroNeighborStreak >= 3 && identitySuspicious && !learningSession -> {
                        status = SentryStatus.THREAT
                        threatReason = if (isChangedIdentity) {
                            "0 neighbors reported on $zeroNeighborStreak straight scans, " +
                                "and this serving tower is NEW — not in the notebook of " +
                                "towers seen before — and it took over during this session"
                        } else {
                            "0 neighbors reported on $zeroNeighborStreak straight scans, " +
                                "and this serving tower is NEW — not in the notebook of towers seen before"
                        }
                        statusMeaning = "What this means: the tower stands alone and is one " +
                            "we've never seen before. That can be a fake tower — or just " +
                            "fringe signal. Stay aware."
                    }
                    // V0.2.2: first-run learning session — the same lone,
                    // new-tower pattern that would go red in a later
                    // session caps at amber here. The notebook was empty
                    // when this session started, so there is no earlier
                    // visit to judge this tower against yet.
                    learningSession && identitySuspicious && zeroNeighborStreak >= 2 -> {
                        status = SentryStatus.WATCH
                        threatReason = "0 neighbors reported on $zeroNeighborStreak straight " +
                            "scan(s), but this is our first session here — still learning " +
                            "this tower. A red alert needs a baseline from an earlier session."
                        statusMeaning = "What this means: on a first visit every tower " +
                            "is new, so 'new' by itself proves nothing yet. This session " +
                            "is writing the notebook — a later session can judge this " +
                            "tower against it."
                    }
                    // Known tower flickering at the edge of coverage: amber at
                    // most, never red — the Dec 11 motel case. V0.3.1: this
                    // also covers a handover TO a known tower mid-session —
                    // known is known, however the phone arrived at it.
                    servingKey != null && !isNewIdentity -> {
                        status = SentryStatus.WATCH
                        threatReason = "Fringe coverage, known tower: 0 neighbors reported on " +
                            "$zeroNeighborStreak straight scan(s)"
                        statusMeaning = "What this means: this is a tower we know, at the " +
                            "edge of coverage. Its neighbor list flickers out here — " +
                            "that's normal, not an alarm."
                    }
                    // New/changed identity, streak still building toward red.
                    zeroNeighborStreak >= 2 -> {
                        status = SentryStatus.WATCH
                        threatReason = "0 neighbors reported on $zeroNeighborStreak " +
                            "straight scans on a tower that is new or changed — one more to confirm"
                        statusMeaning = "What this means: something is unclear and this " +
                            "tower is new or changed. It is not proof of a problem — " +
                            "one more scan tells us more."
                    }
                    else -> {
                        status = SentryStatus.WATCH
                        threatReason = "0 neighbors reported on this scan — scan again to confirm"
                        statusMeaning = "What this means: one scan saw no other towers. " +
                            "That can be a flicker — scan again to confirm."
                    }
                }
            }
            servingCellFound -> {
                resetStreak()
                status = SentryStatus.SECURE
                isDowngradeThreat = false
                threatReason = "Mesh Verified: Multiple Neighbors Visible"
                statusMeaning = "What this means: your tower has other towers around " +
                    "it, like houses on a real street. Nothing unusual seen."
            }
            else -> {
                resetStreak()
                status = SentryStatus.IDLE
                isDowngradeThreat = false
                currentTowerId = "No Registered Tower"
                networkType = "No Signal"
                servingIdentityState = "—"
                threatReason = "Radio Idle or In Airplane Mode"
                statusMeaning = "What this means: no tower is answering right now — " +
                    "airplane mode, or no signal where you're standing."
            }
        }

        // V0.3.3: one-time verdict bubbles. The first time each verdict
        // appears, the watchman explains it once, in place; the flag is
        // persisted as it fires, so the explanation never repeats — not
        // after dismissal, not after a restart. A later first-time verdict
        // takes the slot from an undismissed earlier one: newest word wins.
        var bubbleFired = false
        when {
            status == SentryStatus.THREAT && isDowngradeThreat && !seenDowngrade -> {
                seenDowngrade = true
                activeBubble = GuideBubble.DOWNGRADE
                bubbleFired = true
            }
            status == SentryStatus.THREAT && !seenRed -> {
                seenRed = true
                activeBubble = GuideBubble.RED
                bubbleFired = true
            }
            status == SentryStatus.WATCH && !seenAmber -> {
                seenAmber = true
                activeBubble = GuideBubble.AMBER
                bubbleFired = true
            }
        }
        if (bubbleFired) saveGuideState()

        // Every completed scan goes in the history, whatever it found.
        lastScanTimeText = SimpleDateFormat("h:mm:ss a", Locale.US).format(Date())
        recordScan(
            ScanRecord(
                timeMillis = System.currentTimeMillis(),
                network = networkType,
                tower = currentTowerId,
                neighbors = neighbors,
                status = status,
                reason = threatReason
            )
        )
        onStateChanged?.invoke()
    }
}
