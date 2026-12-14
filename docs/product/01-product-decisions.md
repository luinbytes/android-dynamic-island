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
| Landscape | Hidden by default on phones; optional floating pill at the top centre. Tablets and unfolded foldables keep the Island |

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
| Headphones and speakers connecting | Pop up | Audio device callback |

Departures from the research defaults, and why:

- **Ongoing notifications are admitted by rule, not by a per-app adapter.** The research asks for one tested adapter per publisher. That cannot scale to "every phone, every app". Instead a notification must be ongoing and carry a concrete live signal. A plain "running in the background" notice has none and is never shown. The user can block any app or force one to always show.
- **Pop ups for new notifications are on by default.** They are the feature people expect first. They mirror what Android would already show as a heads-up, respect Do Not Disturb, and can be turned off in one switch or per app.
- **Media is allowed for every app by default**, with a per-app block, rather than requiring each player to be approved first.
- **Island has no timers of its own.** An earlier build let you start timers inside the Island app. The owner removed that on 14 December 2026: the phone already has a clock app, and a second place to start timers meant alarms, a boot receiver, two notification categories and a sound of its own for something Island is not for. Island now only shows the timers other apps run, and it has no way to start, pause or end one except through the buttons that app puts on its notification. With the timers went the exact alarm permission, the start at boot permission, both receivers, the "Timers" and "Timer finished" notification categories, the timer chime and its setting, and the stored timer list. The only notification Island still posts is the quiet one for "Keep running in the background". Older research notes in `docs/verification` and `docs/android` that speak of app owned timers describe the earlier prototype and are superseded by this decision.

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

- The app has no internet permission. Nothing leaves the phone.
- Notification and media content is held in memory only while it is on screen. Nothing is written to disk except settings and the names of apps that have appeared.
- On a locked phone, content from a notification that is not marked public is replaced by the app's name, and its buttons are withheld.
- An optional setting keeps the Island out of screenshots and recordings.

## Honest limits

These are properties of Android, not unfinished work:

- In the standard layer the status bar's clock and icons draw on top of the pill, and the pill cannot appear on the lock screen. The system layer removes both limits.
- Apps can ask Android to hide overlays, for example on payment and permission screens. The Island disappears there and returns afterwards.
- Call buttons, media buttons and notification buttons exist only when the other app offers them.
- Without notification access the Island shows only device status.
- The look and motion are designed for this app. They have not been measured against an iPhone, and the app does not claim to match one.
