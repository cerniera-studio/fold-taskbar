# Fold Taskbar

A taskbar for the Galaxy Z Fold 8 Ultra's main screen that works with any launcher, including Smart Launcher. One UI switches its own taskbar off when a third-party launcher is the default; this replaces it.

## What it does

- Pinned apps on the left, recent apps on the right, and an all-apps grid. Recent apps keep their place in the bar.
- Tap an app to switch to it. Hold an app to open it in split screen, open it as a pop-up (experimental), pin, unpin or reorder it.
- Shows everywhere on the main screen, home screen included. Hides on the cover screen, the lock screen and the notification shade, and steps aside for the keyboard only if the keyboard would cover it.
- Movable: hold the grid button (the bar's handle) and slide it anywhere. In the hinge pair, the second capsule has its own grip at its outer end, so each half moves on its own (one over each app in split screen). It docks to edges (upright on the sides) and centres on the crease when close to it.
- Collapses to a high-contrast tab: throw it off an edge, or hold the grid button and choose Collapse to a tab. The tab samples the pixels around it and flips its tone to stand out.
- Icons come from any installed icon pack in the standard format, so the bar and grid match your home screen. Apps the pack does not cover get its background and mask. Icon Pack Studio packs must first be exported with the Icon Pack Studio Exporter: until then only Smart Launcher can see them.
- The grid pours out of the grid button itself, a drop that empties into the panel through a pinched neck, and its icons bubble up on soft springs; opening an app drains the grid into its icon. The active-app light travels as a liquid, thinning as it stretches. Taps ripple through neighbouring icons.
- Search in the grid (27 Dec 2026): a field on the edge nearest the bar. Tap it and type: the grid rises clear of the keyboard and closes round the apps that answer, by the start of any word, by initials or with one slip forgiven. Enter opens the first. Nothing typed is kept or sent.
- **Undo.** Unpin an app, or take a recent app or a pair off the bar, and a plaque beside the bar offers Undo for a few seconds: it goes back exactly where it was.
- Two shapes (Hinge pair, Capsule), three finishes, three icon sizes. Smoked glass is adaptive zone by zone: each of eight stretches of the bar reads what is behind it and turns dark over light content, light over dark, with a trace of the colour underneath, blended into one continuous piece of glass.
- App switching: Fanale (default, 23 Oct 2026) lights the switch like the Giulietta's rear lamps: a ring of LED beads sweeps round the icon you touched, the app's window crosses the screen on a beaded edge of light set in a dark lamp housing, casting a shadow ahead while the app behind dips, and the beads run out like an indicator as it seats. Pour is drawn by the bar itself, so One UI cannot override it: the app's last screen swells out of its icon like syrup, far edge leading, near edge letting go last, then melts into the live app. Or Zoom (the app's last screen grows out of its icon and dissolves into the live app), Reveal, Grow or the system animation. A refused animation never stops an app opening.
- Drag any app out of the bar (press and slide) or the grid (hold, then slide) for a true One UI split screen. The bar hands Android an app drag, the same route Samsung's own taskbar uses, so One UI's own drop zones, app picker and divider take over.
- Vanishes the instant the phone starts to fold (hinge sensor), so it never lingers on the cover screen.
- App pairs: hold an app and choose Pair with another app, or hold the grid button to save the two apps on screen as a pair. Pairs sit in the bar: drag a pair to either half and the first app opens while the second lands in One UI's split, in one movement. Tapping a pair opens the first app and points you to the drag.
- Always showing by default, or auto-hide: swipe up where the bar sits to call it back. Hold the grid button to switch.

## Bellezza Necessaria (23 Oct 2026)

