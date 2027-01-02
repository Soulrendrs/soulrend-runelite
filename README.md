# Soulrend — RuneLite plugin

![Soulrend official plugin icon](icon.png)

Official RuneLite companion for clan events on [soulrend.events](https://soulrend.events): bingo, Lower the Better, Hide & Seek and Prop Hunt.

## Soulrend account and RuneScape character

Device approval connects RuneLite to your Soulrend website account. The sidebar shows only the events your character is signed up for, once you enter the game. Sign up for events on the website; the plugin has no sign-up.

## Bingo screenshots

Connecting to soulrend.events sends your IP address, installation metadata and linked character/bingo data. The Plugin Hub shows this as a warning before the plugin is installed. Connecting asks nothing else. **Send bingo screenshots** is on by default: a drop or kill that counts for your bingo is sent to soulrend.events with a screenshot, for event review. Turn it off in the plugin settings to upload your proofs on the website yourself. Whoever chose **Disable screenshots** in an earlier version stays off. The chatbox stays visible in screenshots, so other players' names and messages, typed text and any private messages shown inside it are sent too. Private messages shown above the chatbox with the game's split private chat setting are taken off the screen for the single frame of the screenshot and then shown again. If the game shows them again before that frame is drawn, they are blacked out locally instead, or no screenshot is taken if the layout is not recognized. Bank PIN interfaces and non-logged-in frames are excluded. The unconfirmed evidence label and icon are drawn in a compact footer outside the redacted gameplay frame so they cannot obscure game notifications or other evidence. Other plugins can render chat in their own overlays outside the native widgets; disable such overlays if needed. Screenshots still waiting when you turn it off are not sent after you turn it on again. The plugin removes matching queued automatic evidence on its worker; a request already sent may finish, and what happens to screenshots already sent is described on the [Soulrend privacy page](https://soulrend.events/privacy/). This does not remove manually uploaded website proofs. Local native queue files expire after seven days when the plugin is running; the queue is bounded to 200 native files and 256 MiB. Deletion is best effort. Soulrend is an external service not controlled or verified by RuneLite developers.

## Lower the Better

Kill the chosen boss with the cheapest setup. Just fight it: during an event you joined, an attempt records itself from your first hit on the boss until it dies. From then on your time counts down while you are logged in to the game, and pauses when you log out. Banking, death, teleporting, hopping, logging out or a minute away from the boss ends the attempt.

A boss with several phases or two bosses at once is done when the game shows your new kill count. In a raid, a wave cave, Barrows or Moons of Peril one attempt is the whole run: it starts with your first hit after you came in and ends with the completion count, and leaving early ends it without a kill. Barrows and Moons of Peril count when you beat every brother or moon first.

While an attempt runs, the plugin sends your inventory and worn items (item IDs and quantities) per game tick in batches of ten, starting with the last few ticks before your first hit, then the boss kill and your kill count. It also sends what you ate or drank in the 20 minutes before the fight, as far as it still matters, whether your stats were raised by something the plugin didn't see, and how much damage other players did to the boss, never who they are. No screenshots are sent. Turn it off with **Record Lower the Better** in the plugin settings: you then don't take part and nothing is sent.

Each item costs its average Grand Exchange price over the day before the event started. Runes in a rune pouch and ammo in Dizana's quiver count too. An item with an ornament kit, charges or another upgrade costs its parts together. Other untradeable items cost their high alchemy value, or end the attempt right away in an event that doesn't allow them; the plugin then tells you which item it was. Members items cost nothing on a free-to-play world. Picking up your own dropped items, fired arrows or cannon is free, so is taking your own things back out of a raid's storage, and so is what is left of something you used: an empty jug, the other half of a pizza, a weapon with one charge less.

**Prepot**: what you eat or drink before the fight counts too. A potion costs the dose you drank, also one that raises no stat, such as a stamina or antifire potion. Food only costs something when it raised a stat, gave run energy or put you above full Hitpoints, like an anglerfish. The plugin only sees this while it runs, so a fight you start with raised stats it can't explain waits for a staff check, just like a kill that others helped with.

**Killcams** (on by default) also film the fight, from the first attack until the boss is gone, so it can be watched as a 3D replay on the website. It holds your own character, the boss and monsters fighting you, your thrall, their hits and projectiles, effects on the ground, the surroundings (with the textures of the game), and your health, prayers, gear and inventory over time. It also holds what you saw and did: your camera, the open tab of the side panel and, unless you turn off **Mouse in killcams**, where your mouse was and clicked over the fight and that panel. It is sent only after the kill, and only when it is your cheapest one; the website keeps no other. It never holds other players, chat, your keyboard, your name or map coordinates. You can watch your own right away, and everyone can once the event has ended.

## Hide & Seek and Prop Hunt

These run in rounds that staff start, for players who signed up on the website. A popup tells you your role, new hints, who was found and what the round was worth, and a small card shows the clock.

- **Hide & Seek:** a seeker within two tiles of a hider gets a **Found** option on that player's menu. The option only exists in RuneLite and does nothing in the game.
- **Prop Hunt:** hiders are drawn as an object from a fixed list, only for the players in that round. A seeker's right-click on the world counts as a guess. The plugin only reads the menu. It never adds, moves or removes an option there. Disguises switch off in the Wilderness and on PvP worlds, and end with the round. Names and tile marks that other plugins draw on players stay visible, because a plugin may not change those. Seekers with RuneLite's Player Indicators on are asked to turn it off for the round.

- **Picture of your spot** (Hide & Seek only, optional): a hider can press **Take a picture** in the side panel. It shows the place where you stand, without any player (also not you), chat, minimap or side panel. You see it first, and seekers only get it after you press **Show it to the seekers**. They start with a tiny part that slowly zooms out.

The plugin sends who you found, how many wrong guesses you made, the disguise you chose, the picture you agreed to, and while a round is on whether you are in its world and area: yes or no. So seekers don't look for someone who is logged out. It never sends your position or anyone else's.

## On your screen

- **Board on screen** (off by default): your team's board, small. Hold Alt to move it or change its size, point at a tile to read it. A finished tile lights up and a finished line flashes. When the whole board is finished, the secret tiles take its place, and then the final tile. It goes away once your team has finished everything.
- **Glow on needed items**: items an open tile still needs glow in your inventory, and on the ground while **Send bingo screenshots** is off. When your own kill drops one, a chat line says so. Never in the Wilderness or on PvP worlds.
- **Popups** come right away, also in a fight, so you know at once when a teammate finished what you're hunting. They show the item, who finished it and what your team found.
- **Welcome back and gz**: what teammates finished and which missions started since you last logged in, and "gz" above your character when a teammate congratulates you.
- **Lower the Better kill cost**: what your setup costs near a Lower the Better boss and during an attempt. After your first kill and each cheaper one, a receipt shows the boss, what it cost and how much cheaper it was than your best.
- **Fireworks** around your own character, for you only.
- **Say gz** next to a teammate's finished tile in the sidebar shows "gz" above their character. It is sent only when you click.
- **Popup style**: Calm, Normal or Party for all popups at once.
- **Play sounds**: everything, only the big moments, or off.

The settings are grouped by what they do: screenshots and recording, popups, sounds, your screen and the side panel. Settings from an earlier version that became one keep your choice where the new one allows it.

## Bingo completion popups

**Killcams** also cover bingo. This needs **Send bingo screenshots**. With it, a kill or drop that counts also gets a 3D film of your own fight, sent after the screenshot. The screenshot is always sent and stays the proof. The film holds the same things as the Lower the Better killcam above, and whoever may open the screenshot can watch it.

RuneLite shows confirmed completions for your active team boards in the in-game banner. Use **Tile popups** in Soulrend's settings to choose whose tiles you see. The first board read after sign-in establishes a silent baseline. The first-party live connection invalidates the board and triggers an authenticated refresh; polling remains the fallback. Official scoring and moderation remain on the website.

## Architecture

The RuneLite plugin is a client for Soulrend's existing Django API. Event eligibility, board progression, proof approval, and official Wise Old Man XP/KC credit remain server-authoritative.

## Upstream and licensing

This project is being adapted from [AhmedFathy2001/anvil-plugin](https://github.com/AhmedFathy2001/anvil-plugin), pinned initially to commit `7e45a7708b8513e90e651ff685ba5329a2896aa5`. The original Java plugin is BSD-2-Clause licensed; the fork must preserve its original copyright and license. The Anvil website has a different license and is not included.

The Soulrend plugin uses its own plugin identity, configuration namespace (`soulrendbingo`), credential storage and proof queue. Anvil settings must not be imported or modified.

## Supported event experience

The sidebar shows your eligible boards and team progress, including advanced objective requirements. Pin objectives in movable overlays; local session counts and pending proof are not official scores. Team contribution minima and caps are server-confirmed. For capped pooled NPC objectives, per-NPC counts show observations before the team cap, while overall progress shows credited kills. Item, NPC, combat achievement, supported combat and gathering observations are capability-gated. Unverified activity uploads, ambiguous acquisition signals and unsupported combat requirements remain manual website proofs. Twenty-six bundled notification sounds, composed for this plugin by `scripts/make_bingo_sounds.py`, work without downloads. Event highlights and recaps are scoped by the server. See [compliance preparation](docs/plugin-compliance.md) for limitations and release checks.

The bingo start reminder is a local **Soulrend Events** banner. The plugin does not relay player chat or sync collection logs. Use RuneProfile for collection-log data.

### RuneScape name changes

After WOM processes a rename, the sidebar and evidence poll can request an identity check for the observed logged-in name. Soulrend verifies its existing linked WOM player IDs and resumes the same bingo without device re-pairing. The client never grants access using a historical alias or rewrites queued capture identities. Older queued screenshots remain on disk under their original captured RSN; use the website's proof review path if necessary. The check is throttled and requires the matching server feature.
