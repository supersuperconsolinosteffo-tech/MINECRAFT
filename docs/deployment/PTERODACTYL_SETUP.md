# Pterodactyl setup — server by server

This guide uses only keys and commands found in the checked-in source/configuration. Replace every `REPLACE_WITH_...` token with a real owner-supplied value before saving. Do not paste a placeholder verbatim. This guide does not access or configure a panel for you.

## Version and role matrix

| Pterodactyl server | Product/runtime required by the validated staging run | Mace Roulette component | Java process |
|---|---|---|---|
| Proxy | Velocity 4.3.1 build 45 | `MaceRoulette-Velocity-1.3.0.jar` | Java 25 |
| Existing Hub **or** Minigames | Paper 1.21.4 build 232 | `MaceRoulette-Frontend-1.2.5.jar` | Java 21 |
| Dedicated match backend | Paper 1.21.4 build 232 | `MaceRoulette-Backend-1.2.5.jar` | Java 21 |
| Frontend dependency | Citizens 2.0.37 build 3714 was used in staging | Install Citizens separately on the frontend only | Compatible Paper/Java 21 deployment required; broader compatibility is not certified |

The plugin package is not a Minecraft server distribution. The owner must provide the Paper/Velocity server runtimes and Citizens separately. The version matrix is what the exact-commit CI acceptance used; it is not a claim that production installation has been tested.

## Before using the panel

1. Download the successful CI artifact linked from [the release contents page](RELEASE_CONTENTS.md); extract the artifact archive, then locate its nested `dist/MaceRoulette-Network-1.3.0.zip`.
2. Verify the outer network ZIP against the trusted SHA-256 in [RELEASE_CONTENTS.md](RELEASE_CONTENTS.md). Run `unzip -t` and inspect its file list. The contents of the archive could not be downloaded into this handoff workspace; CI reports its own package and artifact round-trip verification. The owner should still perform the local check before uploading.
3. Use the Pterodactyl panel's own server backups before changing any server. Stop all three services before replacing plugin JARs.
4. Confirm the panel can launch Java 21 for Paper and Java 25 for Velocity. The Velocity bridge JAR is compiled for Java 21 bytecode, but the Velocity 4.3.1 proxy runtime/build requires Java 25 in the validated toolchain.
5. Ask the hosting administrator to allocate private-reachable ports for the two control listeners in addition to game ports, if the containers cannot communicate through an existing private address. These are plugin TCP listeners, not the Minecraft game ports.

## A. Velocity proxy

### Install

1. Upload `Velocity/MaceRoulette-Velocity-1.3.0.jar` to the Velocity server's `plugins/` directory.
2. Keep the existing Velocity server distribution and its `velocity.toml`; the network plugin does not replace them.
3. Start Velocity once with the required secret environment variable present. The plugin creates `plugins/maceroulette-velocity/config.properties` if absent. Stop Velocity before editing that file.
4. Keep the Velocity plugin `bind` address and control `port` private. The validator accepts loopback or site-local/private addresses and rejects wildcard/public endpoints.

### `config.properties` keys

These are the actual keys and defaults in `VelocitySettings` and `velocity-plugin/src/main/resources/config.properties`:

| Key | Shipped default | Meaning / owner action |
|---|---|---|
| `identity` | `velocity-main` | This proxy's authenticated control identity; must match both Paper roles' `velocity-identity` and peer lists. |
| `bind` | `127.0.0.1` | Private address for the Velocity plugin's control listener. Use loopback only when peers share the same network namespace; otherwise use a private address reachable from the Paper containers. |
| `port` | `25589` | Velocity plugin control-listener port; allocate/allow it only on the private network. |
| `control-peers` | `hub-paper,mace-backend` | Authenticated identities permitted to call the Velocity listener. Include the actual frontend identity or identities and backend identity. |
| `backend-host` | `127.0.0.1` | Private address of the backend's control listener. |
| `backend-port` | `25588` | Backend control-listener port (not its Minecraft game port). |
| `backend-identity` | `mace-backend` | Must equal `network.backend.identity`. |
| `backend-server` | `mace-backend` | Must equal the backend's registered server **key** in Velocity's existing `velocity.toml`; this is a route key, not an IP address. |
| `frontend-servers` | `hub,minigames` | Comma-separated registered Velocity server keys allowed to initiate network admission. Keep only keys that host a configured frontend plugin. |
| `lobby-server` | `hub` | Registered Velocity server key used as the lobby return target; coordinate with the backend's `network.backend.lobby-server`. |
| `secret-env` | `MACE_NETWORK_SECRET` | Name of the OS process environment variable holding the shared key. Never put the key value here. |
| `timeout-ms` | `28000` | Control timeout; accepted range is 100–28,000 ms. |

The `backend-server` game route is configured separately in `velocity.toml` and must point to the dedicated backend's game address/port. The frontend game route must likewise point to the existing Hub or Minigames Paper server. Preserve the proxy's existing server map and forwarding/authentication configuration; do not copy the integration harness's offline-mode/`forwarding-mode=none` settings into production. Production player-forwarding compatibility was not established by that staging setup.

