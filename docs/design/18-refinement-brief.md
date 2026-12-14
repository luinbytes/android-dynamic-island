# Island visual refinement brief

Owner feedback after using it on a Pixel: "looks a bit chunky in places, a lot of dead space. A notification
needs to feel first party to the phone and deeply integrated, especially with Pixel live activities."

Evidence from the render gallery (app/build/island-gallery, regenerate with -Pisland.gallery):
- Cards leave the whole camera row empty and start content under it (alert, message, status, locked message).
- The locked message card is a huge box holding one word. The charging alert is a tall card for one line.
- Status card repeats itself ("Torch / On" plus "On" in the corner).
- Compact pills have slack between the leading icon and the camera; coloured neon rims read as third party.

## Principles
1. The camera row is prime space, never padding. In every card and alert the row beside the sensor carries
   app identity on the left (small app icon + app name) and the key value or accessory on the right.
2. Height hugs content. No minimum card heights beyond what the content needs. Body starts 6 dp under the
   sensor, 12 dp bottom padding, 14 dp side padding. Row gap 6 to 8 dp.
3. One line alerts are WING alerts: the pill widens at row height (icon + title left of the camera, value
   right). Only alerts with a second line or actions drop a card, and that card uses the camera row as header.
4. Nothing is said twice. No duplicate value in header and body.
5. Locked or redacted content collapses to a wing ("Messages" left, "1 new" right), never an empty card.
6. First party look: restrained. Default rim is a hairline (1 dp, about 10 percent white), no coloured bloom.
   Accent colour lives in the icon, the key value and progress. "Accent glow" setting keeps a subtle glow
   for people who want it, default off.
7. Typography: use the platform's own face. Try Typeface "google-sans-text" / "google-sans" (present on
   Pixel) and fall back to the default sans. Tabular figures for timers and percentages. Sizes: title 15 sp
   medium, secondary 13 sp, header label 12 sp, compact pill 13 sp medium.
8. Buttons follow Material 3: tonal pills 36 dp high for text actions, 40 dp circles for transport.
   On API 31+ neutral containers take Material You system colours (system_neutral / system_accent),
   so the Island matches the phone's theme. Setting "Match phone colours", default on.
9. Expanded card corners are concentric with the display corners where RoundedCorner is available (API 31+),
   otherwise the current radius. Compact pill stays a stadium.
10. Compact pill: leading icon 4 dp from the sensor edge side padding 8 dp; trailing text hugs. Pill is as
    narrow as content allows; never wider than content needs.

## Live updates (Android 16 promoted ongoing notifications) and progress notifications
- Compact pill mirrors the status bar chip: app small icon (monochrome, tinted with the notification colour)
  leading; trailing is, in order of preference: shortCriticalText ("android.shortCriticalText"), a
  chronometer from `when` (count up or down per "android.chronometerCountDown"), progress ring, nothing.
- Expanded card mirrors the notification shade's live update: header app icon + app name (+ sub text),
  title, text, then the progress bar.
- Notification.ProgressStyle (API 36, template "android.app.Notification$ProgressStyle"): read segments
  (length, colour), points (position, colour), progress, indeterminate, styledByProgress, tracker icon,
  start icon, end icon. Draw a segmented bar with gaps, points as dots, tracker icon riding the bar, start
  and end icons at the ends. Fall back to the plain bar from EXTRA_PROGRESS / EXTRA_PROGRESS_MAX.
- Use the notification's `color` as the accent when set and legible on black (lift dark colours).
- Large icon (if any) sits trailing in the card, 40 dp rounded.
- Up to three actions as tonal pills; honour the action order from the app.
- BigTextStyle text allowed two lines; everything else one line each.
- Everything must still pass lock screen redaction rules already in the code.

## Guard rails
- Geometry invariants and their property tests must keep holding (sensor never covered by content, nothing
  off screen, all 14 presets and random displays). Update expectations only where this brief changes intent.
