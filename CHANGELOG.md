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
- New "Keep pop ups for" setting on the Look tab. Pop ups stay for six seconds unless you choose otherwise.
- Nothing closes, times out or gets replaced while your finger is on the Island. A new pop up waits until you let go.
- The pill is easier to hit: touches just outside its edge count. A card that has just opened under your finger ignores taps for a moment, so a pull never presses a button by accident.
- Swiping sideways on an open card now switches to the next activity and keeps the card open. It takes a longer swipe than on a pill, so a finger that slips beside a button changes nothing.
- A swipe or tap now always acts on what was under your finger, even when a pop up was waiting for you to let go.
- A small upward twitch as your finger leaves no longer hides what is showing. A swipe up needs real travel.
- You can rest a finger on an open card and still swipe it closed, and rest on the camera and still pull hidden things back.
- Touching outside now also closes a pop up you pulled open, and a touch right beside an open card closes it.
- The tick at the point of no return is felt once, not over and over when your finger rests there.
- A card opened with a tap also ignores taps for a moment, so a double tap never presses a button.
- A drag that the phone interrupts, for example when the screen turns off, now springs back and does nothing.
- TalkBack offers Expand, Collapse, Hide or Dismiss, Open and Switch activity as actions on the Island.
- A calmer, more built in look. The coloured rim is gone in favour of a thin plain edge (the glow is still there as a setting), text uses your phone's own font, and buttons take your phone's theme colours on Android 12 and newer.
- Less empty space. Cards are only as tall as what they hold, the row beside the camera carries the app's icon and name on one side and the key value on the other, and a pop up with one thing to say just widens the pill.
- Live updates and progress notifications look like the ones in your notification shade: the app's icon, its short status or a running clock in the pill, and its staged progress bar in the card.
- New "Balanced sides" setting, on by default: with a camera in the middle of the screen, the pill reaches equally far on both sides, so it no longer looks lopsided.
- The row beside the camera is used properly now. Downloads show their percentage there, messages show how long ago they came, an incoming call says so, and an account name that does not fit before the camera moves to the far side of it and is no longer cut short.
- On phones with a wide notch a card no longer loses the app's name. When there is no room beside the notch, the icon and name become the first line of the card.
- On foldables and tablets a card slides over to keep the camera inside it, so it no longer opens beside the camera.
- Pop ups are now exactly as wide as the cards they open into.
- A status with a single button, such as the torch, stays one row tall with the button at its end.
- Locked messages always say how many are new. Anything else that is locked shows a small lock.
- A paused timer is grey in the pill and in its card, and a running one keeps its colour.
- Stop and cancel buttons use the same button colour as their neighbours, with a red label.
- The small circles for other activities are lighter, show a ring only when there is progress to show, and keep the "+N" count inside the circle.
- Progress bars keep the same space underneath whatever they carry, and the start and end pictures of a route are drawn as small round badges on the bar.
- A pop up whose text is cut short shows a small handle, as a hint that you can pull it open.
- Cards with very round corners give their content a little more room at the sides.
- New "Copy debug report" button on the Setup tab, for when something does not show. It now records why each thing happened: every gesture, every notification Island let in or left out and the reason, timers, pop ups, and what the screen and the camera cutout look like to Island. It never includes what a notification says, the names of your headphones or timers, or which apps you blocked.

### Technical notes
- `IslandStateEngine` keeps a `HiddenMark` per hidden source and lifts it on a title, template or call state change or a priority rise. `IslandSnapshot.hiddenIds` and `idleBecauseHidden` make the hidden set observable.
- Gesture decisions (thresholds, which gesture wins, commit or cancel, rubber band, tap guard) live in the pure `IslandGesture`, `GestureRules` and `TapGuard` in `ui/scene/IslandGestures.kt`, which replace `SwipeRules`. `IslandSnapshot.pulledOpen` and `pushedClosed` describe where a drag leads, `IslandLayouts.reach` turns that into layouts, and the scene draws the body between them.
- `IslandStateEngine.setHeld` freezes the selection and the showing pop up under a finger; `openAlert` opens a pop up to `IslandAlert.detail`.
- A tight overlay window grows to the drag's reach when the finger lands and shrinks on settle; the envelope widens its touchable region instead. See the "Dragging" section of `IslandWindow`.
- `GeometryTuning.balancedSides` (setting `balanced_sides`) widens the shorter side of a compact row or wing around a centred sensor; content regions still hug the sensor. It gives way where the wider body would cost a bubble, and corner sensors ignore it.
- `IslandCards.plan` takes `headerWidthDp` (from `IslandGeometry.cardHeaderWidthDp`) and adds a `CardRowKind.LABEL` row when the name does not fit beside the camera. `CardPlan` gained `chip`, `labelInBody`, `postedAtMillis` and `hasMore`; `IslandDetails` gained `postedAtMillis`; `IslandGlyph` gained `LOCK`.
- `IslandSizing.ALERT_MAX_WIDTH_DP` now equals `CARD_MAX_WIDTH_DP`. A card slides towards a wrapped sensor on displays wider than a card. `IslandSizing.cardPadDp` gives 18 dp side padding when the card radius is above 32 dp.
- The render gallery now renders every extra state on `foldableInner` and `dualHoles` too.
- `core/IslandLog` is an in memory ring buffer (3000 lines, parallel arrays, formatted only when a report is built, consecutive repeats folded into a count) behind the debug report. `IslandLog.log(area, message)` is called at every decision point: gestures, overlay passes and window calls, notification admission, media sessions, timers and alarms, device alerts, soft dismiss, pop up queueing and expiry, service connections and settings changes. Notification keys only appear as a salted hash (`IslandLog.keyHash`, `IslandLog.ref`). The report adds the display spec, the cutout classification and the current layout rectangles. Logcat mirroring is off unless `log.tag.IslandLog` is set to `DEBUG`.
- New package layout: `core` (models, state engine, settings, interactor), `geometry` (pure layout from display and cutout facts), `sources` (timer, media, device, notification adapters), `overlay` (window hosts, keep alive and accessibility services) and `ui` (scene renderer and app screens).
- `minSdk` lowered from 30 to 26. `targetSdk` and `compileSdk` stay at 36.
- Cutouts are classified from `DisplayCutout` bounding rectangles, refined with the cutout path on API 31 and newer.
- The overlay uses one fixed envelope window with a touchable region on API 33 and newer, and a tightly sized window below that.
- Unit tests cover the state engine, geometry across 14 device presets and randomised displays, notification admission and device alert policy. A Robolectric render gallery is available with `-Pisland.gallery`.
- CI job `build` now runs `assembleDebug`, `testDebugUnitTest` and `lintDebug` and uploads the debug APK.
- Synced the shared workflow files from luinbytes/workflow.
