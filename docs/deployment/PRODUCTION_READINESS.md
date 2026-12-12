# Production readiness — owner-side gates

## Staging and release status

The 1.3.1 workflow is designed to build and upload a candidate bundle only after exact-source Java builds, the full server-independent suite, integration-harness checks, offline installer tests, real disposable Paper/Citizens/Velocity/Mineflayer acceptance, final ZIP inspection, and uploaded-artifact byte round-trip pass. The embedded `RELEASE-MANIFEST.json` and run evidence identify the exact accepted SHA and assertion results. A failed or incomplete run is not releasable. A CI pass validates disposable staging only; it is not Pterodactyl installation or production acceptance.

No production Pterodactyl panel, provider network, owner credentials, or live-player service was accessed. The owner/operator must make and record all production decisions.

## Owner/provider requirements before any installation

1. Download the artifact for the exact PASS source SHA. Verify the outer Actions archive provenance separately from the nested network ZIP. Check the nested ZIP against `dist/SHA256SUMS`, run archive integrity checks, and verify its internal manifest, complete member inventory, role JAR hashes, runtime lock, and secret-free owner templates.
2. Review the embedded dependency matrix: Paper 1.21.4 build 232 on Java 21, Velocity 4.3.1 build 45 with Java 25 process runtime (Java 21 bytecode), Citizens 2.0.37 build 3714 on frontend, and pinned Mineflayer 4.39.0 / Node.js 22 for acceptance. Other versions or Pterodactyl images remain unverified until separately tested.
3. Confirm provider-approved private routes and narrow ACLs for control listeners. HMAC authenticates the control protocol but does **not** encrypt it; never expose control ports publicly.
4. Preserve the owner's existing Velocity/Paper authentication and forwarding configuration. CI's disposable offline clients and `forwarding-mode=none` do not certify production identity forwarding or secure proxy-to-Paper trust.
5. Generate a strong shared secret out of band. Supply the same value only through protected Pterodactyl process environment variables, using the configured variable name. Do not place its value in YAML, properties, command lines, logs, Git, or support reports.
6. Confirm Paper/Velocity/Citizens compatibility, Java images, persistent plugin/world storage, allocations, ACLs, backups and a tested provider restore procedure. Plan a maintenance window and rollback across all three services.
7. Install in the documented order: backend Paper, Velocity, then the chosen existing Hub or Minigames Paper frontend with Citizens. Configure only actual source-defined keys, bind the intended Citizens numeric ID/UUID, and use authorized test accounts before reopening traffic.
8. Owner/provider must observe health, forwarding, persistence, recovery, capacity, and cleanup under their actual environment; record approval and rollback decision. CI does not make this acceptance decision.

## Verified architecture and current scope

- One dedicated Paper backend JVM owns matchmaking, membership, concurrent logical match runtimes, managed worlds, player snapshots/restores, and retirement. Matches are not separate Pterodactyl servers or processes.
- The existing Hub **or** Minigames Paper server hosts the frontend role and Citizens NPC. Players may also use `/mr join` or `/maceroulette join` there with `maceroulette.play`; NPC and command share the authenticated admission path and local duplicate suppression.
- Velocity remains the player-facing game proxy and transfer coordinator. It forwards requests; the backend remains the match/membership authority.
- Release ZIP contains role plugins, role templates, local installer, runtime lock, release manifest, and checksums. It does not contain Paper, Velocity, or Citizens server binaries and is not a Pterodactyl installer.
- Backend default `max-matches: 32` is a capacity setting, not a measured performance or safe-concurrency promise. Owner load testing is still required.
- The integration harness does not certify production forwarding/authentication, provider networking, real-user operations, or production rollback. Automatic restart reconciliation and crash-time recovery beyond the documented staging checks remain limitations; preserve ambiguous markers/snapshots and escalate rather than deleting state.

## Decision

**Ready for owner-side Pterodactyl installation only when** the exact selected run is all-green, the downloaded artifact matches its manifest and checksums, and the owner/provider completes the requirements above. This document makes no claim that production has been installed, tested, or accepted.
