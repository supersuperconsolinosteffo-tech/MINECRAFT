# Mace Roulette Network installation bundle

The 1.3.1 bundle contains the Paper frontend JAR for Hub/Minigames, the Velocity proxy bridge, the Paper backend JAR for one dedicated multi-match JVM, three Paper/Velocity configuration templates, the local installer, this guide, `runtime-lock.json`, `RELEASE-MANIFEST.json`, and `SHA256SUMS`. The runtime lock records pinned acceptance dependencies; no server runtime or Citizens binary is bundled. The release manifest identifies the exact accepted source SHA and records CI acceptance assertions and role-JAR hashes. Do not treat a candidate bundle as releasable unless its manifest verdict is `PASS`. Do not install both Paper role JARs on the same server. The frontend is a Citizens soft-dependency role; the backend does not load Citizens classes.

## Pinned build targets

- Java 21 for the two Paper servers and Paper plugin build.
- Java 25 for the Velocity 4.3.1 proxy process and Velocity bridge build; Velocity 4.3.1's annotation processor/API is class-file version 69 and cannot run on Java 21. The bridge is compiled with Java 21 bytecode (`--release 21`), but the proxy itself needs Java 25.
- Paper API 1.21.4 for the two Paper role artifacts.
- Velocity API 4.3.1 for the proxy artifact.
- Citizens is accessed through its public runtime API using a soft dependency. The 1.3.1 CI acceptance runtime lock records the tested Citizens 2.0.37 build 3714 and checksum; the package does not include the Citizens binary. Verify compatibility with the owner-selected Paper deployment before installing.

## Player entry commands

On the Paper `frontend` role, players may use `/mr join` (alias `/maceroulette join`). It requires `maceroulette.play`, which defaults to true in the plugin descriptor. Citizens NPC admission remains supported and calls the same authenticated frontend admission method. Backend allocation and membership confirmation remain authoritative; frontend messages do not claim a match is joined until Velocity confirms backend admission. The legacy standalone role keeps its existing `/mr` command behavior.

## Install locations

1. **Dedicated backend Paper server (one JVM for all matches):** install `Paper/Dedicated-MaceRoulette-Backend-1.2.5.jar` in `<backend>/plugins/`. Set `network.role: backend` in `plugins/MaceRoulette/config.yml`. Set a unique backend identity, one Velocity peer identity, a private control bind address, the Velocity control endpoint, the Hub server key, and match/resource limits. Make sure the environment variable named by `network.backend.secret-env` is available to the Paper process.
2. **Velocity:** install `Velocity/MaceRoulette-Velocity-1.3.1.jar` in `<proxy>/plugins/`. On first boot it writes `plugins/maceroulette-velocity/config.properties`; edit server keys, private endpoints, identities, allowed frontend Paper server names, and peer identities. The key itself comes from the configured process environment variable, not this file.
3. **Hub or Minigames Paper server:** install `Paper/Hub-MaceRoulette-Frontend-1.2.5.jar` in `<frontend>/plugins/`, install Citizens separately, set `network.role: frontend`, and configure the Velocity endpoint, frontend identity, backend destination server key, and the same process-environment secret. Create the NPC normally with Citizens, then run `/mrnetwork npc bind <citizens-id>` with `maceroulette.network.admin`. Verify with `/mrnetwork npc status`.
4. **Standalone legacy server:** use `Paper/MaceRoulette-1.2.5.jar` with `network.role: standalone` (the backward-compatible default).

## Secret handling and network ACLs

Generate at least 32 random bytes out of band (for example, use an OS cryptographic random generator) and provide the same key through the process environment variable on the frontend Paper process, Velocity, and backend Paper process. Hex or Base64 are accepted. Never put the value in YAML, properties files, command lines, logs, or this bundle. Restrict the control ports to the private deployment network using host/network firewalls; HMAC authenticates but does not encrypt traffic. The listeners reject wildcard/public binds.

Configure Velocity `control-peers` to include the frontend identities and backend identity that are authorized to request returns. Configure backend `network.backend.peers` to include only the Velocity identity. The configured Velocity server key must exactly match the backend key in `velocity.toml`; the Hub/Minigames names must match the proxy's registered server keys.

