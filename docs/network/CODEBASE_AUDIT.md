# Mace Roulette Network — Codebase Audit

Phase 0, document 2 of 6.

**Scope:** the actual repository at commit `c3d6c8f` (version 1.2.5), read directly. No gameplay code
was modified during this audit.

**Why this document exists:** the Network design must be grounded in what the code *is*, not what the
docs say it is. The headline finding is uncomfortable and appears in §3: **essentially every
subsystem is a process-wide singleton**, so "multiple matches" is not an additive feature. But the
good news appears in §2: the *hard* parts (combat, clone rendering, arena geometry, state machine)
are already clean, and the per-match state container `MatchSession` already exists.

---

## 1. Inventory

| Metric | Value |
| --- | --- |
| Java source files (main) | 45 |
| Main LOC | 10,091 |
| Test LOC | 1,393 |
| Classes in built jar | 61 |
| Build | `build.sh` — ECJ 3.37, offline, against `libs/*.jar` |
| Compile target | Paper API **1.21.4-R0.1-SNAPSHOT**, `provided` |
| Runtime target | Paper 1.21.1 verified live; `api-version: '1.21'` |
| Plugin version | 1.2.5 |
| Live test suites | 17 (`tools/live/*.js`) |
| Headless checks | 341, 0 failures |

### Package layout as it exists

```
dev.maceroulette
├── MaceRoulettePlugin          ← holds ALL subsystem singletons
├── command/  MaceRouletteCommand, SwapCommand
├── config/   ConfigManager, ConfigModel, ConfigSource, BukkitConfigSource, Messages
├── core/     ArenaPlan, BlockPos, BlockRole, CircleGeometry, ClonePose, CombatRules,
│             ConfigModel, ConfigSource, GameState, MatchSession, PlannedBlock,
│             SpawnPoint, StartPolicy, StateMachine, Vec2
├── game/     ArenaManager, BlockJournal, CloneManager, EliminationManager, GameManager,
│             ItemFactory, LobbyManager, MaceManager, MovementFreeze, PlayerStateManager,
│             RoundOutcome, SwapManager
│   └── clone/ CloneRenderer, MannequinCloneRenderer, PacketCloneRenderer,
│              PlayerSkinResolver, Reflect, SkinSource
├── listener/ ConnectionListener, MatchListener
├── ui/       UIManager
└── util/     RayCast, Text
```

---

## 2. What is already good — reuse without modification

This section matters as much as the problems. Several components are genuinely well built and
must **not** be rewritten.

### 2.1 `MatchSession` — already a per-match value object

`core/MatchSession.java` is the single most encouraging finding in the audit. It holds

```java
private final Set<UUID> participants, living, eliminated, disconnected, swapUsed;
private int round;
private UUID assassin;
private boolean attemptActive, roundResolved, closed, started;
```

**Every field is per-match state, and it is already a separate object from `GameManager`.** It has no
reference to `MaceRoulettePlugin`, no Bukkit calls in its state, and no statics. → **Reusable
essentially unchanged.** The multi-match refactor does not need to invent a match model; it needs to
make `GameManager` hold *many* of these instead of one.

### 2.2 Pure geometry and rules — zero coupling

| Class | Nature | Verdict |
| --- | --- | --- |
| `CircleGeometry` | pure math (mirror, clampInside, cloneSlot) | reuse as-is |
| `Vec2`, `BlockPos`, `PlannedBlock`, `SpawnPoint`, `ClonePose` | value types | reuse as-is |
| `ArenaPlan` | produces the block plan for a radius | reuse; needs an offset parameter (§5.1) |
| `CombatRules` | pure damage/attack rules | reuse as-is |
| `StateMachine` | generic state machine with a warn callback | reuse, one per match |
| `StartPolicy` | start conditions | reuse as-is |
| `RayCast`, `Text` | utilities | reuse as-is |

None of these touch Bukkit except `RayCast.bodyBox` (pure `Vector` math). These are the parts that
gave us 341 headless checks — they must stay pure so the count keeps growing.

### 2.3 `BlockJournal` — sound design, needs to become per-instance

`game/BlockJournal.java` records the *first* observed state of each touched block, keyed by
`BlockPos.key() ^ (worldName.hashCode() << 20)`, and can `save()`, `restore()`, `clear()`.

