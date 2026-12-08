# Phase 1 Mace Roulette Network — Adversarial Audit

**Audit outcome: revise the design before implementation planning is declared ready.** This is an independent review of the Phase 1 proposal, repository source, and official API evidence fetched on 2026-12-08. It is not implementation authorization and does not replace or edit the historical proposal in [`PHASE1_TECHNICAL_DESIGN.md`](PHASE1_TECHNICAL_DESIGN.md).

**Scope honored:** review and `docs/network/` Markdown only. No Java, tests, build/dependency/config/plugin metadata/resources/JARs, deployment, production access, credentials, or runtime changes. No tests or builds were run.

## 1. Executive assessment

The approved topology is coherent as a target: one configurable existing Paper front end with Citizens → Velocity → exactly one dedicated Paper backend; every logical match remains an instance inside that backend JVM. Phase 1 correctly treats the backend as sole match authority, requires deterministic lowest-eligible-numeric-ID allocation, differentiates reservation from admitted occupancy, rejects ninth-from-full, preserves the 4–8/countdown rules, excludes the source from Play Again, and rejects the legacy `BlockJournal` as a future recovery authority.

The proposal is **not yet a safe implementation baseline** for four reasons:

1. The current legacy block restore path can discard un-restored preimages after skipping missing worlds or invalid block data. The proposal's quarantine decision is right, but a proven operator disposition for existing journal files is not yet a deliverable gate.
2. The current packet clone renderer both broadcasts clone packets to every online player and restarts fake entity IDs at the same value in every renderer. Separate logical instances therefore need both strict per-viewer packet ownership and a backend-wide collision-safe fake-ID strategy; world separation alone does not solve either issue.
3. The network entry sequence leaves the full-backend arrival path underspecified. The detailed proxy sequence reaches the backend before it reserves; under load, the backend can be full after the player has already transferred. The authoritative backend can still own reservations, but the protocol must either request one before connecting or fully define a safe optimistic-transfer failure saga.
4. Player restoration is not yet a reliable transaction. Existing snapshots are memory-only and incomplete, and `restore()` removes the snapshot before applying it, ignores teleport success, and can lose the only retry data. Cross-server playerdata precedence is not established by the repository or API docs.

These are design/proof gaps, not evidence that the approved topology should change. Keep the topology fixed; amend the transaction, recovery and acceptance criteria before implementation planning.

## 2. Findings

Severity uses **Critical / High / Medium / Low** for consequence if the scenario occurs. Confidence is **High** when directly supported by inspected source/API text, **Moderate** when the failure depends on deployment or client behavior not exercised here. No finding is based on a runtime test.

### A1 — Legacy journal can erase recovery evidence after partial restore

- **Severity / confidence:** High / High.
- **Sources:** [`BlockJournal.restore()`](../../src/main/java/dev/maceroulette/game/BlockJournal.java) (missing-world and invalid-data `continue`/catch paths, followed by unconditional `entries.clear()`); [`ArenaManager.prepare()` and `restore()`](../../src/main/java/dev/maceroulette/game/ArenaManager.java) (save after restore); Phase 1 design §3.1, §8.4 and the legacy-journal quarantine requirement.
- **Failure scenario:** startup loads a format-1 journal, one recorded world is not currently loaded or one saved block-data value is invalid, and `restore()` skips it. It still clears the in-memory entries; the caller then saves the now-empty journal. The original block state for the skipped coordinate is no longer recoverable from this journal. This is directly reproducible from control flow; no test was run.
- **Correction:** do not invoke the legacy restore routine as a migration or cleanup convenience. Quarantine legacy arena **and lobby** journals as immutable evidence, record their original file hashes/paths and operator disposition, and do not overwrite them. The new recovery implementation must validate the entire manifest and journal before any mutation, retain evidence on any partial failure, and report a structured complete/incomplete result. Do not mark READY or delete evidence unless every restore is verified.
- **Proof required:** fixture with one unavailable world and one malformed entry must cause zero writes and leave the original journal byte-for-byte preserved; valid journal recovery must be idempotent across a second restart. Add a one-time operational procedure for identifying and manually resolving any pre-existing format-1 file without auto-applying it.

