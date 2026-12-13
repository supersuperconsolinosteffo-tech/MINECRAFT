# Mace Roulette network redesign work

This directory contains both the earlier planning material and the current source-level review. The old Phase-0 documents remain available as historical planning artifacts; they are not proof that the proposed multi-instance architecture was implemented.

## Current branch status

The checked-in game is still the 1.2.5-era single-match Paper implementation. This branch has added a narrow, outbound-only standard proxy `Connect` adapter and its configuration/tests. It has **not** delivered multi-match support, a lobby add-on, Play Again, or a ready-to-install network package. See [ARCHITECTURE_REDESIGN.md](ARCHITECTURE_REDESIGN.md) for exact scope and acceptance gaps.

The user's premise about a custom Velocity module, TCP control listener, shared network secret, and private Docker DNS does not match the current tracked repository: no such implementation is present here. The separate repo `MULTI-ARENA` is not part of this checkout and was not modified.

## Reading order

1. [BEDWARS1058_COMPARISON.md](BEDWARS1058_COMPARISON.md) — actual BedWars1058 source paths, lifecycle, BUNGEE mode, `BedWarsProxy` boundary, sockets, lobby integration, licensing.
2. [ARCHITECTURE_REDESIGN.md](ARCHITECTURE_REDESIGN.md) — selected communication shape, security boundaries, implemented changes and outstanding work.
3. [IMPLEMENTATION_ROADMAP.md](IMPLEMENTATION_ROADMAP.md) — previous proposed engineering sequence (planning document only).
4. [ARCHITECTURE.md](ARCHITECTURE.md), [CODEBASE_AUDIT.md](CODEBASE_AUDIT.md), [TEST_PLAN.md](TEST_PLAN.md), [OPEN_DECISIONS.md](OPEN_DECISIONS.md) — earlier detailed proposal/audit. Treat branch names, repository-state snapshots, and claimed test counts in these as historical context, not facts about this active branch. Current checkout truth is `git status`, source, and `dist/MaceRoulette-1.2.5.jar`.

## Existing release artifact

The last checked-in jar is `dist/MaceRoulette-1.2.5.jar`, 61 class files, SHA-256 `da5b1f960baa964a248ebd71de632b575697bf9efc14aae891dbbb85ac5dc556`. It predates the source changes in this branch. This environment currently has no Java executable, so the changed code has not yet been compiled or packaged into a replacement jar here. Do not install the old jar expecting `/mr lobby` changes.
