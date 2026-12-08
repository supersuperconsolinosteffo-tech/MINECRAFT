# Phase 1.6 — Corrected Architecture and Risk Resolution

**Purpose and authority.** This Phase 1.6 correction resolves the seven findings in [`PHASE1_ADVERSARIAL_AUDIT.md`](PHASE1_ADVERSARIAL_AUDIT.md) at the documentation/design level. It supplements, and where explicitly stated supersedes, conditional implementation sequencing in [`PHASE1_TECHNICAL_DESIGN.md`](PHASE1_TECHNICAL_DESIGN.md). The historical audit and original proposal remain unchanged apart from a clearly marked status/reference notice in the proposal. This is not runtime implementation authorization.

**Scope record.** Source inspection, official documentation/API research, failure analysis and Markdown changes under `docs/network/` only. No source, test, dependency, config, plugin metadata, JAR or runtime files are changed. No tests, builds, experiments, packet captures, benchmarks, deployments, production access or credentials were used.

## 1. Decision vocabulary and authority

Every substantive recommendation in this document uses one of the following labels:

- **[CONFIRMED REQUIREMENT]** User-fixed constraint or accepted behavior; not reopened here.
- **[RECOMMENDED ARCHITECTURE]** Preferred safe design, not implemented or runtime-proven.
- **[PROPOSED IMPLEMENTATION DETAIL]** Candidate mechanism that requires code review and acceptance tests.
- **[UNVERIFIED ASSUMPTION]** Claim needing exact-version, deployment, filesystem or integration evidence.
- **[USER DECISION REQUIRED]** Product/operator choice that repository/API evidence cannot settle.

If a recommendation depends on an unverified assumption or user decision, it is a gate rather than a compatibility claim. No finding is marked “implemented” or “closed by test.”

## 2. Fixed topology and behavior

- **[CONFIRMED REQUIREMENT]** Option B: a configurable existing Hub or Minigames Paper front end with a Citizens NPC → Velocity → exactly one dedicated Paper backend.
- **[CONFIRMED REQUIREMENT]** Every concurrent logical match remains an instance in that backend's single Paper JVM; never a per-match server, process, container or allocation.
- **[CONFIRMED REQUIREMENT]** Front end owns NPC identity and entry intent only; backend is sole authority for admission, membership, match state, instances, worlds, audiences, spectators, restoration and cleanup; Velocity coordinates transport only.
- **[CONFIRMED REQUIREMENT]** Pair Citizens numeric ID with UUID. Select the lowest numeric eligible instance ID. Keep instance resources/audiences independent; 4–8 admitted players, countdown at four, late joins do not reset it, below four cancels, ninth rejected from a full instance, and UI shows actual admitted `n/8`. A reservation is not membership. Play Again excludes its source instance. Safe spectator/return is required. Restoration or cleanup uncertainty quarantines.
- **[CONFIRMED REQUIREMENT]** Legacy BlockJournal files remain quarantined for manual review. Never automatically restore because a world name matches; during this phase do not delete, migrate or modify actual journal files.
- **[CONFIRMED REQUIREMENT]** Folia remains unsupported. No exactly-once transfer claim is made across abrupt process, proxy, node or storage failure.

## 3. Findings and disposition summary

