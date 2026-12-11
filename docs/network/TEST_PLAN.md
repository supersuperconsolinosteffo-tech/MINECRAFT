# Mace Roulette Network — Phase 0 Test Plan

**Proposal only; no implementation/tests were added.** Test results must distinguish headless, live-server, packet-capture, proxy and human-client evidence. Passing a packet assertion is not visual verification. The current sandbox has no `java`; this review did not rerun the historical test suite.

## 1. Test tiers and evidence labels

| Tier | Environment | Can prove | Cannot prove |
| --- | --- | --- | --- |
| H — headless | Pure Java tests / fake registry / serialization fixtures | Numeric lowest-ID selector, lifecycle transition model, capacity invariants, reservation token/rollback logic, ID allocator persistence logic, journal parsing/checksum/path policy using temp files | Bukkit thread behavior, actual worlds/chunk generation, teleport callbacks, NMS packet rendering, visual correctness |
| P — live Paper | Paper 1.21.1 + Java 21 test server, preferably clean temporary world root | World create/load/prepare/unload, readiness, actual teleport success/failure, block restore, plugin disable/normal shutdown, actual scheduler/event wiring | Human-visible packet correctness if not watched; Velocity transfer without proxy |
| K — packet-capture | Paper + instrumented test clients/bots with per-instance packet capture | Fake entity/profile packet audiences, UI packet audiences where decoded, no measured packet cross-talk | What a real client visibly renders; unobserved packet types; proxy behavior |
| C — client visual | Two or more real Minecraft clients connected to two simultaneous matches | Clone appearance, actual spectator controls, UI delivery and world/lobby experience | Internal lifecycle correctness unless paired with logs/instrumentation |
| V — proxy integration | Velocity + configurable Hub/Minigames front end + one dedicated Mace Roulette backend | NPC identity routing, correlated transfer request/result, target arrival and application acknowledgement, retries/timeouts/fallback, planned drain/return | Exactly-once delivery or transfer guarantee under abrupt process/node/power failure |
| S — soak/resource | Target hardware with repeated matches and metrics | Measured resource trend for tested build/config/hardware | General guarantee outside tested envelope |

For each test record server jar/build, API artifact, Java version, plugin config, instance cap, client count, test output/logs and whether result is H/P/K/C/V/S.

## 2. Required regression baseline

- Run `bash tools/run-tests.sh` on Java 21; preserve all existing headless checks.
- Build exact approved minimum (proposed Paper 1.21.1 API) and run on Paper 1.21.1. Current pom/bundled API is 1.21.4, so compilation against that alone is not acceptance.
- Run existing live scripts after each gameplay refactor only in their intended rig; the 23 current top-level `tools/live/*.js` include diagnostic/fix scripts, so identify which scripts are actual regression suites rather than claiming all are tests.
- Keep historical baselines as historical until reproduced. Existing live evidence is packet-level where documented; do not relabel it human visual verification.

## 3. Deterministic allocator, capacity and membership (H + P)

| Case | Reproducible setup/action | Pass criterion |
| --- | --- | --- |
| Lowest eligible ID | #1 READY/WAITING with room; #2 RUNNING; assign one UUID | #1 selected. |
| Lower ID ineligible | #1 full/resetting/unready/quarantined; #2 READY with room | #2 selected; no lower state override. |
| No population preference | #1 with fewer players than #2; both eligible | #1 selected regardless of counts. |
| 4–8 seat contract | Admit players 1–8 serially | four admitted starts countdown; eighth fills; ninth not admitted to that instance. |
| Capacity displays | Inspect every enabled count surface at 1, 4 and 8 committed admissions; hold a reservation pending | Every surface displays actual admitted `n/8`; no surface uses minimum 4 as denominator and pending reservations do not increment display. |
| Countdown late join | Start countdown at four; admit fifth | Deadline/remain time unchanged; displayed count changes only after teleport success. |
| Cancel/restart | At countdown, remove/quit until 3; then later reach 4 | Cancellation; new full configured countdown starts only on threshold recross. |
| Simultaneous admission requests | Trigger 50 main-thread click/command intents across bots | No instance exceeds 8 including reservations; no UUID in two records; numeric fill order; failed/stale reservations return to zero. Requests are serialized plugin callbacks, not actual parallel Bukkit mutation. |
| Duplicate click | Same player submits two intents before first teleport completes | One current token/reservation and at most one admitted membership; second intent idempotently rejected. |
| Player-to-record invariant | Randomized join/quit/failure sequence | Each UUID has at most one authoritative state; admitted occupancy equals committed membership; reservations separately equal outstanding tokens. |
| Countdown arrival threshold | Leave 3, 4, 7, 8 admitted with reservations deliberately pending | Pending reservations never satisfy 4-player countdown; successful commits do. |

