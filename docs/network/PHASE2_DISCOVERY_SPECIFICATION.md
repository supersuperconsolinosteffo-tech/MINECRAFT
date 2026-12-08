# Mace Roulette Network — Phase 2 Discovery Specification

**Date:** 2026-12-08  
**Status:** Discovery specification only. No implementation, runtime configuration, dependency, plugin metadata, JAR, test, build, server, proxy, or production change is authorized by this document.  
**Scope:** Read-only inspection of the repository and versioned public source/API evidence, followed by design decisions, unresolved-owner questions, and future experiment criteria.  
**Fixed topology:** Option B; configurable existing Hub **or** Minigames Paper front end → Velocity → exactly one dedicated Mace Roulette Paper backend. All simultaneous matches remain instances inside that one backend Paper JVM.

> **Phase 2.1 addendum:** The authoritative discovery gap-closure and evidence supplement is [`PHASE2_1_GAP_CLOSURE.md`](PHASE2_1_GAP_CLOSURE.md). It preserves this specification and clarifies unresolved transport, fake-ID/client, player-state, cleanup, crash, ownership, evidence, risk, and gate details; it does not authorize implementation.

> **Phase 1.7 authority:** Phase 1.7 verdict remains **“CONDITIONALLY ACCEPTED — SPECIFIC GATES REQUIRED.”** This Phase 2 document advances discovery only; it does not close those gates or authorize affected implementation. Phase 1.5 audit, Phase 1.6 correction, Phase 1.7 review, and prior historical documents remain unchanged.

## 1. Executive disposition

The approved product shape remains viable as a target, but current source and available API contracts do not establish that it is ready to implement safely. The investigation reinforces the major prior gates and resolves some questions only to the level of candidate mechanisms:

1. **Version compatibility is not certified.** The repository's `pom.xml` declares Paper API `1.21.4-R0.1-SNAPSHOT` and Java release 21, and `plugin.yml` declares `api-version: '1.21'`. Existing setup text claims historical live verification on Paper 1.21.1, but that is not a Phase 2 reproduction and does not certify the proposed network/refactor features. Official repositories expose later 1.21-line Paper and Velocity releases, but those are reference points, not a selected support matrix. Citizens compatibility for the chosen Paper patch remains unpinned.
2. **Pre-transfer reservation has a control-plane gap.** Velocity 4.3.1's API includes a `RegisteredServer` plugin-message sink, in addition to player-carried `ServerConnection` messaging. Its boolean send result does not establish backend receipt, durability, response routing, or an application reservation result. A backend-to-proxy response path with no entrant yet connected, and behavior when there are no backend players, still needs exact-version inspection and an authorized integration experiment. No Redis, database, socket listener, new port, or other service is assumed or approved.
3. **The current fake-player packet implementation is globally scoped.** `PacketCloneRenderer` initializes an entity-ID counter per renderer at 2,000,000 and broadcasts packet paths to every online player. Separate worlds alone cannot satisfy instance audience isolation or establish collision-safe IDs. A backend-wide ID lifecycle and exact per-viewer delivery/removal ledger remain mandatory and unproven.
4. **State restore and crash recovery are not transactional.** Player snapshots are memory-only; restore removes its snapshot before applying fields and ignores teleport success. `BlockJournal.restore()` can skip failed records and clears its entries. No existing behavior supports crash-safe cross-server playerdata ownership, exactly-once transfer, or resuming an active match after backend process loss.
5. **Citizens packaging must stay conditional.** The current plugin has no Citizens adapter, role model, or Citizens metadata. Official Citizens API guidance says the integration artifact/version depends on the Minecraft line. A role-gated single Paper JAR is only a candidate if a clean backend-without-Citizens class-loading/startup experiment passes; split frontend bridge/backend artifacts are a fallback requiring owner approval.
6. **Capacity cannot be responsibly sized from source.** The one-JVM model imposes a shared main-thread, world/chunk, heap, packet, disk, and recovery budget. There is no defensible numeric instance cap without operator SLOs and target-hardware measurements. Those measurements remain unauthorized.

**Recommended Phase 2 conclusion:** preserve the fixed topology and player behavior, keep the listed high/critical risks visible as blockers, carry forward the candidate design and falsifiable experiment plan below, and make no implementation changes. No unresolved High risk is treated as made safe merely because a future test is planned.

## 2. Authority, scope, and decision vocabulary

### 2.1 What is fixed

These requirements are not reopened by this specification:

- Configurable existing Hub **or** Minigames Paper front end, with Citizens NPC → Velocity → one dedicated Mace Roulette Paper backend.
- Exactly one backend Paper JVM for all concurrent matches. No per-match server, process, container, Pterodactyl allocation, or match-hosting service.
- Front end owns NPC identity and entry intent only. Backend is the sole owner of matchmaking, admission, instance/match state, player attachment, worlds, arenas, tasks, audiences, spectators, restoration, and cleanup. Velocity coordinates transfer transport, not match ownership.
- Persist/validate Citizens numeric NPC ID **and UUID**; a display name is not identity. Select the lowest numeric ID among eligible instances, without player-count preference.
- 4–8 admitted players; four committed admissions start countdown; late arrivals do not reset its deadline; falling below four cancels; ninth is rejected from a full instance; count UI is admitted `n/8`, not reservation count.
- A reservation consumes capacity but is not membership or countdown occupancy. Commit only after verified arrival, safe teleport, and current-token/readiness revalidation.
- Instance resources and audiences are isolated. Play Again excludes the source instance. A failed alternate target preserves a safe non-playing source spectator. Back/automatic return must distinguish transport from application result. Cleanup/restoration uncertainty quarantines.
- Legacy Phase 1.5/1.7 records and documents remain historical and unchanged. Existing legacy journals are not trusted for automatic recovery.
- No implementation, production access, credentials, live experiments, builds, tests, packet captures, fault injection, benchmarks, or deployments in this discovery task.

### 2.2 Evidence labels

- **[REPOSITORY FACT]** Directly visible in the checked-out source or metadata; says nothing by itself about live behavior.
- **[VERSIONED API FACT]** Contract/source found for the explicitly linked API/tag; not proof of exact deployment behavior or compatibility.
- **[HISTORICAL CLAIM]** Existing repository documentation reports an earlier test/verification; not independently reproduced in Phase 2.
- **[INFERENCE]** Engineering consequence derived from facts; must not be presented as a test result.
- **[RECOMMENDATION]** Preferred future design, not implemented or approved beyond the fixed scope.
- **[OWNER DECISION]** Requires explicit operator/product approval; repository/API evidence cannot decide it.
- **[UNRESOLVED]** Evidence or an owner decision is missing. Do not default silently.
- **[FUTURE EXPERIMENT]** Proposed only; not executed or authorized by this document.

A source/API reference establishes only what it says. It does not prove message receipt, file durability, world persistence, client packet processing, successful teleport, exact compatibility, or transaction completion.

## 3. Read-only repository findings

The findings below describe current single-server source, not a network implementation.

