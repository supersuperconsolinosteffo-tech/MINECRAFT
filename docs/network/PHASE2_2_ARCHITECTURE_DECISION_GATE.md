# Phase 2.2 — Architecture Decision Gate

**Date:** 2026-12-08 (UTC)
**Status:** Decision-gate record; documentation and read-only source inspection only. It authorizes no implementation, build, test, runtime experiment, deployment, production access, infrastructure change, push, or merge.
**Repository basis:** `/home/user/MINECRAFT`, branch `arena/c7d1f856-minecraft`, starting HEAD `cd67f753a00a49f1d3b26bf6020a19d5e796f188`; the required identity/clean-tree gate passed before this work.
**Authority:** Read with [Phase 2 discovery](PHASE2_DISCOVERY_SPECIFICATION.md), [Phase 2.1 gap closure](PHASE2_1_GAP_CLOSURE.md), [Phase 1.7 acceptance review](PHASE1_ACCEPTANCE_REVIEW.md), and [open decisions](OPEN_DECISIONS.md). This document consolidates architecture decisions supported by that record and targeted source inspection; it does not supersede historical audit/review documents or close their gates.

> **Fixed topology and behavior are preserved.** Option B remains the configurable existing Hub **or** Minigames Paper frontend → Velocity → exactly one dedicated Mace Roulette Paper backend. All concurrent logical matches remain inside that single backend JVM. No Paper process/container/server is created per match. Frontend, proxy and backend ownership boundaries and all fixed player-facing rules below are unchanged.

## 1. Gate outcome

**Disposition: architecture is documented for further owner review, but is not cleared for implementation.** The broad topology and backend ownership model are internally consistent with the fixed requirements. Source evidence supports several necessary design constraints and exposes that the current plugin is not network/multi-instance ready. It does **not** resolve the pre-transfer control channel, fake entity ID collision/retirement, durable player-state authority, exact platform/package matrix, operational budget, or several owner policies. Those are blockers, not implementation tasks to guess through.

The gate makes these decisions at the level evidence allows:

1. **Keep Option B and one backend JVM as fixed.** The frontend expresses entry intent only; Velocity transports/correlates; the backend is the sole matchmaking, reservation, admission, match, resource and cleanup authority.
2. **Retain backend-authoritative reservation-before-transfer as the required target ordering.** The exact mechanism is unresolved. The inspected Velocity `RegisteredServer` messaging path is not established as a playerless reservation RPC; Phase 2.1's exact-version source finding says its send implementation returns false when no connected player can carry the message. No alternate service/artifact/port is approved. Do not implement an optimistic transfer substitute without an explicit owner decision and a complete, revised rejection/return saga.
3. **Keep the fixed admission contract literal:** choose the lowest eligible numeric instance ID; capacity is 4–8 committed/admitted players; the fourth successful admission starts the countdown; later arrivals do not reset it; dropping below four cancels; a ninth is not admitted to a full instance; display actual admitted `n/8`; reservations consume capacity but not occupancy/countdown. Play Again excludes its source. If another match has no capacity, keep the eliminated player a non-playing source spectator through match end. Backend alone owns these states.
4. **No current fake-ID strategy is accepted as safe.** Source proves a renderer-local counter starting at 2,000,000 and packet fanout to every online backend player. It does not prove a collision-free namespace, exact recipients, client removal processing or safe reuse. Instance-scoped audiences and a backend-wide lifecycle ledger are target requirements, but the allocation/retirement mechanism remains blocked on exact-version/client evidence and an owner decision if proof is unavailable.
5. **Treat player restore as a staged, owner-local transaction, not “exact restore.”** Existing snapshots are process-local and finite; `restore()` removes the record before applying values and ignores the teleport Boolean. No cross-server playerdata authority or crash-safe restore is established. Keep frontend and backend checkpoints separate and apply each only on its owning server. The field policy, stale-write fence, storage and failure disposition require owner selection.
6. **Prefer initial abort/no-resume after abrupt backend loss, but mark it as a recommendation requiring owner approval.** Do not resume a live round from partial state. World recovery must be identity-bound and finish before `READY`; ambiguous players, records or resources stay unknown/quarantined. This does not solve player inventory recovery or establish a guarantee.
7. **Keep legacy format-1 journals manual-only and immutable.** Never auto-restore, migrate, delete, or overwrite them by world name. A future versioned, fully preflighted journal/WAL must prove instance/world UUID/owner/path, block and tile policy, and recovery completion before admission. No filesystem durability claim is made.
8. **Keep one Paper artifact conditional.** A role-gated artifact with a lazy frontend-only Citizens adapter is preferred only if exact classloading/startup tests show the backend starts and recovers without Citizens. Otherwise owner approval is required for a split frontend bridge and backend artifact. The topology and one backend JVM do not change.
9. **No compatibility or capacity claim.** Maven targets Paper API 1.21.4 with Java release 21; source comments cite Paper 1.21.1/Java 21; `api-version: '1.21'` does not establish a supported matrix. Velocity/Citizens references are not selected deployment builds. No numeric instance cap is justified absent operator SLOs and target-hardware measurements.

