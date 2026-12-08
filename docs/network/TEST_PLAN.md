# Mace Roulette Network — Test Plan

Phase 0, document 5 of 6.

**Principle:** a test that has never failed has not been shown to test anything. Every new suite here
must be demonstrated to **fail against a deliberately broken build** before it is accepted. This
pattern already proved its value in this project: the Phase-3 counter suite reproduced the exact
reported bug (`chat=1/8 bar=1/4 boss=1/4`, 5/9 failing) against the pre-fix build.

**Acceptance criteria are numeric.** "Looks good" is not a criterion.

---

## 1. Existing safety net (baseline that must never regress)

| Suite | Kind | Baseline |
| --- | --- | --- |
| `tools/run-tests.sh` (headless) | 341 checks | 341 / 0 |
| `fix_queue_counts.js` | live, packet-level, chat + action bar + boss bar | 9 / 9 |
| `fix_skin_layers.js` | live, metadata accessor 17 | 14 / 14 |
| `fix_head_swing.js` | live | 26 / 0 (known flake; passes on rerun) |
| `fix_counts` / `fix_swap_lifecycle` / `fix_match` / `fix_polish` / `preserve` | live | 20/0, 9/0, 13/0, 27/0, 21/0 |
| `fix_combat` / `fix_blast` / `fix_freeze` / `fix_wind` / `fix_rootcause` / `vanilla` | live | 14/0, 7/0, 24/0, 13/0, 35/0, pass |
| `fix_skin` / `fix_skin_fallback` / `fix_spawn_ring` | live | 12/0, 13/0, 23/0 |
| `fix_death.js` | live | 7 / 0 (known flake, `y=null` sampling) |

**Rule: every one of these must pass *unchanged* after each network phase.** If a phase requires
changing an existing test's expectation, that is a behaviour change and needs explicit justification
in the phase report.

---

## 2. Functional tests

Each row states the setup, the action, and the **measurable** pass criterion.

| # | Test | Pass criterion |
| --- | --- | --- |
| 2.1 | Single player enters lobby | exactly 1 instance exists; state `WAITING`; action bar, boss bar and chat all read `1/8` |
| 2.2 | 4-player countdown | state becomes `COUNTDOWN` **only** when the 4th joins; timer = configured seconds; no transition at 3 |
| 2.3 | 8-player capacity | 8th admitted; state still joinable at 7, not at 8 |
| 2.4 | 9th player rejection | 9th player is **not** added to that instance; `size == 8` before and after; they are assigned elsewhere or refused with a message |
| 2.5 | Late join during countdown | player admitted; **countdown timer unchanged** (same remaining seconds ±1 tick); all displays read `n/8` |
| 2.6 | Leave during countdown below min | countdown cancelled within 1 tick; state = `WAITING`; boss bar title no longer shows a countdown |
| 2.7 | Countdown restart | after 2.6, a new join reaching 4 restarts `COUNTDOWN` with a full timer |
| 2.8 | Match startup | at timer 0, all 4 teleported to arena; `RUNNING`; round 1 begins; movement frozen during transition |
| 2.9 | Elimination → Play Again cannot rejoin same match | with **only one** instance alive and free space in it, an eliminated player clicking Play Again is **never** placed back into that instance (assert instance id differs, or refusal) |
| 2.10 | Elimination → Play Again to lowest eligible | with instances 1 (running) and 2 (waiting), Play Again lands in **2** |
| 2.11 | Elimination → Back to Lobby | player at the configured destination location within 2 s; not in any match membership |
| 2.12 | No choice → spectator → auto return | player remains attached as spectator through `RUNNING` and `ENDING`; returned to the lobby when the instance leaves `RESETTING` |
| 2.13 | Winner presentation | exactly one winner announced; announcement received **only** by that instance's audience (see 3.4) |
| 2.14 | Arena restoration | after a full match, block diff vs pristine = **0**; journal file empty; second match on the same instance reproduces an identical pristine arena |
| 2.15 | Lobby reuse / lowest id | after 2.14 the instance returns to `WAITING` with its original id; the allocator picks it before any higher id |
| 2.16 | Capacity cap | with `max-instances: 2` and both full, a new player receives `NO_CAPACITY`; **no third instance** is created |

