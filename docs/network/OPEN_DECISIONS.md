# Mace Roulette Network — Open Decisions

Phase 0, document 6 of 6.

Each item states the question, the options, the evidence, a **recommendation**, and whether it
**blocks the next phase**. Per the task rules, only genuinely blocking decisions are escalated.

---

## Summary

| # | Decision | Blocks? | Recommendation |
| --- | --- | --- | --- |
| 1 | Velocity topology for Phase 1 | **No** | Design both, ship Option 1, keep Option 2 a config switch |
| 2 | One plugin vs several | **No** | One plugin |
| 3 | World per instance vs shared world | **No** (recommended option chosen; needs measurement) | World per instance, void worlds |
| 4 | Post-game when the pool is capped | **No** | Message + remain spectator |
| 5 | Compile-time API version 1.21.4 vs runtime 1.21.1 | **No** | Pin to what we run on |
| 6 | Where stats are stored | **No** | Defer to P6/P8 |
| 7 | Branch/stability model for the refactor | **YES** | See §7 — requires user action |

---

## 1. Cross-backend topology (Phase 0E)

**Question.** Do the NPC and the match instances live on the same Paper server, or on separate
backends behind Velocity?

**Options**

* **A — Same server.** NPC + matches + hub in one JVM. Transfers are teleports. No proxy.
* **B — Hub/Minigames + dedicated match backend.** Faster isolation of load; requires Velocity
  `Connect` transfers and a configurable return destination.
* **C — One server per match.** Rejected: explicitly excluded by requirement B.

**Evidence.** Hypixel uses one process per match and 20 processes per machine (RESEARCH §2.1), which
is far beyond our scale and explicitly not what we are building. Velocity's BungeeCord
`Connect` subchannel exists and needs no proxy plugin (RESEARCH §8.1), so Option B carries no new
*dependency* — only a deployment concern.

**Recommendation.** **Option A for Phase 1; Option B supported by the same build.** The deciding
factor is that the *abstraction* is required either way: the plugin must send a player "back to the
configured main lobby", which is a teleport locally and a `Connect` remotely. `ReturnService` with two
implementations costs one interface. Retrofitting it later would touch every return path.

**Why it does not block.** Both are served by the same interface. Nothing in P1–P8 changes based on
the answer.

---

## 2. One plugin or several (requirement H)

**Question.** Should the Network be one plugin, an extension of the existing one, or a set of
cooperating plugins?

**Options**

* **A — Extend the existing plugin** (same jar, versioned 2.0).
* **B — Split: `MaceRouletteCore` (game) + `MaceRouletteNetwork` (instances/allocator/NPC).**
* **C — Separate hub plugin + match plugin.**

**Evidence.** BedWars1058 is a multi-module Gradle project but ships as **one** plugin with an API
module (`bedwars-api`, `bedwars-plugin`) and *optional* adapters (`resetadapter_*`) as separate
artifacts (RESEARCH §4.3). They split only where genuinely optional.

**Recommendation.** **A — one jar.** Reasons: (1) the game engine and the instance model are not
independently useful; (2) splitting forces a public API surface that we would have to keep stable
before we know its shape; (3) the build is a custom offline ECJ script — multi-artifact builds add
real friction for no current benefit; (4) requirement H asks for an installable *JAR*, singular.

**Revisit if** a second minigame is ever added and needs the same instance/allocator machinery. At
that point the extraction is mechanical because the boundaries are already drawn in ARCHITECTURE §12.

**Why it does not block.** It is a packaging choice; the component boundaries are identical either way.

---

## 3. Arena isolation model

**Question.** World per instance, or spatially separated copies in one world?

**Recommendation.** **World per instance** (ARCHITECTURE §9.1). Strongest isolation available in one
JVM; keeps existing absolute-coordinate geometry correct because the centre becomes relative; matches
the reference implementation's model.

**The genuinely open part** is not *which* model — it is **whether the world lifecycle cost is
acceptable at our scale**, which cannot be known without measurement:

* world creation + spawn chunk load time,
* heap per loaded instance world,
* unload behaviour under `setAutoSave(false)` (which is **not** a rollback mechanism — RESEARCH §6.2).

**This must be measured in P2 before committing to `max-instances` defaults.** If world creation is
too slow, the mitigation is pre-warmed pools (`keep-warm-instances > 0`), not a different isolation
model.

**Why it does not block.** P2 is the measurement; the architecture supports both `keep-warm` values.

---

## 4. Post-elimination Play Again when the instance cap is reached

**Question.** Requirement F says "if no lobby is available, a new one is created subject to the
capacity policy." When the cap is hit, that is impossible. What then?

