# Changelog

What's new. The first part of each section is for everyone; "Technical notes" is for developers.

## Unreleased

- Island has been rebuilt from the ground up. It now wraps whatever camera cutout your phone has: a centre punch hole, a corner punch hole, a pill, a small or wide notch, two cameras side by side, or no cutout at all.
- Works on Android 8.0 and newer, on phones, foldables and tablets.
- Shows timers, music and other media, calls, navigation, downloads and other progress, Android live updates, and quick status moments such as charging, low battery, silent mode and connected headphones.
- Tap to expand, long press to open the app behind it, swipe sideways to switch between activities or hide one, and see up to three activities at once.
- A new setup guide walks you through the permissions, and explains the two ways Island can draw: the simple way, and the system way that also works over the status bar and on the lock screen.
- New settings for position, size, glow, reduced motion, haptics, auto collapse, landscape, fullscreen apps, the lock screen, screenshots, and which apps may appear.
- Built in timers that keep counting and still ring after the app is closed or the phone restarts.
- Message text stays hidden on the lock screen.

### Technical notes
- New package layout: `core` (models, state engine, settings, interactor), `geometry` (pure layout from display and cutout facts), `sources` (timer, media, device, notification adapters), `overlay` (window hosts, keep alive and accessibility services) and `ui` (scene renderer and app screens).
- `minSdk` lowered from 30 to 26. `targetSdk` and `compileSdk` stay at 36.
- Cutouts are classified from `DisplayCutout` bounding rectangles, refined with the cutout path on API 31 and newer.
- The overlay uses one fixed envelope window with a touchable region on API 33 and newer, and a tightly sized window below that.
- Unit tests cover the state engine, geometry across 14 device presets and randomised displays, notification admission and device alert policy. A Robolectric render gallery is available with `-Pisland.gallery`.
- CI job `build` now runs `assembleDebug`, `testDebugUnitTest` and `lintDebug` and uploads the debug APK.
- Synced the shared workflow files from luinbytes/workflow.