## 4. Worlds, reuse and lifecycle failure (P + H where possible)

| Case | Setup/action | Pass criterion |
| --- | --- | --- |
| Two simultaneous worlds | Create two instance worlds in one Paper JVM and start two matches | Distinct world UUIDs, independent lobby/arena positions, states, entities, journals and tasks. No extra Paper process. |
| World create/load failure | Inject null/exception/invalid generator or unavailable directory during create/load | Instance never READY; waiter gets error; reservation released; partial world quarantined or removed only after proven ownership/unload. |
| Chunk preparation failure/timeout | Fail/withhold async chunk callback or invalidate lifecycle before callback | No admission against world; stale callback ignored; no off-thread block read/write. |
| Spawn safety | Prepare configured lobby, arena and spectator destinations with chunks unprepared, then test | Spawn chunks prepared; safe floor/headroom verified on main; no teleport to void/unsafe location. |
| Teleport failure | Cancel teleport event or return failure; disconnect before future completion | No committed membership/display occupancy; reservation released once; safe return/online error; stale callback cannot join. |
| Warm reuse | Complete match, restore and admit next group in same world | Same ID/world UUID retained; clean verified baseline, no leftover entities/tasks/UI/membership/journal state. |
| Failed reset | Force block restore/journal write/entity cleanup failure | `FAILED_QUARANTINED`; never allocator-visible; diagnostics identify failure. |
| Cold destroy | Clean and unload owned instance, remove files after successful unload, create next | DESTROYED; old ID never reused; new world gets next monotonic ID. If unload/owner/path check fails, no deletion. |
| Failed unload | Make unload return false / keep chunk or entity loaded | No directory deletion and no replacement under same ID/name; quarantine. |
| Resource cap | Reach configured `max-instances`, all others ineligible/full | No additional world created; report no capacity. |

## 5. Match lifecycle, isolation and spectators (P + K + C)

| Case | Setup/action | Pass criterion |
| --- | --- | --- |
| Two or more simultaneous matches | At least two 4-player matches in one JVM; use two instance worlds | Timers, game states, arenas and eliminations progress independently. |
| A ends while B runs | Complete/reset A mid-round in B | B players/blocks/timer/tasks/UI unchanged. |
| Packet/clone isolation | K: capture all fake profile, spawn, move, equipment, animation, remove packets per recipient | No packet sourced by A is delivered to a B-only player; clone remove occurs to all and only prior A viewers when they leave. |
| Clone entity ID scope | Move viewers between matches after clone remove | No stale/ghost entity or client ID collision; record allocation strategy and packet results. |
| UI isolation | Capture boss bar, scoreboard, actionbar, title, chat, sound audiences for A/B | A updates reach only A audience (plus explicitly global admin/console messages); B unaffected. |
| Spectator isolation | Eliminate a player in A; attempt movement/attack/swap, item use/drop/pickup, inventory, block/entity interaction and commands | Spectator cannot affect gameplay; sees only A match entities/UI and is not routed into B. |
| Play Again success | Eliminate in A; have B lowest eligible | Admit into B after teleport success; detach A spectator only on commit; source A never selected. |
| Play Again source-exclusion race | A completes/resets while its eliminated spectator requests Play Again | A remains excluded for this request; use another instance or capacity fallback. |
| Play Again exhaustion | At instance cap with no other eligible target | Clear explanation; keep as non-interacting A spectator; auto-return at match end. |
| Back to Lobby | Choose action during match | Correlated Velocity return request; target application acknowledgement before reporting success; on failure retain safe pending/spectator state or configured fallback; no duplicate occupancy. |
| No choice | Eliminate and make no selection | Remains spectator to end and then auto-return attempted exactly once/retried per policy. |
| Spectator return failure | Remove/disable destination or cancel teleport | No success claim; bounded retry + configured safe fallback/message; do not rejoin match. |

Human visual claims require at least tier C; capture output alone is K.

## 6. Disconnect, disable, shutdown and crash tests (P + V)

| Case | Setup/action | Pass criterion |
| --- | --- | --- |
| Disconnect during admission | Quit after reservation and before teleport callback, then deliver callback | Reservation released; no membership/phantom count; callback ignored. |
| Disconnect waiting/countdown | Quit at 3/4/8 and observe state | Remove exactly once; countdown cancel only when below four; correct UI updates. |
| Disconnect in match | Quit living participant/spectator | Existing elimination/disconnect semantics remain coherent; task/audience/snapshot cleanup; match doesn't stall. |
| Plugin disable/reload while backend remains online | Start waiting and running matches, disable plugin | New admission refused; players/worlds/journals/overlays/tasks handled by drain; correlated Velocity return acknowledgements or retained pending state; no stale entities or false claims. Reload does not depend on lost memory snapshot. |
| Dedicated backend planned drain | V: request stop while proxy and Hub remain online | Admissions stop; each transfer has correlated target acknowledgement or retained/fallback result; stop proceeds only after policy says safe. |
| Normal Paper shutdown | Stop cleanly during wait and mid-match | onDisable uses API safely; player snapshots restored before disconnect where possible; journal recoverable; no world-delete race. |
| Abrupt process kill | Kill server during arena mutation and separately during recovery | No callback assumed; restart validates/recovers only owned world+journal; matchmaking remains disabled on any ambiguity. Player in-memory state is explicitly not guaranteed. |

