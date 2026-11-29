# Wave 4B: native live updates (first batch)

The existing PushSocket retry/heartbeat lifecycle supports a separate native
scope for the linked Soulrend session and current character. It connects to
the fixed HTTPS origin's WebSocket upgrade path, using the existing device
bearer in an Authorization header. Legacy push routes remain denied.

Native frames are invalidations only. They trigger the existing evidence
sync and a normal sidebar read; neither socket messages nor local estimates
grant credit. The previous 30-second HTTP backstop remains in place.
No additional game data is captured and the four existing sound assets,
volume controls, consent and account-linking paths are unchanged.

Completion deduplication is scoped to the current participation. Corrections
and equal-value updates do not replay a progress sound. Removing or changing
a team clears queued notifications for that event.
