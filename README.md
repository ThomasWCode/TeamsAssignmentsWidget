# Teams Assignments Widget

An Android home-screen widget that lists your **Microsoft Teams assignments that haven't been handed in**. Each row shows the title, when it's due and the class, and rows are grouped under Overdue, Today, Tomorrow and so on. The **↻** button re-syncs, tapping a row opens that assignment in Teams, and each row's **Hand in** button hands it in, after asking. Browsing Assignments in Teams yourself keeps the list up to date too.

It's a personal, sideloaded app. It isn't on Google Play, and can't be, because it uses Android's accessibility API to read the Teams app.

## How it works

The official way to read assignments, the Microsoft Graph API, needs a school IT admin to approve a permission. Instead, this app automates the **Teams app on your phone**, the way a screen reader would:

1. You tap **↻** on the widget.
2. The *Teams Assignments sync* accessibility service opens Teams straight on Assignments. It reads the **Forthcoming** and **Past due** tabs (together, everything not handed in), bringing the end of a long list into view so Teams loads all of it, then briefly opens each new or changed assignment for its class, exact due time and instructions.
3. It closes Teams and goes back to the home screen, and the widget shows the list.

A progress pill shows while it works ("Syncing assignments 3/7 · Cancel"). A first sync takes a few seconds per assignment. After that, an assignment is only reopened if its row has changed or its details are more than a day old (three days for an automatic sync, one an app such as Decrastination starts without being asked just then: a teacher's edits to the instructions don't change the row, and a sync you asked for can take a few seconds longer). Most refreshes are quick. **Full resync** in the app rereads everything straight away.

### After a sync

Once a sync ends, done, failed or cancelled, it leaves the phone where it was before (0.7.0):

- **Teams is closed**, not left on Recents to swipe away: the service opens Recents for about a second and uses the Close action of Teams' card, as swiping it away would. Android lets no app close another's task, and Teams' link always opens Teams in a fresh one, so this is the only way.
- **Then back to where you were.** From the widget (↻) or the home screen, that's the home screen. From another app (Decrastination asking for a sync, say), its card on Recents is clicked, which brings it back as it was. From this app's *Sync now*, back to its screen.
- **If Teams was in front**, it stays open on Assignments, where the sync ends. The screen it showed before can't come back: Teams' link replaces its older task itself.
- **A Teams left in the background is closed too.** Android doesn't say whether Teams was on Recents before, only whether it was in front, and the link has replaced that task anyway.
- If you leave Teams yourself during a sync, or go to another app while it leaves, nothing more is touched. If Recents doesn't open or look as expected, it goes home as before, leaving Teams' card.

### The screen held while it works

While the service drives Teams, the screen stays in portrait, and only the pill's **Cancel** takes a touch (0.8.0), however the phone is held and whether or not auto-rotate is on: for the whole of a sync, leaving Teams afterwards included, and of a hand-in, and for a row tap until the assignment is open. Teams' screens were all learnt in portrait, and a turn part-way would move what's about to be tapped. It's a one-pixel see-through window that asks for portrait, so no setting is changed: when the run ends, or the service stops, the screen turns back as the phone is held. A run that starts in landscape waits for the turn, about half a second, before it begins. With auto-rotate off, One UI keeps the turn: it makes portrait the locked rotation itself, so the screen stays portrait afterwards, as it does after any app that asks for portrait.

Touches are kept off as the ScreenLock app keeps them off: the service takes in every event from the touchscreen (Android 14 and later), so a finger reaches nothing, the Home and Back gestures and the notification shade included. Cancel is the way to stop a run; the service works out a tap on it from where the finger lands, as the button itself gets no touch. Its own taps on Teams would be taken in with a finger's, so it gives the touchscreen back for the moment each one takes (about 60 ms), and a finger only gets through then. The power button still works. It lets go when the run ends, after five minutes whatever happens, and, by Android, if the service stops. With touch exploration (TalkBack) on, Android sends it no touches, so there is no touch lock.