No High/Critical risk is closed by this gate or by a planned experiment. Phase 1.7 remains **CONDITIONALLY ACCEPTED — SPECIFIC GATES REQUIRED**; this Phase 2.2 record is not runtime authorization.

## 2. Evidence basis and confidence limits

Labels used below:

- **[SOURCE FACT]** Directly inspected repository source/metadata at the stated checkout; not runtime behavior.
- **[PHASE 2.1 VERSIONED FACT]** Exact external-source finding documented in the Phase 2.1 evidence ledger; limited to that revision.
- **[INFERENCE]** Consequence of stated facts, not an observed test result.
- **[RECOMMENDATION]** Proposed safe design, not implemented or owner-approved unless explicitly stated.
- **[OWNER DECISION]** Product/operator choice not answerable from source.
- **[UNRESOLVED]** Required mechanism/evidence is absent; treat as unknown, not success.
- **[FUTURE GATE]** Evidence needed later; not executed or authorized here.

### 2.1 Targeted repository evidence inspected for this gate

| Source | Inspected fact | Architecture consequence / limit |
|---|---|---|
| `MaceRoulettePlugin.onEnable/onDisable()` and `plugin.yml` | **[SOURCE FACT]** Startup creates global singletons for game, arena/lobby, clone, mace, freeze, swap, elimination, UI and player-state services, registers global listeners/tasks, and prepares the configured arena/lobby. Metadata has no Citizens adapter or frontend/backend role; SkinsRestorer is optional; Folia is unsupported. | Current artifact is a single-match plugin, not safe to install unchanged on either network role. Role validation must precede role-specific service construction. This inspection did not run the plugin. |
| `pom.xml` and source comments | **[SOURCE FACT]** Maven declares `paper-api:1.21.4-R0.1-SNAPSHOT` and Java release 21. `MaceRoulettePlugin` comments refer to Paper 1.21.1+/Java 21. | These facts conflict as support evidence; neither is a complete tested compatibility matrix. No minimum version is selected here. |
| `ConfigModel` | **[SOURCE FACT]** Configurable defaults/ranges include min players 4 and max 8, but minimum can be set below four; no network role, instance resource cap, proxy, or recovery policy is represented in the inspected model. | Network config must enforce the fixed four-player floor irrespective of existing legacy options. Capacity values and role/security policy require future explicit design and approval. |
| `PlayerStateManager` | **[SOURCE FACT]** Snapshot map is in memory. It includes game mode, local Bukkit location, inventory contents, armor/offhand, health, hunger/saturation, XP, effects, flight flags/speeds, glow and fire ticks. `restore()` removes the snapshot at entry, applies mutations, conditionally teleports, ignores teleport success and returns true; the inspected record omits cursor and other server/plugin properties. | No crash durability, full-state or cross-server restore claim. Retain checkpoint until verified field outcomes; never apply a source-server `Location` on another server. Define unsupported fields explicitly. |
| `BlockJournal` | **[SOURCE FACT]** Format-1 YAML stores world-name/coordinates/block-data strings; saves directly to the target file; load skips malformed entries; restore skips missing worlds/invalid block data and then clears its in-memory entries. | Not an acceptable network recovery authority. Any replacement needs whole-document preflight and identity-bound, evidence-preserving recovery. No journal data was accessed or modified. |
| `PacketCloneRenderer` | **[SOURCE FACT]** Each renderer initializes `nextEntityId` to `2_000_000` and increments locally; clone packet sends/removals use `sendToAll()`, which iterates `Bukkit.getOnlinePlayers()`. | Multiple renderers can allocate overlapping values and viewers are globally selected. No collision, client processing, exact-viewer or safe-reuse conclusion follows. |
| `UIManager`, `ItemFactory`, `MaceManager` | **[SOURCE FACT]** UI includes process-wide player broadcasts and hide-all; item factory purges game-tagged items across several inventory slots; mace manager tracks display entities and scheduled work. | Per-instance cleanup must include audiences, exact item ownership, entities and tasks, not just worlds. Targeted inspection is not an exhaustive external-plugin/runtime inventory. |
| Phase 2.1 source ledger and gap closure | **[PHASE 2.1 VERSIONED FACT]** Velocity v4.3.1 `RegisteredServer.sendPluginMessage` implementation requires a connected player carrier and returns false if none is available; a connection write/send result is not a backend application result. Paper's entity counter API and packet field data do not prove a safe synthetic ID range/client behavior. | The existing candidate does not establish a backend reply path when there are zero backend players. The exact version limitation must not be extrapolated to every Velocity release. See Phase 2.1 §3–5 and §14 for immutable references. |

