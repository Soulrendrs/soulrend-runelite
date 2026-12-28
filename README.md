# Soulrend — RuneLite plugin

![Soulrend official plugin icon](icon.png)

Official RuneLite companion for the [Soulrend Bingo Portal](https://soulrend.events).

> **Status: pre-release.** Account linking and objective tracking are implemented; detector rollout depends on server capabilities. Manual gameplay/privacy validation and official Plugin Hub review are outstanding.

## Soulrend account and RuneScape character

Device approval connects RuneLite to your Soulrend website account. The sidebar shows character-specific bingo boards once you enter the game with an eligible RuneScape character.

## Automatic bingo evidence

Connecting to soulrend.events sends your IP address, installation metadata and linked character/bingo data. In the connection dialog, **Enable** connects with automatic bingo evidence, **Disable screenshots** connects without automatic bingo evidence, and **Cancel** leaves the connection unchanged. Evidence is disabled by default and requires explicit consent for the connected session; existing installations must review screenshot privacy once. Enabled evidence sends screenshots of matching objective activity to soulrend.events for event review. The chatbox stays visible in screenshots, so other players' names and messages, typed text and any private messages shown inside it are sent too. Private messages shown above the chatbox with the game's split private chat setting are taken off the screen for the single frame of the screenshot and then shown again. If the game shows them again before that frame is drawn, they are blacked out locally instead, or no screenshot is taken if the layout is not recognized. Bank PIN interfaces and non-logged-in frames are excluded. The unconfirmed evidence label and icon are drawn in a compact footer outside the redacted gameplay frame so they cannot obscure game notifications or other evidence. Other plugins can render chat in their own overlays outside the native widgets; disable such overlays if needed. Redaction across client layouts and scaling modes still requires live verification. Disabling automatic evidence rotates its local consent authorization, so queued captures from the withdrawn authorization are not retried after re-enabling. The plugin removes matching queued automatic evidence on its worker; a request already sent may finish, and previously submitted website proofs follow the website's retention policy. This does not remove manually uploaded website proofs. Local native queue files expire after seven days when the plugin is running; the queue is bounded to 200 native files and 256 MiB. Deletion is best effort. Soulrend is an external service not controlled or verified by RuneLite developers.

## Bingo completion popups

The separate **Evidence capture popup** setting is off by default and only changes the live notification, not the upload preference. Confirmed objective and team-completion notifications remain independent.

RuneLite shows confirmed completions for your active team boards in the in-game banner. Use **My tile popups** and **Team completion popups** in Soulrend's Bingo settings to control them. The first board read after sign-in establishes a silent baseline. The first-party live connection invalidates the board and triggers an authenticated refresh; polling remains the fallback. Official scoring and moderation remain on the website.

## Architecture

The RuneLite plugin is a client for Soulrend's existing Django API. Event eligibility, board progression, proof approval, and official Wise Old Man XP/KC credit remain server-authoritative.

## Upstream and licensing

This project is being adapted from [AhmedFathy2001/anvil-plugin](https://github.com/AhmedFathy2001/anvil-plugin), pinned initially to commit `7e45a7708b8513e90e651ff685ba5329a2896aa5`. The original Java plugin is BSD-2-Clause licensed; the fork must preserve its original copyright and license. The Anvil website has a different license and is not included.

The Soulrend plugin uses its own plugin identity, configuration namespace (`soulrendbingo`), credential storage and proof queue. Anvil settings must not be imported or modified.

## Supported event experience

The sidebar shows your eligible boards and team progress, including advanced objective requirements. Pin objectives in movable overlays; local session counts and pending proof are not official scores. Team contribution minima and caps are server-confirmed. For capped pooled NPC objectives, per-NPC counts show observations before the team cap, while overall progress shows credited kills. Item, NPC, combat achievement, supported combat and gathering observations are capability-gated. Unverified activity uploads, ambiguous acquisition signals and unsupported combat requirements remain manual website proofs. Four bundled notification sounds work without downloads; the owner confirms redistribution authorization. Event highlights and recaps are scoped by the server. See [compliance preparation](docs/plugin-compliance.md) for limitations and release checks.

Backend integration design: [soulrend-bingos/docs/runelite-plugin-integration.md](https://github.com/Soulrendrs/soulrend-bingos/blob/main/docs/runelite-plugin-integration.md).

The bingo start reminder is a local **Soulrend Events** banner. The plugin does not relay player chat or sync collection logs. Use RuneProfile for collection-log data.

### RuneScape name changes

After WOM processes a rename, the sidebar and evidence poll can request an identity check for the observed logged-in name. Soulrend verifies its existing linked WOM player IDs and resumes the same bingo without device re-pairing. The client never grants access using a historical alias or rewrites queued capture identities. Older queued screenshots remain on disk under their original captured RSN; use the website's proof review path if necessary. The check is throttled and requires the matching server feature.
