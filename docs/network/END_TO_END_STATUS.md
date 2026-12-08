# End-to-end network implementation status

**Status as of 2026-12-08: INCOMPLETE.** This file supersedes the old planning-only milestone authorization language for this mission, but does not treat unimplemented components as complete. The user's fixed topology/gameplay/security requirements remain authoritative. No production deployment or live server was touched.

## Implemented code (verification status varies)

- Phase 3A pure Java domain foundation: match lifecycle, deterministic numeric ordering, reservation/membership transitions, fixed four-second countdown, 4–8 player capacity, source-excluding Play Again decision, and structured cleanup outcomes. The current worktree adds a bounded/durable allocator path and cleanup-gated retirement; this addition has not compiled or run yet.
- Initial bounded authenticated control-frame codec: HMAC-SHA-256, correlation UUID, sender identifier, expiry window, sequence/replay guard. The replay guard supports snapshots but no durable store is wired to it; codec is not a transport or application protocol.
- Monotonic durable ID storage primitive: OS single-writer lock, checksummed versioned record, atomic replace, file/directory flush, fail-closed corruption/uncertain persistence behavior. It is not connected to backend startup/registry/world identity.
- Current source contains initial `MatchRuntime`, per-runtime journal-directory, listener registration/teardown, private-lobby, `ManagedMatchWorlds`, per-world config and checksummed snapshot-store code. These are unintegrated, uncompiled work-in-progress; there is no backend registry or lifecycle/restart coordinator, and `PlayerStateManager` still does not use the snapshot store.
- Java 21 CI on GitHub Actions provides reproducible double-build hash check, server-independent test runner, formatting check, Paper plugin artifact upload and SHA-256 manifest. The last completed run for remote tip `5043077d59b4e0400482dc37542100f1f35ca592` failed during the reproducible build; useful compiler output was not retrieved. Earlier successful workflow runs do not validate the subsequent runtime changes.
- Existing server-independent tests cover the domain, HMAC tamper/expiry/replay behavior, replay snapshot/restart behavior, and local-filesystem ID persistence/corruption rejection. New snapshot/retirement tests have been added locally but are not yet executed.

## Required implementation still missing

| Area | Current status | Acceptance gap |
| --- | --- | --- |
| Paper runtime roles and topology | Existing plugin remains the legacy single-match plugin | No fail-closed frontend/backend role gate; no Citizens frontend; no single dedicated multi-match backend runtime. |
| Velocity | No Velocity source module or JAR | No trusted intent bridge, allowlisted server routing, connection lifecycle, acknowledgements or restart reconciliation. |
| Control plane | Codec only | No private authenticated listener/transport, role authorization, typed payload schema, durable replay state, idempotent request ledger, outbox, rate limits or transfer saga. Do not expose the codec as a network listener. |
| Reservations / transfers | Domain-only in memory | No expiry scheduler or reservation confirmed before Velocity transfer; no arrival/lobby teleport verification and post-transfer membership commit. |
| Citizens | Not implemented | No numeric NPC-ID + UUID binding or frontend-only class-loading test. |
| Concurrent matches | Partial extraction only | Managers now have an unverified `MatchRuntime` owner and unique per-match journal folders, but startup still creates only the legacy `standalone` runtime. No backend registry, owned-world-to-runtime coordinator, safe player evacuation, or concurrent isolation test exists. |
| World and recovery lifecycle | Initial primitive only | `ManagedMatchWorlds` writes ownership markers and offers create/READY/destroy operations, but is not used by a registry and has no restart reconciliation for unresolved markers. Existing journal limitations remain; no safe operator reconciliation. |
| Player state recovery | Existing manager remains in-memory | `DurablePlayerSnapshotStore` is an unintegrated envelope primitive with local tests added; player capture/restore still uses the in-memory `PlayerStateManager`, with no durable snapshot/checkpoint or verified restore-before-delete fence. |
| Admin/player flows | Not implemented | No queue/Play Again/Back-to-Lobby/operator drain/status commands integrated with the network ledger. |
| Packaging/config/docs | Partial | Only existing Paper JAR CI artifact and checksum; no Velocity JAR, role-specific deployment config, installation/rollback/recovery walkthrough, or clean-install acceptance. |
| Validation | CI only | No actual Paper/Velocity/Citizens pinned-stack integration run, live server, packet/client isolation, failure-injection, soak/load benchmark, or production deployment. |

## Compatibility / release caveat

The repository targets the bundled Paper API 1.21.4 with Java 21. This does not validate the historical Paper 1.21.1 claim or any Velocity/Citizens versions. The current sandbox has neither `java` nor `javac`; `./build.sh` and `./tools/run-tests.sh` were attempted and stop before compilation (`java: command not found`). The remote `5043077` workflow failed in the build step; the new local changes have no CI result yet. Do not install, release, or present the current artifact as the completed network product.

## Next implementation order

1. Establish an exact supported Paper/Velocity/Citizens/Java matrix and separate API artifacts; compile every runtime artifact in Java 21 CI.
2. Build and test the secure private control transport, typed/idempotent requests, durable replay/outbox and pre-transfer reservation/commit saga.
3. Add role-gated Paper startup and Citizens frontend binding, leaving backend classloading safe without Citizens.
4. Implement ownership-bound persistent recovery/journal and a dedicated backend lifecycle/allocator/ledger.
5. Extract the existing gameplay into per-instance context and scope every packet, UI, listener, task, entity, snapshot and cleanup resource; preserve current gameplay regressions.
6. Integrate spectators, Play Again, lobby return and operator flows; finish install/rollback/recovery docs and versioned Paper/Velocity checksummed artifacts.
7. Run fault injection, restart, proxy/backend/frontend integration, concurrent match isolation, and live-client/resource acceptance before any release claim.
