# Mace Roulette Network installation bundle

This bundle contains three plugin files: the Paper frontend JAR for Hub/Minigames, the Velocity proxy bridge, and the Paper backend JAR for one dedicated multi-match JVM. Do not install both Paper role JARs on the same server. The frontend is a Citizens soft-dependency role; the backend does not load Citizens classes.

## Pinned build targets

- Java 21 for the two Paper servers and Paper plugin build.
- Java 25 for the Velocity 4.3.1 proxy process and Velocity bridge build; Velocity 4.3.1's annotation processor/API is class-file version 69 and cannot run on Java 21. The bridge is compiled with Java 21 bytecode (`--release 21`), but the proxy itself needs Java 25.
- Paper API 1.21.4 for the two Paper role artifacts.
- Velocity API 4.3.1 for the proxy artifact.
- Citizens is accessed through its public runtime API using a soft dependency; this build does not pin or certify a Citizens server release. Verify the Citizens release against the exact Paper deployment before installing.

## Install locations

1. **Dedicated backend Paper server (one JVM for all matches):** install `Paper/Dedicated-MaceRoulette-Backend-1.2.5.jar` in `<backend>/plugins/`. Set `network.role: backend` in `plugins/MaceRoulette/config.yml`. Set a unique backend identity, one Velocity peer identity, a private control bind address, the Velocity control endpoint, the Hub server key, and match/resource limits. Make sure the environment variable named by `network.backend.secret-env` is available to the Paper process.
2. **Velocity:** install `Velocity/MaceRoulette-Velocity-1.3.0.jar` in `<proxy>/plugins/`. On first boot it writes `plugins/maceroulette-velocity/config.properties`; edit server keys, private endpoints, identities, allowed frontend Paper server names, and peer identities. The key itself comes from the configured process environment variable, not this file.
3. **Hub or Minigames Paper server:** install `Paper/Hub-MaceRoulette-Frontend-1.2.5.jar` in `<frontend>/plugins/`, install Citizens separately, set `network.role: frontend`, and configure the Velocity endpoint, frontend identity, backend destination server key, and the same process-environment secret. Create the NPC normally with Citizens, then run `/mrnetwork npc bind <citizens-id>` with `maceroulette.network.admin`. Verify with `/mrnetwork npc status`.
4. **Standalone legacy server:** use `Paper/MaceRoulette-1.2.5.jar` with `network.role: standalone` (the backward-compatible default).

## Secret handling and network ACLs

Generate at least 32 random bytes out of band (for example, use an OS cryptographic random generator) and provide the same key through the process environment variable on the frontend Paper process, Velocity, and backend Paper process. Hex or Base64 are accepted. Never put the value in YAML, properties files, command lines, logs, or this bundle. Restrict the control ports to the private deployment network using host/network firewalls; HMAC authenticates but does not encrypt traffic. The listeners reject wildcard/public binds.

Configure Velocity `control-peers` to include the frontend identities and backend identity that are authorized to request returns. Configure backend `network.backend.peers` to include only the Velocity identity. The configured Velocity server key must exactly match the backend key in `velocity.toml`; the Hub/Minigames names must match the proxy's registered server keys.

## Startup and recovery behavior

The Paper backend starts admission only after validating role/configuration, loading the durable numeric ID store, and checking for unresolved managed-world markers or player snapshots. It intentionally refuses startup when such evidence exists. This build has no automated operator recovery UI for those ambiguous records: preserve world folders, markers, journals, and snapshots; do not delete them to force startup. Inspect and restore them with a verified manual recovery procedure before restarting.

## Current implementation limits (not a production acceptance claim)

This package is a build output, not evidence of an end-to-end live deployment. The backend runtime registry creates separate managed worlds and runtimes in one JVM and the generic control path provisions/reserves before Velocity transfer, then only confirms membership after observing a real Paper `PlayerJoinEvent` and validating the ticket. However, replay/request state and reservations are still process-local; a proxy/backend restart reconciliation ledger is not implemented. No pinned Paper/Velocity/Citizens multi-server integration harness has been run. Back-to-Lobby exists for the backend `/mrnetwork lobby` command and post-match return hook, but Play Again, automatic/offline return retry, and complete spectator/quit recovery are not acceptance-verified. Citizens runtime API compatibility is not pinned. Treat this as an engineering build, not a production-ready release.
