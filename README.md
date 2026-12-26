# JW Library Morphe Patches

Custom [Morphe](https://morphe.software/) patch project for **JW Library** (`org.jw.jwlibrary.mobile`).

## Patches Included

### 1. Android Auto support
Adds native **Android Auto** media browsing, streaming, and playback support to JW Library:
- **4-Tab Car Browsing Interface**: **Playlists**, **Library**, **Music**, and **Recent** (with playback resumption).
- **Bible Audio (All 66 Books)**: Browse Hebrew-Aramaic and Christian Greek Scriptures by book and chapter directly inside **Library → Bible (Audio)** (or via voice search), playing locally downloaded chapters offline and streaming all other chapters over HTTPS.
- **Online Streaming & Offline Playback**: Browses JW Library's full online audio & music catalog (via Mediator & Pub-Media APIs) and streams directly over HTTPS without requiring prior downloads, while automatically using locally downloaded files when available.
- **Live Sync with Phone Playback**: Hooks JW Library's native `AudioService` so audio started on your phone mirrors to Android Auto with metadata, artwork, and head-unit controls.
- **Voice Search**: Supports Android Auto / Google Assistant `onPlayFromSearch` across both downloaded and online audio.
- **Options**:
  - `includeVideoAudioInPlaylists` (default: `true`) — Allow audio-only playback of videos in your playlists and online categories.
  - `keepPlayingWhenSwiped` (default: `true`) — Keep audio playing if JW Library is swiped away from Recents.

### 2. Meeting part start times
Adds a **Meetings** section to JW Library's native **Settings** screen and displays scheduled start times next to every part in the **Christian Life and Ministry** meeting workbook:
- **Settings → Meetings**:
  - **Show meeting part start times** toggle (on by default).
  - **Midweek meeting start time** picker (default `7:00 PM`, respects 12/24-hour device format).
  - **Weekend meeting start time** picker (default `10:00 AM`).
- **Automatic Schedule Calculation**: Calculates start times for Opening Song & Prayer, Opening Comments, Treasures From God's Word (including 1 min counsel after Bible Reading), Apply Yourself to the Field Ministry (including 1 min counsel after each student part), Middle Song, Living as Christians parts, Congregation Bible Study, Concluding Comments, and Closing Song & Prayer.
- **Live Updates**: Changing the start time or toggling the setting updates any open meeting workbook immediately.

### 3. Custom branding
Updates JW Library's display name and adaptive launcher icon so the patched app is clearly identified as Morphe:
- **Display Name**: Sets the app name in the launcher, App Info, and Android Auto to **JW Library Morphe** (customizable).
- **Launcher Icon**: Shifts the JW Library mark slightly upward and adds a teal **MORPHE** pill badge inside the adaptive icon safe zone.
- **Options**:
  - `appName` (default: `"JW Library Morphe"`) — Custom display name (leave blank to keep the original name).
  - `changeIcon` (default: `true`) — Add the Morphe badge to the adaptive launcher icon.

### 4. Extra highlight colors
Adds 6 additional highlight colors (**Red**, **Teal**, **Cyan**, **Lime**, **Indigo**, and **Brown**) to JW Library's text highlight picker for **12 total colors**:
- **2-Row Color Picker**: Displays the 6 new color swatches directly underneath the 6 built-in colors whenever the highlight palette is open (works on both phones and tablets, in light and dark modes).
- **Primary & Study Panes**: Renders custom highlights in both the main reading pane and the Study Pane, including blended overlaps with search results and text selections.
- **100% Backup-Safe**: Stores a closest built-in color index (`1–6`) in JW Library's SQLite database and persists the extended color mapping by `UserMarkGuid`, so `.jwlibrary` backups remain fully compatible with unpatched devices.

### 5. Cloud sync (Google Drive)
Adds automatic multi-device 3-way merge syncing via a shared Google Drive file (using Android's built-in Storage Access Framework — zero Google Cloud OAuth setup required):
- **Settings → Cloud Sync**:
  - **Google Drive sync file**: Create a new `jwlibrary-morphe-sync.json` file on Google Drive on your first device, then link that same file on your other devices.
  - **Sync now**: Trigger an immediate 3-way merge anytime.
  - **Auto-sync on app open**: Automatically merges changes in the background when opening or returning to JW Library.
- **True 3-Way Merge**: Merges **Notes** (Last-Write-Wins by `LastModified`), **Highlights** (`UserMark` + `BlockRange`), **Extra Highlight Colors**, **Tags**, **Favorites**, **Bookmarks**, and **Study Input Fields** across multiple devices — including deletions via tombstones without resurrecting removed items.

## Building Locally

```bash
./gradlew buildAndroid
./gradlew generatePatchesList
```

The compiled Morphe patch bundle is written to `patches/build/libs/patches-*.mpp`.

## Applying the Patches

1. In **Morphe Manager**, add this repository as a remote Patch Source:
   `https://github.com/p0isonra1n/jwlibrary-morphe-patches`
   (or quick-add: https://morphe.software/add-source?github=p0isonra1n/jwlibrary-morphe-patches)
2. Select **JW Library** (`org.jw.jwlibrary.mobile`, tested on **15.10**), patch, and install.
3. For Android Auto, enable **Unknown sources** in **Android Auto Developer Settings** (Android Auto settings → tap **Version** 10× → **⋮** → **Developer settings** → **Unknown sources**).

## License

Licensed under the [GNU General Public License v3.0](LICENSE). See [NOTICE](NOTICE) for GPLv3 Section 7 terms.
