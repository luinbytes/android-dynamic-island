<div align="center">

![Island for Android: a compact timer pill expanding into a timer card](docs/assets/island-cover.svg)

<sub>Illustration. Placement follows your phone's own camera cutout.</sub>

# Island for Android

**Your music, timers, calls and live activities, wrapped around the camera.**

[Get started](#get-started) · [What it shows](#what-it-shows) · [Any phone](#works-with-any-cutout) · [Privacy](#privacy) · [Build](#build-from-source)

</div>

Island puts a small black pill around your front camera and fills it with whatever is happening right now. Tap it and it opens into a card with controls. It works on any phone running Android 8.0 or later, whatever shape the camera cutout is.

## What it shows

| | |
| --- | --- |
| **Music and media** | Artwork, an animated waveform, a seek bar and the playback buttons your player offers, including its own extra ones such as like, shuffle or skip 30 seconds. The card names your headphones or speaker, has a button that opens your phone's sound output switcher, and while you cast it says so and lets you set the volume of the TV or speaker. When the song changes, the pill widens for a moment to show the new one. |
| **Timers** | The timers and stopwatches you start in your clock app, or in any other app that posts one, with the countdown in the pill and the buttons that app offers. Island has no timers of its own and cannot start one. |
| **Alarms and timers going off** | When an alarm or a clock timer goes off while you are using the phone, the Island opens into a small card with what is ringing and your clock app's own buttons, such as Snooze and Stop. It stays until you press one, swipe it away, or the alarm ends. Swiping leaves a pill with a bell. |
| **Calls** | Who is calling, how long you have been talking, and the answer and hang up buttons your phone app provides. During a call the card also shows up to two more round buttons, such as Speaker and Mute, when your phone app puts them on its call notification. |
| **Live activities** | Navigation, downloads, rides, deliveries, workouts, stopwatches and Android 16 Live Updates, taken from the ongoing notifications those apps already post. The pill shows what the status bar chip would (a short status, a running clock or a progress ring) and the card shows the app's own staged progress bar. When a ride, a delivery or another running activity reaches a new stage, the Island opens for a moment to show it. |
| **Pop ups** | A brief banner for a new message, plugging in, low battery, Battery Saver, ring and silent, Do Not Disturb, airplane mode, and headphones connecting. Wi-Fi and Bluetooth switching on or off can have one too; that one is off until you turn it on. |
| **Unread messages** | A message pop up you let pass without opening it stays as a small stack of faces, with the logo of the app each is from, on the far side of the pill, beside whatever else is showing. Tap the faces for the list: open a conversation, reply to the newest, or clear them. |
| **Do Not Disturb for a while** | Turn Do Not Disturb on for 30 minutes, an hour or two from the Home tab. The pill shows a moon and a ring that empties until it ends, and the card has "+30 min" and "End now". Island turns it off again on time. Needs Do Not Disturb access, which Android gives with notification access. |
| **Screenshots** | Right after you take a screenshot, a small picture of it and "Saved" in the pill. Pull it down for a larger picture with Share, Edit and Delete. Off until you switch it on, which asks to see your photos. |
| **Screen recording** | While your phone's own screen recorder is running: a red dot, how long it has been recording, and the recorder's own Stop button. |
| **Flashlight and charging** | A pill while the flashlight is on, with a button to turn it off. On phones that can dim their flashlight, the open card has a brightness slider. Charging can stay visible too if you like, with the time until full when Android can estimate it. |
| **Next up** | Your next calendar event, for the 15 minutes before it starts: its name in the pill and the minutes left beside the camera, then "Now" until five minutes after the start. The card has the time, the place or the video call app, Join when the event holds a Google Meet, Zoom, Teams or Webex link, and Snooze 5 min. Off until you switch it on, which asks for the Calendar permission. You choose which calendars count. |
| **The status bar** | Optional, and needs [Shizuku](https://shizuku.rikka.app). Island hides your phone's own status bar and puts it in the pill: the clock and stacked notifications on the left, signal, battery and the rest on the right. When nothing is going on it is a small pill with the clock and the battery, and while something is live they sit in a bubble on each side of it. |

Up to three activities show at once: one in the pill and the others as small bubbles beside it. Tap a bubble to bring it forward. Where there is room, the first bubble also shows its clock or a short status beside its icon. An app with several activities running, such as two deliveries or three downloads, takes one place only, so it does not push other apps out. The rest are counted in the "+N" badge and are a sideways swipe away.

### Gestures

| Do this | To |
| --- | --- |
| Tap a pill | Open the card (or the app, your choice) |
| Pull down, or touch and hold | Open the card. A pop up opens to its full text and buttons |
| Tap a card or a pop up | Open the app |
| Swipe sideways | Switch activity, or hide the only one. A pop up goes away |
| Swipe up | Close the card, hide the activity, or dismiss the pop up |
| Tap outside | Close the card |
| Pull down on the camera, or touch and hold it, with nothing live | Open the glance: the date, your next event and your batteries |

A gesture only ever acts on what your finger landed on. If that goes away mid swipe, nothing happens to whatever took its place.

The Island follows your finger while you drag, and springs back if you let go early.

Hiding an activity never stops it. It comes back when it changes (a new song, music playing again, a timer finishing, a call changing) or after the screen has been off and on. When everything is hidden the app says "Hidden by you", and a tap or pull down on the camera brings it all back.

When nothing is live and nothing is hidden, a pull down on the camera opens the glance instead: a small card with the date, your next event of the day when *Next up* is on, and the battery of your phone and headphones, with a low one in amber. Swipe up or tap outside to close it. "Pull down for a glance" on the Look tab switches it off. Android has no public way to read the battery of a watch or other Bluetooth device, so those are not listed.

The look is kept quiet so it reads as part of the phone: a black body with a thin edge, your phone's own font and theme colours on Android 12 and newer, cards only as tall as what they hold, and one line pop ups that simply widen the pill. Cards and pop ups have gently rounded corners (28 dp at most), everything inside lines up on one left and one right edge, and a pop up is only as wide as its text needs. A pop up says how long ago it arrived on the far side of the camera, and a single button sits under the text at the left edge.

## Works with any cutout

Island reads your display and adapts. Nothing to configure.

| Your phone has | Island becomes |
| --- | --- |
| A punch hole in the middle | A pill centred on the hole |
| A pill shaped cutout | A pill around it |
| A teardrop or wide notch | A shape that grows out of the notch |
| A hole in a corner | A pill that starts at the hole and grows inward |
| No cutout at all | A floating pill under the top edge |

If your phone reports its cutout slightly wrong, the **Look** tab lets you nudge the position and size, and preview the result on every cutout type. "Move down" also works when the phone says the camera touches the top edge: the Island then floats just below it.

## Get started

1. Install the APK (see [Build from source](#build-from-source), or download the `island-debug-apk` artifact from the latest run of the Android workflow) and open **Island**.
2. Follow the short setup. You choose how Island is drawn:
   - **Standard** uses Android's *display over other apps* permission. It is the quickest to set up. The status bar's clock and icons draw on top of the pill, and it does not appear on the lock screen.
   - **System layer** uses an accessibility service. The pill sits above the status bar like part of the hardware and can show on the lock screen. Island uses the service only to place its window. It cannot read your screen and collects nothing. While you type a reply in the Island, that window takes the keyboard for Island's own text field, and hands it back the moment the field closes.
3. Allow **notification access** if you want music, calls, live activities and pop ups. Without it, Island shows device status only, such as charging and the flashlight.
4. Turn Island on.

Installed from a file rather than a store? Recent Android versions hide these permissions behind **Allow restricted settings**. Open the app's App info screen, use the menu in the top corner, choose *Allow restricted settings*, then try again. The app points you there when it notices.

## Make it yours

- **Activities** tab: switch each kind of activity or pop up on or off, and choose per app whether it may appear, always appears, or never appears.
- **Look** tab: position, size, a resting pill when nothing is happening, balanced sides (the camera sits in the exact middle of the pill), matching your phone's colours, accent glow, motion (Full, Reduced, or Still to save battery, always or only with Battery Saver), what a tap does, how long pop ups stay, how long a card stays open, haptics, replacing the status bar, what to show with the phone turned sideways (nothing, a slim capsule around the camera, or the floating pill), and whether to hide in fullscreen apps and from screenshots.
- **Setup** tab: permissions at a glance, the drawing layer, a keep-running option for phones with aggressive battery managers, diagnostics, and a **Share debug report** button for when something does not show. It uploads the report to a temporary link that deletes itself after an hour and copies the link. **Copy full report instead** puts the whole report on the clipboard. The report holds states, app package names and numbers, never what a notification says.

## Privacy

- Island goes online only when you tap **Share debug report**. It sends that report to Litterbox (litterbox.catbox.moe), which deletes it after an hour, and anyone you give the link to can read it until then. Nothing else leaves your phone.
- Notification and media content is kept in memory only while it is on screen.
- On a locked phone, private notification content is replaced with the app's name.
- Three permissions are optional and never asked for at setup. The first is **Nearby devices**. Android asks for it only when you switch on *Show headphone battery* on the Activities tab, or tap the note about the Bluetooth icon under *Replace the status bar* on the Look tab. Island uses it to hear the battery level your headphones report when they connect, and to know whether anything is connected, for the Bluetooth icon of its own status bar. You should know that this Android permission is broader than that. It also lets an app see your paired Bluetooth devices and act on their connections. Island does not list, scan for, connect or disconnect anything, stores nothing about your devices and keeps their names out of the debug report. A name is held in memory for a few seconds around the moment a headset connects, to match the level to it, and for as long as its pop up stays on the Island, and is then forgotten. Everything else works without it, and switching the setting off stops Island listening and forgets those names at once.
- The second is **Photos**. Android asks for it only when you switch on *Screenshots* on the Activities tab or press Allow beside Photos on the Setup tab. Android has no permission for screenshots alone, so choose to allow all photos: a few picked photos never include a new one. Island uses it for one thing. When the phone's photo library changes, it looks only at pictures saved in the last few seconds to the Screenshots folder, and shows the newest. It never opens or lists your other photos, never changes or uploads a picture, and keeps nothing: the small picture lives only in the pop up and goes with it, and no file name or folder reaches the debug report. Delete goes through Android's own prompt, which asks you first. Switching Screenshots off stops Island looking at once.
- The third is **Calendar**. Android asks for it only when you switch on *Next up* on the Activities tab or press Allow beside Calendar on the Setup tab. Island only reads your calendar, never changes it, and reads only the calendars your calendar app shows: the next day of events, to find the one starting soon and the next one today for the glance. What an event is called, where it is and its link stay in memory and never reach the debug report, and on a lock screen that hides sensitive content the pill shows only a calendar. Switching Next up off stops Island reading and forgets what it read.
- **Replace the status bar** is off until you switch it on. It asks Shizuku, a separate app you install and start yourself, to run one small helper of Island's with the rights of Android's shell. The helper does one thing: it tells Android to hide the status bar's icons and to show them again. While the switch is on, Island also keeps which apps have a notification, in memory, for as long as those notifications exist, and reads the kind and strength of your connection, never a network's name. Switching it off ends all of it.
- Island never draws a camera or microphone indicator of its own and never hides Android's. To keep text out from under Android's green dot it asks Android one thing: whether some camera or the microphone is in use. The answer is a yes or a no. It needs no camera or microphone permission, never says which app, and nothing is recorded or kept: the debug report says what the answer is at the moment you copy it and holds no history of it.
- A reply is sent only when you tap one of the ready answers under a message you pulled open, or type one there yourself and press Send, only through that app's own Reply button, and never from a locked phone. The answers are shown while that pop up is open and kept nowhere: not stored, not in the debug report, and let go from memory together with the notification's buttons the moment the pop up leaves the Island. What you type lives only in the text field on screen. It is never stored, never written to the debug report, and it is gone when the pop up goes. It is typed with your own keyboard app, like text in any other app.
- Island never cancels, snoozes or marks your notifications as read on its own. A button such as Mark as read, Archive or Delete appears only when the other app put it on its notification, in that app's order and with that app's own words, and pressing it is your action, carried out by that app. Island never shows an app's button that the app did not offer. The one thing that can come from your phone and not from the app is a reply suggestion: Android's own notification assistant suggests short answers to a message, and Island shows them beside the answers the app offers. A switch on the Activities tab turns the phone's suggestions off. The sound output button on the music card is not an app's button: it is a control of your phone, drawn by Island, and all it does is open your phone's own output switcher.

## Good to know

- In the Standard layer Android draws the status bar on top of the pill and keeps overlays off the lock screen. Use the System layer if that bothers you.
- **Replace the status bar** on the Look tab needs Android 12 or newer and Shizuku. Shizuku stops when the phone restarts, and until you start it again you see the phone's own bar. If Island crashes, is stopped or is updated, Android brings its own bar back by itself. The lock screen, landscape, fullscreen apps and screens that hide overlays keep the phone's own icons or show none. Pulling down beside the pill opens your notifications as always. A touch on the resting pill never does: a tap, a pull down, a swipe sideways or a hold opens the glance. A pull on the pill of something live opens the Island. A card or a pop up takes the place of the clock and battery until it closes. The icons are Island's own drawings: the Wi-Fi strength is an estimate, and only the SIM that carries your data shows. Hotspot, Data Saver, roaming, no service and Wi-Fi without internet show as on the phone's own bar. Casting has no icon, and the dot for the camera, microphone and location stays Android's own. When there is no room the least important icons go first and battery goes last. The switches under *Replace the status bar* take the number out of the battery, the notification icons off the pill, add seconds to the clock, and hide any of the alarm, Do Not Disturb, Bluetooth, sound, Data Saver, VPN, hotspot and network type icons. This has not been checked on a phone yet, and an Android update can stop it working.
- While a video or game hides the status bar, the **In fullscreen apps** setting on the Look tab decides what the Island does: *Hide* takes it away, *Important only* keeps calls, alarms and timers that are going off, and directions and holds back everything else, and *Show* leaves it alone. A message that is held back still arrives as Android's own banner and stays in your notifications. On a phone turned sideways, **In landscape** set to *Hide* comes first.
- **In landscape** on the Look tab has three choices for a phone turned sideways. *Hide*, the default, shows nothing. *Full* floats the pill at the top of the screen. *Slim* keeps a slim upright capsule around the camera on the short edge: the icon on one side of the camera, a ring or a dot on the other. A tap opens the app, and that is all it does: no text, no cards, no bubbles, no swipes, and a pop up is its icon and one short pulse. Slim only works around a punch hole camera in the middle of the short edge. On other phones it shows nothing, and the Look tab tells you which yours is. Slim has not been tried on a real phone yet. Tablets and unfolded foldables are not affected by this setting.
- On the System layer, noticing fullscreen apps works best when *display over other apps* is allowed too. Without it Island asks the screen once a second, so it can be up to a second late.
- Some screens, such as payment and permission prompts, ask Android to hide overlays. Island steps aside and comes back afterwards.
- The phone's own pop ups say only what Android tells other apps. From Android 15 on, Bedtime, Driving and other modes share the Do Not Disturb switch and Android does not say which one changed, so the pop up says "Modes On" or "Modes Off", the name your phone's settings use. Do Not Disturb's own stricter levels keep its name: "Do Not Disturb" with "Alarms only" or "Total silence".
- Island counts down only a Do Not Disturb it turned on itself. Android tells other apps that Do Not Disturb is on, never when it will end, so one you turn on yourself, Bedtime and other modes get their pop up and no countdown. Island turns its own off with an alarm. While Island is battery optimised on Android 12 and newer that alarm may come a few minutes late on a sleeping phone, and the screen coming on catches up at once. After a force stop Island has no alarm until you open it again.
- A phone that is plugged in but holding its charge (a charge limit, adaptive charging, too warm) says "Not charging" a moment after you plug in, and does not claim to charge. Why it holds is not something Island can read.
- No pop up is shown for what Island finds when it starts, for Battery Saver switching itself because you plugged in, unplugged or just got a low battery warning, or for Wi-Fi and Bluetooth following airplane mode.
- The Wi-Fi and Bluetooth pop up reports the switch and nothing else: never the network name or the device. It needs no extra permission. Bluetooth is included on Android 12 and newer. While the setting is off, Island does not listen for either switch at all.
- The music card shows up to five buttons, all of them your player's own. Besides previous, play or pause and next, a player can offer buttons such as like, shuffle or skip 30 seconds, and Island draws them with that player's pictures in the places the phone's own media player uses. A player with no tracks to skip between and no buttons of its own, as some audiobook apps are, gets rewind and fast forward when it offers them. Island adds no speed, heart or shuffle button of its own. **Extra player buttons** on the Activities tab turns the extra ones off.
- The bars beside the camera are a drawing, not a measurement. Island does not listen to your music and asks for no microphone permission. The bars move while your player says it is playing, a little faster or slower with the playback speed, ripple in grey while it is loading and rest when it is paused.
- The sound output button opens the same sheet as the media player in your notification shade. Island lists no devices and switches nothing itself. On Android 10 and 11, and on phones without that sheet, it opens the sound output panel of Settings, and on a locked phone the button is then left out because that panel would open behind the lock screen. Android 8 and 9 have no such sheet and get no button. Island cannot see whether the sheet really opened; on a phone that ignores the request the card simply closes. **Sound output button** on the Activities tab turns it off.
- *Show headphone battery* puts the level on the pop up for headphones that connect: "Pixel Buds", and beside the camera a ring with "82%". The ring turns amber at 20% and under. Pull the pop up down to see the ring larger. A new level that arrives while the pop up is up updates it in place. It needs Android 12 or newer. Android has no official way for an app to read this, so Island listens for the announcement Android's own Bluetooth makes, and that can stop working with any Android update; the pop up then says "Connected" as before. There is one level per headset, never left, right and case: Android gives other apps no way to read those. The level shows only when it arrives under the same name, within a few seconds of the headset connecting or while its pop up is still up, so a headset you renamed in Bluetooth settings, or one that reports after its pop up has gone, gets no level. A wrong number would be worse than none. This has not been checked on a phone yet.
- Android's green camera and microphone dot is drawn by Android above everything, the Island included. On the System layer, once a camera or the microphone has been in use for a second, the value at the right of an open card's top row moves in a little so the dot does not sit on it. Face unlock and other glances shorter than a second move nothing. Android 17 also shows the dot for location, which no app can see, so the value stays put then. This has not been checked on a phone yet.
- The name beside the app's name is the headphones or speaker your phone's own sound goes to. It needs no Bluetooth permission. On Android 12 and older Android does not say which of two connected devices is playing, so with two connected the card shows a drawing and no name. After you switch between two connected devices the card can take a few seconds to follow.
- While a player plays on another device (Chromecast, Spotify Connect and the like) the card says "Casting" and the bars give way to a cast drawing. Island does not know the name of the TV or speaker; your phone's output sheet, one tap away, does. The volume bar appears only when that device accepts a set volume, never for your phone's own volume, and not on a locked phone. **Volume bar when casting** on the Activities tab turns it off.
- The flashlight's brightness slider needs Android 13 or newer and a flash with more than one level. It works on the open card of an unlocked phone; the pill and the lock screen keep the plain Turn off button. Island cannot turn the flashlight on. Once you have dragged the slider, Android counts Island as the app that turned the flashlight on, so the flashlight goes out if Island is stopped, updated or force closed. Until you drag, Island only watches.
- Island makes no sound of its own. When a timer ends, your clock app rings as it always does.
- Next up sets no alarm and never wakes the phone. It reads your calendar when Island starts, when the calendar changes, when you change the time or the time zone, when you come back to Island and when the screen comes on, and counts down only while the phone is awake. All day events, events you declined and cancelled events never show. The Join button appears for links to Google Meet, Zoom, Microsoft Teams and Webex in the event's place or description; other events have Snooze only. Two events at once show the one that starts first. This has not been checked on a phone yet.
- The screenshot shelf appears once the phone has saved the picture, so it is never in the screenshot it shows. A second screenshot taken while the shelf is up does include it, unless *Hide from screenshots and recordings* is on in the Look tab. The shelf takes its turn like any pop up: behind a call or a message it waits, and it is dropped if it waits too long. This has not been checked on a phone yet.
- Mute, speaker and other call buttons appear only when your phone app puts them on its call notification. They do exactly what that app's notification buttons do, and Island has no call controls of its own. A phone app that offers only Hang up gets only Hang up, and a ringing call stays Decline and Answer. A button is drawn with Island's own symbol where its label is an English word Island knows (speaker, mute, hold, keypad, video), otherwise with the picture the phone app sent, and a button with neither is left off the card. A button looks switched on only when its label proves it, as "Unmute" and "Resume" do. Pressing one never changes how it looks: that happens when your phone app says so.
- The screen recording card comes from the notification your phone's recorder posts while it records. Island does not detect recording in any other way, never starts one, and its Stop button is the recorder's own. If the recorder offers no stop button, or several, the card has none. There is no countdown and no microphone state. Other recording apps show as ordinary live activities when they post one. This has not been checked on a phone yet: if your recorder posts something Island does not recognise, its notification is treated like any other. "Screen recording" on the Activities tab turns the card off.
- The card for an alarm or a timer that is going off shows the clock app's own buttons, in that app's order and with its words. Island never stops or snoozes anything by itself. The button that stops the alarm is filled only when the clock app says that is what it does; otherwise all buttons look alike. If nobody deals with the card it folds back into the pill after 30 minutes. When Do Not Disturb silences the alarm there is no card, only the pill. On a locked phone the clock app's own full screen alarm is what you see. **Alarms and timers going off** on the Activities tab turns this off.
- Island tells a ringing alarm from a running timer by one thing: the clock app asks Android for the whole screen only when something is going off. A clock app that does not do that gets no card.
- **Open on important updates** on the Activities tab: Android has no way for an app to mark an update as important, so Island works it out. It opens when the title or the short status changes its wording, or when a staged progress bar reaches its next part. Ticking minutes and percentages never open it, nor do the body text, navigation, calls, music, stopwatches, or anything on a silent channel or silenced by Do Not Disturb. One activity opens the Island at most every 20 seconds, and never while another pop up is up or your finger is on the Island.
- An activity whose app stops updating it goes quiet. A countdown that has passed zero loses its clock, and two minutes later the activity dims and steps behind everything that is still alive. So does a progress bar that has not moved for half an hour. After another half hour it leaves the Island, and it is back the moment its app updates it. The notification itself is never touched. Calls, navigation, music, stopwatches and bars of unknown length are never treated this way, and nothing is written on the card about it, because a slow upload is not a broken one. A screen reader says "No update for a while".
- On the lock screen, anything that has to open an app asks you to unlock first. Tap a pop up or a card there, or press a button that opens a screen or that its app marks as needing you, and your phone's own PIN, pattern or fingerprint prompt comes up. Once the phone is unlocked the Island carries on; back out and nothing happens. Buttons that need no screen, such as Decline, Stop or Mark as read, work without unlocking, as they do in your notifications. The prompt is Android's own, brought up by an empty screen of Island's that closes straight away. It is started by the app, not by the accessibility service, which still only places the Island's window. Android allows an app in the background to do this only in some cases, and the System layer is one this was built for but could not be tried on a phone yet: where Android refuses, the Island does what it did before and opens the app behind the lock screen.
- **Reply from pop ups** on the Activities tab: pull a message pop up open and up to three short answers appear under its text. They are the answers the messaging app put on its notification and, with **Show the phone's suggested replies** on, the ones your phone suggests. Tap one and it is sent, as if you had picked it in your notifications. Many messages have no ready answers, and then there is no row. An answer that does not fit the row is left out whole. Press the Reply button and the buttons give way to a text field with your keyboard: type, press Send, and the answer goes out the same way. The card keeps its size and the pop up stays for as long as you are typing. The round button beside the field closes it while it is empty, and so does Back. An answer the app wants you to look over first is put into the field, not sent. If the field is left alone it closes by itself, after 20 seconds when empty and after a minute with text in it. A call or an alarm that comes in while you type takes the Island and what you typed is lost. While the field is open, the app underneath does not get your keys; it gets them back when the field closes. Typing has not been tried on a phone yet. If the keyboard does not come up, the Island closes the field and opens the conversation in its app, and after two such tries the Reply button goes straight to the app until Island restarts or you switch **Reply from pop ups** off and on. With that switch off there are no answers and no field, and Reply opens the app. As with a reply from your notifications, most messaging apps then mark the conversation as read: that is the app answering your reply. "Sent" means handed to the app; Android gives no receipt, and an app may ignore a reply that does not come from the phone's own notification shade.
- The Home tab has two buttons to try things out: one shows a test activity for a minute and the other sends a test pop up. Neither needs music, a call or another app.
- The design and motion are this app's own. It is inspired by the iPhone's Dynamic Island and does not claim to match it.
- A pop up pulled open, and any live card, shows up to three of the buttons the other app put on its notification. Where that app says what a button does, the button carries a small drawing: a tick for Mark as read, a box for Archive, a bin for Delete. Where three buttons share a row and there is no room for the drawings beside the whole words, the row shows words only.
- After you press a button on another app's card it dims for a moment and cannot be pressed again until the app answers or two and a half seconds have passed, so a double tap never fires twice. Android gives Island no on or off state for such a button, so Island shows whatever label the app posts next and never flips a switch on a guess.

---

## For developers and agents

### Build from source

Requirements: JDK 17 or newer and Android SDK 36. From the repository root:

```sh
export ANDROID_HOME="$HOME/Library/Android/sdk"   # or wherever your SDK lives
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

The APK is `app/build/outputs/apk/debug/app-debug.apk`; install it with `adb install`. Application ID `dev.luinbytes.dynamicisland`, minimum API 26, target API 36. Pull requests build, test and lint on GitHub Actions and attach the debug APK. No release-signed package is published.

### How it is put together

```
core/       the activity model, the state engine, settings, gesture meaning
geometry/   cutout classification and layout: pure Kotlin, no Android types
sources/    adapters that report facts: media, device signals, notifications
overlay/    the window host for both drawing layers, and the two services
ui/scene/   the renderer: one composable that animates between layouts
ui/app/     the app's own screens
```

Adapters report facts to the engine. The engine publishes one immutable snapshot per change. The geometry turns a snapshot and a display into a layout. The renderer animates between layouts. Adapters never draw, and the renderer never decides what is shown.

- [Product decisions](docs/product/01-product-decisions.md): the choices this app makes where the research left them open, and why.
- [Reference specification](REFERENCE_SPEC.md): the research into the iPhone behaviour and Android's platform limits.
- [Agent workspace](agents/README.md): handoffs and working notes.

<p align="center">
  <a href="https://luinbytes.dev"><img src=".github/luinbytes-88x31.gif" width="88" height="31" alt="luinbytes.dev"></a>
</p>
