# Mace Roulette Network — Phase 2.1 Discovery Gap Closure

**Date:** 2026-12-08 (UTC)<br>
**Status:** Authoritative discovery addendum; documentation-only. No implementation, runtime/config/dependency/plugin-metadata/JAR change, build, test, experiment, packet capture, fault injection, benchmark, server/proxy launch, production access, or deployment is authorized or claimed.<br>
**Authority:** Read with [`PHASE2_DISCOVERY_SPECIFICATION.md`](PHASE2_DISCOVERY_SPECIFICATION.md). This addendum takes precedence where it explicitly corrects or sharpens that specification; it does not replace it or amend Phase 1.5, 1.6, or 1.7 history.<br>
**Topology:** The approved Option B topology and every fixed player-facing rule below remain unchanged.

> **Phase 1.7 authority remains in force:** “CONDITIONALLY ACCEPTED — SPECIFIC GATES REQUIRED.” This addendum closes discovery-documentation gaps only. It does not close implementation/release gates or authorize implementation.

## 1. Executive disposition

The Phase 2 discovery specification correctly preserved the topology and most behavioral invariants, but left several gaps at recommendation level and understated some evidence boundaries. This addendum makes the following distinctions explicit:

1. **No pre-transfer reservation control plane has been established.** The inspected Velocity v4.3.1 implementation of `RegisteredServer.sendPluginMessage` iterates players connected to that registered backend and returns `false` if none can carry the message. Its backend connection write result is not an application acknowledgement. A request/reply route for a backend with no connected player is not demonstrated. Pre-transfer reservation remains a hard design gate; do not silently replace it with optimistic transfer or introduce another service.
2. **Synthetic entity ID safety remains unproved against real IDs, clients, and reuse.** Paper's versioned patch exposes an entity-ID counter increment operation; that fact is not a reserved fake-ID range or collision proof. The versioned 1.21.4 protocol dataset describes an entity-spawn packet with an integer entity ID and UUID, but is not authoritative implementation evidence for client merge, visibility, remove processing, or safe reuse. No range, negative-ID convention, reflection, or reuse policy is selected.
3. **Player-state capture is a finite field list, not “exact” whole-player restoration.** The current snapshot fields and omissions are enumerated below. The snapshot is memory-only; `restore()` removes it before applying state and ignores teleport success. UUID/request idempotency alone also does not prevent a stale checkpoint overwriting newer legitimate state. A generation/lease or equivalent stale-write fence and the actual playerdata authority remain unresolved.
4. **A complete code-derived resource inventory is now tabulated, but verification coverage is still incomplete.** Resource ownership, current cleanup path, observable result, and quarantine trigger are distinguished. This is an audit of inspected sources, not proof every runtime path or third-party resource has been found. `READY` remains blocked on unknown results.
5. **Initial crash policy is recommended as abort, not resume.** This is a recommendation pending owner approval, not an established product decision. The initial design should not resume a live match after abrupt backend loss. A world may be recovered only behind the recovery barrier; ambiguous players, transfer records, or resources remain unknown/quarantined. Player recovery needs a separate owner policy because current snapshots are volatile.
6. **Record ownership is role-separated, but there is no selected durable store or atomic cross-role transaction.** Backend owns authoritative match membership/capacity; Velocity owns transport correlation only; each Paper server owns its own local checkpoint and restore outcome. Reconciliation must query authoritative owners and preserve `UNKNOWN`; it cannot create missing proof or infer success from a disconnect, timeout, or send result.
7. **The immutable evidence ledger, Phase 1.7 E1–E8 mapping, risk traceability, owner decisions, and gates are explicit.** No listed future experiment ran. No unresolved High risk is marked closed by a proposed test.

## 2. Fixed requirements and evidence vocabulary

### 2.1 Fixed requirements — not reopened

- Existing configurable **Hub or Minigames Paper frontend with Citizens NPC → Velocity → exactly one dedicated Mace Roulette Paper backend JVM**. Every match is an isolated logical instance in that JVM. Never create per-match processes, containers, allocations, servers, or hosting units.
- Frontend owns NPC ID/UUID binding and entry intent only. Backend alone owns matchmaking, reservation/admission, instances, members, worlds, spectators, restoration, and cleanup. Velocity coordinates transport only. Active matches must not depend on frontend availability.
- Persist/validate Citizens numeric NPC ID **and UUID**; a name is not identity. Select the lowest numeric eligible instance ID, not the least-populated/random target.
- Four admitted players minimum; eight maximum. Start countdown only after four successful admissions. A late admission does not reset the deadline. Falling below four cancels; recrossing begins a fresh countdown. The ninth player is rejected from a full instance. Every count is committed admitted `n/8`; reservations consume capacity but are neither membership nor displayed occupancy.
- Play Again excludes the source match. If no alternate capacity exists, the player stays a clearly informed, non-playing spectator. Transport success is not frontend application-level return success. Uncertain ownership, restoration, or cleanup quarantines.
- Historical Phase 1.5, 1.6, and 1.7 documents remain unchanged. Existing legacy journals are not trusted as automatic recovery authority. No runtime implementation is authorized by this document.

### 2.2 Evidence labels

Apply these labels to design claims throughout this addendum:

- **[SOURCE FACT]** Directly visible in the identified repository source at the captured HEAD; not a live result.
- **[VERSIONED API/SOURCE FACT]** Present in the immutable external source/API reference cited; limited to that revision and contract.
- **[HISTORICAL CLAIM]** Earlier repository documentation reports it; not independently reproduced here.
- **[INFERENCE]** Consequence derived from source/API facts; not an observed run.
- **[CANDIDATE]** A possible mechanism needing selection and proof; not approved or implemented.
- **[RECOMMENDATION]** Preferred future policy; not an owner decision.
- **[OWNER DECISION REQUIRED]** Product/operator choice, not answerable from source.
- **[UNRESOLVED]** Required evidence or decision is absent; default to unavailable/unknown, not success.
- **[FUTURE EXPERIMENT]** A falsifiable proposed experiment only; none is represented as performed.

A method call, API Boolean, packet enqueue, file save call, world save call, player quit/join, or exception-free cleanup does not establish client processing, durable storage, application-level admission, exact restoration, or a complete resource baseline unless an identified contract says so.

## 3. Control plane: alternatives, limits, and failure paths

### 3.1 Current exact-version evidence

**[VERSIONED SOURCE FACT]** At Velocity commit `300f5d0823691c8c8bace0c91714c63ab52e0b77`, `VelocityRegisteredServer.sendPluginMessage` searches the registered server's connected players, uses a connected `VelocityServerConnection`, and returns `false` when it finds no usable player connection. That establishes a constraint for this implementation path: a playerless backend reply route cannot be assumed from `RegisteredServer.sendPluginMessage` alone.

**[VERSIONED SOURCE FACT]** `VelocityServerConnection.sendPluginMessage` constructs a plugin-message packet, writes it to the backend connection, and returns `true` after the write call. This says the proxy path wrote/accepted the message; it does not show that the backend plugin parsed or committed it. `ConnectionRequestBuilder` exposes an asynchronous result/status for connecting a player. That is transport state, not the target plugin's application result.

**Correction to Phase 2 §4.2/§5.2:** the earlier text described `RegisteredServer` messaging as a candidate worth investigating and warned of missing reply support. The exact implementation lookup now narrows the warning: when the backend has zero connected players, the proxy's registered-server send implementation shown above returns false. Do not design a pre-transfer request/ack round trip around this API without proving an independently available response channel. This is an evidence refinement, not evidence that all Velocity versions or all transports behave identically.

### 3.2 Candidate paths, none selected

| Path | What it could offer | Missing proof / gate |
|---|---|---|
| Proxy → registered backend plugin-message send | Proxy may send through a connected backend player if one exists. | No entrant is on target before the grant; no playerless backend return path is shown. Need exact request and response path, source authentication, correlation, durability, reconnect/restart behavior, and zero-player test. A `true` send is not a backend grant. **Not established as viable for the required transaction.** |
| Entrant-carried/player connection messaging | Once routed, a player connection can carry context between proxy and a backend. | It is too late to prove a seat was reserved *before* moving the entrant unless a separate prior mechanism exists. Must define player disconnect, client-originated spoof/replay, and failed route outcomes. Cannot be described as pre-transfer grant absent full proof. |
| Another already-connected backend player as carrier | Could make the proxy API's player-carried path available under some conditions. | Availability is incidental and disappears at zero backend players; it does not define a reliable service channel, durability, authorization, or response correlation. Not a safe assumed mechanism. |
| Optimistic transfer, then backend admission | May permit a player-carried context after connection. | This changes the required order and creates a separate return/staging saga; it is not pre-transfer reservation. **Owner approval and a complete alternative design are required. Do not silently substitute.** |
| Independent socket, SQL/Redis/store, broker, poller, extra plugin/artifact, or port | Could provide another control channel/store. | Adds services, dependencies, artifacts, ports, operations, trust, and failure modes not in the fixed design. **Owner approval required before even selecting it.** None is approved or assumed. |