* Correct idea: record only what we modify, so restore is proportional to damage, not to arena size.
  Cheaper and more robust than snapshotting a whole world for a procedurally generated disc.
* **Problem:** the file name is hardcoded at *three* call sites, all single-instance:
  `ArenaManager` lines 47/138/234 → `arena-journal.yml`; `LobbyManager` lines 45/130/271 →
  `lobby-journal.yml`. Two matches would share one journal and restore each other's blocks.
* → **Refactor:** inject the `File` (or a name) at construction. The class itself needs almost no
  change; the *call sites* need to pass a per-instance path.

### 2.4 The clone renderer chain — technically excellent, architecturally mis-targeted

`PacketCloneRenderer` is the most sophisticated code in the repo (~1,600 lines): resolves
`DATA_PLAYER_MODE_CUSTOMISATION` **by name** and verifies it is backed by
`EntityDataSerializers.BYTE` before using it, sends movement/equipment/crouch/head/swing packets,
resolves skins through SkinsRestorer with a graceful fallback, and re-syncs layer bits every tick.

Verdict: **keep the renderer; fix its audience.** See §5.2 — this is the single most important
correctness change for multi-match.

---

## 3. The central problem: everything is a process-wide singleton

`MaceRoulettePlugin` holds one of each:

```java
private UIManager ui;
private PlayerStateManager playerStates;
private ItemFactory items;
private ArenaManager arena;
private LobbyManager lobby;
private CloneManager clones;
private MaceManager maceManager;
private MovementFreeze freeze;
private SwapManager swaps;
private EliminationManager eliminations;
private GameManager game;
```

and `GameManager` itself holds one match's worth of mutable state:

```java
private final Set<UUID> queue = new LinkedHashSet<>();
private final Set<BukkitTask> tasks = new LinkedHashSet<>();
private MatchSession session;          // ← exactly one
private int countdownRemaining;
private BukkitTask countdownTask, attackTask;
private long attackDeadlineMillis;
private boolean roundFinalised = true, cleaningUp;
```

`ArenaManager` holds `BlockJournal journal; boolean built; double currentRadius;`.
`LobbyManager` holds `BlockJournal journal; boolean built;`.
`CloneManager` holds `Set<UUID> tracked; Map<UUID,ArmorStand> hitboxes; Map<UUID,Location> mirrors; BukkitTask task;`.
`MaceManager` holds `ItemDisplay centerDisplay; BukkitTask animationTask;`.
`UIManager` holds `BossBar bossBar; String bossBarText;`.

**Every one of these is per-match state living in a process-wide singleton.** This is the whole
problem in one sentence. Two matches would share a session, a queue, a task set, a boss bar, a
journal, a clone map, and a mace display.

### 3.1 Good news: there is no mutable static state

An exhaustive scan for `static` non-final fields found **zero** mutable statics. All 91 `static`
occurrences are `static final` constants or `static` *methods*. This removes the worst class of
cross-match interference (shared global caches, static registries) before we start.

The state is all in *instances* — which means the fix is mechanical and provable: **make one
`MatchInstance` own one of each collaborator**, instead of the plugin owning one of each.

---

## 4. The arena is a single hardcoded coordinate

`ConfigModel` exposes exactly one arena:

```java
public final String arenaWorld;
public final double centerX, centerY, centerZ;
public final double startingRadius, shrinkPerRound, minRadius, spawnInset;
public final int floorThickness, ringEvery, clearAboveHeight;
```

and one lobby:

```java
public final String lobbyWorld;
public final double lobbyX, lobbyY, lobbyZ;
```

Every geometry query in `ArenaManager` (`floorY()`, `isInsideArena`, `isInsideArenaColumns`,
`isBelowVoidThreshold`) and the spawn ring maths read these.

**Implication:** "each match has its own arena location" cannot be expressed today. Either

* (a) each match gets its own **world** and uses the same relative centre, or
* (b) each match gets an **offset** into a shared world.

Option (a) is what the evidence in RESEARCH §6 supports and is what I recommend; it makes the
existing absolute-coordinate code correct *unchanged*, because the centre becomes (0.5, y, 0.5)
inside each instance world. Option (b) requires threading an offset through ten geometry methods and
makes `isInsideArena` ambiguous between matches. ARCHITECTURE §9 evaluates both.

---

## 5. Cross-match interference: the concrete inventory