| Finding | Source-backed issue | Phase 1.6 disposition | Remaining release blocker |
|---|---|---|---|
| A1 — legacy journal | `restore()` skips unresolved/invalid entries and clears all in-memory entries; arena/lobby callers save afterward. | **[RECOMMENDED ARCHITECTURE]** Quarantine legacy arena and lobby files immutably for manual operator review; use only a new versioned, fully validated, fail-closed recovery design for future data. | Manual disposition/runbook and new-recovery fault-injection proof; no actual journal file was inspected or changed in this phase. |
| A2 — packet clones | Each renderer initializes IDs at 2,000,000; packet send helper iterates every online player; profile/entity updates and removals use that helper. | **[RECOMMENDED ARCHITECTURE]** Exact viewer ownership plus backend-wide live fake-ID ownership and verified removal/quiescence before release. | Exact target-version protocol/client behavior, packet capture and real-client proof; ID allocation mechanism remains unselected. |
| A3 — admission ordering | Detailed entry protocol transfers first; backend reserves after context/arrival, leaving capacity-race rejection saga incomplete. | **[RECOMMENDED ARCHITECTURE]** Obtain backend-authoritative short-lived reservation before proxy starts transfer; only arrival+safe teleport+revalidation commits occupancy. | Exact backend-to-proxy reservation transport and timeout/reconciliation protocol; no proxy implementation or experiment. |
| A4 — player restore | Snapshots are in-memory; restore removes record before mutation and ignores teleport result. Playerdata cross-server authority is not established. | **[RECOMMENDED ARCHITECTURE]** Durable staged/idempotent restore; retain checkpoint until every required step is verified; separate server-local location from portable player state. | Field policy, storage/save ordering, deployed inventory plugins and restart semantics require user/operator decisions and exact-stack tests. |
| A5 — cleanup/READY | Cleanup APIs expose weak or ignored outcomes; `READY` cannot be inferred from best-effort calls/empty collections. | **[RECOMMENDED ARCHITECTURE]** Structured per-resource outcomes; monotonic cleanup; uncertainty blocks `READY`, reuse and deletion. | Fault injection and independently verifiable cleanup inventory, including tile data and viewers. |
| A6 — compatibility/classloading | Paper/Java versions conflict in project evidence; Velocity/Citizens references are not pinned; metadata alone does not prove optional classloading. | **[RECOMMENDED ARCHITECTURE]** Pin exact artifacts before claims; lazy Citizens adapter only if no-Citizens backend launch passes, else separate frontend bridge artifact. | Selected matrix and compile/startup/integration evidence. |
| A7 — transfer lifecycle | Ownership, expiry and restart reconciliation of return/checkpoint acknowledgements are underspecified. | **[RECOMMENDED ARCHITECTURE]** Explicit durable owner for each saga stage; unknown outcomes reconcile from records, never inferred as success. | State schema, retention/expiry, retry/fallback and restart tests, plus operator decisions. |

## 4. A1 — Fail-closed, versioned world recovery

### 4.1 Legacy journals

- **[CONFIRMED REQUIREMENT]** Existing legacy BlockJournal files must remain quarantined for manual review. Name equality is not world ownership. This phase must not touch any actual journal file.
- **[RECOMMENDED ARCHITECTURE]** Startup detects legacy format as an unresolved recovery condition, disables affected instance admission, and preserves original bytes and location. Do not call legacy `restore()`, `clear()`, `save()`, migrate, rename, delete or overwrite the evidence automatically.
- **[PROPOSED IMPLEMENTATION DETAIL]** Record a read-only inventory (path, byte length, cryptographic hash, detected format, observed timestamp where available) in a separate operator report; do not place report data back into or rewrite the journal. Access controls and retention are operator-defined.
- **[USER DECISION REQUIRED]** An operator must approve a manual disposition workflow for each legacy file. A safe runbook must identify the candidate world by independently verified identity/path and backup, inspect entries, and record the operator's explicit decision. No future automatic restore is permitted merely because names match.

### 4.2 New recovery format

- **[RECOMMENDED ARCHITECTURE]** New journal/WAL is versioned and bound to instance ID, generated world name, world UUID, owner marker, canonical managed-root path, schema, record count, checksum, tile-state policy and restore generation. Validate the *entire* manifest and journal, including duplicate coordinates, bounds, block/tile serialization and identity, before the first world write.
- **[RECOMMENDED ARCHITECTURE]** Any unknown version, parse error, mismatch, missing world, invalid entry, failed durability step or incomplete restore produces zero mutation where detected at preflight, retains all evidence and quarantines. Never skip one record and retire the rest.
- **[PROPOSED IMPLEMENTATION DETAIL]** Use durable preimages before mutation, a write/restore state machine, retained prior generation and atomic replacement only where the chosen filesystem guarantees are verified. Replay must be idempotent; original evidence is retired only after a full verified restore and operator-appropriate retention.
- **[UNVERIFIED ASSUMPTION]** Atomic rename, flush/fsync and power-loss durability depend on actual filesystem, mount and storage behavior; API/file operations alone do not prove them.
- **[PROPOSED IMPLEMENTATION DETAIL]** Recovery runs before allocator/listener admission. Only a complete structured recovery result can advance an instance to preparation/`READY`.