**Inspection boundary:** this was targeted static inspection to test the Phase 2.1 findings and refine architecture decisions. It was not an exhaustive source audit and does not claim runtime behavior. No `BlockJournal` file, live server, playerdata, credential, or production system was accessed.

## 3. Fixed architecture contract

The following is carried forward unchanged from user-fixed requirements and Phase 1/2 records; it is not a fresh recommendation or open choice:

- **Topology:** configurable existing Hub or Minigames Paper frontend with Citizens NPC → Velocity → exactly one dedicated Mace Roulette Paper backend.
- **Process boundary:** every concurrent logical match is an isolated instance inside that single backend Paper JVM; no per-match process, container, server or hosting allocation.
- **Authority:** frontend owns NPC binding (numeric ID **and** UUID) and entry intent only; Velocity owns transport coordination only; backend owns matchmaking, reservation, membership, lifecycle, worlds, arenas, player snapshots, spectators, audiences, tasks, restoration and cleanup. Active backend matches continue during frontend outage.
- **Allocation:** select the lowest numeric ID among currently eligible, READY, accepting instances with capacity. Population is not a tie-breaker. An unready, full, resetting or quarantined instance is ineligible.
- **Capacity and countdown:** 4–8 admitted players; fourth successful commit starts countdown; late admission does not reset its deadline; departure below four cancels it; reaching four again starts a fresh countdown; ninth is rejected from a full instance. Every count surface uses admitted `n/8`, never reservation count.
- **Membership:** reservation consumes a seat but is not membership. Commit follows successful target arrival, safe backend lobby placement and fresh token/readiness/player checks. Release is authoritative and exactly once; a timeout/send result alone does not establish it.
- **Rejoin/spectator:** Play Again excludes the source instance and does not detach the source spectator until another target commits. If no alternate capacity exists, preserve a safe, non-interacting source spectator until the source match ends. Back/automatic return must distinguish transport from destination application acknowledgement.
- **Safety:** per-instance resources and audiences; cleanup/restoration uncertainty quarantines; legacy BlockJournal is not trusted for recovery; Folia remains unsupported.

## 4. Decision records and unresolved mechanisms

### D-A — pre-transfer control plane

**Decision:** keep backend-authoritative reservation-before-transfer as the required design target. **Mechanism: UNRESOLVED / BLOCKING.**

