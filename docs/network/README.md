# Mace Roulette Network — Phase 0 Documentation

**Status: PROPOSAL — awaiting review and approval. No implementation has started.**

This directory is the complete Phase 0 output: preservation, research, audit, architecture, roadmap,
test plan and open decisions. It contains **documentation only** — no gameplay code was modified, no
dependencies were changed, and the stable game is untouched and unchanged (verified: headless suite
still 341/0, `git status` clean for all gameplay paths).

## Read in this order

| # | Document | What it answers |
| --- | --- | --- |
| 1 | [RESEARCH.md](RESEARCH.md) | How established networks actually work, what BedWars1058's code shows, what the licensing constraints are. Every claim tagged **[DOC] / [CODE] / [OBS] / [INF]**. |
| 2 | [CODEBASE_AUDIT.md](CODEBASE_AUDIT.md) | What the existing 10,091 LOC actually does, what is reusable, what must be rescoped, and the exact list of cross-match interference points. |
| 3 | [ARCHITECTURE.md](ARCHITECTURE.md) | The recommended design: `MatchInstance`, deterministic allocation, world-per-instance isolation, audience model, 10 lifecycle diagrams. |
| 4 | [IMPLEMENTATION_ROADMAP.md](IMPLEMENTATION_ROADMAP.md) | Nine ordered phases, dependencies, milestones, exit criteria. |
| 5 | [TEST_PLAN.md](TEST_PLAN.md) | Functional, concurrency, failure and performance tests with numeric acceptance criteria. |
| 6 | [OPEN_DECISIONS.md](OPEN_DECISIONS.md) | Seven decisions; six have recommendations, **one genuinely blocks** (§7, branch model). |

## The three things to read if you read nothing else

1. **The stable branch is not `main`.** Stable is `arena/b0bfdf42-minecraft` @ `c3d6c8f`, already
   pushed. `main` contains one file. → OPEN_DECISIONS §7 (blocking).
2. **Multi-match is a rescoping, not a rewrite.** The gameplay engine is sound; the problem is that
   every subsystem is a process-wide singleton, and 9 places broadcast to the entire server. →
   CODEBASE_AUDIT §3, §5.
3. **Worlds are not enough for isolation.** Our clones are raw packets that bypass Bukkit's entity
   tracking, so separating matches into different worlds does **not** stop one match's clones
   appearing for another's players. Only explicit per-match audiences do. → ARCHITECTURE §9.4.

## Preservation snapshot

| Item | Value |
| --- | --- |
| Stable branch | `arena/b0bfdf42-minecraft` |
| Stable commit | `c3d6c8f36b1a7097c01c90baa3d3b8c31c3f3753` |
| Remote | `origin/arena/b0bfdf42-minecraft` — identical, 0 ahead / 0 behind |
| Working tree | clean (this documentation commit aside) |
| `main` | `afeaf4e` — 1 file, **not** the stable branch |
| `feature/mace-roulette-network` | **not created** — outside this session's permitted branches (OPEN_DECISIONS §7) |

## What happens next

Nothing, until the architecture and roadmap are approved. Then Phase P1 begins
(IMPLEMENTATION_ROADMAP), whose first job is to make the refactor safe before any behaviour changes.
