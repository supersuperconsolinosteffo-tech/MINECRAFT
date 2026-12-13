# Live test suites

These suites use Mineflayer offline protocol clients and RCON against a **throw-away** Paper 1.21.1 server. Never point them at production: they stop matches, edit world blocks, grant operators and manipulate player state.

## Multi-match integration suite

The runnable entry point is `node tools/live/multi_match.js` (or `npm run multi-match` from this directory). It attempts two independent four-player matches in one server JVM and checks status isolation, reset/rejoin behavior, and Play Again allocation. It requires:

- Paper 1.21.1 or newer, Java 21, eight free offline-mode usernames.
- RCON enabled and reachable on localhost; test password `testrcon` by default.
- Plugin configured and enabled, world loaded, `/mr setup` previously completed, `network.max-instances` at least 3, and adequate empty space for allocated offset arenas.
- Node.js and dependencies installed with `npm ci` inside `tools/live/`.

Environment overrides: `MR_HOST` (default `127.0.0.1`), `MR_PORT` (25565), `MR_RCON_PORT` (25575), `MR_RCON_PASS` (`testrcon`), and `MR_LOG` (`/tmp/mcrun/logs/latest.log`). The suite needs RCON console access and may run destructive setup/stop commands. Reset the disposable server world/data after the run.

The suite is committed as reproducible coverage but was **not executed** in the current build environment. Compilation/headless tests cannot prove Paper event routing, fake-client isolation, Citizens integration, inventory restoration, or region rollback.
