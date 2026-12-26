# JW Library Android Auto Patches

Custom [Morphe](https://morphe.software/) patch project that adds native **Android Auto** media browsing and playback support to **JW Library** (`org.jw.jwlibrary.mobile`).

## Features

- **Native Android Auto Media App** (`<uses name="media" />`): Works safely while driving and parked on Android 8.0+.
- **4-Tab Car Browsing Interface**:
  - **Playlists** — Browse and play your JW Library playlists (from `Userdata/userData.db`) in order or shuffled, including audio-only playback of downloaded playlist videos (talks, dramas, Morning Worship) and trim offsets.
  - **Library** — Browse all downloaded audio grouped by publication (Bible audio in canonical book/chapter order, Watchtower, Awake!, Meeting Workbook, books, and brochures).
  - **Music** — Quick access to downloaded Kingdom songs, Original Songs, and Kingdom Melodies with 1-tap Shuffle All Music.
  - **Recent** — Recently played tracks, playback resumption on car reconnect, and Play/Shuffle All Downloaded Audio.
- **Live Sync with Phone Playback**: Hooks JW Library's native `AudioService` so any audio started on your phone (including streaming audio) mirrors immediately to Android Auto with title, artist, artwork, queue, and steering-wheel/head-unit controls.
- **Voice Search**: Supports Android Auto / Google Assistant `onPlayFromSearch` across playlists, publications, and track titles.
- **Patch Options**:
  - `includeVideoAudioInPlaylists` (default: `true`) — Allow audio-only playback of downloaded videos in your playlists.
  - `keepPlayingWhenSwiped` (default: `true`) — Prevent Android from stopping `AudioService` when JW Library is swiped away from Recents.

## Building Locally

```bash
./gradlew buildAndroid
./gradlew generatePatchesList
```

The compiled Morphe patch bundle is written to `patches/build/libs/patches-*.mpp`.

## Applying the Patch

1. Build the `.mpp` bundle (or publish a release on GitHub and add the repository as a custom Patch Source in Morphe Manager).
2. Patch **JW Library** (`org.jw.jwlibrary.mobile`, tested on **15.10**) with **Morphe Manager** or **Morphe Desktop**.
3. Install the patched APK on your Android device.
4. Enable sideloaded apps in Android Auto:
   - Open **Android Auto** settings on your phone.
   - Scroll to **Version** and tap it **10 times** to unlock Developer Mode.
   - Tap the **⋮** menu → **Developer settings** → enable **Unknown sources**.
   - Reconnect to Android Auto.

## License

Licensed under the [GNU General Public License v3.0](LICENSE). See [NOTICE](NOTICE) for GPLv3 Section 7 terms.
