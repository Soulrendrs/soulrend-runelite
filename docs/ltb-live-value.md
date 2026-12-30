# Lower the Better GP feedback

- `BudgetPilotController` asks the website which events this character can play (`discover`) and gets each event's prices (`preview`). Neither starts the player's time.
- Near the boss, the overlay (**Show the cost in game**) and the sidebar show what the current setup costs. During an attempt they show the cost so far. Companion reduced motion disables numeric transitions.
- `BudgetValue` follows the website's rules (`lower_the_better/pilot.py`, `valuation.py`, `doses.py`): price, else the parts it is made of, else high alchemy value, else 0; members items are 0 on a free-to-play world. Added items are charged, consumption never subtracts, and movement between containers is neutral. The website decides the score.
- An attempt starts with the player's own first hit and includes five ticks before it, because a projectile leaves earlier than it lands. A fight that began before recording was ready, or goes on after an attempt ended, never starts a new one.
- A container the game never sent is empty, unless the character visibly wears something.
- Every end has a reason (`End`), which goes to the website, the sidebar and RuneLite's log.
- `Listener` tells when an attempt starts, stops or counts and when ten minutes are left, for sounds and popups.
- The best and leader amounts are from just before the attempt. No placement is inferred from a kill that waits for a staff check.
