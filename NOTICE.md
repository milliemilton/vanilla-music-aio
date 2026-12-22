# Notices and attribution

Vanilla Music AIO merges and modernizes the following upstream projects. All upstream
application code is licensed under the GNU General Public License v3.0 (GPLv3); see
`LICENSE`. New code written for this merged app is released under the same license.

| Upstream repository | Copyright | License |
|---|---|---|
| https://github.com/vanilla-music/vanilla | (C) 2010–2024 Christopher Eby, Adrian Ulrich and contributors | GPLv3 |
| https://github.com/vanilla-music/vanilla-music-tag-editor | (C) 2016–2018 Oleg `Kanedias` Chernovskiy | GPLv3 |
| https://github.com/vanilla-music/vanilla-music-lyrics-search | (C) 2016–2019 Oleg `Kanedias` Chernovskiy | GPLv3 |
| https://github.com/vanilla-music/vanilla-music-cover-fetch | (C) 2017–2019 Oleg `Kanedias` Chernovskiy | GPLv3 |
| https://github.com/vanilla-music/vanilla-music-metadata-fetch | (C) 2018–2019 Oleg `Kanedias` Chernovskiy | GPLv3 |
| https://github.com/vanilla-music/vanilla-music-plugin-commons | (C) 2018 Oleg `Kanedias` Chernovskiy | GPLv3 |
| https://github.com/vanilla-music/vanilla-headphone-detector (VanillaPlug) | (C) 2013–2015 Adrian Ulrich | GPLv3 |

## Changes for this all-in-one app

- Removed the external plugin broadcast/IPC handshake (`PluginUtils`, plugin receivers and
  manifest queries); tag editor, lyrics, cover art, metadata fetch and headphone detector
  are now regular in-app screens launched directly from the player menus and Settings.
- Rewrote the lyrics engine for **LRCLIB** (`https://lrclib.net/api/search` and `/api/get`)
  and added an LRC parser with synced scrolling lyrics, tap-to-seek and a Now Playing
  lyrics panel (tap album art).
- Reworked cover fetch to return multiple MusicBrainz / Cover Art Archive candidates plus
  embedded artwork in a 2-column selectable grid.
- Ported metadata fetch to Java with MusicBrainz text-search fallback and AcoustID
  fingerprinting via the arm64-v8a `fpcalc` library.
- Replaced storage handling with an Android 10–15 aware writer (MediaStore write consent,
  direct write, SAF folder fallback) and a verified cache-copy tag edit pipeline.
- Added "follow system" light/dark theme as the default and the flat charcoal/teal palette
  for the standard dark theme.
- Added the "Add-ons" preferences screen.

## Third-party dependencies

| Component | Source | License |
|---|---|---|
| jaudiotagger (Adonai Android fork 2.3.15) | https://jitpack.io/#Adonai/jaudiotagger | LGPL-2.1 (as upstream jaudiotagger) |
| fpcalc-android 1.0.2b | https://jitpack.io/#QuickLyric/fpcalc-android | Chromaprint / fpcalc (LGPL-2.1) |
| AndroidX (core, media, viewpager) | Google | Apache-2.0 |
| Material Components for Android | Google | Apache-2.0 |

## Online services

- **LRCLIB** (https://lrclib.net) — lyrics search. Free, no API key.
- **MusicBrainz** (https://musicbrainz.org) — metadata search/lookup. Data licensed CC0 /
  CC BY-NC-SA (see MusicBrainz terms).
- **Cover Art Archive** (https://coverartarchive.org) — cover art images.
- **AcoustID** (https://acoustid.org) — audio fingerprint lookup. Client key
  `Xh7wA9LRfS` is the public client key taken from the upstream metadata-fetch plugin.
