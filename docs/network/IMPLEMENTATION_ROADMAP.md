# Mace Roulette Network — Implementation Roadmap

Phase 0, document 4 of 6.

**Ordering principle:** every phase ends with the plugin in a *working, shippable* state and the
existing test suites green. No phase leaves the game broken, and no phase is a "big bang".

**Effort is expressed in relative size (S/M/L/XL), not hours** — estimating hours for unpublished
work would be a guess presented as a plan.

---

## Phase dependency graph

```
P1 Foundations ─┬─► P2 Instance worlds ──► P3 Multi-instance engine ─┬─► P4 NPC + allocator
                │                                                   │
                └─► P5 Audience isolation ◄─────────────────────────┘
                                              │
                                              ├─► P6 Post-game flows (Play Again / Back to Lobby)
                                              ├─► P7 Multi-match isolation test rig
                                              └─► P8 Packaging, docs, admin tooling
                                                                   │
                                                                    └─► P9 (optional) Velocity topology
```

P3 is the pivot: until the engine is instance-scoped, nothing else can be tested meaningfully.
P5 can be developed in parallel with P3 but must land before P7 is trustworthy.

---

## P1 — Foundations and safety net (size M)

**Goal:** make the refactor safe before changing behaviour.

| Deliverable | Detail |
| --- | --- |
| Baseline green | Full headless (341) + all 17 live suites green on the final 1.2.5 build; record results as the reference. |
| Branch | `feature/mace-roulette-network` (see phase 0A report). |
| `MatchMembership` | `Map<UUID, MatchInstance>` introduced but wired to the single existing match. No behaviour change. |
| `Audience` | Extract "the set of players this match notifies". For now it returns the single match's participants instead of all online — **still identical behaviour**, because there is only one match. |
| Journal file injection | `BlockJournal` takes a `File`; call sites pass the current names. Behaviour identical. |
| Golden tests | Capture the current live suite outputs as the regression baseline. |

**Exit criteria:** every existing test still passes, byte-for-byte identical observable behaviour,
build artefacts unchanged in semantics.

**Risk:** low — pure indirection.

---

## P2 — Instance worlds (size L)

**Goal:** prove we can create, use, and destroy one isolated world per arena, without touching match
logic.

| Deliverable | Detail |
| --- | --- |
| `InstanceWorldProvider` | create a void world, load/unload, name it `mr_match_<id>`, handle failure |
| `ArenaManager` instance-scoped | takes `World` + journal `File`; existing geometry unchanged (centre becomes relative in the instance world) |
| `LobbyManager` instance-scoped | same |
| Per-instance journals | `mr_match_<id>-arena-journal.yml`, `mr_match_<id>-lobby-journal.yml` |
| Crash recovery | on startup, scan for orphan journals and restore them **before** any instance exists |
| Async world creation | world create + spawn chunk load off the main thread, teleport on main thread |
| Test | build → play a round → restore → destroy → create a *second* instance and verify the world is pristine |

**Exit criteria:** two worlds can exist simultaneously, each with its own restored arena; a crashed
run leaves no corrupted world.

**Risk:** medium — this is where Paper's world lifecycle quirks live (RESEARCH §6.2). Mitigated by
doing it in isolation, before any concurrency.

---

## P3 — Multi-instance engine (size XL) — the pivot

**Goal:** `GameManager` becomes per-instance `MatchEngine`; the plugin owns a registry.

| Deliverable | Detail |
| --- | --- |
| `MatchInstance` | owns session, engine, arena, lobby, clones, mace, UI, state machine, task set |
| `MatchRegistry` | ordered `int → MatchInstance`, create/reap, `accepting()` view |
| `MatchEngine` | the existing `GameManager` logic, with `plugin.game()` replaced by the instance's own collaborators |
| `InstanceFactory` | wires a new instance (worlds, journals, collaborators) |
| `MaceRoulettePlugin` | becomes application root; keeps config/messages/items/skins/stats/NPC only |
| Command surface | `/mr join`, `/mr leave`, `/mr info` operate on the player's instance; `/mr admin ...` global |
| Shutdown | loop over instances, restore each |

**Exit criteria:**
* Single-instance behaviour **identical** to 1.2.5 (all live suites from P1 pass unchanged).
* Two instances can be created by hand (`/mrnetwork debug create`) and run rounds **concurrently
  without any visible cross-talk** on a shared world-less basis — this is the first real proof.

**Risk:** **highest in the project.** This is where working code moves. Mitigation: the move is
mechanical (fields from plugin → instance), done behind the unchanged public game behaviour, with
the full suite as the guard. If a suite regresses, the phase is not done.

---

## P4 — NPC entry and deterministic allocator (size M)

**Goal:** requirement A + C, end to end.

| Deliverable | Detail |
| --- | --- |
| Citizens API dependency | compile-time in `libs/`, `softdepend: [Citizens]`, never shaded |
| `NpcBinding` | `network.yml` stores `id` + `uuid` + `game`; `matches(NPC)` compares identity, never name |
| `NPCRightClickEvent` handler | one handler, cancels, delegates to allocator |
| `/mrnetwork npc` | binds the currently *selected* Citizens NPC (`NPCSelectEvent`) |
| `LobbyAllocator` | `min(instanceId)` among accepting; create only when none has room; `max-instances` cap |
| Commands | `/mr join` uses the same allocator (NPC and command converge) |
| Graceful absence | Citizens missing → clear message, no listener registered, plugin otherwise fully functional |

