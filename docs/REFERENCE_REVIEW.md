# BedWars1058 reference review and Mace Roulette mapping

**Research date:** 2026-12-13. **Reference source pinned:** `andrei1058/BedWars1058` `master` at `ef1d19c4d5d4e8d01b135b645cb5d58f183b341d`; **proxy source pinned:** `andrei1058/BedWarsProxy` `development` at `00921189625c6a63b2c679bea3352095c212b8e4`. Both repositories declare GPL-3.0. The archives were inspected locally; this review describes architecture and behavior, not code reuse. No BedWars gameplay or assets are included in Mace Roulette.

## Scope of the source review

The BedWars1058 checkout was inspected beyond its README:

- Root `README.md`, `CHANGELOG`, `CONTRIBUTING.md`, `LICENSE`, Maven module manifests, GitHub workflows and the shipped `plugin.yml`.
- The API, main plugin lifecycle and `configuration/MainConfig` defaults.
- Arena/runtime/state (`arena/Arena`, `ArenaManager`, `SetupSession`, `ReJoin`, task and spectator packages), arena reset adapters and the arena event/listener packages.
- Main command registration, public join/leave/list/start/GUI commands, setup commands (`SetupArena`, `Build`, `CloneArena`, `SetLobby`, `ArenaList`, `EnableArena`, `DisableArena`, `Reload`), tab completion and permission checks.
- Arena selector GUI and click listener, Citizens integration (`JoinNPC`, `CitizensListener`, NPC setup command), join listeners for shared/multi-arena/Bungee flows, player state/inventory management, scoreboards, and optional hooks.
- BedWarsProxy plugin/API, its arena cache and selector GUI, proxy command/NPC paths, login preload/rejoin handling, raw socket messages, and the actual BungeeCord `Connect` handoff.

The source archive has no bundled end-user documentation tree or default YAML configuration file beyond `plugin.yml`; most configuration is materialized from Java configuration classes. README links to the separately hosted Wiki/add-on documentation. This repository review therefore distinguishes what was verified in source from external Wiki claims.

## BedWars1058 architecture findings

### Runtime and scaling

- `BedWars` composes lifecycle services and registers the command/listener/integration graph. `Arena` is the owning runtime object: state, per-arena players, team and round services, tasks, spectator behavior and settings attach to an arena rather than a single process-wide match field.
- `ArenaManager` owns a collection of arena objects and allocates a generated ID to each runtime. In BUNGEE autoscale mode, `AutoscaleListener` reacts to an arena entering `playing`; `Arena.canAutoScale(...)` checks whether an eligible waiting/starting arena remains and whether the cap permits another.
- The implementation can host several arenas in one server process. Its world/map copies and reset adapters provide match isolation; this is not one JVM per arena.
- Admission is checked against current arena status and capacity. Proxy selection uses a cached list and a comparator that favors population/capacity; the source option to randomize is explicit. This repository's requested deterministic lowest eligible ID is a deliberate product-policy difference, not an accidental claim about BedWars's comparator.
- The normal lifecycle distinguishes waiting, starting, playing and restarting. A restarting arena is not a join target. Map reset is owned by the arena/reset adapter before the arena returns to availability.

### Command and setup experience

- `MainCommand` registers regular and sensitive subcommands and enforces permissions centrally. Public entry includes join, leave, list, GUI, start, stats, language and spectator-related commands. Sensitive operations cover arena creation, clone/delete/enable/disable, groups, build/setup, lobby and reload. Setup subcommands record named locations and settings instead of expecting owners to edit source.
- `SetupArena`, `SetLobby`, `ArenaList` and the individual setup commands are concrete operations against arena configuration; the command tree is not just a help-text façade.
- `plugin.yml` marks optional integrations as soft dependencies. Core startup does not require Citizens or an external proxy companion in every mode.

### Selector, NPC and player UX