- Every cutout shape still works: centre hole, corner hole, pill, notch, wide notch, dual, none.
- Large font scale (gallery "e" states) must not clip.
- Touch targets at least 40 dp even when the visuals are smaller.
- No dashes as punctuation in any user facing text.

## Interaction model (owner: "it needs to feel intuitive... they hold it and drag it down to expand")
Every instinct should land on something sensible, and the Island should follow the finger, not wait for
the gesture to end.
- Pull down on a pill, bubble or pop up: expands it. Finger tracked: the body grows with the drag with a
  rubber band, commits past about 40 percent of the travel or on a downward fling, springs back otherwise.
  Light haptic tick at the commit point. A pop up pulled down becomes the full card for its activity, or,
  for a plain notification, its full text (up to 4 lines) plus its actions.
- Tap a pill: expand (the same thing Android 16's status bar chip does). Tap the body of an expanded card:
  open the app. Tap a pop up: open the app, like a heads up notification. Setting keeps "tap opens app".
- Touch and hold a pill or pop up: expand, with a haptic, so the iPhone habit works too.
- Swipe up on a card or pop up: collapse or dismiss, finger tracked. Swipe sideways on a pop up: dismiss it.
  Swipe sideways on a pill: next or previous activity. Tap a side bubble: switch to it.
- Touch outside: collapse. While a finger is down nothing times out, collapses or gets replaced under it;
  a new pop up waits until the finger lifts.
- Hit areas: the touch target extends at least 8 dp past the visible pill and is never less than 48 dp
  tall for controls, but must not swallow status bar gestures: a drag that starts outside the Island still
  opens the notification shade. With nothing showing, the Island takes no touches at all.
- Corner and off centre cutouts: same gestures, cards open towards the screen centre. Landscape: same.
- Reach: actions sit on the bottom edge of the card, closest to the thumb. Destructive or call actions
  never sit where the expand gesture ends, to avoid accidental taps (ignore taps for 250 ms after a card
  finishes expanding under a finger).
- TalkBack: every gesture has an accessibility action equivalent (expand, collapse, dismiss, open).

## Hiding must never strand an activity (owner hit this: music playing, nothing in the Island)
- Swiping an activity away is a soft dismiss, not a permanent hide. It comes back by itself when it
  meaningfully changes (new track, playback resumed after a pause, a timer finishing, a call state change,
  a new live update stage) and, at the latest, after the screen has been off and on again.
- A sideways swipe on the only activity must be deliberate: require a longer travel (at least 56 dp) or a
  fling, so a sloppy tap or the start of a pull down never hides it.
- The home screen keeps listing hidden activities with a Show button, and the status line under "Island"
  says "Hidden by you. Swipe down on the camera to bring it back" when everything eligible is hidden,
  instead of "Waiting for something to show". A pull down or tap on the camera area (the resting home
  rectangle) restores hidden activities.

## Balanced sides (owner, after seeing the new renders: "not a huge fan of the lopsidedness")
Implemented: `GeometryTuning.balancedSides`, the "Balanced sides" switch on the Look screen, gallery states h0 to h5.
It gives way in one case: where the wider body would leave no room for a bubble the content hugging body can show.
- New setting "Balanced sides", default ON, in the Look screen: when the camera is centred (centre hole,
  centre pill, notch, or no cutout), the compact pill, wing pop ups and the multiple bubbles row extend the
  same distance on both sides of the camera. Each side takes the width of the wider side, so the camera sits
  in the exact middle of the pill. Content stays hugged against the camera on each side (leading content
  right aligned to the camera, trailing content left aligned), not pushed out to the pill ends.
- With one bubble on one side only, mirror the space on the other side is NOT required: bubbles are
  separate shapes. Only each body is balanced around the camera.
- OFF gives the current content hugging widths.
- Corner and off centre cameras ignore the setting (there is no symmetric option there).
- Add gallery states for balanced on and off, and geometry tests: with the setting on and a centred sensor,
  |pill.centerX - sensor.centerX| is under one pixel for every compact and wing request.
- Pop ups and cards follow the same rule (owner, after the test pop up came out 125 dp left and 78 dp right
  of the camera): with the setting ON and a centred camera, a pop up or card whose header is split by the
  camera is ALWAYS centred on the camera. Each side is as wide as the wider side needs. There is no limit
  on the empty width this may cost. The header's value ("now") sits at the right edge of the centred body,
  so the right half is in use, and the text rows keep the shared left edge. OFF hugs the content.
- Two cases where a centred pop up is not possible: where the card has no room for the wider side on both
  sides of the camera, the pop up is the whole card. And a whole card is centred on the screen, so on the
  one preset whose centred camera is not in the middle of the screen (two holes side by side, 5.5 dp to
  the left) a whole card is 5.5 dp off the camera.

## Debug report (owner asked: a button that copies verbose debug logs to the clipboard)
LATE ADDITION for the polish step. The base exists: core/IslandLog.kt (in memory ring buffer, started from
IslandRuntime.initialize, records every engine snapshot change and every overlay status, lock, screen and
enabled change) and a "Copy debug report" button on the Setup screen. Make it deep: add IslandLog.log(area,
message) calls at every decision point so a pasted report explains any "why did it not show" or "why did it
do that": each gesture recognised and what it resolved to (start, commit, cancel, with distances and
velocity), each overlay pass outcome and window add, update, remove, resize and failure, touch region
changes, each notification admission decision (package, key hash, decision and reason), media session
discovery and phase changes, timer state changes and alarm scheduling, device alerts raised or suppressed,
soft dismiss and restore, auto collapse, alert queueing and expiry, accessibility service connect and
disconnect, listener connect and disconnect, settings changes (which key). Never log titles, text, names,
artwork or anything a notification says: IDs, kinds, package names, numbers and reasons only.