| Concern | Exact source/method evidence | Phase 2 implication |
|---|---|---|
| Runtime identity/bootstrap | `src/main/java/dev/maceroulette/MaceRoulettePlugin.java`, `onEnable()` and `onDisable()`; `src/main/resources/plugin.yml` | Plugin constructs global game/world services without a frontend/backend role gate. Copying it onto a Hub is unsafe as-is. Metadata lists optional SkinsRestorer, not Citizens or a role. `folia-supported: false` remains authoritative for the current artifact. |
| Build/API target | `pom.xml`; `src/main/resources/plugin.yml`; `docs/SETUP.md` | Maven API target is Paper `1.21.4-R0.1-SNAPSHOT`, Java release 21. `api-version: '1.21'` is not a tested compatibility matrix. Setup text says Paper 1.21.1-128 was historically verified; Phase 2 did not reproduce that claim. |
| Player state | `src/main/java/dev/maceroulette/game/PlayerStateManager.java`: `capture`, `restore`, `enterMatchState`, `forget` | Snapshot map is in memory. `restore()` removes the record before writes and does not check the Boolean from `Player.teleport()`. Captured fields are finite; exact whole-server/plugin state is not represented. No cross-server playerdata ownership is established. |
| Block journal | `src/main/java/dev/maceroulette/game/BlockJournal.java`: `load`, `save`, `record`, `restore`, `clear`; `ArenaManager.prepare/restore`; `LobbyManager.prepare/remove` | Legacy format is name/coordinate/block-data based; save directly targets YAML; restore logs-and-skips malformed, unloaded-world, or invalid-data entries and clears all in-memory entries afterwards. `ArenaManager.prepare()` automatically restores nonempty loaded journal data. Never use this as the new network recovery authority. |
| Tile state | `LobbyManager.build/placeSign` | The generated lobby writes sign tile text/glowing state, while `BlockJournal` stores `BlockData` strings, not the complete sign tile state. Exact restoration needs an explicit tile-state policy or exclusion. |
| Fake IDs and audiences | `src/main/java/dev/maceroulette/game/clone/PacketCloneRenderer.java`: field `nextEntityId`, `spawn`, `announceProfile`, `spawnEntity`, `update`, `remove`, `removeAll`, `sendToAll`; `CloneManager` | Every renderer begins its own entity counter at 2,000,000. Packet methods call a helper that iterates `Bukkit.getOnlinePlayers()`. Profile/entity packets are not instance-viewer scoped. No safe client-visible ID allocation/reuse rule is established. |
| Other cross-instance surfaces | `src/main/java/dev/maceroulette/ui/UIManager.java`: `broadcast`, `broadcastRaw`, `hideBossBarAll`; `SwapManager`; `GameManager` | UI has global online-player broadcasts and hide-all, and match logic contains all-online sound/title/particle loops. A per-world design alone will not isolate side effects. |
| Game/match coupling | `src/main/java/dev/maceroulette/game/GameManager.java`: `join`, `tryStartCountdown`, `forceStart`, `startMatch`, `cleanupAndReset`, `restoreParticipants`, `shutdown`, `handleJoin`, `handleQuit`, `tick`; `MatchListener` | Queue/session/state/task ownership is singleton/global. Admin `forcestart` permits fewer than configured minimum (absolute floor two). Listener handlers route through global plugin services. Network profile must enforce the fixed four-player rule unless owner explicitly approves a gameplay exception. |
| Commands and permissions | `src/main/java/dev/maceroulette/command/MaceRouletteCommand.java`: `requireAdmin`, `reload`, `setup`, `resetArena`, `removeLobby`, `forceStart`; `plugin.yml` | Existing setup/reset/reload and force-start controls are global-world operations. Network roles need an explicit, fail-closed command matrix; the current command set is not a safe role boundary. Admin bypass must not bypass recovery, ownership, admission, or quarantine invariants. |
| Arrival/quit | `src/main/java/dev/maceroulette/listener/ConnectionListener.java`: `onJoin`, `onQuit`; `MatchListener` | Current join/quit listener dispatches to one `GameManager`; no correlated transfer reservation/admission protocol exists. |
| Tests | `src/test/java/dev/maceroulette/test/Tests.java`, `docs/TESTING.md`, `docs/network/TEST_PLAN.md` | Existing pure tests cannot prove Paper worlds, playerdata synchronization, proxy messaging, Citizens class loading, fake packet audiences, client visuals, or disk durability. These files were read, not run. |

**Interpretation limit:** targeted inspection does not constitute an exhaustive review of every runtime path. No observed fact above implies that multiple matches, transfer, recovery, or role isolation currently works.

## 4. External/version-specific evidence collected

### 4.1 Paper

- **Repository fact:** the checked-out `pom.xml` names Paper API 1.21.4-R0.1-SNAPSHOT; Java release is 21. The metadata API line is 1.21. The setup guide includes a historical Paper 1.21.1 claim.
- **Versioned source lookup:** official Paper repository tags included `1.21.11` (tag commit observed through the GitHub API during this discovery) and older 1.21 tags including 1.21.4. The `1.21.11` repository tree exposes current Bukkit API source paths. This confirms availability of a versioned source reference, **not** that Mace Roulette builds or runs on it.
- **Not established:** an exact supported Paper server patch/API artifact, Java runtime range for the intended deployment, Citizens build corresponding to that patch, behavior of `WorldCreator`, async chunk callbacks, save durability, teleport completion, unload behavior, or NMS packet/client correctness for the network design.