### 3.3 Required transaction and failure handling

The logical admission remains: trusted entry intent → backend-authoritative reservation grant/reject → only then proxy connection attempt → backend arrival-context validation → safe backend teleport → fresh token/readiness/UUID check → admitted commit. This is a target ordering, not a demonstrated protocol.

| Failure point | Required truth / safe action | Forbidden inference |
|---|---|---|
| Intent never reaches backend | No reservation and no admission; report failure or leave source player unchanged. | Proxy selects an instance or invents a grant. |
| Proxy send returns false | No grant is established; handle as unavailable/failed unless the backend ledger independently proves a correlated prior result. | Treat false/timeout as automatic release if backend may have recorded a request. |
| Proxy send returns true, no backend app result | `UNKNOWN` until queried from the backend authority; do not connect as granted and do not count occupancy. | Treat `true` as grant or durable delivery. |
| Backend grant recorded, reply lost | Backend reservation may exist; reconcile by request UUID/generation with backend. Do not issue a second reservation blindly. | Infer rejection and create a duplicate, or infer success and route. |
| Grant received, route fails/cancels | Keep pending transaction until backend release/expiry is confirmed; preserve player safe at source. | Release based only on Velocity connection failure without backend-side state transition. |
| Target arrival without current context/token | Hold safely for bounded validation, reject admission, reconcile, and route per approved fallback; no committed membership. | Admit based on server arrival alone. |
| Safe teleport fails or is cancelled | No admission commit; keep source/target ownership explicit and release or quarantine reservation according to authoritative result. | Count a player before successful safe placement. |
| Arrival/commit acknowledgement lost | Query backend authoritative membership by request/player/generation; keep `UNKNOWN` while unavailable. | Treat timeout or quit event as proof of rollback/commit. |
| Proxy restarts after grant | Reconstruct correlation only from authoritative records; otherwise backend lease is unknown and must be reconciled before expiry/duplicate action. | Rebuild route from transient memory that no longer exists. |
| Backend restarts | New process generation invalidates assumptions about volatile grants; reconcile durable records before readiness. | Resume an old grant or live game from a process-local map. |
| Frontend unavailable during active match | Backend gameplay continues; entry/return that needs the frontend can fail or remain pending truthfully. | Pause active matches because frontend is absent, or claim return success. |

**Gate CP-1:** No implementation of pre-transfer reservation until an owner-approved transport or service has a demonstrated request-and-application-ack round trip with zero backend players, dropped/duplicate replies, restart, and authentication tests. If unavailable, return to the owner for an explicit architecture/product decision. No experiment is authorized here.

## 4. Fake entity IDs, fake player profiles, and viewer audiences

### 4.1 Source and protocol facts; limits

- **[SOURCE FACT]** `PacketCloneRenderer` initializes `nextEntityId` to `2_000_000` per renderer and increments locally when creating a clone. Each renderer instance therefore starts in the same integer range. It also creates a random profile UUID adjusted to match owner parity; it does not reuse the owner's UUID. This is current source behavior, not a target multi-instance allocator.
- **[SOURCE FACT]** Packet sends use `sendToAll()`, iterating online backend players for profile, spawn/update, metadata, movement/equipment/animation, and removal paths. `CloneManager` separately owns per-manager tracked UUIDs, hitbox ArmorStands, mirror locations, and a tick task. These are independent match surfaces that a future instance design must scope.
- **[VERSIONED SOURCE FACT]** Paper 1.21.4 patch at commit `0767902699165a1cdb1977f555acbd8245de7c47` exposes `Entity.nextEntityId()` as `ENTITY_COUNTER.incrementAndGet()`. This establishes that a Paper counter API exists in that patch; it does **not** establish a safe synthetic range, a way to reserve IDs, collision avoidance for plugin-chosen integers, exhaustion semantics, or client reuse safety.
- **[VERSIONED DATA FACT, LIMITED]** PrismarineJS `minecraft-data` 1.21.4 protocol data identifies `ClientboundAddEntityPacket` fields including `entityId` (varint) and `objectUUID` (UUID). It is a versioned protocol-data description, not authoritative Mojang client source and not proof of client profile/entity merge behavior or packet processing order.
- **[UNRESOLVED]** No authoritative exact 1.21.4 client implementation source was established in this discovery. No ID collision, client ghost, or visual outcome was observed. Do not assert negative IDs are reserved/safe, that a positive range is disjoint from native IDs, or that sending `remove` means the client processed it.

### 4.2 Required distinctions

- A **profile UUID** identifies the synthetic player profile; an **entity ID** addresses a client-side entity instance in packets. They are different namespaces and lifecycles. A clone profile UUID must remain distinct from the owner's UUID to avoid client profile conflation; exact profile properties/refresh/removal behavior still requires exact-version/client evidence.
- A **viewer** is a client currently entitled to see a particular match/clone, not every player connected to the backend. For each fake clone, track intended viewers separately from recipients to whom profile-add and entity-spawn were actually issued (where the send path makes that observable). Track profile actions and entity actions independently; partial sends can leave partial client state.
- Viewer membership can change due to instance join/leave, transfer, disconnect, rejoin, visibility, elimination, and match teardown. Each transition must reconcile profile and entity state with the old and new audiences. A match change must not inherit the old instance's viewer ledger.
- Real Paper entities and fake entities can coexist in one client ID space. A backend-wide fake-only allocator prevents duplicate IDs among plugin allocations but does not prove collision freedom against native entity allocation. Distinct worlds do not prove distinct client ID spaces or prevent global packet leakage.

### 4.3 Target ledger and unresolved safety rule

**[RECOMMENDATION]** Model the lifecycle with at least `ALLOCATED → PROFILE_SENT(viewer set) → ENTITY_SPAWN_SENT(viewer set) → UPDATING → REMOVE_SENT(per viewer) → QUIESCENCE/RETIRED`. Preserve recipient-level partial outcomes; failure to observe delivery is `UNKNOWN`. Never reuse an ID merely because an in-memory map was cleared. Keep/quarantine IDs when removal or recipient state is uncertain. A session-bound no-reuse policy and exhaustion response is a candidate, not a proven safety strategy.

**[OWNER DECISION REQUIRED]** If exact-version/client evidence cannot establish an acceptable collision and safe-retirement strategy, choose whether fake-player clones are unsupported in network mode or approve a different renderer/product behavior. No alternative is selected.

**Required future evidence (not run):** exact server/client builds; simultaneous instances; per-recipient captures of profile add/refresh/remove, spawn, metadata, movement, equipment, animation and entity removal; viewer transfer/disconnect/reconnect; server entity creation during fake IDs; exhaustion and retirement; then a separate human-client check for ghosts/appearance. Packet capture is not visual proof.

## 5. Complete inspected player-state property and transaction model

### 5.1 Current snapshot inventory — repository fact

`PlayerStateManager.Snapshot` captures the following values in a per-process `Map<UUID, Snapshot>`:

| Property group | Captured value(s) |
|---|---|
| Identity/context | UUID is the map key; Bukkit `GameMode`; cloned Bukkit `Location` including its server-local `World` reference. |
| Inventory | `PlayerInventory.getContents()` cloned slot-by-slot; armor contents cloned; off-hand item cloned separately. No separately named cursor item field in this snapshot. |
| Vitals/progression | Health, food level, saturation, level, exp. |
| Effects/movement | Active potion-effect collection; allow-flight, flying, walk speed, fly speed; glowing; fire ticks. |

`enterMatchState()` mutates game mode, flight, fire/fall state, inventory, health, hunger/saturation, XP, glowing, active effects, walk/fly speed. The inspected method does not establish that every other server/plugin field is changed or restored. Elimination and movement-freeze paths also mutate health, food, effects, game mode, speeds, sprint/flying, fall distance, velocity, freeze anchors and expected teleports; those operational maps are not part of the snapshot record.

### 5.2 Current transaction defects and limits

**[SOURCE FACT]** `restore(Player)` removes the snapshot from the map at method entry. It then applies mutations, conditionally teleports to the saved local location, ignores the teleport Boolean, sets flying and updates inventory, and returns `true` even though the method does not independently verify every applied field. An exception partway through after map removal can leave no in-memory retry record. Captured `Location` is tied to the source server's world; it must never be passed as a cross-server destination.