## 5. A2 — Clone audience and backend-wide fake-ID lifecycle

- **[RECOMMENDED ARCHITECTURE]** Store each clone's exact intended viewer set and, separately, the viewers that actually received profile announcement and entity spawn. Movement, metadata, equipment, animation, profile refresh, entity removal and profile removal go only to the relevant recorded viewers. On viewer disconnect, transfer or detach, reconcile its recorded state explicitly.
- **[RECOMMENDED ARCHITECTURE]** Use one backend-scoped fake entity ID allocator/lifecycle service shared by every renderer. Maintain a live ownership registry and do not release an ID until removal has been successfully issued to every prior viewer and the selected safe-reuse condition is satisfied. Any uncertain send/removal retains/quarantines the ID and associated clone state.
- **[PROPOSED IMPLEMENTATION DETAIL]** Allocate profile UUIDs and entity IDs as distinct namespaces; index clone owner UUID, instance ID, entity ID, profile UUID, spawned status, and viewers. Teardown is a staged operation: stop updates → send removals to recorded recipients → record results → release ID only when the reuse gate passes.
- **[UNVERIFIED ASSUMPTION]** Current protocol material establishes an integer entity ID field, but does not establish that negative IDs, reflection into entity counters, or any particular disjoint range is safe for the exact Paper/NMS/client packet sequence. Do not choose these mechanisms on community guidance alone.
- **[PROPOSED IMPLEMENTATION DETAIL]** Prefer backend-wide uniqueness among all concurrently live client-visible fake IDs, even if strict viewer scoping would make some IDs disjoint in practice. Exact namespace allocation/reuse remains a compatibility experiment, not a claim.
- **[PROPOSED IMPLEMENTATION DETAIL]** Search/acceptance rule: no match-scoped `getOnlinePlayers()` or global broadcast as recipient selection. Enumerate recipients from the instance audience at packet construction/send time and audit UI, sound, particle, title, chat, bossbar, entity and task output similarly.

**Evidence and mandatory proof:** inspected `PacketCloneRenderer` assigns `nextEntityId = 2_000_000` per renderer, increments on clone construction, and its `sendToAll()` loops over `Bukkit.getOnlinePlayers()`. Multiple packet paths call it, including profile update, spawn, movement, equipment and remove. No packet capture or client observation occurred. Before release, capture each client with at least two simultaneous instances; prove no cross-instance packets, unique visible IDs per client, exact prior-viewer removal and safe ID reuse, then separately verify real-client visuals and reconnect/transfer teardown.

## 6. A3 — Reservation before transfer; arrival is still not admission

- **[RECOMMENDED ARCHITECTURE]** Backend remains the only allocator/capacity authority. For entry, the backend issues a bounded, UUID/request-ID/source/target/purpose-bound reservation *before* the proxy begins connecting the player. The proxy transports/correlates the request but does not choose instance, reserve on its own, or alter match membership.
- **[PROPOSED IMPLEMENTATION DETAIL]** Proposed flow: frontend sends trusted `ENTRY_INTENT` → proxy validates frontend source and pending correlation → proxy asks backend admission service to reserve → backend returns grant/reject with target and opaque token/expiry → proxy initiates the player connection only on grant → backend validates arrival context and current reservation → backend safely stages/teleports player and rechecks readiness/token/UUID → commit membership and publish `n/8` only after verified success → application acknowledgement returns through proxy.
- **[RECOMMENDED ARCHITECTURE]** A grant consumes one of eight seats for capacity calculations but is not occupancy, queue membership, countdown eligibility or a success message. Preserve the fixed 4-player start and count semantics. Duplicate intent is idempotently rejected or returns the already-recorded stage; it never creates a second reservation.
- **[PROPOSED IMPLEMENTATION DETAIL]** Release exactly once on connect failure, denial, timeout, quit, cancellation, stale callback or failed destination staging. A late arrival with absent/expired/mismatched token is safely held/rejected and routed to a defined source/fallback saga; it is never admitted based on a stale grant.
- **[USER DECISION REQUIRED]** Approve reservation lifetime, retry/fallback destination, staging and timeout policy. The backend-to-proxy control channel and authentication must be selected with the chosen Velocity version; the current public API material reviewed does not establish that exact out-of-band reservation path.
- **[USER DECISION REQUIRED]** If a pre-transfer grant cannot be implemented through the approved topology, the alternative is an explicitly approved *optimistic transfer* protocol with safe backend staging and a complete rejection/return saga. It is not equivalent to pre-reservation and must not be silently substituted.

