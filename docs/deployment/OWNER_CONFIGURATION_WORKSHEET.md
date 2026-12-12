# Owner configuration worksheet

Fill this out privately before editing any Pterodactyl server. Do **not** commit completed values, upload them to an issue, or include secrets in screenshots. Use the panel/host's actual allocation and networking details; the guide cannot infer them.

## A. Server and runtime facts

| Owner-supplied field | What it means / where to obtain it | Where it is entered | Required? | Secret? | Owner value |
|---|---|---|---|---|---|
| Proxy server/panel identifier | Which Pterodactyl server runs Velocity; obtain from panel owner | Panel notes only | Yes | No | `REPLACE_WITH_PROXY_SERVER_NAME` |
| Hub or Minigames server | Choose exactly which existing Paper service hosts the frontend | Panel notes; also `frontend-servers` must list its Velocity key | Yes | No | `REPLACE_WITH_FRONTEND_SERVER_NAME` |
| Dedicated backend server | The one Paper JVM that will host all matches | Panel notes | Yes | No | `REPLACE_WITH_BACKEND_SERVER_NAME` |
| Paper version/build | Match staging: Paper 1.21.4 build 232 | Paper egg/server version | Yes for reproducing tested setup | No | `REPLACE_WITH_PAPER_VERSION_AND_BUILD` |
| Velocity version/build | Match staging: Velocity 4.3.1 build 45 | Proxy egg/server version | Yes for reproducing tested setup | No | `REPLACE_WITH_VELOCITY_VERSION_AND_BUILD` |
| Citizens version/build | Staging used Citizens 2.0.37 build 3714; publisher SHA was unavailable | Frontend `plugins/` | Yes on frontend | No | `REPLACE_WITH_CITIZENS_VERSION_AND_BUILD` |
| Paper Java runtime | Java 21 required by tested Paper processes | Paper server startup image/runtime | Yes | No | `REPLACE_WITH_PAPER_JAVA_21_STATUS` |
| Velocity Java runtime | Java 25 required by validated Velocity 4.3.1 build/run setup | Proxy server startup image/runtime | Yes | No | `REPLACE_WITH_VELOCITY_JAVA_25_STATUS` |
| Server data persistence | Confirm Pterodactyl volumes persist plugin data and Paper world directories across restart/reinstall | Panel/host storage settings | Yes | No | `REPLACE_WITH_BACKUP_AND_PERSISTENCE_PLAN` |

## B. Velocity game routes and allocations

A Velocity **server key** is the name in its existing `velocity.toml` server map; it is not the host or IP address. The network plugin's `backend-server`, `lobby-server`, and `frontend-servers` values must use those keys.

| Field | What it means / obtain it from | Where entered | Required? | Secret? | Owner value |
|---|---|---|---|---|---|
| Public Velocity game allocation | Player-facing proxy address/port from Pterodactyl allocations/provider | Proxy allocation and existing `velocity.toml` | Yes | No | `REPLACE_WITH_PUBLIC_PROXY_HOST_AND_PORT` |
| Hub/Minigames Velocity key | Existing key used to route to the selected frontend | Existing `velocity.toml`; plugin `frontend-servers` | Yes | No | `REPLACE_WITH_FRONTEND_VELOCITY_KEY` |
| Backend Velocity key | Existing key used to route game connections to the dedicated backend | Existing `velocity.toml`; Velocity `backend-server`; frontend `destination` | Yes | No | `REPLACE_WITH_BACKEND_VELOCITY_KEY` |
| Lobby Velocity key | Existing key where returning players should land | Velocity `lobby-server` and backend `network.backend.lobby-server` | Yes | No | `REPLACE_WITH_LOBBY_VELOCITY_KEY` |
| Frontend game host:port | The frontend Paper game listener, reachable by Velocity | Existing `velocity.toml` route | Yes | No | `REPLACE_WITH_FRONTEND_GAME_HOST_AND_PORT` |
| Backend game host:port | The backend Paper game listener, reachable by Velocity | Existing `velocity.toml` route | Yes | No | `REPLACE_WITH_BACKEND_GAME_HOST_AND_PORT` |
| Frontend registered keys list | Comma-separated Velocity keys where frontend-role plugins run | `plugins/maceroulette-velocity/config.properties` → `frontend-servers` | Yes | No | `REPLACE_WITH_FRONTEND_KEYS` |
| Production player forwarding/auth mode | Provider-supported secure Velocity-to-Paper identity forwarding; not validated by the offline staging harness | Existing Velocity and Paper proxy configuration, using provider's instructions | Yes before production | May involve forwarding secret | `REPLACE_WITH_PROVIDER_VERIFIED_FORWARDING_PLAN` |

