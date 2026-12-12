# Rollback and troubleshooting

Use the panel to stop services and restore owner-verified backups. This page intentionally does not prescribe destructive repair commands for match state, generated worlds, snapshots, or ownership markers. Do not attempt ad hoc SQL/file edits, manual compilation, or a patched JAR.

## Safe rollback order

1. **Stop admission:** use the owner-approved maintenance procedure to prevent new player connections/admissions. The Mace Roulette frontend has no documented deployment toggle beyond stopping/removing its role plugin; do not invent a config key. Keep Velocity route control with the owner.
2. **Stop services:** stop frontend Paper, Velocity, and backend Paper through Pterodactyl; confirm all JVMs are stopped.
3. **Preserve state before restore:** copy the current backend plugin data, `plugins/MaceRoulette/network-backend/`, `network-pending-player-snapshots/`, `matches/`, Paper world folders including `mr_match_*`, logs, and configs to a private incident/backup location. Preserve ambiguous or unresolved markers; do not delete or rename them.
4. **Restore release files:** use the provider's tested Pterodactyl backup restore to restore the prior plugin JARs and corresponding configs on each service. Restore the matching prior Velocity/Paper configuration and route map as a set. Do not mix new plugin JARs with old role config unless the owner has verified compatibility.
5. **Restore routing and network policy:** restore prior allocations, firewall rules, and Velocity game route configuration from the owner backup. Do not leave newly exposed control ports open; remove only rules introduced for this release after the affected processes are stopped.
6. **Start prior services in their known order** according to the owner's previous operations procedure. Verify normal proxy/frontend/backend service health and routing using the owner's established checks.
7. **Record outcome:** document versions, backup IDs, affected player sessions, and remaining state. Keep the copied release-era state private until reviewed. The owner decides when normal service can resume.

If the backend has active players or unresolved snapshots/markers, do not discard its data or force it to start. Escalate to the plugin maintainer/operator with logs and a copy of state, excluding secrets.

## Troubleshooting decision table

| Symptom | Evidence to inspect | Safe response |
|---|---|---|
| Plugin JAR missing, wrong name, invalid checksum | `plugins/` listing and local checksum against `RELEASE_CONTENTS.md` | Stop the service. Re-verify the archive; restore backup or re-upload the exact verified role JAR. Do not rename an arbitrary JAR to make it appear correct. |
| Paper or Velocity runtime fails to load plugin | Startup logs, Java runtime/version, server version/build, role JAR | Stop and capture logs. Confirm staging-tested version matrix and correct Java image. Do not modify or replace the validated JAR. |
| Frontend says Citizens unavailable/disabled | Citizens JAR/version, Citizens startup log, Paper compatibility | Stop frontend; use an owner-approved compatible Citizens version validated for the selected Paper build. Do not bypass the frontend's fail-closed requirement. |
| Frontend starts but binding is `UNBOUND` | `/mrnetwork npc status`, Citizens loaded state | As operator, obtain numeric Citizens ID and run `/mrnetwork npc bind <id>`. Do not edit binding properties by hand. |
| Binding reports invalid/stale ID or UUID | NPC was removed/recreated, current Citizens registry, reported UUID | Confirm intended NPC. Bind its current numeric ID again and re-check `VALID`; UUID binding prevents accidental replacement by same name. |
| No control connection / timeout | Private endpoint, allocation, ACL, listener bind, identity and peer lists, service startup logs | Keep endpoints private. Compare each identity/port across worksheet; ask provider about private routing. Do not open the port publicly. |
| Peer/identity authentication failure | Velocity `control-peers`; backend `peers`; Paper/Velocity identities | Correct owner configuration to exact identities and restart affected services in an approved window. Do not log or disclose secret values. |
| Invalid/missing shared secret | Environment-variable **name** in config and presence of same owner secret in all three Pterodactyl process environments | Correct the secure environment entry and `secret-env` name; restart. Do not put the value into configuration or diagnostic commands. Secret must decode to at least 32 bytes. |
| Endpoint rejected | Configured bind/host is wildcard/public or invalid; port is out of range | Select provider-approved loopback/private address and allowed port. Do not bypass validation or use a public listener. |
| Velocity reports wrong backend/lobby/front route | Existing `velocity.toml` server keys and plugin `backend-server`, `frontend-servers`, `lobby-server`; Paper destination/lobby values | Align exact registered route keys. A key is not an address. Preserve existing secure forwarding settings. |
| `/mr join` does not work in the installed frontend | Confirm the installed JAR is the 1.2.5 Paper frontend from the exact 1.3.1 bundle and that `network.role: frontend` is active; 1.3.0 had no frontend handler | Verify `maceroulette.play`, the embedded PASS manifest, and frontend startup. Preserve logs and use the Citizens NPC only if approved; do not patch the installed JAR. |
| Backend will not start because an ownership marker is unresolved | `plugins/MaceRoulette/network-backend/world-owners/`, matching world path and logs | Preserve marker and world folder. Do not delete marker/world or restart repeatedly. Capture state and escalate for explicit reconciliation. Existing markers are never treated as a warm pool. |
| Match cleanup reports uncertain/failed | Backend log, active players, Paper loaded worlds, matching ownership marker and directory | Do not delete folder or marker manually; prevent new testing and escalate. Cleanup failure is not success. |
| Player snapshot/restore is unresolved | `network-pending-player-snapshots/`, logs, affected player and backend state | Preserve all state. Do not reset/delete snapshots or claim player restoration. Escalate with private logs/state. |
| Proxy forwarding/authentication behaves differently from staging | Existing Velocity forwarding mode/secrets, Paper online/proxy settings, provider documentation | Stop public testing. The offline harness used forwarding mode `none`; obtain and test provider-approved secure forwarding for production. Never copy test mode into production. |
| Artifact digest or archive inventory differs | Download provenance, CI run/baseline, computed digest, ZIP member listing | Do not install. Obtain the exact successful-run artifact and verify provenance; report discrepancy without rewriting package contents. |

## Diagnostics and permissions

The Paper `plugin.yml` defines `maceroulette.network.admin` with default `op`. The Velocity diagnostic command checks that permission string too; grant it through the proxy's configured permission system. Actual commands include:

- Backend Paper: `/mrnetwork status`, `/mrnetwork matches`, `/mrnetwork lobby`, `/mrnetwork playagain`.
- Frontend Paper: `/mrnetwork status`, `/mrnetwork npc status`, `/mrnetwork npc bind <citizens-id>`, `/mrnetwork npc unbind`.
- Velocity: `/mrnetwork` diagnostic command.

Use only commands appropriate to the role. There is no documented `/mrnetwork recover`, force-cleanup, world-delete, queue-reset, or secret-print command. Do not invent one. The old 1.3.0 JAR declares `/mr` but has no network frontend join handler; `/mr join` is part of the 1.3.1 frontend only when installed from a successful exact-source PASS artifact.

## What to retain for escalation

Capture timestamps, exact server/JAR versions and checksums, relevant redacted startup and match logs, role config **with secret values removed**, endpoint/identity alignment (not credentials), NPC ID and UUID, backup identifiers, and whether services/processes were stopped. Never provide the shared secret, Pterodactyl token, private owner credentials, or full environment dump.
