package com.autolyrics.auto

import android.content.SharedPreferences
import android.graphics.Bitmap
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.media.MediaBrowserServiceCompat
import com.autolyrics.media.MediaTracker
import com.autolyrics.lyrics.LrcParser
import com.autolyrics.model.LyricLine
import com.autolyrics.model.LyricsState
import com.autolyrics.model.LyricsStatus
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest

class LyricsBrowserService : MediaBrowserServiceCompat() {

    private lateinit var mediaSession: MediaSessionCompat
    private lateinit var mediaTracker: MediaTracker
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val handler = Handler(Looper.getMainLooper())

    private var lastNotifyTime = 0L
    private var pendingNotify = false
    private var displayedWindowStart = -1
    private var displayedWindowEnd = -1
    private var displayedCurrentIdx = -1
    private var displayedStatus: LyricsStatus? = null
    private var displayedTrackTitle: String? = null
    private var lastSubtitleText: String? = null
    private var lastAlbumArt: Bitmap? = null

    private var aaKaraokeEnabled = true
    private var aaOffsetMs = 0L
    private var aaLyricsAsTitle = true
    private var aaCompactHeader = true
    private var tapMode = TAP_MODE_AUTO

    /** Set from Android Auto's root hints: it can show per-row custom browse actions. */
    private var browseActionsSupported = false

    /**
     * One-level pages opened from a folder row: "jump_<line>_<gen>" (folder mode,
     * seeks once) and "switch_<gen>" (Sync tab, switches lyrics source once).
     * [pageGen] changes after every opened page so reloads of an open page never
     * repeat the action.
     */
    private var pageGen = 0
    private val handledPages = mutableSetOf<String>()
    /** Sub page Android Auto most recently loaded, refreshed along with the tab. */
    private var activeLyricsPage = LYRICS_ID
    /** True while building a sub page: its rows must not be folders again. */
    private var buildingSubPage = false
    private var displayedSource: String? = null
    private var displayedSwitchMessage: String? = null
    private var displayedLines: List<LyricLine>? = null
    private var displayedTranslated: List<String>? = null

    /** When set, lyric rows get this as their Android Auto group (section) title. */
    private var currentGroupTitle: String? = null

    private var lastKaraokeLineIdx = -1
    private var lastKaraokeWordIdx = -1
    private var lastKaraokeText: String? = null