- **Evidence:** Phase 2.1's exact Velocity v4.3.1 implementation finding limits the registered-server send path when no backend player can carry it. `true` from a message write does not prove backend receipt, reservation, durability, or reply. Player-carried messages are not a demonstrated pre-transfer RPC when the entrant is not yet on the backend.
- **Recommendation:** do not use the existing candidate as if it were an application-acknowledged no-player control channel. Define request, authenticated source, backend grant/reject, correlated result, idempotency, expiry, restart query and safe failure at both owners before implementation.
- **Options still requiring explicit owner choice:** (a) approve and design an independent control plane/store/service/artifact/port, with security/operations and failure modes; (b) commission further exact-version design/evidence for a no-player path if one is proposed; or (c) explicitly reconsider pre-transfer reservation and authorize a separately reviewed optimistic-transfer saga. Option (c) changes the required ordering and cannot be silently substituted. No database, Redis, socket, broker, port, new artifact or dependency is selected by this document.
- **Failure rule:** send false means no grant is established; send true without backend application result is unknown; lost grant/ack is reconciled from backend authority; transfer failure does not itself release a backend lease unless backend records release/expiry; arrival without a current token is not admission. Unknown stays pending/visible and cannot become success by timeout.
- **Owner decision:** approve a control-plane path within the fixed topology or explicitly decide whether a non-pre-reservation alternative may be designed. Until then block entry implementation. Phase 2.1 CP-1 and G-CP remain open.

### D-B — fake player IDs, profiles and audience lifecycle

**Decision:** require instance-scoped viewers and a backend-wide live lifecycle owner; **no ID allocator, namespace or reuse policy is selected or accepted as safe.**

- **Evidence:** the current renderer-local counter begins at 2,000,000, so separate renderer instances do not coordinate. Current sends include non-viewers via all-online iteration. Phase 2.1 distinguishes entity ID from profile UUID and documents that Paper's native ID-counter API/protocol field does not establish a disjoint fake range, client processing, removal or reuse safety.
- **Recommendation:** track profile and entity state independently per recipient (profile announced, entity spawned/updated, removal issued, recipient disconnected/changed instance). Retain/quarantine uncertain IDs; do not reuse on map clear or send attempt alone. Keep renderer packets separate from Bukkit entity IDs and treat partial sends/removals as unknown.
- **Unresolved safety decision:** exact Paper/client/proxy matrix and packet capture plus separate real-client inspection are required. If no defensible collision/retirement strategy can be proven, owner must decide whether packet clones are unsupported in network mode or approve a different renderer/product behavior. No negative-ID convention, reflection, reserved range, or reuse interval is assumed.
- **Targeted future evidence:** concurrent instances; native entity creation while fake IDs are live; per-client profile/entity packet capture through join/leave/visibility/transfer/disconnect/reconnect; retirement/exhaustion; human-client ghost/appearance check. None was run.

### D-C — player-state checkpoint, restore and fencing

**Decision:** local ownership stays with each Paper server; do not claim exact, cross-server or crash-safe restoration. **Field policy, persistence and data authority remain OPEN/HIGH.**

- **Evidence:** `PlayerStateManager.Snapshot` is memory-only and finite. Current restore removes the record before application and ignores teleport success. Captured `Location` is tied to the source server. Existing record does not represent the cursor or arbitrary plugin/server state. Shared playerdata/synchronization plugins and save order are not selected.
- **Recommendation:** distinct frontend pre-entry and backend-local checkpoints; server-local location never crosses servers. Use a durable staged lifecycle with per-field results and retain the checkpoint until verified restore plus destination application acknowledgement. Require a monotonic player epoch/lease or equivalent compare-before-apply fence so an old snapshot cannot overwrite newer legitimate state. A UUID or request ID alone is not a stale-write fence. On conflict, stop and surface it rather than overwriting.
- **Owner decisions:** identify data authority and exact inventory/playerdata plugins/configurations; choose captured fields and explicit exclusions (cursor, vehicle/passengers, ender chest, attributes, scoreboard/team, permissions, advancements/statistics, PDC/economy/third-party state, offline players); define health/max-health and write/save ordering; choose crash policy, retention/privacy and manual recovery path.
- **Gate:** exact-stack failure/restart tests for every supported field, disconnected/rejoined players, newer-state conflict, duplicate retries and checkpoint retirement. No such test was run.

### D-D — crash, WAL/world recovery, cleanup and `READY`

**Decision:** worlds recover only behind a fail-closed identity/recovery barrier; cleanup with unknown outcomes is quarantined. **Initial match abort/no-resume is recommended but awaits owner approval.**