### Teams' notifications

Optionally, with notification access (the setup checklist's last step), the app notes when Teams posts a notification about assignments: one whose title or text names an assignment ("New assignment …", "Assignments"). It keeps only when the last one came, offered to other apps as `noticed_at` (below), and its title in **Recent steps**; it never syncs by itself, nor touches the notification. Decrastination syncs soon after one. A chat message that names an assignment counts too, at the cost of a sync. So the rule can be checked against Teams' real notices (none had been captured when it was written), every Teams notification is kept, matched or not: its channel, its texts whole (title, text, big text, sub and summary text, conversation title, inbox lines), when it was posted and whether it matched, the newest 300 and none older than 30 days, in `files/teams_notices.json` in the app's private storage (read with `adb shell run-as com.teamsassignments.widget cat files/teams_notices.json`). It holds chat messages as Teams shows them, so it stays on the phone: the app allows no backup, and shows it nowhere. Logcat (`adb logcat -s TeamsAutomation`) gets each one's channel and whether it matched, never its text.

Tapping a row opens Teams and taps that assignment's card for you. Cards are found by the assignment's own ID, so the right one opens even when several share a title.

### Handing in

Each row has a **Hand in** button. It asks first ("Hand in late?" once the work is overdue). Then the service opens the assignment the way a row tap does, checks that the screen is that assignment's (its title exactly) and still not handed in, and presses Teams' own **Hand in** button once (**Hand in late** on overdue work, **Hand in again** once a hand-in has been undone). When Teams shows it as handed in, the row goes and the phone returns to the home screen. Either way, a short message near the bottom of the screen says how it went.

- It hands in whatever work is already attached in Teams. It can't attach anything.
- **Cancel** on the pill works until Hand in is pressed. From then on, the hand-in can't be called off.
- If the screen that opens isn't exactly that assignment's (a same-named one, say), nothing is pressed and a capture of the screen is saved.
- If Teams doesn't show it as handed in within 20 seconds, Teams stays open on the assignment so you can check, and a capture of the screen is saved.
- An assignment the app has only seen on its own screen (see below) needs a sync first, so it can be found by its ID.
- If it's on neither Forthcoming nor Past due, with both lists read in full (as below), nothing is pressed and it's taken as handed in, as a sync would. Tapping a row does the same.

### While you use Teams

When you open Assignments in Teams yourself, the app reads what's on screen, without pressing anything or showing anything:

- new assignments on the Forthcoming or Past due list are added, without their instructions until you open one or sync;
- changed titles and due times are updated;
- opening an assignment saves its instructions, and adds it if the list hadn't shown it yet (say you came from a Teams notification);
- anything Teams shows as done is removed: everything on the Completed list, and an assignment whose own screen says it's handed in;
- an assignment on **neither** Forthcoming nor Past due is taken as handed in, once you've seen both lists in full, within ten minutes of each other;
- an assignment due later than now that isn't on Forthcoming, once you've seen Forthcoming in full, is taken as handed in too: only a hand-in (or the teacher) takes such work off it. So work handed in on a laptop goes from the widget the next time you open Assignments on the phone;
- a class team's own **Assignments** tab (Teams → the class → Assignments) counts for that class alone. Its Past due goes back further than the app's own list, which a sync reads, so it only updates work the widget already has;
- a list narrowed by **Filter** (to some classes) or a search adds and updates as any other, but never counts as seen in full. A sync, row tap or hand-in stops on one, and says to clear the filter.

When you've seen both lists in full, every class's and unfiltered, the widget's *Updated* time moves to then, as after a sync.

A list only counts once it has fully loaded, by the same tests a sync uses: the tab is selected, nothing is loading, the cards have stayed the same for 0.6 s (an empty list for 2 s, or 6 s if that tab had work at the last sync), and a tab you've just switched to isn't still showing the last tab's cards. *In full* means every card. Teams puts every card it has loaded where the app can read it, cards off screen included, so one look is usually enough. A long list, though, it loads in pages (Past due did once it held seven cards): until you've scrolled to its end, it may have more to come, and doesn't count in full. Should an update ever stop Teams putting off-screen cards there at all, you'd likewise have to scroll from one end of a list to the other, pausing as you go, for it to count.

Work falling due around the time you looked is left alone, since it may simply have moved from one list to the other. And anything taken as handed in this way comes back as soon as a list shows it again. Work Teams has shown as handed in, or that the widget handed in, isn't added back for 12 hours, even by a list Teams hasn't refreshed yet, and the app remembers this across restarts. If you undo the hand-in, the assignment's own screen brings it back as it was. A sync (↻) goes by Teams' lists alone, and work it finds open again is no longer remembered as handed in.

### Safety and privacy

- **Syncing and opening only press tabs and assignment cards.** They never press a button, and never *Hand in*, *Attach* or anything else that changes Teams. Taps go to the centre of a card's title, and are refused if a button, the notification shade or the keyboard covers that spot.
- **After a sync, on Recents, only two things are pressed:** the Close action of the card named *Teams*, and the card of the app you were in. Never *Close all* or another app's card.
- **Hand in is the one exception, and only when you ask.** Once you confirm on the widget, it presses the *Hand in* button in Teams' toolbar for that assignment, found by its ID, and nothing else: never *Undo hand in*, *Attach* or anything that changes your work.
- It only acts when you tap ↻, a row or *Hand in*, or when an app signed with its key asks it to sync or open an assignment (see below). Otherwise it only reads, and only while Teams shows Assignments. It only receives events from Teams, and, given notification access, reads only Teams' notifications.
- Everything stays on the phone: small JSON files in the app's private storage (the list, its log, and, with notification access, Teams' recent notifications), with nothing backed up or sent anywhere. Apps signed with this app's key can read the list through a read-only provider; no other app can.
- If a sync fails or you cancel it, the previous list stays and the widget says what happened.