This is the list requirement E must defeat. Each entry is a real line of code.

### 5.1 Block ownership — journal files collide

`ArenaManager:47,138,234` → `arena-journal.yml`; `LobbyManager:45,130,271` → `lobby-journal.yml`.
Two concurrent matches append to and restore from the **same** file.

Failure mode: match A shrinks its arena, match B is restored, B's `journal.restore()` writes A's
recorded blocks — corrupting A's live arena mid-round. This is a silent, data-destroying bug.

### 5.2 Clone packets are broadcast to the entire server — the big one

`PacketCloneRenderer.sendToAll(Object packet)`:

```java
private void sendToAll(Object packet) {
    for (Player viewer : Bukkit.getOnlinePlayers()) {
        send(viewer, packet);
    }
}
```

Every clone spawn/move/equipment/remove packet goes to **every online player**.

Under two matches this is not merely wasteful — it is *visibly wrong*:

* Players in match B receive `ADD_ENTITY` for match A's clones. Because these are raw NMS packets
  bypassing Bukkit's per-player entity tracking, the client will render them.
* The clone will appear in B's world at A's coordinates. If A and B are in different worlds, the
  client is told to spawn an entity in a world it is not in — at best ignored, at worst a ghost
  entity that never despawns.
* Clone entity IDs are allocated per-renderer sequence; two matches → id collisions in a viewer's
  client.

**Fix:** every packet must go to an explicit *audience* — the match's own viewers — and never to
`Bukkit.getOnlinePlayers()`. `CloneManager.cloneLocations()` and `tracked` are already keyed by
player UUID, which is the right grain; only the send path is wrong.

Note that BedWars1058's answer to a similar problem — hiding players between arenas
(RESEARCH §4.5) — **does not work here at all**, because these are not real entities. This is a
genuine divergence that must be handled in our own code.

### 5.3 Nine global broadcasts

| Location | What |
| --- | --- |
| `GameManager:582` | round-choosing sound → all players |
| `GameManager:703` | round-failed sound → all players |
| `GameManager:738` | arena-shrinking sound → all players |
| `GameManager:787` | **win broadcast + title + sound → all players** |
| `UIManager:50` | `broadcast()` → all players + console |
| `UIManager:58` | `broadcastRaw()` → all players |
| `UIManager:137` | `hideBossBarAll()` → all players |
| `LobbyManager:321` | → all players |
| `PacketCloneRenderer:1575` | clone packets → all players |

With two matches, match A's winner announcement is shouted into match B's chat and title. Every one
of these becomes "send to this match's audience".

### 5.4 One boss bar for the whole server

`UIManager` holds a single Adventure `BossBar` plus its cached text. Match A's countdown and match B's
round would overwrite each other's title and progress, and `hideBossBarAll()` hides the bar for
players in *both* matches.

→ Becomes one `BossBar` per instance, with a per-instance viewer set (the Phase 3 work in this
session already established how subtle the show/update/hide semantics are).

### 5.5 One mace display and one animation task

`MaceManager` holds `ItemDisplay centerDisplay` and `BukkitTask animationTask` — the floating mace
at the arena centre. Two matches → one display, moved between arenas, and one animation task.

### 5.6 One `MovementFreeze`, one `SwapManager`, one `PlayerStateManager`

* `MovementFreeze` is registered as a single `Listener` (`registerEvents(freeze, this)`) and gates
  movement by state. With N matches it must consult the *player's* match, not "the" match.
* `PlayerStateManager` holds `Map<UUID, Snapshot> snapshots` — arguably fine as a global map (a
  player is in at most one match), but its *lifecycle* (restore on elimination/return) must be
  driven per match, or a returning player could have their inventory restored by the wrong instance.
* `SwapManager` holds no state today but is called by `MatchListener`; its `/swap` resolves "the"
  session.

### 5.7 Listeners are registered once, globally

`MaceRoulettePlugin:75–77` registers `MatchListener`, `freeze`, `ConnectionListener` once each.
That is correct and should stay — Bukkit listeners are inherently global. The fix is not one
listener per match; it is that **every handler must resolve the event's player to their match
instance and act only there**, ignoring players in no match.

This is actually an elegant point in our favour: a single listener set + a
`Map<UUID, MatchInstance>` membership index is cheaper and less error-prone than N listeners.

---

## 6. Classification of every component

### 6.1 Reuse without modification