- **Crash policy recommendation:** after abrupt backend loss, abort rather than resume live match. Do not reconstruct gameplay from partial timers/session/packet state. On restart, close admission, fence the old generation, recover only precisely identified worlds from approved records, and quarantine ambiguous players, journals, resources and transfers. This does not recover volatile player snapshots.
- **World and journal rule:** never apply legacy format-1 journal records automatically; preserve them for manual operator disposition. New records require whole-file/schema/count/checksum/coordinate/tile preflight and binding to instance ID, generated world name, world UUID, owner marker and canonical path before any write. Preserve original evidence through verified recovery. Tile policy must cover signs/other tile state or exclude them from managed scope. Filesystem flush/rename/power-loss properties must be evidenced on selected storage; no universal durability claim.
- **Cleanup/READY rule:** catalog all owned resources (members/reservations/spectators/checkpoints, callbacks/tasks, real entities/hitboxes/displays, fake profile/entity recipients, UI viewers, freezes/items, blocks/tiles, journals, chunks/world/path and return dependencies). Each result is complete/failed/unknown. Only independently verifiable completion can pass `READY`; unknown blocks admission, reuse and deletion. The Phase 2.1 resource inventory is source-bounded, not proven exhaustive for deployed third-party plugins.
- **Owner decisions:** approve abort/no-resume vs manual quarantine treatment or separately authorize a resume project; approve WAL schema/root/filesystem/backups/retention and legacy manual process; specify cleanup evidence and authorized quarantine disposition.
- **No filesystem, restart, crash or recovery experiment was performed.**

### D-E — Citizens and artifact boundary

**Decision:** frontend-only Citizens integration; **single Paper artifact is conditional, split artifact requires approval if needed.**

- **Evidence:** current plugin has no Citizens adapter, role bootstrap or Citizens metadata. Phase 2.1 records moving/current Citizens API evidence but no exact compatible build or classloading result.
- **Recommendation:** validate role before constructing match/world services. Keep all Citizens types behind a lazy frontend-only adapter. A one-Paper-artifact design is acceptable only after exact startup/linkage evidence shows backend operation with Citizens absent. If it fails, seek explicit approval for a frontend bridge artifact and backend match artifact. The Velocity coordinator remains separately required by the approved topology; no artifact additions are silently approved here.
- **Owner decisions/gates:** pin Citizens/Paper pair; choose artifact distribution only after classloading evidence; test bound numeric ID + UUID across NPC delete/recreate/rebind/restart. No Citizens code was added and no startup test was run.

### D-F — versions, security, capacity and operations

**Decision:** no supported compatibility matrix, security deployment profile, numeric resource cap or return/drain policy is selected.

- **Versions:** Maven API 1.21.4/Java 21, comments citing Paper 1.21.1+, historical claims and metadata are not a certified support matrix. Pin exact Paper server/API, Java vendor/runtime, Velocity server/API, Citizens build and client protocol; test the exact combinations. NMS clones need packet and client evidence. Folia remains unsupported.
- **Security/roles:** define fixed server IDs/roles, forwarding mode and proxy trust/firewall, message source validation, permissions/admin matrix, request size/rates/replay, audit/redaction, secret policy if applicable, and backend exposure. No credentials or secrets were accessed or requested. Existing setup/reset/reload/forcestart operations cannot bypass recovery, ownership, four-player, or quarantine invariants.
- **Capacity:** one backend is one shared JVM/main-thread and failure domain. Operator must set p95/p99 MSPT, heap/GC, world/chunk, disk/recovery, packet/player and quarantine budgets before a target-hardware soak. No instance cap or preparation limit is inferred.
- **Return/operations:** choose Hub vs Minigames, Velocity IDs, destination/fallback, timeouts/retries, source staging, finish/abort drain, wait-for-application-ack policy, unresolved player handling, backups and manual quarantine runbook. A planned drain is not an abrupt-crash guarantee.
- **No exact compatibility, security, capacity, deployment or recovery test was run.**

## 5. Owner decisions that block implementation

This table makes explicit the decisions that evidence cannot settle. It is a Phase 2.2 roll-up of Phase 2 D02–D20 and Phase 2.1 O1–O14, not a replacement for their detailed gate definitions.