## Card shape and text placement (owner, from a screenshot of a two line pop up on a Pixel 9 Pro XL:
## "something is wrong with the curving and the placement of the text")
What is wrong in that screenshot, and the rules that replace it:
- A short card with display concentric corners (47 to 55 dp) is neither a pill nor a card: its ends are
  almost semicircles. RULE: a card's corner radius is min(concentric radius, 28 dp), and never more than
  32 percent of the card's height. Only bodies at row height (pill, wing) are stadiums. The radius must not
  jump when a wing grows into a card: animate it. (First built at 40 percent. Judged by eye on the Pixel
  9 Pro XL, the 70 dp test pop up with 28 dp corners still read as a stadium. At 32 percent it gets about
  22 dp corners and more than a third of each end is a straight line, so it reads as a small card.)
- Text sits inside the curve's shoulder: the header starts where the corner is still curving. RULE: side
  padding is max(16 dp, 0.55 x corner radius) and top padding puts the header row's centre line on the
  camera's centre line.
- Header and body do not share a left edge (the body text starts left of the header icon). RULE: one left
  edge for everything in a card: header icon, title, body text, progress bar and the first button all start
  at the same x. One right edge likewise.
- The two lines float apart with a loose gap and the block is not balanced in the card. RULE: header row,
  then 4 dp, then title or text lines at their natural line height; bottom padding equals the side padding
  minus 2 dp. A card is exactly as tall as that needs.
- The rim is tinted with the accent although Accent glow is off. RULE: with glow off the rim is a neutral
  hairline (white at 10 percent), never accent coloured.
- The pop up is wide but uses a third of its width. RULE: a pop up card is only as wide as its longest
  line and its header need (plus padding), with a maximum of the normal card width. With "Balanced sides"
  on it is always centred on a centred camera (see "Balanced sides" above). With it off it hugs its content.
