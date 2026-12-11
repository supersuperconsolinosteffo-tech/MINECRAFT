# Mace Roulette Network — end-to-end status

**Verdict: C — NOT ACCEPTED for production (2026-12-09).** The source, reproducible plugin builds, installation bundle, offline installer tests, and disposable real-server acceptance harness are present. GitHub Actions has compiled/tested the Java code and produced checksummed artifacts. The harness has **not** been run against real Paper, Velocity, and Citizens processes, so the requested end-to-end and recovery acceptance is not established. Do not call this production-ready or claim the network has passed live acceptance.

## Repository and CI evidence

- Active branch: `arena/c7d1f856-minecraft`; current implementation commit before this status-only update: `406def2efc87639bad6ce106d45726e79f91b6d2` (`Report distributable artifact sizes with checksums`).
- Successful GitHub Actions run: [48277846183](https://github.com/supersuperconsolinosteffo-tech/MINECRAFT/actions/runs/48277846183), for `406def2efc87639bad6ce106d45726e79f91b6d2`.
- CI completed twice-clean Java builds for the Paper roles and Velocity bridge, required matching hashes between clean builds, compiled the test-only Paper probe, validated the live-harness Python/Node syntax and locked Mineflayer install, ran offline installer tests, checked patch formatting, and uploaded the build artifacts. Test summary: **444 passed, 0 failed**. This count is the server-independent suite; it is not a count of live server checks.
- CI Java/version targets: Java 21 for Paper 1.21.4 plugin builds, probe, and server-independent tests; Java 25 for Velocity 4.3.1 plugin compilation (bridge bytecode is Java 21-compatible). Runtime Paper and Velocity server processes were not started by CI.
- Citizens: the harness specifies Citizens 2.0.37 metadata, but no Citizens JAR is pinned in the repo or CI, and Citizens/Paper compatibility has not been exercised. There is no live Citizens compatibility result or complete Java/Paper/Velocity/Citizens runtime matrix.

## Final successful CI artifacts

Run `48277846183` uploaded artifact `MaceRoulette-406def2efc87639bad6ce106d45726e79f91b6d2` (14-day retention at upload). The workflow verified the role JARs match across clean builds and emitted these file sizes and SHA-256 hashes:

| Artifact | Bytes | SHA-256 |
|---|---:|---|
| `MaceRoulette-1.2.5.jar` | 334,386 | `e04be7af1a2ce961bc065a7912ad2433a0dcc9843f584c7e43a880e075bd8976` |
| `MaceRoulette-Backend-1.2.5.jar` | 334,387 | `fba6e216d84762c8d967eb6a08f1e0f6057f2e3c312ed82959a93bdd33cc31d8` |
| `MaceRoulette-Frontend-1.2.5.jar` | 334,388 | `7948e3707a00904dd61176a9cab8f4959ae10f791eb83cc92f9e33f259b61fbd` |
| `MaceRoulette-Velocity-1.3.0.jar` | 46,077 | `7184e0bb5ad4f570964d0230a90c69fc35f97500c71fdaca22eb085a1ca271fe` |
| `MaceRoulette-Network-1.3.0.zip` | 700,485 | `7a116f0dc07b0240d23122102d2af273036f48e731ff84140c688feb2068ec6a` |

These values are from successful CI artifact annotations. The ZIP and JAR bytes were not downloaded and independently rehashed in this sandbox. Verify `SHA256SUMS` from the run artifact before local installation. No release was published.

## Implemented and tested locally/through CI

- Preserved topology: one dedicated Paper backend JVM manages multiple isolated logical matches; frontend Paper/Citizens and Velocity proxy are separate roles.
- Backend `/mrnetwork playagain` uses a player-snapshot handoff, queues/validates target admission, detaches an eliminated spectator from the source, and includes recovery/rollback reporting. Reservation responses are idempotent for duplicate request IDs, reject ID reuse with different content, and expire cached responses. These code paths compile and are included in server-independent checks, but have not been exercised in a live server.
- Added a disposable integration harness that stages actual Hub Paper + Citizens, Velocity, one multi-match backend Paper process, and real Mineflayer protocol clients. Its intended gates include NPC click, reservation/transfer/admission, lobby return, simultaneous logical matches, and match-world block isolation. Test-only probe compilation and harness syntax/dependency checks passed in CI; **the harness itself was not run**.
- Added deterministic network bundle creation and local-only installer/upgrade/checksum/rollback tooling. Offline installer tests passed **6/6** within the 444-test CI total. No live three-server install or rollback was performed.
- Java implementation and build tests: green in the successful Java 21/25 CI run. Local `./build.sh` could not run in this sandbox because Java is absent; do not interpret that local failure as a CI failure.

## Acceptance gates still open

| Gate | Evidence/status |
|---|---|
| Real Citizens NPC click → Velocity reservation/transfer → Paper join and verified admission | Harness implemented, but no run or logs. No real NPC-to-backend acceptance evidence. |
| Concurrent logical matches and packet/entity isolation | Harness includes multi-match/world checks, but has not run. No runtime evidence for fake entity ID collisions/audience isolation or concurrency under load. |
| Restart, stale-ticket, fault injection, durable reconciliation, crash recovery | Not established. Harness README explicitly excludes proxy/backend restart reconciliation, stale-ticket/failure injection, crash-time snapshot/world recovery, and full match completion. Ambiguous backend recovery state fails closed; automated operator recovery procedure remains incomplete. |
| Play Again, return-to-lobby, spectator and completion paths | Code and harness plans exist; no live Play Again or full lifecycle test. Harness only plans/tests lobby return and re-entry when actually run. |
| Java/Paper/Velocity/Citizens compatibility matrix | Build targets are pinned to Paper API 1.21.4 / Java 21 and Velocity API 4.3.1 with Java 25 compilation. Exact server artifacts are not staged; Citizens 2.0.37 is metadata only, not a pinned or tested runtime. |
| Complete package and rollback validation | CI produced checksummed five-file artifact set. Installer unit/integration tests passed offline, but no actual staged-server install/upgrade/rollback cycle was run. |

## Safety and limitations

All integration instructions restrict the runner to temporary isolated server folders, loopback listeners, disposable secrets/worlds, and test processes. No production server or credential was accessed. Keep control ports private; HMAC is authentication, not encryption. Preserve unresolved world markers, journals, and snapshots if backend startup refuses recovery state. The harness does not replace a real acceptance run, and this status does not authorize deployment.