**[SOURCE FACT]** Snapshots are not persisted by `PlayerStateManager`, and `forget()/forgetAll()` delete them. Abrupt process loss removes this record. The plugin's active match/session/task state is also largely process-local.

**[INFERENCE]** Request UUID/idempotency prevents repeating the same identified transaction only if its durable decision record exists; by itself it cannot stop a stale checkpoint from overwriting newer player data after reconnect, another transfer, inventory synchronization, or legitimate play.

### 5.3 Required proposed property/ownership contract

The following is a field-policy template for owner review; it does not claim every field will be supported:

| Candidate field or state | Default treatment until approved |
|---|---|
| Storage, armor, offhand and cursor | Define exact slot coverage and item serialization; preserve checkpoint until field-level outcome is verified. Cursor is not currently in `Snapshot`; do not claim it is captured. Decide how plugin-owned inventory data and shared inventory plugins interact. |
| Game mode, health/max-health attributes, food, saturation, level, exp | Define write order, max-health changes, health clamping, and verification; current restore clamps health to `[1, current max]`, so it is not byte-for-byte original-state restore. |
| Potion effects, flight flags/speeds, glowing, fire/fall, velocity/sprint | Explicit include/exclude policy. Several are mutated by match/round/freeze paths but not all are captured by `Snapshot`. |
| Location, world, vehicle/passengers | Local location can only be restored by its owning Paper server after that world is verified. No source server `Location` crosses Velocity. Vehicle/passenger support is unresolved and not in the current snapshot. |
| Ender chest, attributes, scoreboard/team, permissions, statistics/advancements, PDC/plugin state, economy, external inventory/plugin data | Not represented by the current `Snapshot`; either separately own/restore and test, or explicitly exclude. Never promise “exact player restore” for excluded fields. |
| Offline player / abrupt server loss | No current live Bukkit `Player` apply path or durable snapshot guarantee. Owner must choose manual recovery, separately authorized persistence/recovery, or accepted loss policy. |

### 5.4 Proposed transaction and stale-write fence

**[RECOMMENDATION]** Each server-local checkpoint has owner server identity, player UUID, request ID, match generation, schema, source/destination role, captured field-set version, monotonic player-state epoch or equivalent compare-before-apply fence, creation time, and explicit lifecycle `CAPTURED → RESTORE_PENDING → APPLYING(step results) → VERIFIED → RETIRED`. A single active restore lease per UUID prevents two role owners applying the same generation concurrently. Checkpoint retirement follows verified field outcomes and destination application acknowledgement, not the first API call.

**[UNRESOLVED]** No epoch store, durable record store, atomic compare-and-set, shared playerdata authority, save ordering, or plugin list is selected. The specific mechanism requires owner approval. A timeout, player quit, reconnect, stale callback, or missing ACK leaves `UNKNOWN`; only the record owner may confirm or transition its record. If newer legitimate state has appeared, stop and escalate conflict rather than overwriting it with an older snapshot.

**[OWNER DECISION REQUIRED]** Identify isolated vs synchronized playerdata, inventory/economy plugins and exact configurations; select which system is authoritative for each field, supported return behavior after crashes, retention/privacy policy, and operator resolution for conflicts.

## 6. Code-derived resource and cleanup inventory

This table is the complete inventory of the concrete plugin-owned resources identified in the listed, targeted source inspection, plus explicit adjacent resource classes required by the network design. It is **not** a claim of exhaustive runtime/plugin ecosystem discovery. The owner must extend it for deployed plugins and any future managers before declaring `READY`.

| Resource / ownership | Inspected source and current behavior | Cleanup/observable postcondition required in target | Unknown/failure outcome |
|---|---|---|---|
| Match/session, queue, participant/alive/eliminated state, countdown/round timers | `GameManager`, `MatchSession`; global singleton state, Bukkit tasks and callbacks; `cleanupAndReset`, `restoreParticipants`, `shutdown`, join/quit handlers. | Per-instance membership equals committed ledger; all timer/callback generations invalidated; no late callback can mutate reset instance; record each player restore result. | Retain unresolved member/task/restore dependency; quarantine and prohibit `READY`. |
| Global plugin safety task | `MaceRoulettePlugin.onEnable()` schedules periodic `game.tick()`/`freeze.verify()` without retaining the returned `BukkitTask` in a field. | Future per-instance or plugin-lifetime task ownership, cancellation and callback quiescence must be explicit and observable. | No assumption that empty manager task sets include this global task or in-flight callbacks. |
| Arena world, lobby world, blocks and chunks | `ArenaManager`, `LobbyManager`; configured worlds/locations, generated arena/lobby blocks, chunk loads/preparation, world ownership and spawn destinations. | Record world UUID, canonical path, owner marker, bounds/chunks/tickets, safe baseline, load/unload result and no players/viewers before release. | Name match alone is not identity; missing world/chunk/path ambiguity quarantines. |
| Block journal and preimage | `BlockJournal`: YAML `format: 1`, count/list strings `world;x;y;z;blockdata`, direct YAML save; malformed entries may be skipped; restore skips missing world/invalid data then clears in-memory entries. | New format must preflight all entries and identity before writes; retain immutable generation until every block/tile and durability postcondition verified. Legacy remains manual-only. | Preserve bytes and quarantine on malformed, incomplete, failed write, restore or uncertain durability. Never auto-clear legacy evidence. |
| Sign/tile state | `LobbyManager` places/configures signs; journal records `BlockData` string, not complete tile payload. | Explicit tile-state serializer/restore proof or exclude tile entities from managed scope; verify content and baseline. | Unknown tile data blocks `READY`; no claim BlockData restores sign text or inventories. |
| Real clone hitboxes and persistent tags | `CloneManager`: ArmorStand hitboxes, PDC `clone_hitbox`, UUID owner, tracked set/map; removal methods. | Enumerate live per-instance hitboxes by owner and UUID; remove and verify absent; clear tracked/mirror indexes only after outcome. | Invalid/missing owner tag or failed removal means residual/quarantine. |
| Fake player profiles and entity packet IDs | `PacketCloneRenderer`: clone profile UUID, entity ID, reflective NMS packet support, renderer-local counter; global send helper; renderer cleanup catches/logs failures. | Backend-scoped allocation plus per-profile/per-entity/per-viewer lifecycle ledger and safe retirement proof. | Unknown recipient/remove state retains ID and blocks resource reuse. |
| Clone mirror locations and update task | `CloneManager`: tracked UUIDs, mirror locations, renderer state, periodic BukkitTask, skin re-check and hitbox updates. | Stop update task, invalidate generation, reconcile profiles/entities/viewers and remove hitboxes before baseline. | Any task or callback uncertainty quarantines. |
| Decorative mace `ItemDisplay` entities | `MaceManager`: center and animation displays, UUID set, display references; periodic idle/animation tasks, particles/sounds, callback on completion. | Cancel tasks and callbacks, remove each exact entity, verify absent, ensure target player callback has terminal state. | Missing entity lookup, callback in flight, or uncertain removal blocks `READY`. |
| Player items, inventory contents and PDC tags | `ItemFactory`: game-item marker/kind keys (mace, wind charge, swap, compass); purge iterates inventory, armor, offhand, cursor. `PlayerStateManager` separately snapshots selected inventory fields. | Track game-issued item provenance and reconcile each online player's supported slots; never purge a legitimate non-game item; restore owner checkpoint only under its lease. | Offline player or ambiguous shared inventory state requires pending/manual decision; no false cleanup. |
| Player snapshots and match-state flags | `PlayerStateManager`; current memory-only snapshot fields; mutation helpers in `GameManager`, `EliminationManager`, `MovementFreeze`. | Field-level restore results and owner/generation fence; verify any affected mode/effects/flight/speeds/vitals/inventory/location. | Any field, teleport, or ownership result unknown keeps checkpoint and player state pending. |
| Movement freeze bookkeeping | `MovementFreeze`: frozen UUID set, saved speeds, anchors, expected teleports; listener and periodic verify; velocity/fall/sprint/flying changes. | Remove all per-instance freeze state, restore player-specific speeds on owning server, verify not frozen, invalidate delayed teleports. | Offline/unknown player remains a restore dependency; instance cannot claim complete cleanup. |
| Swap/match effects and world outputs | `SwapManager`, `MaceManager`, `UIManager`, `GameManager`: sounds, particles, titles, chat, action bars, bossbar, interactions; some loops select all online players. | Route each output by an explicit instance audience; cancel scheduled emitters and clear/detach only that instance's surfaces. | Global fanout or untracked UI audience fails isolation/cleanup acceptance. |
| Bossbar and player-facing UI | `UIManager`: a BossBar object with per-player show/hide calls, `hideBossBarAll()` global loop; no per-instance recipient ledger visible in this class. | Maintain exact viewers per instance and track deliveries/detach per player; reconcile rejoin/transfer. Distinguish chat/admin global output by explicit policy. | Unknown UI attachment/recipient prevents audience cleanup claim. |
| Commands, listeners and plugin roles | `MaceRoulettePlugin` registers listeners/commands and builds global managers without a frontend/backend role gate; current metadata has no Citizens integration. | Future explicit role matrix, source validation, per-instance ownership, command restrictions, listener lifecycle, Citizens absence/linkage proof. | Wrong/missing role or optional dependency ambiguity fails closed before world/match initialization. |
| External or future resources not represented above | Third-party inventory/playerdata plugins, scoreboard/teams, scheduler services, tickets, other plugins' entities/UI and any added coordinator/store. | Operator-declared inventory and compatibility contract; distinguish plugin-owned vs external resources and identify owner/observable postcondition. | Unknown external ownership is not “clean”; block release or require explicit exclusion/risk acceptance. |