- **Presence:** Always, or Trim: the bar rests as a fine line of trim; the first touch wakes it, icons rising from your finger; slide along to swell them, lift on one to open it.
- **Finishes:** Smoked glass, Membrane and Rosso lacquer adapt zone by zone to what is behind them; Visconti and Paper are fixed.
- **Membrane:** lift an app out and its neighbours yield towards the gap. **Concentrato:** while dragging, everything else steps back; fast drags strip the drop guide to the app and its landing place; flinging the grid fades its labels.
- **Depth switches (24 Oct 2026):** Fuoco (a focus pull), Cascata (a trencadís mosaic arcing out of the icon) and Onda (a ripple welling up from the icon). The app you are leaving falls out of focus behind the arriving one, using Android's cross-window blur where One UI allows it (dimming only where it does not). Switching again within 700ms is cycling, and each switch gets quicker and shallower.
- **Adaptive pill:** the active-app light reads the glass beneath it and takes the tone that stands out, ringed in the opposite tone. It sits centred in its own 9dp strip beneath the icon, ring and glow included, so it clears the icon and the bar's rim whether the bar lies flat or stands upright.
- **Membrana switching:** the app arrives as a membrane whose edges bow against their own speed and snap taut.

## Cortesia (28 Dec 2026)

A courtesy: the step aside that lets someone pass. When the bar's place lies over one of an app's buttons, that half slides along its edge to the nearest clear stretch, 8 dp from the button, keeping to its own side of the crease and clear of the other half. With nowhere in reach (two fifths of the screen) it shrinks to its line of trim, against the edge, and the button beneath answers its own touches; touch the line and the bar opens for a few seconds. Once the way has been clear for about a second it goes home. The saved place is never changed.

It asks each thing on the screen only where it is, whether it can be seen or tapped, and whether it scrolls: never its words (a unit test holds `Cortesia.kt` to that). A list with more to scroll never moves the bar; its last rows do, when no part of one is left to touch. During a full-screen video nothing slides. It applies to Always, Recede and Trim, over apps on the main screen, and can be switched off under Showing the bar.

Known limits: a web page's fixed buttons can't be told from the page that scrolls behind them; a game or a drawing that tells Android nothing about its buttons is not seen; before Android 13 the line can't hand its touches over.

## Open above the bar (31 Dec 2026, a trial, Job 29)

Hold an app and choose it: the app opens in a window that stops 6 dp short of the bar, over the home screen, and the bar stays in full beside it whatever In apps says. The words follow the bar (above, below, beside). One UI has the last word on where a window lands, so the log records what was asked for and what came. Only Android's own bar may reserve screen space (`DisplayPolicy`), so this is the app giving way, not the bar moving beneath it. Rules in `AboveRules.kt`.

## Atrio (2 Jan 2027, a trial, Job 52)

*An entrance hall.* A home screen of our own, in this same app, so there is one bar at home and inside apps. Under **Home screen** in the settings: **Try it** makes it the home app once Android has asked; **Look without switching** only opens it. It isn't offered to Android until one of them is tapped, and Smart Launcher stays installed.

- **The page:** glance on the left of the crease, act on the right; on the cover, glance above and act below. One large place, four small ones and the weather's, each holding a real widget. **Bring in** fills them with Momento, Nodo, Riserva, Dorso, Music and Cielo; hold a widget to put it in the large place, choose any other app's, or take it away. Momento is what changes with the hour.
- **The bar** is the one you have. The page stops where the bar begins, wherever it stands. The cover, which has no bar, gets a dock with the same pinned apps.
- **All apps:** slide up, or the four squares. In categories or A to Z, with one search that puts what you open most first. Hold an app to move it, hide it or reach its own shortcuts; or hold and carry it. Hidden apps leave the home, the bar, its grid and search.
- **Hands:** slide down for the notifications, home to put everything away, hold an empty part of the page for the wallpaper and the way back.
- **Safe to try:** if it fails to last three times running, it withdraws and Android returns to the home app before it.
- Everything it remembers stays on the phone (`HomeStore.kt`). Places and categories are in `HomeRules.kt` (`HomeRulesTest`), the walk in `.github/atrio.sh`.