## 7. Journal/recovery and filesystem tests (H + P)

- Version and schema mismatch; missing file; empty journal; duplicate coordinates; malformed entry; invalid block data; incorrect count/checksum; truncated YAML; invalid world UUID; forged same-name Hub/default world; mismatched instance ID; missing/altered owner marker; path traversal and symlink escape; temp/backup collision; atomic move not supported; disk write/flush failure.
- For every invalid/unverifiable journal, assert **zero block writes**, original evidence retained/quarantined, actionable error logged and matchmaking disabled for affected recovery scope.
- Valid crash journal: modify blocks only in a plugin-owned void instance; restart; recover before listeners/allocator open; inspect exact block baseline; run recovery a second time (idempotence).
- Inject crash after write-ahead save, after first restore, after all blocks before journal retirement, and after retirement; recovery must never lose the only valid journal or apply to another world.
- Verify tile-state policy: if any tile entities are allowed, mutate sign/container state and prove the journal restores it; otherwise reject/avoid those block types and verify invariant.
- Test old format-1 legacy file; it must be quarantined, never restored by name.

Headless tests can validate parsing, checksums, path canonicalization and transaction logic with temp files. Only a live server can establish Bukkit world UUID/path and actual block recovery semantics.

> **Phase 1.6 correction:** The additional mandatory A1–A7 acceptance matrix is in [`PHASE1_CORRECTED_ARCHITECTURE.md`](PHASE1_CORRECTED_ARCHITECTURE.md) §12. This test plan remains a proposal; no test was run for Phase 1.6. In particular, do not treat any prior test-plan row as proof of backend pre-reservation, transactional cross-server playerdata restore, exact fake-ID strategy, optional Citizens classloading or restart reconciliation.

## 8. Leak and longevity tests (S)

Repeat at least 100 full warm-reuse cycles and a separate cold-create/destroy series at 1, 2, 4 and configured max concurrency. Measure and retain time series for:

- Heap after GC / memory trend; MSPT/tick time.
- Loaded world count, world UUID/name and canonical folders.
- Entity count by world/type and plugin PDC ownership.
- Scheduled tasks by instance owner, including global scheduler and clone/mace tasks.
- Membership/reservations/player snapshots, audience viewers/boss bars.
- Journal entries and disk files/bytes; temp files and quarantines.
- Packet volume per audience and number of other concurrent instances.

Pass criteria: no monotonic unexplained increase after cleanup; all per-instance counts return to defined baseline; no cross-match packet growth. Record numerical target limits only after testing on deployment hardware. Do not infer `max-instances` from one run.

## 9. Required Option B Velocity/topology tests (V)

1. Test both supported front-end settings (Hub and Minigames config) with backend online: bound NPC click is validated by Citizens ID/UUID; Velocity routes to the one configured dedicated backend; distinguish proxy request result, target connection and backend matchmaking admission acknowledgement. On clean servers, start the shared Paper JAR in each role: frontend initializes only Citizens/bridge services and refuses operation if Citizens is absent; backend initializes match services without Citizens; invalid roles fail closed.
2. Backend offline, full, unready or rejecting: NPC click reports an honest failure; no phantom backend membership/seat; apply only configured fallback. Test proxy connect-request rejection and timeout separately.
3. Return from Back to Lobby and automatic match-end return: request ID correlation, configured destination, target confirmation; source cleanup/membership release occurs only at the defined safe commit point.
4. Forged client message, wrong source server, wrong target, duplicate/replayed request ID and stale acknowledgement: reject; no matchmaking/cleanup side effect.
5. Timeout before delivery, after request acceptance but before target connection, and after target connection but before application ack: each produces correct retry/fallback/retained state; never report success prematurely.
6. Destination unavailable during return: retain safe `RETURN_PENDING`/non-playing state or invoke explicit fallback; do not corrupt/reset the match instance or strand membership.
7. Front-end outage while multiple backend matches are running: continue countdowns, gameplay, eliminations, Play Again, reset and cleanup independently. NPC entry/return to unavailable front end may fail or use configured fallback, but no active match pauses or loses ownership.
8. Planned backend drain: close admissions, finish/abort by policy, correlate returns and wait for confirmations/fallback outcomes before shutdown. Abrupt backend/proxy/node failure has no callback guarantee; test recovery/fallback without asserting successful transfer.