**Proof gate:** contend for last seat; fail connect after grant; backend full/unready; stale/duplicate intent; quit and late arrival; lost grant/ack; restart at each boundary. Assert `admitted + live reservations <= 8`, one UUID has at most one reservation, `SUCCESS` from Velocity is not occupancy, and the player has truthful safe staging/route at every state.

## 7. A4 — Transactional player-state restoration

- **[RECOMMENDED ARCHITECTURE]** Treat snapshot restoration as a durable state machine, not a destructive map lookup: `CAPTURED → RESTORE_PENDING → APPLYING(step results) → VERIFIED → RETIRED`; errors/unknowns remain retryable or quarantined. Never delete the only checkpoint before all required writes, destination checks and acknowledgements pass.
- **[PROPOSED IMPLEMENTATION DETAIL]** Use a stable UUID + request/match generation + owning-server identity + schema/version idempotency key. Each restore step has an explicit outcome, retry rule and verification source. Duplicate restore attempts converge to one outcome and cannot duplicate inventory/items.
- **[RECOMMENDED ARCHITECTURE]** Split portable data from location. A Bukkit `Location`/World belongs only to the server that captured it; frontend and backend checkpoints use independent world/location records. Return to the front end must use a safe destination resolved on the front end, not deserialize or apply a backend world reference.
- **[PROPOSED IMPLEMENTATION DETAIL]** Proposed initial field inventory is explicit and must be approved: game mode; storage/armor/offhand inventory; health, food, saturation, level and exp; potion effects; flight permission/state, walk/fly speed, glowing, fire ticks; and owning-server location. Define death/health clamping and game-mode/flight ordering. Explicitly decide vehicles/passengers, ender chest, effects beyond Bukkit's exposed snapshot, attributes, scoreboard/teams, permissions, statistics/advancements, plugin PDC, economy/inventory plugins and offline players; do not imply “exactly as before” for fields not captured and tested.
- **[UNVERIFIED ASSUMPTION]** Paper `Player#saveData()`/`loadData()` documentation describes playerdata operations, not an atomic cross-server transaction or safe transfer precedence. The inspected Paper issue for 1.21.1 reports a world-info limitation for `loadData()`. Neither API documentation nor Velocity identity forwarding proves shared inventory/location synchronization semantics.
- **[USER DECISION REQUIRED]** Operator must declare playerdata authority and whether the two Paper servers have isolated playerdata or synchronization plugins, identify those plugins and choose crash-safe restoration requirements. No production claim until the exact stack and save order are tested.
- **[PROPOSED IMPLEMENTATION DETAIL]** Frontend pre-entry checkpoint must survive until frontend application-level return acknowledgement and verified restore; backend's own local checkpoint survives until its local cleanup is verified. Proxy transport success or target connection does not retire either checkpoint.

**Proof gate:** deliberately cancel/fail teleport and every restore stage; confirm checkpoint retention and idempotent retry; disconnect/rejoin; kill/restart each server at each checkpoint boundary; test the exact selected inventory/playerdata plugin stack and save order; verify no lost/duplicated items. Without durable restoration proof, release cannot promise crash-safe exact return.

## 8. A5 — Verifiable cleanup and `READY` barrier