### 6.1 `READY` and quarantine decision rule

**[RECOMMENDATION]** `READY` is a state transition requiring all of: exact instance ID/world UUID/path/owner-marker match; recovery schema fully validated and recovery complete; clean baseline and safe prepared spawn locations; no admitted/reserved/attached player; no unresolved source spectator or return dependency; no active task/callback generation; no entity/hitbox/display; no fake ID/profile/viewer uncertainty; no UI attachment; no freeze/item/checkpoint dependency; full block/tile baseline; journal persistence and world-save boundary supported by exact-stack evidence; and diagnostics tied to an immutable evidence record.

`COMPLETE`, `FAILED`, and `UNKNOWN` are distinct results. `UNKNOWN` is not a soft success. Unknown/failed cleanup closes admission and world reuse/deletion; preserves records and world evidence; consumes finite resource capacity; requires explicit, permissioned, audited operator disposition. No automatic repair, name-based deletion, ID rewind, or quarantine clear is specified.

**[UNRESOLVED]** Some observations cannot be established by the API return values alone (notably client processed packet removal and filesystem power-loss durability). Where no suitable verifier exists, the resource remains unknown or the future design must choose a conservative non-reuse policy. Empty collections/no thrown exception do not pass the barrier.

## 7. Backend crash policy, recovery, drain, and reconciliation

### 7.1 Abort versus resume

**[RECOMMENDATION — OWNER APPROVAL REQUIRED]** Initial network operation should use a **non-resumable match-abort policy** after abrupt backend JVM loss. Do not reconstruct an active round from partial world, timers, `MatchSession`, fake packets, or process-local snapshots. On restart: close admission; create a new process/generation fence; inventory recovery records; validate exact world and journal ownership; recover only according to the approved journal protocol; quarantine ambiguous worlds, players, reservations, clones, and returns; open only independently verified `READY` instances.

This recommendation avoids claiming match continuity without a complete durable round/player/packet state machine. It does **not** promise player inventory restoration after crash: `PlayerStateManager` snapshots are volatile, and shared playerdata authority is unknown. Define a truthful player-facing message and operator recovery/runbook before runtime authorization. If a player's state cannot be proven, keep it `UNKNOWN` for owner/operator disposition; do not invent a restore from a stale or incomplete snapshot.

**[OWNER DECISION REQUIRED]** Choose one: (a) abort then recover worlds and apply an approved player recovery policy, (b) abort and retain/quarantine all affected worlds/player records for manual disposition, or (c) separately authorize a durable match-resume design. Option (c) needs complete state serialization, consistency barriers, event/task/entity reconstruction, playerdata authority, version migration, and fault-injection evidence; it is not included in this discovery closure.

### 7.2 Planned drain is not abrupt crash

Planned drain can first close admissions and fence new generations; enumerate active matches, reservations, spectators, pending return/checkpoint records and resources; follow an owner-approved finish/abort policy; request returns only through a correlated route; wait for destination application result or enter explicit pending/unknown policy; then clean/recover resources. Abrupt process kill cannot run `onDisable()`, callbacks, saves, or route requests. Do not use planned-drain behavior as evidence for crash behavior.

### 7.3 Ownership and record model

| Record | Authoritative writer/owner | Other roles may observe | Must reconcile after restart | Current durable mechanism |
|---|---|---|---|---|
| Instance identity, READY/quarantine, world/journal generation | Backend Paper only | Proxy may receive route eligibility; frontend has no match state | World UUID/path/marker + full journal generation; quarantine survives restart. | None selected for network design; current code has no network instance ledger. |
| Reservation, admission, membership, source spectator attachment | Backend Paper only | Proxy receives transport instructions/results; frontend does not count seats. | Request/player/generation/token and actual backend player observation; commit/release history. Unknown blocks duplicate action/admission. | Current singleton in-memory queue/session only; no durable network record. |
| Connection request/correlation and result | Velocity coordinator only | Backend/frontend receive bounded context and outcomes. | Query role owners and observed connection state; proxy restart cannot manufacture a past backend decision. | No selected coordinator persistence/reconciliation API. |
| Frontend pre-entry checkpoint and return restore | The specific frontend Paper server | Proxy/backend may observe stage/ACK only. | Checkpoint epoch, target restore stage and destination app result. | No current frontend checkpoint implementation. |
| Backend local player checkpoint/restore | Backend Paper only | Proxy may observe pending/terminal application outcome. | Match generation, local field outcomes, attached player and checkpoint retention. | Existing `PlayerStateManager` memory-only, not crash durable. |
| Fake profile/entity/viewer lifecycle and per-instance tasks | Backend Paper only | No other role may create/delete match resources. | Viewer records, IDs, spawned/removal outcomes, callback generation and residual inventory. | Current renderer/manager memory only. |
| Frontend NPC binding (numeric ID + UUID) | Configured frontend role only | Proxy can validate source identity; backend receives intent only. | Both identifiers and selected configured role; mismatch disables click action. | Current repository has no Citizens adapter/binding implementation. |

**[RECOMMENDATION]** Store stage records in role-owned authoritative records; use a common unguessable request ID plus player UUID, purpose, fixed source/target server IDs, instance ID/token where applicable, generation/epoch, schema, expiry, state, and transition evidence. Prefer monotonic/idempotent transitions and query-by-request/player at the authority. Expiry is a transition that must be written by the owner; local timers or proxy timeout do not prove remote lease expiry.

**[UNRESOLVED]** Record format, durable store, atomicity, write-before-reply policy, retention, backup, and query protocol remain unselected. No database, filesystem convention, proxy plugin, port, or shared store is assumed. A label such as “durable owner” does not itself create durability.

### 7.4 Reconciliation algorithm (logical requirements, not implemented)

1. Each role first enters `RECOVERING`; it must not expose `READY` or accept side effects while its authoritative records are incomplete.
2. Role owner validates schema, generation, identity, and integrity before applying any record. Invalid or absent evidence becomes visible `UNKNOWN`/quarantine; no skip-and-clear.
3. Backend rebuilds its own instance/admission/resource indexes only from backend-owned records and verified live resources. Proxy observations can inform but never decide membership.
4. Proxy rebuilds only its own correlation view from proxy-owned records and asks the backend/frontend authorities for current stages. If those authorities are unavailable, leave transaction pending/unknown; do not duplicate-connect or commit.
5. Frontend applies only its own checkpoint and only under the player UUID/epoch lease. It emits application success after its approved restore verification, not when Velocity connects.
6. Conflicting stages, stale epoch, duplicate terminal transition, player on unexpected server, missing response, or new legitimate player state stops automatic reconciliation and raises a bounded operator-visible conflict.
7. A terminal `ADMITTED`, `RETURN_ACKED`, `RELEASED`, or `ABORTED` state is recorded once by its authoritative owner. An observer's duplicate message returns the recorded result without repeating side effects.
8. Garbage collection may retire a record only after retention/terminal conditions and all dependent world/player resources are resolved. TTL is not permission to delete an unresolved checkpoint.

## 8. Fixed admission, audiences, and return semantics

### 8.1 Ledger invariants

