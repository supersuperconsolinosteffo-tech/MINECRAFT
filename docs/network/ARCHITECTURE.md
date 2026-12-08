# Mace Roulette Network — Architecture

Phase 0, document 3 of 6.

**Status: PROPOSAL. Nothing here is implemented.** This document is for review and approval before
any code changes.

---

## 1. Design principles

1. **Preserve the working game.** The combat, clone, mace, elimination and geometry code is proven by
   341 headless checks and 17 live packet-level suites. It gets *moved*, not rewritten.
2. **Ownership over locking.** Paper is single-threaded (RESEARCH §5.1), so isolation is not a
   concurrency problem — it is a *responsibility* problem. Every mutable thing has exactly one owner.
3. **Explicit audiences, never "everyone".** A broadcast to `Bukkit.getOnlinePlayers()` is treated as
   a defect in review. All player-facing output goes through a match's audience.
4. **Deterministic allocation.** Requirement C, implemented literally, unit-tested.
5. **Fail visibly, clean up completely.** Every state has an exit; every exit restores what it
   touched.
6. **No new heavyweight dependencies.** Citizens API only (RESEARCH §9).
7. **Migration-ready, not migrated.** Single backend now, but no assumption that would block a second
   backend later.

---

## 2. The central abstraction: `MatchInstance`

Everything follows from one idea. Today:

```
MaceRoulettePlugin
  └── GameManager (one) → ArenaManager (one), LobbyManager (one), CloneManager (one), ...
```

Target:

```
MaceRoulettePlugin  (application root: config, messages, items, skins, stats, NPC binding)
  ├── MatchRegistry            ← ordered collection of live instances
  ├── LobbyAllocator           ← deterministic, atomic assignment
  ├── InstanceFactory          ← creates a MatchInstance + its world/arena
  ├── MatchMembership          ← Map<UUID, MatchInstance>  (the single source of truth)
  └── MatchInstance #1..N      ← each owns its own collaborators
        ├── MatchSession       (existing, unchanged)
        ├── MatchEngine        (was GameManager)
        ├── ArenaManager       (instance-scoped, own world + journal)
        ├── LobbyManager       (instance-scoped, own world + journal)
        ├── CloneManager       (instance-scoped, own audience)
        ├── MaceManager        (instance-scoped)
        ├── UIManager          (instance-scoped boss bar + audience)
        ├── StateMachine       (existing, one per instance)
        └── Set<BukkitTask>    (per instance)
```

**`MatchMembership` is the load-bearing safety property.** If a player can be in at most one
`MatchInstance` by construction, then requirement E's "no match may affect another match's players"
becomes structurally enforced rather than a matter of care.

---

## 3. Instance identity, state machine, and lifecycle

### 3.1 Identity

* `instanceId`: a **monotonically increasing `int` starting at 1**, assigned at creation, never
  reused within a server run.
* Used for: deterministic allocation ordering (requirement C), world naming, journal file naming,
  logging, admin commands, and diagnostics.
* **Not** a UUID. The requirement is "sort by numeric ID ascending", which requires a *dense,
  ordered* namespace. A UUID would make "the lowest available lobby" meaningless.
* Because it is monotonic and never reused, sorting is a simple `int` comparison and there is no risk
  of an old instance's stale state being picked up by a new one.

`instanceId` is deliberately **not persisted across restarts**. On restart the network comes up
clean (see §11). Persisting instance identity would imply resuming a match mid-round, which the
required flow does not ask for and which would greatly complicate crash recovery.

### 3.2 State machine

```
                 ┌──────────────────────────────────────────┐
                 │                                          │
   (created)     v                                          │
        └──► WAITING ──(count >= min)──► COUNTDOWN ──────────┤
                 ^                          │              │
                 │                    (count < min)        │
                 └──────────────────────────┘              │
                                                            │
                     COUNTDOWN ──(timer 0)──► RUNNING        │
                                                │           │
                                    (1 alive)   │           │
                                                v           │
                                             ENDING ────────┤
                                                │           │
                                                v           │
                                            RESETTING       │
                                                │           │
                                    (verified)  │           │
                                                v           │
                                    ┌────► WAITING  (reuse) │
                                    │                       │
                                    └── DESTROYED ◄─────────┘  (idle/over cap/shutdown)
```