---

## 3. Concurrency tests

These are the tests requirement E is really about.

| # | Test | Pass criterion |
| --- | --- | --- |
| 3.1 | 50 simultaneous NPC clicks | exactly `maxPlayers` admitted to instance 1; the rest to instance 2; **never** > 8 in any instance; no exception in the log |
| 3.2 | Simultaneous lobby assignment | all players land in instances such that no instance exceeds capacity; ordering invariant holds (instance 1 full before 2 receives anyone) |
| 3.3 | Several countdowns at once | 3 instances in `COUNTDOWN` simultaneously; each timer independent; cancelling one does not touch the others |
| 3.4 | **Non-interference (the key test)** | two concurrent matches, 4 bots each. Capture all packets per bot. **Zero** packets attributable to match A reach a player in match B: clone spawn/move/remove, boss bar, chat, titles, action bar. Assertion is exact equality of filtered sets, not "mostly" |
| 3.5 | Elimination in A while B is starting | B's countdown and startup unaffected (timer unchanged, no extra players); A's elimination reaches only A |
| 3.6 | Reset A while B runs | B's blocks unchanged (block diff = 0 for B's region); B's players unaffected; A restores fully |
| 3.7 | Simultaneous Play Again ×4 | all four resolved; no instance exceeds capacity; no player in two instances |
| 3.8 | Same player double-clicks NPC | single membership; single queue entry; no duplicate teleport; `ALREADY_ASSIGNED` path taken |
| 3.9 | Instance destroyed while a player is stale | no `NullPointerException`; player is re-allocated or messaged |

