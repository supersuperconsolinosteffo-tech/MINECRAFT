# End-to-end network implementation status

**Status as of 2026-12-08: INCOMPLETE.** This file supersedes the old planning-only milestone authorization language for this mission, but does not treat unimplemented components as complete. The user's fixed topology/gameplay/security requirements remain authoritative. No production deployment or live server was touched.

## Implemented code (verification status varies)

- Phase 3A pure Java domain foundation: match lifecycle, deterministic numeric ordering, reservation/membership transitions, fixed four-second countdown, 4–8 player capacity, source-excluding Play Again decision, and structured cleanup outcomes. The current worktree adds a bounded/durable allocator path and cleanup-gated retirement; this addition has not compiled or run yet.
- Initial bounded authenticated control-frame codec: HMAC-SHA-256, correlation UUID, sender identifier, expiry window, sequence/replay guard. `network-common/` now adds a versioned bounded application-message schema, a wrapper binding application correlation to the authenticated envelope, and a bounded one-request-per-connection TCP server bound only to explicit loopback/site-local addresses. It checks an allowlist, message sender binding, replay, frame/application expiry, fixed worker/queue bounds and per-peer rate limits. The server is not wired into a Paper/Velocity role; replay/outbound sequence state is memory-only, the payload handler must supply durable idempotency, and no transfer saga/outbox is implemented. These changes and tests have not yet been compiled in CI.
- Monotonic durable ID storage primitive: OS single-writer lock, checksummed versioned record, atomic replace, file/directory flush, fail-closed corruption/uncertain persistence behavior. It is not connected to backend startup/registry/world identity.
- Current source contains initial `MatchRuntime`, per-runtime journal-directory, listener registration/teardown, private-lobby, `ManagedMatchWorlds`, per-world config and checksummed snapshot-store code. The standalone `PlayerStateManager` now persists snapshots before participant mutation, records RESTORING intent, verifies state/teleport, and only then retires the exact record. The store/runtime/world pieces still lack a backend registry and end-to-end lifecycle/restart coordinator; no live Paper test has exercised the Bukkit YAML codec or actual player restore.
- GitHub Actions run `48120275772` on commit `523e18e787bd772b419ef252aced992f9bee5d59` succeeded: Java 21 reproducible double build, server-independent tests (431 passed, 0 failed), patch-format check, and Paper plugin artifact upload. This is unit/build verification, not integrated network verification.
- The CI artifact is `MaceRoulette-1.2.5.jar`, 268,219 bytes, SHA-256 `b6beae65254c074e0f8aada911666fd653dd18433bc2130cf8ae6377b2039773`; the uploaded Actions artifact archive is 256,771 bytes. The artifact archive could not be downloaded in this sandbox, so the JAR bytes were not independently inspected.

## Required implementation still missing

| Area | Current status | Acceptance gap |
| --- | --- | --- |
| Paper runtime roles and topology | Existing plugin remains the legacy single-match plugin | No fail-closed frontend/backend role gate; no Citizens frontend; no single dedicated multi-match backend runtime. |
| Velocity | No Velocity source module or JAR | No trusted intent bridge, allowlisted server routing, connection lifecycle, acknowledgements or restart reconciliation. |
| Control plane | Bounded authenticated TCP server and typed schema, not wired into a role | No deployed role authorization, durable replay/outbound sequence state, durable idempotent request ledger, outbox, or reservation/transfer saga. HMAC does not encrypt; expose only on a private network. |
| Reservations / transfers | Domain-only in memory | No expiry scheduler or reservation confirmed before Velocity transfer; no arrival/lobby teleport verification and post-transfer membership commit. |
| Citizens | Not implemented | No numeric NPC-ID + UUID binding or frontend-only class-loading test. |
| Concurrent matches | Partial extraction only | Managers now have an unverified `MatchRuntime` owner and unique per-match journal folders, but startup still creates only the legacy `standalone` runtime. No backend registry, owned-world-to-runtime coordinator, safe player evacuation, or concurrent isolation test exists. |
| World and recovery lifecycle | Initial primitive only | `ManagedMatchWorlds` writes ownership markers and offers create/READY/destroy operations, but is not used by a registry and has no restart reconciliation for unresolved markers. Existing journal limitations remain; no safe operator reconciliation. |
| Player state recovery | Durable standalone path added | `PlayerStateManager` now uses per-runtime durable envelopes and verified restore/delete, but no integrated multi-match restart coordinator or live Paper restore test exists; offline/missing-world cases retain evidence and block cleanup. |
| Admin/player flows | Not implemented | No queue/Play Again/Back-to-Lobby/operator drain/status commands integrated with the network ledger. |
| Packaging/config/docs | Partial | Only existing Paper JAR CI artifact and checksum; no Velocity JAR, role-specific deployment config, installation/rollback/recovery walkthrough, or clean-install acceptance. |
| Validation | CI only | No actual Paper/Velocity/Citizens pinned-stack integration run, live server, packet/client isolation, failure-injection, soak/load benchmark, or production deployment. |

## Compatibility / release caveat

The repository targets the bundled Paper API 1.21.4 with Java 21. This does not validate the historical Paper 1.21.1 claim or any Velocity/Citizens versions. The current sandbox has neither `java` nor `javac`; local `./build.sh` and `./tools/run-tests.sh` attempts stop before compilation (`java: command not found`). The full current source did compile and pass the server-independent suite in GitHub Actions run `48119283536`. No Paper/Velocity/Citizens integration or live-server behavior has been validated. Do not install, release, or present the current artifact as the completed network product.

## Next implementation order

1. Establish an exact supported Paper/Velocity/Citizens/Java matrix and separate API artifacts; compile every runtime artifact in Java 21 CI.
2. Build and test the secure private control transport, typed/idempotent requests, durable replay/outbox and pre-transfer reservation/commit saga.
3. Add role-gated Paper startup and Citizens frontend binding, leaving backend classloading safe without Citizens.
4. Implement ownership-bound persistent recovery/journal and a dedicated backend lifecycle/allocator/ledger.
5. Extract the existing gameplay into per-instance context and scope every packet, UI, listener, task, entity, snapshot and cleanup resource; preserve current gameplay regressions.
6. Integrate spectators, Play Again, lobby return and operator flows; finish install/rollback/recovery docs and versioned Paper/Velocity checksummed artifacts.
7. Run fault injection, restart, proxy/backend/frontend integration, concurrent match isolation, and live-client/resource acceptance before any release claim.