- **[RECOMMENDED ARCHITECTURE]** Every owner service returns a structured outcome with `complete`, `failed` or `unknown`, resource identity, attempted/completed steps, residuals, retryability and evidence reference. Exceptions, missing acknowledgements and unobservable state count as `unknown`, never success.
- **[PROPOSED IMPLEMENTATION DETAIL]** Aggregate a cleanup report covering: players and server-local restore checkpoints; committed members/reservations/spectators; scheduled tasks and callbacks/generation tokens; Bukkit entities/hitboxes; fake entity/profile IDs and exact viewers; UI/chat/sound audiences; freeze/flight/game-state flags; blocks and tile entities/sign text; journal generation/durability; chunks/world UUID/path/owner marker; pending transfer/checkpoint records; and plugin-owned tickets/attachments.
- **[RECOMMENDED ARCHITECTURE]** Cleanup is monotonic: close admission and invalidate generation first; perform idempotent steps; retain evidence and unresolved ownership; retry only declared-safe steps. Any false/unknown result blocks `READY`, allocator eligibility, world deletion and success acknowledgement. Empty in-memory collections are not proof of external/client/world cleanup.
- **[PROPOSED IMPLEMENTATION DETAIL]** `READY` is a barrier over verified recovery, safe waiting/arena preparation, clean resource baseline, all required restoration outcomes, no attached player or outstanding reservation/return that depends on the world, no active tasks/entities/viewers, durable journal state, and exact owner/world identity.
- **[UNVERIFIED ASSUMPTION]** Bukkit API calls returning without exception may not provide independently verifiable disk durability or client processing acknowledgements. Define what can be verified and retain uncertainty for the rest.

**Proof gate:** inject failure at every cleanup action, including tile-state restore and packet removal; rerun partial cleanup; show no duplicate side effects, no evidence retirement, and no transition to `READY`/deletion until all invariants hold.

## 9. A6 — Citizens optional linkage and exact compatibility matrix

- **[CONFIRMED REQUIREMENT]** Citizens identity remains numeric ID plus UUID; frontend only. Citizens does not become a backend hard dependency by architectural intent. Folia is unsupported.
- **[RECOMMENDED ARCHITECTURE]** Keep all Citizens types and calls in a frontend-only adapter loaded only after role and Citizens availability checks. Role selection must precede game/world/listener construction. Backend must start, recover and host matches with Citizens absent.
- **[PROPOSED IMPLEMENTATION DETAIL]** Try a single Paper artifact with role-gated lazy adapter only if bytecode/classloading and clean startup tests pass on exact supported artifacts. Otherwise ship a minimal frontend bridge artifact and backend match artifact. This is a packaging fallback, not a topology change or extra backend process.
- **[UNVERIFIED ASSUMPTION]** Paper `softdepend` documents optional dependency ordering/full-functionality semantics, not proof that verifier/classloader/linkage behavior is safe for every role. Moving Citizens API Javadocs are not a pinned compatible build.
- **[UNVERIFIED ASSUMPTION]** Repository evidence conflicts: `pom.xml` targets Paper API 1.21.4 and Java release 21; plugin comments cite Paper 1.21.1 / Java 21; metadata `api-version: '1.21'` is not a complete tested matrix. Velocity 3.3.0 API material and moving Citizens docs are research references, not selected deployment versions.
- **[USER DECISION REQUIRED]** Select minimum/exact Paper server and API builds, Java runtime, Velocity server/API and Citizens build/patch. Decide one- versus two-Paper-artifact packaging after test evidence; do not claim support before that.
- **[PROPOSED IMPLEMENTATION DETAIL]** Required matrix: compile against exact APIs; clean frontend with correct Citizens; frontend with missing/mismatched NPC binding; backend startup/recovery without Citizens; backend with Citizens present but unused; exact Velocity route and acknowledgements; Citizens NPC create/delete/recreate/rebind and numeric ID+UUID persistence; packet renderer capture and human-client proof. Record hashes/build IDs.

## 10. A7 — Transfer ownership, expiry and restart reconciliation