- Add a gallery state reproducing exactly this: title "Test pop up", text "This is how new alerts appear",
  on a 1344 x 2992 at 3.0x centre punch hole display (add that device as a preset, "pixel9ProXl").
Status: built. Decisions taken while building it:
- REPLACED: an earlier build centred the pop up only while that added no more than 24 dp of empty width.
  That left the test pop up on the Pixel 9 Pro XL lopsided and let pop ups drift from side to side with
  their content. Now, with "Balanced sides" on, the pop up is always centred on a centred camera. With it
  off the pop up keeps its left edge and is as wide as the header and the longest line need.
- Body text never starts less than 2 dp under the camera, even when 4 dp under the header would allow it.
- When the camera sits at the left or right end of a card, the header starts beside it. The rows under it
  still share the card's left and right edge.
- A pop up with more than one text line, a "more" handle, media, a timer or a call keeps the full width.
- The Pixel 9 Pro XL preset uses an estimated hole position (92 px wide, 54 px from the top) and an
  estimated 57 dp display corner. Check both against a real device.

## Pop up review (a design reviewer refused to ship the pop ups; these rules answer the review)
- The far side of the camera is never empty on a pop up. RULE: the header of a pop up always carries a
  trailing value, right aligned on the shared right edge. A pop up with no other live detail says how long
  ago it arrived ("now", "2m"), the way a notification does. The in app test pop up says "now".
- Everything past the camera is right aligned. RULE: a header note that moves past the camera ends where
  the trailing value starts, with the dot between them ("lena@studio.example · now"). Nothing starts at the
  camera and stops short of the edge.
- A lone button. RULE: one button under text starts at the shared left edge and hugs its label, 24 dp
  either side of it and never under 72 dp wide. It never floats at the far right of a wide card. Two or
  three buttons still share the row in equal widths. A status with one button and nothing else to say
  keeps the button as a chip at the end of its wing.
- Notch pop ups hug. RULE: where the name has no room beside the camera, the whole header (icon, name,
  note and trailing value) is the first row under the camera and the camera row holds nothing. The pop up
  is then as wide as its widest row, and never narrower than the camera plus 8 dp of black either side.
  Nothing is mirrored around the notch. In a card the trailing value rides at the end of that row too.
- No camera. RULE: with no camera in the row the header sits 14 dp under the top of the card, the same
  as the black under the last row, and the pop up is as wide as its widest row or as its name, 8 dp and
  its trailing value, whichever is more.
- The wing chip. RULE: the button at the end of a wing keeps at least 4 dp of black above and below it.
  It is the row's height less 8 dp, at most 32 dp and at least 24 dp tall. A row under 32 dp grows to
  32 dp while it carries a button. The touch target stays at least 40 dp tall.
- Word boundaries. RULE: every title line, text line, header name and wing label is cut between words.
  A hyphen or a slash that joins two words counts as a boundary and goes with the cut ("Alexandria
  Montgomery…"). A cut is moved back only if at least half the line is kept.
- Even sides. RULE: a pop up cut to its content is measured with the font and the size the text is drawn
  with, at every text scale, so it ends 16 dp after its longest line as it starts 16 dp before it.
- The count bubble. RULE: one rule on every display. A bubble with room (34 dp or more) shows its glyph
  with the "+N" badge in the corner, and its progress ring opens where the badge sits. A smaller bubble
  shows only the "+N", and a bubble that shows a count never has a progress ring.
Status: built. Decisions taken while building it:
- "How long ago" is only added to pop ups that drop a card (status, message and progress). Wings, calls,
  timers and media keep what they had. A card that is not a pop up says when only for a dated message.
- A lone button is left aligned everywhere, in pop ups and in cards. The trailing chip on the text row was
  not taken: a left aligned tonal button is what a Pixel notification shows.
- A note past a 125 dp camera pill can still be cut short ("lena@stu… · now"): there is no more room.
- Body text under a notch still starts 2 dp under it, as in a card.
