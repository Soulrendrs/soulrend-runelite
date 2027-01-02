# Event types in the plugin: one system

Every event type uses the same parts. Before you build something for a type, look here first. The
website has the matching guide: `docs/EVENT_TYPES.md` in soulrend-bingos.

## What every type shares

| Part | Where |
| --- | --- |
| Known types: wire name, label, website path | `overhaul/EventType.java` |
| Event identity (`hide_seek:4`) | `overhaul/EventKey.java` |
| Event list (only events the character is signed up for; sign-up is on the website only), event page, notifications | the companion sidebar: `CompanionSidebarSession`, `overhaul/navigation`, `overhaul/notifications` |
| "Event has started" popup, chat line and sound | `EventStartAnnouncer`, for every row in the website's `starts` list, once per character and start. The sound is `BannerSoundService.BingoCue.EVENT_START`: change that one line to use another file |
| Sounds of every event type | `BannerSoundService.BingoCue`, composed by `scripts/make_bingo_sounds.py`. Call `playBingoCue(...)`; it checks the player's switches and volume and plays sounds one after another. Only the round countdown never waits. Every sound comes with a chat line that says what happened: use `SoulrendPlugin.announce(...)`, or `Card.chat` for a popup. One choice for every type (`SoundLevel`): everything, big moments or off. A new cue is a big moment unless `BingoCue.small()` lists it |
| How fast things update | The live connection (`PushSocket`) tells the plugin within a second or two that something changed. Without it the open sidebar reads the event list every 10 seconds and a board every 15 (`SoulrendSidebarPanel`), and `EventStartAnnouncer` looks again at the exact second an event starts |
| Popup cards | `BingoBannerQueue` and `BingoCompletionCard`; set `about` (the event type, which gives the top line and a picture), `heading` and `badges` on a card (`KillReceipt` is an example). Cards never wait for a fight to end, and there is none for a finished row or column (owner, 2026-12-31). `names` and `pictures` add several items or tiles: one row of six pictures at most, the last box is "+N" when there are more, and then no names. Tiles unlocked together and the welcome back card never list names. A card without a picture shows the one of its event type (files in `resources/com/soulrend/events/`). `badges` are short facts with a little picture (points, first team, time left, new missions on the welcome back card). A finished board lists no tiles (owner, 2026-12-31) |
| The small card that stays on screen while playing | `ScreenCard`: a picture, a title, a line and a few rows with a number. `AttemptCard` fills it for Lower the Better and `HuntOverlay` for rounds. The owner wants it short (2026-12-31): one number to look at, no bars or badges |
| Fireworks and words above the player's own character | `CelebrationOverlay`. It never starts in a fight |
| Settings | `SoulrendConfig`, grouped by what a setting does (recording, popups, sounds, screen, side panel), never by event type. Let a new type use the settings that are there. When settings become one, `SoulrendPlugin.mergeSettings()` carries over what players chose |
| Calm, Normal or Party | `PopupMood`: ask it before anything moves or shows small news |
| Screens before there is an event list (not connected, not in the game, website not answering, paused) | `LobbyView` |
| Who is signed in | `SignedInIdentity` |
| Allowed website routes | `BingoApiClient.productionRequestAllowed` |
| Waiting after a failed request | `SyncBackoff` |
| Comparing character names | `Rsn` |

## Round-based types (Hide & Seek, Prop Hunt)

`HuntClient` reads the round, sends finds, wrong guesses and state, retries, and picks the game by
event type. `HuntPanel` (sidebar) and `HuntOverlay` (in game) show the round. None of them knows a game.
`HuntNews` tells a player's role once per round and compares two reads of a round (found, new hint, a find
that staff check, round over). Each piece of news gives its chat line and its popup card. `HuntMomentOverlay` shows only
the clock large: 3-2-1, then "Go!" for seekers and "Stay put!" for hiders, who may not move. The role is told when
the hiding starts, not while staff prepare a round, and takes the place of the "event has started" popup.
The words for the clock depend on the role (`HuntPanel.phase`), and a seeker is told to wait in their house
while the others hide. "I'm ready" in the side panel (`HuntClient.pressReady`) starts the seeking early, after a
ten-second countdown the website sets once every hider is ready; between
automatic rounds the box counts down to the next one. When the results are out (`event_over`), a popup
says how the player finished. All of it works for every game.
`HuntAreaOverlay` draws the border of the round's area in the world and on the minimap: gold, and red from three tiles before the edge. During
the break it shows the area of the next round. The website sends the corners (its `hunts/areas.py`); without corners nothing is drawn. A region that is no rectangle has `parts`, boxes that overlap; the border runs around all of them.
The round is read every 5 seconds while playing, every 10 in the quarter of an hour after a round, else every 30.
A game implements `HuntGame` and holds only what is special about it:

