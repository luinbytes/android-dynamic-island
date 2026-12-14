# Changelog

What's new. The first part of each section is for everyone; "Technical notes" is for developers.

## Unreleased

- Island has been rebuilt from the ground up. It now wraps whatever camera cutout your phone has: a centre punch hole, a corner punch hole, a pill, a small or wide notch, two cameras side by side, or no cutout at all.
- Works on Android 8.0 and newer, on phones, foldables and tablets.
- Shows timers, music and other media, calls, navigation, downloads and other progress, Android live updates, and quick status moments such as charging, low battery, silent mode and connected headphones.
- Tap to expand, tap an open card to open the app behind it, swipe sideways to switch between activities or hide one, and see up to three activities at once.
- A new setup guide walks you through the permissions, and explains the two ways Island can draw: the simple way, and the system way that also works over the status bar and on the lock screen.
- New settings for position, size, glow, reduced motion, haptics, auto collapse, landscape, fullscreen apps, the lock screen, screenshots, and which apps may appear.
- Built in timers that keep counting and still ring after the app is closed or the phone restarts.
- Message text stays hidden on the lock screen.
- Timer finished notifications now make a sound and vibrate on their own "Timer finished" channel. A timer that ends while the app is not running now pops up in the Island.
- An open card comes back after a pop up, and stays open while you are touching it.
- The resting pill no longer blocks the status bar underneath it on the system layer.
- Pop up haptics play only when the Island is visible, and old pop ups are dropped when the phone wakes.
- The "+N" count now includes activities whose bubble does not fit beside the pill.
- The Height setting now changes the Island on every cutout. The Look tab says when a notch stops the Island from moving down or getting shorter.
- With Centre placement, cards keep their content clear of a corner camera.
- "Hide in landscape" now says that it is for phones turned sideways. Tablets and unfolded foldables keep the Island.
- Turning on "Keep running in the background" asks for the notification permission on Android 13 and newer, and Setup says when Android has not let it start.
- "Display over other apps" is recognised straight away on Android 8.0.
- Notifications that Android hides on the lock screen stay out of the Island while the phone is locked. "Always show" now brings in every ongoing notification from the chosen app.
- Swiping something out of the Island no longer hides it for good. It comes back on its own when it changes in a way worth seeing (a new song, music playing again after a pause, a timer finishing, a call being answered) or after the screen goes off and on. Swiping away the only thing showing now takes a longer swipe or a quick flick, and when everything is hidden a tap or pull down on the camera brings it back.
- The Island now follows your finger. Pull a pill or a pop up down and it grows into its card as you drag, with a light tick at the point where letting go will open it. Push a card or a pop up up to close it, or slide a pop up sideways to send it away. Let go early and it springs back.
- Touch and hold now always expands, on pills and on pop ups. A message pop up pulled open shows up to four lines of its text and its buttons.
- Nothing closes, times out or gets replaced while your finger is on the Island. A new pop up waits until you let go.
- The pill is easier to hit: touches just outside its edge count. A card that has just opened under your finger ignores taps for a moment, so a pull never presses a button by accident.
- TalkBack offers Expand, Collapse, Hide or Dismiss, Open and Switch activity as actions on the Island.

### Technical notes
- `IslandStateEngine` keeps a `HiddenMark` per hidden source and lifts it on a title, template or call state change or a priority rise. `IslandSnapshot.hiddenIds` and `idleBecauseHidden` make the hidden set observable.
- Gesture decisions (thresholds, which gesture wins, commit or cancel, rubber band, tap guard) live in the pure `IslandGesture`, `GestureRules` and `TapGuard` in `ui/scene/IslandGestures.kt`, which replace `SwipeRules`. `IslandSnapshot.pulledOpen` and `pushedClosed` describe where a drag leads, `IslandLayouts.reach` turns that into layouts, and the scene draws the body between them.
- `IslandStateEngine.setHeld` freezes the selection and the showing pop up under a finger; `openAlert` opens a pop up to `IslandAlert.detail`.
- A tight overlay window grows to the drag's reach when the finger lands and shrinks on settle; the envelope widens its touchable region instead. See the "Dragging" section of `IslandWindow`.
- New package layout: `core` (models, state engine, settings, interactor), `geometry` (pure layout from display and cutout facts), `sources` (timer, media, device, notification adapters), `overlay` (window hosts, keep alive and accessibility services) and `ui` (scene renderer and app screens).
- `minSdk` lowered from 30 to 26. `targetSdk` and `compileSdk` stay at 36.
- Cutouts are classified from `DisplayCutout` bounding rectangles, refined with the cutout path on API 31 and newer.
- The overlay uses one fixed envelope window with a touchable region on API 33 and newer, and a tightly sized window below that.
- Unit tests cover the state engine, geometry across 14 device presets and randomised displays, notification admission and device alert policy. A Robolectric render gallery is available with `-Pisland.gallery`.
- CI job `build` now runs `assembleDebug`, `testDebugUnitTest` and `lintDebug` and uploads the debug APK.
- Synced the shared workflow files from luinbytes/workflow.