### For other apps

Apps signed with this app's key, such as [Decrastination](https://github.com/ThomasWCode/Decrastination), can read the list without the widget, through a read-only content provider. The permission it needs, `com.teamsassignments.widget.permission.READ_ASSIGNMENTS`, is signature-level: Android grants it, without asking, to apps signed with the committed `app/debug.keystore`, and to no other app (`adb shell` included).

| URI or call | What it gives |
|---|---|
| `content://com.teamsassignments.widget.assignments/assignments` | One row per assignment not handed in, in the widget's order: `key`, `title`, `class_name`, `description`, `due_text`, `due_at`, `tab`, `detail_read_at`, `last_synced_at`, `attachments` (the reference materials' file names, one a line) and `links` (the web addresses its instructions link to, one a line) |
| `content://com.teamsassignments.widget.assignments/state` | One row: `last_success_at`, `status`, `status_message`, `status_at`, `assignment_count`, `sync_service_enabled`, `lists_seen_at` (when both lists were last seen in full while you had Teams open), `noticed_at` (when Teams last notified you of assignments, 0.6.0) |
| `call(root, "requestSync", null, null)` | Starts a sync, as ↻ does. The result has `started`, and `reason` when it didn't: `service_off` or `busy`. With `"auto"` as the `arg`, an automatic sync, which rereads assignments' details after three days rather than one (0.6.0) |
| `call(root, "open", key, null)` | Opens that assignment in Teams, as a row tap does. One more `reason`: `unknown_key` |