While a round is shown, each read says `here=1` or `here=0`: whether the player is in its world and area. Nothing more precise
is sent. The website answers per hider "online", "logged out" or "not in the right place".
A new request needs its route in `BingoApiClient.productionRequestAllowed`, or the plugin refuses to send it, and a line in `BudgetPilotRouteTest`.
`HuntSpot` and `HuntSpotCamera` make the picture of a hiding spot for games whose website class has `spot_screenshots`
(Hide & Seek; not Prop Hunt, where it would show the prop). It is taken only on a button press, leaves out the interface, the
border and every player (the seekers' first view is the very middle, and that should be the place, not a cape), and is sent only after the hider saw it and agreed. The website cuts out the part that seekers may see.
Extra guesses for a find (`find_bonus_guesses`) are counted by the website; the plugin only tells the seeker.

- `HideSeekGame`: a "Found" option on a hider you stand next to.
- `PropHuntGame`: draws hiders as objects (`PropDisguises`, `PropCatalog`), turns right-clicks into guesses and shows the prop picker
  (its pictures in `resources/com/soulrend/props/` are the website's `static/art/props/`).

`tip()` is the one sentence a player gets on how to play their role.
`warning()` is for something on the player's own computer that spoils the round, such as another plugin that
names hiders. We may only read another plugin's settings and ask the player: RuneLite's rules don't allow
changing them, or changing what other plugins draw.

## Add a type

1. Add it on the website first (see the guide there).
2. Add one line to `EventType`. The list, event page and website links then work.
3. Round-based: write one `HuntGame` class and add it to the list in `SoulrendPlugin.startHunts()`.
   Do not write a new request class, timer, panel or overlay.
4. Another kind of play: put it on the event page in `CompanionSidebarSession.factory`, and use
   `SignedInIdentity`, `BingoApiClient.execute` and `SyncBackoff` for requests.
5. Add its routes to `BingoApiClient`. The website decides per site which types are open; the plugin has
   no switch of its own and shows only what the website lists.
6. Fights worth watching: `KillcamRecorder` films one for any type. Give it the boss's NPC IDs, pass on
   the client ticks, hits and deaths, and send what `take()` returns. The clip runs from the first attack until the
   monster is gone. The setting **Killcams** covers every type; bingo proofs use `ProofKillcams` (which finds the fight behind a proof). `KillcamClip` keeps room for the
   death at the end of a long fight, and cuts the start off a film that would be too big to send.
7. Test it with `./gradlew test` and `./gradlew -PstagingBuild test`.

## Rules for every type

- Never send a position, another player's gear or who is nearby. (A killcam holds the player's own steps,
  counted from the boss, and only with the killcam setting on.) `HuntRound.placeWarning` checks world
  and area on the player's own computer.
- The website decides rounds, points and permissions. The plugin only reports.
- Menu options we add are local (`MenuAction.RUNELITE`) and never do anything in the game. Never move or
  remove an option on a player: Jagex does not allow it.
- A repeated request must not count twice.

## What stays separate, and why

- **Bingo evidence** (`AutomaticEvidence`, `PendingSubmissionStore`): sends screenshots and keeps them on
  disk until the website has them. Rounds last minutes, so an old report has no use after a restart.
- **Lower the Better attempts** (`BudgetPilotController`, `BudgetPilotTransport`): an ordered recording of
  every item change. It starts itself with the player's first hit on the boss. How each boss is fought comes from the website (`BossFight`), never from a list here. The same batch may be sent
  again while the website does not answer, a changed one must stop the attempt, so it
  cannot use the "send again later" queue of `HuntClient`. It shares the sign-in check.
