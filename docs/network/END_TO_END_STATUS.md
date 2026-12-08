# Mace Roulette Network — end-to-end status

**Verdict: C — INCOMPLETE (2026-12-08).** Source now contains Paper standalone/frontend/backend roles, a Citizens NPC entry bridge, a Velocity plugin, shared authenticated control transport, backend match registry/lifecycle, and deterministic network-bundle packaging. These are build-tested but are not evidence of an installed live multi-server network. Do not represent this as production-ready or acceptance-complete.

## Verified in CI

- Current branch commit: `74abb6884bb56174ddeb6951efa813fdbc868c76` (`Build Velocity bridge with its Java 25 toolchain`). GitHub Actions run [`48169935399`](https://github.com/supersuperconsolinosteffo-tech/MINECRAFT/actions/runs/48169935399) succeeded.
- CI ran the Paper Java 21 build twice and verified reproducible hashes for all three Paper role JARs; compiled the Velocity 4.3.1 plugin using Java 25; restored Java 21 and passed the full server-independent suite (**442 passed, 0 failed**); checked patch formatting; and uploaded the generated JARs, bundle, and `SHA256SUMS` as a run artifact.
- The build's Paper JAR SHA-256 values, in sorted filename order (`MaceRoulette-1.2.5.jar`, `MaceRoulette-Backend-1.2.5.jar`, `MaceRoulette-Frontend-1.2.5.jar`), were `167954fd78cc3cbb7743cd58a4ac3939b8bd947821a18709395dfc880b3ee9be`, `e464c01c99a407d0ae9c45b93f87d68184c316fbb746ee45f03943aa39104183`, and `d995a026a6e4eb51acab8afaca39c1ed729fe856d43e0d2680302b480aec6f66` respectively. The CI artifact itself could not be downloaded from this sandbox because GitHub's artifact blob host is outside the available network hosts; therefore the Velocity JAR and ZIP checksums have not been independently inspected here. Use `dist/SHA256SUMS` in the uploaded artifact as the authoritative complete listing.
- A local Python smoke test passed for role-config generation, deterministic bundle creation, and every member checksum. It used dummy Paper JAR inputs and does not validate Java binaries or server behavior.
- Earlier CI run `48169783105` caught that Velocity 4.3.1's annotation processor is Java 25 class-file version 69. CI was updated to compile the proxy bridge with Java 25 and explicitly return to Java 21 for Paper tests. This also means the **Velocity 4.3.1 proxy process itself requires Java 25**; Paper roles run on Java 21.

## Implemented components (not equivalent to acceptance proof)

- `src/main/java/dev/maceroulette/MaceRoulettePlugin.java` has explicit `standalone`, `frontend`, and `backend` startup gates. The frontend binds a Citizens NPC by numeric ID plus UUID, validates the binding at interaction time, and requests a match through the authenticated proxy control client. The backend starts its registry and dedicated admission path without loading Citizens classes.
- `velocity-plugin/` implements the Velocity-side control bridge, allowlisted frontend source servers, player connection transfer, return routing, pending-transfer handling, and arrival notification. The Paper backend validates the ticket in its actual Paper join-event path before admitting the player.
- `network-common/` contains the bounded versioned message schema and authenticated client/server transport. Secrets are environment-backed; listeners/configuration reject public/wildcard addresses. This is HMAC authentication, not encryption, and deployment firewalls remain required.
- The backend registry creates isolated match runtime/world resources and has durable ID/world/player-state primitives. The code and current server-independent tests have not proven restart reconciliation, world/player restoration, or concurrent runtime behavior against a real Paper server.
- `build.sh`, `tools/create_role_configs.py`, and `tools/package_network_bundle.py` generate standalone/backend/frontend Paper JARs, role config templates, the Velocity JAR, deterministic ZIP layout, and checksums. `docs/network/INSTALL_NETWORK.md` describes manual installation and current limitations.

## Acceptance gaps that remain

| Requirement | Status / evidence still needed |
| --- | --- |
| Live Citizens → Velocity → Paper flow | No installed pinned-stack test. Citizens runtime compatibility is a soft-dependency reflection path and is not version-pinned or exercised. No real player click, transfer, Paper join-event admission, rejection/rollback, or return journey has been demonstrated. |
| One dedicated backend running concurrent matches | Registry/runtime code exists, but no real Paper multi-match isolation test, server/client packet isolation check, load/soak evidence, or failure-injection run exists. |
| Secure idempotency and recovery across restart | Authenticated messages are bounded and peer-authorized, but reservations, replay guards, transfer state, and idempotency are not a durable cross-process ledger/outbox. Proxy/backend restart reconciliation is incomplete. Ambiguous recovery evidence intentionally fails closed; a verified operator recovery procedure/tool is still missing. |
| Player experience | NPC entry, `/mrnetwork` diagnostics, reservation transfer, and some lobby return paths exist. Play Again, robust offline/retry handling, full spectator lifecycle, and complete quit/disconnect/failure recovery remain unverified or incomplete. |
| Upgrade and rollback | A deterministic install bundle and manual installation guide exist. There is no automated installer/upgrade/rollback command or demonstrated clean install/upgrade/rollback cycle. |
| Pinned reproducible integration evidence | Paper API 1.21.4, Velocity API/plugin 4.3.1, Java 21 Paper / Java 25 proxy are compiled in CI. Citizens is not pinned, and CI runs no Paper/Velocity/Citizens server integration harness. Bundle binary checksums have not been independently retrieved in this sandbox. |

## Artifacts and safe handling

Successful run `48169935399` uploaded `MaceRoulette-74abb6884bb56174ddeb6951efa813fdbc868c76` containing the role JARs, Velocity JAR, `MaceRoulette-Network-1.3.0.zip`, and `SHA256SUMS` (14-day retention). Download the artifact from that run and verify the included sums before any test installation. The bundle is an engineering build only. Keep the control ports private; do not put secrets in config files; preserve world markers and snapshots if startup rejects recovery state.

## Local validation limitations

This sandbox has no `java`, `javac`, or `mvn`; local Java build/tests could not run. CI is the evidence for Java compilation and the 442 server-independent tests. Python packaging syntax, role substitutions, and bundle member checksums were exercised locally. No live server or production deployment was touched.