## C. Private Mace Roulette control networking

These are plugin TCP endpoints, separate from the game ports above. Each endpoint must be loopback or a private/site-local address accepted by the implementation. Confirm the Pterodactyl allocation/firewall/NAT path with the host. Do not publish a control listener to the public internet.

| Field | What it means / obtain it from | Where entered | Required? | Secret? | Owner value |
|---|---|---|---|---|---|
| Velocity control bind IP | Private interface where the Velocity plugin listens | `config.properties` → `bind` | Yes | No | `REPLACE_WITH_VELOCITY_PRIVATE_BIND_IP` |
| Velocity control port | Port of that listener (shipped default `25589`) | `config.properties` → `port`; frontend and backend Paper role configs | Yes | No | `REPLACE_WITH_VELOCITY_CONTROL_PORT` |
| Backend control bind IP | Private interface where backend Paper plugin listens | Backend config → `network.backend.bind` | Yes | No | `REPLACE_WITH_BACKEND_PRIVATE_BIND_IP` |
| Backend control port | Port of that listener (shipped default `25588`) | Backend config → `network.backend.port`; Velocity `backend-port` | Yes | No | `REPLACE_WITH_BACKEND_CONTROL_PORT` |
| Velocity control endpoint from frontend | Address/port frontend contacts | Frontend config → `network.frontend.velocity-host`, `velocity-port` | Yes | No | `REPLACE_WITH_VELOCITY_PRIVATE_IP_AND_PORT` |
| Velocity control endpoint from backend | Address/port backend contacts | Backend config → `network.backend.velocity-host`, `velocity-port` | Yes | No | `REPLACE_WITH_VELOCITY_PRIVATE_IP_AND_PORT` |
| Backend control endpoint from Velocity | Address/port Velocity contacts | `config.properties` → `backend-host`, `backend-port` | Yes | No | `REPLACE_WITH_BACKEND_PRIVATE_IP_AND_PORT` |
| ACL rules | Which peer source IPs may reach each control listener | Provider firewall/network policy | Yes | No | `REPLACE_WITH_ALLOWED_PEER_IPS_AND_PORTS` |
| Pterodactyl extra allocations | Whether custom control ports need panel allocations | Panel allocations/provider | Host-specific | No | `REPLACE_WITH_ALLOCATION_IDS_OR_PROVIDER_CONFIRMATION` |

## D. Identity alignment

