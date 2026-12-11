# Mace Roulette Network 1.3.0 — deployment handoff

**Scope:** owner-operated deployment preparation for the validated network build. This is not a production installation, a hosting-panel integration, or authorization to change infrastructure.

## Read this first

The release was validated in disposable CI staging on Paper 1.21.4 build 232, Velocity 4.3.1 build 45, Citizens 2.0.37 build 3714, and the source commit shown below. The owner still has to configure Pterodactyl, private networking, Java, Citizens, and the NPC. No production Pterodactyl access or secret was used.

**Two gates remain visible:**

1. The CI artifact exists and the workflow reports that it inspected and round-tripped the bundle, but this sandbox could not retrieve the artifact bytes from GitHub's redirected artifact-storage host. The package inventory below distinguishes CI/source-manifest evidence from a local archive inspection. Re-download the successful CI artifact and verify it yourself before installation.
2. Validated baseline `9ef636266a96348fc7fc6b7051fb6dbee2df5bec` does not attach a `/mr join` handler in frontend role. This worktree now contains a candidate frontend command executor that forwards to the same network admission request as the NPC; it has not been compiled, run, or CI-validated here and is not part of the 1.3.0 artifact. Do not rely on or install the candidate until a new CI build and live acceptance pass.

## Navigation

1. [Pterodactyl server-by-server setup](PTERODACTYL_SETUP.md)
2. [Owner configuration worksheet](OWNER_CONFIGURATION_WORKSHEET.md)
3. [Ordered installation and verification checklist](INSTALLATION_CHECKLIST.md)
4. [Rollback and troubleshooting](ROLLBACK_AND_TROUBLESHOOTING.md)
5. [Release contents and checksums](RELEASE_CONTENTS.md)
6. [Production readiness and limitations](PRODUCTION_READINESS.md)
7. [Known release issue: `/mr join`](KNOWN_RELEASE_ISSUES.md)

## Fixed architecture

```text
Players --game connection--> Velocity proxy
                              |-- game route --> existing Hub OR Minigames Paper frontend
                              |                   Citizens NPC + Mace Roulette frontend role
                              |-- game route --> one dedicated Mace Roulette Paper backend JVM

Frontend plugin --authenticated private control request--> Velocity plugin
Velocity plugin --authenticated private control request--> backend plugin

Backend JVM owns allocations, match state, independent match runtimes/worlds,
player snapshots/restores, cleanup, and retirement. Each match is logical state,
not a Pterodactyl server, process, container, or allocation.
```

The frontend role accepts the NPC interaction and requests a transfer; it is not authoritative for queues, match state, world lifecycle, or cleanup. Either the existing Hub **or** Minigames server may host the frontend role; the registered Velocity server key and the role identities must be configured to match.

## Release identity

- Repository: `https://github.com/supersuperconsolinosteffo-tech/MINECRAFT`
- Validated baseline: `9ef636266a96348fc7fc6b7051fb6dbee2df5bec`
- CI: [successful exact-commit run](https://github.com/supersuperconsolinosteffo-tech/MINECRAFT/actions/runs/48889570420)
- CI artifact name: `MaceRoulette-9ef636266a96348fc7fc6b7051fb6dbee2df5bec`
- Expected network ZIP SHA-256, as reported by that CI run: `f931e32596b95a22eff284b5f1e58216bbfca59a92f86772b0ded238ef9a0a89`

The detailed evidence status and operational limits are in [Release contents](RELEASE_CONTENTS.md) and [Production readiness](PRODUCTION_READINESS.md). Do not treat a CI staging pass as proof that Pterodactyl production configuration or deployment has occurred.