- **[RECOMMENDED ARCHITECTURE]** Assign a durable authoritative record owner to each state rather than treating the proxy as match owner: backend owns membership/reservation and match attachment; proxy coordinator owns transport correlation; frontend owns its local pre-entry/return restore checkpoint and destination application result. Each record references a common request ID but has an explicit authoritative writer.
- **[PROPOSED IMPLEMENTATION DETAIL]** Minimum saga states: `INTENT_RECORDED`, `RESERVATION_GRANTED`, `CONNECT_REQUESTED`, `TARGET_CONNECTED`, `ARRIVAL_CONTEXT_VALIDATED`, `ADMITTED` or `ENTRY_REJECTED`; return uses `RETURN_REQUESTED`, `SOURCE_STAGED`, `CONNECT_REQUESTED`, `TARGET_CONNECTED`, `FRONTEND_RESTORE_PENDING`, `RETURN_ACKED`. Do not collapse network and application stages.
- **[RECOMMENDED ARCHITECTURE]** Records require schema, request ID, UUID, purpose, source/target server identity, target instance/token where applicable, generation, creation/expiry, last acknowledged stage, terminal outcome and bounded diagnostics. Expiry never silently discards a checkpoint or turns unknown into success.
- **[PROPOSED IMPLEMENTATION DETAIL]** On proxy restart, its lost in-memory correlation is `UNKNOWN`; reconcile by querying/receiving authoritative backend/frontend records and observed player server. On Paper restart, reconcile persisted local reservations/checkpoints before opening admission. Duplicate/delayed acknowledgements are idempotent; stale/wrong-role responses are rejected. If authoritative evidence is unavailable, retain unresolved/quarantined state and surface it to operators.
- **[RECOMMENDED ARCHITECTURE]** Keep a source spectator attachment or safe non-playing staging until destination application result and source cleanup policy allow release. Never unload/destroy a world while a spectator, client-visible clone viewer or pending return still depends on it.
- **[USER DECISION REQUIRED]** Set retention, expiry, bounded retries, fallback, planned drain order, operator resolution and privacy/logging policy. Abrupt failure guarantees remain limited by the selected durable store and deployment.

**Proof gate:** restart proxy, backend and frontend independently before/after every stage; inject duplicate, delayed, missing and stale acks; verify deterministic reconciliation, no duplicate admission/checkpoint application, no false success, bounded visible pending records and safe world retention.

## 11. Cross-finding failure matrix

| Trigger / fault | Affected findings | Required state and safe action | Prohibited conclusion/action |
|---|---|---|---|
| Legacy journal references missing world or malformed data | A1, A5, A6 | Preserve bytes, quarantine; no affected instance `READY`; manual operator disposition only. | No auto restore by name, skip-and-clear, overwrite, migration or deletion. |
| New journal checksum/owner/path/schema mismatch | A1, A5 | Zero writes after failed preflight; preserve evidence; block startup admission. | No partial restore or fallback to a similarly named world. |
| Disk failure during journal/checkpoint write | A1, A4, A5, A7 | Outcome `unknown`; keep prior generation/checkpoint; quarantine affected recovery/return state. | No success ack, evidence retirement or `READY`. |
| Clone spawn/profile send partially fails | A2, A5 | Record recipients actually reached if observable; retain ID/clone ownership until reconciled; block unsafe reuse. | No global fanout retry or assumed client removal. |
| Viewer transfers/disconnects during clone teardown | A2, A5, A7 | Reconcile per-viewer state and request lifecycle; delay ID reuse/world release if uncertain. | No release based only on server membership removal. |
| Concurrent requests race for last seat | A3, A7 | Backend serially grants one reservation; other request rejected/queued per policy; reservations counted against capacity, not UI. | Proxy-selected instance or occupancy before arrival commit. |
| Transfer connects but token/context is stale or absent | A3, A7 | Safe staging, reject, reconcile and bounded return/fallback; no membership. | Treat Velocity connect success as admission. |
| Player disconnects during restore | A4, A5, A7 | Keep durable checkpoint and pending state; retry only on owning server with same idempotency key. | Delete snapshot at method entry or report complete. |
| Paper restarts after player left backend but before frontend restore ack | A4, A7 | Retain frontend checkpoint and backend saga; reconcile observed state; operator-visible unknown if evidence conflicts. | Infer successful return from disconnect/connection event. |
| Task/entity/tile/journal cleanup is partial | A1, A2, A5 | Structured residual report; idempotent retry or quarantine; block `READY` and deletion. | Infer clean from empty collections or no thrown exception. |
| Citizens absent on backend or loaded too early | A6 | Role-isolated adapter; backend continues without Citizens; if linkage fails, split artifacts. | Claim `softdepend` alone proves safety. |
| Version/API behavior differs from candidate docs | A2–A7 | Stop support claim; pin exact build and rerun required evidence matrix. | Extrapolate moving Javadocs/protocol text to supported runtime. |

## 12. Revised sequence, gates and mandatory experiments

