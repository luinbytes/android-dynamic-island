# Immersive apps and physical cutout coexistence

[Specification index](../../REFERENCE_SPEC.md) · [R11b reference capture](../reference/02c-system-surfaces-capture.md) · [device qualification](18-device-qualification.md)

R11b covers a full-screen game or video, keyboard, Control Center/shade and Reachability as separate iPhone trials. Apple warns that the Island and home indicator may overlap game controls even when a game fills the screen; this does **not** establish whether an active Island is visible or touchable in every immersive state on iPhone 18 Pro Max/iOS 27. Capture the physical display externally while triggering one known Live Activity and one system alert in each state. Record app content, the Island, system bars, first edge-swipe result and return path, including the transition frames. [Apple fullscreen-game guidance](https://developer.apple.com/videos/play/wwdc2026/358/), [iOS 27 Island guide](https://support.apple.com/guide/iphone/view-live-activities-in-the-dynamic-island-iph28f50d10d/27/ios/27).

On Android, separate the **underlying app's layout** from the **replica window** and **SystemUI**. An app targeting SDK 35 on Android 15+ draws edge to edge under the system bars and display cutout; its non-floating cutout mode is effectively `ALWAYS`. That rule does not place a `TYPE_APPLICATION_OVERLAY` above the status bar or guarantee its placement over the physical camera. Immersive apps can hide system bars and request transient bars on an edge swipe. Treat the changing insets and transient-bar animation as distinct observations, not as a reason to pin the replica to a fixed screen `y` coordinate. [Android cutout guide](https://developer.android.com/develop/ui/views/layout/display-cutout), [window types](https://developer.android.com/reference/android/view/WindowManager.LayoutParams#TYPE_APPLICATION_OVERLAY), [immersive mode](https://developer.android.com/develop/ui/views/layout/immersive).

## Target-build probe

Use a controlled edge-to-edge activity and a controlled immersive activity, then repeat with a named third-party game or video app. For each, test portrait and landscape with bars visible, bars hidden, transient bars revealed by swipe, notification shade open, keyboard open and the app returning from background. While one real source is active, log the replica window bounds, `WindowInsets` and `DisplayCutout` bounding rectangles, bar visibility, source ID, SystemUI chip/indicator positions and which window receives taps on each visible shape, transparent gap and top-edge swipe. Pair screen recording with external footage of the sensor; distinguish pixels drawn by the app, replica and SystemUI. Repeat with an app that requests overlay suppression if available. [Android insets](https://developer.android.com/develop/ui/compose/system/insets), [immersive mode](https://developer.android.com/develop/ui/views/layout/immersive), [overlay window](https://developer.android.com/reference/android/view/WindowManager.LayoutParams#TYPE_APPLICATION_OVERLAY), [overlay suppression](https://developer.android.com/reference/android/Manifest.permission#HIDE_OVERLAY_WINDOWS).

The APK route passes a case only if the Island remains correctly placed when it is meant to be present, each visible control works, content behind the physical cutout stays usable, and the edge swipe still reveals the system controls. If a protected app suppresses the overlay, record the disappearance and source continuity; do not claim an always-visible Island. For a SystemUI route, trace the selected build's status-bar window, cutout decoration, immersive visibility controller and input owner before choosing a drawing seam. A successful APK screenshot cannot qualify that system route. Record separate visual and functional verdicts for every R11b case using the [comparison protocol](../verification/12-comparison-protocol.md).

## Camera and microphone indicator

**Status: built from documentation, not yet seen on a phone.** The device check below (gate 6) has not been run. Everything in this section that is not a quotation from Android's documentation is an expectation.

What Android documents. `WindowInsets.getPrivacyIndicatorBounds()` (API 31) gives "the maximum bounds of the system privacy indicator, for the current orientation, in relative coordinates, or null if the bounds have not been loaded yet", and says the indicator "shows over apps when an app uses the microphone or camera permissions, while an app is in immersive mode". The privacy indicators page says "An icon shows first, then transitions to a dot that persists". Android 17 adds location to the same indicator. [privacy indicator bounds](https://developer.android.com/reference/android/view/WindowInsets#getPrivacyIndicatorBounds()), [privacy indicators](https://source.android.com/docs/core/permissions/privacy-indicators).

What is expected and not documented. The resting dot is drawn by SystemUI in its screen decoration layer, the one that also masks the rounded corners, above every app window and every accessibility overlay. If so, the Island never hides the dot on either layer. What an open card can cover is the short icon animation in the status bar when use starts, as it covers the clock and the battery in that row by design.

What Island does (Step 1).

- It draws no dot of its own and has no keep out for pills, wings or bubbles.
- `DisplayProbe` reads the indicator's room into `DisplaySpec.privacyIndicator`. `IslandGeometry.privacyDot` takes the dot to be the square at the outer end of that room, centred on its line and no larger than 24 dp. The cap is a guess: the room is as tall as the status bar, and the dot is far smaller.
- While `DisplaySpec.sensorsInUse` is true, the live detail in the camera row of a card ends 4 dp before that square. Nothing else in any layout changes.
- In use means: some camera is open (`CameraManager.AvailabilityCallback`) or something records from a microphone (`AudioManager.AudioRecordingCallback`), for 1000 ms without a break. Shorter use, such as face unlock, moves nothing. The end of use counts at once. Neither callback needs a permission or names an app. Watched only on the System layer.

What to check on a Pixel with Android 14, 16 and 17, System layer, with a voice recorder and with a camera app:

1. With an open card and with a wide pop up showing: is the green dot drawn above the Island? If it is hidden on any release, Island is hiding a privacy indicator. Then the full keep out is mandatory, not optional: no part of the Island may enter the indicator's room while a sensor is in use, on that release at least.
2. Is the icon animation at the start of use hidden by an open card? If so, and if the owner wants it seen, Step 2 holds a new pop up back until the animation is over. Geometry is not reshaped for it.
3. Copy a debug report while recording. The line "camera and microphone indicator: room=... inUse=... dot=..." says what the phone reported. Compare the square with where the dot really is, and adjust the 24 dp cap and the 4 dp clearance.
4. Is `room=not reported`? Then the phone gives the bounds to neither the display's window metrics nor the probe window, and nothing moves.
5. Does the value move for anything it should not, such as an assistant listening or the flashlight? The log line `sensor use inUse= camera= microphone=` says which signal it was.
6. Right to left layout, where the dot is at the top left: the value does not reach it, and the name is deliberately not moved. Check that this reads acceptably.
7. Android 17 with location only in use: no public signal exists, so the value stays where it is under the dot.