| State | Accepting joins? | Counts toward allocation? | Notes |
| --- | --- | --- | --- |
| `WAITING` | **Yes** (if `size < max`) | **Yes** | The only state that can be assigned |
| `COUNTDOWN` | **Yes** (if `size < max`) — requirement D | **Yes** | Late arrival must not restart the timer |
| `RUNNING` | **No** | No | A joiner is allocated elsewhere; eliminated players are *not* queued back automatically |
| `ENDING` | No | No | Winner presentation window; spectators still attached |
| `RESETTING` | **No** | **No** — explicitly required ("a lobby being reset must never be treated as available") | Restoring blocks/world and unloading |
| `DESTROYED` | No | No | Terminal; removed from the registry; must have zero players, zero tasks, zero entities |

Decision: **`COUNTDOWN` accepts joins.** Requirement D says "players may join during an active
countdown if capacity remains" and "late arrivals must not unnecessarily restart the countdown".
This is why `COUNTDOWN` is a separate state from `RUNNING` — the "joinable" predicate is
`state ∈ {WAITING, COUNTDOWN} && size < max`, which is one clean method.

### 3.3 Why six states rather than BedWars1058's four

BedWars1058 uses `waiting/starting/playing/restarting` (RESEARCH §4.1). We add:

* `ENDING` — because requirement F needs a window where a non-choosing eliminated player watches
  until the match ends, and requirement G needs a results moment. BedWars1058 folds this into a
  timed task while still in `playing`; an explicit state makes "is the match over?" unambiguous for
  the allocator and for spectators.
* `DESTROYED` — because instances are **dynamic and collectable** here, unlike BedWars1058's fixed
  configured arenas. Without a terminal state, "is this instance still alive?" is ambiguous.

We deliberately do **not** add `FULL` (derived: `size == max`) or `UNAVAILABLE` (that's
`RESETTING`/`ENDING`/`RUNNING`).

---

## 4. Deterministic allocation (requirement C)

### 4.1 The algorithm, exactly as specified

```java
synchronized Assignment assign(Player player) {
    if (membership.contains(player)) return Assignment.ALREADY_ASSIGNED(membership.get(player));

    // Candidates: instances that are accepting players and have room.
    // Sorted by numeric instance id ASCENDING. No randomness. No population preference.
    MatchInstance chosen = registry.accepting()
            .filter(i -> i.size() < i.maxPlayers())
            .min(Comparator.comparingInt(MatchInstance::instanceId))
            .orElse(null);

    if (chosen == null) {
        if (registry.liveCount() >= config.maxInstances()) return Assignment.NO_CAPACITY;
        chosen = factory.create();          // new instance gets the next id
    }
    chosen.queue(player);                   // atomic w.r.t. this method
    membership.put(player, chosen);
    return Assignment.ASSIGNED(chosen.instanceId());
}
```

Properties this gives us, each of which is a test:

| Property | Guarantee |
| --- | --- |
| Fill lowest id first | lobby 1 fills before lobby 2 is created (§4.2 example 1) |
| Never assign to a playing/resetting/ending instance | the `accepting()` predicate is state-based |
| Never exceed `maxPlayers` | capacity checked and the player is added inside one atomic step |
| Never create an instance when a suitable one exists | creation only on `chosen == null` |
| Caps resource use | `maxInstances` (requirement B's "practical configurable limit") |
| No random, no "most populated" | single `min(instanceId)` comparator |

### 4.2 The two required examples, traced

**Example 1** — lobby #1 available, lobby #2 playing, new player:
candidates = {#1} (only #1 is `WAITING`/`COUNTDOWN` with room) → `min` = #1 → assign to **#1**. ✓

**Example 2** — lobby #1 full or in-game, lobby #2 available:
candidates = {#2} → assign to **#2**. ✓

### 4.3 Atomicity

Requirement C says "assignments must be atomic so two simultaneous requests cannot exceed the
maximum capacity".

**The mechanism is not a lock — it is the threading model.** Paper ticks on a single thread
(RESEARCH §5.1), and NPC clicks (Citizens `NPCRightClickEvent`) are delivered on that thread. Two
clicks are therefore serialised by the server loop *before* our code runs. A `synchronized` block is
still used as a **defensive assertion** (and to make the invariant explicit to future readers and to
any async caller), but correctness does not *depend* on it.

Crucially, this is only true if:

* our assignment runs on the main thread (never from an async task), and
* the player is actually added to the instance inside the same method (no `runTaskLater` in between,
  which would reopen the race).

Both become explicit rules and a test (TEST_PLAN §3.1: 50 simultaneous clicks, exactly 8 admitted).

### 4.4 Party-readiness (not implemented now)

The signature returns an `Assignment` object and takes a *set* of players internally:

```java
Assignment assignAll(Collection<Player> players)
```

`assign(player)` is `assignAll(List.of(player))`. This costs nothing today and means a future
`/party join` becomes "pass the party" rather than "rewrite the allocator". No party feature is
built, in line with "no speculative future features" — this is only a method shape.

---

## 5. NPC entry (requirement A)

### 5.1 Binding

* Server owner creates the NPC **with Citizens and its own commands**. We create nothing.
* `/mrnetwork npc` binds **the NPC the admin has selected** (`NPCSelectEvent` /
  Citizens `getSelectedNPC`).
* Storage: `network.yml`

  ```yaml
  npc:
    id: 27            # Citizens numeric id  — the identity
    uuid: 3f6a...     # Citizens NPC unique id — survives/re-validates
    game: mace-roulette
    bound-at: 2026-10-27T12:00:00Z
  ```

* The **display name is never the key** (requirement, and RESEARCH §4.4 shows the mature project
  keys on numeric id too).

### 5.2 Why bind by id *and* uuid

`NPC.getId()` is stable and cheap; `getUniqueId()` is the durable identity if Citizens' registry is
rebuilt. Storing both lets us re-validate after a Citizens reload: if the id no longer maps to the
stored uuid, we log a clear error and **refuse to fire** rather than binding to whatever NPC now
holds that id. This is the "handle Citizens being unavailable or reloaded" requirement.

### 5.3 Interaction

`NPCRightClickEvent` (verified to exist, `RESEARCH §…`, CitizensAPI
`src/main/java/net/citizensnpcs/api/event/NPCRightClickEvent.java`) **[CODE]**:

```java
@EventHandler(ignoreCancelled = true)
public void onNpcRightClick(NPCRightClickEvent event) {
    NPC npc = event.getNPC();
    if (!binding.matches(npc)) return;
    // one handler only: we own the binding, so no duplicate handlers can coexist
    event.setCancelled(true);
    player = event.getClicker();
    assignment = allocator.assign(player);
    ...
}
```

* **Duplicate handler prevention:** exactly one listener object is registered, and it acts only when
  the NPC's identity matches the stored binding. Two NPCs → both may be bound, each to its own game;
  the same NPC cannot be bound twice because the config holds one entry per game key.
* **Name independence:** matching never reads `getName()`.
* **Citizens absent:** plugin still loads (`softdepend`), `/mrnetwork npc` reports "Citizens is not
  installed" instead of throwing, and no NPC listener is registered.
* **Fallback entry:** `/mr join` uses the *same* allocator. NPC and command converge on one path
  (as on the reference networks, RESEARCH §2.2).

### 5.4 Simultaneous clicks

Handled by §4.3. A double-click by the same player is caught by `membership.contains` → returns
`ALREADY_ASSIGNED`, and the player is simply teleported to the instance they are already in (not
queued twice). This is a real bug class worth an explicit test.

---

## 6. Lobby, countdown, and match lifecycle

### 6.1 Waiting lobby

Each instance owns a **lobby region** and an **arena region** (§9). Players wait in the lobby region
of their own instance, so a player in lobby 2 never sees lobby 1's players.

Countdown rules, exactly as required:

* `count >= minPlayers(4)` → `WAITING → COUNTDOWN`, timer = `startCountdownSeconds`.
* Join during `COUNTDOWN` → admitted if `size < maxPlayers(8)`; **the timer is not reset** (the
  "late arrivals must not unnecessarily restart the countdown" requirement). Implementation note:
  the natural buggy implementation resets the timer in `queue()`; the timer is therefore started
  **only** by the `WAITING → COUNTDOWN` transition and never touched by a join.
* `count < minPlayers` during `COUNTDOWN` → cancel, back to `WAITING` (requirement D).
* `count >= minPlayers` again → restart the countdown (requirement D: "it starts again when the
  minimum is reached").
* `size == maxPlayers` → no further admissions; the ninth player is allocated elsewhere or gets
  `NO_CAPACITY` (requirement D: "the ninth player must never enter a full lobby").

### 6.2 All count displays read the capacity

Requirement D: every player-count surface shows `n/8`, never `n/4`.

This is already fixed and verified in 1.2.5 (`queue.waiting` / `bossbar.waiting` migrated to `{max}`
at value level, 341 headless + 9 live checks). The Network inherits it — **one template set, `{max}`
everywhere** — and the existing `fix_queue_counts.js` suite is extended per-instance rather than
replaced.

`minPlayers` stays purely a *start condition*. It is never a denominator.

### 6.3 Match startup

`COUNTDOWN → RUNNING` when the timer hits zero:

1. Teleport participants from lobby region to their arena spawn positions (the existing 2N ring,
   `CircleGeometry`).
2. Freeze movement (`MovementFreeze`) during the round-transition.
3. Start the round loop exactly as today (`GameManager` logic, now `MatchEngine`).

The existing round loop, mace delivery, shrink, and elimination logic are reused unchanged; only
"who receives the output" changes.

---

## 7. Elimination, spectating, and the return flows (requirement F)

### 7.1 The elimination moment

On elimination the player:

1. is moved from `living` to `eliminated` in `MatchSession` (existing behaviour);
2. becomes a spectator **of this match only**;
3. receives the post-elimination items.

**Critical correctness rule** (from the 2017 Hypixel bug, RESEARCH §2.3): the Play Again item is
granted **only on true elimination**, never on a respawn from which the player can recover. In our
game an elimination is terminal, so this is simple — but the rule is written down because the
distinction is exactly what broke on a major network.

### 7.2 The three choices

| Choice | Behaviour |
| --- | --- |
| **Play Again** | Leave this match permanently (cannot rejoin it). Enter the pool via `allocator.assign(...)`. Assigned to lowest-id eligible instance, or a new one subject to the cap. |
| **Back to Lobby** | Leave this match. Teleport locally, or `Connect` via plugin messaging if the configured destination is another backend. |
| **No choice** | Remain a spectator of this match until it ends, then automatically return to the configured main lobby. |

### 7.3 The item model

Matching the reference networks (RESEARCH §2.3) and players' muscle memory:

* slot 8: **paper** — "Play Again"
* slot 9: **bed** — "Back to Lobby"

Both are `ItemStack`s with `PersistentDataContainer` tags (`mr:postgame=play_again|back_to_lobby`),
not matched by display name — the same identity principle as NPC binding. A secondary affordance is
a clickable chat line (Adventure `clickEvent(RunCommand)`), as on SkyWars.

### 7.4 Preventing re-entry into the current match

This is the requirement with the most obvious failure modes, so it is enforced at three levels:

1. **Allocator**: `membership` maps a player to their instance. `Play Again` first removes the
   membership and marks `MatchSession` as "player has left this match". The allocator can only choose
   `WAITING`/`COUNTDOWN` instances — and the current match is `RUNNING`/`ENDING`, so it is not a
   candidate **by state**.
2. **Join guard**: `MatchInstance.queue(player)` rejects a player whose UUID is in that instance's
   `eliminated` set, regardless of state. Belt and braces.
3. **Rejoin protection**: `PlayerJoinEvent` (a player reconnecting) must **never** put them back into
   the match they were eliminated from. See §8.

A dedicated test asserts that an eliminated player who clicks Play Again cannot land in the same
instance even when it is the only one and it has free space (TEST_PLAN §2.9).

### 7.5 Spectator constraints

Spectators must not affect the game. Enforced by:

* spectator game mode / flight, no interaction (existing `MatchListener` guards);
* no damage contribution, no item pickup, no block place/break (existing guards, per-match);
* their clone is **never** rendered to them (the renderer skips a player's own clone already — this
  must be enforced per match);
* their packets/audience exclude living players' private output.

---

## 8. Disconnects and exceptional situations

| Situation | Handling |
| --- | --- |
| Disconnect while `WAITING`/`COUNTDOWN` | Remove from instance; if `count < min` cancel countdown; if instance becomes empty and idle → eligible for `DESTROYED`. |
| Disconnect during `RUNNING` | Existing behaviour: marked `disconnected` in `MatchSession`; eliminated after a grace period, or treated as eliminated immediately if they were the assassin. Game must not stall waiting for them. |
| Reconnect (any state) | Player joins **the hub**, never silently into a match. If their old instance is still `RUNNING` and holds a slot for them, they may be offered a spectator return — but never a living-player return, and never automatically. Simplest correct rule for Phase 1: reconnect = hub. |
| `NO_CAPACITY` | Clear message ("all matches are full, try again shortly"), no instance created beyond the cap. |
| Instance empty | Reaped: `RESETTING → DESTROYED`, world unloaded, journal cleared, id retired. |

---

## 9. Arena isolation model — the key physical decision

Requirement: each match has an independent lobby and arena. Three candidate models.

### 9.1 Option A — one world per instance (RECOMMENDED)

Each instance gets its own `World` (e.g. `mr_match_1`), holding both that match's lobby region and
its arena region at the same relative coordinates every time.

**Pros**
* **Strongest isolation available inside one JVM.** Blocks, entities, chunk ticks, weather and
  `isInsideArena` checks are all world-scoped by the engine itself.
* The existing code becomes *more* correct with **no geometry changes**: `centerX/Y/Z` can be (0.5,
  y, 0.5) in every instance world, so all ten geometry methods stay valid.
* Per-player entity tracking is automatic — except for our packet clones (§9.4).
* Matches BedWars1058's model (RESEARCH §4.3: one world per arena, restore via adapter).

**Cons**
* Each loaded world costs memory (RESEARCH §6.3) and a chunk load on creation.
* World creation and chunk generation must not block the main thread (RESEARCH §5.3).
* Unload/reload correctness has sharp edges (`setAutoSave` is not a rollback, RESEARCH §6.2).

**Mitigation:** arena geometry is *procedural* (`ArenaPlan` + `CircleGeometry`), so a world needs no
pre-generated terrain or schematic — it can be created as an **empty/void world** and the arena
built by the existing code. This is a genuinely favourable position: we do not need a 10 MB map copy
per instance.

### 9.2 Option B — spatially separated arenas in one shared world

All arenas are copies of the same disc at different X/Z offsets (say 500 blocks apart) in one world.

**Pros** — no world lifecycle at all; cheapest to implement; build cost is the existing
`ArenaManager.build()` with an offset.

**Cons**
* **Weakest isolation**: one physics/chunk-tick space, shared weather and time, and `isInsideArena`
  becomes ambiguous between matches — a player standing at match A's radius check could be inside
  match B's arena.
* Requires threading an offset through every geometry query (CODEBASE_AUDIT §4).
* Chunk loading cost is paid whether or not the arena is in use.
* Block restoration must be per-region `BlockJournal` (feasible — the journal already records
  positions) but a bug in one arena's restore can physically touch a neighbouring arena.

**Verdict:** viable fallback, not the recommendation.

### 9.3 Option C — restore by replaying the plan, not by undoing edits

Because the arena is generated deterministically from `ArenaPlan`, a pristine state can be produced
by rebuilding from the plan rather than undoing recorded blocks.

* Cheapest *logically* (no journal at all), and immune to journal-corruption bugs.
* But: the plan only covers blocks **we** generate. Any block a player *placed* during a match, or
  any block destroyed by an explosion, that the plan doesn't know about would survive. The existing
  `BlockJournal` exists precisely for that.
* Also: rebuilding N thousand blocks on the main thread mid-reset is a tick spike.

**Recommendation: A + the existing journal.** World-per-instance for isolation, and the existing
`BlockJournal` (now per-instance) for the "player-placed block" case. On `RESETTING`:
restore the journal → verify → (optionally) rebuild from plan if verification fails.

### 9.4 The exception world isolation does *not* solve: clones

Clone packets bypass Bukkit's per-player entity tracking entirely
(CODEBASE_AUDIT §5.2, `sendToAll`). **World separation does not help** — raw packets render
regardless of world. This is the one place where we must do manual audience scoping, and it is why
requirement E says isolation must be "guaranteed by architecture and verified through tests, not
merely assumed".

Fix: `PacketCloneRenderer` gains an explicit audience:

```java
void tick(Audience audience) { ... audience.send(packet) ... }
```

where `Audience` is the match's viewer set. Never `Bukkit.getOnlinePlayers()`.

---

## 10. Physical topology — Phase 0E, the three options

### 10.1 Option 1 — NPC and matches on the same Paper server

* Everything local; transfers are teleports. No proxy involvement.
* **Simplest, and correct for a single-instance community server.**
* Downside: match load and hub load share a JVM; a match bug can degrade the hub.

### 10.2 Option 2 — NPC on Hub/Minigames, matches on a dedicated Mace Roulette backend via Velocity

* Hub stays responsive regardless of match load; matches scale independently.
* Requires cross-backend transfer (plugin messaging `Connect`, RESEARCH §8.1).
* Requires a return destination config and a verified transfer path with a timeout/fallback.

### 10.3 Recommendation

**Design for both; ship Phase 1 as Option 1, with Option 2 as a config switch.**

Rationale:

* The plugin must already know how to send a player "back to the configured main lobby". If that
  destination is local, it is `teleport`; if it is remote, it is `Connect`. The abstraction is the
  same — `ReturnService`. Building the abstraction now costs one interface and two implementations;
  retrofitting it later would touch every return path.
* Option 1 is the only one that can be fully tested in our existing rig (a single Paper + mineflayer
  bots) without standing up a proxy.
* Option 2 introduces no new *architectural* requirement beyond what the abstract `ReturnService` and
  the "audience" model already impose. It is an orchestration concern.
* Rejected Option 3 would be per-match servers — explicitly out of scope per requirement B.

**Where does the Velocity integration live?** On the **match backend** (the plugin that owns the
player's exit from a match), because that is where the decision "this player must go to the hub" is
made. If the hub also needs to send players *into* a match backend, that is the hub plugin's concern;
with our design the hub only forwards players who connect by convention (NPC click → travel to the
match backend → auto-join), so **no proxy-side plugin is needed at all**. If that changes, it is
OPEN_DECISIONS #1.

---

## 11. Lifecycle diagrams

Notation: `P` player, `I` instance, `R` registry, `A` allocator.

### 11.1 NPC click → lobby assignment

```
P right-clicks NPC
  → Citizens NPCRightClickEvent (main thread)
  → NpcBinding.matches(npc)?  ── no ──► ignore (and let other handlers run)
        │ yes
        ▼
  event.setCancelled(true)
  → A.assign(P)  [synchronized]
        ├─ P already in an instance → ALREADY_ASSIGNED → teleport P to it, done
        ├─ candidates = R.accepting().filter(room).min(instanceId)
        │     ├─ found  → chosen.queue(P)          (ids ascending, no random)
        │     └─ none   → liveCount < maxInstances ? factory.create() : NO_CAPACITY
        ├─ membership.put(P, chosen)
        └─ chosen.queue(P)
  → teleport P into chosen's lobby region
  → refreshQueueDisplay(chosen)   ← audience = chosen only
  → play join sound
```

### 11.2 Waiting lobby → countdown

```
P joins (or leaves) instance I
  → I.size() >= minPlayers(4) && state == WAITING
        → state = COUNTDOWN; timer = startCountdownSeconds     (started ONCE, here)
  → P joins during COUNTDOWN
        → admit if size < max; timer UNCHANGED                  (requirement D)
  → P leaves during COUNTDOWN && size < minPlayers
        → cancel timer; state = WAITING                         (requirement D)
  → size hits minPlayers again → COUNTDOWN restarts                (requirement D)
```

### 11.3 Countdown → match startup

```
timer reaches 0 (owned task of I)
  → all participants teleported to arena spawn ring
  → MovementFreeze ON (round transition)
  → state = RUNNING
  → MatchEngine starts round loop (existing GameManager logic)
  → boss bar/action bar/chat → audience of I ONLY
```

### 11.4 Elimination

```
MatchEngine.eliminate(P)
  → session.living.remove(P); session.eliminated.add(P)
  → P becomes spectator OF THIS INSTANCE ONLY
  → grant post-elimination items (paper = Play Again, bed = Back to Lobby)   ← only on true elimination
  → I.state remains RUNNING
  → if session.living.size() == 1 → ENDING
```

### 11.5 Play Again

```
P clicks paper (mr:postgame=play_again)
  → membership.remove(P)              ← leaves the match permanently
  → I.session.markLeft(P)             ← cannot rejoin THIS instance, ever
  → A.assign(P)                        ← same deterministic allocator
        ├─ eligible instance found (lowest id, accepting) → ASSIGNED
        ├─ none and liveCount < maxInstances → create new
        └─ cap reached → message; P stays spectator / goes to lobby (configurable, default: message + remain)
  → teleport P to the new instance's lobby
```

### 11.6 Back to Lobby

```
P clicks bed (mr:postgame=back_to_lobby)
  → membership.remove(P); I.session.markLeft(P)
  → ReturnService.returnToMainLobby(P)
        ├─ destination.isLocal()      → teleport
        └─ destination.isRemote()     → plugin message "Connect" on BungeeCord channel
                                         with timeout; on failure → log + teleport to local fallback
```

### 11.7 Spectator until completion

```
P takes no choice
  → stays spectator of I
  → when I reaches ENDING → I stops accepting, announces winner
  → when I reaches RESETTING → all spectators returned via ReturnService
  → P never re-enters I (session.markLeft on the transition out)
```

### 11.8 Match completion and arena restoration

```
MatchEngine sees 1 alive
  → state = ENDING (results window, configurable seconds)
  → winner announced to audience of I only
  → ENDING ends
  → state = RESETTING           ← allocator can no longer see it
  → return every remaining player/spectator via ReturnService
  → journal.restore()           (per-instance file)
  → verify restoration (no remaining journal entries; spot-check radius)
  → world unloaded? (option A) or left warm (config `keepWarmInstances`)
  → state = WAITING  (reuse, id retained)   or  state = DESTROYED (reap)
```

### 11.9 Reuse of the lowest-id available lobby

```
I#1 RESETTING → WAITING   (id 1 retained)
I#2 WAITING
I#3 WAITING
Allocator always picks min(instanceId) among accepting → #1 until it is full or leaves WAITING
No new instance is created while any accepting instance has room          (requirement C)
```

### 11.10 Server shutdown and recovery

```
onDisable()
  for each instance in registry (any order, but deterministic log order):
      state → RESETTING (stop accepting)
      cancel all instance tasks
      return players to lobby (best-effort, local only — no proxy call during shutdown)
      journal.restore()  + save
      (do NOT unload worlds during shutdown; the server is going down)
  registry.clear(); membership.clear()
```

Recovery on next start: instances are **not** resumed. The registry starts empty, ids restart at 1,
and any leftover `mr_match_*.yml` journals are detected and **restored before any instance is
created** (so a crash mid-match does not leave a corrupted arena). This is the crash-safety
guarantee and it is a test (TEST_PLAN §4.5).

---

## 12. Component responsibilities and communication

| Component | Owns | Talks to | Never does |
| --- | --- | --- | --- |
| `MatchRegistry` | ordered `int → MatchInstance` map | allocator, commands, status | game logic |
| `LobbyAllocator` | assignment policy | registry, factory, membership | create worlds |
| `InstanceFactory` | creation/teardown of instances | world provider, registry | allocation policy |
| `InstanceWorldProvider` | world create/load/unload | Bukkit worlds | game logic |
| `MatchMembership` | `Map<UUID, MatchInstance>` | everyone (read-only) | mutate without allocator |
| `MatchInstance` | its state, audience, tasks, collaborators | engine, UI, registry | touch another instance |
| `MatchEngine` | round/timer/elimination logic | its instance's collaborators | read global player list |
| `Audience` | set of viewer UUIDs for one match | UI, clone renderer | grow to all players |
| `ReturnService` | local teleport vs `Connect` | config, proxy channel | decide policy |
| `PostGameMenu` | items + click handling | instance, allocator, return service | game logic |
| `NpcBinding` | Citizens NPC → game | allocator | create NPCs |
| `StatsStore` | persistence | async scheduler | block the main thread |
| `UIManager` (per instance) | boss bar, action bar, chat to audience | Messages | broadcast globally |
| `Messages`/`ConfigModel` | shared, immutable, reloadable | everyone | hold per-match state |

### 12.1 Communication rules

* **Direct method calls**, all on the main thread. No event bus between components of one match —
  an event bus would obscure ownership and make "who cancelled what" unclear.
* **One Bukkit listener set**, registered once. Handlers resolve `membership.get(player)` and return
  immediately for players in no match. (CODEBASE_AUDIT §5.7)
* **Cross-backend only** through `ReturnService` (plugin messaging).

### 12.2 Threading rules

| Work | Where |
| --- | --- |
| All game state mutation | main thread, always |
| Allocation | main thread, `synchronized` as defensive assertion |
| World create/load | **async-safe**, then switch to main thread (RESEARCH §5.3) |
| Player teleport into a fresh world | after the world is ready and chunks are loaded, on main thread; `teleportAsync` where chunk load is possible |
| Journal save/restore | restore on main thread (touches blocks); save may be async but must be atomic (temp file + rename) |
| Stats persistence | async scheduler, never on the main thread |
| Proxy plugin message | main thread send is fine (non-blocking); any confirmation wait must be a timeout task, not `Thread.sleep` |

### 12.3 Cleanup guarantees

`MatchInstance.destroy()` must leave: zero players (membership cleared), zero tasks (cancelled),
zero entities (clones removed, mace display removed, hitbox armor stands removed), zero journal
entries (restored + cleared), zero boss bar viewers, and the world unloaded (if configured).

An assertion helper `assertFullyCleaned(instance)` runs after every destroyed instance **in tests**,
and a readonly `/mrnetwork status` reports any leak in production.

---

## 13. Configuration shape (proposal)

```yaml
network:
  max-instances: 4               # resource cap (requirement B)
  instance-id-start: 1
  keep-warm-instances: 0         # 0 = unload worlds when a match is destroyed
  destination:                   # where "Back to Lobby" / no-choice returns go
    mode: local                  # local | remote   (requirement F)
    server: hub                  # used when mode = remote (Velocity/BungeeCord "Connect")
    world: world
    x: 0.5
    y: 120.0
    z: 40.5
  npc:
    id: 27
    uuid: 3f6a...
    game: mace-roulette
instance-template:
  arena-world-prefix: mr_match_
  use-void-worlds: true
  center-in-instance-world: { x: 0.5, z: 0.5 }
  arena:  { starting-radius: 15.0, shrink-per-round: 1.0, min-radius: 5.0, ... }   # existing keys
  lobby:  { offset-from-center: { x: 0, z: 40 } }                                  # existing keys, relativised
match:
  min-players: 4
  max-players: 8
  start-countdown-seconds: 30
  ending-seconds: 10             # results window
post-game:
  play-again-slot: 8
  back-to-lobby-slot: 9
  no-choice-action: remain-spectator    # remain-spectator | return-to-lobby
```

Existing keys that are absolute world coordinates (`arenaWorld`, `centerX/Y/Z`, `lobbyWorld`,
`lobbyX/Y/Z`) become the **instance template** (relative inside the instance world). A migration
step must map an existing single-arena `config.yml` into this shape without touching gameplay
settings — the same value-level, shape-independent migration approach that fixed the Phase-3 counter
bug.

---

## 14. Statistics and persistence (deferred detail)

Required to exist, deliberately minimal: per-player matches played, wins, eliminations, swaps used.
Stored asynchronously. **No schema design in Phase 0** — it is not on the critical path and
designing it now would be speculative. Recorded as a roadmap item (IMPLEMENTATION_ROADMAP Phase 6).

---

## 15. What this architecture does NOT do

* No per-match Paper servers (explicitly rejected).
* No multi-backend broker (deferred, OPEN_DECISIONS #1).
* No parties (shape is party-ready, feature is not built).
* No cross-server statistics aggregation.
* No Folia support.
* No reimplementation of combat, clones, or mace behaviour.

---

## 16. Summary of the recommendation

1. **Reframe**: introduce `MatchInstance` owning the existing collaborators; the plugin becomes an
   application root. The gameplay engine moves, it is not rewritten.
2. **Isolate by world**: one void world per instance; existing geometry stays correct because the
   arena centre becomes relative.
3. **Isolate by audience**: replace all nine global broadcasts and the clone packet broadcast with
   explicit per-instance audiences. This is the single most important correctness change.
4. **Allocate deterministically**: `min(instanceId)` among accepting instances; create only when
   none has room; cap at `max-instances`.
5. **Bind the NPC by identity**: Citizens numeric id + uuid, never the display name.
6. **One return abstraction**: `ReturnService` with local and remote implementations, so Option 1
   today and Option 2 later is a config change, not a rewrite.
7. **Prove it with tests**: extend the existing packet-level harness to run two matches
   simultaneously and assert non-interference.
