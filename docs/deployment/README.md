# Mace Roulette Network 1.3.1 — deployment handoff

This is an owner-operated Pterodactyl deployment guide, not panel automation, production installation, or authorization to change infrastructure. The package is eligible for owner-side installation only when downloaded from an all-green workflow run for the exact source SHA recorded in its embedded `RELEASE-MANIFEST.json`.

## Read first

- [Release contents and archive verification](RELEASE_CONTENTS.md)
- [Pterodactyl setup by server](PTERODACTYL_SETUP.md)
- [Owner configuration worksheet](OWNER_CONFIGURATION_WORKSHEET.md)
- [Ordered installation checklist](INSTALLATION_CHECKLIST.md)
- [Rollback and troubleshooting](ROLLBACK_AND_TROUBLESHOOTING.md)
- [Production readiness and owner/provider requirements](PRODUCTION_READINESS.md)
- [Command and release acceptance status](KNOWN_RELEASE_ISSUES.md)

The workflow acceptance uses Paper 1.21.4 build 232 on Java 21, Velocity 4.3.1 build 45 with Java 25 runtime (Java 21 bytecode), Citizens 2.0.37 build 3714, and pinned Mineflayer 4.39.0 / Node.js 22. Different runtimes and provider configuration are not implied to be verified. No production Pterodactyl panel, credentials, owner network, or live-player service was accessed.

## Architecture

```text
Players --game connection--> Velocity proxy
                              |-- game route --> existing Hub OR Minigames Paper frontend
                              |                   Citizens NPC and /mr join
                              |-- game route --> one dedicated Mace Roulette Paper backend JVM

Frontend --authenticated private control request--> Velocity
Velocity --authenticated private control request--> backend

Backend owns allocations, membership, match runtimes/worlds, snapshots,
cleanup and retirement. Matches are logical state, not separate servers/processes.
```

The Citizens NPC and frontend `/mr join` command share the authenticated admission path and player permission `maceroulette.play` (default `true`). The frontend does not allocate matches; Velocity validates/coordinates transfers, and the backend remains the only matchmaking and membership authority. Backend, Velocity, and frontend are separate roles; do not install both Paper roles on one server.

## Release identity and installation decision

- Release bundle: `MaceRoulette-Network-1.3.1.zip`
- Release artifact: `MaceRoulette-<accepted-source-sha>` in the successful workflow run for that exact source SHA.
- Inner ZIP integrity, complete member list, per-member sizes/hashes, role-JAR identity, runtime lock, release manifest, and secret/test-marker scan are enforced in CI before upload. The artifact is then downloaded on the runner and compared byte-for-byte with the inspected ZIP.
- Use the package's `dist/SHA256SUMS` for the nested ZIP and role JARs; use GitHub artifact metadata for the distinct outer Actions archive digest. The embedded `RELEASE-MANIFEST.json` binds the package to the accepted source/runtime evidence.

Do not install any run whose workflow conclusion or embedded manifest is not `PASS`. A CI pass is staging evidence only. The owner/provider must still verify the downloaded artifact and perform the manual requirements in [production readiness](PRODUCTION_READINESS.md). No production deployment or owner acceptance is claimed here.