### Sequence (documentation recommendation; no authorization to execute)

1. **P1.6 approval:** adopt this corrected design; resolve required operator/product choices; classify unsupported guarantees.
2. **P2 compatibility and authority:** exact Paper/Java/Velocity/Citizens artifacts; playerdata authority and plugin list; optional-class loading decision; test environment/storage acceptance budgets.
3. **P3 evidence-safe recovery and durable identity:** immutable legacy quarantine/runbook; new versioned recovery contract; ID/owner/path identity; no admission before recovery.
4. **P4 resources and cleanup contracts:** instance resource lifecycle, structured outcomes, tile-state policy and `READY` barrier.
5. **P5 instance engine and audiences:** isolate every manager/task/listener/output; backend-wide fake-ID service and exact viewer records; two-instance proof.
6. **P6 membership and pre-transfer reservation:** backend-authoritative grant, arrival context, safe teleport, commit/release and 4–8 behavior.
7. **P7 Citizens/Velocity saga and restore:** role-safe bridge, explicit per-stage ownership, durable player checkpoint, return flow and restart reconciliation.
8. **P8 operations and packaging:** finalize one/two artifact decision, runbooks, finite caps only after measurement, manual legacy disposition controls.
9. **P9 matrix, load and release:** all gates below, exact-stack integrations, capture/client proof, failure injection and soak. No numeric capacity until measured on approved hardware.

Dependency note: The audit's P3/P4/P5 ordering is retained, but the complete cleanup contract begins before a resource can become `READY`; pre-transfer reservation is finalized before proxy entry implementation. Playerdata authority and runtime matrix move into P2 because later design cannot be validated without them.

### Mandatory experiments before implementation/release claims

These are planned future experiments requiring separate authorization, disposable systems and exact target artifacts. None was run here.

- **E1 Journal/recovery (H/P):** legacy fixture is read-only/manual; new journal malformed/truncated/unknown version, missing world, wrong UUID/path/owner/checksum, duplicate coordinates, invalid block/tile data, interrupted writes and every restore boundary. Invalid preflight must produce zero writes and preserve all evidence; valid replay idempotent across restart.
- **E2 Fake IDs/audiences (K/C):** two or more concurrent instances; capture per client profile/entity spawn/update/equipment/remove, transfer/reconnect/disconnect and ID reuse. Prove exact audience and no visible ID collision; separately inspect actual clients. Choose no negative-ID/reflection technique without exact-version evidence.
- **E3 Admission/transport (H/V/P):** last-seat race; reservation succeeds then connection fails; stale/duplicate grant; backend unavailable/full/unready; disconnect/late arrival; proxy restart. Verify capacity invariant and safe source/fallback route.
- **E4 Player state (H/P/V):** cancel teleports and fail each restore step; retry/reconnect/restart; exact inventory synchronization/playerdata plugin stack; save-order and duplicate-application check. Checkpoint retained until verified app ack and no item loss/duplication.
- **E5 Cleanup/readiness (P/K):** inject failure for task, entity, fake profile, viewer, tile/block, journal durability, player restore, reservation, pending return and unload. `READY`/deletion impossible until complete; second cleanup is safe.
- **E6 Role/version matrix (H/P/V):** compile/start exact artifacts; backend with Citizens absent; frontend present/missing/mismatched; NPC rebind; exact Velocity event/source/ack; exact NMS packet sequence. Artifact hashes and logs retained.
- **E7 Saga restart (H/P/V):** independently restart proxy, backend, frontend at every transfer/return boundary; delayed/missing/duplicate acks; deterministic reconciliation and operator-visible unknowns.
- **E8 performance/soak (S):** approved hardware and p95/p99 MSPT, heap/GC, world/chunk/disk, startup/recovery, packet/recipient counts across increasing concurrency; at least 100 warm cycles and cold lifecycle series. Choose caps only with operator budgets and repeated evidence.

## 13. Pre-implementation approval checklist

No implementation begins until there is an explicit approval/owner for each applicable item:

- [ ] Confirm fixed Option B roles and one-backend-JVM topology remain unchanged.
- [ ] Select the existing front end, Velocity server IDs, trusted source rules and permitted fallback route.
- [ ] Pin exact Paper API/server, Java runtime, Velocity API/server, Citizens build and client protocol versions; name test artifact hashes.
- [ ] Decide one Paper JAR versus split frontend bridge/backend artifact only after classloading evidence.
- [ ] Approve backend-to-proxy reservation channel, message schema, token TTL, expiry/duplicate/replay semantics and optimistic fallback only if pre-reservation is infeasible.
- [ ] Name playerdata authority, exact inventory/playerdata plugins, save ordering, required crash recovery and explicit captured field set (including vehicles/passengers and plugin-owned state policy).
- [ ] Approve durable record store, retention, backup, access control, redaction and restart reconciliation ownership.
- [ ] Approve managed world root/filesystem, backup/restore/retention, tile-state policy, legacy-journal manual review procedure and operator sign-off method.
- [ ] Define cleanup result observability and evidence sufficient to pass each `READY` invariant.
- [ ] Define return timeout/retry/fallback, planned drain, unresolved-player handling and no-false-success UI/operator semantics.
- [ ] Approve test environment and safety/performance budgets; do not set `max-instances` before measured headroom.
- [ ] Record explicit product decision on the existing below-four `/forcestart` behavior relative to the fixed network 4-player rule.
- [ ] Authorize implementation separately. This Phase 1.6 document itself authorizes documentation only.

## 14. Evidence ledger and limits

### Source inspected in this phase

Inspected exact source paths/methods cited in the audit: `BlockJournal.load/save/restore/clear`; `ArenaManager.prepare/restore/build`; `LobbyManager` journal restore/save references; `PlayerStateManager.capture/restore/enterMatchState`; `GameManager.startMatch`, cleanup, participant restoration, shutdown, join/quit call sites; `ConnectionListener` join/quit routing; `PacketCloneRenderer` per-renderer ID initialization, clone creation, profile announcement, spawn/move/remove and `sendToAll`; `CloneManager` renderer/cleanup ownership; `MaceRoulettePlugin` role-less startup/shutdown; `plugin.yml`; `pom.xml`. This verifies the audit's cited control-flow points, not an exhaustive review of every runtime method.

### External API research and evidence limits

- Paper 1.21.4 Entity Javadocs: `getEntityId()` is a network/protocol entity ID, not a durable identity. Use UUID/owned records for durable identity; this does not certify fake-ID allocation.
- Paper 1.21.1 Player Javadocs: `saveData()` / `loadData()` describe local playerdata file operations. Paper issue [#11572](https://github.com/PaperMC/Paper/issues/11572) reports 1.21.1 `loadData()` not loading world information. This issue is version-specific evidence, not a general cross-server contract.
- Paper current plugin metadata docs: `softdepend` semantics concern dependency ordering/full functionality, not optional-classloader safety.
- Velocity official information-forwarding docs: modern forwarding conveys identity-related data; it does not specify synchronized inventories or transactional playerdata authority.
- Citizens current API docs: numeric `getId()` is not guaranteed globally unique across server sessions; `getUniqueId()` is documented as unique. Moving docs are not a pinned supported build.
- Protocol search evidence describes integer entity IDs, but no authoritative exact-version proof was found that a particular synthetic range, negative IDs, or entity-counter manipulation is safe for this implementation.

Sources: [Paper Entity 1.21.4](https://jd.papermc.io/paper/1.21.4/org/bukkit/entity/Entity.html), [Paper Player 1.21.1](https://jd.papermc.io/paper/1.21.1/org/bukkit/entity/Player.html), [Paper plugin metadata](https://docs.papermc.io/paper/dev/plugin-yml/), [Velocity forwarding](https://docs.papermc.io/velocity/player-information-forwarding/), [Citizens NPC API](https://jd.citizensnpcs.co/net/citizensnpcs/api/npc/NPC.html), [Paper issue 11572](https://github.com/PaperMC/Paper/issues/11572).

### Explicit non-claims

No API was compiled or exercised. No runtime experiment, test, build, benchmark, server/proxy launch, packet capture, human-client observation, production access or deployment occurred. No compatibility, playerdata behavior, filesystem durability, fake-ID strategy, transfer ordering, cleanup success or concurrency cap is certified. No journal file was accessed or changed. Findings describe inspected source/evidence and recommended future gates only.
