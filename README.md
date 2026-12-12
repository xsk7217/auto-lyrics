# Auto Lyrics

An Android Auto app that displays synced lyrics for the currently playing song, powered by [LRCLIB](https://lrclib.net/).

## v1.10.0 changes (fork)

- **Android Auto**: the current lyric line is now the large title on the media card / now-playing screen; song name · artist moved to the small subtitle (toggle in settings).
- **Multiple lyrics sources**: NetEase, QQ Music, KuGou, LRCLIB, SyncLRC, Musixmatch, YouTube Music. Enable with checkboxes and drag to reorder (phone → settings → "歌詞來源與進階設定"). First synced result wins.
- **Simplified → Traditional Chinese** conversion for lyrics (Android 10+ ICU).
- **Title-change guard**: players that write lyrics into the title (e.g. YT Music + Morphe "Third-party lyrics") no longer trigger endless re-fetching.
- **v1.10.1 — compact lyrics page**: on the AA lyrics list the song info is a small section title instead of a full row with album art, and 4 lyric lines are shown (1 previous, current, 2 upcoming). Toggle in settings.
- **v1.10.2 — messy video titles**: when nothing is found, retries with brackets / "MV" / "動態歌詞" removed and with titles like "薛之謙-天外之物" or "不遺憾 (…) - 李榮浩『…』" split into artist and song name (both orders). Results still have to pass the normal title/artist/duration check.
- **v1.10.3 — tabs & jump without leaving lyrics**: Android Auto opens on a "Lyrics" tab, "⟳ Sync" is the second tab. Each lyric row has a ▶ button (custom browse action) that jumps to that line without switching to the now-playing screen; on head units without custom browse actions, rows become folders that jump and open the same lyrics page. Settings → "車機點歌詞時": auto / folder mode / original.
- **v1.10.4 — song name in brackets**: titles like "周杰倫 Jay Chou【告白氣球 Love Confession】Official MV" are retried with the 【】「」『』《》 text as the song name, and mixed Chinese/English names also get a Chinese-only try ("告白氣球 / 周杰倫"). At most 4 extra tries per song.
- **v1.11.0 — phone lyrics search**: "🔍 搜尋歌詞 ／ 聽聲辨曲記錄" at the top of the phone screen. Type a song name (artist optional) to see its full lyrics, or tap one of the last 10 songs Pixel "Now Playing" (聽聲辨曲) recognised — read from its notification. Phone only; nothing is played.
- **v1.11.1 — switch lyrics source**: ⟳ icon next to the lyrics ⚙ on the phone, "⟳ 換來源重抓" in the AA Sync tab, and the settings button all retry with the *other* sources (each press moves on to the next; nothing else found → keep the current lyrics). The new lyrics are cached. AA folder mode now opens only one level (rows on that page are not folders). Action icon served as a content:// PNG; settings show which AA client connected and its action limit.
- **v1.11.2 — translation target & hints**: translation was always into English (English songs were skipped). Now pick the target on the phone ("翻譯成：繁體中文 ▾" — 繁體中文 / 簡體中文 / English / 日本語 / 한국어, default 繁體中文); lyrics already in that language are not translated. The switch and target apply to the current song at once, a hint line shows detecting / downloading model / "日文 → 繁體中文", and language detection uses 15 lines instead of 5.
- **v1.12.0 — glass UI**: new phone look — gradient background with a slowly drifting aurora, frosted-glass cards, a breathing glow behind the album art, the sung line in the accent color. Settings panel (⚙): 外觀 深色 / 淺色 / 跟隨系統 and 配色 靛紫 / 深海 / 夜空 / 石墨 (also the ◐ button in the header cycles the mode); font and font size kept; phone/AA delay controls moved into the panel. Applies to the main, search, settings and full-screen pages; album-cover tinting removed.
- **v1.12.1**: clearer tap feedback (buttons shrink slightly and spring back, ripple in the palette accent); quick phone-lyrics delay − / value / + (±0.5 s) on the main screen, left of 全螢幕歌詞.
- **v1.12.2**: bigger − / + delay buttons on the main screen; spacing between the ⟳ and ⚙ buttons.
- **v1.12.3**: messy-title fallback also splits "Artist- Song" (a space on one side of the dash is enough; "Anti-Hero" still stays whole) and drops " Ft. / feat. …" guest artists, e.g. "Maroon 5- Sugar (Remix) Ft. Nicki Minaj" → Sugar / Maroon 5.
- **v1.12.4**: main-screen toolbar fills the width with fixed 8dp gaps; − / + are wider and as tall as 全螢幕歌詞.
- **v1.12.5**: the − / + toolbar row is shorter: ⟳ and ⚙ shrink to 38dp, the same height as the other buttons.
- **v1.14.3 — "全部歌詞" tab**: a third Android Auto tab lists every line of the song (with its time, translations as subtitles) so lines already sung can be scrolled back to; Android Auto cannot scroll a list to "now", so this page is only redrawn when the song, its lyrics or a translation changes, not per line. Tapping a row does what a Lyrics-tab row does (jump to that line, per "車機點歌詞時").
- **v1.14.2 — ♪ rule**: the ♪ hiding is now fixed (the switch is gone) and a gap of 5 s or more between two lyric lines keeps one ♪ (a real intro / instrumental); shorter gaps and a ♪ at the very end of the song are dropped. The full-screen page shows ♪ during an intro of 5 s or more.
- **v1.14.1 — hide ♪ breaks (on by default)**: the empty lines LRC files put between phrases (shown as ♪ rows) are dropped once when a song's lyrics are shown, so the Android Auto list holds four real lyric lines instead of two. Switch in settings ("隱藏 ♪ 間奏標記"); the cache keeps the original lines, so turning it off restores them at once. During an instrumental the previous line stays on screen; the full-screen page shows the first line (no lone ♪) during the intro.
- **v1.14.0 — power saving (on by default)**: without Android Auto connected and with no app screen open, nothing is tracked — no position polling, no lyrics lookups, no translation, no prefetch; the Android Auto service loops slow to every 10 s. Connecting Android Auto (Google's car connection library, car UI mode, or Android Auto binding the service) or opening the app catches up with the playing song at once. Falling asleep waits 2 s (rotation / theme change), the song and its lyrics are kept while asleep, and an interrupted lookup or translation is finished on wake. Pixel Now Playing history keeps recording. Switch and live "Android Auto: connected?" status in settings.
- **v1.13.2 — localized titles**: the first time a song plays, YT Music may send its English title ("glass") and a second later the localized one ("玻璃"). That correction was thrown away as if it were a lyric-in-title player, so English lyrics and title stuck. One title change in the first 5 s of a song (on screen and in playback) is now taken as a correction (search again, show the new title), and while a song change is still pending the newest metadata wins.
- **v1.13.1 — every music app on Android Auto**: switching from one player to another (e.g. YT Music → Spotify) was only noticed when something on the phone happened to re-check, so the car kept showing the old player. Every player's play/pause is now watched and the one that starts playing is followed at once; one failing update (e.g. hardware-bitmap cover art) can no longer stop all later Android Auto updates; a switch clears what the previous player left pending.
- **v1.13.0 — review fixes**:
  - Lyrics matching: an unknown artist no longer accepts any similar title (the title must match exactly); song length is never a reason to reject (MV / live versions are longer), only a tie-breaker and a stand-in for differently written artist names; LRCLIB / SyncLRC results are checked too; empty metadata fields fall back to the next field and a late-arriving artist triggers a new search; prefetched lyrics are re-checked when played; cache keys use SHA-1; a new song with the same name and artist but another length from the player counts as a song change (the MV and the audio version share lyrics); release suffixes such as " - Remastered 2011" no longer stop a title match; lookups stop when cancelled; "換來源重抓" can no longer be overwritten by an older lookup.
  - Lyrics text: Japanese is no longer converted to Traditional Chinese; karaoke Chinese lines have no spaces between characters; `[offset:]` tags are honoured; more timestamp formats accepted; "纯音乐" placeholders ignored.
  - Android Auto: buffering no longer reported as paused (media-card flicker); metadata / playback state sent only on real changes; cover sent as a content:// URI; only Android Auto / system / Bluetooth may connect to the browser service; seek and progress no longer shifted by the lyric delay; seek / skip go to the followed player; karaoke-only list refreshes at most once a second; Morphe "MediaSession lyrics" detected by media id.
  - Phone: Tap to Sync offset sign fixed; permission warning readable in light mode; plain-lyrics scrolling no longer jumps back; auto-scroll lands on the real line; animations pause off screen; full-screen page no longer keeps the previous song's line; chip rows scroll on small screens; notification listener asks to rebind after being dropped.
- Sources other than LRCLIB use unofficial endpoints and may break at any time.

## Features

- **Synced lyrics on Android Auto** — shows the current lyric line with surrounding context, updated in real-time
- **Works with any music player** — Spotify, YouTube Music, Apple Music, Poweramp, etc.
- **Phone companion view** — see lyrics on your phone screen too
- **Automatic song detection** — picks up whatever is playing via media session APIs
- **Multi-strategy lyrics lookup** — tries exact match first, falls back to keyword search

## Architecture

```
MediaListenerService (NotificationListenerService)
    │
    ▼
MediaTracker (singleton, StateFlow)
    │   ├── detects song changes → LrcLibClient → LrcParser
    │   └── tracks playback position → updates current lyric index
    │
    ├─────────────────┐
    ▼                 ▼
LyricsScreen      MainActivity
(Android Auto)    (Phone UI)
```

## Setup

### Prerequisites

- Android Studio Hedgehog (2023.1.1) or newer
- Android SDK 34
- JDK 17
- A physical Android device (Android 8.0+)

### Build

1. Open the project in Android Studio
2. Sync Gradle
3. Build and install on your device:
   ```
   ./gradlew installDebug
   ```

### First-Time Setup

1. **Open Auto Lyrics** on your phone
2. **Grant notification access** — tap the button and enable "Auto Lyrics" in the system settings
3. **Play a song** in any music app
4. Lyrics will appear both on the phone and on Android Auto

### Testing with Android Auto Desktop Head Unit (DHU)

1. Install **Android Auto Desktop Head Unit emulator** from SDK Manager → SDK Tools
2. Enable **Developer mode** in the Android Auto app on your phone (tap version 10 times)
3. In Android Auto developer settings, enable **Unknown sources**
4. Start the DHU:
   ```
   cd $ANDROID_SDK/extras/google/auto/
   ./desktop-head-unit
   ```
5. Connect your phone via USB with the Android Auto companion app running
6. Auto Lyrics will appear in the app launcher on the DHU

### Using on a real car (sideloaded APK)

Since this app is installed outside the Play Store, Android Auto requires **developer mode** to show it:

1. Open the **Android Auto** app on your phone
2. Go to **Settings** → scroll to the bottom → tap **Version** 10 times rapidly
3. You'll see a toast saying "Developer mode enabled"
4. Tap the **⋮** (three-dot) menu at the top right → **Developer settings**
5. Enable **"Unknown sources"** (allows sideloaded apps on Android Auto)
6. Restart Android Auto or disconnect/reconnect to your car
7. **Auto Lyrics** should now appear in the Android Auto app launcher
8. Play music — lyrics appear automatically

## How It Works

1. **Media detection**: A `NotificationListenerService` grants access to `MediaSessionManager`, which provides the currently active media controllers
2. **Song identification**: When the song changes, metadata (title, artist, album, duration) is extracted from the `MediaController`
3. **Lyrics fetch**: The app queries [LRCLIB](https://lrclib.net/api) — first an exact match (`/api/get`), then a keyword search (`/api/search`) as fallback
4. **LRC parsing**: Synced lyrics in `[mm:ss.xx] text` format are parsed into timestamped lines
5. **Position tracking**: Playback position is calculated from the media session's last reported position + elapsed time, checked every 150ms
6. **Display**: On Android Auto, a `PaneTemplate` shows 4 lyric lines centered on the current one, marked with ▶. The screen refreshes only when the active line changes.

## Limitations

- **Android Auto app categories**: The app registers as an IOT-category Car App. For Google Play distribution, it would need to pass Android Auto app review.
- **Lyrics availability**: Not all songs have synced lyrics on LRCLIB. The app will show "No synced lyrics available" for missing tracks.
- **Player compatibility**: Most major music players expose media sessions correctly. Some niche players may not provide full metadata.
- **Streaming quality tags**: Some music apps (YouTube Music, Tidal, etc.) inject quality info like "Lossless" or "Hi-Res" into metadata fields. The app strips these automatically, but unusual formats may slip through.
- **Sideloaded apps on Android Auto**: Developer mode must be enabled in Android Auto settings to see sideloaded apps. See setup instructions above.

## License

MIT
