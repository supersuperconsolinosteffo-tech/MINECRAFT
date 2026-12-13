# Reproducible live Paper tests

These suites use Mineflayer offline clients and RCON against a **throw-away Paper 1.21.1 build 128** server. Never point them at production: they grant test operators, modify worlds/inventories, stop matches and exercise server shutdown.

## One-command GitHub Actions run

Pushes to `arena/8d4c7760-minecraft` run `.github/workflows/ci.yml`. The workflow pins Paper `1.21.1-128`, downloads it through Paper's official Fill v3 API, selects stable build 128 by exact build ID, and validates the exact SHA-256 in the API metadata, starts an isolated offline-mode Paper server, and runs the real-client acceptance suites. The Paper JAR is not stored in Git. The workflow validates a clean first boot and generated config before it modifies only the disposable test server's attack duration to keep concurrent-match assertions stable. Logs and runtime metadata are uploaded as a workflow artifact.

The GitHub-hosted runner can reach Paper's download API even though the local Arena sandbox cannot. The test never uses an owner production server, proxy, credentials, or custom networking. The offline Paper server and RCON listener are bound to runner loopback.

## Suites

- `multi_match.js`: documented lobby/arena setup, compass/sidebar, selector clicks, countdown admission, two independent matches, cross-match damage, per-match swap inventory, disconnect/rejoin spectator, independent reset/restoration, arena reuse, Play Again, Back to Lobby, exact eight-player capacity and rejected ninth selector entry.
- `fix_match.js`: real mace-smash elimination through normal gameplay, victory/spectator/return lifecycle, cleanup and an immediately subsequent match.
- `shutdown_prepare.js` + `shutdown_verify.js`: stage two live matches with unique player inventory markers, shut Paper down while both are active, restart the same server/world, reconnect real clients and check the saved marker inventories, tagged-item cleanup and WAITING recovery.
- `citizens_optional.js`: when the official Citizens CI artifact can be fetched, verifies startup with Citizens, real NPC creation/selection, stable numeric ID + UUID binding, NPC click into the regular selector and unbinding. Citizens is absent in the first clean boot, proving standalone core startup first.

## Run manually

Requirements: Java 21, Paper build `1.21.1-128`, Node.js 20, `npm ci` in `tools/live/`, a disposable offline-mode server with RCON enabled, Mace Roulette 1.3.1 installed, plugin data generated, `/mr setup` completed, eight simultaneous match participants plus a ninth capacity-probe username, and enough empty world space for at least three offset regions. Set `MR_HOST`, `MR_PORT`, `MR_RCON_PORT`, `MR_RCON_PASS`, `MR_LOG`; optional `MR_PLUGIN_DIR` points to the plugin data folder.

The multi-match suite now follows the owner setup steps itself (`/mr setlobby`, `/mr setcenter`, `/mr setup`) after a clean server start. The shutdown pair must run against the same Paper world across process restart. Do not use these scripts on a server whose world or player data you need.

## What CI does not silently claim

A job is only marked green when its executed tests pass. The Citizens step is best-effort because Citizens publishes development builds from its own Jenkins service; the job records a skip if that external artifact host cannot be reached. Logs identify whether the integration was active. Test output artifacts retain the Paper logs and expected runtime checksum.