### A2 — Packet clones have global audience leakage and overlapping fake entity IDs

- **Severity / confidence:** High / High for global delivery; High / Moderate for visible ID collision consequences.
- **Sources:** [`PacketCloneRenderer`](../../src/main/java/dev/maceroulette/game/clone/PacketCloneRenderer.java): `nextEntityId` begins at `2_000_000` per renderer; `spawn()` increments locally; `announceProfile`, spawn/move/equipment/remove paths call `sendToAll`; `sendToAll()` iterates `Bukkit.getOnlinePlayers()`. Phase 1 design §3.1, class mapping for `PacketCloneRenderer`, §5/§8 and TEST_PLAN clone isolation cases.
- **Failure scenario:** in the proposed multi-instance backend, each instance renderer begins at the same entity ID. Since current code sends A's fake profile/entity packets to all players, a B-only client can receive A packets; later movement/removal may act on a client-side entity ID also used by B. Even after audience scoping is fixed, an implementation that can expose more than one live clone namespace to the same client, or reuse an ID before all prior viewers have processed removal, risks replacing or moving the wrong client-side entity. The collision impact depends on packet order/client state, so it is not asserted as an observed live failure.
- **Correction:** implement one backend-scoped fake entity ID allocator (or another proven namespace strategy) with active-ID uniqueness for every viewer and a safe reuse/quiescence rule. Track exact viewers per fake profile/entity and the viewer set that actually received spawn/profile packets; send every update and removal only to that set, including profile update/remove and cleanup. On transfer, disconnect or instance detach, send removals to prior viewers before releasing IDs. Keep the instance ID on the authoritative server-side clone record; do not rely on world separation for packet isolation.
- **Proof required:** with at least two concurrent instances, packet capture per client shows no cross-instance profile/entity packet; the union of visible fake entity IDs for any one client is unique; removal reaches all and only recorded prior viewers; transfer/reconnect and ID reuse tests show no stale or ghost clone. Add actual client visual verification separately (capture is not visual proof).

### A3 — Entry arrival rejection is underspecified when backend capacity changes