References: [Paper 1.21.11 source tree](https://github.com/PaperMC/Paper/tree/1.21.11), [Paper 1.21.4 source tree](https://github.com/PaperMC/Paper/tree/1.21.4), [Paper plugin metadata documentation](https://docs.papermc.io/paper/dev/plugin-yml/).

### 4.2 Velocity and backend control-plane caveat

- The historical design references Velocity 3.3.0 Javadocs and plugin messaging documentation; Velocity 3.3.0 is not a selected deployment version.
- Official Velocity repository tag `v4.3.1` was inspected as a versioned API reference. Its `PluginMessageEvent` source identifies server `ServerConnection` or client `Player` as possible message sources and exposes a forward/handled result. Its `ConnectionRequestBuilder` defines a `CompletableFuture` result for player connection and status values; connection success is not an application admission result.
- In that API, `RegisteredServer` extends `ChannelMessageSink`, which exposes `sendPluginMessage(...)` with a Boolean indicating whether the message could be sent. This is a **candidate** proxy-to-backend control path that merits investigation. The API signature does not establish durable delivery, backend plugin receipt, a reply path when no player is connected, request/ack correlation, exactly-once execution, or a backend reservation commit.
- Paper/Velocity player-carried plugin messaging has constraints different from an independent RPC/control service. Do not assume a backend can reply to the proxy when the entrant has not connected or when no other backend player exists. Do not assume `sendPluginMessage == true` is a backend acknowledgment.

References: [Velocity v4.3.1 `PluginMessageEvent`](https://github.com/PaperMC/Velocity/blob/v4.3.1/api/src/main/java/com/velocitypowered/api/event/connection/PluginMessageEvent.java), [`ConnectionRequestBuilder`](https://github.com/PaperMC/Velocity/blob/v4.3.1/api/src/main/java/com/velocitypowered/api/proxy/ConnectionRequestBuilder.java), [`ServerConnection`](https://github.com/PaperMC/Velocity/blob/v4.3.1/api/src/main/java/com/velocitypowered/api/proxy/ServerConnection.java), [`RegisteredServer`](https://github.com/PaperMC/Velocity/blob/v4.3.1/api/src/main/java/com/velocitypowered/api/proxy/server/RegisteredServer.java), [`ChannelMessageSink`](https://github.com/PaperMC/Velocity/blob/v4.3.1/api/src/main/java/com/velocitypowered/api/proxy/messages/ChannelMessageSink.java), [Velocity plugin messaging guide](https://docs.papermc.io/velocity/dev/plugin-messaging/), [Velocity v4.3.1 default configuration source](https://github.com/PaperMC/Velocity/blob/v4.3.1/proxy/src/main/resources/default-velocity.toml).

### 4.3 Citizens packaging and NPC identity

- The current plugin has no Citizens dependency, adapter, NPC binding, or role bootstrap. Numeric ID + UUID binding is a fixed target requirement, not current behavior.
- CitizensAPI repository `master` was inspected as a **moving** source reference. Its README says the correct API version depends on the Minecraft version and points integrators to the Citizens Maven repository / downloaded plugin build. Its current `pom.xml` is a snapshot and references a newer Bukkit API line; it is not a compatible 1.21 artifact selection.
- In current CitizensAPI source, `NPC#getId()` documentation cautions that the numeric ID is not guaranteed globally unique across server sessions; `NPC#getUniqueId()` is documented as unique among NPCs. Pairing both is therefore necessary but still needs lifecycle testing for deletion/recreation, registry restore, and binding mismatch.
- API docs and `softdepend` cannot prove that optional Citizens types are not loaded on backend startup. Avoid Citizens types in shared entrypoint signatures/static initialization; test the artifact shape rather than declaring it safe.

References: [CitizensAPI README](https://github.com/CitizensDev/CitizensAPI/blob/master/README.md), [CitizensAPI Maven descriptor](https://github.com/CitizensDev/CitizensAPI/blob/master/pom.xml), [NPC API source](https://github.com/CitizensDev/CitizensAPI/blob/master/src/main/java/net/citizensnpcs/api/npc/NPC.java), [right-click event source](https://github.com/CitizensDev/CitizensAPI/blob/master/src/main/java/net/citizensnpcs/api/event/NPCRightClickEvent.java), [Citizens API guide](https://wiki.citizensnpcs.co/API). The branch/Javadocs are moving; no exact artifact compatibility is certified.

### 4.4 SkinsRestorer (secondary compatibility note)

The current plugin uses optional reflective SkinsRestorer integration. SkinsRestorer `15.12.6` source documents `PlayerStorage#getSkinOfPlayer(UUID)` separately from APIs that may fetch/update skin data and throw `DataRequestException`. This supports the interface distinction, but does not establish call latency under every provider, backend/proxy storage configuration, or performance under periodic clone rechecks. Network design must keep this optional integration separate from Citizens and test it only on the exact chosen deployment stack.

Reference: [SkinsRestorer 15.12.6 `PlayerStorage`](https://github.com/SkinsRestorer/SkinsRestorer/blob/15.12.6/api/src/main/java/net/skinsrestorer/api/storage/PlayerStorage.java).

## 5. Proposed topology, trust boundaries, and control plane

### 5.1 Topology and ownership

```text
                 ┌───────────────────────────────────┐
                 │ Existing Hub OR Minigames Paper   │
                 │ Citizens NPC + entry intent only  │
                 │ optional pre-entry local checkpoint│
                 └─────────────────┬─────────────────┘
                                   │ trusted server-originated intent
                                   ▼
                 ┌───────────────────────────────────┐
                 │ Velocity + transfer coordinator   │
                 │ request correlation + route only  │
                 └─────────┬─────────────────┬───────┘
       player connection   │                 │ proxy→backend control candidate
       via public API      │                 │ (delivery/ack still unresolved)
                           ▼                 ▼
                 ┌───────────────────────────────────┐
                 │ ONE dedicated Mace Roulette       │
                 │ Paper backend JVM                  │
                 │ recovery → registry → ledger      │
                 │ MatchInstance #1 ... #N            │
                 └───────────────────────────────────┘
```

| Owner | Owns | Must not own |
|---|---|---|
| Frontend Paper role | Citizens ID+UUID binding, click validation, entry intent, its own pre-entry player-state checkpoint only if separately approved. | Match selection, seat reservation, instance/match state, worlds, backend player membership, cleanup. |
| Velocity coordinator | Allowlisted source/target server IDs, message validation, transport request, request correlation and timeout state. | Matchmaking, authoritative capacity, player occupancy, gameplay, recovery, backend world ownership. |
| Backend Paper role | Recovery barrier, monotonic instance IDs, ledger/reservations, match instances, worlds/journals, admission, local player-state ownership, spectator and cleanup. | Frontend lobby/world state, proxy connection state as match truth, silent cleanup success. |

### 5.2 Control-plane options and gate

**Preferred logical transaction:** backend authority issues a UUID/request-bound seat grant **before** Velocity moves the player; grant reserves capacity but is not admitted occupancy. Arrival, safe teleport, and fresh-token validation still precede commit.

**Unresolved mechanism:** the chosen topology does not yet establish a secure, reliable backend control channel for that pre-transfer grant. Velocity's `RegisteredServer.sendPluginMessage` is a versioned API candidate; a successful enqueue/send result alone is insufficient. The selected mechanism must specify both directions and handle no entrant/no connected player, duplicate/replay, timeout, and process restart. Candidate paths to investigate:

1. Proxy API sends bounded control messages to the configured registered backend; define how backend replies to proxy under the no-player condition and prove backend-side receipt/ack on the exact Velocity/Paper pair.
2. If player-carried plugin messages are used, explicitly state their availability and failure mode (including no connected player), and do not claim pre-transfer admission unless the complete round trip is demonstrated.
3. Any independent TCP socket, shared SQL/Redis store, message broker, new proxy/backend plugin, listening port, shared artifact/store, or other service is a **new external service/dependency/port/artifact option** requiring explicit owner approval. None is silently selected here.

If pre-transfer reservation cannot be proved with an approved mechanism, stop at discovery and request an explicit product decision on a complete optimistic-transfer saga. Optimistic transfer is not equivalent to reservation-before-transfer and must include source-safe staging, capacity rejection, and correlated bounded return/fallback. Do not silently substitute it.

### 5.3 Security envelope (design requirements, no implementation)

- Configure fixed server roles and allowlisted Velocity server IDs out-of-band. Ignore destination IDs supplied by a client or NPC display text.
- For the private channel, mark messages handled before parsing; accept only expected server-originated sources/targets and bind channel, player UUID, source, target, purpose, schema, request ID, generation, expiry, and bounded result code. Reject client-originated spoofing, oversized/malformed payloads, stale messages, wrong-role acknowledgements, duplicates, and replays idempotently.
- Ensure Paper backend connectivity is restricted to the proxy under the deployment's approved firewall/forwarding model; independently verify Velocity forwarding mode and the associated trust secret/secret-rotation policy with the operator. Do not store or solicit credentials in this specification.
- Use bounded pending-request tables and rates, duplicate idempotency, explicit timeout/failure/unknown outcomes, and privacy-safe audit events. Never log raw inventory snapshots, secrets, or full untrusted payloads.
- A MAC/shared secret is an optional threat-model choice, not a substitute for validating server source. Adding a secret/config mechanism requires owner approval and secret-management review.
- For filesystem recovery, canonicalize paths and reject traversal/symlink escape; never delete a world on name match alone. Restrict commands that inspect or mutate world state to approved backend admins and require confirmation/audit for destructive actions.
- NPC click spam, repeated admission intents, `forcestart`, reset/reload, quarantine resolution, instance deletion, and ID-counter repair all need explicit rate/permission/confirmation policy. Emergency admin actions cannot override zero-write recovery, ownership proof, or `READY` gates.

## 6. Admission, ownership, and return semantics

### 6.1 Admission sequence candidate

```text
Player       Frontend/Citizens          Velocity                 Backend ledger
  │ click NPC       │                       │                          │
  ├────────────────>│ validate ID + UUID    │                          │
  │                 ├── ENTRY_INTENT ──────>│ verify trusted source   │
  │                 │                       ├── RESERVE(UUID, req) ───>│
  │                 │                       │                          ├─ choose lowest eligible ID
  │                 │                       │                          ├─ create one expiring reservation
  │                 │                       │<── GRANT / REJECT ───────┤
  │                 │                       ├─ on grant, connect player│
  ├────────────────────────────────────────>│                          │
  │                                      target arrival                │
  │                 │                       │                          ├─ validate context + token
  │                 │                       │                          ├─ safe teleport + recheck
  │                 │                       │                          ├─ commit admitted count only now
  │                 │                       │<── ADMITTED/REJECTED ─────┤
  │<──────────────────────── truthful correlated result ────────────────┘
```

This is a required logical ordering, **not a proven transport**. If the backend cannot independently return the first grant to the proxy under the chosen protocol, the sequence is not implementable as drawn until a transport is approved and proven.

### 6.2 Ledger invariants

- One main-thread authoritative ledger owns each UUID's active attachment and reservation. Derived indexes must be rebuildable; no second queue/map is a competing membership authority.
- `admitted_i + validReservations_i <= 8` for each instance. Reservation is capacity, not display count, queue membership, or countdown threshold.
- A UUID has no more than one active match attachment and no more than one ordinary admission reservation. Play Again may retain a non-playing source spectator while holding a distinct target reservation; only a successful target commit detaches source and switches attachment.
- The numeric selector chooses the smallest ID among resources that are `READY`, accepting, in a joinable phase, not source-excluded, and with an available seat including reservations. Player population is not a tiebreaker.
- No READY world, no active server role, no valid transfer context, stale/expired token, duplicate identity, or failed safe teleport means no commit. Every terminal path releases the reservation once or leaves an explicitly visible `UNKNOWN` record for reconciliation.
- Count surfaces use committed admitted members divided by configured capacity 8. A fifth admitted join during countdown updates counts but not deadline; falling to three cancels countdown; reaching four again starts a new full countdown.

### 6.3 Transfer and state ownership

Distinguish and record, per request:

1. proxy received trusted intent;
2. backend reservation granted/rejected;
3. Velocity connection request status;
4. target server connection observed;
5. target Paper arrival context validated;
6. safe teleport result and current reservation/readiness validation;
7. backend admission commit or rejection;
8. for return, frontend arrival context and frontend-owned restore result;
9. terminal application acknowledgement.

Only step 7 is backend admission success. Only the target frontend's restore/arrival contract can qualify as app-level return success. A plugin-message send, API Boolean, connection future, join/quit event, packet send, player disconnect, or local `restore()` return is not a stronger guarantee than that API explicitly provides.

### 6.4 Playerdata ownership and staged restore

- Treat frontend and backend snapshots as different server-local records. Never apply a Bukkit `Location` captured on one server to another Paper server/world.
- Frontend pre-entry checkpoint, if approved, must be captured before entry changes server/playerdata state; backend captures its own local snapshot under its own authority. Define which system is authoritative for inventory and how shared/synchronized inventory plugins or shared playerdata are configured.
- A restore record should be staged (`CAPTURED → RESTORE_PENDING → APPLYING → VERIFIED → RETIRED`), keyed by UUID, request/match generation, owning server, schema, and idempotency key. Do not discard the only checkpoint before all required restore steps and destinations are verified. Each field must have an explicit success/unknown result and retry rule.
- Define the supported field set (inventory, armor/offhand, game mode, health, food/saturation, XP, potion effects, flight/speeds, glow/fire, location). Explicitly decide unsupported vehicle/passengers, ender chest, attributes, scoreboard/team, permissions, statistics/advancements, PDC/plugin data, economy, inventory plugins, and offline player semantics. “Exact restore” is not a valid claim for uncaptured state.
- A data-sharing plugin, shared playerdata folder, custom persistence store, or restore adapter is not assumed. This is a user/operator input and exact-stack experiment.

## 7. Instance isolation, fake IDs, and audience lifecycle

### 7.1 Current clone constraints

`PacketCloneRenderer` allocates fake entity IDs from a renderer-local integer counter starting at 2,000,000. Its packet helper sends profile/entity packets to each player returned by `Bukkit.getOnlinePlayers()`. `CloneManager` tracks clones and hitboxes per manager. In a multi-instance backend, separate clone managers would repeat the same counter range; global fanout would also expose one match's packets to non-viewers. Neither risk is cured by one world per instance.

### 7.2 Required target contract

- Maintain a backend-wide allocator/registry for simultaneously client-visible fake entity IDs and profile IDs, distinct from instance-local game ownership. The exact integer range, collision boundary against real entities, UUID generation, release delay, and safe ID reuse strategy are **unresolved**; do not assume negative IDs, a magic positive range, or counter reflection is safe.
- For each fake profile/entity, record intended viewers and separately record recipients to whom profile-add/entity-spawn was actually issued when that result is observable. Route every profile update/remove, spawn, move, head/pose/equipment/animation packet only to that viewer set. Remove from precisely the prior audience on detach, transfer, disconnect, or cleanup.
- No ID becomes reusable solely because an in-memory clone record was removed. Require a tested, explicit teardown/quiescence policy; if send/removal outcome is unknown, keep/quarantine the ID rather than reuse it.
- Audit all UI/audio/particles, bossbars, titles, action bars, chat, items, tasks, world protection, spectators, and plugin commands with explicit instance ownership. World separation is one boundary, not the complete isolation proof.
- `UIManager.broadcast()`, `broadcastRaw()`, `hideBossBarAll()`, global `GameManager` all-online loops, and `SwapManager` all-online effects are known source targets. A single global listener set may remain only if it resolves exact player/entity ownership before every action.

### 7.3 Acceptance evidence is tiered

- **Headless:** allocator lifetime/reuse rules, audience ledger, request idempotency.
- **Packet capture:** per-recipient profile/entity/UI packet inclusion and removal across at least two concurrent matches, transfer, disconnect, rejoin, partial teardown.
- **Human clients:** visible appearance, ghost/stale entities, reused IDs, spectator controls, and UI experience. Packet capture is not visual proof.
- No tier has been executed in Phase 2.

## 8. World recovery, crash policy, and cleanup barrier

### 8.1 Legacy journal disposition

`BlockJournal.restore()` skips some records then clears all entries. `ArenaManager.prepare()` calls it during setup when data is loaded. Thus the existing automatic restore path cannot be treated as a fail-closed recovery procedure. Preserve Phase 1.6 instruction: actual legacy journal files remain untouched and quarantined for manual owner disposition; this discovery turn did not access production journals or modify any repository journal.

### 8.2 Future journal/WAL requirements

Any future per-instance record must bind schema, instance ID, generated world identity and UUID, canonical managed-root path, owner marker, operation/generation, bounds, record count/checksum, duplicate-coordinate policy, and tile-state schema. Full parse/validation must occur before any world write. Unknown schema, mismatch, invalid block/tile state, truncated file, failed durability step, or missing world means preserve evidence and quarantine; no skip-one-entry-and-retire-the-rest behavior.

A write-ahead/preimage scheme must state ordering and durability assumptions. A successful YAML/API write, flush call, atomic rename request, `World#save`, Paper process continuing, or filesystem API return is not automatically proof of stable storage or power-loss durability. Exact guarantees depend on selected Paper implementation, filesystem/mount/storage, write ordering, backup procedure, and future fault-injection evidence. Tile signs in the lobby require full tile serialization or exclusion from managed blocks.

### 8.3 Crash/recovery policy candidate

**Recommendation, not owner approval:** do not attempt to resume a running match after abrupt backend process loss in the initial network design. Current match state, session, timers, fake-ID/viewer state, and player snapshots are in memory. On restart, treat all live match records as interrupted/unknown; close admission until exact world/journal ownership and recovery barrier complete; quarantine any world or player checkpoint with ambiguous state. Players disconnected during failure may need a documented manual/operator recovery path if their inventory/location authority cannot be proven. Do not claim the proxy can safely transfer or recover player data after backend loss.

This recommendation means gameplay availability is sacrificed to avoid false `READY` or unsafe restore. Whether product policy is abort-and-recover, retain quarantined worlds for operator action, or a later durable match-resume design is an **owner decision**. Any match-resume feature would require a separate persistence model and authorization; it is not implied here.

### 8.4 Cleanup and `READY`

Each resource owner should produce structured `COMPLETE`, `FAILED`, or `UNKNOWN` outcomes, residual inventory, retryability, and evidence identity for players/snapshots, membership/reservations, callbacks/tasks, real entities/hitboxes, fake profiles/IDs/viewers, UI, freeze/permissions, blocks/tile data, journal persistence, chunks/world UUID/path/marker, and pending return records. Unknown is not complete. Cleanup must be idempotent and monotonic: close admissions/invalidate generation first, then clean, retain evidence on uncertainty, and quarantine. Empty collections or absence of exceptions do not independently prove that clients received removals, files are durable, or playerdata is restored.

`READY` requires exact owner/world identity, recovery complete, valid clean baseline, safe prepared waiting/arena positions, no unresolved previous player/transfer dependency, no reservations or stale callbacks, and verifiable cleanup status. If any check cannot be made, leave the resource unavailable. This is a gate, not a claim that all these checks are presently implementable.

## 9. Backend failure, drain, return, and quarantine policy

| Event | Honest behavior candidate | Not guaranteed by present source/API |
|---|---|---|
| Planned drain | Close admissions first; expose instance/player/request inventory; follow approved finish/abort policy; restore/stage local players where possible; return only through correlated route and target app result; delay shutdown or mark unresolved according to approved policy. | `onDisable()` cannot ensure a remote async route finishes. No currently proven transfer/application-ack mechanism. |
| Abrupt backend process crash | Match state and in-memory snapshots lost; no callback. On startup, recover owned worlds only behind the recovery barrier; keep admission closed for ambiguous state. | Continuing active matches; restoring in-memory snapshots; delivering players; exactly-once operation. |
| World journal corruption/missing world | Preserve evidence; mark affected resource quarantined; no mutation on preflight-invalid record; operator disposition. | Automatic repair by matching world name; silently clearing corrupt entries. |
| Partial entity/UI/task cleanup | Keep resource quarantined and prevent allocation/reuse/deletion until reconciled. | Client processed removal because packet API was called. |
| Proxy/front-end outage during active backend games | Backend gameplay should not depend on frontend; disable or fail entry/return operations truthfully; keep source state safe. | New entry or successful external return while required network component is absent. |
| Return destination unavailable | Keep safe non-playing source/staging state where possible; bounded retry/fallback only after owner approves; expose pending/unknown status. | Safe inventory/location recovery based only on a Velocity connection result. |
| Reservation or application acknowledgement lost | Reconcile authoritative records by request/UUID/generation; if not provable, remain `UNKNOWN` and block duplicate commit. | Guessing commit/rollback based on message send, join/quit, timeout alone. |

**Quarantine operations:** retain original evidence and world files; show ID, world UUID, path identity (redacted where appropriate), failure stage, owner, and pending player/request dependencies to authorized backend admins. Only an explicit, audited operator disposition may clear quarantine after backups and ownership checks. No auto-delete, auto-repair, counter rewind, or name-based journal application is recommended.

## 10. Citizens packaging, roles, admin, and config controls

### 10.1 Packaging decision

**Conditional recommendation:** one Paper artifact with a role parsed and validated before any role-specific service is created; Citizens adapter classes isolated and loaded only in `frontend` role after Citizens is enabled. Backend must boot, recover, host matches, and shut down with Citizens absent. Frontend must refuse NPC service with explicit diagnostics when Citizens is missing or ID/UUID binding mismatches.

**Fallback:** separate minimal frontend bridge artifact and backend match artifact if bytecode/verifier/classloader tests show any Citizens linkage on backend. Both artifacts stay in the approved topology; this does not create another backend JVM. Do not shade or bundle Citizens unless separately reviewed/approved. Build-time Citizens API dependency, `softdepend`, one-vs-two JAR packaging, and any new Velocity coordinator artifact require explicit implementation/dependency approval.

### 10.2 Role/config fail-closed profile

Semantic settings (names are proposals only):

| Group | Requirement | Reload policy candidate |
|---|---|---|
| Role | Explicit `frontend` or `backend`; no default; mismatch fails before manager/listener/world creation. | Restart-only. |
| Server IDs | Selected configurable frontend ID; exactly one configured backend ID; allowed route map; never accept client-supplied target. | Restart/drain-only. |
| Citizens binding | Frontend numeric ID + UUID, binding state, owner permission; mismatch disables NPC action and demands rebind. | Explicit audited rebind command. |
| Capacity | Fixed 4–8 player rules, maximum 8; finite `max-instances`, `max-preparing`, reservation TTL; reservations included only in capacity. Numeric world cap stays unset until measured/approved. | Drain/restart for topology and cap reductions; no live mutation that invalidates reservations. |
| Recovery/storage | Managed root, schema, backup/retention/quarantine policy; legacy-journal mode must not auto-restore. Missing safety-critical values fail closed. | Restart-only; path/schema migration requires a separately approved procedure. |
| Return/drain | Destination(s), timeout, retry cap, fallback and planned drain policy. No unsafe default route. | Restart/drain-only. |
| Gameplay | Immutable per-instance settings snapshot; no mutation of active match due to `/reload`. | Allow only safe display/message reloads when no ownership/safety fields change. |
| Diagnostics | Role, readiness, instance ID/state, admitted/reserved counts, recovery/quarantine status, pending saga stage, resource totals; do not expose secrets or inventories. | Read-only by default. |

### 10.3 Commands/permissions

Current `MaceRouletteCommand` allows admin setup, reset, remove, reload, start, force-start, and info. Future target needs separate frontend/backend commands and nodes. Frontend may bind/status Citizens NPC and submit intent; it must not expose backend game/world operations. Backend may report/operate instance state only with authorization. Destructive recovery, world deletion, quarantine clearing, forced reset, monotonic-ID repair, and binding reassignments require specific permission, reason/confirmation, and audit logging.

The legacy `/forcestart` exception allows the current plugin's two-player minimum. It is not compatible with the fixed 4-player network admission baseline without an explicit owner gameplay exception. An admin must never use force-start to admit pending reservations as counted players, override a recovery barrier, start a quarantined instance, or create an untracked world.

## 11. Capacity model and measurement boundary

### 11.1 Structural model (no numeric estimate)

Let:

- `I_live` = all non-destroyed owned instances, including quarantined instances;
- `I_ready` = verified READY instances;
- `I_prep` = concurrently preparing/recovering instances;
- `m_i` = committed admitted players in instance `i`;
- `r_i` = valid reservations in instance `i`;
- `P = Σ m_i` = current admitted players (maximum `8 ×` active instances, not a measured server limit);
- `F_i` = fake-player clones actually active in instance `i` (at most its current eligible participant count); and
- `V_i` = viewers entitled to see that instance's clones/UI.

Required logical capacity bound: `m_i + r_i ≤ 8` for each target. Resource cap must include quarantined worlds: `I_live ≤ max-instances`, and world preparation must satisfy `I_prep ≤ max-preparing`. These bounds prevent logical oversubscription; they do **not** bound MSPT, heap, storage, client packet processing, or recovery time.

The current packet model sends a packet through all-online-player iteration; the approximate recipient work for clone updates can scale like `Σ_i (updates_i × P)` even when the intended audience is only `V_i`. A correctly scoped design should approach `Σ_i (updates_i × V_i)` for those packets, but exact frequency, movement packet count, client impact, and other packet types must be measured. This is a structural cost comparison, not a benchmark.

Per-instance world memory/chunks, block journal size, startup/recovery work, entities, task count, player snapshot bytes, and UI/task fanout all add to one JVM. Creation spikes and failed/quarantined worlds consume resources. A shared main thread means one noisy instance can affect all concurrent matches. No linear scaling assumption is accepted.

### 11.2 Required operator budget before capacity testing

Before authorized soak work, the owner must set measurable limits for:

- p95/p99 and maximum MSPT/tick stalls during steady match, admission burst, world generation, reset, and recovery;
- heap/GC headroom, maximum loaded worlds/chunks, resident player count and entity/task/audience counts;
- world preparation and admission latency, restart recovery time, disk bytes/journal growth, backup retention and worst-case recovery work;
- packet volume/latency per player and acceptable effects during proxy or frontend outage;
- maximum concurrent matches and number of quarantines tolerated before admission is disabled.

Then test at 1, 2, 4, … up to a conservative candidate bound with eight players per full match and separately test warm idle, creation, reset, packet/mannequin renderers, entry bursts, partial failures, and cold unload. Repeat warm reuse at least 100 cycles and cold create/destroy separately. Keep raw metrics, environment/build hashes, configs, and outcomes. Choose cap below the first repeatable resource/SLO limit with explicit headroom; count quarantines against the finite cap. No numerical cap is specified here.

## 12. Decision register

Status definitions: **FIXED** user constraint; **RECOMMENDED** candidate only; **OWNER DECISION** requires approval; **OPEN/HIGH** blocker; **EVIDENCE** static or versioned fact only.

| ID | Topic | Current disposition | Required resolution / safe default |
|---|---|---|---|
| D01 | Option B and one backend JVM | **FIXED** | Preserve. No per-match processes or hosting units. |
| D02 | Frontend choice | **OWNER DECISION** | Keep Hub vs Minigames configurable; select exact existing frontend/Velocity ID and fallback before implementation. |
| D03 | Paper/Java matrix | **OPEN/HIGH** | Current project API 1.21.4 + Java 21; historical 1.21.1 statement is not reproduced. Pin exact server patch, API artifact, runtime/vendor/flags, client protocol; compile/live validate each claimed supported build before support claim. |
| D04 | Velocity matrix | **OPEN/HIGH** | Historical 3.3.0 docs and v4.3.1 source lookup are references only. Select exact Velocity server/API artifact and test event/message/route behavior. |
| D05 | Citizens build and linkage | **OPEN/HIGH** | Pin compatible Citizens build for selected Paper patch. Start backend without Citizens. Choose one JAR only if classloading passes; otherwise seek approval for split Paper artifacts. |
| D06 | Control-plane path | **OPEN/HIGH** | Prove pre-transfer request and response with no entrant/no backend players or explicitly seek approval for alternate route/service. No Redis/database/socket/new port is assumed. |
| D07 | Admission semantics | **FIXED + OPEN mechanism** | Backend is sole capacity authority; reservation before transfer preferred/required by corrected architecture. Do not replace with optimistic transfer without explicit approval and complete fallback saga. |
| D08 | Playerdata ownership | **OWNER DECISION / HIGH** | Declare isolated/shared playerdata and inventory sync plugins; identify frontend/backend owners and save order. Keep server-local checkpoints separate; no exact/cross-crash restore promise until exact-stack evidence. |
| D09 | Backend crash policy | **OWNER DECISION / HIGH** | Candidate is abort active matches, close admission, recover worlds behind barrier, quarantine ambiguous players/worlds; no automatic match resume. Define operator procedure and player messaging. |
| D10 | Journal schema, tile data, storage | **OPEN/HIGH** | Legacy journals stay untouched/quarantined. Approve canonical root, backups, full tile-state policy, WAL schema, durability model, manual legacy disposition. No world deletion on name match. |
| D11 | Fake entity/profile IDs | **OPEN/HIGH** | Backend-wide live-ID allocator, audience ledger, and safe reuse condition require exact-version packet capture plus client proof. Integer namespace choice remains unselected. |
| D12 | Packet/UI audiences | **FIXED acceptance requirement; OPEN implementation** | Per-instance viewers only; no match broadcast via `getOnlinePlayers()`. Audit clone, bossbar, chat, sounds, particles, title, action bar, swap, cleanup and transfers. |
| D13 | Cleanup/READY result | **FIXED safety requirement; OPEN contract** | Structured complete/failed/unknown; unknown quarantines; no ready/reuse/delete on best effort. Exact observable postconditions must be designed. |
| D14 | Config/admin policy | **OWNER DECISION** | Role-specific least privilege, audit/confirm, safe reload restrictions, force-start four-player rule, quarantine and recovery operations. No administrative bypass of integrity gates. |
| D15 | Resource budget/cap | **OWNER DECISION / OPEN** | Set SLOs and run authorized benchmark/soak. No instance/world cap guessed from source. |
| D16 | Return/drain/fallback | **OWNER DECISION / HIGH** | Choose Hub vs Minigames route, timeout/retry/fallback, source staging, planned finish/abort, wait-for-ack behavior, and unresolved-player handling. No false success. |
| D17 | New dependencies/artifacts/ports | **OWNER APPROVAL REQUIRED** | Any coordinator plugin, frontend bridge JAR, backend artifact split, API dependency, database, socket, broker, port, or external storage remains an option requiring explicit approval. |
| D18 | Security/forwarding | **OWNER DECISION / HIGH** | Confirm proxy forwarding mode, network/firewall trust, allowed server identities, secret handling/rotation if MAC is approved, rate limits, audit/privacy. Never ask for credentials in chat. |
| D19 | Folia | **FIXED unsupported** | Do not change support claim in this scope. |
| D20 | Existing operational records | **FIXED historical preservation** | Leave Phase 1.5/1.7 docs and any actual legacy journals unchanged; future manual review is an operator-owned separate action. |

## 13. Future experiments — falsifiable and unauthorized here

All experiments below require separate written authorization, disposable test systems, exact approved artifacts, and data-retention/privacy controls. **None ran in Phase 2.** Results must be labeled H (headless), P (live Paper), K (packet capture), C (human client), V (Velocity integration), or S (soak). A test plan is not a result.

| ID / tier | Question and setup | Falsifiable pass criteria | Fail / stop condition |
|---|---|---|---|
| E1 — exact compatibility (H/P/V) | Compile and clean-start the exact proposed Paper API/server/Java matrix; include target Citizens and Velocity builds; record hashes and logs. Test frontend role and backend role with Citizens absent/present. | Every claimed combination compiles and starts with no linkage errors; backend loads/recoveries without Citizens; frontend has expected binding behavior; results recorded per exact artifact. | Any unpinned artifact, startup linkage, API mismatch, or version gap invalidates support claim; stop and revise matrix/package. |
| E2 — pre-transfer control-plane round trip (V/P) | With no entrant connected, ask proxy coordinator to reserve and release a backend seat via the candidate `RegisteredServer` message route; repeat with backend having zero connected players; simulate full/unready backend and dropped/duplicate replies. | Backend records exactly one correlated reservation, proxy receives explicit backend application result, no seat commits as occupancy, and each request/reply is bounded/idempotent under tested conditions. | Send Boolean without backend result, missing reverse route, unbounded/unknown seat, or reliance on a player connection falsifies the proposed mechanism. No new service/port can be introduced without approval. |
| E3 — reservation / final-seat race (H/V/P) | Concurrent intents against the last seat; inject connection refusal after grant, quit, delayed arrival, stale token, duplicate/replay, backend restart. | `admitted + reservations ≤ 8`; exactly one valid grant; one commit only after arrival+safe teleport+recheck; terminal failures release once or remain explicit `UNKNOWN`; no false success. | Any overbooking, duplicate commit, reservation used as UI occupancy, unsafe staging, or silent expiry fails. |
| E4 — count/countdown behavior (H/P) | Exercise 3→4→5→8→9 admissions, pending reservations at threshold, late arrivals, departures below four, then threshold recross. | Fourth committed admission alone starts full countdown; late join preserves deadline; three cancels; recross restarts configured duration; count equals committed `n/8`; ninth rejected from full target. | Any reservation changes displayed/starting count, deadline reset, or source mismatch fails fixed behavior. |
| E5 — audience and fake-ID lifecycle (H/K/C) | Two or more concurrent instances; capture profile, spawn, movement, metadata, equipment, animation and removal per client; test viewers crossing instances, transfer/disconnect/reconnect, ID teardown/reuse. | Backend-wide simultaneously visible ID uniqueness; exact intended audience; all prior viewers receive removal; no cross-instance packets; no visible ghosts/collisions on separate human-client pass. | Any broadcast to non-viewer, unknown recipient state, reuse before required teardown, or client ghost fails. Packet capture cannot substitute for C tier. |
| E6 — playerdata ownership and restore (H/P/V) | On exact chosen stack and plugins, checkpoint before entry, transfer, alter backend inventory, return; cancel teleport and each restore step; disconnect/rejoin and restart at every checkpoint boundary. | Server-local location never crosses worlds; checkpoint retained until all defined steps are verified; repeated restore is idempotent with no item loss/duplication; field coverage and excluded fields match approved policy. | Shared/synchronized playerdata overwrite, unverified save order, missing checkpoint, duplication/loss, or claim of uncaptured fields blocks return guarantee. |
| E7 — journal/WAL and crash points (H/P) | Use disposable owned world; validate corrupt/truncated/unknown schema, missing world, wrong UUID/owner/path/checksum, duplicate coordinates, invalid tile data, disk failures; interrupt each WAL/apply/retire boundary. | Invalid preflight causes zero block writes and preserves original evidence; valid replay restores exact declared block/tile baseline idempotently; no READY before verification. | Any partial mutation after failed validation, evidence loss, world-name-only match, or unverified durable retirement blocks recovery feature. |
| E8 — cleanup/READY faults (P/K) | Inject each cleanup result: player return, reservation, task/callback, entity/hitbox, fake profile/viewer, UI, freeze, block/tile, journal persistence, chunk/unload. Retry partial cleanup. | Structured outcome reports each residual; unknown/failed keeps quarantined and blocks allocation/deletion; retry is safe; `READY` requires all declared invariants. | Any empty-map/exception-free inference to success, duplicate cleanup side effect, or premature READY fails. |
| E9 — role/admin/security (H/P/V) | Test invalid/missing role, Citizens absent/disabled/mismatched, wrong NPC ID or UUID, spoofed player messages, wrong server source/target, replay, oversize payload, command permissions, reload during match, force-start. | Fail closed before unsafe initialization; reject spoof/replay; only approved roles and permissions act; logs are bounded/redacted; no admin command bypasses world, recovery, or admission gates. | Role leakage, unauthorized action, client message route, sensitive log, live safety-config mutation, or below-four network start without approval fails. |
| E10 — backend/proxy/frontend crash and drain (P/V) | Planned drain and independent abrupt restart at every transfer/return stage; outage while two matches run; verify world and player records after restart. | Planned path truthfully reports each stage; backend games remain independent of frontend outage; crash enters approved abort/quarantine/recovery policy; no false arrival/return or world unload with dependencies. | Assuming callback after kill, claiming continuation/restore without durable state, or guessing saga outcome fails. |
| E11 — capacity/soak (S) | After owner defines SLOs, scale full 8-player matches and worlds on deployment-like hardware; measure 1/2/4/... concurrency; separate warm/cold and packet/mannequin; repeat ≥100 warm cycles. | Repeated runs meet predeclared MSPT/heap/disk/world/recovery/packet budgets with headroom; no monotonic unexplained resource growth; cap tied to measured envelope and includes quarantines. | No operator SLO, unrepeatable result, monotonic leak, or a cap inferred from one host/run means no cap/support claim. |
| E12 — Citizens binding lifecycle (P/V/C) | Create/bind/delete/recreate Citizens NPC on exact frontend; alter ID and UUID separately; reload/restart Citizens and frontend; click as authorized/unauthorized player. | Both stored identifiers match expected NPC; mismatch disables action and prompts audited rebind; only bound event submits intent. | Numeric ID-only identity, display-name route, stale rebinding, or unpinned Citizens build fails. |

No experiment can waive an owner decision. A passing API or integration experiment cannot alone establish filesystem power-loss durability or universal capacity.

## 14. Implementation and release gates (future, not authorization)

| Gate | Required before | Exit evidence / consequence |
|---|---|---|
| G0 — discovery owner review | Any runtime design/implementation authorization | Confirm D02–D20 ownership and decisions; freeze exact support matrix and test environment; approve only the specific dependencies/artifacts/ports needed. If unresolved, keep implementation blocked. |
| G1 — platform/control-plane proof | Proxy protocol or NPC bridge implementation | E1/E2 source/API and integration evidence; exact responder path including no entrant/no backend players; selected trust boundary. Failure means return to discovery or request approval for another mechanism. |
| G2 — recovery/playerdata contract | Any world reuse, return guarantee, or production admission | Legacy journal disposition plan; new WAL/tile-state design; playerdata authority, supported fields, restart policy, backups, and fail-closed operations. High risk remains blocked until evidence proves requirements on the chosen stack. |
| G3 — role/package boundary | Packaging/runtime implementation | Citizens build pinned; backend-without-Citizens and frontend role test plan accepted; one artifact only if verified, otherwise explicit approval for split artifacts. |
| G4 — isolation and ownership design | Multi-instance game-engine refactor | Every mutable manager/listener/task/entity/UI/packet path assigned; backend-wide fake-ID and recipient contract specified; exact client evidence plan. No implementation can treat world separation as sufficient. |
| G5 — admission implementation authorization | Backend ledger/allocator | Control path approved; reserve/commit/release and count invariants defined; frontend route/failure fallback approved. Preserve exact lowest-ID and 4–8 behavior. |
| G6 — cleanup/READY implementation authorization | Resource lifecycle | Structured cleanup outcomes, recovery identity, tile policy, and observable `READY` invariants accepted. Unknown must quarantine by design. |
| G7 — player return/drain implementation authorization | Cross-server restoration/returns | Exact field and owner policy; correlated app ack; restart/retry rules; approved fallback/drain; no exactly-once claim. |
| G8 — operations/security | Staging/production deployment | Role-specific config, protected server connectivity, permissions/audit, backup/quarantine/runbook, migration and rollback, and approved service/port inventory. |
| G9 — release/capacity | Release or numeric instance limit claim | E1–E12 applicable tests complete with artifacts and tier-labeled evidence; no open Critical/High risk hidden as “covered by planned test”; target hardware SLOs and repeated soak pass; owner signs off. |

**High-risk stop rule:** a planned test is not risk closure. If a test cannot prove the required outcome, or the chosen API/storage cannot provide enough observability, document the residual High risk and require an explicit product risk acceptance or a different approved architecture before implementation/release. Do not relabel it Medium because it is on a test plan.

## 15. Unresolved risks and non-claims

### 15.1 Critical/High risks still open

- **Critical — player state / backend loss:** current snapshots are memory-only and restore is destructive-before-verified. Shared playerdata and inventory plugin authority are unknown. Abrupt backend crash can lose the only in-memory state. No crash-safe return is supportable from present evidence.
- **Critical — unsafe legacy journal:** partial skips can be followed by clearing entries. Do not auto-restore or rewrite actual legacy evidence. A safe, versioned, tile-aware, identity-bound WAL is future work.
- **High — backend pre-reservation path:** candidate Velocity API messaging does not yet demonstrate an application-acknowledged round trip for a backend with no entrant/connected players.
- **High — fake entity IDs and audience:** repeated per-renderer ID start and global packet fanout are source facts; collision-safe allocation, exact recipients and safe reuse are unresolved.
- **High — cleanup/readiness:** current services do not provide a comprehensive structured success result. Best-effort cleanup cannot satisfy a network `READY` barrier without future ownership and verification work.
- **High — exact runtime/package matrix:** Paper/Java discrepancy plus unpinned Velocity/Citizens and NMS reflection prevents a compatibility promise.
- **High — admin/config bypass:** current `forcestart`, global setup/reset/reload and role-less bootstrap are not aligned with a strict network safety profile.
- **High — durability and restoration boundary:** file/Paper save calls do not prove stable storage or player-data recovery; filesystem and playerdata stack unknown.
- **High — planned drain and saga restart:** no current backend/proxy/frontend stage ownership, persistence, or restart reconciliation exists in source.
- **High — capacity/performance:** no measured concurrency envelope or operator resource budgets exist.

These are blockers, not claims that future testing automatically makes the product safe. A residual risk that cannot be reduced by experiments requires an explicit owner risk decision.

### 15.2 Explicit non-claims

No Phase 2 tests/builds/experiments/packet captures/server/proxy launches/benchmarks/production operations occurred. No API was compiled or run. No file or production player state/journal was inspected. No Citizens, Velocity, Java, or Paper runtime version is certified. No packet send proves client processing; no message send proves delivery; no connection proves application admission; no API file write proves durability; no Paper world save proves crash recovery; no stop callback is guaranteed after abrupt process death. No exact player restoration, exact-once transfer, match-resume-on-crash, numeric instance cap, or universal performance claim is made.

## 16. Source/reference ledger and work record

### Repository references

- `pom.xml` — Paper API and Java compiler release declarations.
- `src/main/resources/plugin.yml` — API version, optional dependency, command/permission metadata, Folia support flag.
- `docs/SETUP.md` — historical version and operational behavior claims; not Phase 2 reproduced.
- `src/main/java/dev/maceroulette/MaceRoulettePlugin.java` — global startup/shutdown composition.
- `src/main/java/dev/maceroulette/game/PlayerStateManager.java` — snapshot capture/restore.
- `src/main/java/dev/maceroulette/game/BlockJournal.java` — format-1 save/load/restore/clear.
- `src/main/java/dev/maceroulette/game/ArenaManager.java` — startup recovery, arena build/restore.
- `src/main/java/dev/maceroulette/game/LobbyManager.java` — lobby journal, signs/tile writes.
- `src/main/java/dev/maceroulette/game/clone/PacketCloneRenderer.java` and `src/main/java/dev/maceroulette/game/CloneManager.java` — clone ID, packet audience, renderer and cleanup.
- `src/main/java/dev/maceroulette/game/GameManager.java` — queue/countdown/start/force-start/cleanup/restore/join/quit.
- `src/main/java/dev/maceroulette/ui/UIManager.java`, `src/main/java/dev/maceroulette/game/SwapManager.java`, `src/main/java/dev/maceroulette/listener/ConnectionListener.java`, `src/main/java/dev/maceroulette/listener/MatchListener.java`, `src/main/java/dev/maceroulette/command/MaceRouletteCommand.java` — global output, event dispatch, admin operations.
- `src/test/java/dev/maceroulette/test/Tests.java`, `docs/TESTING.md`, `docs/network/TEST_PLAN.md` — existing test scope/catalog, not run in this phase.

### Public versioned references

- Paper 1.21.11 tag/tree and Paper 1.21.4 source tree: links in §4.1. Tag/tree presence is version evidence only.
- Velocity v4.3.1 API source for message event, connection request, server connection, registered server and message sink: links in §4.2. v4.3.1 is an inspected reference, not selected.
- CitizensAPI moving `master` README/POM/NPC/event sources: links in §4.3. Moving branch is not a pinned artifact.
- SkinsRestorer 15.12.6 `PlayerStorage`: link in §4.4.
- Previously fetched official references retained by the Phase 1.7 review include Paper 1.21.4 Entity Javadocs, Paper 1.21.1 Player Javadocs and issue #11572, Paper metadata docs, Velocity 3.3.0 API docs, and current Citizens docs. They remain version-limited references, not runtime guarantees.

### Phase 2 activity record

- The mandatory repository gate was previously recorded as passing on branch `arena/c7d1f856-minecraft`, HEAD `19d31578b81db6762333f242492bfc16f0817db9`.
- Phase 2 work consisted of read-only inspection of the documents/source listed above and public version/source lookups to GitHub-hosted authoritative repositories.
- No tests, builds, benchmarks, live experiments, server/proxy launches, packet captures, fault injection, production access, credentials, or runtime edits were performed.
- This specification is the only intended Phase 2 artifact. Historical documents and runtime files remain unchanged. No commit, push, merge, or publication is part of this task.