Known limits: Android asks once before a home app may show widgets; cards open with the bar's own motion, not out of the card itself; nothing is carried between apps yet; Recents and the home gesture's animation stay Samsung's.

## Buio in sala (5 Dec 2026)

When an app plays a video full screen (it has hidden the status bar, fills the screen and its media session is playing), the bar sinks into its line of trim and the trim dims slowly, as the lights go down for the film. Pause the video and it comes back at once. Swipe up where it sits, or touch the trim, and it wakes; untouched for a few seconds while the film plays on, it sinks again. A swipe that brings back Android's own bars lifts it too, until they hide again. A tab dims with it. Hide already keeps the bar out of the picture, so the dark applies to Always, Recede and Trim. It uses the notification access that now playing and Spia use, and can be switched off under Showing the bar.

## Cucitura (18 Dec 2026)

The crease is a control the hand can feel. While music or a video plays on the open main screen, a finger along it turns the volume (lower third; left third with the phone turned) or moves through what is playing (upper third; right third), with a haptic detent at each step. Up, or right, is always more. The middle third is never taken.

- In a full-screen video a slide takes it at once. Over anything else the finger rests for a fifth of a second until it clicks, so a scroll starting on the crease is still a scroll.
- Taps and flicks on the strip are repeated for the app beneath (`canPerformGestures`, used for nothing else).
- One volume detent is one of the phone's own steps. One scrub detent is 5 s up to 10 minutes, 10 s up to an hour, 30 s beyond. The picture follows when the hand pauses.
- Seen as a champagne saddle stitch along the fold and a small plate with the figure, only while a finger is on it, and for the first five times something starts playing.
- With nothing playing the strips do not exist. Main screen only: the cover keeps One UI's back gesture.

## Isola (1 Jan 2027, a trial, Job 39)

*An island.* On the cover screen, where the bar never goes, a call, directions or music hang round the camera as one sheet of black glass with a wave of broken tile along its foot. Closed: a mark, a word and the gauge. Open: the picture (touch it for the app), the words and one action. Nothing live, and it isn't there.

- **The tile is the gauge:** lit pieces are the part of the track heard, or how near the next turn is. A call has no end to measure, so its tile only catches the light. Open, slide along the tile to move through a track.
- **Hands:** tap or pull down to open (it follows the finger), tap or push up to close, push up when closed to put it away until there is something new, sideways or the round mark to change between two. An open one pulled further gives way to the notification shade.
- **A ringing call opens by itself.** Answer and decline are the call notification's own buttons; a button the notification doesn't carry isn't drawn.
- It steps aside for the app it speaks of, for anything of Android's in front, when locked, and (music only) when an app is full screen.
- Two windows: the glass takes no touch and never resizes; the touch window is only as big as the glass. Uses the accessibility and notification access the bar already has; nothing is kept or sent. Files: `Isola.kt`, `IsolaView.kt`, `IsolaNews.kt`, `IsolaRules.kt` (`IsolaRulesTest`), `.github/isola.sh`.

Known limits: Samsung's own call pop-up and Now Bar can't be removed by an app; the gauge for directions needs a distance in the map's notification.

## Stallo (21 Dec 2026)

*A stall; a seat kept for someone.* Move the bar, collapse it or change In apps while one app is in front, and a small plaque in the bar's finish appears beside it for six seconds: **Only in WhatsApp** (the app's icon, its name, and a champagne hairline draining while the offer lasts). Tap it and that place, tab and In apps choice are kept for that app. The bar goes back there every time the app comes forward, and to your usual place everywhere else. Changes made in that app afterwards stay its own. Holding the grid button offers **Only in …** or **Back to usual place in …** at any time; Taskbar settings lists the apps under Showing the bar → Only in this app. The home screen and the settings always use the usual place.

Also on 21 Dec: Rosso's and Carbonio's clear-coat reflection is a soft line of light (a fine core with a bloom that dies away) instead of a solid stick, and Rosso's flake is a faint sparkle in the light rather than separate white specks.