| Gate | Owner decision / input still required | Blocks |
|---|---|---|
| OD-1 Frontend/route | Select Hub or Minigames; exact Velocity server IDs, return destination and permitted fallbacks. | NPC route, return and deployment config. |
| OD-2 Control plane | Approve exact pre-transfer backend request/grant/response mechanism and trust boundary; or explicitly authorize a separately designed alternative. Any external store/service/port/artifact/dependency requires approval. | Reservation, entry protocol and allocator integration. |
| OD-3 Platform | Pin exact Paper server/API, Java runtime/vendor, Velocity server/API, Citizens build and supported client protocol. | Compile/start/support claims, NMS and proxy implementation. |
| OD-4 Packaging | Approve one role-gated Paper artifact only if backend-without-Citizens evidence passes; otherwise decide split frontend/backend Paper artifacts. | Paper release artifacts and dependency graph. |
| OD-5 Playerdata | Name authority/plugins/save order, field set/exclusions, location ownership, stale-write fence, checkpoint store/retention/privacy and offline/crash conflict policy. | Player restore, entry/return guarantees and crash messaging. |
| OD-6 Crash/drain | Choose abort/no-resume with player/world disposition, manual quarantine, or separately scoped match-resume project; define planned finish/abort and return wait policy. | Restart reconciliation, drain, claims about player/match continuity. |
| OD-7 Recovery/storage | Approve new journal/WAL schema, canonical managed root, filesystem/durability evidence, tile-state policy, backup/retention and manual legacy-journal procedure. | World creation, recovery, reset, readiness and deletion. |
| OD-8 Fake clients | Accept exact ID collision/retirement evidence; if unavailable, decide whether packet clones are unsupported or choose another renderer. | Packet renderer and multi-instance release. |
| OD-9 Roles/security/admin | Define forwarding/firewall/source trust, server roles, command/permission matrix, audit/privacy, secret handling, setup/reset/reload/forcestart/quarantine controls. | Role bootstrap and network action authorization. |
| OD-10 Resource/operations | Specify target hardware and SLOs; cap/quarantine budget; warm/cold policy; recovery and operator diagnostics/runbook. | Numerical caps, production readiness and lifecycle policy. |
| OD-11 Transfer/return | Set reservation TTL, timeout/retry, safe transit staging, unavailable destination/fallback, spectator return and terminal manual action. | Entry/rejection/Play Again/Back/automatic return behavior beyond fixed invariants. |
| OD-12 Release authority | Separately authorize implementation only after applicable gates; define future test systems, data controls and release sign-off. | Any production-code change or runtime experiment. |

Until the relevant decision is recorded, the safe state is **not implemented / unavailable / pending / unknown**, according to the resource; do not silently default, count a reservation as occupancy, report transport as admission, or clear quarantine.

## 6. Traceability to existing decisions and acceptance

| Fixed/decision topic | Authority in this record | Existing trace |
|---|---|---|
| Option B; one backend JVM; role ownership | §3 | `OPEN_DECISIONS.md` §§1, 5; `ARCHITECTURE.md` §§1–2; Phase 1.7 T1–T3; Phase 2 D01. |
| Numeric NPC ID + UUID; lowest eligible instance | §3 | `OPEN_DECISIONS.md` §1; `ARCHITECTURE.md` §§1, 4, 6; Phase 2 D02/D12. |
| 4–8, countdown at four, late-join deadline, below-four cancellation, actual `n/8`, reservations excluded | §3 | `OPEN_DECISIONS.md` §1; `ARCHITECTURE.md` §§1, 4; `TEST_PLAN.md` §§3, 9; Phase 2 D07/E3–E4. |
| Play Again source exclusion and no-capacity spectator | §3 | `OPEN_DECISIONS.md` §§1, 5; `ARCHITECTURE.md` §§4, 10; Phase 2.1 §8. |
| Pre-transfer control plane | §4 D-A | Phase 2.1 §§3, 11–12 (CP-1/G-CP, R1); Phase 2 D06/E2/G1. |
| Fake IDs, viewer scope, reuse | §4 D-B | Phase 2.1 §§4, 6 (A2/R2/G-ID); Phase 2 D11–D12/E5/G4. |
| Player state and stale writes | §4 D-C | Phase 2.1 §§5, 7, 11 (A4/R3/R11/G-PLAYER); Phase 2 D08/E6/G2/G7. |
| Journal/WAL/tile/READY/crash policy | §4 D-D | Phase 2.1 §§6–7, 11 (A1/A5/A7, R4/R5/R12, G-RECOVERY/G-READY/G-CRASH); Phase 2 D09–D10/D13/E7–E8/E10. |
| Citizens and exact compatibility | §4 D-E/D-F | Phase 2.1 §§11–12 (A6/R6/G-VERSIONS); Phase 2 D03–D05/D17/D19/E1/E9/E12. |
| Security, capacity, operations | §4 D-F | Phase 2.1 §§9, 11–12 (R7–R10, R13–R14, G-ROLES/G-SECURITY/G-CAPACITY/G-OPS); Phase 2 D14–D18/E9/E11. |
| Historical Phase 1.5 / 1.7 status | §1 and this document's scope | Historical audit/review documents remain unchanged. Phase 1.7 verdict remains conditionally accepted for discovery only. |