### Network and startup checks

- Make sure Velocity can reach both Paper game listeners and the backend control listener; make sure every frontend Paper server can reach the Velocity control listener.
- Expose neither control listener to the public internet. Firewall/ACL only the necessary private peer addresses and ports. The protocol authenticates with HMAC but does **not** encrypt traffic.
- Start Velocity after the backend is ready, then verify a startup line resembling `Mace Roulette Velocity bridge ready as <identity>; authenticated control endpoint on <private-address>:<port>`.
- As an operator with `maceroulette.network.admin`, run `/mrnetwork`. Expected response reports `Mace Roulette Velocity: ADMITTING`, pending transfers, and backend route key.
- The proxy command is diagnostics only; it is not the player's `/mr join` fallback.

## B. Existing Hub or Minigames frontend

### Install

1. Choose one existing Paper server to host the frontend role. Do not install the frontend and backend JARs on the same Paper instance.
2. Ensure that server runs the validated Paper line/build and Java version. Install a Citizens build separately and verify it actually enables on this Paper release. Citizens is a soft dependency in plugin metadata, but `network.role: frontend` explicitly fails closed if Citizens is absent or disabled.
3. Upload `Paper/Hub-MaceRoulette-Frontend-1.2.5.jar` to that server's `plugins/` directory.
4. Set `network.role: frontend` under `plugins/MaceRoulette/config.yml`. Adjust the frontend identity and Velocity endpoint for the chosen server. Keep all the other generated gameplay/default keys unless intentionally configured by an operator.
5. Supply the shared secret as the environment variable named by `network.frontend.secret-env`.

### Actual frontend role keys

| YAML key | Default from source | What must agree |
|---|---|---|
| `network.role` | role template sets `frontend` | Must be exactly `frontend`. |
| `network.frontend.identity` | `hub-paper` | Unique control identity. Add it to Velocity `control-peers`. For Minigames, use a different identity and add it there too. |
| `network.frontend.velocity-host` | `127.0.0.1` | Private address of Velocity's plugin control listener. |
| `network.frontend.velocity-port` | `25589` | Same as Velocity plugin `port`. |
| `network.frontend.velocity-identity` | `velocity-main` | Must match Velocity plugin `identity`. |
| `network.frontend.destination` | `mace-backend` | Must match the backend's registered Velocity game-server key and `backend-server`. |
| `network.frontend.secret-env` | `MACE_NETWORK_SECRET` | Environment-variable **name** only; secret value is supplied by Pterodactyl at process launch. |
| `network.frontend.timeout-ms` | `28000` | Accepted range is 100–28,000 ms. |

### NPC binding and verification

1. Create a Citizens NPC using the administrative method supported by the installed Citizens release. Citizens' own creation command is not implemented by Mace Roulette; use the Citizens documentation for that exact build.
2. Record the Citizens NPC's numeric ID. With `maceroulette.network.admin`, run `/mrnetwork npc bind <numeric-id>` on the frontend Paper server.
3. The plugin looks up the numeric ID, reads the current Citizens UUID, and atomically stores both in `plugins/MaceRoulette/network-npc-binding.properties`. Binding does not use only a display name.
4. Run `/mrnetwork npc status`. Expected status is `VALID Citizens NPC id=<id> uuid=<uuid>`. Save the returned UUID in the worksheet. If the NPC is deleted/recreated, the UUID changes; status becomes invalid and an administrator must bind the new ID again.
5. `/mrnetwork npc unbind` removes the persisted binding. Do not delete the binding file manually as a normal configuration step.
6. Expected startup line: `Citizens frontend ready as <identity>; binding VALID` (or `UNBOUND` before initial binding). The role should not start if Citizens is unavailable.

`maceroulette.network.admin` defaults to operator-only in the Paper `plugin.yml`. Frontend implements `/mrnetwork status`, `/mrnetwork npc status`, `/mrnetwork npc bind <id>`, and `/mrnetwork npc unbind`. On frontend, `/mrnetwork status` reports binding state; it is not a backend connectivity probe. Verify the end-to-end control path with service logs and the approved NPC admission test.

**Validated 1.3.0 limitation:** the Paper descriptor declares `maceroulette`/`mr`, but baseline `9ef636266a96348fc7fc6b7051fb6dbee2df5bec` does not attach a network frontend gameplay executor. `/mr join` is unavailable in that released build. The current worktree contains a candidate handler, but it has not been compiled or accepted and is not in the 1.3.0 package; do not advertise it as available until a newly validated artifact is produced.

### Candidate `/mr join` behavior (source change; not release-verified)