- **Severity / confidence:** High / High.
- **Sources:** Phase 1 technical design §4/§6.5 and §7.1; [`ConnectionListener`](../../src/main/java/dev/maceroulette/listener/ConnectionListener.java) documents present singleton join/quit routing but no transfer correlation exists in source. Velocity API [`ConnectionRequestBuilder`](https://jd.papermc.io/velocity/3.3.0/com/velocitypowered/api/proxy/ConnectionRequestBuilder.html) defines connection completion, not backend capacity admission.
- **Failure scenario:** the entry sequence in §7.1 transfers the player to the backend first and only then validates `ENTRY_CONTEXT` and reserves. Meanwhile other arrivals may consume the last seat, or the backend can be unready/full by arrival. The player has left the front end but has no committed seat. This contradicts the need for a complete return-to-source saga for entry rejection; the proposal mentions a configured fallback but does not define how a player who has arrived without a seat is safely restored to the source frontend.
- **Correction:** keep all capacity authority in the backend, but have the proxy coordinator request a short-lived, UUID/request-ID-bound backend reservation **before** initiating the player connection. Backend returns a correlated reservation grant/rejection; the grant is not occupancy and expires/releases on connect failure, timeout, quit, stale callback or cancellation. On target arrival, teleport to the safe waiting area and commit only after verified success and revalidation. If pre-reservation is intentionally not used, explicitly call the route optimistic and define a safe bounded failure route to the original server; do not describe that as reservation-before-transfer. Proxy remains transport coordinator only and never chooses an instance or owns match state.
- **Proof required:** race test competing for the final seat, proxy connect failure after grant, backend rejection, duplicate/replayed intent, player quit and late/stale arrival. At every point, `admitted + live reservations <= 8`, no double reservation exists, and the player has a truthful safe route/status. Demonstrate that Velocity `SUCCESS` alone does not create occupancy.

### A4 — Player-state restore is lossy on failure and cannot yet support reliable cross-server return

- **Severity / confidence:** High / High for current snapshot semantics; High / Moderate for cross-server playerdata effects.
- **Sources:** [`PlayerStateManager`](../../src/main/java/dev/maceroulette/game/PlayerStateManager.java): in-memory `HashMap`; snapshot covers selected fields only; `restore()` removes the snapshot at entry, applies state without a transaction/result aggregation, and ignores the Boolean from `Player.teleport()`. [`GameManager.restoreParticipants()` / `shutdown()`](../../src/main/java/dev/maceroulette/game/GameManager.java) only restore online players; missing players remain pending in memory. Phase 1 design §7.3 correctly identifies distinct frontend/backend checkpoints but leaves shared playerdata and persistence open.
- **Failure scenario:** a restore operation throws or teleport is cancelled/returns false after the snapshot has already been removed; retry/reconnect cannot recover the original state. A backend crash loses snapshots entirely. On a network with shared/synchronized playerdata, a backend's match state may be saved over the frontend checkpoint or vice versa; the current repo does not establish that behavior. Current snapshot also omits vehicle/passengers and other server/plugin-owned state, so “exactly as they were” exceeds the listed fields.
- **Correction:** make restore a staged, idempotent transaction whose checkpoint remains until all required fields and the server-local safe destination are verified; return structured per-field/per-step outcomes and quarantine/retain pending state on failure. Separate portable player data from server-local location/world state; never apply a Bukkit `Location` from another server. Define the approved capture field set, including explicit policy for vehicles/passengers, persistent/plugin data and inventory plugins. Persist the frontend checkpoint and backend recovery record with request/UUID binding, retention, atomic update and replay-safe restore semantics. Decide playerdata authority/save ordering with the actual deployment stack before claiming return safety.
- **Proof required:** cancel/fail teleport and inject restore-stage failure to prove checkpoint retention and idempotent retry; abrupt restart tests for each persisted checkpoint; network test with the exact playerdata/inventory plugins and save sequence; verify no duplicate/lost items on retries. If durable recovery is not implemented, state explicitly that safe return is best-effort and block production release requiring it.

### A5 — Future quarantine needs machine-verifiable cleanup/restore outcomes, not just policy language

- **Severity / confidence:** High / High that current source does not provide these result contracts; Moderate for the final design risk because this is a future implementation gate.
- **Sources:** [`GameManager.cleanupAndReset()` / `shutdown()`](../../src/main/java/dev/maceroulette/game/GameManager.java) ignore restore results; [`ArenaManager.restore()`](../../src/main/java/dev/maceroulette/game/ArenaManager.java) returns only a Boolean and marks the arena unbuilt after restoration; [`BlockJournal.save()` / `restore()`](../../src/main/java/dev/maceroulette/game/BlockJournal.java) do not expose durable-completion or full-restore status; `CloneManager.removeAll()` and `UIManager.destroyBossBar()` suppress some cleanup failures. Phase 1 §8.3 says any cleanup failure quarantines, but there is no concrete completion contract yet.
- **Failure scenario:** a target `MatchInstance` adopts the current pattern of best-effort cleanup, ignores a failed teleport/entity removal or failed journal save, and transitions back to READY despite residual player/client/world state. The design's “verify clean baseline” cannot be implemented reliably if services cannot report what succeeded and what remains uncertain.
- **Correction:** define a reset/restore result object per owned resource (players staged/returned, members, tasks, entities, packet viewers/profiles, freeze state, blocks/tile state, journal durability, chunks/world ownership). Cleanup must be fail-closed and monotonic: any unknown/false result prevents READY and retains diagnostics/evidence. Do not infer success from an empty in-memory collection or an API call returning without exception. Define which steps are retryable, idempotent and which force quarantine.
- **Proof required:** fault injection for each cleanup stage; READY must remain impossible until every invariant is confirmed. Test a second cleanup attempt after partial success; no duplicate side effects and no evidence loss. Include block tile state because the existing lobby writes signs and `BlockData` alone does not encode sign text/glow.

### A6 — Compatibility claims remain candidates; exact Paper/Citizens/Velocity runtime matrix is unproven

- **Severity / confidence:** Medium / High that the repo/API evidence is insufficient for a compatibility claim.
- **Sources:** repository `pom.xml` and bundled API are Paper 1.21.4; [`plugin.yml`](../../src/main/resources/plugin.yml) declares `api-version: '1.21'`, which is a loader minimum declaration, not a compile/runtime compatibility matrix. The plugin source comment says Paper 1.21.1+ / Java 21. Phase 1 cites 1.21.1 Paper docs, Velocity 3.3.0 API docs and moving/current Citizens docs, while no exact deployment builds are pinned. Official Paper plugin metadata distinguishes `depend`/`softdepend`; that alone does not prove role-specific optional Citizens linkage is safe. Official Citizens `NPC#getId()` says the integer is not guaranteed globally unique across server sessions, while `getUniqueId()` is documented as unique; the proposed pairing is therefore prudent, not a substitute for lifecycle tests.
- **Failure scenario:** code compiles against the repository's 1.21.4 API but targets a 1.21.1 server, or reflective NMS packet assumptions differ; alternatively a backend role loads shared classes that reference Citizens before role gating. The current report wording already marks these as open/conditional, but the version floor and one-JAR preference could be mistaken for proven compatibility if promoted without gates.
- **Correction:** retain all versions as candidates until exact API/server artifacts and runtime builds are pinned and tested. Run a no-Citizens backend classloading/startup test and Citizens-present frontend test before deciding one JAR vs separate Paper artifacts. Pin Citizens against the selected Paper patch; store/compare both numeric ID and UUID and require explicit rebind on mismatch. Pin Velocity API/server and test the exact event/order/source behavior. Keep Folia unsupported.
- **Proof required:** reproducible compile against the selected API; clean startup and role-isolation matrix on selected Paper builds; actual Citizens NPC ID/UUID persistence, deletion/recreation and click event tests; Velocity route/status/ack tests; packet/client validation on exact server builds. Javadoc availability is not a pass.

### A7 — Frontend failure and return acknowledgements need explicit ownership for pending records

- **Severity / confidence:** Medium / High as a protocol completeness concern.
- **Sources:** Phase 1 design §4, §7.3–7.4 and §10.2–10.4; official Velocity docs distinguish server connection and plugin-message directions, and `ServerConnectedEvent` is not the target Paper's application acknowledgement. Current source has no coordinator, request registry or transfer lifecycle.
- **Failure scenario:** source backend observes departure and records `RETURN_PENDING`, but target frontend application acknowledgement is lost or the frontend is offline; alternatively the backend shuts down after the player leaves but before the proxy receives/records the destination application result. Without durable owner, timeout policy and reconciliation, operator/UI state can claim success prematurely or retain a player record indefinitely. The proposal acknowledges these uncertain cases, but does not yet assign a durable source of truth and expiry/reconciliation rules across proxy restart.
- **Correction:** define the authoritative owner and retention for every saga stage (backend local membership, proxy transport correlation, frontend checkpoint/arrival record). Specify restart recovery, request expiry, duplicate ack handling, idempotency key and operator-visible unresolved state. Never make the frontend own match membership. If the proxy coordinator restarts and loses correlation, treat outcome as unknown and reconcile with backend/frontend request records rather than guessing. Ensure end-of-match cleanup cannot unload a world while any source spectator, packet viewer or pending return still depends on it.
- **Proof required:** kill/restart proxy and either Paper peer at each boundary; test duplicate, delayed and missing acknowledgements and a returning player who remains source-side. State reconciliation must be deterministic, no duplicate membership/checkpoint application, and no false success.

## 3. Architecture and constraint coverage review

| Area requested | Audit conclusion |
|---|---|
| **Option B / ownership** | Sound and fixed: configurable Hub or Minigames front end → Velocity → one dedicated Paper backend; backend JVM hosts all logical matches. Keep frontend entry-only and proxy transport-only. No per-match processes. |
| **Allocator, capacity, count** | Requirements are explicit and internally plausible: lowest eligible numeric ID; 4–8 committed admissions; fourth starts; late joins do not reset; under-four cancels; ninth rejected from full instance; counts show admitted `n/8`. Clarify reservation-before-route conflict in A3. |
| **Player state / membership** | Sole backend UUID ledger and source-excluding Play Again are appropriate. Snapshot durability, restore transaction and shared playerdata are not solved (A4). Reservation/return attachment transitions need idempotency. |
| **Packets / audiences** | Source confirms the severe packet fanout and overlapping per-renderer ID initialization (A2). UI, sound, particle, task and entity ownership needs both construction-time scoping and verified cleanup; no remaining `getOnlinePlayers()` match loops may survive refactor. |
| **Concurrency / lifecycle** | Main-thread ownership plus immutable async completions and token revalidation is a good rule. Keep lifecycle orthogonal to game phase. Add explicit drain gate, generation tokens, task scopes and failure-result contracts; asynchronous file/proxy work must never touch Bukkit objects. |
| **World recovery / cleanup** | Quarantining the legacy journal and requiring full validation is correct. Legacy restore is demonstrably destructive after a skipped entry (A1); cleanup/readiness needs machine-checkable resource results (A5). Include sign/tile-state recovery and startup ordering before any player admission. |
| **Protocol / security** | The design correctly calls for handled-before-parse, trusted `ServerConnection`, configured target allowlists, bounded payloads, request IDs, replay checks, and a distinction among message receipt, transport success and application ack. Add pre-transfer backend reservation and restart reconciliation (A3, A7). A shared-secret MAC is optional threat-model work, not a substitute for trusted-source checks. |
| **Citizens / classloading** | Numeric ID + UUID binding and display-name rejection are correct. Citizens documents numeric IDs as not globally unique across server sessions; UUID pairing is justified. Keep lazy adapter/no-Citizens backend behavior as a test gate, not an API guarantee (A6). |
| **Compatibility / protocol support** | No exact Paper, Java, Velocity or Citizens deployment build is certified. The current repository/API target mismatch must be resolved before implementation. NMS renderer needs exact-build packet capture and human-client proof (A6). |
| **Operations / recovery** | Finite caps, quarantine visibility, backups, planned drain, no unsafe world defaults and explicit crash limits are appropriate. Add operational disposition for existing legacy journals and observable unresolved transfer/checkpoint states (A1, A7). Do not invent `max-instances`; benchmark first. |
| **Roadmap / tests** | The order P2 baseline → P3 recovery → P4 worlds → P5 instance scoping → P6 admission → P7 proxy/Citizens → P8 operations → P9 isolation/soak is broadly dependency-correct. Amend exits for A1–A7 below. No test evidence is claimed here. |

## 4. Recommendations and decisions

### Keep as approved / preserve

- Keep Option B and exactly one dedicated backend Paper server. All concurrent matches stay within one Paper JVM.
- Keep backend-only match authority, numeric Citizens ID binding (paired with UUID), lowest eligible numeric instance ID, independent resources/audiences, 4–8 admitted player semantics and source-excluding Play Again.
- Keep reservation distinct from admitted occupancy; commit only after verified safe arrival/teleport and current token/readiness checks.
- Keep legacy `BlockJournal` quarantined and fail-closed recovery as a release blocker.
- Keep Folia unsupported and do not promise exactly-once delivery across abrupt process/proxy/node failure.

### Amend before implementation planning

1. **Resolve the entry sequence.** Prefer backend-authoritative pre-transfer reservation through the proxy coordinator; alternatively keep the post-arrival reservation but specify a complete optimistic-transfer rejection/return saga, including safe staging at the backend and return to the source frontend if no seat is available.
2. **Make packet identity and visibility backend-wide.** Per-instance renderer ownership alone is insufficient. Allocate unique live IDs for any client-visible clone and retain actual viewer sets through teardown.
3. **Specify restore as a durable/idempotent transaction.** Preserve checkpoints until verification; define player fields and playerdata authority; separate backend and frontend location restore.
4. **Define a machine-readable cleanup result and READY barrier.** Every service reports verified success or uncertainty; uncertainty quarantines. Include tile entity state, packet visibility and player staging.
5. **Add legacy journal quarantine procedure and transfer-saga restart reconciliation.** Both are operational gates, not future optional polish.
6. **Keep all API/version statements provisional** until one exact build matrix is selected and tested.

## 5. Revised milestone exit gates (documentation recommendation)

These clarify the existing [`IMPLEMENTATION_ROADMAP.md`](IMPLEMENTATION_ROADMAP.md); they do not authorize implementation.

| Milestone | Required addition to existing exit gate |
|---|---|
| **P2 — baseline / version pin** | Record exact Paper API + server, Java, Velocity and Citizens builds. Prove one-JAR role loading without Citizens on backend or choose the split artifact fallback. Decide exact supported snapshot fields and test playerdata authority before advertising safe cross-server restoration. |
| **P3 — IDs / journal / recovery** | Quarantine legacy arena **and lobby** journal files without mutation; provide operator procedure. New journal fault injection proves zero writes and preserved evidence for every invalid/unowned/partial case; all cleanup outcomes are structured and verifiable. |
| **P4 — worlds / readiness** | READY requires successful recovery, waiting-area/arena preparation, tile-state policy, verified task/entity/viewer/member baseline and successful restore result; injected ambiguity always quarantines. |
| **P5 — instance engine / audience** | Backend-wide clone-ID allocator; exact prior viewer sets; profile and entity lifecycle tests across join/leave/transfer/reconnect; no global match chat/sound/particles or fake packets. Two simultaneous instances are verified within one JVM. |
| **P6 — ledger / admission** | Finalize pre-transfer reservation grant/reject or post-arrival optimistic fallback design. Exercise final-seat contention, connect failure after reservation (if used), no-context arrival, duplicate and stale token; count only committed admission. |
| **P7 — Citizens / Velocity / return** | Define durable owner of each saga stage, idempotent checkpoint handling and proxy/backend/frontend restart reconciliation. Test lost/delayed/duplicate acknowledgements and only claim app success after target app ack. |
| **P8 — operations / packaging** | Runbook includes legacy-file disposition, quarantine inspection/recovery, unresolved return/checkpoint handling, backup/restore and exact support matrix. No unverified server/world deletion. |
| **P9 — release / soak** | In addition to existing load/packet/client matrix: repeat cleanup after injected partial failure; prove no ID collision/stale clone; run exact playerdata plugin stack; verify transfer-stage restart recovery and preserve all evidence. |

## 6. Experiments required before a release decision

All experiments below are future work and require separate implementation/test authorization and a disposable production-like environment.

1. **Journal adversarial fixtures (H/P):** missing world, invalid data, malformed/truncated file, bad UUID/path/owner/checksum, failed atomic replace, interruption at every WAL boundary. Assert zero writes on invalid input and preservation of all evidence.
2. **Packet audience and ID capture (K/C):** two or more matches, clone/profile update and removal, instance transfers, spectator detach, reconnect, cleanup failure and ID reuse. Capture per viewer; then repeat with real clients for visual proof.
3. **Capacity/route race (H/V):** contend for last seat, reserve then fail connection, backend full/unready, quit, delayed arrival/context, and duplicate intent. Assert no phantom admission and exactly one release/commit.
4. **Snapshot/playerdata matrix (P/V):** capture/restore on exact servers with inventory synchronization plugins as deployed; cancel teleport, fail restore step, disconnect/restart, and repeat restore. Assert checkpoint remains until verified and no item duplication/loss.
5. **Lifecycle fault injection (P):** fail task cancellation, entity removal, profile removal, viewer detach, block restore, tile restoration, journal persistence, player staging, unload and baseline validation. Each uncertain result must prevent READY/deletion.
6. **Protocol restart matrix (V):** restart proxy/backend/frontend independently before and after connection and application ack; inject replay/stale/wrong-role messages. Verify bounded pending records, reconciliation and honest unknown status.
7. **Compatibility and performance (P/V/S/C):** exact version matrix plus 1/2/4/... instance scaling on production-like hardware; determine MSPT/heap/disk budgets before setting caps. No numerical capacity recommendation until those data exist.

## 7. Evidence ledger and limitations

### Repository evidence reviewed

Inspected the Phase 0/1 Network documents; `MaceRoulettePlugin`, `GameManager`, `MatchSession`, `StateMachine`, `ArenaManager`, `LobbyManager`, `BlockJournal`, `PlayerStateManager`, `CloneManager`, `EliminationManager`, `SwapManager`, `ItemFactory`, `MatchListener`, `UIManager`, `ConnectionListener`, `PacketCloneRenderer`, `MannequinCloneRenderer`, `plugin.yml` and `pom.xml` version evidence. Source review was targeted at network ownership, transfer, restore, packet visibility, lifecycle and compatibility, not a fresh exhaustive line-by-line audit of every gameplay code path.

### Official API evidence independently fetched

- Paper 1.21.4 [`World` Javadocs](https://jd.papermc.io/paper/1.21.4/org/bukkit/World.html) and [`Entity` Javadocs](https://jd.papermc.io/paper/1.21.4/org/bukkit/entity/Entity.html): current repository API documentation was fetched. This audit did not establish exact async callback thread semantics or live world lifecycle behavior; those remain version-gated experiments.
- Paper [`plugin.yml` metadata docs](https://docs.papermc.io/paper/dev/plugin-yml/): dependency metadata distinguishes required and soft dependencies; it does not prove role-specific classloading safety.
- Velocity 3.3.0 [`ConnectionRequestBuilder`](https://jd.papermc.io/velocity/3.3.0/com/velocitypowered/api/proxy/ConnectionRequestBuilder.html), [`Player`](https://jd.papermc.io/velocity/3.3.0/com/velocitypowered/api/proxy/Player.html), [`ServerConnectedEvent`](https://jd.papermc.io/velocity/3.3.0/com/velocitypowered/api/event/player/ServerConnectedEvent.html), and official [plugin messaging guide](https://docs.papermc.io/velocity/dev/plugin-messaging/): fetched contracts distinguish transport/connect and app-level receipt, and warn that forwarding private messages can allow client forgery. Velocity 3.3.0 was evidence inspected, not selected deployment version.
- Citizens current [`NPC` Javadocs](https://jd.citizensnpcs.co/net/citizensnpcs/api/npc/NPC.html), [`NPCRegistry` Javadocs](https://jd.citizensnpcs.co/net/citizensnpcs/api/npc/NPCRegistry.html), [`NPCRightClickEvent` Javadocs](https://jd.citizensnpcs.co/net/citizensnpcs/api/event/NPCRightClickEvent.html), and [API guide](https://wiki.citizensnpcs.co/API): fetched text documents `getId()` as not guaranteed globally unique across server sessions, `getUniqueId()` as the NPC UUID, registry lookup by ID, right-click event, and waiting for Citizens enable before API calls. These are moving/current Citizens pages, not a pinned compatible artifact.

### Limitations / non-claims

- The design itself is proposed, not implemented. No runtime APIs were exercised, no protocol compiled, no production files inspected, and no deployment configuration or plugin stack was available.
- No tests, builds, benchmarks, packet captures, human-client observations, server starts, proxies, external transfers or crash experiments were run. No test passed as part of this audit.
- No external deployment evidence establishes the filesystem's atomicity/durability, Citizens patch compatibility, Velocity event ordering for the eventual chosen release, shared playerdata behavior, or a maximum instance count.
- Javadoc and source-control inspection establish API/source facts only; they do not certify behavior across versions or hosts.

## 8. Git and scope record

Audit started from branch `arena/c7d1f856-minecraft`, HEAD `399122b4915f6ff7c20464d1e4b01013607a05fd`; mandatory integrity gate passed, tree clean, required commits were ancestors, and public feature ref remained at `79278572d9ebd1e868251c9a8be24611fc468793`. This report is the only intended file change for this audit. No push or merge is authorized or performed.