`MatchSession`, `CircleGeometry`, `Vec2`, `BlockPos`, `PlannedBlock`, `SpawnPoint`, `ClonePose`,
`CombatRules`, `StartPolicy`, `StateMachine`, `ArenaPlan` constructors, `Text`, `RayCast`,
`RoundOutcome`, `GetState`/`GameState` enum values (extend, don't replace), `PlayerSkinResolver`,
`MannequinCloneRenderer`, `Reflect`.

### 6.2 Must become match-instance-specific

| Component | Change | Effort |
| --- | --- | --- |
| `GameManager` | split into `MatchInstance` (state) + `MatchEngine` (logic) | **High** |
| `ArenaManager` | instance per match; world + journal injected | Medium |
| `LobbyManager` | instance per match; world + journal injected | Medium |
| `CloneManager` | instance per match; audience-scoped packets | Medium |
| `MaceManager` | instance per match | Low |
| `UIManager` | per-instance boss bar + audience; keep a shared stateless render helper | Medium |
| `BlockJournal` | inject `File` at construction (class body unchanged) | Low |
| `MovementFreeze` | resolve match by player | Low |
| `EliminationManager` | per-instance; emits a "return to pool" event | Medium |
| `SwapManager` | resolve match by player | Low |

### 6.3 Must be refactored

* **`MaceRoulettePlugin`** — currently a service locator holding singletons. Becomes an *application
  root* that owns `MatchRegistry` + shared services (config, messages, items, skins) and no
  per-match state.
* **`ConfigModel`** — one arena/one lobby. Needs an instance template (relative centre, radius) plus
  a global "how many instances at most" and a return destination. Must stay immutable and be
  reloadable.
* **`MatchListener`** — 17 handlers, each currently assuming "the" match. Each needs a
  `matchOf(player)` lookup; the handlers that iterate all players need an audience.
* **`MaceRouletteCommand`** — `/mr join|leave|info|setup` operate on the single queue. Becomes
  network-aware (join pool, leave, info) while admin commands stay global.

### 6.4 Must be replaced or newly written

* `PacketCloneRenderer.sendToAll` → `sendTo(audience, packet)`.
* Anything that calls `Bukkit.getOnlinePlayers()` for game messaging.
* New: `MatchRegistry`, `LobbyAllocator`, `InstanceFactory`, `InstanceWorldProvider`,
  `MatchMembership`, `NpcBinding` (Citizens), `ReturnService` (local teleport / velocity transfer),
  `PostGameMenu` (Play Again / Back to Lobby), `StatsStore`.

### 6.5 No component needs to be deleted
Every existing class has a place in the target design. This is a *reshaping*, not a rewrite — which
is the best possible outcome for preserving a working game.

---

## 7. Existing assumptions that block simultaneous matches

Listed explicitly, because each one is a test case in TEST_PLAN:

1. **One queue, one session.** `GameManager.queue` is the global queue.
2. **One arena centre.** `ConfigModel.centerX/Y/Z`.
3. **One boss bar.** `UIManager.bossBar`.
4. **One journal per system.** Hardcoded `arena-journal.yml` / `lobby-journal.yml`.
5. **Broadcast = all players.** Nine sites (§5.3).
6. **Clone packets = all players.** §5.2.
7. **One mace display.** `MaceManager.centerDisplay`.
8. **State is read from "the" state machine.** `plugin.game().state()` is consulted by listeners
   without asking which match.
9. **`/mr join` means "join the game"**, not "join the pool".
10. **Lobby and arena share a world.** `lobbyWorld` and `arenaWorld` are separate config values, but
    with one of each, so "move from lobby to arena" is a teleport within/between two fixed worlds.
11. **Shutdown assumes one match.** `onDisable → game.shutdown()`.

---

## 8. Reliability debt relevant to the Network

These are pre-existing issues that will be amplified, not caused, by multi-match.

| # | Issue | Evidence | Impact under multi-match |
| --- | --- | --- | --- |
| 1 | `ArenaManager.restore()` can fail mid-way; the journal is the only record | `restore()` returns boolean, callers log | A half-restored arena could be handed to a new match. Needs a `RESETTING → verified → WAITING` gate. |
| 2 | Journal save is not atomic (write then `markSaved`) | `BlockJournal.save()/markSaved()` | Crash mid-save could lose entries → blocks never restored. Needs write-temp-then-rename. |
| 3 | No guard against a player being in two matches | `MatchSession` is looked up globally | Must be structurally impossible: single `Map<UUID, MatchInstance>` membership index. |
| 4 | Task cancellation is per-`GameManager`, not per-match | `Set<BukkitTask> tasks` | A leaked task from a destroyed match would tick forever. Needs cancel-on-destroy + assertion in tests. |
| 5 | `packet` send failures are swallowed at `FINE` | `PacketCloneRenderer.send` catch | Under load we would not notice clone corruption. Needs a counter surfaced in `/mrnetwork status`. |
| 6 | No instance cap | — | A click storm could try to create unbounded worlds. Needs the configurable cap from requirement B. |

---

## 9. Test infrastructure audit

This is strong and must be preserved, because it is what makes the refactor safe.

* **Headless suite** (`src/test/java/dev/maceroulette/test/Tests.java`): 341 checks, runs with
  `./tools/run-tests.sh`, no server, no Bukkit. Covers geometry, combat rules, state machine,
  messages and the Phase-3 capacity-migration rule.
* **Live suites** (`tools/live/*.js`, 17 of them): mineflayer bots against a real Paper 1.21.1,
  decoding actual packets — `fix_queue_counts.js` reads `packet_action_bar` and `packet_boss_bar`;
  `fix_skin_layers.js` asserts on the `DATA_PLAYER_MODE_CUSTOMISATION` byte; `fix_head_swing`,
  `fix_death`, `fix_match`, `fix_swap_lifecycle`, `preserve`, `vanilla` and others.
* **`tools/consistency_check.py`** — fails the build if config/message/permission keys drift.
* **Live rig** at `/tmp/mcrun` (Paper 1.21.1-128, offline-mode, RCON 25575, a probe plugin, and a
  fake SkinsRestorer).

**What this buys us:** the live harness can already observe *exactly* the surfaces multi-match
breaks — clone entity packets, boss bar titles, action bar text, chat. A multi-match isolation test
is therefore an extension of existing tooling, not new tooling. TEST_PLAN is built on that.

**Known flakes (documented, not new):** `fix_death` (load-timing, passes standalone) and
`fix_head_swing` (sky-pitch sampling). Both pass on rerun; neither is caused by this phase.

---

## 10. Build and dependency audit

* `build.sh` compiles with **ECJ 3.37** offline against `libs/*.jar` (paper-api 1.21.4, adventure,
  guava, bungeecord-chat, annotations, examination-api). No network needed. **This is a asset** —
  it means we can keep building during any dependency migration.
* `pom.xml` exists (Maven, `paper-api` `provided`) as the documented normal path.
* **Adding Citizens**: needs `citizensapi` compile-time in `libs/` and `softdepend: [Citizens]` in
  `plugin.yml`. Citizens is OSL-3.0, so shipping the API as `provided` is unproblematic.
  **Do not shade Citizens.**
* **Minecraft version mismatch worth noting:** compile-time API is 1.21.4, runtime verified on
  1.21.1, `api-version: '1.21'`. Compiling against a *newer* API than you run on risks
  `NoSuchMethodError`. The clone renderer avoids this by using reflection (`Reflect`). Any new
  instance/world code must stay on API that exists in 1.21.1, or be reflection-guarded like the
  clone code. Flagged as a real risk in OPEN_DECISIONS #5.

---

## 11. Summary judgement

| Question | Answer |
| --- | --- |
| Is the gameplay engine reusable? | **Yes.** Combat, clones, geometry, mace, elimination logic are sound. |
| Is the *structure* reusable? | **No.** Every subsystem is a singleton; this is the work. |
| Is it a rewrite? | **No.** It is a rescoping: introduce `MatchInstance`, move the singletons into it, replace 9 broadcasts + 1 packet sink with audiences. |
| Biggest single risk | `PacketCloneRenderer` audience scoping — it bypasses Bukkit entity tracking, so no existing Bukkit mechanism helps. |
| Second biggest | Arena world lifecycle (create/teleport/restore/unload) interacting with chunk loading on the main thread. |
| What must not be touched | `MatchSession`, geometry, `CombatRules`, the clone metadata/layer logic, `PlayerSkinResolver`. |
| Test safety net | Excellent: 341 headless + 17 live suites already observe the exact surfaces at risk. |
