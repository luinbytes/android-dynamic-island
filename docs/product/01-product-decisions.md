# Island for Android: product decisions

[Specification index](../../REFERENCE_SPEC.md)

The reference specification describes what the iPhone does and what Android allows. It deliberately leaves every size, curve, threshold and policy open. This page records the choices the shipped app makes, so a reader can tell a decision from an accident. Where a choice departs from the cautious default in the research documents, the reason is stated.

## What the app is

A regular, installable Android app that draws a live-activity pill around the front camera on any phone running Android 8.0 or later. It uses public APIs only. It does not modify the system, and it needs no computer, root or special build.

## Any phone, any cutout

The Island never assumes a centred punch hole. On every layout pass it reads the display from the platform and classifies the top cutout:

| What the phone has | What the Island does |
| --- | --- |
| Round hole near the centre | A pill centred on the hole, with equal content areas left and right of it |
| Wide pill cutout near the centre | The same, wrapped around the whole pill |
| Teardrop or U notch joined to the top edge | A body joined to the edge that grows out of the notch, with square top corners |
| Wide notch | The same, with content in the areas either side; when the notch leaves no room, the content row hangs just below it |
| Hole or pill near a corner | A pill that starts at the hole and grows toward the middle of the screen |
| No cutout (bezel, pop-up or under-display camera) | A floating pill centred under the top edge |
| Two holes reported separately | Treated as one cutout when they are close together |
| Landscape | Hidden by default on phones. Optional: the floating pill at the top centre (Full), or a slim upright capsule around a punch hole on the short edge (Slim), which holds an icon and a ring or a dot, answers a tap only, and is not drawn at all where it cannot be centred on the hole. Tablets and unfolded foldables keep the Island |

Details that matter on real hardware:

- Many phones report a coarse cutout rectangle that reaches the display edge even for a floating hole. On Android 12 and later the app uses the true cutout outline instead. On older versions it infers a round hole from a tall, narrow rectangle.
- Expanded cards and pop ups are always centred on the screen and always start at the same height as the pill, so the camera stays covered while the body grows.
- The user can nudge the position and scale the pill, for phones that misreport their cutout.
- The geometry is a pure function with no Android types. It is tested against fourteen display families and thousands of generated displays for the rules above: the camera is always covered, nothing is drawn over it, nothing leaves the screen.

## Two ways to draw

| | Standard | System layer |
| --- | --- | --- |
| Android permission | Display over other apps | An accessibility service |
| Sits above the status bar icons | No, the clock and icons draw over it | Yes |
| Shows on the lock screen | No | Yes, optional |
| What it can read | Nothing | Nothing: the service requests no events and cannot read window content |

The research documents treat the accessibility window type as a separate route that needs its own justification. The justification is simple: it is the only public way to draw above the status bar and on the lock screen, which is what makes the pill read as part of the hardware. The app offers it as an explicit choice, explains it before the grant, and declares the service with no event types and no window-content access so it cannot observe the user.

## What appears in the Island

Activities stay until they end. Pop ups show for a few seconds and never take a slot.

| Shown | Kind | Signal |
| --- | --- | --- |
| Timers and stopwatches from the clock app and other apps | Activity | The ongoing notification that app posts, with its running clock |
| Music and other media | Activity | Media sessions, through notification access |
| Calls | Activity, with a pop up while ringing | The dialer's or calling app's call notification |
| Navigation, downloads, rides, deliveries, workouts, stopwatches | Activity | Ongoing notifications that carry progress, a running clock, a live category, or Android 16 Live Update promotion |
| Flashlight | Activity | Torch callback |
| Charging (optional) | Activity | Battery broadcast |
| New messages and other heads-up notifications | Pop up | High-importance notifications that pass Do Not Disturb |
| Plugged in, fully charged, low battery | Pop up | Battery broadcast |
| Ring, vibrate, silent | Pop up | Ringer mode broadcast |
| Do Not Disturb on or off | Pop up | Interruption filter broadcast |
| Do Not Disturb that Island turned on for a set time | Activity | Island's own session, started on the Home tab, and the interruption filter |
| Headphones and speakers connecting | Pop up | Audio device callback |

Departures from the research defaults, and why:

