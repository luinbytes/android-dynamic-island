# Screen recording: detection and control ownership

[Specification index](../../REFERENCE_SPEC.md) · [R16 capture](../reference/02-state-capture.md) · [Android permissions](07-android-permissions.md)

## Separate the three signals

| Signal | Public Android contract | What the Island may infer |
| --- | --- | --- |
| This app owns a recording | An app that starts a `MediaProjection` session knows its own session lifecycle and receives projection callbacks. | Show and stop **that** recording only; follow the consent, foreground-service and stop rules for the chosen Android release. [MediaProjectionManager](https://developer.android.com/reference/android/media/projection/MediaProjectionManager), [MediaProjection](https://developer.android.com/reference/android/media/projection/MediaProjection) |
| This app's activity is visible in a recording | Android 15/API 35 adds `WindowManager.addScreenRecordingCallback()` with the normal manifest permission `DETECT_SCREEN_RECORDING`. It returns the initial visibility state and calls back when an activity owned by the registering process's UID becomes visible or invisible in a screen recording. | This is a **privacy signal for the app's own activities**, not a device-wide recording state. A replica overlay over another app must not turn this into a global red recording pill or offer a stop button. [Android 15 feature](https://developer.android.com/about/versions/15/features#screen-recording-detection), [WindowManager callback](https://developer.android.com/reference/android/view/WindowManager#addScreenRecordingCallback(java.util.concurrent.Executor,java.util.function.Consumer)), [permission](https://developer.android.com/reference/android/Manifest.permission#DETECT_SCREEN_RECORDING) |
| System or another app owns a recording | Android 15 QPR1 documents a native media-projection status-bar chip and stop affordance. A notification or a visible chip can be inspected on the selected build, but the app-owned callback does not expose the owner, session, microphone state, saved result or stop authority. | Keep the native chip and its real stop path. A third-party card requires an inspected publisher notification/action or an explicit integration; a selected SystemUI implementation may coordinate with its own projection owner after a build-specific audit. [Android 15 QPR1 behavior](https://developer.android.com/about/versions/15/behavior-changes-all#media-projection-status-bar-chip), [notification listener](https://developer.android.com/reference/android/service/notification/NotificationListenerService) |

`DETECT_SCREEN_RECORDING` is install-time normal access, so include it **only** if the app actually uses the callback for privacy behavior in its own activities. It does not improve R16 global recording coverage. Do not treat `DETECT_SCREEN_CAPTURE` (screenshot detection) as equivalent. [Permission](https://developer.android.com/reference/android/Manifest.permission#DETECT_SCREEN_RECORDING), [screenshot API](https://developer.android.com/about/versions/14/features/screenshot-detection).

## R16 proof on the selected Android build

Record the Android release and QPR/build, system recording owner, projection chip location, countdown or permission prompt, confirmed start, stop path, microphone toggle, saved/error result and lock behavior. Run an app-owned projection, SystemUI recording, and a different app's projection separately; attempt concurrent mirroring as its own outcome. For each, note whether the replica has a real source signal and an authorized action, whether the native chip is duplicated or obscured, and what survives rotation, app switching, lock and permission revocation. Where an app-owned activity exists, check the callback's initial state and visibility transitions; repeat with only the replica overlay above another app to test the callback boundary. Pair user tap, countdown, confirmed start, stop and result timestamps with external iPhone R16 footage before assigning any visual or functional parity verdict.

## What Island does today

Island shows the phone's own screen recorder as an activity with a red dot, the elapsed time and the recorder's own stop button. It uses the notification route from the table above and nothing else: no `DETECT_SCREEN_RECORDING`, no `MediaProjection`, no new permission.

The recorder is recognised in `NotificationAdmission.isScreenRecorder` by all of these at once:

| Fact | Value | Where it comes from |
| --- | --- | --- |
| Posting package | `com.android.systemui` | Android open source project, `RecordingService` |
| Channel ID | `screen_record` | Same file, `CHANNEL_ID` |
| Ongoing | yes | `setOngoing(true)` and a foreground service |
| Chronometer | counting up | `setUsesChronometer(true)`. The "saving" and "saved" notifications on the same channel have none. |
| Actions | one, which stops the recording | `addAction` with the stop intent |

**Not verified on a device.** The device check this document asks for above has not been run: no phone was available when this was built. The values are read from the open source recorder, not from a Pixel. They are not public contract and a phone maker or a new Android release may change them. When they do not match, nothing breaks: the notification is treated like any other ongoing notification.

How to confirm it on a phone: start a recording from Quick Settings, then copy the debug report from the Setup tab. Every decision about a `com.android.systemui` notification ends in `channel=<id> chronometer=<bool> actions=<count>`, and a recognised recorder adds `recorder=true` and a `recorder buttons` line. If the line says `recorder=false`, the channel and the counts in it are the signature to put in the table and in `isScreenRecorder`.

Rules the card follows:

- The button is the notification's own action, with its own label. It is shown only when the notification has exactly one usable action. With none, or with several that cannot be told apart without reading their labels, the card has no button.
- None of the notification's text is shown. The title is Island's own word, "Recording".
- Tapping the card does nothing. On some Android versions tapping the notification stops the recording, and a stray tap must not.
- Island does not start, pause or detect a recording, and shows no countdown and no microphone state.
- "Screen recording" on the Activities tab turns the card off. The recorder's notification then follows the ordinary rules for live activities.

Still to check on a phone, on the System layer: that the Island in its resting and wing sizes does not cover the stop affordance of the status bar recording chip that Android 15 QPR1 and newer draw themselves, and what the cast and share notifications look like. Island does not recognise those two.