An assignment's `key` never changes: work saved from its own screen before a list showed its card (under a key made from its class and title, `h-…`) keeps that key here after it takes its Teams id (0.5.1), so an app that reads the list by key sees the same work, not work handed in and new work set; `open` takes either. A change to the list's rows is announced on the `assignments` URI and one to the state's row on `state` (0.6.0), both on the root `content://com.teamsassignments.widget.assignments` when the app's process starts. An observer of the root must register with `notifyForDescendants = true` to hear every one (without it, only the one at the start); one of `assignments` alone isn't woken as a sync starts and ends. Both calls take over the screen, so an app should only make them when you've just asked it to, or at a moment you've agreed to. Nothing the provider offers hands anything in or changes the list. What each column means is in [`AssignmentsContract.kt`](app/src/main/java/com/teamsassignments/widget/provider/AssignmentsContract.kt).

The key is in this public repository, so the permission keeps out apps from stores and other developers, not one deliberately signed with this key: install only APKs built from your own repositories.

## Install

Download `teams-assignments-debug-apk` from the latest [CI run](../../actions), or build it yourself:

```bash
./gradlew installDebug
```

Then open **Teams Assignments** and work through the checklist:

1. **Microsoft Teams installed.** Signed in, with your school account.
2. **Turn on Teams Assignments sync.** *Accessibility settings* → *Installed apps* → *Teams Assignments sync* → On.
   - If the switch is **greyed out**, Android is blocking accessibility for an app installed from a file. Open *App info* → ⋮ → *Allow restricted settings*, then try again. Installing over `adb` avoids this.