## 7. Remaining gates and future evidence (not performed)

The following are **future gates**, not a new authorization or a statement that all tests are currently actionable. Owner approvals and exact artifacts must precede any separately authorized execution.

1. **Control plane:** exact no-player request and backend application grant/reject path; full/unready, dropped/duplicate reply, zero backend players, source forgery, restart and expiry. Failure returns to owner review; no silent optimistic transfer.
2. **Version/package:** immutable artifact hashes and exact Paper/Java/Velocity/Citizens/client matrix; frontend correct/missing Citizens; backend without Citizens; classloading and role separation.
3. **Journal/world:** legacy records untouched/manual only; disposable owned world; full invalid preflight zero writes and evidence preservation; tile-state exactness; interrupted WAL/recovery; restart before `READY`; filesystem limitations explicitly measured.
4. **Admission:** last-seat race and duplicate/replay, join/quit/late arrival, stale generation, transfer failure after grant, safe teleport failure, source exclusion, 4/8/9 boundaries and countdown recross; verify `admitted + reservations ≤ 8` and only commit after arrival + safe placement + fresh check.
5. **Fake entity/audience:** concurrent instances, native entity creation, exact per-recipient profile/entity packets and removal, viewer transition/reconnect, no premature ID reuse, separate human-client verification.
6. **Player state/saga:** exact plugins and playerdata authority; fail each field/teleport/write; newer-state conflict; disconnect/rejoin; independently restart each role; verify no item loss/duplication and no cross-server location; keep unknowns visible.
7. **Cleanup/operations:** injected failures across player/checkpoint, reservation, task/callback, entity/hitbox/display, packet/viewer, UI, freeze/items, block/tile/journal, chunks/unload; structured residuals; no `READY`, reuse or deletion when any result is unknown.
8. **Capacity/security/release:** owner-specified SLOs and threat model; rate/replay/role/admin tests; target-hardware repeated full-match and warm/cold soak (including at least 100 warm cycles, per existing plan); resource cap includes quarantines. Exact evidence and owner acceptance required.

No future experiment listed above ran in this phase. API existence, source inspection, a send Boolean, no exception, or an empty collection is not a substitute for the required observation.

## 8. Documentation and validation record

- New authority: this Phase 2.2 decision-gate document. Supporting pointers/status will be added to `README.md`, `ARCHITECTURE.md`, `IMPLEMENTATION_ROADMAP.md`, and `OPEN_DECISIONS.md` only where they clarify the current gate; Phase 1.5 audit, Phase 1.7 review, Phase 1.6 corrected architecture, and Phase 2/2.1 evidence records remain byte-identical.
- Validation is limited to repository identity/status checks, link/anchor consistency checks, decision traceability/consistency review, Markdown-only diff verification, and historical-file integrity checks. Builds/tests are expressly out of scope.
- Final validation and commit details are recorded in the task completion report, not pre-asserted here.

## 9. Decision-gate verdict

**VERDICT C — ARCHITECTURE NOT CLEARED FOR IMPLEMENTATION; OWNER DECISIONS AND EVIDENCE GATES REMAIN OPEN.**