- One backend main-thread serialization point owns player-to-instance attachment and each instance's `admitted + valid reservations ≤ 8` capacity decision. The durable implementation mechanism is unresolved.
- A UUID has no more than one committed active match attachment and one ordinary valid reservation. A Play Again spectator may remain attached to its source while a distinct target reservation is held; source detaches only at the approved successful target commit. Source match remains excluded for that request even if it resets during the request.
- Eligible target selection is the smallest numeric instance ID among `READY`, accepting, joinable, non-source-excluded instances with a seat after counting reservations. Player population is not a tiebreaker.
- Reservation consumes capacity but not display count, membership, start threshold, or countdown. A `READY`/role/token/UUID check is repeated before commit after safe placement.
- The fourth **committed** admission begins a full countdown. A later admission changes the count but not its deadline. Falling to three cancels; a later return to four starts a fresh configured countdown. Eight is full; ninth is rejected. Every UI surface uses one committed occupancy source and `n/8`.
- No alternate capacity after Play Again: the player remains a non-playing source spectator, receives a clear explanation, and is subject to an owner-approved return policy when the source match ends.

### 8.2 Transfer result ladder

Record separately: trusted intent received; reservation granted/rejected; proxy connection request result; target connection observed; arrival context validated; safe teleport result; backend commit/reject; source detach; for return, frontend arrival context, checkpoint restore steps, destination application ACK, backend source cleanup. Only backend membership commit means admission; only destination frontend application ACK plus its agreed restore verification means application-level return success.

Velocity transport success, `sendPluginMessage` return, target join/quit, player disconnect, packet write, or a timeout is never a stronger state than the relevant API contract establishes. If return route is unavailable, preserve safe non-playing source/staging state or a pending checkpoint according to an explicit owner-approved policy; never claim success.

## 9. Risk traceability and present disposition

Risk status uses: **OPEN/BLOCKING**; **DOCUMENTED** means design/evidence description only; **CLOSED** would require verified evidence/owner decision. No High risk below is marked closed.

| Risk ID | Trace to Phase 1.7 finding/risk | Source/evidence and failure consequence | Phase 2.1 disposition | Blocking gate / future experiment |
|---|---|---|---|---|
| R1 — Pre-transfer control channel | A3; Phase 1.7 R1 | Velocity v4.3.1 backend message source needs connected player; no playerless request/reply established. Last-seat admission cannot safely reserve before transfer. | **OPEN / HIGH.** Candidate alternatives and no-player fail path documented; no transport chosen. | CP-1; E2, E3, E10. |
| R2 — Fake ID collision, recipient and reuse | A2; Phase 1.7 R2 | Renderer-local counters begin at 2,000,000; global online-player fanout. No real-ID disjointness or client retirement proof. | **OPEN / HIGH.** Facts, protocol limitations, distinct UUID/entity namespaces and candidate ledger specified. | G-ID; E1, E5, E8. |
| R3 — Stale player checkpoint overwrite | A4; Phase 1.7 R3 | Memory-only snapshots removed before apply; concurrent/newer state can be overwritten by an older request. | **OPEN / HIGH.** Field inventory and epoch/lease recommendation provided; authority/store absent. | G-PLAYER; E6, E10. |
| R4 — Crash loses match and saga state | A7; Phase 1.7 R4 | Match/session/tasks and snapshots are process-local; restart records and cross-role stores unselected. | **OPEN / HIGH.** Non-resumable abort recommendation and reconciliation ownership model; owner policy remains open. | G-CRASH; E2, E3, E6, E10. |
| R5 — Incomplete cleanup inventory/postconditions | A1/A5; Phase 1.7 R5 | Journals, tile state, hitboxes, fake clients, tasks, global UI, items, freezes and world ownership need separate outcomes. | **DOCUMENTED, NOT VERIFIED.** Concrete inspected-resource table and `READY` gate added; external plugin/runtime completeness remains open. | G-READY; E7, E8. |
| R6 — Runtime and optional Citizens compatibility | A6; Phase 1.7 R6 | API/version declaration differences; Citizens build not pinned; no frontend adapter or backend linkage proof. | **OPEN / HIGH.** Exact refs identified only as discovery evidence; no support matrix certified. | G-VERSIONS; E1, E9, E12. |
| R7 — Role/config/admin bypass | Phase 1.7 R7 | Current bootstrap is role-less; current forcestart permits below configured min; setup/reset/reload mutate global resources. | **OPEN / HIGH.** Fixed network min=4 remains; no runtime role guard exists. | G-ROLES; E9, E12. |
| R8 — Quarantine accumulation/runbook gap | Phase 1.7 R8 | Fail-closed resources consume finite capacity; operator resolution and retention are unselected. | **OPEN.** Require evidence-preserving status, authorized disposition, capacity accounting. | G-READY/G-OPS; E7, E8, E11. |
| R9 — Callback ordering/drain race | Phase 1.7 R9 | Async connect/teleport/callbacks can outlive quit/reset/drain; generation protocol absent. | **OPEN / HIGH.** Logical generation fence specified, not implemented or tested. | G-TRANSFER/G-CRASH; E3, E6, E10. |
| R10 — Forwarding identity/trust boundary | Phase 1.7 R10 | Server IDs, forwarding mode, direct backend network access, channel authentication are operator inputs. | **OPEN.** Threat boundary requirements stated; no credentials/config assumed. | G-SECURITY; E2, E9, E10. |
| R11 — Playerdata authority and save ordering | Phase 1.7 A4/R3; cross-finding 13 | Front/back Paper data sync and third-party inventory plugins unknown; writes may race. | **OPEN / HIGH.** No exact/cross-crash restore claim. | G-PLAYER; E6, E10. |
| R12 — Journal/tile and filesystem durability | Phase 1.7 A1/R5 | Current journal direct YAML save; BlockData alone omits tile payload; no target filesystem/storage proof. | **OPEN / HIGH.** Legacy manual-only; new WAL and durability boundary remain design/owner gates. | G-RECOVERY; E7, E8, E10. |
| R13 — Capacity/SLO and one-JVM shared failure domain | Phase 1.7 R8 and Phase 2 capacity section | Single main thread, worlds/chunks, packets, heap, disk and quarantines share one backend; no measured budget. | **OPEN.** No numeric cap inferred from source or unrun benchmark. | G-CAPACITY; E11. |
| R14 — Proxy/frontend restart and return application ACK | Phase 1.7 A7; cross-findings 3–4, 8, 14–15 | No durable coordinator/checkpoint protocol; transport can finish before app restore. | **OPEN / HIGH.** Ownership and stage ladder defined; no store/ACK mechanism selected. | CP-1/G-TRANSFER/G-PLAYER; E2, E6, E10. |

## 10. Phase 1.7 E1–E8 to Phase 2 E1–E12 traceability

Phase 1.7 names its eight future experiments as E1 journal/recovery, E2 fake IDs/audiences, E3 admission/transport, E4 player state, E5 cleanup/readiness, E6 role/version matrix, E7 saga restart, E8 performance/soak. Phase 2 E identifiers retain their own specification and are not renumbered. The mapping below is a traceability crosswalk, not evidence that any experiment ran or passed.

| Phase 1.7 experiment | Phase 2 experiment(s) carrying it forward | Coverage relationship / additions |
|---|---|---|
| P1.7 E1 — Journal/recovery (H/P) | P2 E7; supporting P2 E8 and E10 | E7 covers whole-file preflight, world identity, tile data, interrupted WAL/recovery and zero-write invalid preflight. E8 adds cleanup/READY; E10 adds restart/drain boundary. |
| P1.7 E2 — Fake IDs/audiences (K/C) | P2 E5; supporting P2 E1 and E8 | E5 covers instance audience/profile/entity lifecycle and client visual tier. E1 pins platform; E8 verifies fake-ID/viewer cleanup and quarantine. No range/reuse strategy implied. |
| P1.7 E3 — Admission/transport (H/V/P) | P2 E2, E3, E4, E10 | E2 covers pre-transfer control path; E3 last-seat/race/reservation; E4 fixed count/countdown; E10 proxy/backend/frontend restarts and drain. |
| P1.7 E4 — Player state (H/P/V) | P2 E6, E10; supporting P2 E1 | E6 covers ownership, checkpoint fields, stale-write fence and exact-stack restore; E10 covers failure/restart. E1 establishes exact platform matrix. |
| P1.7 E5 — Cleanup/readiness (P/K) | P2 E8, E7; supporting P2 E5 | E8 is cleanup/READY failure injection; E7 verifies journal recovery; E5 observes fake viewer and entity teardown. |
| P1.7 E6 — Role/version matrix (H/P/V) | P2 E1, E9, E12; supporting P2 E5 | E1 exact platform artifacts and role startup; E9 roles/security/admin; E12 Citizens binding lifecycle; E5 packet/client stack. |
| P1.7 E7 — Saga restart (H/P/V) | P2 E2, E3, E6, E10 | E2 request/reply path; E3 backend reservation state; E6 checkpoint owner; E10 independent role restart at all stages. |
| P1.7 E8 — Performance/soak (S) | P2 E11; supporting P2 E8 | E11 sets budgets, concurrency and warm/cold soak; E8 ensures cleanup/quarantine resources are included in observed totals. |