- **Ongoing notifications are admitted by rule, not by a per-app adapter.** The research asks for one tested adapter per publisher. That cannot scale to "every phone, every app". Instead a notification must be ongoing and carry a concrete live signal. A plain "running in the background" notice has none and is never shown. The user can block any app or force one to always show.
- **Pop ups for new notifications are on by default.** They are the feature people expect first. They mirror what Android would already show as a heads-up, respect Do Not Disturb, and can be turned off in one switch or per app.
- **Media is allowed for every app by default**, with a per-app block, rather than requiring each player to be approved first.
- **Island has no timers of its own.** An earlier build let you start timers inside the Island app. The owner removed that on 14 December 2026: the phone already has a clock app, and a second place to start timers meant alarms, a boot receiver, two notification categories and a sound of its own for something Island is not for. Island now only shows the timers other apps run, and it has no way to start, pause or end one except through the buttons that app puts on its notification. With the timers went the exact alarm permission, the start at boot permission, both receivers, the "Timers" and "Timer finished" notification categories, the timer chime and its setting, and the stored timer list. The only notification Island still posts is the quiet one for "Keep running in the background". Older research notes in `docs/verification` and `docs/android` that speak of app owned timers describe the earlier prototype and are superseded by this decision.
- **Do Not Disturb for a while is the one thing Island times itself.** The approved design counts Do Not Disturb down to its end. Android gives other apps no end time for the user's own Do Not Disturb, Bedtime or any other mode (`getAutomaticZenRules` returns only the caller's own rules), so a countdown is only honest for one Island started. Island turns it on from the Home tab for 30 minutes, an hour or two with `setInterruptionFilter`, which from Android 15 is a mode of Island's own, and turns it off at the end. That brings back one alarm and one non exported receiver, against the timer decision above. It brings back no exact alarm permission, no boot receiver, no notification and no sound: the alarm is exact only where Android allows that without asking, and screen on catches up when it was late. A Do Not Disturb Island did not start keeps its one-off pop up. A pill with a moon and no clock would only repeat the status bar icon. This needs the owner's yes; if the answer is no, the Home section, `FocusKeeper` and the receiver come out and the labelled ring can stay.

Things the app never does: cancel or snooze another app's notification on its own, mark notifications as seen, show a control the publisher did not offer, imitate the camera or microphone privacy indicator, fake a call, payment or unlock, or play another app's sound.

## Which activity wins

One place decides, so no source can jump the queue:

1. Calls
2. A timer or alarm that is going off
3. Navigation
4. Running timers
5. Media that is playing
6. Live Updates and other live activities
7. Progress such as downloads
8. Paused media
9. Device status such as the flashlight

Within a level the most recently started comes first. Up to three are visible: one in the pill and two as detached bubbles. The rest wait. If the user picks an activity it stays picked until it ends, whatever arrives.

## Gestures

| Gesture | Result |
| --- | --- |
| Tap the pill | Expand (or open the app, if the user prefers) |
| Touch and hold | The other of those two |
| Tap a bubble | Bring that activity into the pill |
| Swipe sideways | Next or previous activity; with only one, hide it |
| Swipe up | Collapse the card; on the pill, hide the activity |
| Swipe down on the pill | Expand |
| Tap outside the card | Collapse |
| Tap a pop up | Open what it is about |

Hiding an activity never ends it. The Island never takes the whole top edge, so the notification shade pulls down as usual everywhere outside the pill.

## Privacy

- The app goes online only when the user taps Share debug report, which uploads that report to a host that deletes it after an hour. Nothing else leaves the phone.
- Notification and media content is held in memory only while it is on screen. Nothing is written to disk except settings and the names of apps that have appeared.
- On a locked phone, content from a notification that is not marked public is replaced by the app's name, and its buttons are withheld. A call loses the caller but keeps Answer, Decline and Hang up.
- An optional setting keeps the Island out of screenshots and recordings.

## Honest limits

These are properties of Android, not unfinished work:

- In the standard layer the status bar's clock and icons draw on top of the pill, and the pill cannot appear on the lock screen. The system layer removes both limits.
- Apps can ask Android to hide overlays, for example on payment and permission screens. The Island disappears there and returns afterwards.
- Call buttons, media buttons and notification buttons exist only when the other app offers them.
- A notification button is the other app's own: its label is shown word for word, in the app's order, with the buttons the app marked as fitting the moment after its standing ones. Island reads only the buttons the app put on the notification itself. It does not read the buttons an app adds for a watch or a car, and it does not read the replies and actions the phone suggests, because the app did not offer those. A button gets a small drawing only where the app declared what it does (Android's semantic action). Island never guesses a meaning from the words of a label, in any language, so it never fills or colours another app's button on a guess. Pressing such a button, Mark as read included, is the user's action and the other app carries it out.
- A pressed notification button dims until the app answers by changing its buttons, for two and a half seconds at most. That is all Android allows: a notification button has no on or off state, so Island cannot show a true toggle and does not pretend to. It shows the label the app posts next.
- Without notification access the Island shows only device status.
- The look and motion are designed for this app. They have not been measured against an iPhone, and the app does not claim to match one.

### Looked at and not built

The comparison with the iPhone's Island in December 2026 raised the things below. Each was checked against what Android lets an ordinary app do and against the promises in the README, and each was turned down. They are written here so nobody has to work them out again.

**A coloured edge that follows the current activity.** The edge stays a plain thin line. The owner saw a coloured rim on a Pixel and found it read as a third party add on, and the design brief now says so. People who want colour on the edge have the "Accent glow" switch. The part that makes it look right on an iPhone, a tint that gets stronger over dark content, needs to know what is behind the pill, and Island never reads the screen.

**Stepping aside while an activity's own app is open.** Island keeps showing the music pill while the player is on screen. To know which app is in front it would need usage access or the content of windows from the accessibility service, and that service only places a window and looks at the kind and size of the open ones. The animation where an app shrinks into the Island is not open to other apps at all.

**Layouts supplied by other apps, and a way for apps to publish to Island directly.** Apps reach Island by posting an ongoing notification or an Android 16 Live Update. Drawing another app's own notification layout inside a card would ignore the black body, the type sizes and the measured height, and Google's rules say a Live Update must not carry such a layout anyway. A publishing interface only Island understands would have no apps using it and would open a door into an app that otherwise exports almost nothing.

**A stack of cards on the lock screen, the always on display, a bedside mode, and other devices.** On the lock screen Island stays a pill that can be pulled open, with private text hidden. A second stack of cards would sit on top of Android's own lock screen notifications with no way to know where they are. No ordinary app can draw while the screen is dozing. Watches, cars and desktops would need a network path, and Island goes online only to share a debug report.

**A lock screen card for each activity that stays for hours after it ended.** Keeping what an activity last said after its notification is gone would break the promise that content is held only while it is on screen. It would also take touches in the middle of the lock screen, where Island must never be in the way.

**Full call control by other means.** Island shows the buttons the phone app puts on its call notification and nothing else. Mute, hold, speaker and the keypad are only open to the app that is the phone app, and Island does not replace it. The older permission for answering and ending calls is deprecated, cannot end every call, and would be a button the other app did not offer. Muting the microphone for the whole phone behind the calling app's back could leave it muted, and pressing the dialer's own buttons through the accessibility service would mean reading the screen.

**Hold assistance, live voicemail and call screening.** These live inside the phone app. Island sees only its notification, so whatever that says appears on the call card as text. Transcripts are not available to a notification listener, and screening calls would mean replacing the user's screener.

**Shared listening, push to talk and activities that start inside another app.** Android has no system signal for any of them. Such an app appears in the Island through its own ongoing notification, like every other live activity. Hold to talk would need the microphone and a network, and Island has no microphone permission and goes online only to share a debug report.

**A waveform that follows the real sound.** The bars beside what is playing are a drawn animation. Reading the actual audio needs the microphone permission, or a screen capture consent for every session with the system's casting indicator on. Neither is worth five moving bars on an app that promises nothing leaves the phone.

**An offer to move playback to a speaker that is near.** The phone's own output switcher does this. An ordinary app has no signal that a speaker is near without scanning permissions, and cannot move another app's playback.

**No connection and SIM alerts.** The status bar keeps showing them, the phone's or Island's own. Island holds the network state permission only to draw the Wi-Fi, VPN and signal icons of its own status bar, and does not listen while that is off. SIM state needs the Phone permission, which reaches far further than a pop up is worth.

**A hotspot pop up or activity.** Hotspot keeps its status bar icon on the phone's own bar; Island's own bar has none. The number of connected devices, which is what makes the iPhone version useful, is reserved for the system. If the phone posts an ongoing hotspot notification, Island treats it like any other.

**Confirmations the system keeps to itself.** Unlocking and fingerprint or face checks, tap to pay, satellite, car keys and finding devices give other apps no signal. An "unlocked" flourish after every unlock would be decoration pretending to be system state. A receipt or an alert from such an app still appears as an ordinary pop up when the app posts a notification.

**A bedside display while charging.** This one is not a limit of Android: it could be built as a screen saver the user picks by hand. It is a different product from the Island, with its own questions about burn in and night colours, and it waits until Island itself has been checked on a real phone.