The candidate syntax is `/mr join`, also available as `/maceroulette join`, only on the Paper `frontend` role. It requires `maceroulette.play` (declared default: true). The command delegates to the same frontend admission method as the Citizens click path; it does not allocate matches itself and still requires Velocity and the backend reservation/arrival checks. A per-player in-flight guard and 1.5-second rate limit are shared with NPC requests. The candidate sends pending/connection feedback, maps unavailable/full/already-admitted/backend-rejection statuses to player messages, and reports proxy timeout/unreachability without claiming admission. Velocity only confirms membership after backend verifies the actual arrival. These behaviors are implementation intent until compilation and live acceptance pass; see [known release issues](KNOWN_RELEASE_ISSUES.md).

## C. Dedicated Mace Roulette backend

### Install

1. Create one dedicated Paper server in Pterodactyl for all network matches. Do **not** create one Pterodactyl server/container/allocation per match.
2. Use Paper 1.21.4 build 232 and Java 21 as used in staging.
3. Upload `Paper/Dedicated-MaceRoulette-Backend-1.2.5.jar` to `plugins/`.
4. Set `network.role: backend` in `plugins/MaceRoulette/config.yml`.
5. Configure a private control listener and the Velocity control destination, peer identity, backend identity, lobby route key, secret-variable name, and resource limits. The exact config keys are below.
6. Make the server's persistent data folder, world container, and Pterodactyl backup volume writable and persistent. Keep the plugin data directory and generated match-world directories across ordinary restarts/backups. Do not point Pterodactyl ephemeral storage at the only copy of match state.

### Backend keys

| YAML key | Shipped default | Required alignment / validation |
|---|---|---|
| `network.role` | role template sets `backend` | Must be exactly `backend`. |
| `network.backend.identity` | `mace-backend` | Must equal Velocity `backend-identity`; unique identity. |
| `network.backend.bind` | `127.0.0.1` | Explicit loopback/private address only; do not use wildcard/public bind. |
| `network.backend.port` | `25588` | Backend control listener; allocate and allow only from Velocity. Range 1–65535. |
| `network.backend.peers` | `[]` in shared config | Required nonempty list of allowed authenticated peers. For this network set the actual Velocity identity, normally `velocity-main`. |
| `network.backend.velocity-host` | `127.0.0.1` | Private address of the Velocity plugin control listener. |
| `network.backend.velocity-port` | `25589` | Same as Velocity plugin `port`. |
| `network.backend.velocity-identity` | `velocity-main` | Must equal Velocity plugin `identity`. |
| `network.backend.lobby-server` | `hub` | Registered Velocity server key used for return. Must align with Velocity `lobby-server`. |
| `network.backend.secret-env` | `MACE_NETWORK_SECRET` | Environment-variable name only; same decoded secret bytes on frontend, Velocity, and backend. |
| `network.backend.max-matches` | `32` | Backend registry limit, source accepts 1–256. This is not a performance guarantee. |
| `network.backend.workers` | `4` | Control worker count, source accepts 1–64. |
| `network.backend.queue-capacity` | `64` | Control queue capacity, source accepts 1–4096. |

These controls are independent from Paper's game `server-port`. Keep them distinct and document the owner-selected allocation values.

### Backend data and startup

The backend role stores its plugin data below `<backend>/plugins/MaceRoulette/`, including `network-backend/match-ids.bin`, `network-backend/world-owners/`, `network-pending-player-snapshots/`, and `matches/`. Managed match world folders are created under the Paper world container with names `mr_match_<id>_<generation>`. Keep backups of both the plugin data and world container. No owner-configurable world-root key is present in the role settings examined.

On startup, expected log includes `Network backend ready as <identity>; control listener on <private-address>:<port>`. Then run `/mrnetwork status` and `/mrnetwork matches` with `maceroulette.network.admin`; expected initial state is `ADMITTING` with `none` active matches. If unresolved world markers or snapshots cause a fail-closed startup, stop; preserve the folders and see [rollback/troubleshooting](ROLLBACK_AND_TROUBLESHOOTING.md). Do not delete state to force a startup.

Players on the backend can invoke `/mrnetwork playagain` or `/mrnetwork lobby`; these are backend-player commands in the current implementation. CI validated NPC entry, match completion, and survivor return, but did not validate the Play Again control path as a production workflow.

## Pterodactyl-specific networking cautions

- Game ports and Mace Roulette control ports are different listeners. Obtain allocations for the control ports if required by the host and fill the same values on the peer configurations.
- A container's `127.0.0.1` is that container, not another Pterodactyl server. The shipped loopback defaults only work if the relevant processes share a network namespace. For separate containers, use explicit private/site-local addresses and host-approved private routing.
- The plugin rejects wildcard/public control addresses. If the host cannot supply private peer reachability, stop and ask the provider; do not bind a control listener publicly.
- Control traffic is authenticated but unencrypted. Keep it on trusted private networking and restrict it with ACLs. Do not expose it through a public allocation unless the owner has separately reviewed and approved a secure tunnel/network design.
- The staging harness used offline clients and Velocity forwarding mode `none`; it does not certify production authentication/forwarding settings. Ask the Pterodactyl/provider operator to verify secure Velocity-to-Paper forwarding for the exact deployed server versions. Do not copy the test forwarding mode into production.
