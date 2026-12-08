# End-to-end network implementation status

**Status as of 2026-12-08: INCOMPLETE.** This file supersedes the old planning-only milestone authorization language for this mission, but does not treat unimplemented components as complete. The user's fixed topology/gameplay/security requirements remain authoritative. No production deployment or live server was touched.

## Implemented and verified in this checkout

- Phase 3A pure Java domain foundation: match lifecycle, deterministic numeric ordering, reservation/membership transitions, fixed four-second countdown, 4–8 player capacity, source-excluding Play Again decision, and structured cleanup outcomes.
- Initial bounded authenticated control-frame codec: HMAC-SHA-256, correlation UUID, sender identifier, expiry window, sequence/replay guard. The replay guard supports snapshots but no durable store is wired to it; codec is not a transport or application protocol.
- Monotonic durable ID storage primitive: OS single-writer lock, checksummed versioned record, atomic replace, file/directory flush, fail-closed corruption/uncertain persistence behavior. It is not connected to backend startup/registry/world identity.
- Java 21 CI on GitHub Actions: reproducible double-build hash check, complete server-independent test runner, formatting check, versioned Paper plugin artifact upload, SHA-256 manifest. The latest workflow run is recorded in the session/task report.
- Server-independent tests cover the domain, HMAC tamper/expiry/replay behavior, replay snapshot/restart behavior, and local-filesystem ID persistence/corruption rejection.

## Required implementation still missing

| Area | Current status | Acceptance gap |
| --- | --- | --- |
| Paper runtime roles and topology | Existing plugin remains the legacy single-match plugin | No fail-closed frontend/backend role gate; no Citizens frontend; no single dedicated multi-match backend runtime. |
| Velocity | No Velocity source module or JAR | No trusted intent bridge, allowlisted server routing, connection lifecycle, acknowledgements or restart reconciliation. |
| Control plane | Codec only | No private authenticated listener/transport, role authorization, typed payload schema, durable replay state, idempotent request ledger, outbox, rate limits or transfer saga. Do not expose the codec as a network listener. |
| Reservations / transfers | Domain-only in memory | No expiry scheduler or reservation confirmed before Velocity transfer; no arrival/lobby teleport verification and post-transfer membership commit. |
| Citizens | Not implemented | No numeric NPC-ID + UUID binding or frontend-only class-loading test. |
| Concurrent matches | Not implemented | Existing managers, listeners, packet clones, UI, tasks, arena and lobby remain singletons/global; cross-instance isolation has not been refactored or tested. |
| World and recovery lifecycle | Not implemented | No owner-marked world lifecycle, bounded preparation/READY barrier, durable block/tile journal, crash recovery, cleanup/quarantine, or safe operator reconciliation. Legacy journals remain unsuitable for network recovery. |
| Player state recovery | Existing manager is in-memory | No durable snapshots/checkpoints or verified restore-before-delete fence. |
| Admin/player flows | Not implemented | No queue/Play Again/Back-to-Lobby/operator drain/status commands integrated with the network ledger. |
| Packaging/config/docs | Partial | Only existing Paper JAR CI artifact and checksum; no Velocity JAR, role-specific deployment config, installation/rollback/recovery walkthrough, or clean-install acceptance. |
| Validation | CI only | No actual Paper/Velocity/Citizens pinned-stack integration run, live server, packet/client isolation, failure-injection, soak/load benchmark, or production deployment. |

## Compatibility / release caveat

The repository currently builds its existing Paper plugin against bundled Paper API 1.21.4 with Java 21. This does not validate the historical Paper 1.21.1 claim or any Velocity/Citizens versions. The local sandbox has no Java/Javac; compile and server-independent tests have passed only in GitHub Actions Java 21. Do not install, release, or present the current artifact as the completed network product.

## Next implementation order

1. Establish an exact supported Paper/Velocity/Citizens/Java matrix and separate API artifacts; compile every runtime artifact in Java 21 CI.
2. Build and test the secure private control transport, typed/idempotent requests, durable replay/outbox and pre-transfer reservation/commit saga.
3. Add role-gated Paper startup and Citizens frontend binding, leaving backend classloading safe without Citizens.
4. Implement ownership-bound persistent recovery/journal and a dedicated backend lifecycle/allocator/ledger.
5. Extract the existing gameplay into per-instance context and scope every packet, UI, listener, task, entity, snapshot and cleanup resource; preserve current gameplay regressions.
6. Integrate spectators, Play Again, lobby return and operator flows; finish install/rollback/recovery docs and versioned Paper/Velocity checksummed artifacts.
7. Run fault injection, restart, proxy/backend/frontend integration, concurrent match isolation, and live-client/resource acceptance before any release claim.