**How 3.4 is measured:** extend `tools/live/lib.js` to tag every captured packet with the source
instance (derivable from the bot's membership at capture time) and assert disjointness. This is
feasible because the existing suites already decode `packet_boss_bar`, `packet_action_bar`,
`packet_system_chat` and clone entity packets.

---

## 4. Failure tests

| # | Test | Pass criterion |
| --- | --- | --- |
| 4.1 | Disconnect while waiting | membership removed; `size` decremented; instance reaped if empty |
| 4.2 | Disconnect during countdown | if below min, countdown cancelled; if not, timer continues |
| 4.3 | Disconnect during match | match does **not** stall; player marked disconnected; round continues; timeout path works |
| 4.4 | Server shutdown while waiting | all instances restored; no journal left non-empty; clean log, no stack traces |
| 4.5 | Server shutdown mid-match | same as 4.4; **on restart**, orphan journals are detected and restored **before** any instance is created; block diff = 0 |
| 4.6 | Exception during arena restoration | instance does **not** become `WAITING`; it goes to a failed state and logs an actionable error; allocator never selects it |
| 4.7 | Missing dependency (no Citizens) | plugin enables; `/mrnetwork npc` gives a clear message; `/mr join` still works; no exception |
| 4.8 | Invalid configuration | e.g. `min-players: 9`, `max-players: 3` → refuses to enable **with a specific error naming the key**, not a generic failure |
| 4.9 | Destination server unavailable | `Connect` gets no confirmation within timeout (e.g. 5 s); player is told; falls back to local teleport; no silent no-op |
| 4.10 | Player never chooses post-elimination | remains spectator; auto-returned at match end; never re-enters the same match |
| 4.11 | World creation failure | player receives a clear message; no half-created instance in the registry |
| 4.12 | Player quits during Play Again allocation | no `NullPointerException`; instance capacity is not leaked (count returns to correct value) |

---

## 5. Performance tests

**These must be measured, not asserted.** Every number below is a *target to validate*, and the
first run produces the baseline.

### 5.1 What to measure

| Metric | Method | Target (to be validated, not guaranteed) |
| --- | --- | --- |
| Tick time (MSPT) | `/spark tps`, Paper timings, 60 s sample | p95 ≤ 40 ms with 4 concurrent matches (8 players each) |
| Heap after 10 min, 4 matches | `jcmd GC.heap_info`, JVM `-Xmx2G` | stable plateau; no monotonic growth across a 10-match cycle (leak check) |
| Entity count per instance | `Bukkit.getWorld(w).getEntities().size()` | ≤ 8 clones + 8 hitbox stands + 1 mace display + incidental; assert exact per instance |
| Scheduled task count | count `MatchInstance.tasks` | must return to **0** after every destruction |
| Block journal size | entries after a full match | bounded; restored to 0 after `RESETTING` |
| Clone packet volume | packets/s per viewer | baseline recorded; must **not** grow with the number of *other* matches (proves the audience fix) |
| World load/unload time | timed around `InstanceWorldProvider` | recorded; if > 1 s, requires async/pre-warm (OPEN_DECISIONS #3) |
| Memory per loaded instance world | heap delta create→destroy ×10 | recorded; drives `max-instances` guidance |

### 5.2 Scaling test

Run 1, 2, 4, then `max-instances` matches simultaneously and record MSPT, heap, packets. **Report the
table; do not extrapolate.** If 4 matches cannot hold 20 TPS on the reference hardware, that is a
finding, and `max-instances` guidance changes accordingly.

### 5.3 Explicit non-claim

No performance guarantee is made in this document. The numbers above are acceptance *targets* to be
confirmed by measurement in P2/P3/P7.

---

## 6. Regression protection specific to this refactor

Because P3 moves working code, add these *before* the move (P1):

| Guard | Purpose |
| --- | --- |
| Behaviour snapshot of the 17 live suites | detect any observable change caused by refactoring |
| `assertNoGlobalBroadcast` static check | grep/AST check that no game code calls `Bukkit.getOnlinePlayers()` for messaging; fails the build (same spirit as the existing `consistency_check.py`) |
| `assertSingleMembership` invariant check | a player appears in at most one instance, asserted in tests |
| `assertFullyCleaned` | after destroy: 0 players, 0 tasks, 0 entities, 0 journal entries, 0 boss bar viewers |

The static check is worth emphasising: requirement E says isolation must be guaranteed "by
architecture … not merely assumed". A build-time rule that forbids the single most likely way to break
it is the cheapest possible architectural guarantee.

---

## 7. Test matrix per phase

| Phase | New tests required | Exit gate |
| --- | --- | --- |
| P1 | Static guards, behaviour snapshot | All existing suites still green |
| P2 | 2.14, 2.15, 4.5, 4.11, world lifecycle | Two isolated worlds restore correctly |
| P3 | 2.1–2.8, 2.13, 3.3, 4.1–4.4, 4.12 | Two concurrent matches, no cross-talk on single-match surfaces |
| P4 | 2.3, 2.4, 2.16, 3.1, 3.2, 3.8 | Deterministic allocation proven, race safe |
| P5 | **3.4**, 3.5 | Packet-level non-interference |
| P6 | 2.9–2.12, 3.7, 4.9, 4.10 | Full post-game journey, re-entry impossible |
| P7 | Full matrix run | Everything green + each suite demonstrated to fail on a broken build |
| P8 | 4.7, 4.8 + install walkthrough | Fresh server → working game by docs alone |

---

## 8. Known limitations of this plan

* The live rig is a single Paper 1.21.1 in offline mode with no proxy. **Nothing about Velocity
  `Connect` can be verified in it** — P9 requires a real proxy setup, and that is stated rather than
  glossed over.
* `fix_death` and `fix_head_swing` have pre-existing timing flakes. They are excluded from
  "must be green on first run" and required to be green on rerun, consistently with existing practice.
* Clone *visual* correctness remains verified only at packet level (as documented for the 1.2.5 skin
  work). Multi-match clone tests assert packet audiences, not what a human sees.
* No load test with real players is possible in this environment; bot load ≠ player load.
