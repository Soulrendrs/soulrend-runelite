# Lower the Better GP feedback

- `BudgetPilotController` asks the website which events this character can play (`discover`) and gets each event's prices (`preview`). Neither starts the player's time.
- Near the boss, the overlay (**Lower the Better kill cost**) and the sidebar show what the current setup costs. During an attempt they show the cost so far. The overlay (`AttemptCard`) has two amounts, this setup or kill and 1st place: green while cheaper than 1st place, red when not. Side panel **Panel animations** on Off disables numeric transitions.
- `BudgetValue` follows the website's rules (`lower_the_better/pilot.py`, `valuation.py`, `doses.py`): price, else the parts it is made of, else high alchemy value, else 0; members items are 0 on a free-to-play world. Added items are charged, consumption never subtracts, and movement between containers is neutral. What is left of a used item (`leftovers` and `empties` in the preview) is free, and a cannon that comes back is reported as the player's own. The website decides the score.
- An attempt starts with the player's own first hit and includes five ticks before it, because a projectile leaves earlier than it lands. A fight that began before recording was ready, or goes on after an attempt ended, never starts a new one.
- `BudgetItemContainers` also reads the rune pouch and Dizana's quiver, only while the player holds one, and only for a website that says `evidence: 3`. One that is picked up again brings back its contents as the player's own.
- A container the game never sent is empty, unless the character visibly wears something.
- Every end has a reason (`End`), which goes to the website, the sidebar and RuneLite's log.
- When the preview has `untradeables`, the event doesn't allow them: an attempt with one worn, carried or used before the fight ends at once with `End.UNTRADEABLE`, and `abort` names the item. It does use up an attempt. Items in a staff list (`allowlist`) still stop the attempt from starting.
- `Listener` tells when an attempt starts, stops or counts and when ten minutes are left, for sounds and popups.
- The best and leader amounts are from just before the attempt. The best includes kills that wait for a staff check and is lowered as soon as a kill is accepted.
- The player's time runs only in the game, and the website keeps count (`lower_the_better/clock.py`): each call from the plugin counts the time since the last one. Logging out sends `pause`; a crash is noticed by the silence.
- Only a first or cheaper kill gives a popup and a sound. Any other kill is just in the sidebar.
