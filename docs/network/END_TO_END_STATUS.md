# End-to-end network implementation status

**Status as of 2026-12-08: INCOMPLETE.** This file supersedes the old planning-only milestone authorization language for this mission, but does not treat unimplemented components as complete. The user's fixed topology/gameplay/security requirements remain authoritative. No production deployment or live server was touched.

## Implemented code (verification status varies)

- Phase 3A pure Java domain foundation: match lifecycle, deterministic numeric ordering, reservation/membership transitions, fixed four-second countdown, 4–8 player capacity, source-excluding Play Again decision, and structured cleanup outcomes. The current worktree adds a bounded/durable allocator path and cleanup-gated retirement; this addition has not compiled or run yet.
- Initial bounded authenticated control-frame codec: HMAC-SHA-256, correlation UUID, sender identifier, expiry window, sequence/replay guard. `network-common/` now adds a versioned bounded application-message schema, a wrapper binding application correlation to the authenticated envelope, and a bounded one-request-per-connection TCP server bound only to explicit loopback/site-local addresses. It checks an allowlist, message sender binding, replay, frame/application expiry, fixed worker/queue bounds and per-peer rate limits. The server is not wired into a Paper/Velocity role; replay/outbound sequence state is memory-only, the payload handler must supply durable idempotency, and no transfer saga/outbox is implemented. Java 21 CI run `48126867404` at `9cdb490` compiled the new module and passed the expanded server-independent suite. Its new loopback test exercises the generic TCP endpoint only, not a Paper/Velocity deployment.
- Monotonic durable ID storage primitive: OS single-writer lock, checksummed versioned record, atomic replace, file/directory flush, fail-closed corruption/uncertain persistence behavior. It is not connected to backend startup/registry/world identity.
- Current source contains initial `MatchRuntime`, per-runtime journal-directory, listener registration/teardown, private-lobby, `ManagedMatchWorlds`, per-world config and checksummed snapshot-store code. The standalone `PlayerStateManager` now persists snapshots before participant mutation, records RESTORING intent, verifies state/teleport, and only then retires the exact record. The store/runtime/world pieces still lack a backend registry and end-to-end lifecycle/restart coordinator; no live Paper test has exercised the Bukkit YAML codec or actual player restore.
- GitHub Actions run `48126867404` on commit `9cdb490` succeeded: Java 21 reproducible double build, 441 server-independent tests passed / 0 failed, patch-format check, and Paper plugin artifact upload. The added loopback TCP test is transport-only evidence; it does not exercise Minecraft, a proxy, Citizens, or multi-match gameplay.
- That CI artifact is `MaceRoulette-1.2.5.jar`, 283,038 bytes, SHA-256 `5d91e2a25a143823d7bc8c8fb71612b65985e425f422f10976b6179525270337`. This is still only the existing Paper plugin artifact, not a role-specific install package. The uploaded Actions artifact has not been downloaded and independently inspected in this turn.
- Earlier run `48120275772` (431 passed / 0 failed) and its 268,219-byte artifact hash are historical evidence only; they do not describe the current artifact.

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
| Validation | Java 21 build/tests plus a generic TCP loopback test | No actual Paper/Velocity/Citizens pinned-stack integration run, live server, simultaneous-match isolation, packet/client isolation, failure-injection, soak/load benchmark, or production deployment. |

## Compatibility / release caveat

The repository targets the bundled Paper API 1.21.4 with Java 21. This does not validate the historical Paper 1.21.1 claim or any Velocity/Citizens versions. The current sandbox has neither `java` nor `javac`; local `./build.sh` and `./tools/run-tests.sh` attempts stop before compilation (`java: command not found`). The current source at `9cdb490` compiled in Java 21 and passed 441 server-independent checks in Actions run `48126867404`. No Paper/Velocity/Citizens integration or live-server behavior has been validated. Do not install, release, or present the current artifact as the completed network product.

## Next implementation order

1. Establish an exact supported Paper/Velocity/Citizens/Java matrix and separate API artifacts; compile every runtime artifact in Java 21 CI.
2. Wire the generic transport into explicitly authorized Paper/Velocity roles; add durable replay/outbound sequences, idempotent request storage/outbox, reservation expiry, and pre-transfer/verified-arrival commit saga.
3. Add role-gated Paper startup and Citizens frontend binding, leaving backend classloading safe without Citizens.
4. Implement ownership-bound persistent recovery/journal and a dedicated backend lifecycle/allocator/ledger.
5. Extract the existing gameplay into per-instance context and scope every packet, UI, listener, task, entity, snapshot and cleanup resource; preserve current gameplay regressions.
6. Integrate spectators, Play Again, lobby return and operator flows; finish install/rollback/recovery docs and versioned Paper/Velocity checksummed artifacts.
7. Run fault injection, restart, proxy/backend/frontend integration, concurrent match isolation, and live-client/resource acceptance before any release claim.
