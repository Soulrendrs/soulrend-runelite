# Session 3 — native visual framework handoff

Baseline: `b9f097ebbb777902f9d2f9f6ff8f74d355586e62`. PR target: `overhaul/integration`. Only coordinator integrates; no runtime wiring or deployment. All new code is in the assigned visual packages. No dependencies or bundled assets added.

## Integration API for Sessions 1, 4, 5, 6, 7

* On EDT, create `VisualTheme.Fonts` from existing `FontManager.getRunescapeFont()`, `getRunescapeSmallFont()`, and `getRunescapeBoldFont()`. Construct `VisualComponents` with selected theme. Use `stack()` inside a vertical `JScrollPane` for viewport-width tracking. Theme changes rebuild owned components on EDT; do not modify global RuneLite look and feel. `status` and control names should be short; `body`, event cards and messages wrap. Controls retain Swing models, keyboard/focus behavior and accessibility. Do not pass server-controlled text to tooltips or action names.
* `VisualComponents`: event cards, headings, statuses, buttons, icon buttons, progress, countdown formatting, messages, expandable/disclosure content, character/achievement cards, sprite/artwork surfaces, and presentation-only leaderboard rows. Supply authorized data and actions. Never infer eligibility or capabilities from presentation. No new ranking authorization; use synthetic data for standings until coordinator approval.
* `VisualMotion`: one finite transition per visible owned surface, EDT only; proposed default BALANCED, with ENHANCED/PERFORMANCE and reduced-motion override. Call `configure` on settings changes; call `close` on renderer disposal and plugin shutdown. `RevealPanel` supports actual component fade, slide, expand/collapse, including `animatedExpandable` via `Disclosure`; close the owned instances. Avoid multiple timers for a single surface and never instantiate inside paint. Profile timings are targets, not benchmarks. Existing overlay animation and sound behavior stays intact.
* Countdown is static formatting; update using existing lifecycle ticker rather than creating another timer.

## Shared changes requested from Session 1

Wire theme/profile/reduced-motion settings, native fonts, authorized image acquisition, identity-scoped cache and renderer disposal only after review. Keep legacy completion cards, banners, sounds, tracker and sidebar intact. Session 6 can use effect primitives; overlay adaptation needs independent review. No edits to existing config, API, main panel or legacy UI helpers. Runtime enablement requires staging origin lock and coordinator review.

## Verification

Offline Java 11 target validation: compile new visual sources plus standalone fixtures with `javac --release 11`, run `VisualFrameworkChecks` headless and `VisualFrameworkNativeChecks` on a native display (Xvfb acceptable). `VisualFrameworkTest` wraps the headless checks in JUnit. `VisualShowcase` is an isolated native Swing window with synthetic fixtures and logical fonts; launch this class directly, not the connected RuneLite client. Full Gradle, actual client visual and gameplay verification, and performance profiling are separate gates.

## Known limitations and compliance

Native look-and-feel, actual RuneLite fonts/sprites, licensed event artwork and existing transport integration remain to be verified in the client. The loading skeleton is static by default; finite shimmer is opt-in. Component fade/slide are visual transitions, not gameplay hooks. No new asset or sound files, no telemetry, no network code, no capture or ranking activation. Official RuneLite Plugin Hub Review, Rejected or Rolled Back Features and Jagex Macro and client features not permitted reviewed; not a compliance approval. No production changes.