**Options**

* **A — Message and remain a spectator** of the current match until it ends, then return to lobby.
* **B — Message and return to the lobby immediately.**
* **C — Queue the player** and place them when a slot frees.

**Evidence.** Hypixel's auto-queue sends the player to the lobby if no slot is found
(RESEARCH §2.3) — i.e. their fallback is B. Requirement F's "no choice" rule already says a
non-choosing player remains a spectator until the match ends, so A is consistent with behaviour we
have already specified.

**Recommendation.** **A**, with a clear message ("all matches are full, you'll return to the lobby
when this match ends"). It is the least surprising (the player stays watching the game they were in),
consistent with the specified no-choice flow, and avoids dumping a player into a hub they did not ask
for. Configurable if the user prefers B.

**Why it does not block.** A one-line policy, configurable.

---

## 5. Compile-time vs runtime Minecraft version

**Finding.** The build compiles against **Paper API 1.21.4** (`pom.xml`, `libs/paper-api.jar`) but
the verified runtime is **Paper 1.21.1** (the live rig), with `api-version: '1.21'`.

**Risk.** Compiling against a newer API than you run on can produce `NoSuchMethodError` /
`NoClassDefFoundError` at runtime for any newly used API. The existing clone code sidesteps this with
reflection (`Reflect`), but new world/instance code would not automatically be safe.

**Recommendation.** For the Network work, either (a) obtain a **1.21.1** API jar for compilation, or
(b) keep using only API that exists in 1.21.1 and enforce that in review. Option (a) is cleaner and is
a small, mechanical build change — but it touches `libs/` and `pom.xml`, which the Phase 0 rules forbid
changing. **Therefore: recommended for P1, not done now.**

**Why it does not block.** It is a build-configuration task at the start of P1.

---

## 6. Statistics persistence

**Question.** What schema, what storage?

**Recommendation.** Defer entirely to the phase that implements it (roadmap Phase 6). Designing a
schema now, before any of the instance model exists, would be speculative — and the task rules
explicitly forbid speculative future features. What is fixed now is only the *constraint*: persistence
must be asynchronous and must never block the main thread.

**Why it does not block.** Not on the critical path.

---

## 7. BLOCKING — repository branch and preservation model

**This is the one item that needs the user, and it prevents Phase 0A from being completed as specified.**

### What the task asked for

Create `feature/mace-roulette-network` from the stable commit, push it with upstream, and do all
further work there.

### What the repository actually allows

The stable work is on `arena/b0bfdf42-minecraft` at `c3d6c8f`, **not** on `main` (which holds a single
`README.md`). That much matches exactly the warning in the task. Then:

* This session is **bound to the branch `arena/b0bfdf42-minecraft`**. It is the only branch this
  session can commit to and push to — creating or pushing any other branch is explicitly outside the
  session's permitted operations, and work on it would not be associated with this session.
* Consequently I **cannot** create `feature/mace-roulette-network`, and I cannot switch to it.

### Options

* **A — (Recommended) Do not create a Git branch. Use a preservation tag + this session's branch.**
  Tag the stable commit (e.g. `stable-1.2.5`), which is an immutable, permanent pointer and is a
  *stronger* preservation guarantee than a branch. Do the Phase 1+ work on
  `arena/b0bfdf42-minecraft` (the session branch) and open a PR at the end.
  **Requires user confirmation**, because tagging is a repository write.
* **B — User creates `feature/mace-roulette-network` manually** (on GitHub, from `c3d6c8f`) and
  starts a new Arena session on that branch. Cleanest match to the original instruction; needs the
  user to act outside this session.
* **C — Proceed on the current branch with no tag.** Simplest; relies on `c3d6c8f` already being
  pushed as the preservation point (it is).

### Preservation status (verified, needs no action)

| Item | Value |
| --- | --- |
| Stable branch | `arena/b0bfdf42-minecraft` |
| Stable commit | `c3d6c8f36b1a7097c01c90baa3d3b8c31c3f3753` |
| Pushed to remote | **Yes** — `origin/arena/b0bfdf42-minecraft` == `c3d6c8f` (0 ahead / 0 behind) |
| Working tree | **Clean** — no uncommitted or untracked changes |
| Stashes | None |
| `main` | `afeaf4e` — 1 file (`README.md`); **not** the stable branch |
| Force-push needed | **Never** |

**The stable code is already safely preserved on the remote.** No destructive operation is required
or recommended. The only open question is which branch the *future* work happens on.

**Why it blocks:** it changes where every subsequent commit goes. Doing it wrong would either
duplicate work onto a second branch or imply a migration the user did not approve.