| Phase 2 experiment | Phase 1.7 trace source |
|---|---|
| P2 E1 exact compatibility | P1.7 E2, E4, E5, E6; A6 |
| P2 E2 pre-transfer control-plane round trip | P1.7 E3, E7; A3/A7 |
| P2 E3 reservation/last-seat race | P1.7 E3, E7; A3/A7 |
| P2 E4 count/countdown invariants | P1.7 E3; fixed T7–T10 |
| P2 E5 audience/fake-ID lifecycle | P1.7 E2, E5, E6; A2/A5 |
| P2 E6 playerdata ownership/restore | P1.7 E4, E7; A4/A7 |
| P2 E7 journal/WAL/crash boundaries | P1.7 E1, E5, E7; A1/A5/A7 |
| P2 E8 cleanup/READY fault coverage | P1.7 E2, E5; A2/A5 |
| P2 E9 role/admin/security | P1.7 E6; A6 and R7/R10 |
| P2 E10 backend/proxy/frontend crash and drain | P1.7 E3, E4, E7; A3/A4/A7 |
| P2 E11 capacity/soak | P1.7 E8; R13 |
| P2 E12 Citizens binding lifecycle | P1.7 E6; A6 |

## 11. Owner decisions and implementation gates

### 11.1 Owner decisions — unresolved, not inferred

| ID | Decision needed | Safe disposition until decided |
|---|---|---|
| O1 | Select existing Hub or Minigames frontend; exact Velocity server IDs and permitted return/fallback destinations. | Keep frontend choice configurable; no route value assumed. |
| O2 | Select exact Paper server/API build, Java runtime/vendor, Velocity server/API, client protocol and supported matrix. | No compatibility/support claim. |
| O3 | Pin Citizens build for selected Paper; one Paper artifact with lazy adapter vs split frontend bridge/backend artifact. | No Citizens adapter or classloading claim. Backend must not rely on Citizens. |
| O4 | Approve exact pre-transfer control plane and source-authentication model; if infeasible, decide whether to authorize a separately designed optimistic-transfer saga or service/artifact/port. | Entry implementation blocked; no new service or fallback silently selected. |
| O5 | Declare playerdata/inventory authority, synchronization plugins/configuration, save order, supported fields, epoch/fencing and conflict policy. | No exact, cross-server or crash-safe restoration promise. |
| O6 | Approve non-resumable abort policy vs manual quarantine policy vs separate resume project; define player messaging and operator recovery. | Recommended initial abort/no-resume is not yet owner approved; ambiguous players remain unknown. |
| O7 | Approve new journal/WAL schema, managed root, backups/retention, tile/container policy, durability boundary, legacy manual disposition and sign-off. | Legacy remains untouched/manual-only; no automatic recovery by name. |
| O8 | Approve all return/drain timeout, bounded retry, safe source staging, unavailable-destination fallback, retention and terminal operator actions. | Keep non-playing player/resource pending; no false success. |
| O9 | Decide network `/forcestart` behavior and command/permission matrix. | Fixed auto-start minimum remains four; current two-player legacy force behavior is not carried into network mode. |
| O10 | Define exact cleanup verification sources, unsupported resource categories, quarantine diagnostics and who can clear quarantine. | Unknown blocks `READY`, reuse and deletion. |
| O11 | Set target hardware and MSPT/heap/disk/world/recovery/packet SLOs, finite instance/preparation cap and quarantine budget. | No numeric cap. |
| O12 | Approve record store, persistence/atomicity, retention, privacy/redaction, backup, restart query and reconciliation operations for backend/proxy/frontend. | Role-local ownership remains conceptual; no durability claim. |
| O13 | Confirm forwarding mode, backend firewall/trust boundary, source identity validation, message replay limits, audit and secret-management policy if a secret is selected. | Never assume a trusted player UUID or request because it arrived over a client path; no credential is requested or recorded. |
| O14 | Decide whether fake-player clones are supported if an exact safe ID/reuse strategy cannot be proved. | No ID range or alternative renderer assumed. |

### 11.2 Gates before affected implementation

| Gate | Exit condition required before implementation authorization |
|---|---|
| G0 — Owner/scope | O1–O14 assigned/decided for the specific change; fixed Option B and player behavior explicitly retained; separate authorization for runtime work. |
| G-CP — Control plane | Exact no-player request/ack path or explicitly approved alternate saga; source authentication, request/response, idempotency, failure, expiry and restart behavior specified and tested. Until then no pre-transfer implementation. |
| G-VERSIONS — Platform/package | Immutable supported Paper/API/Java/Velocity/client/Citizens artifacts; clean frontend/backend role startup evidence; no unsupported cross-version extrapolation. |
| G-PLAYER — Playerdata | Field list and exclusions, separate server-local locations, data authority/plugins, stale-write fence/single-writer lease, persistence/retention, per-field verification and restart procedure approved. |
| G-RECOVERY — Journal/world | Legacy manual disposition; exact world identity/path/owner marker; versioned full-preflight journal/tile policy; write/restore/retire order and target filesystem/world-save evidence approved. |
| G-ID — Fake IDs/audiences | Collision domain includes real and fake entities; exact profile/entity audience ledger, viewer rejoin/visibility rules, retirement/exhaustion policy and exact client evidence accepted. If unsupported, owner makes explicit product choice. |
| G-READY — Resource lifecycle | All resource owners, idempotent cleanup actions, observable postconditions, retryability, `UNKNOWN` handling, persistent quarantine and safe `READY` conditions agreed. |
| G-TRANSFER — Admission/return | Backend-only lowest-ID selection, reservation/capacity/countdown invariants, transfer stages, application ACK, Play Again/source exclusion and no-capacity spectator behavior specified. |
| G-ROLES / G-SECURITY | Fail-closed frontend/backend role boundary, Citizens identity/permissions, command policy, proxy source validation, forwarding/firewall, audit and redaction approved. |
| G-CRASH — Restart/drain | Owner-selected abort/resume policy, generation fencing, independent-role restart reconciliation, pending player/world disposition, planned drain and abrupt-crash separation approved. |
| G-CAPACITY — Release budget | Operator SLOs and repeated target-hardware soak including quarantines, warm/cold lifecycle, full matches and packet audiences; numeric limits are evidence-based and owner signed. |

A planned experiment is never a gate exit. A negative result leaves the risk open; if the required outcome is not observable, maintain `UNKNOWN`/quarantine or seek a separately approved design. No unresolved High risk may be downgraded merely because it has a test row.

## 12. Future experiments — proposals only, no execution claimed

All tests below require separate written authorization, disposable systems, exact approved artifacts, backups/privacy controls, and evidence capture. None ran in this work.