| Identity/key | Must agree with | Where entered | Required? | Secret? | Owner value |
|---|---|---|---|---|---|
| Velocity identity (`velocity-main` by default) | Frontend `network.frontend.velocity-identity`, backend `network.backend.velocity-identity`, backend peers, Velocity `control-peers` | Velocity properties + both Paper configs | Yes | No | `REPLACE_WITH_VELOCITY_CONTROL_IDENTITY` |
| Backend identity (`mace-backend` by default) | Velocity `backend-identity`, backend `network.backend.identity`, Velocity `control-peers` | Velocity properties + backend config | Yes | No | `REPLACE_WITH_BACKEND_CONTROL_IDENTITY` |
| Frontend identity (`hub-paper` by default) | Velocity `control-peers`; unique per frontend | Frontend config + Velocity properties | Yes | No | `REPLACE_WITH_FRONTEND_CONTROL_IDENTITY` |
| Frontend destination | Backend game-server key / Velocity `backend-server` | Frontend config → `network.frontend.destination` | Yes | No | `REPLACE_WITH_BACKEND_VELOCITY_KEY` |
| Backend peer list | Identities authorized to call backend's control listener; normally the Velocity identity only | Backend config → `network.backend.peers` | Yes, nonempty | No | `REPLACE_WITH_VELOCITY_CONTROL_IDENTITY` |
| Velocity control peer list | Frontend identity/identities and backend identity allowed to contact Velocity | Velocity properties → `control-peers` | Yes, nonempty | No | `REPLACE_WITH_FRONTEND_AND_BACKEND_IDENTITIES` |

## E. Secret handling — never write the value in this worksheet

- Environment-variable **name** defaults to `MACE_NETWORK_SECRET`; Paper and Velocity settings each allow a different name, but simplest is to use the same name everywhere.
- The value must be identical in the frontend Paper, Velocity, and backend Paper process environments. It must decode to at least 32 bytes. The loader accepts hex (64+ hex characters, even length) or Base64.
- Generate a fresh value out-of-band using an owner-approved secret manager or cryptographic random generator, following that tool's documented procedure. No credential or generator command is supplied by this handoff.
- Put the value only into each Pterodactyl process environment/secret facility. Never place it in YAML, `.properties`, command arguments, Git, backups shared outside the owner team, screenshots, tickets, or logs.
- Record only the secret-manager record name here, not its contents.

| Field | Meaning | Where entered | Required? | Secret? | Owner record |
|---|---|---|---|---|---|
| Environment variable name | Name read by all three processes; default above | Pterodactyl environment and each role config's `secret-env` field | Yes | No | `REPLACE_WITH_ENV_VAR_NAME` |
| Secret-manager reference | Pointer to the protected value | Owner's secret manager only | Yes | Reference is not secret; value is | `REPLACE_WITH_SECRET_MANAGER_REFERENCE` |
| Same-value confirmation | Confirm all three process environments contain the same value without copying it here | Owner-only secure procedure | Yes | Do not record value | `REPLACE_WITH_CONFIRMED_OR_NOT_CONFIRMED` |

## F. Citizens and permission facts

| Field | Meaning / obtain it from | Where entered | Required? | Secret? | Owner value |
|---|---|---|---|---|---|
| Citizens installed and enabled | Verify startup on the chosen frontend | Frontend `plugins/` and startup log | Yes | No | `REPLACE_WITH_VERSION_AND_ENABLED_STATUS` |
| Citizens numeric NPC ID | Numeric ID from the installed Citizens registry | Run `/mrnetwork npc bind <id>` on frontend | Yes | No | `REPLACE_WITH_NUMERIC_NPC_ID` |
| Citizens UUID | UUID output by `/mrnetwork npc status` after binding | Record for operator inventory; plugin persists it with the numeric ID | Yes | No | `REPLACE_WITH_STATUS_UUID` |
| Admin permission grant | `maceroulette.network.admin`, default operator-only | Existing permissions system/operator configuration | Yes for setup/diagnostics | No | `REPLACE_WITH_AUTHORIZED_ADMIN_GROUP` |
| Player command entry | Use the 1.3.1 bundle only when its embedded manifest is `PASS` for the selected exact source SHA | Frontend syntax `/mr join` or `/maceroulette join`; requires `maceroulette.play` (default `true`); Citizens NPC shares the path | Yes for player command access; ensure successful exact-source CI artifact | No | `REPLACE_WITH_OWNER_ACCEPTED_ENTRY_METHOD` |

Do not commit a filled copy of this worksheet. Keep infrastructure details and secret-manager pointers in the owner's private operational records.