## 10. Phase exit mapping

| Future phase | Minimum test gates |
| --- | --- |
| P1 | Existing reproducible regression + pinned Paper 1.21.1 compile/runtime baseline. |
| P2 | Journal validation/recovery, create/load/chunk prep/unload failures, safe restoration. |
| P3 | Two instances, independent task/state/world/entity cleanup, no single-match regression. |
| P4 | Lowest-ID/capacity/reservation/backend admission and match-role isolation. |
| P5 | Packet capture isolation plus real-client visual pass. |
| P6 | Play Again excluded source, Back to Lobby, no choice, exhaustion spectator fallback, return failure. |
| P7 | Full failure matrix, crash recovery, repeated cycles/resource measurements. |
| P8 | Fresh install/admin operation walkthrough. |
| P9 | Required approved-topology proxy request/ack/timeout/outage/drain suite. |

## 11. Phase 1.6 A1–A7 mandatory acceptance gates

These are additional acceptance requirements derived from the adversarial audit and corrected architecture. They are proposals for future authorized tests, not reported results.

| Finding | Test tier(s) | Required cases | Pass criteria |
|---|---|---|---|
| A1 — journal/recovery | H + P | Legacy format is observed/read-only and held for manual disposition; new journal unknown schema/version, malformed/truncated, bad count/checksum, duplicate coordinates, invalid block/tile state, missing world, UUID/owner/path mismatch, failed write/replace and interruption at every recovery boundary. | No legacy auto-restore/mutation. New invalid preflight causes zero world writes; evidence remains byte-identical; valid replay is idempotent; `READY` stays closed on any unknown. |
| A2 — audience and ID lifecycle | K + C | Two or more concurrent matches; profile add/refresh/remove; entity spawn/move/equipment/animation/remove; player transfer/disconnect/reconnect; teardown failure and attempted ID reuse. | Per-client capture proves exact prior-viewer scope, no cross-instance packets, unique live visible IDs, removal before safe reuse; then separate human-client visual/ghost check. |
| A3 — reservation before transfer | H + V + P | Last-seat race; backend grant/reject; connection failure after grant; backend offline/full/unready; duplicate/replay/stale token; quit, late arrival, absent context and lost callback; proxy restart at each boundary. | `admitted + reservations <= 8`; one active reservation per UUID; grant/transport success never increments occupancy; commit only after arrival, safe teleport and revalidation; every rejection has truthful safe staging/route. |
| A4 — transactional state restore | H + P + V | Fail/cancel teleport and each field/application step; disconnect/rejoin; repeat restore; restart frontend/backend before/after save/ack; exact playerdata/inventory plugin stack and save order. | Checkpoint remains until every required owning-server step is verified; retry is idempotent; no item loss/duplication; cross-server location is never applied; unsupported fields are explicitly excluded. |
| A5 — cleanup/readiness | P + K | Inject failure in players, tasks/callbacks, entities/hitboxes, packet/profile/viewer, UI, freeze, blocks/sign tile state, journal durability, reservation/return, chunk/world unload; repeat after partial success. | Structured result reports complete/failed/unknown; unknown blocks `READY`, allocation and deletion; second attempt is safe and evidence retained; every `READY` invariant has an observable check. |
| A6 — runtime/optional Citizens | H + P + V + C | Compile and start exact pinned API/server/runtime matrix; backend clean start/recovery without Citizens; frontend correct/missing Citizens; NPC create/delete/recreate/rebind; exact Velocity and packet/client matrix. | Artifact/build hashes recorded; no Citizens linkage on backend or split artifact chosen; exact supported matrix passes. Javadocs/metadata alone are not acceptance. |
| A7 — saga ownership/restart | H + P + V | Restart proxy, backend and frontend independently at each entry/return stage; missing, delayed, duplicate, stale and wrong-role acknowledgements; reconnect and source spectator retention. | Deterministic reconciliation from authoritative records; no duplicate admission/checkpoint application; unknown remains visible and bounded; no false success or world unload while a dependent player/viewer remains. |

**Mandatory future sequence:** run A1 recovery/identity tests before world readiness; A5 cleanup contract before allocator exposure; A2 audience/ID proof with P5 concurrent instances; A3 capacity races before proxy entry rollout; A4 and A7 exact-stack/restart matrix before promising return; A6 exact-version/classloading before support claims. Finish with target-hardware S-tier concurrency and at least 100 warm cleanup/reuse cycles plus cold-world lifecycle tests. No numerical concurrency cap is accepted without operator budgets and repeated measurements.