| ID / tier | Setup and falsifiable pass condition | Fail/stop condition |
|---|---|---|
| E1 — exact compatibility / role startup (H/P/V) | Pin Paper API/server, Java, Velocity, Citizens and client; compile/start frontend with expected/missing Citizens and backend without Citizens; store immutable artifact hashes/logs. Pass only the exact combinations claimed compile/start with intended role isolation. | Unpinned artifacts, linkage error, undocumented version range or backend Citizens dependency. |
| E2 — no-player control-plane round trip (V/P) | With zero backend players, send a correlated reserve request and obtain backend application grant/reject plus reply; test send false/true, no route, lost/duplicate response, unready/full, source forgery and role restarts. Pass only if the exact approved mechanism returns a backend-authenticated result without a player conduit and reconciles restart safely. | Any reliance on `sendPluginMessage` true, a playerless reply not actually demonstrated, an unbounded/unknown seat or new unapproved service. |
| E3 — reservation and last-seat race (H/V/P) | Concurrent requests for final capacity, duplicates, replay, source exclusion, failure after grant, quit/late arrival, stale token, safe teleport failure and backend generation change. Pass `admitted + reservations ≤ 8`, exactly one live grant, commit only after arrival + placement + recheck; failures release once or remain visible `UNKNOWN`. | Overbooking, reservation counted as admitted, duplicate commit, stale callback revival or unsafe staging. |
| E4 — count/countdown regression (H/P) | Exercise committed counts 3→4→5→8→9 with pending reservations, late arrival, loss below four and recross. Pass exact fixed countdown deadline behavior and `n/8` from admitted ledger only. | Any reservation affects count/threshold, late arrival restarts deadline, below-four fails cancellation or ninth joins full instance. |
| E5 — audience/profile/entity/client lifecycle (H/K/C) | Two+ matches; recipient captures for profile add/update/remove, entity spawn/move/metadata/equipment/animation/remove; viewer join/leave/visibility/transfer/disconnect/reconnect and real entity ID allocations. Separate client visual pass. | Any cross-instance packet, untracked recipient, collision, unproved reuse, visible ghost; no client visual pass means no visual claim. |
| E6 — playerdata authority and restore fence (H/P/V) | Exact plugin/playerdata stack; checkpoint before entry; mutate backend; return; fail each field/teleport; reconnect and create newer legitimate state before delayed duplicate restore; restart at each boundary. Pass no stale overwrite, item loss/duplication, cross-server location, checkpoint retirement only after verified field result and app ACK. | Unknown data authority/save order, stale write, missing checkpoint, unverified step or claim for uncaptured data. |
| E7 — journal/WAL/recovery (H/P) | Disposable owned world; corrupted/truncated/unknown schema, identity/path/UUID/marker mismatch, duplicate coords, invalid tile data, disk failure, interruption before/after writes/restoration/retire. Invalid preflight produces zero world writes and preserves source; valid replay restores exact declared baseline idempotently before READY. | Evidence retirement, partial mutation on preflight failure, name-only world match, failed idempotence or unsupported durability claim. |
| E8 — cleanup/READY and quarantine (P/K) | Force residual player/checkpoint, reservation, callback/task, Bukkit entity/hitbox/display, fake packet/viewer, UI, freeze/item, tile/block, journal, chunk/world unload. Retry partial cleanup. Pass structured complete/failed/unknown residual list; unknown blocks READY/allocation/deletion; quarantine consumes cap. | Empty map/no exception interpreted as complete, lost evidence, unsafe retry or early READY. |
| E9 — role/security/admin (H/P/V) | Invalid/missing roles; Citizens absent/mismatched/recreated NPC; client spoof, wrong source/target, replay, oversized payload; forwarding/direct backend; permission matrix, setup/reset/reload/forcestart/quarantine commands. | Any wrong-role initialization, client message causes privileged action, sensitive log, config bypass or below-four network match without explicit owner exception. |
| E10 — crash/drain and distributed reconciliation (H/P/V) | Independently restart frontend, proxy, backend at every entry/return stage; planned drain vs abrupt kill; duplicate/delayed/lost ACK; player reconnect and frontend outage with active matches. Pass each role rebuilds only its authority, backend gameplay remains independent of frontend, no false success/duplicate side effect, unknowns stay visible and bounded. | Callback assumed after kill, inferred commit/rollback, world release with dependency or unsupported resume claim. |
| E11 — capacity / soak (S) | After owner budgets, scale concurrent full 8-player matches on target hardware; warm/cold create-reset; packet/mannequin paths; measure MSPT, heap/GC, chunks/worlds, disk/recovery, task/entity/audience counts and quarantines; repeated warm cycles. | No SLO, nonrepeatable limit, unexplained resource growth, no headroom, or cap inferred from a single run. |
| E12 — Citizens binding lifecycle (H/P/V/C) | On exact frontend/Citizens build create/bind/delete/recreate NPC; change numeric ID and UUID separately; reload/restart and authorized/unauthorized click. Pass both identifiers match; mismatch disables action; audited rebind only. | ID-only or name-only trust, stale binding, unpinned artifact or unintended backend class linkage. |

## 13. Phase 2 specification corrections and non-claims

### 13.1 Explicit corrections/refinements

1. **Velocity candidate narrowed:** Phase 2 described `RegisteredServer` plugin messaging as a candidate and noted a possible no-player reply limitation. Exact v4.3.1 source confirms the registered-server send implementation returns false when no connected player can carry the message. The path is not a demonstrated playerless pre-transfer RPC. Do not make the conclusion stronger than this exact revision.
2. **Paper counter API does not solve ID safety:** Paper 1.21.4's `Entity.nextEntityId()` increments its native counter. Neither that method nor an integer protocol field guarantees a disjoint fake ID allocation, leasing, reuse safety, or client state cleanup. Phase 2 already left namespace unresolved; this addendum explicitly blocks interpreting the Paper method as closure.
3. **Client behavior remains unresolved:** the PrismarineJS protocol data is used only for field-shape context, not as Mojang-client implementation evidence. No exact client-side behavior/reuse proof was found and no client was run. Any claim about client merge/processing/ghosts remains unresolved.
4. **Playerdata transaction is stricter than UUID idempotency:** Phase 2 proposed a staged restore and listed captured fields, but must not imply UUID/request/generation alone fences stale state. Add an owner-selected epoch/lease or equivalent compare-before-apply rule, and treat newer state as a conflict, not an automatic overwrite.
5. **Current snapshot coverage is exact only as enumerated:** cursor and multiple plugin/server properties are not in `PlayerStateManager.Snapshot`; current restore's destructive-before-verified behavior and ignored teleport result remain source facts. No “exact restore” claim is supported.
6. **Resource catalog is source-bounded:** Phase 2's broad cleanup checklist was a target list, not a code-derived complete inventory. §6 now names concrete managers/resources and calls out untracked global task, clone hitboxes, ItemDisplays, item tags, freeze maps, bossbar audiences, block/tile gap, global fanout and missing durability/verification. It remains non-exhaustive for unknown deployed plugins.
7. **Crash policy is a recommendation, not a prior decision:** initial no-resume/abort is recommended for safety. Owner must choose treatment of affected players and worlds; no match resume or crash-safe player return is implied.
8. **Distributed ownership is not distributed durability:** naming a role as record owner does not provide durable persistence or an atomic cross-role transaction. Store, write ordering, querying, retention, stale-write conflict, and restart reconciliation remain owner/design gates.
9. **Phase 1.7 compatibility verdict is unchanged:** this addendum does not promote the Phase 1.7 conditional acceptance or mark A1–A7/R1–R10 closed.

### 13.2 Explicit non-claims

No runtime source was modified. No implementation, dependency/config/plugin metadata/JAR change, build, test, launch, proxy connection, packet capture, client observation, fault injection, benchmark, production inspection, playerdata/journal access or deployment occurred. No exact Paper/Java/Velocity/Citizens/client matrix is certified. No message delivery/application ACK, safe fake-ID namespace or reuse, complete cleanup, crash-safe state restoration, filesystem power-loss durability, match resume, numeric concurrency cap, or universal performance guarantee is established. Every future test row is a proposal, not a result.

## 14. Immutable evidence ledger and provenance

This ledger records exact inputs used for this addendum. Git blob IDs are content identities; external commit IDs pin the inspected public-source revisions. A source fact still means static source inspection, not runtime behavior.

### 14.1 Repository and historical anchors

| Evidence | Immutable identity / result |
|---|---|
| Repository root / branch / HEAD | `/home/user/MINECRAFT`; `arena/c7d1f856-minecraft`; HEAD `19d31578b81db6762333f242492bfc16f0817db9`. The expected Phase 1.7 commit is HEAD and ancestor. |
| Phase 1.7 commit | `19d31578b81db6762333f242492bfc16f0817db9`. |
| Phase 1.6 correction commit | `3503c9a58338ec6fdda00cec4368eebb9b4d7cce`. |
| Phase 1.5 audit commit | `925edc35b672d36a250a835ccf9d053ad97216ed`. |
| Phase 1.5 historical audit blob at introduction and HEAD | `docs/network/PHASE1_ADVERSARIAL_AUDIT.md`: `6c27279e135edd2cdf49d50cdd0de11b94f40c34`. Unchanged. |
| Phase 1.6 corrected architecture blob at HEAD | `docs/network/PHASE1_CORRECTED_ARCHITECTURE.md`: `f509c46604479e2ba96d53a08819b352f95d4b14`. Unchanged. |
| Phase 1.7 review blob at commit and HEAD | `docs/network/PHASE1_ACCEPTANCE_REVIEW.md`: `473d091c8d0f8e1aa3fe50bac28f7d8844d07b95`. Unchanged. |
| Pre-existing Phase 2 specification baseline | `docs/network/PHASE2_DISCOVERY_SPECIFICATION.md` SHA-256 before this addendum/pointer: `83ea54b7abbb6ced497810ed8978a417cb51c452233520b3d8f0c6f132155a85`. Its content is preserved; the only authorized supporting edit is an explicit pointer to this addendum. |
| Phase 2 specification after pointer-only edit | `docs/network/PHASE2_DISCOVERY_SPECIFICATION.md` SHA-256: `4974f45830041d79de7e925988e16c98473b79ad798b00c2e3fd8740da6a030b`. Removing the single addendum-pointer paragraph reproduces the baseline hash above. |

