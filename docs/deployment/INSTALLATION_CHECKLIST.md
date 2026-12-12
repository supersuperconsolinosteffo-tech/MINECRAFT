# Ordered installation and verification checklist

Use the phases in order. Do not start with live players. Stop immediately on a failed check; preserve logs and state rather than deleting files or changing runtime behavior. This is an owner-operated procedure, not an assertion that a production deployment has been performed.

## Gate 0 — authorize and prepare

- [ ] Owner has approved a change window, rollback window, server owner, and provider/network contact.
- [ ] Completed the private [configuration worksheet](OWNER_CONFIGURATION_WORKSHEET.md); no credentials were added to the worksheet or Git.
- [ ] Read [release contents and evidence limits](RELEASE_CONTENTS.md), [known release issue](KNOWN_RELEASE_ISSUES.md), and [production-readiness limits](PRODUCTION_READINESS.md).
- [ ] Review the exact-source release manifest and successful workflow run. `/mr join` is supported only by the 1.3.1 package whose embedded manifest is `PASS` for that exact commit.
- [ ] Pterodactyl backups cover Velocity files/config, frontend Paper files/config/plugin data, backend Paper files/config/plugin data, Paper world-container data, and provider-managed allocations/network rules. Confirm restore procedure and owner access before proceeding.
- [ ] Provider confirms private reachability and ACL for control ports. Control channel is not encrypted; never expose it publicly.
- [ ] Verify staging-tested versions and runtimes: Paper 1.21.4 build 232 + Java 21, Velocity 4.3.1 build 45 + Java 25, Citizens 2.0.37 build 3714 on frontend.

## Gate 1 — download and independently check package

- [ ] Download the Actions artifact for the exact source SHA in the included `RELEASE-MANIFEST.json`; confirm the workflow run is successful and the manifest verdict is `PASS`.
- [ ] Inspect the outer artifact ZIP and extract its nested network ZIP into a clean local staging directory.
- [ ] Verify the nested ZIP SHA-256 against the CI-reported digest; use `sha256sum MaceRoulette-Network-1.3.1.zip` on Linux or `Get-FileHash -Algorithm SHA256` on Windows PowerShell.
- [ ] Run `unzip -t MaceRoulette-Network-1.3.1.zip` and list/extract to a clean directory. Compare files/role-JAR checksums against [release contents](RELEASE_CONTENTS.md). Do not proceed if archive verification disagrees.
- [ ] CI inspects the actual ZIP bytes and performs an uploaded-artifact byte-for-byte round-trip before publishing. If the owner independently downloads the artifact, compare it with the exact-run manifest/checksums and keep the outer Actions archive digest distinct from the nested ZIP digest.

## Gate 2 — capture current state and stop services

- [ ] Export/copy existing Velocity `velocity.toml`, forwarding configuration, and proxy plugin data.
- [ ] Back up the selected frontend's Paper `config.yml`, `plugin.yml` if customized, `plugins/` contents, and world/data folders.
- [ ] Back up backend config, plugin data, all worlds, Pterodactyl server files/settings, allocations, and host firewall rules.
- [ ] Stop Velocity, the frontend Paper service, and backend Paper service using Pterodactyl. Confirm each process is stopped before replacing JARs.
- [ ] Record current JAR filenames, service status, player count, panel allocations, and backup identifiers in the owner's private change log.

## Gate 3 — deploy backend first

- [ ] Install the verified `Paper/Dedicated-MaceRoulette-Backend-1.2.5.jar` into the single dedicated backend `plugins/` directory.
- [ ] Start once to generate/upgrade plugin configuration, then stop cleanly before editing.
- [ ] Set `network.role: backend` and owner values in `plugins/MaceRoulette/config.yml`; set a nonempty backend `peers` list containing the Velocity identity.
- [ ] Set backend bind/port to the provider-approved private endpoint; enter the Velocity private control endpoint and matching identity, lobby key, env-var name, and planned resource limits.
- [ ] Set the Pterodactyl environment variable with the owner-generated shared secret; do not write its value into any file or command line.
- [ ] Confirm persistent storage and backups cover the Paper world container and `plugins/MaceRoulette/network-backend/`, `network-pending-player-snapshots/`, and `matches/`.
- [ ] Start backend. Check log reports the configured identity and private control endpoint. Do not accept wildcard/public bind or unresolved startup marker/snapshot warnings.
- [ ] As authorized operator, run `/mrnetwork status` and `/mrnetwork matches`; expected clean initial state: `ADMITTING`, no active matches. Preserve output privately.