3. **Keep it running in the background.** Tap *Allow* for unrestricted battery. On Samsung, also add the app under *Settings* → *Battery* → *Background usage limits* → *Never sleeping apps*, or One UI may switch the service off.
4. **Add the widget.** Tap *Add widget*, or long-press the home screen → *Widgets* → *Teams Assignments*. It's designed for 4×3 and resizes.
5. **Optional: see Teams' assignment notifications.** *Notification access* → *Teams Assignments* → On (over adb: `adb shell cmd notification allow_listener com.teamsassignments.widget/.notices.TeamsNoticeListener`). A greyed-out switch is the same block as step 2's, lifted the same way. See [Teams' notifications](#teams-notifications).

Then tap **↻**, and leave the phone alone until it returns to the home screen.

## Troubleshooting

| Symptom | What to do |
|---|---|
| Widget says *Tap to finish setup* | The accessibility service is off (Samsung sometimes turns it off). Open the app and switch it on again. |
| *Sync stopped* | Teams went out of view mid-sync: a call came in, say (or, before 0.8.0 kept touches off, you went Home or to another app, or pulled down the notification shade). The list is from the time shown. Just sync again. |
| *Last sync failed: Couldn't read the … list* or similar | Teams may have changed its layout. See below. |
| Wrong or missing details | Run **Full resync** in the app. |
| *Hand in pressed, but Teams didn't confirm it* | Check the assignment in Teams: it may have been handed in anyway. If it was, a sync or a look at Completed takes it off the list. The saved capture shows what Teams did instead. |
| *Nothing handed in: Teams showed no Hand in button …* | The assignment's screen had no Hand in button that could be pressed, for example because it's closed. Teams is left open on it. |
| *Nothing handed in: the screen Teams opened wasn't exactly …* | Its title didn't exactly match the assignment chosen: a same-named one, perhaps, or one renamed since the last sync. Teams is left open on that screen and a capture is saved. Tap **↻**, then try again. |
| *Nothing pressed: … is on neither Forthcoming nor Past due, so it's taken as handed in* (or *Taken as handed in: …* after a row tap) | It was most likely handed in on another device, or the teacher removed it. If it shouldn't have gone, **↻** brings it back. |
| *Nothing handed in: couldn't find … on Teams' Forthcoming or Past due list* | A list couldn't be read in full, perhaps still loading. Nothing was pressed or removed; try again, or tap **↻**. |

**When a Teams update breaks syncing**, the app gives you what's needed to fix it:

- A sync that fails by itself saves a capture of the screen it got stuck on, as does a hand-in that meets an unexpected screen or that Teams doesn't confirm. One you cancel, or leave by switching apps, doesn't.
- **Troubleshooting → Dump Teams screen** shows a *Capture* button over Teams. Go to the screen in question, tap it, and share the file.
- **Recent steps** lists what the automation did. The same log is in `adb logcat -s TeamsAutomation`.

Captures use the same format as the test fixtures, so a new capture can go straight into `app/src/test/resources/fixtures/teams`. The ids and texts the automation matches live in [`TeamsSelectors.kt`](app/src/main/java/com/teamsassignments/widget/automation/TeamsSelectors.kt). The one exception is the wording of dates ("Due tomorrow at 08:30", month names and so on), which is matched in [`DueDateParser.kt`](app/src/main/java/com/teamsassignments/widget/data/DueDateParser.kt). [`docs/teams-ui-notes.md`](docs/teams-ui-notes.md) describes the Teams screens as captured.

## Development

| | |
|---|---|
| Build | Gradle 9.3.1, AGP 9.0.1 with built-in Kotlin 2.2.10, JDK 17 |
| SDK | `minSdk` 26, `compileSdk`/`targetSdk` 36 (why the library versions are pinned: see `gradle/libs.versions.toml`) |
| UI | Jetpack Glance 1.2 (widget), Jetpack Compose + Material 3 (setup app) |
| CI | GitHub Actions: unit tests, lint, debug APK artifact |

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug
```

Everything that decides what to press or save is plain Kotlin, tested on the JVM against real captures of the Teams screens:

```
app/src/main/java/com/teamsassignments/widget/
  data/        Assignment model, JSON store, due-date parsing, date sections, class colours, sync log
  automation/  TeamsSelectors (every Teams-specific matcher), TeamsScreens (parsers),
               TeamsAutomation + SyncStateMachine + NavigateStateMachine + HandInStateMachine
               (the workflows), TeamsObserver (reading while you use Teams),
               RecentsScreen + LeaveTeams (closing Teams after a sync),
               TeamsAutomationService and the Android glue (node snapshots, taps, overlay,
               portrait and touch locks, dumper)
  notices/     TeamsNotices (which Teams notifications are about assignments) and its listener
  widget/      The Glance widget, its receiver, and redraw scheduling
  ui/          Setup screen, the widget's invisible trampoline activities, and its hand-in confirmation
  provider/    The read-only provider for apps signed with this key, and its contract
app/src/test/  Unit tests, a fake phone that serves the captures, and the captures themselves
scripts/       derive_fixtures.py: builds the edge-case fixtures from the captures
```

[`PLAN.md`](PLAN.md) is the original design. [`docs/teams-ui-notes.md`](docs/teams-ui-notes.md) records what the real Teams UI looks like, and where it differed from the plan.

**Tested on** a Samsung Galaxy S24 (Android 16, One UI). Checked there:
- full and routine syncs, including ↻ from the widget and a row tap opening the right assignment;
- a sync stopped by Cancel, by going Home, and by pulling down the notification shade;
- the service switched off and back on;
- light and dark themes;
- resizing down to the launcher's smallest size, 3×2;
- handing in from the widget, late, on time and again after an undo, and cancelling one;
- reading along while Teams is open: instructions saved on opening an assignment, from the list, from Teams' Activity feed or after a row tap, an assignment handed in within Teams taken off the list, and one whose hand-in was undone there brought back;
- work handed in on another device: taken off once both open lists have been seen close together (and not on one list alone, or on two seen more than 10 minutes apart), taken off by a row tap or a hand-in that finds it on neither, and brought back once the hand-in is undone;
- a sync with seven overdue assignments, which Teams pages: its "load more" placeholder brought into view, then every card read (8 Oct, 0.3.1; see [Paged lists](docs/teams-ui-notes.md#paged-lists-031-on-the-phone-8-oct));
- reading along on 0.5.0: both lists seen in full moving *Updated* on without a sync, every row keeping its instructions, and a class team's own Assignments tab read without touching other classes' work (17 Oct; see [Class teams, filters and empty tabs](docs/teams-ui-notes.md#class-teams-filters-and-empty-tabs-17-oct));
- the provider read by Decrastination, signed with the same key, and refused to `adb shell`; its sync and open calls both starting (8 Oct, 0.3.0);
- 0.6.0 with Decrastination 6.13.0 (22 Nov): notification access given from the setup step, the listener enabled; ↻ as a sync you asked for, rereading the five assignments whose details were over a day old (27 s), and an automatic sync asked for with `"auto"`, keeping every one's (9 s); Decrastination reading the list within a second of each sync's end.
- 0.7.0 (28 Nov), leaving Teams after a sync, each a real automatic sync asked for by Decrastination: from the home screen, Teams' card closed and the home screen back; from Decrastination's own screen, and from this app's *Sync now*, Teams' card closed and that same screen back; with Teams in front, Teams left on Assignments.
- 0.8.0 (4 Dec), the screen held in portrait, each a real automatic sync asked for by Decrastination from this app's screen in landscape: with the phone held sideways, and with auto-rotate off and the rotation set to landscape. Both times the screen turned to portrait before the sync began (the window manager naming the lock as the reason) and stayed so through Teams and Recents, and the lock was gone once the app's screen was back. Not seen: the screen turning back to landscape, as the phone had been turned upright by then, and One UI had made portrait the locked rotation in the other.
- 0.8.0, the touch lock (4 Dec), real automatic syncs from this app's screen: the sync's own taps (the Past due tab, Teams' card on Recents) went through and it finished by itself; with the lock on, taps in Teams and the swipe-up Home gesture did nothing, and Cancel on the pill stopped the sync, Teams closed and the app's screen back. Not tried: TalkBack, or the five-minute limit.

The 1 October run, what it turned up, and the fixes that followed in 0.2.1, are under [Deferred live tests](docs/teams-ui-notes.md#deferred-live-tests). **Not checked:** work opened from a Teams notification, a real Teams notification about an assignment reaching the notice listener (none came that day), and the Hand in pill's icon form (below 250 dp, narrower than this phone's launcher allows). Nor, for 0.7.0, ↻ on the widget itself (it isn't placed; a sync from the home screen takes the same way out), or a sync cancelled or left part-way (unit-tested only, as tapping the pill or leaving Teams mid-sync risks a tap landing in Teams).

## Known limitations

- **Tied to the Teams app's layout and English (en-GB) wording.** An update to Teams can break syncing until `TeamsSelectors.kt` is updated.
- **Takes over the screen while syncing** and while handing in: only the pill's Cancel can be touched. The widget syncs only when you or an app signed with its key asks (Decrastination does so on its own schedule and after Teams' assignment notifications), and doesn't run while the phone is locked; browsing Assignments in Teams updates the list without taking over. The widget still redraws at midnight and as deadlines pass, from saved data, so "Today" and "Overdue" stay right.
- **Closing Teams after a sync depends on One UI's Recents screen** (a card per app, named with its label, with a *Close* action, in English) and flashes it for about a second. Should a One UI update change it, Teams is left on Recents and the phone goes home, as before 0.7.0.
- Assignments you've handed in, and anything older than Teams' *Past due* list, aren't shown.
- **A class team is known by its name.** Teams shows nothing else on its own Assignments tab, so two class teams with the same name are taken for one there: seeing one's tabs in full can take the other's work as handed in. It's back at the next look at the app's own list (without its instructions until a sync). Kept on purpose: such names are rare, and the mistake mends itself.
- **A hand-in undone on another device isn't noticed from a list for 12 hours**, as a list alone can't be told from one Teams hasn't refreshed. Opening the assignment in Teams, or a sync, brings it back. The same goes for work returned for revision within 12 hours of the widget seeing it handed in.