### 14.2 Runtime source blob ledger at HEAD

| Repository path | Git blob ID |
|---|---|
| `pom.xml` | `835280033867a37a707b62f295b0a751eb37e82f` |
| `src/main/resources/plugin.yml` | `4c466a09ddb07770007040a827b1fb3bbefe5f0b` |
| `src/main/java/dev/maceroulette/MaceRoulettePlugin.java` | `1496181764f4260aa0b5598577c3dbb9f84609b8` |
| `src/main/java/dev/maceroulette/game/PlayerStateManager.java` | `e4cacf239ab6aa7bfabf79c8c58a727cb34fafaa` |
| `src/main/java/dev/maceroulette/game/BlockJournal.java` | `a2be80119a1248099fdd1247f8de0bd61571f469` |
| `src/main/java/dev/maceroulette/game/ArenaManager.java` | `f21a61ab0d7ac74b97faa0a61f97695e076c60f2` |
| `src/main/java/dev/maceroulette/game/LobbyManager.java` | `6fb520aeaa55790ba9b12307656cefafebf6a544` |
| `src/main/java/dev/maceroulette/game/GameManager.java` | `23a08a7b8899a9410084f16fbd29a7bd72215cb6` |
| `src/main/java/dev/maceroulette/core/MatchSession.java` | `8f45194bf4887dcd3936cdc021ead3d474cb56c3` |
| `src/main/java/dev/maceroulette/game/clone/PacketCloneRenderer.java` | `92b39194542c11bd48980776cbd6ad509e6f1cf3` |
| `src/main/java/dev/maceroulette/game/CloneManager.java` | `da40d05c27892a1783b838b08e353d842ccf2654` |
| `src/main/java/dev/maceroulette/game/MaceManager.java` | `f52e9d243f9c5e5db1f8ce41ce1848cd4404f959` |
| `src/main/java/dev/maceroulette/game/MovementFreeze.java` | `3bec432d97375d8d26d856c35f75340e38ff8992` |
| `src/main/java/dev/maceroulette/game/EliminationManager.java` | `6d861419fb66f494addfe5bcd9bb1333a4bb5739` |
| `src/main/java/dev/maceroulette/game/SwapManager.java` | `39bde4254955dd9efacb7730d6fe789aac99943c` |
| `src/main/java/dev/maceroulette/game/ItemFactory.java` | `882ce3a8ba6ddac26b15c2da6f840cb7f7a4b892` |
| `src/main/java/dev/maceroulette/ui/UIManager.java` | `f98888b9fa75b1bd2191f04fb1183172e7620dd0` |
| `src/main/java/dev/maceroulette/listener/ConnectionListener.java` | `7571ed6ae1817d8597d60800e8460820ad265d97` |
| `src/main/java/dev/maceroulette/listener/MatchListener.java` | `d77225df57e52bbc3d8c154957b83cccc06feaf7` |
| `src/main/java/dev/maceroulette/command/MaceRouletteCommand.java` | `50693f10a0f97a9f783e1b0c06fface2400e1c2b` |
| `src/main/java/dev/maceroulette/config/Messages.java` | `38bc3e8571d167f69da3350a8ce2b6fd34a1d175` |

### 14.3 Immutable public-source/API references

- **Velocity v4.3.1** commit `300f5d0823691c8c8bace0c91714c63ab52e0b77`:
  - [`VelocityRegisteredServer.java`](https://github.com/PaperMC/Velocity/blob/300f5d0823691c8c8bace0c91714c63ab52e0b77/proxy/src/main/java/com/velocitypowered/proxy/server/VelocityRegisteredServer.java), blob `e48881f3992f14a78b7ef93a480eb2c947f6d886`, especially `sendPluginMessage` lines 174–193 in that blob.
  - [`VelocityServerConnection.java`](https://github.com/PaperMC/Velocity/blob/300f5d0823691c8c8bace0c91714c63ab52e0b77/proxy/src/main/java/com/velocitypowered/proxy/connection/backend/VelocityServerConnection.java), blob `7cdaffa12f6b86903484243ecbafb8c913dfc0b3`, especially lines 288–304.
  - [`ConnectionRequestBuilder.java`](https://github.com/PaperMC/Velocity/blob/300f5d0823691c8c8bace0c91714c63ab52e0b77/api/src/main/java/com/velocitypowered/api/proxy/ConnectionRequestBuilder.java), blob `8019a39c5fca73cdd3fb2370bd0be8cb451417d2`, connect future and transport status.
  - [`RegisteredServer.java`](https://github.com/PaperMC/Velocity/blob/300f5d0823691c8c8bace0c91714c63ab52e0b77/api/src/main/java/com/velocitypowered/api/proxy/server/RegisteredServer.java), API declaration; no independent message-delivery guarantee inferred.
- **Paper 1.21.4** tag resolved to immutable commit `0767902699165a1cdb1977f555acbd8245de7c47`; `paper-server/patches/sources/net/minecraft/world/entity/Entity.java.patch`, blob `72b325c8e8b589ad49d3bebd5b50d3b63f93fc89`, includes `nextEntityId()` incrementing `ENTITY_COUNTER`.
- **Paper 1.21.11** tag resolved to commit `bd74bf6581ce81e59bdab07eadbfbe5d485eefa7`; the corresponding `Entity.java.patch` exposes a similar counter method but is not the selected project target and is not treated as compatibility evidence.
- **PrismarineJS/minecraft-data** repository commit `b5727cb861cc4f759d5c7d1857b18894a51d11b0`; `data/pc/1.21.4/proto.yml`, blob `d2cb37e197ebb43527e4d7d2c0be07d0ad84bdb0`, identifies spawn packet fields. This is protocol dataset evidence only, not official client-source proof.
- **CitizensAPI** `master` was observed at commit `e7761413005f611e1f64a728864040204f80e566` (2026-10-20). It is recorded as a moving-branch snapshot, not as a pinned compatible Citizens build or a compatibility claim.

### 14.4 Work record / integrity boundary

The discovery gate was rerun before editing: expected root, branch, HEAD, ancestry and Phase 0–1.7 commits passed; only the known untracked Phase 2 specification was present; its baseline SHA matched. Historical Phase 1.5/1.7 blobs matched their expected committed versions. Source inspection and public immutable-source lookup only were performed. No history rewrite, branch switch, build, test, runtime operation, experiment, production action, or credential access occurred.

## 15. Documentation authority and preservation

- `PHASE2_DISCOVERY_SPECIFICATION.md` remains the preserved Phase 2 record. An explicit link to this addendum is the only permitted change to it; its substance and historical observations are not silently rewritten.
- This file is the authoritative Phase 2.1 gap-closure addendum for the additional control-plane, resource, player-state, crash/reconciliation, evidence, traceability, and owner-gate detail.
- Phase 1.5 `PHASE1_ADVERSARIAL_AUDIT.md`, Phase 1.6 `PHASE1_CORRECTED_ARCHITECTURE.md`, and Phase 1.7 `PHASE1_ACCEPTANCE_REVIEW.md` remain unchanged. No competing architecture document is created. Other supporting Markdown files are not changed unless a narrowly necessary non-duplicative link is identified during validation.
- The Phase 1.7 verdict is not superseded; all relevant P1.7 gates still apply. This addendum does not authorize any implementation phase.

## 16. Validation checklist for this documentation change

Before the requested documentation-only commit:

- Confirm full HEAD, branch, ancestry and historical commit/document blobs remain the expected values.
- Confirm Phase 1.5 and Phase 1.7 files remain byte-for-byte unchanged.
- Confirm Phase 2 specification is byte-identical except for its explicit addendum pointer; record resulting hash and inspect exact diff.
- Confirm no runtime/config/dependency/metadata/test/JAR/production data change and no unexplained worktree change.
- Check Markdown links/anchors, table consistency, experiment mapping coverage, and terminology that distinguishes facts/inferences/candidates/recommendations/owner decisions/unresolved matters/future experiments.
- Confirm Section 17 contains exactly one verdict line and that it does not imply risk closure or implementation authorization.
- No tests/builds are part of this validation; use documentation/git checks only.

## 17. Verdict

**VERDICT: PHASE 2.1 DISCOVERY GAPS DOCUMENTED; IMPLEMENTATION AND RELEASE GATES REMAIN OPEN — NO IMPLEMENTATION OR EXPERIMENT AUTHORIZED OR CLAIMED.**