## Spia (16 Nov 2026)

A car's tell-tale lamps in the bar's trim, at its outer end beside now playing. One small lamp per person or kind of thing, lit until its notification is dealt with (opened, cleared here, swiped in the shade or read in its app):

- **Rosso:** one lamp for each person you name, matched on message senders, the people a notification lists, or failing that its title.
- **Amber:** work apps (Teams, Outlook, Slack and Gmail to start; choose in Settings).
- **Green:** something arriving: rides and deliveries (Uber, Uber Eats, Deliveroo, Just Eat, Amazon, Royal Mail, DPD and Evri to start). Their ongoing trip notifications count.
- **Champagne:** the Cerniera apps (a Nodo knot falling due, Riserva's reserve notice).

Tap or hold the lamps for one line each: tap a line to open it, or clear a lamp. While an app has the whole screen the lamps fold down to one pip. Spia uses the same notification access as now playing; the lamps are worked out in memory from the notifications showing, and nothing is kept or sent.

## Riserva's meter (16 Nov 2026)

When the Riserva app is installed, the bar notes which screen is on (main, cover or off), the app in front, the charge left and the current, on every change and every five minutes while a screen is on, and hands each reading to Riserva. A new app is read as it arrives and sent once it has been in front for five seconds (Consumo, 23 Dec 2026). The home screen, the lock screen and two apps side by side name no app. The app's name goes to Riserva and nowhere else. It does nothing when Riserva is absent, and can be switched off in Settings.

## Spiegato (31 Dec 2026)

*Unfolded.* The bar times how long the phone has been folded, and when a Nodo knot waits for the next unfold, tells Nodo once the main screen is open, unlocked and clear of Fold Motion. Nodo decides whether it was long enough. Time on the lock screen isn't counted, opening and folding again without unlocking doesn't end the wait, and the count survives the bar being restarted. Rules in `Spiegato.kt`, tested by `SpiegatoTest`; Nodo's emulator walk runs the two apps together.

## Settings

One screen in the apps' own palette and type (Italiana and Jost, bundled under the Open Font Licence): tiles for choices you compare, segmented controls for degrees, switches for on and off, the guide folded right under the title, and the event log and notes folded away at the foot.

## Get the APK

The **Build APK** workflow runs on every push. Open the latest green run under **Actions**, download **FoldTaskbar-apk**, unzip it on the phone and open the `.apk`. Every build is signed with the same key, so new builds install over the old one.

## First run

1. Open **Fold Taskbar** and tap **Accessibility settings**. Find Fold Taskbar under Installed apps and turn it on.
2. Android blocks accessibility for sideloaded apps at first. If it says the setting is restricted, tap **Allow restricted settings** in the app, then the menu in the top corner of App info, then **Allow restricted settings**. Repeat step 1.

## Why an accessibility service

It is the only way an ordinary app can draw over every other app, know which app is on screen and ask for split screen. The service listens for window changes, and over an app for scrolls and changes, so Cortesia can read where the buttons along the bar's edge sit. It does not read text, or what a button says. (Spia's lamps come from notification access, a separate permission you grant in Settings.)

## Limits

- The bar floats over apps. Unlike Samsung's taskbar, it cannot make apps resize above it, so it covers a strip at the bottom.
- True split screen only comes from a drag: One UI refused every other route in testing (its split shortcut, a fresh window, a relaunch). So the hold menu's split option and a tapped pair show where to drag instead of opening a lesser split.
- Flex mode (phone half open) hides the bar, because the hinge reads as closing.
- Pop-up windows use a mode Android hides from ordinary apps. One UI may open the app full screen instead.
- Cucitura can scrub only where the player lets its place be moved and says how long it is; live streams and some apps do not, and there the crease is volume alone.
- Buio in sala knows a video is playing from Android's media sessions. A player that publishes no session (rare) is not seen, and the bar stays over it.
