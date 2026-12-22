# Vanilla Music AIO

Vanilla Music userland, rebuilt as a **single all-in-one app**: the classic lightweight
Vanilla Music player plus the features of all its official add-ons built directly into the
player (no separate plugin APKs needed).

> Built for **arm64-v8a only** (ARM64 Android 8.0+ devices). The APK contains just the
> `arm64-v8a` native library (`libfpcalc.so` for AcoustID fingerprinting), which keeps the
> download small (~6 MB) and avoids legacy armeabi-v7a / x86 native library issues.

## Features

**Player (Vanilla Music)**
- Multiple playlists, grouping by artist/album/genre, plain filesystem browser
- ReplayGain, gapless playback, headset/Bluetooth controls, widgets, themes
- Lightweight, clutter-free UI; default theme **follows the system light/dark setting**
  (flat charcoal `#181818` with subtle teal `#26A69A` accent in dark mode)

**Built-in add-ons (accessible one tap away from Now Playing's overflow menu and the track context menu — no nested "Plugins" folder)**

| Add-on | What it does |
|---|---|
| **Tag editor** | Edit title, artist, album, album artist, genre, year, track, disc, composer, comment and lyrics in-app. Offers upgrading old ID3v2.2 tags to ID3v2.4. |
| **Fetch lyrics** | Searches **LRCLIB** (free, no API key) with compact result rows showing title, artist — album (duration) and a pill badge: `Synced` (teal) vs `Plain` (grey). Save to the audio tag (`LYRICS`), a sidecar `.lrc` file, or both. |
| **Synced lyrics on Now Playing** | Tap the album art to swap smoothly to the scrolling lyrics panel right in the centre area: current line bright with a subtle teal left accent bar, surrounding lines dimmed, auto-scroll, **tap any timestamped line to seek**, and a small corner cover thumbnail to flip back to the album art. Falls back to plain lyrics when untimed. |
| **Fetch cover** | Multiple artwork candidates from **MusicBrainz / Cover Art Archive** (plus the currently embedded cover) shown in a 2-column grid with teal selection border + checkmark and caption like `1000×1000 · Cover Art Archive`. Bottom **Apply** embeds the chosen cover into the track; long-press (or tap the selected item) previews it; "Save folder.jpg" writes an album cover file next to the track. |
| **Fetch metadata** | **AcoustID** audio fingerprint lookup (Chromaprint via `fpcalc`, arm64-v8a) with a **MusicBrainz text-search fallback**. Pick a match, edit the suggested fields, then save tags (optionally with cover art). |
| **Headphone detector** | Optional (off by default) auto-start of playback when wired headphones are plugged in. |

**Lyrics settings** (Settings → Add-ons): lyrics text size, auto-scroll toggle, tap album
art for lyrics toggle, headphone auto-play toggle.

## Android 10–15 storage handling

Editing tags or writing sidecar files (`<track>.lrc`, `folder.jpg`) never writes directly
over the original audio file:

1. Edits are made on a private cache copy with jaudiotagger and verified.
2. **Android 11+**: the system MediaStore "allow modify this file" consent is requested
   (`MediaStore.createWriteRequest`), then the verified copy replaces the original.
3. **Android 10 and below**: direct write is attempted (legacy external storage flag is
   kept for Android 10).
4. If the file is on a read-only/external SD card or a folder that cannot be written
   directly, the app asks once for folder access (SAF tree, persisted) and writes through it.
5. New `folder.jpg` images are inserted through MediaStore on Android 10+ where possible
   (no prompt needed).

Permissions used: `READ_MEDIA_AUDIO` / `READ_MEDIA_IMAGES` (API 33+),
`READ_EXTERNAL_STORAGE` / `WRITE_EXTERNAL_STORAGE` (legacy), `INTERNET` (lyrics, cover art,
metadata), `POST_NOTIFICATIONS`, foreground playback.

## Downloads

Every push builds a minified, resource-shrunk **release APK signed with the standard
Android debug keystore** (installs directly on devices — no "app not installed" errors).
Download it from the GitHub Actions run's **Artifacts**:
`vanilla-music-aio-arm64-v8a-release` → `VanillaMusicAIO-1.3.2-aio-arm64-v8a.apk`.

## Building

Requirements: JDK 17 and Android SDK Platform 35 + Build-Tools 35.0.0.

```bash
./gradlew assembleRelease      # minified + resource-shrunk release APK (arm64-v8a)
./gradlew assembleDebug        # debug APK
```

The output APK is `app/build/outputs/apk/release/app-release.apk`. The GitHub Actions
workflow (`.github/workflows/build.yml`) runs the same build on `ubuntu-latest` and uploads
the APK as an artifact.

## Known limitations

- **Not tested on a physical Android device** (built and verified only by compilation,
  APK inspection, signing verification and local JVM tests of LRC parsing / LRCLIB and
  Cover Art Archive clients).
- **arm64-v8a only** by design. 32-bit and x86 devices are not supported.
- AcoustID fingerprinting relies on the prebuilt `fpcalc` native library from
  `com.github.QuickLyric:fpcalc-android` (arm64-v8a). If it cannot load, metadata fetch
  silently falls back to MusicBrainz text search.
- Headphone auto-start: Android 12+ may block starting a foreground playback service from a
  background broadcast; the app catches this and shows a message instead of crashing.
- On Android 10, MediaStore's one-tap write consent API is not available; if direct write
  is not allowed for a file the app will ask for folder access (SAF).
- Non-DSD/ogg/opus tag editing depends on jaudiotagger format support (MP3, FLAC, M4A/MP4,
  OGG Vorbis are supported; some formats may reject certain fields).
- `.lrc` sidecar files are not indexed by MediaStore, so they are written either directly
  (Android 10 and below) or through the one-time SAF folder grant.

## Licences & credits

GPLv3 — see `LICENSE` and `NOTICE.md`. This project is a merged, modernized derivative of
the official Vanilla Music add-ons, all GPLv3:

- Vanilla Music (`vanilla-music/vanilla`)
- Tag Editor (`vanilla-music/vanilla-music-tag-editor`)
- Lyrics Search (`vanilla-music/vanilla-music-lyrics-search`)
- Cover Fetch (`vanilla-music/vanilla-music-cover-fetch`)
- Metadata Fetch (`vanilla-music/vanilla-music-metadata-fetch`)
- Plugin Commons (`vanilla-music/vanilla-music-plugin-commons`)
- Headphone Detector / VanillaPlug (`vanilla-music/vanilla-headphone-detector`)

Third-party services/libraries: LRCLIB, MusicBrainz, Cover Art Archive, AcoustID,
jaudiotagger (Android fork by Adonai), fpcalc-android by QuickLyric (Chromaprint).