**Exit criteria:** required examples 1 and 2 pass literally; 50 simultaneous bot clicks admit
exactly `maxPlayers`; double-click by one player does not double-queue.

**Risk:** low-medium — well-documented API (RESEARCH §4.4), and the allocator is a pure function.

---

## P5 — Audience isolation (size L) — the correctness heart

**Goal:** requirement E, proven rather than assumed.

| Deliverable | Detail |
| --- | --- |
| `Audience` per instance | the *only* way player-facing output leaves an instance |
| Replace 9 global broadcasts | chat, titles, sounds, boss bar → audience |
| Per-instance boss bar | one `BossBar` + viewer set per instance |
| `PacketCloneRenderer` audience | `sendTo(audience, packet)`; **delete `sendToAll`** |
| Clone id namespacing | ensure two instances cannot collide in a viewer's entity-id space |
| Listener gating | every `MatchListener` handler resolves `membership.get(player)` and no-ops otherwise |

**Exit criteria:** a two-match packet capture shows **zero** packets from match A reaching a player in
match B (clone packets, boss bar, chat, titles). This is the acceptance test for requirement E.

**Risk:** high for the clone path — it is the only place with no Bukkit safety net. Mitigation: the
live harness already decodes clone packets, so this is directly measurable.

---

## P6 — Post-game flows (size M)

**Goal:** requirement F and G.

| Deliverable | Detail |
| --- | --- |
| Post-elimination items | paper (Play Again) + bed (Back to Lobby), tagged in `PersistentDataContainer` |
| Play Again | leaves the instance permanently, re-enters the deterministic pool |
| Back to Lobby | `ReturnService` local `teleport` or remote `Connect` |
| No choice | remains a spectator, auto-returned when the match ends |
| Re-entry guard | three layers (ARCHITECTURE §7.4) |
| `ENDING` phase | results window, winner presentation, then `RESETTING` |
| Teleport/channel failure handling | timeout + fallback + clear player message |

**Exit criteria:** the "eliminated player cannot re-enter the same match" test passes even when that
match is the only one with free space.

**Risk:** medium — `Connect` failures are silent by default (RESEARCH §8.1), so explicit verification
and a fallback are mandatory, not optional.

---

## P7 — Multi-match isolation test rig (size M)

**Goal:** turn requirement E from a claim into a measurement.

| Deliverable | Detail |
| --- | --- |
| `tools/live/network_two_matches.js` | two simultaneous matches, 8 bots, assert complete non-interference |
| `tools/live/network_allocator.js` | required examples + 50-click race + cap |
| `tools/live/network_playagain.js` | Play Again, Back to Lobby, no-choice, re-entry guard |
| `tools/live/network_recovery.js` | kill mid-match, restart, verify restoration |
| Headless additions | allocator purity, state transitions, audience membership |

**Exit criteria:** all new suites green, and each **verified to fail** against a deliberately broken
build (the pattern used successfully for the Phase-3 counter fix — a test that has never failed has
not been shown to test anything).

---

## P8 — Packaging and operations (size M)

**Goal:** requirement H — the server owner can install it.

| Deliverable | Detail |
| --- | --- |
| Dependency validation | on enable, detect Citizens/paper version and log actionable errors |
| Default `network.yml` | sensible defaults, every key documented inline |
| Setup flow | `/mrnetwork setup` guidance, `/mrnetwork npc`, `/mrnetwork status` |
| Diagnostics | per-instance state, player counts, task counts, clone packet error counter |
| Docs | install, configure, administer, troubleshoot |
| Migration | existing single-arena `config.yml` migrated value-by-value, shape-independently |

**Exit criteria:** a fresh server + Citizens + our jar produces a working mace game by following the
documented steps only.

**Risk:** low.

---

## P9 — (Optional, gated) Velocity topology

Only if the user approves it after P8. Swap `ReturnService`'s local implementation for the remote
one, verify `Connect` with a real proxy, add destination-unavailable handling.

**This is not part of the initial approval.** It is listed so the interface exists from P1.

---

## Milestones

| Milestone | Meaning | Phases |
| --- | --- | --- |
| **M1 — Safe baseline** | Refactor scaffolding in, behaviour identical | P1 |
| **M2 — Two arenas** | Two isolated worlds exist and restore correctly | P2 |
| **M3 — Two matches** | Two matches run concurrently, single-instance behaviour unchanged | P3 |
| **M4 — Entry works** | NPC click → deterministic allocation | P4 |
| **M5 — Non-interference proven** | Packet-level proof that matches cannot see each other | P5 + P7 |
| **M6 — Full player journey** | Eliminate → Play Again / Back to Lobby / spectate → return | P6 |
| **M7 — Installable** | A server owner can deploy it | P8 |

---

## Explicit non-goals for this roadmap

* Parties, cross-server stats aggregation, replays, leaderboards UI, multi-backend broker.
* Any change to combat, clone rendering *logic*, mace behaviour, or arena geometry.
* Any change to the minimum-player countdown semantics.

---

## What happens before any of this

**A stop.** Phase 0 produces documentation only. Implementation begins only after the user approves
this architecture and the roadmap. The working 1.2.5 game stays exactly as it is until then.
