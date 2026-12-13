# Mace Roulette deployment redesign

**Decision record and implementation boundary (2026-12-13).** This does not assert the full multi-match redesign is complete. The existing release is still a single-match Paper plugin. The code changes in this branch establish the proxy-return transport without introducing any private listener; the multi-instance engine and lobby add-on remain substantial unimplemented work.

## Repository reality check

The requested “current custom Velocity plugin, TCP control listener, `MACE_NETWORK_SECRET`, private Docker DNS, and separate control ports” are **not present in this checkout**. The active source tree contains a Paper plugin only. `GameManager` has one queue and one `MatchSession`; `MaceRoulettePlugin` constructs one each of `ArenaManager`, `LobbyManager`, `CloneManager`, `MaceManager`, and `UIManager`. There is no Velocity source module, TCP listener, network secret, Docker configuration, or Pterodactyl Egg in this repository. The last committed artifact is `dist/MaceRoulette-1.2.5.jar` (61 classes; SHA-256 `da5b1f960baa964a248ebd71de632b575697bf9efc14aae891dbbb85ac5dc556`). Existing source/docs describe gameplay and earlier live server testing; they do not prove any of the requested network features.

## Selected communication shape

```text
                         one existing Velocity proxy
                 (secure forwarding configured as the owner already uses)
                           /                  \
                  player joins              Connect request
                         /                      \
       [lobby + future Mace lobby add-on]     [configured lobby]
                 |                                  ^
                 | proxy routes player             | outbound-only
                 v                                  | BungeeCord:Connect
          [Paper Mace backend] ---------------------+
          (one JVM; desired MatchRegistry N)
             local admission / match state
             NO backend-to-backend control plane
             NO custom TCP / DNS / new secret
```

The low-friction design is for the proxy/lobby to send the **player**, not an untrusted data packet, to one configured Mace backend. Once the authenticated player arrives, the backend will choose an eligible local match. For lobby return, the backend sends the standard BungeeCord-compatible `Connect` subchannel carried by that player. Velocity can support the BungeeCord plugin-message channel when enabled. This channel is suitable for player transfer; it is not a general-purpose server RPC bus, does not report reliable acknowledgements to the sender, and cannot by itself make a remote lobby GUI/NPC plugin. A dedicated lobby add-on (or configured commands in an existing lobby plugin) remains a package component to implement.

### Communication alternatives assessed

| Mechanism | Assessment |
| --- | --- |
| Custom TCP listener / JSON socket / synchronized plugin secret | Not present in current Mace source and not needed for one JVM. Adds exposed ports, credentials, origin/authentication concerns, and deployment friction. Rejected. |
| Standard BungeeCord-compatible `Connect` plugin message | Uses an existing authenticated player connection and configured proxy server label. Implemented as outbound-only return transfer. It cannot answer lobby-side status queries or allocate across backends. |
| Velocity API in a Velocity plugin | Can use proxy APIs directly, but requires an additional plugin deployment and introduces another component. Unnecessary when the proxy only routes a player to one backend and the backend handles all matches locally. Revisit only if proxy-side queueing, party routing, or status-aware backend selection is required. |
| Redis / database / message broker | Excess to requirement of one backend JVM; introduces dependencies and provisioning. Rejected for the first design. |

## Security and operations boundaries

* The new bridge registers only an **outgoing** `BungeeCord` channel and writes `Connect` plus the validated configured server label. It has no incoming plugin-message handler. It therefore does not treat client-originated messages as trusted proxy/backend commands.
* It adds no custom port and no custom shared secret. Proxy destination is a single config label, never an IP or address.
* This does **not** replace secure Velocity forwarding. Keep the existing forwarding mode and forwarding secret on the proxy/backend exactly as required by the network, and do not expose the backend to arbitrary direct joins. A plugin cannot make a publicly reachable backend safe by itself. When using Pterodactyl, the ordinary server allocation/proxy routing policy must continue to restrict backend access; no Pterodactyl server is modified by this work.
* The bridge sends no secret and logs no player/plugin-message payload. Proxy transfer delivery is best effort: the standard channel offers no confirmed transfer result, so operators should verify the configured destination exists.

## Changes implemented in this branch

1. `ProxyServerName` validates a conservative proxy label (1–64 ASCII letters/digits/underscore/hyphen); `host:port` and arbitrary strings are refused.
2. `ConfigModel` validates optional `network.lobby-server` and disables remote transfer with a warning on invalid input. Empty means standalone mode.
3. `ProxyTransfer` registers the standard outgoing `BungeeCord` channel and sends the standard `Connect` subchannel only for an online player. It accepts no inbound messages.
4. `/maceroulette lobby` lets a player leave/forfeit the local queue/match and requests the configured proxy lobby; if no proxy destination exists it uses the configured local lobby. End-of-match cleanup also attempts a remote return when configured.
5. Tests cover proxy-label validation, configuration fallback, and decoding the emitted standard `Connect` message shape. No server integration test has been run in this environment yet.

## Not yet implemented (acceptance-critical)

* `MatchRegistry`, `MatchInstance`, per-instance task/collaborator ownership and isolated arenas; simultaneous matches are **not supported** by the current `GameManager`.
* Allocation/admission semantics: lowest eligible instance, COUNTDOWN admission without timer reset, RESETTING exclusion, source-instance exclusion for Play Again.
* Play Again UI, configured inventory/GUI layouts, persistent reconnect/rejoin routing, spectator return semantics, match status/listing.
* Lobby-side add-on for NPC/command/menu entry and player routing to the backend.
* Pterodactyl package archive containing separate ready-to-install lobby/backend artifacts, integration tests across proxy and backend restart, and a reproducible newly built release jar.

These cannot safely be claimed implemented by a small network patch: arena journals, clone packet audiences/entity IDs, UI viewers, game tasks, and all plugin collaborators are currently singleton-scoped. The acceptance-critical work needs the staged refactor and live two-match/proxy test harness outlined in [IMPLEMENTATION_ROADMAP.md](IMPLEMENTATION_ROADMAP.md); the prior roadmap is a plan, not evidence those stages have shipped.

## Acceptance-test status

| Requested test | Current status |
| --- | --- |
| Multiple simultaneous matches in one backend JVM | Not implemented / not tested |
| Independent match lifecycle and cleanup | Not implemented / not tested |
| Match allocation, countdown admission, and concurrent joins | Not implemented / not tested |
| Play Again, source-instance exclusion, lowest eligible ID | Not implemented / not tested |
| Back to Lobby | Source-level unit coverage added for config and wire payload only; proxy/Paper integration not run |
| Disconnect/rejoin and backend/proxy restart | Existing gameplay has same-process connection handling; redesigned cross-instance/restart behavior not implemented / not tested |
| Spectator/rejoin isolation | Not implemented for multi-match architecture |
| Invalid/forged inbound messages | No inbound custom message handler is implemented. No hostile-client/proxy integration test run. |
| Existing gameplay regression | The old checked-in jar passes static jar verification only; Java gameplay tests could not run here because Java is absent. |