## Startup and recovery behavior

The Paper backend starts admission only after validating role/configuration, loading the durable numeric ID store, and checking for unresolved managed-world markers or player snapshots. It intentionally refuses startup when such evidence exists. This build has no automated operator recovery UI for those ambiguous records: preserve world folders, markers, journals, and snapshots; do not delete them to force startup. Inspect and restore them with a verified manual recovery procedure before restarting.

## Local install, upgrade, and rollback tool

The bundle includes `tools/install_network_bundle.py`. It modifies only explicitly supplied local server directories and never contacts a panel or remote host. Stop the Hub, backend, and proxy first. Obtain the expected bundle SHA-256 from trusted CI output (`MaceRoulette-Network-1.3.1.zip` line in `SHA256SUMS` or the successful workflow annotation), then run:

```sh
python3 tools/install_network_bundle.py install \\
  --bundle MaceRoulette-Network-1.3.1.zip \\
  --bundle-sha256 <trusted-64-hex-digest> \\
  --hub-dir /absolute/path/to/hub \\
  --backend-dir /absolute/path/to/backend \\
  --velocity-dir /absolute/path/to/velocity \\
  --backup-dir /absolute/path/outside/all-three-servers \\
  --java21 /absolute/path/to/java21 \\
  --java25 /absolute/path/to/java25 \\
  --servers-stopped
```

All three server directories must already exist and contain their role marker (`server.properties` for Paper; `velocity.toml` for Velocity). Hub must already contain `plugins/Citizens*.jar`. The tool validates the supplied Java executables, bundle digest and every bundled member checksum, existing role configs, and path/permission constraints. `--dry-run` performs preflight without creating backups or changing targets. Secrets are not accepted as arguments, generated, logged, or placed in the bundle; provide them through each server process environment as described above.

The installer stores a permission-restricted, checksummed backup of prior Mace Roulette JARs and current role configs under the explicit backup directory. It atomically installs the correct role JARs and copies a role config template only when that config does not exist; existing config files and secrets are left untouched. The installed JARs are named `MaceRoulette-Frontend-1.2.5.jar`, `MaceRoulette-Backend-1.2.5.jar`, and `MaceRoulette-Velocity-1.3.1.jar`. Keep the backup directory until startup has been verified. To roll back a transaction, use the printed backup ID with the same roots:

```sh
python3 tools/install_network_bundle.py rollback \\
  --backup-id <printed-backup-id> \\
  --hub-dir /absolute/path/to/hub \\
  --backend-dir /absolute/path/to/backend \\
  --velocity-dir /absolute/path/to/velocity \\
  --backup-dir /absolute/path/outside-all-three-servers \\
  --servers-stopped
```

Rollback restores only JARs from the selected verified backup. Configs were not overwritten by install; newly copied defaults are removed on rollback only if their bytes are unchanged. Always review the startup logs and `/mrnetwork status` on both Paper roles and Velocity before reopening the servers.

## Current implementation limits (not a production acceptance claim)

This package is a build output, not evidence of an end-to-end production deployment. The backend runtime registry creates separate managed worlds and runtimes in one JVM; the control path provisions/reserves before Velocity transfer, then confirms membership only after a real Paper `PlayerJoinEvent` and reservation-ticket validation. The pinned disposable acceptance harness uses Paper 1.21.4 build 232, Velocity 4.3.1 build 45, and Citizens 2.0.37 build 3714; CI preserves the runtime lock, complete disposable logs, and machine-readable assertion evidence and verifies artifact download round-trip. Citizens is acquired from its pinned upstream build, but that build does not publish a SHA-256 that this workflow independently verifies. Replay/request state and reservations remain process-local; a proxy/backend restart reconciliation ledger is not implemented. A local backend `/mrnetwork playagain` command performs a durable player-snapshot handoff to another logical match, but it is not live-validated. Automatic/offline return retry, restart reconciliation, and complete spectator/quit recovery remain unverified. Citizens runtime API compatibility is not pinned. Treat this as an engineering package, not a production-ready release.