## Gate 4 — deploy Velocity

- [ ] Install verified `Velocity/MaceRoulette-Velocity-1.3.1.jar` under Velocity `plugins/`.
- [ ] Start once to create `plugins/maceroulette-velocity/config.properties`; stop before editing.
- [ ] Preserve the existing `velocity.toml` authentication/forwarding/server setup. Configure the frontend, backend, and lobby **server keys** with the owner's existing route names.
- [ ] Set Velocity plugin `identity`, private `bind`/`port`, `control-peers`, backend host/port/identity/server key, frontend server keys, lobby key, `secret-env`, and timeout.
- [ ] Add same secret value via Pterodactyl environment variable, using the configured environment-variable name.
- [ ] Start Velocity. Verify the ready line, private endpoint, and no configuration/secret/peer errors.
- [ ] As authorized operator, run `/mrnetwork`; confirm proxy reports `ADMITTING` and expected backend route key.
- [ ] Verify private reachability between Velocity and backend control endpoint without creating a public route.

## Gate 5 — deploy the chosen frontend and bind Citizens NPC

- [ ] Install the verified `Paper/Hub-MaceRoulette-Frontend-1.2.5.jar` on exactly the chosen existing Hub **or** Minigames Paper server. Do not install it on the backend JVM.
- [ ] Install the owner-approved Citizens build on frontend only; start once and verify Citizens enables. Stop before changing role config.
- [ ] Set `network.role: frontend`, unique frontend identity, private Velocity control endpoint, matching Velocity identity, backend route key, secret-env name, and timeout.
- [ ] Ensure Velocity `control-peers` contains this exact identity and `frontend-servers` contains the chosen frontend's exact registered game-server key.
- [ ] Add the same secret through the Pterodactyl environment variable. Start frontend and confirm the Citizens-ready line.
- [ ] As authorized operator, run `/mrnetwork status`; confirm the frontend's current Citizens binding status. This command does not prove backend control reachability by itself; verify the backend and Velocity startup logs plus the controlled admission check below.
- [ ] Create or select the Citizens NPC via Citizens' own supported administration method. Record numeric ID; run `/mrnetwork npc bind <id>`; then `/mrnetwork npc status`.
- [ ] Confirm status is `VALID` and the numeric ID + UUID correspond to the intended NPC. Restart frontend once and verify binding persists. Do not manually alter its properties file.

## Gate 6 — controlled functional check

- [ ] Use only authorized test accounts on a private/staging test window; do not admit public players until provider/authentication/forwarding and all readiness limits are addressed.
- [ ] Verify a test player connects through the existing Velocity configuration and reaches the chosen frontend without authentication/identity issues.
- [ ] Use the Citizens NPC interaction to request admission. The backend and frontend roles must be live and agree on shared secret, control identities, route keys, and private endpoints.
- [ ] Verify the player reaches the backend and a match allocates. Confirm backend `/mrnetwork status` and `/mrnetwork matches` reflect the expected state. Do not infer that each match is a separate process/server.
- [ ] Let the staging-supported match finish; confirm return to configured lobby and that the temporary managed world is unloaded/removed.
- [ ] From a test account with `maceroulette.play`, run `/mr join` on the frontend and verify admission through the backend. Repeat the command immediately and confirm no duplicate admission. Verify the Citizens NPC still uses the same admission flow and remains usable.
- [ ] Treat `/mrnetwork playagain` as not production-qualified; verify its current behavior only if separately approved and do not make it an acceptance gate.
- [ ] Check server health, logs, player state, backend match registry, world cleanup, and backups. Document evidence without copying secret values.

## Gate 7 — owner acceptance or rollback

- [ ] Owner/security/provider reviewed all [production-readiness](PRODUCTION_READINESS.md) limitations, especially unencrypted control traffic and the unvalidated production forwarding/authentication path.
- [ ] Owner recorded exact service versions, package/JAR checksums, private routes, NPC ID/UUID, test outcome, and rollback decision in private records.
- [ ] If any critical check fails, stop/close admission, follow [rollback](ROLLBACK_AND_TROUBLESHOOTING.md), preserve ambiguous backend state, and do not delete world/snapshot/ownership markers to force a restart.
- [ ] Only the owner can declare production acceptance after their own approval. This document and CI evidence do not make that declaration.