- `ArenaGUI` creates a configurable selector inventory. `ArenaSelectorListener` cancels inventory movement, identifies the selected target, rechecks live arena state/capacity at click time, and then performs the join/spectate operation. The GUI is therefore a view over live arena state, not an admission authority.
- `JoinNPC` persists Citizens NPC IDs in configuration and maps an interaction to a group. `CitizensListener` validates the Citizens NPC and routes the click. Citizens support is optional and setup is exposed as a command.
- Join listeners are separated by deployment mode (`JoinListenerShared`, `JoinListenerMultiArena`, `JoinListenerBungee`, legacy Bungee). They handle join state, rejoin/spectator paths and player setup without making every mode use the same network mechanism.
- Player reset/state logic gives the arena a clear ownership point for inventory/game-mode restoration. Rejoin is time-limited and checks arena state and eligibility; it does not rejoin into a resetting arena.

### Integrations and security boundary

- `BedWars.onEnable` registers outgoing Bungee messaging. The backend handoff uses the ordinary player-carried `BungeeCord:Connect` subchannel.
- BedWarsProxy is a separate plugin, not a core BedWars1058 module. Its inspected implementation starts a raw TCP `ServerSocket` (default port 2019), receives JSON state/preload messages and caches arenas. The source inspected did not show an authentication handshake for that socket. Mace Roulette deliberately does **not** reproduce this control plane or trust inbound client/proxy plugin messages.
- The proxy-side add-on is only useful for an operator choosing that product topology. Mace Roulette's standalone install must work without Velocity, a proxy add-on, extra ports, or secrets.

## Mace Roulette design decisions

> **Current-branch correction (2026-12-13):** Earlier audit rows below captured an implementation plan that has since been superseded. Mace Roulette now uses eight independent manual slots and a plugin-managed native NPC. It does not use Citizens or automatic coordinate offsets. The current active validation status is in [`TESTING.md`](TESTING.md).

```text
One Paper JVM / one MaceRoulettePlugin
┌────────────────────────────────────────────────────────────────┐
│ MatchRegistry: UUID → configured/generated manual ArenaSlot      │
│  ├─ #1..#8 MatchInstance ─ independent game/session/journals      │
│  ├─ no offset allocation; only manually configured slots          │
│  └─ Quick Join/selector filter ready, loaded, available slots     │
│                                                                    │
│ Single Bukkit listener set resolves the player's owning instance │
│ Unowned world-protection checks scan configured match regions     │
│ Native NPC hitbox/model → shared selector; no inbound network API  │
└────────────────────────────────────────────────────────────────┘
```

The current branch persists up to eight `ArenaSlot` records. Operators manually set each center and waiting location, then explicitly generate it; there are no coordinate offsets, auto-generated slots, world moves, or structure relocation. Legacy primary coordinates migrate to slot 1 only and remain ungenerated. Per-slot journals and waiting locations are independent. `MatchAllocationPolicy` chooses only existing ready/loaded slots by ID, excluding the previous slot for Play Again when another is eligible. A runtime remains non-allocatable through RESETTING and COMPLETE until cleanup and the next-turn barrier finish.

The existing Mace Roulette combat engine remains the game: 4–8 actual players, mirrored clones, one assassin/mace attempt, shrinking circular arena, swap, spectators and state restoration. No BedWars beds, generators, teams or shop systems are imported.

## Feature mapping at the current source branch

