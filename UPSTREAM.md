# Fork origin and license

This repository is an independently named adaptation of the BSD-2-Clause licensed [Anvil Java plugin](https://github.com/AhmedFathy2001/anvil-plugin), pinned at commit [7e45a7708b8513e90e651ff685ba5329a2896aa5](https://github.com/AhmedFathy2001/anvil-plugin/commit/7e45a7708b8513e90e651ff685ba5329a2896aa5).

The upstream LICENSE is copied **verbatim**, including original copyright and disclaimer. The separately licensed Anvil website is not incorporated.

Initial source changes: Java package com.soulrend, Soulrend class names and Gradle metadata, RuneLite display/internal name, config group soulrendbingo, fixed https://soulrend.events service origin, independent plugin data directory, and original replacement branding icon. The upstream legacyDataDirectory migration is REMOVED so installation does not move existing Anvil proof queues. Anvil routes were not yet implemented in Django; this source import is a development starting point, not a working release.

The functional `tenure.png` glyph sprite atlas is retained unmodified from the upstream BSD-licensed plugin. Root and sidebar branding icons use new Soulrend assets. The retained sprite is required by original glyph rendering and regression tests.

The initial one-shot importer has been retired. Do not rerun it or reimport the upstream application wholesale; review any future narrowly scoped upstream changes individually and retain applicable copyright notices.