    private val prefsListener =
        SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
            when (key) {
                "aa_karaoke_enabled" -> {
                    aaKaraokeEnabled = sp.getBoolean(key, true)
                    forceRefresh()
                }
                "aa_offset_ms" -> {
                    aaOffsetMs = sp.getLong(key, 0L)
                    forceRefresh()
                }
                "aa_compact_header" -> {
                    aaCompactHeader = sp.getBoolean(key, true)
                    forceRefresh()
                }
                PREF_TAP_MODE -> {
                    tapMode = sp.getString(key, TAP_MODE_AUTO) ?: TAP_MODE_AUTO
                    forceRefresh()
                    notifyChildrenChanged(ALL_ID)
                }
                "aa_lyrics_as_title" -> {
                    aaLyricsAsTitle = sp.getBoolean(key, true)
                    lastSubtitleText = null
                    updateMediaSession(mediaTracker.state.value)
                }
            }
        }

    companion object {
        const val PREF_TAP_MODE = "aa_tap_mode"
        const val TAP_MODE_AUTO = "auto"
        const val TAP_MODE_FOLDER = "folder"
        const val TAP_MODE_ORIGINAL = "original"
        private const val TAP_MODE_ACTION = "action"

        private const val ROOT_ID = "root"
        private const val LYRICS_ID = "lyrics"
        /** Third tab: every line of the song, to scroll back and forward. */
        private const val ALL_ID = "all_lyrics"
        private const val ALL_MAX_ROWS = 400
        private const val JUMP_PREFIX = "jump_"
        private const val SWITCH_PREFIX = "switch_"
        private const val PREF_CLIENT_INFO = "aa_client_info"
        private const val ACTION_JUMP = "com.autolyrics.action.JUMP_TO_LINE"
        private const val AA_PACKAGE = "com.google.android.projection.gearhead"
        private val TRUSTED_CLIENTS = setOf(
            AA_PACKAGE,
            "com.android.systemui",
            "com.android.bluetooth",
            "com.google.android.bluetooth",
            "com.google.android.googlequicksearchbox",
            "com.google.android.carassistant",
            "com.android.car.media",
            "com.google.android.apps.automotive.templates.host"
        )
        private const val KARAOKE_LIST_THROTTLE_MS = 1000L
        private const val JUMP_REFRESH_DELAY_MS = 400L

        // androidx.media.utils.MediaConstants (custom browse actions), as strings so
        // they don't depend on the androidx.media version.
        private const val KEY_ACTION_LIMIT =
            "androidx.media.utils.MediaBrowserCompat.extras.CUSTOM_BROWSER_ACTION_LIMIT"
        private const val KEY_ACTION_ROOT_LIST = "androidx.media.utils.extras.CUSTOM_BROWSER_ACTION_ROOT_LIST"
        private const val KEY_ACTION_ID = "androidx.media.utils.extras.KEY_CUSTOM_BROWSER_ACTION_ID"
        private const val KEY_ACTION_LABEL = "androidx.media.utils.extras.KEY_CUSTOM_BROWSER_ACTION_LABEL"
        private const val KEY_ACTION_ICON_URI = "androidx.media.utils.extras.KEY_CUSTOM_BROWSER_ACTION_ICON_URI"
        private const val KEY_ITEM_ACTION_IDS = "androidx.media.utils.extras.CUSTOM_BROWSER_ACTION_ID_LIST"
        private const val KEY_ACTION_MEDIA_ITEM_ID = "androidx.media.utils.extras.KEY_CUSTOM_BROWSER_ACTION_MEDIA_ITEM_ID"
        private const val SYNC_MENU_ID = "sync_menu"
        private const val SYNC_MINUS_ID = "sync_minus"
        private const val SYNC_PLUS_ID = "sync_plus"
        private const val SYNC_STEP_MS = 50L
        private const val WINDOW_SIZE = 3
        private const val COMPACT_WINDOW_SIZE = 4
        private const val GROUP_TITLE_KEY = "android.media.browse.CONTENT_STYLE_GROUP_TITLE_HINT"
        private const val PLAIN_WINDOW_SIZE = 4
        private const val PAD_WIDTH = 60
        private const val NOTIFY_THROTTLE_MS = 500L
        private const val BROWSE_KARAOKE_WINDOW_MS = 600L
        private const val SUBTITLE_KARAOKE_WINDOW_MS = 300L
        private const val SESSION_REFRESH_MS = 1500L
        private const val POSITION_DRIFT_MS = 2000L
        /** Loop pace while asleep: cheap, yet the car catches up within a second. */
        private const val IDLE_LOOP_MS = 1_000L
        private const val PLAIN_LOOP_DELAY_MS = 2000L
    }

    override fun onCreate() {
        super.onCreate()
        mediaTracker = MediaTracker.getInstance(this)

        val prefs = getSharedPreferences("auto_lyrics_prefs", MODE_PRIVATE)
        aaKaraokeEnabled = prefs.getBoolean("aa_karaoke_enabled", true)
        aaOffsetMs = prefs.getLong("aa_offset_ms", 0L)
        aaLyricsAsTitle = prefs.getBoolean("aa_lyrics_as_title", true)
        aaCompactHeader = prefs.getBoolean("aa_compact_header", true)
        tapMode = prefs.getString(PREF_TAP_MODE, TAP_MODE_AUTO) ?: TAP_MODE_AUTO
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)

        mediaSession = MediaSessionCompat(this, "AutoLyrics").apply {
            setCallback(SessionCallback())
            isActive = true
        }
        sessionToken = mediaSession.sessionToken

        scope.launch {
            mediaTracker.state.collectLatest { state ->
                // A failure while building one update (odd cover art, a dead
                // session…) must not end this collector for good.
                try { updateMediaSession(state) } catch (e: Exception) { if (e is CancellationException) throw e }
                try { throttledNotifyChildren(state) } catch (e: Exception) { if (e is CancellationException) throw e }
            }
        }

        scope.launch {
            while (isActive) {
                // Asleep (省電模式, no car): check rarely instead of 5× a second.
                delay(if (mediaTracker.isWorking) 200 else IDLE_LOOP_MS)
                if (mediaTracker.isWorking) updateSubtitleKaraoke()
            }
        }

        scope.launch {
            while (isActive) {
                delay(if (mediaTracker.isWorking) PLAIN_LOOP_DELAY_MS else IDLE_LOOP_MS)
                val state = mediaTracker.state.value
                if (state.isPlaying && state.status == LyricsStatus.PLAIN_ONLY && state.lines.isNotEmpty()) {
                    throttledNotifyChildren(state)
                }
            }
        }

        scope.launch {
            while (isActive) {
                delay(if (mediaTracker.isWorking) SESSION_REFRESH_MS else IDLE_LOOP_MS)
                val state = mediaTracker.state.value
                if (state.isPlaying && state.track != null) {
                    mediaSession.isActive = true
                    pushPlaybackState(state)
                }
            }
        }
    }

    override fun onDestroy() {
        getSharedPreferences("auto_lyrics_prefs", MODE_PRIVATE)
            .unregisterOnSharedPreferenceChangeListener(prefsListener)
        handler.removeCallbacksAndMessages(null)
        scope.cancel()
        mediaSession.isActive = false
        mediaSession.release()
        super.onDestroy()
    }

    /**
     * Only Android Auto, the system and Bluetooth may browse: through this
     * service a client can seek / skip the music app and change settings.
     */
    private fun isTrustedClient(pkg: String, uid: Int): Boolean {
        if (uid == android.os.Process.myUid() || uid == android.os.Process.SYSTEM_UID) return true
        if (pkg !in TRUSTED_CLIENTS) return false
        // The package name must really belong to the calling uid (no spoofing).
        val owned = try { packageManager.getPackagesForUid(uid) } catch (_: Exception) { null }
        return owned?.contains(pkg) == true
    }

    override fun onGetRoot(
        clientPackageName: String,
        clientUid: Int,
        rootHints: Bundle?
    ): BrowserRoot? {
        if (!isTrustedClient(clientPackageName, clientUid)) return null
        val limit = rootHints?.getInt(KEY_ACTION_LIMIT, 0) ?: 0
        // Other media clients connect too: any client offering actions turns them on,
        // only Android Auto itself can turn them off.
        if (limit > 0) browseActionsSupported = true
        else if (clientPackageName == AA_PACKAGE) browseActionsSupported = false
        if (clientPackageName == AA_PACKAGE) mediaTracker.onCarClientBound()
        rememberClient(clientPackageName, limit)
        if (!browseActionsSupported) return BrowserRoot(ROOT_ID, null)

        val iconUri = IconProvider.uri(this, IconProvider.JUMP)
        val jumpAction = Bundle().apply {
            putString(KEY_ACTION_ID, ACTION_JUMP)
            // Spoken by accessibility / shown only if the action overflows into a menu.
            putString(KEY_ACTION_LABEL, "跳到這句")
            putString(KEY_ACTION_ICON_URI, iconUri)
        }
        val extras = Bundle().apply {
            putParcelableArrayList(KEY_ACTION_ROOT_LIST, arrayListOf(jumpAction))
        }
        return BrowserRoot(ROOT_ID, extras)
    }

    /** Keeps "package: limit" of the last few clients for the phone settings page. */
    private fun rememberClient(pkg: String, limit: Int) {
        if (pkg == packageName) return
        val prefs = getSharedPreferences("auto_lyrics_prefs", MODE_PRIVATE)
        val old = prefs.getString(PREF_CLIENT_INFO, "").orEmpty()
            .split('\n').filter { it.isNotBlank() && !it.startsWith("$pkg:") }
        val lines = (listOf("$pkg: $limit") + old).take(4)
        prefs.edit().putString(PREF_CLIENT_INFO, lines.joinToString("\n")).apply()
    }

    /** How lyric rows react to a tap right now: original, action button or folder. */
    private fun effectiveTapMode(): String = when (tapMode) {
        TAP_MODE_ORIGINAL -> TAP_MODE_ORIGINAL
        TAP_MODE_FOLDER -> TAP_MODE_FOLDER
        else -> if (browseActionsSupported) TAP_MODE_ACTION else TAP_MODE_FOLDER
    }

    override fun onCustomAction(action: String, extras: Bundle?, result: Result<Bundle>) {
        if (action != ACTION_JUMP) {
            super.onCustomAction(action, extras, result)
            return
        }
        val itemId = extras?.getString(KEY_ACTION_MEDIA_ITEM_ID)
        val index = itemId?.removePrefix("line_")?.toIntOrNull()
        if (index != null) seekToLine(index)
        result.sendResult(Bundle())
    }

    /** Seeks the player to a synced lyric line and refreshes the lyrics page soon after. */
    private fun seekToLine(index: Int) {
        val state = mediaTracker.state.value
        if (state.status != LyricsStatus.FOUND) return
        val line = state.lines.getOrNull(index) ?: return
        // Lines show at raw + phone offset + AA offset >= timeMs, so seek to the raw time.
        val target = (line.timeMs - state.offsetMs - aaOffsetMs).coerceAtLeast(0)
        getActiveMediaController()?.transportControls?.seekTo(target)
        handler.postDelayed({ forceRefresh() }, JUMP_REFRESH_DELAY_MS)
    }

    /** Opening a sub page runs its action once ("jump_" seeks, "switch_" changes source). */
    private fun handleSubPage(parentId: String) {
        if (!handledPages.add(parentId)) return
        if (handledPages.size > 200) {
            handledPages.clear()
            handledPages.add(parentId)
        }
        pageGen++
        if (parentId.startsWith(SWITCH_PREFIX)) {
            mediaTracker.refetchFromOtherSource()
            return
        }
        val index = parentId.removePrefix(JUMP_PREFIX).substringBefore('_').toIntOrNull() ?: return
        seekToLine(index)
        // Folder rows carry pageGen: refresh the full list so the next tap on the
        // same line has a new id and is not mistaken for a reload.
        if (effectiveTapMode() == TAP_MODE_FOLDER) {
            handler.postDelayed({ notifyChildrenChanged(ALL_ID) }, JUMP_REFRESH_DELAY_MS)
        }
    }

    private fun notifyLyricsPages() {
        notifyChildrenChanged(LYRICS_ID)
        if (activeLyricsPage != LYRICS_ID) notifyChildrenChanged(activeLyricsPage)
        notifyChildrenChanged(SYNC_MENU_ID)
    }

    override fun onLoadChildren(
        parentId: String,
        result: Result<MutableList<MediaBrowserCompat.MediaItem>>
    ) {
        val state = mediaTracker.state.value
        val items = mutableListOf<MediaBrowserCompat.MediaItem>()
        currentGroupTitle = null

        if (parentId == SYNC_MENU_ID) {
            buildSyncMenu(state, items)
            result.sendResult(items)
            return
        }

        if (parentId == SYNC_MINUS_ID || parentId == SYNC_PLUS_ID) {
            result.sendResult(items)
            return
        }

        if (parentId == ALL_ID) {
            buildingSubPage = false
            buildAllLyrics(state, items)
            result.sendResult(items)
            return
        }

        if (parentId == ROOT_ID) {
            // Tabs: lyrics first so Android Auto opens on it, then the whole song, then sync.
            items.add(buildBrowsableItem(LYRICS_ID, "Lyrics", ""))
            items.add(buildBrowsableItem(ALL_ID, "全部歌詞", ""))
            items.add(buildBrowsableItem(SYNC_MENU_ID, "⟳ Sync", "Adjust offset"))
            result.sendResult(items)
            return
        }

        val isSwitchPage = parentId.startsWith(SWITCH_PREFIX)
        if (parentId.startsWith(JUMP_PREFIX) || isSwitchPage) {
            handleSubPage(parentId)
            activeLyricsPage = parentId
        } else if (parentId != LYRICS_ID) {
            result.sendResult(items)
            return
        }
        // Rows on a sub page are never folders, so there is only ever one level
        // to go back from.
        buildingSubPage = parentId != LYRICS_ID
        if (isSwitchPage) addSwitchStatus(mediaTracker.state.value, items)

        when (state.status) {
            LyricsStatus.NO_MEDIA -> {
                items.add(buildTextItem("no_media", "Play a song to see lyrics"))
            }
            LyricsStatus.LOADING -> {
                addTrackHeader(state, items)
                items.add(buildTextItem("loading", "Loading lyrics…"))
            }
            LyricsStatus.NOT_FOUND -> {
                addTrackHeader(state, items)
                items.add(buildTextItem("not_found", "No lyrics found for this track"))
            }
            LyricsStatus.ERROR -> {
                addTrackHeader(state, items)
                items.add(buildTextItem("error", "Error loading lyrics"))
            }
            LyricsStatus.FOUND -> {
                addTrackHeader(state, items)
                buildWindowedLyrics(state, items)
            }
            LyricsStatus.PLAIN_ONLY -> {
                addTrackHeader(state, items)
                if (state.lines.isEmpty()) {
                    items.add(buildTextItem("empty", "♪"))
                } else {
                    val durationMs = state.track?.durationMs ?: 0
                    val posMs = try {
                        mediaTracker.getCurrentPositionMs().coerceAtLeast(0)
                    } catch (_: Exception) { 0L }

                    val estimatedIdx = if (durationMs > 0) {
                        ((posMs.toFloat() / durationMs) * state.lines.size).toInt()
                            .coerceIn(0, state.lines.size - 1)
                    } else { 0 }

                    val half = PLAIN_WINDOW_SIZE / 2
                    val winStart = maxOf(0, estimatedIdx - half)
                    val winEnd = minOf(state.lines.size, winStart + PLAIN_WINDOW_SIZE)
                    val adjStart = maxOf(0, winEnd - PLAIN_WINDOW_SIZE)

                    for (i in adjStart until winEnd) {
                        val text = state.lines[i].text.ifBlank { "♪" }
                        val trans = state.translatedLines?.getOrNull(i)?.takeIf { it.isNotBlank() }
                        items.add(buildTextItem("line_$i", "    $text", pad = true, subtitle = trans))
                    }
                }
            }
        }

        buildingSubPage = false
        result.sendResult(items)
    }

    /** Sync tab → "換來源重抓" page: says what happened above the lyrics. */
    private fun addSwitchStatus(state: LyricsState, items: MutableList<MediaBrowserCompat.MediaItem>) {
        val message = if (state.switchingSource) "換來源中…" else state.switchMessage ?: "換來源中…"
        items.add(buildTextItem("switch_status", "⟳ $message"))
    }

    /**
     * The whole song as one list (scroll back to lines already sung, or ahead).
     * Android Auto cannot scroll a list to "now", so this page is not redrawn on
     * every line: only when the song, its lyrics or a translation changes.
     * Tapping a row does what a row on the Lyrics tab does (jump to that line).
     */
    private fun buildAllLyrics(state: LyricsState, items: MutableList<MediaBrowserCompat.MediaItem>) {
        when (state.status) {
            LyricsStatus.NO_MEDIA -> { items.add(buildTextItem("no_media", "Play a song to see lyrics")); return }
            LyricsStatus.LOADING -> { items.add(buildTextItem("loading", "Loading lyrics…")); return }
            LyricsStatus.NOT_FOUND -> { items.add(buildTextItem("not_found", "No lyrics found for this track")); return }
            LyricsStatus.ERROR -> { items.add(buildTextItem("error", "Error loading lyrics")); return }
            else -> Unit
        }
        if (state.lines.isEmpty()) {
            items.add(buildTextItem("empty", "♪"))
            return
        }
        state.track?.let { t ->
            currentGroupTitle = if (t.artist.isNotBlank()) "${t.title}  ·  ${t.artist}" else t.title
        }
        val synced = state.status == LyricsStatus.FOUND
        for (i in 0 until minOf(state.lines.size, ALL_MAX_ROWS)) {
            val line = state.lines[i]
            val text = line.text.ifBlank { "♪" }
            val trans = state.translatedLines?.getOrNull(i)?.takeIf { it.isNotBlank() }
            items += if (synced) {
                // The time in front tells where in the song a line is.
                buildLyricRow(i, "${formatTime(line.timeMs)}   $text", trans)
            } else {
                buildTextItem("line_$i", "    $text", pad = true, subtitle = trans)
            }
        }
    }

    private fun buildSyncMenu(
        state: LyricsState,
        items: MutableList<MediaBrowserCompat.MediaItem>
    ) {
        val sourceName = state.source.substringBefore(" · ").ifBlank { "—" }
        items.add(buildBrowsableItem("$SWITCH_PREFIX$pageGen", "⟳ 換來源重抓", "目前：$sourceName"))

        val sign = if (aaOffsetMs >= 0) "+" else ""
        items.add(buildTextItem("sync_offset", "AA Offset: ${sign}${aaOffsetMs}ms"))

        if (state.lines.isNotEmpty()) {
            val posMs = getAaPositionMs()
            val idx = if (state.status == LyricsStatus.FOUND) {
                findLineIndex(state.lines, posMs).coerceAtLeast(0)
            } else {
                val durationMs = state.track?.durationMs ?: 0
                if (durationMs > 0) {
                    ((posMs.toFloat() / durationMs) * state.lines.size).toInt()
                        .coerceIn(0, state.lines.size - 1)
                } else 0
            }

            val curLine = state.lines.getOrNull(idx)
            val curText = if (curLine != null && aaKaraokeEnabled && curLine.words.isNotEmpty()) {
                buildKaraokeText(curLine, idx, posMs, BROWSE_KARAOKE_WINDOW_MS)
            } else {
                curLine?.text ?: "♪"
            }
            val curTrans = state.translatedLines?.getOrNull(idx)?.takeIf { it.isNotBlank() }
            items.add(buildTextItem("sync_cur", "▶  $curText", pad = true, subtitle = curTrans))
            val nextTrans = state.translatedLines?.getOrNull(idx + 1)?.takeIf { it.isNotBlank() }
            items.add(buildTextItem("sync_next", "    ${state.lines.getOrNull(idx + 1)?.text ?: ""}", pad = true, subtitle = nextTrans))
        }

        items.add(buildTextItem(SYNC_MINUS_ID, "⏪  − 50ms"))
        items.add(buildTextItem(SYNC_PLUS_ID, "⏩  + 50ms"))
    }

    /** "artist · 0:30 / 4:46 · ⟳ Synced" */
    private fun headerDetails(state: LyricsState): String {
        val track = state.track ?: return ""
        return buildString {
            append(track.artist)
            val posMs = try {
                mediaTracker.getCurrentPositionMs().coerceAtLeast(0)
            } catch (_: Exception) { -1L }
            if (posMs >= 0 && track.durationMs > 0) {
                append("  ·  ")
                append(formatTime(posMs))
                append(" / ")
                append(formatTime(track.durationMs))
            }
            val typeLabel = lyricsTypeLabel(state)
            if (typeLabel.isNotBlank()) {
                append("  ·  ")
                append(typeLabel)
            }
        }
    }

    private fun addTrackHeader(
        state: LyricsState,
        items: MutableList<MediaBrowserCompat.MediaItem>
    ) {
        val track = state.track ?: return
        val subtitle = headerDetails(state)

        if (aaCompactHeader) {
            // Song info becomes a small section title above the lyric rows instead of
            // a full-height row with album art, leaving more room for lyrics.
            currentGroupTitle = "${track.title}  ·  $subtitle"
            return
        }

        val descBuilder = MediaDescriptionCompat.Builder()
            .setMediaId("header")
            .setTitle(track.title)
            .setSubtitle(subtitle)

        val headerArt = state.albumArt ?: lastAlbumArt
        headerArt?.let { art ->
            descBuilder.setIconBitmap(art)
        }

        items.add(
            MediaBrowserCompat.MediaItem(
                descBuilder.build(),
                MediaBrowserCompat.MediaItem.FLAG_PLAYABLE
            )
        )
    }

    private fun formatTime(ms: Long): String {
        val totalSec = ms / 1000
        val min = totalSec / 60
        val sec = totalSec % 60
        return "%d:%02d".format(min, sec)
    }

    private fun buildWindowedLyrics(
        state: LyricsState,
        items: MutableList<MediaBrowserCompat.MediaItem>
    ) {
        val lines = state.lines
        if (lines.isEmpty()) {
            items.add(buildTextItem("empty", "♪"))
            return
        }

        val posMs = getAaPositionMs()
        val aaCurrentIdx = findLineIndex(lines, posMs).coerceAtLeast(0)
        val (adjustedStart, windowEnd) = syncedWindow(aaCurrentIdx, lines.size)

        for (i in adjustedStart until windowEnd) {
            val line = lines[i]
            val isCurrent = i == aaCurrentIdx
            val prefix = if (isCurrent) "▶  " else "    "

            val text = if (isCurrent && aaKaraokeEnabled && line.words.isNotEmpty()) {
                buildKaraokeText(line, i, posMs, BROWSE_KARAOKE_WINDOW_MS)
            } else {
                line.text.ifBlank { "♪" }
            }

            val trans = state.translatedLines?.getOrNull(i)?.takeIf { it.isNotBlank() }
            items.add(buildLyricRow(i, "$prefix$text", trans))
        }
    }

    /** A synced lyric row; what a tap does depends on [effectiveTapMode]. */
    private fun buildLyricRow(index: Int, text: String, subtitle: String?): MediaBrowserCompat.MediaItem {
        val mode = effectiveTapMode()
        return when (if (buildingSubPage && mode == TAP_MODE_FOLDER) TAP_MODE_ORIGINAL else mode) {
            TAP_MODE_FOLDER -> buildTextItem(
                "$JUMP_PREFIX${index}_$pageGen", text, pad = true, subtitle = subtitle,
                flags = MediaBrowserCompat.MediaItem.FLAG_BROWSABLE
            )
            TAP_MODE_ACTION -> buildTextItem(
                "line_$index", text, pad = true, subtitle = subtitle, actionIds = arrayListOf(ACTION_JUMP)
            )
            else -> buildTextItem("line_$index", text, pad = true, subtitle = subtitle)
        }
    }

    /**
     * Which synced lines to show: compact mode shows 1 previous, the current
     * and 2 upcoming lines; classic mode shows 3 lines centred on the current.
     */
    private fun syncedWindow(currentIdx: Int, total: Int): Pair<Int, Int> {
        val size = if (aaCompactHeader) COMPACT_WINDOW_SIZE else WINDOW_SIZE
        val before = if (aaCompactHeader) 1 else size / 2
        val start = maxOf(0, currentIdx - before)
        val end = minOf(total, start + size)
        return maxOf(0, end - size) to end
    }

    private fun buildTextItem(
        id: String,
        text: String,
        pad: Boolean = false,
        subtitle: String? = null,
        flags: Int = MediaBrowserCompat.MediaItem.FLAG_PLAYABLE,
        actionIds: ArrayList<String>? = null
    ): MediaBrowserCompat.MediaItem {
        val title = if (pad) text.padEnd(PAD_WIDTH) else text
        val builder = MediaDescriptionCompat.Builder()
            .setMediaId(id)
            .setTitle(title)
        if (!subtitle.isNullOrBlank()) builder.setSubtitle(subtitle)
        val group = currentGroupTitle
        if (group != null || actionIds != null) {
            builder.setExtras(Bundle().apply {
                group?.let { putString(GROUP_TITLE_KEY, it) }
                actionIds?.let { putStringArrayList(KEY_ITEM_ACTION_IDS, it) }
            })
        }
        return MediaBrowserCompat.MediaItem(builder.build(), flags)
    }

    private fun buildBrowsableItem(id: String, title: String, subtitle: String): MediaBrowserCompat.MediaItem {
        return MediaBrowserCompat.MediaItem(
            MediaDescriptionCompat.Builder()
                .setMediaId(id)
                .setTitle(title)
                .setSubtitle(subtitle.ifBlank { null })
                .build(),
            MediaBrowserCompat.MediaItem.FLAG_BROWSABLE
        )
    }

    private fun lyricsTypeLabel(state: LyricsState): String {
        val lang = state.detectedLanguage?.uppercase()
        val suffix = if (lang != null) " · $lang" else ""
        return when (state.status) {
            LyricsStatus.FOUND -> {
                val hasKaraoke = state.lines.any { it.words.isNotEmpty() }
                if (hasKaraoke && aaKaraokeEnabled) "⟳ Karaoke$suffix" else "⟳ Synced$suffix"
            }
            LyricsStatus.PLAIN_ONLY -> "⟳ Not synced$suffix"
            else -> "⟳ Sync"
        }
    }

    // --- Karaoke helpers ---

    private fun getAaPositionMs(): Long {
        return try {
            mediaTracker.getCurrentPositionMs() + aaOffsetMs
        } catch (_: Exception) {
            0L
        }
    }

    private fun findLineIndex(lines: List<LyricLine>, posMs: Long): Int {
        var idx = -1
        for (i in lines.indices) {
            if (lines[i].timeMs <= posMs) idx = i
            else break
        }
        return idx
    }

    private fun buildKaraokeText(line: LyricLine, lineIdx: Int, posMs: Long, windowMs: Long): String {
        val words = line.words
        if (words.isEmpty()) return line.text

        var currentIdx = -1
        for (i in words.indices) {
            if (words[i].timeMs <= posMs) currentIdx = i
            else break
        }
        if (currentIdx < 0) return line.text

        val sameLine = lineIdx == lastKaraokeLineIdx
        if (sameLine && currentIdx <= lastKaraokeWordIdx && lastKaraokeText != null) {
            return lastKaraokeText!!
        }

        var endIdx = currentIdx
        for (i in (currentIdx + 1) until words.size) {
            if (words[i].timeMs <= posMs + windowMs) endIdx = i
            else break
        }

        if (sameLine) {
            endIdx = maxOf(endIdx, lastKaraokeWordIdx)
        }

        lastKaraokeLineIdx = lineIdx
        lastKaraokeWordIdx = currentIdx
        val sb = StringBuilder()
        for (i in words.indices) {
            if (i == currentIdx) sb.append("【")
            sb.append(words[i].text)
            if (i == endIdx) sb.append("】")
            if (i < words.size - 1 && spaceBetween(words[i].text, words[i + 1].text)) sb.append(" ")
        }
        lastKaraokeText = sb.toString()
        return lastKaraokeText!!
    }

    /** Karaoke pieces: a space between Latin words, none inside Chinese / Japanese. */
    private fun spaceBetween(a: String, b: String): Boolean =
        a.isNotEmpty() && b.isNotEmpty() && LrcParser.needsSpace(a.last(), b.first())

    private fun resetKaraokeState() {
        lastKaraokeLineIdx = -1
        lastKaraokeWordIdx = -1
        lastKaraokeText = null
    }

    /** Returns (original lyric, translation) for the line that is playing now, or null. */
    private fun currentLyricPair(state: LyricsState): Pair<String, String?>? {
        val posMs = getAaPositionMs()

        if (state.status == LyricsStatus.FOUND) {
            val lineIdx = findLineIndex(state.lines, posMs)
            val line = state.lines.getOrNull(lineIdx) ?: return null
            val original = if (aaKaraokeEnabled && line.words.isNotEmpty()) {
                buildKaraokeText(line, lineIdx, posMs, SUBTITLE_KARAOKE_WINDOW_MS)
            } else {
                line.text
            }
            val trans = state.translatedLines?.getOrNull(lineIdx)?.takeIf { it.isNotBlank() }
            return original.ifBlank { "♪" } to trans
        }

        if (state.status == LyricsStatus.PLAIN_ONLY && state.lines.isNotEmpty()) {
            val durationMs = state.track?.durationMs ?: 0
            val idx = if (durationMs > 0) {
                ((posMs.toFloat() / durationMs) * state.lines.size).toInt()
                    .coerceIn(0, state.lines.size - 1)
            } else { 0 }
            val trans = state.translatedLines?.getOrNull(idx)?.takeIf { it.isNotBlank() }
            return state.lines[idx].text.ifBlank { "♪" } to trans
        }
        return null
    }

    private fun statusText(state: LyricsState): String = when (state.status) {
        LyricsStatus.LOADING -> "Loading lyrics…"
        LyricsStatus.NOT_FOUND -> "No lyrics found"
        LyricsStatus.ERROR -> "Error loading lyrics"
        else -> ""
    }

    /**
     * Decides what the AA media card / now-playing screen shows.
     * Large text = DISPLAY_TITLE, small text = DISPLAY_SUBTITLE.
     * With "lyrics as title" on, the current lyric is the large text and the
     * song name · artist moves to the small line.
     */
    private fun displayTexts(state: LyricsState): Pair<String, String> {
        val track = state.track ?: return "" to ""
        val songInfo = if (track.artist.isNotBlank()) "${track.title} · ${track.artist}" else track.title
        val lyric = currentLyricPair(state)

        if (aaLyricsAsTitle && lyric != null) {
            val (original, trans) = lyric
            val small = if (trans != null) "$trans  ·  $songInfo" else songInfo
            return original to small
        }

        val small = when {
            lyric != null -> lyric.second?.let { "${lyric.first}\n$it" } ?: lyric.first
            else -> statusText(state).ifBlank { track.artist }
        }
        return songInfo to small
    }

    // --- MediaSession management ---

    private fun buildBaseMetadata(state: LyricsState): MediaMetadataCompat.Builder {
        val metaBuilder = MediaMetadataCompat.Builder()

        state.track?.let { track ->
            metaBuilder.putString(MediaMetadataCompat.METADATA_KEY_TITLE, track.title)
            metaBuilder.putString(MediaMetadataCompat.METADATA_KEY_ARTIST, track.artist)
            metaBuilder.putString(MediaMetadataCompat.METADATA_KEY_ALBUM, track.album)
            if (track.durationMs > 0) {
                metaBuilder.putLong(MediaMetadataCompat.METADATA_KEY_DURATION, track.durationMs)
            }
        }

        val art = state.albumArt ?: lastAlbumArt
        if (art != null) lastAlbumArt = art
        prepareArt(art)
        val uri = artUri
        if (uri != null) {
            metaBuilder.putString(MediaMetadataCompat.METADATA_KEY_ALBUM_ART_URI, uri)
            metaBuilder.putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON_URI, uri)
        } else {
            artSmall?.let { metaBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, it) }
        }

        return metaBuilder
    }

    private var artSource: Bitmap? = null
    private var artSmall: Bitmap? = null
    private var artUri: String? = null

    /**
     * Once per cover: a small bitmap to show right away, then a content:// URI
     * (Android Auto's recommended way) so later metadata updates carry no image.
     */
    private fun prepareArt(art: Bitmap?) {
        if (art === artSource) return
        artSource = art
        artUri = null
        artSmall = null
        if (art == null) return
        val scale = 320f / maxOf(art.width, art.height)
        artSmall = try {
            if (scale < 1f) {
                // Some players hand over hardware bitmaps; copy them first.
                val soft = if (art.config == Bitmap.Config.HARDWARE) art.copy(Bitmap.Config.ARGB_8888, false) else art
                Bitmap.createScaledBitmap(soft, (soft.width * scale).toInt().coerceAtLeast(1), (soft.height * scale).toInt().coerceAtLeast(1), true)
            } else art
        } catch (_: Exception) {
            null
        }
        scope.launch(Dispatchers.IO) {
            val uri = IconProvider.saveArt(this@LyricsBrowserService, art) ?: return@launch
            withContext(Dispatchers.Main) {
                if (artSource === art) {
                    artUri = uri
                    updateMediaSession(mediaTracker.state.value)
                }
            }
        }
    }

    private fun applyDisplayTexts(
        metaBuilder: MediaMetadataCompat.Builder,
        texts: Pair<String, String>
    ) {
        val (large, small) = texts
        if (large.isNotBlank()) {
            metaBuilder.putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, large)
        }
        if (small.isNotBlank()) {
            metaBuilder.putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, small)
        }
    }

    private fun updateMediaSession(state: LyricsState) {
        val trackChanged = state.track?.title != displayedTrackTitle
        if (trackChanged) {
            mediaSession.isActive = true
            lastSubtitleText = null
            lastAlbumArt = null
            resetKaraokeState()
        }

        val metaBuilder = buildBaseMetadata(state)
        val texts = displayTexts(state)
        applyDisplayTexts(metaBuilder, texts)
        lastSubtitleText = "${texts.first}\u0000${texts.second}"

        pushMetadata(state, texts, metaBuilder, force = trackChanged)
        pushPlaybackState(state, force = trackChanged)
    }

    private fun updateSubtitleKaraoke() {
        val state = mediaTracker.state.value
        if (!state.isPlaying) return
        if (state.status != LyricsStatus.FOUND && state.status != LyricsStatus.PLAIN_ONLY) return

        val texts = displayTexts(state)
        val key = "${texts.first}\u0000${texts.second}"
        if (key == lastSubtitleText) return
        lastSubtitleText = key

        val metaBuilder = buildBaseMetadata(state)
        applyDisplayTexts(metaBuilder, texts)
        pushMetadata(state, texts, metaBuilder)
    }

    // --- Only tell Android Auto about real changes ---
    // Every update can make Android Auto switch its media card to this app, so
    // re-sending the same thing makes it fight the player's own card (flicker).

    private var sentMetaKey: String? = null
    private var sentPbState = -1
    private var sentPbPosition = 0L
    private var sentPbAt = 0L

    private fun pushMetadata(
        state: LyricsState,
        texts: Pair<String, String>,
        builder: MediaMetadataCompat.Builder,
        force: Boolean = false
    ) {
        val t = state.track
        val art = state.albumArt ?: lastAlbumArt
        val key = "${t?.title}\u0000${t?.artist}\u0000${t?.album}\u0000${t?.durationMs}\u0000" +
            "${texts.first}\u0000${texts.second}\u0000${artUri ?: art?.let { System.identityHashCode(it) }}"
        if (!force && key == sentMetaKey) return
        sentMetaKey = key
        mediaSession.setMetadata(builder.build())
    }

    /** Sends the playback state only when playing/paused changed or the position drifted 2 s. */
    private fun pushPlaybackState(state: LyricsState, force: Boolean = false) {
        val pb = buildPlaybackState(state)
        val now = android.os.SystemClock.elapsedRealtime()
        val expected = if (sentPbState == PlaybackStateCompat.STATE_PLAYING) {
            sentPbPosition + (now - sentPbAt)
        } else sentPbPosition
        if (!force && pb.state == sentPbState && kotlin.math.abs(pb.position - expected) < POSITION_DRIFT_MS) return
        sentPbState = pb.state
        sentPbPosition = pb.position
        sentPbAt = now
        mediaSession.setPlaybackState(pb)
    }

    private fun buildPlaybackState(state: LyricsState): PlaybackStateCompat {
        val pbState = if (state.isPlaying) {
            PlaybackStateCompat.STATE_PLAYING
        } else if (state.track != null) {
            PlaybackStateCompat.STATE_PAUSED
        } else {
            PlaybackStateCompat.STATE_NONE
        }

        // The player's real position: AA's seek bar sends it back unchanged in onSeekTo.
        val position = try {
            mediaTracker.rawPositionMs().coerceAtLeast(0)
        } catch (_: Exception) {
            0L
        }

        return PlaybackStateCompat.Builder()
            .setState(pbState, position, if (state.isPlaying) 1.0f else 0f)
            .setActions(
                PlaybackStateCompat.ACTION_PLAY or
                PlaybackStateCompat.ACTION_PAUSE or
                PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                PlaybackStateCompat.ACTION_PLAY_PAUSE or
                PlaybackStateCompat.ACTION_SEEK_TO
            )
            .build()
    }

    // --- Throttled browse tree updates ---

    private data class WindowInfo(val start: Int, val end: Int, val currentIdx: Int)

    private fun computeWindow(state: LyricsState): WindowInfo {
        val lines = state.lines
        if (lines.isEmpty()) return WindowInfo(-1, -1, -1)

        val isPlain = state.status == LyricsStatus.PLAIN_ONLY
        val currentIdx = if (isPlain) {
            val durationMs = state.track?.durationMs ?: 0
            val posMs = try {
                mediaTracker.getCurrentPositionMs().coerceAtLeast(0)
            } catch (_: Exception) { 0L }
            if (durationMs > 0) {
                ((posMs.toFloat() / durationMs) * lines.size).toInt()
                    .coerceIn(0, lines.size - 1)
            } else 0
        } else {
            val posMs = getAaPositionMs()
            findLineIndex(lines, posMs).coerceAtLeast(0)
        }

        if (!isPlain) {
            val (start, end) = syncedWindow(currentIdx, lines.size)
            return WindowInfo(start, end, currentIdx)
        }
        val winSize = PLAIN_WINDOW_SIZE
        val half = winSize / 2
        val windowStart = maxOf(0, currentIdx - half)
        val windowEnd = minOf(lines.size, windowStart + winSize)
        val adjustedStart = maxOf(0, windowEnd - winSize)
        return WindowInfo(adjustedStart, windowEnd, currentIdx)
    }

    private fun forceRefresh() {
        displayedWindowStart = -1
        displayedWindowEnd = -1
        displayedCurrentIdx = -1
        lastNotifyTime = 0L
        resetKaraokeState()
        notifyLyricsPages()
    }

    private fun throttledNotifyChildren(state: LyricsState) {
        val statusChanged = state.status != displayedStatus
        val trackChanged = state.track?.title != displayedTrackTitle

        if (trackChanged) {
            displayedWindowStart = -1
            displayedWindowEnd = -1
            displayedCurrentIdx = -1
            displayedStatus = state.status
            displayedTrackTitle = state.track?.title
            lastNotifyTime = System.currentTimeMillis()
            handler.removeCallbacksAndMessages(null)
            pendingNotify = false
            resetKaraokeState()
            displayedTranslated = state.translatedLines
            notifyLyricsPages()
            notifyChildrenChanged(ALL_ID)
            return
        }

        val win = computeWindow(state)
        // A different list of lines (new source, Traditional switch…) can keep
        // the same window indices, so the list itself is compared too.
        val sourceChanged = state.source != displayedSource ||
            state.switchMessage != displayedSwitchMessage ||
            state.lines !== displayedLines
        displayedSource = state.source
        displayedSwitchMessage = state.switchMessage
        displayedLines = state.lines
        if (sourceChanged) {
            // New lyrics from "換來源重抓" can keep the same window indices.
            displayedWindowStart = -1
            displayedWindowEnd = -1
        }
        // The full list only changes with the lines themselves, their status or a translation.
        if (sourceChanged || statusChanged || state.translatedLines !== displayedTranslated) {
            notifyChildrenChanged(ALL_ID)
        }
        displayedTranslated = state.translatedLines
        val windowChanged = win.start != displayedWindowStart || win.end != displayedWindowEnd
        val lineChanged = win.currentIdx != displayedCurrentIdx
        val karaokeActive = aaKaraokeEnabled && state.status == LyricsStatus.FOUND
            && state.lines.getOrNull(state.currentIndex)?.words?.isNotEmpty() == true

        if (!windowChanged && !lineChanged && !statusChanged && !karaokeActive) return

        displayedWindowStart = win.start
        displayedWindowEnd = win.end
        displayedCurrentIdx = win.currentIdx
        displayedStatus = state.status

        // Word-by-word changes alone refresh the list at most once a second: every
        // refresh cross-fades the rows on Android Auto (ghosted text).
        val gap = if (windowChanged || lineChanged || statusChanged) NOTIFY_THROTTLE_MS else KARAOKE_LIST_THROTTLE_MS
        val now = System.currentTimeMillis()
        val elapsed = now - lastNotifyTime

        if (elapsed >= gap) {
            handler.removeCallbacks(delayedNotify)
            pendingNotify = false
            lastNotifyTime = now
            notifyLyricsPages()
        } else {
            val due = lastNotifyTime + gap
            // A new line pulls an already waiting (karaoke-only) refresh earlier.
            if (!pendingNotify || due < pendingNotifyAt) {
                handler.removeCallbacks(delayedNotify)
                pendingNotify = true
                pendingNotifyAt = due
                handler.postDelayed(delayedNotify, due - now)
            }
        }
    }

    private var pendingNotifyAt = 0L
    private val delayedNotify = Runnable {
        pendingNotify = false
        lastNotifyTime = System.currentTimeMillis()
        notifyLyricsPages()
    }

    // --- Transport controls ---

    private fun getActiveMediaController(): MediaController? {
        // Control the same player whose lyrics are shown.
        mediaTracker.controller?.let { return it }
        val sessionManager = getSystemService(MEDIA_SESSION_SERVICE)
            as? android.media.session.MediaSessionManager ?: return null
        return try {
            val component = android.content.ComponentName(
                this, com.autolyrics.media.MediaListenerService::class.java
            )
            sessionManager.getActiveSessions(component)
                .firstOrNull { it.packageName != packageName && it.playbackState?.state == PlaybackState.STATE_PLAYING }
                ?: sessionManager.getActiveSessions(component)
                    .firstOrNull { it.packageName != packageName }
        } catch (_: SecurityException) {
            null
        }
    }

    private inner class SessionCallback : MediaSessionCompat.Callback() {
        override fun onPlay() {
            getActiveMediaController()?.transportControls?.play()
        }

        override fun onPause() {
            getActiveMediaController()?.transportControls?.pause()
        }

        override fun onSkipToNext() {
            getActiveMediaController()?.transportControls?.skipToNext()
        }

        override fun onSkipToPrevious() {
            getActiveMediaController()?.transportControls?.skipToPrevious()
        }

        override fun onStop() {
            getActiveMediaController()?.transportControls?.stop()
        }

        override fun onSeekTo(pos: Long) {
            getActiveMediaController()?.transportControls?.seekTo(pos)
        }

        override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) {
            if (mediaId == null) return

            if (mediaId == SYNC_MINUS_ID || mediaId == SYNC_PLUS_ID) {
                if (mediaId == SYNC_MINUS_ID) aaOffsetMs -= SYNC_STEP_MS
                else aaOffsetMs += SYNC_STEP_MS
                getSharedPreferences("auto_lyrics_prefs", MODE_PRIVATE)
                    .edit().putLong("aa_offset_ms", aaOffsetMs).apply()
                notifyLyricsPages()
                return
            }

            if (!mediaId.startsWith("line_")) return
            val index = mediaId.removePrefix("line_").toIntOrNull() ?: return
            seekToLine(index)
        }
    }
}