| Concern | BedWars1058 pattern | Mace Roulette implementation in progress | Verified status / remaining gap |
|---|---|---|---|
| Runtime ownership | One arena object per match | `MatchInstance` owns game, UI, player snapshots, item factory, arena/lobby, clones, mace, freeze, swaps and eliminations | Compiles; automated policy tests pass; live event audit still required |
| Allocation | State/capacity-aware arena selector/autoscale | `MatchRegistry` + `MatchAllocationPolicy` across manually configured ready slots | Headless policy and slot tests; current edits need disposable Paper validation |
| Countdown | Per-arena | Independent `GameManager`, queue accepts in WAITING/COUNTDOWN | Existing game logic; live multi-match validation pending |
| Reset isolation | Per-arena world reset adapter | Offset areas + journal per runtime; retry barrier and startup stale-journal recovery | Pure game tests do not prove Bukkit/world restoration; Paper test pending |
| Global events | Mode-specific join listeners and arena ownership | Single global listener routes by player UUID; cross-match damage is rejected; region protection checks all instances | Source audit pass is partial; all Bukkit event paths need integration verification |
| Fake clone packets | Server/client-specific arena rendering | Packet renderer now filters by match participant audience; mannequin entities are hidden from non-members | Compile verified; multi-viewer packet assertions pending |
| Selector GUI | Configurable live arena selector | Live selector plus Quick Join; only configured/generated/loaded/available slots are listed | Headless policy tests; real Paper validation NOT RUN for current edits |
| NPC | Optional Citizens command and listener | Persistent plugin-owned native player model with Bukkit Interaction hitbox; no Citizens dependency | Unit validation added; Paper packet runtime test NOT RUN |
| Lobby | Configurable lobby, join items and status | Independent per-slot waiting area; central hub is separate; compass fixed/protected at inventory index 0 | Headless slot/config tests; Paper inventory-event validation NOT RUN for current edits |
| Rejoin | Time-limited arena membership and state checks | Match UUID membership routes disconnect/rejoin; player snapshots are per instance | Core logic exists; reconnect live test pending |
| Post-match | Return/rejoin/spectator actions | `/mr lobby`, `/mr playagain`, selector allocation; remembers source ID | Commands implemented; full UX and transfer path are not live-tested |
| Networking | Optional mode-specific proxy companion | Standalone is default; outbound standard Connect only when configured; no custom listener/secret/port | Security rationale documented; optional Velocity transfer not integration-tested |

## License and implementation boundary

BedWars1058 and BedWarsProxy declare GPL-3.0. This work used their source to study product behavior and separation of responsibilities. No source, assets, strings, or code snippets have been copied into Mace Roulette. Any future source reuse would require a deliberate GPL compatibility and distribution review before merging; independent implementation remains the chosen path.

## Pinned source file references

- [BedWars1058 README](https://github.com/andrei1058/BedWars1058/blob/ef1d19c4d5d4e8d01b135b645cb5d58f183b341d/README.md)
- [Main plugin lifecycle](https://github.com/andrei1058/BedWars1058/blob/ef1d19c4d5d4e8d01b135b645cb5d58f183b341d/bedwars-plugin/src/main/java/com/andrei1058/bedwars/BedWars.java)
- [Arena runtime](https://github.com/andrei1058/BedWars1058/blob/ef1d19c4d5d4e8d01b135b645cb5d58f183b341d/bedwars-plugin/src/main/java/com/andrei1058/bedwars/arena/Arena.java)
- [Arena manager](https://github.com/andrei1058/BedWars1058/blob/ef1d19c4d5d4e8d01b135b645cb5d58f183b341d/bedwars-plugin/src/main/java/com/andrei1058/bedwars/arena/ArenaManager.java)
- [Autoscale listener](https://github.com/andrei1058/BedWars1058/blob/ef1d19c4d5d4e8d01b135b645cb5d58f183b341d/bedwars-plugin/src/main/java/com/andrei1058/bedwars/listeners/AutoscaleListener.java)
- [Command registry](https://github.com/andrei1058/BedWars1058/blob/ef1d19c4d5d4e8d01b135b645cb5d58f183b341d/bedwars-plugin/src/main/java/com/andrei1058/bedwars/commands/bedwars/MainCommand.java)
- [GUI command](https://github.com/andrei1058/BedWars1058/blob/ef1d19c4d5d4e8d01b135b645cb5d58f183b341d/bedwars-plugin/src/main/java/com/andrei1058/bedwars/commands/bedwars/subcmds/regular/CmdGUI.java)
- [Citizens join NPC](https://github.com/andrei1058/BedWars1058/blob/ef1d19c4d5d4e8d01b135b645cb5d58f183b341d/bedwars-plugin/src/main/java/com/andrei1058/bedwars/support/citizens/JoinNPC.java)
- [BedWarsProxy socket listener](https://github.com/andrei1058/BedWarsProxy/blob/00921189625c6a63b2c679bea3352095c212b8e4/proxy-plugin/src/main/java/com/andrei1058/bedwars/proxy/socketmanager/ServerSocketTask.java)
