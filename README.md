# NOPE

A minimal, native Android music home-screen widget built in Kotlin with Jetpack Compose, Material 3, Android Palette, DataStore Preferences, and direct native `RemoteViews`.

## Features

- **Full-bleed album art card** — Edge-to-edge album artwork with `18dp` rounded corners, a subtle hairline border, and a smooth dark bottom scrim tinted dynamically from the cover art using `androidx.palette:palette:1.1.0`.
- **Crisp typography** — Renders track title and artist using bundled **Space Grotesk** (`assets/nope_fonts/SpaceGrotesk-Regular.ttf`).
- **Live progress bar & timestamps** — Smoothly advancing track with a soft-shadowed circular dot thumb and tabular-numeral `m:ss` elapsed/total timestamps (`tnum`), pushed via lightweight `AppWidgetManager.partiallyUpdateAppWidget` updates (~250 bytes) every second only while playing with the screen on.
- **Interactive controls** — Centered `Previous`, `Play/Pause`, and `Next` controls plus a `Heart / Like` button (`Add to collection` / `Remove from collection`), circular Material ripple feedback, and optimistic state updates for instant tap response.
- **Direct tap-to-seek** — 10 seamless tap-to-seek zones along the widget progress bar (Android `RemoteViews` restricts continuous drag gestures on launchers), plus a spring-animated hold-to-grow dot scrubber inside the app's live preview.
- **Responsive widget layouts** — Automatically adapts across `4×2` (default wide), `4×3`/`4×4+` (tall poster), `2×2` (compact square), and `4×1` (compact wide bar), with a custom widget picker `previewLayout`.
- **System-wide media support** — Works with Spotify, Apple Music, YouTube Music, and other active Android `MediaSession` players via `NotificationListenerService`.

## Tech Stack

- **Language**: Kotlin (AGP 9.1 built-in Kotlin + Compose compiler plugin)
- **Min SDK**: 31 (Android 12) · **Compile SDK**: 37 · **Target SDK**: 36
- **UI**: Jetpack Compose (`compose-bom:2026.12.00`) + Material 3
- **Widget Engine**: Native `AppWidgetProvider` + `RemoteViews` (`MusicRemoteViewsUpdater`) with Canvas-composited artwork & scrim (`MusicWidgetBitmapRenderer`)
  > Initially prototyped with Jetpack Glance 1.2.0, then migrated to direct `RemoteViews` to eliminate `SessionWorker` 45 s timeouts and achieve instant transport feedback + partial progress updates.
- **Storage & Colors**: DataStore Preferences `1.3.0`, Palette `1.1.0`

## Setup & Build

1. Ensure `local.properties` points to your local Android SDK (`sdk.dir=...`).
2. Build the debug APK:
   ```powershell
   .\gradlew.bat assembleDebug --no-daemon
   ```
3. Install on a connected device/emulator:
   ```powershell
   adb install -r app\build\outputs\apk\debug\app-debug.apk
   ```
4. Launch **NOPE**, tap **Enable Access** to grant **Notification Access**, start playing music, and add the **NOPE Player** widget to your home screen.

> **Tip**: On OEM skins like Samsung One UI or Vivo, set NOPE's battery usage to **Unrestricted** if background progress updates ever pause.

## Project Structure

```text
app/src/main/
├── assets/nope_fonts/          # Bundled Space Grotesk TTF (+ README for custom fonts)
├── java/com/zarul/nope/
│   ├── MainActivity.kt
│   └── ui/
│       ├── player/
│       │   ├── AlbumPaletteExtractor.kt
│       │   ├── MusicModels.kt
│       │   ├── MusicPlayerSection.kt
│       │   ├── MusicRemoteViewsUpdater.kt
│       │   ├── MusicRepository.kt
│       │   ├── MusicWidget.kt
│       │   ├── MusicWidgetBitmapRenderer.kt
│       │   ├── MusicWidgetReceiver.kt
│       │   └── NopeNotificationListenerService.kt
│       ├── settings/SettingsDashboardScreen.kt
│       └── theme/{Color,Theme,Type}.kt
└── res/
    ├── drawable/               # Vector icons, ripples, progress & preview drawables
    ├── layout/                 # music_widget_{full,compact_square,compact_wide,preview}.xml
    └── xml/music_widget_info.xml
```

## Notes

- **Shuffle**: Temporarily removed while refining core playback, progress bar, and timestamps (Spotify's Android `MediaSession` only exposes an ambiguous `"Toggle shuffle"` label in playlist mode and hides it entirely in radio/autoplay queues).
- **Custom fonts**: Bundled under `assets/nope_fonts/` rather than `assets/fonts/` to prevent OEM `AssetManager` overlays from leaking extra fonts.
