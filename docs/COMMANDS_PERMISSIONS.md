# Commands and permissions

The main command is `/maceroulette`, aliases `/mr` and `/mace`. `swap` is also exposed as `/swap`.

## Players

| Command | Permission | Description |
|---|---|---|
| `/mr join` | `maceroulette.play` | Allocates the lowest-ID eligible instance; stays in a live countdown if capacity remains. |
| `/mr menu` | `maceroulette.play` | Opens the live match selector; admission and the Leave Queue action are revalidated on click. Queue-leave never forfeits an active match. |
| `/mr leave` | `maceroulette.play` | Leaves the queue or forfeits from an active match with state restoration. |
| `/mr lobby` | `maceroulette.play` | Returns to the custom hub after successful match cleanup; otherwise uses proxy/local waiting-area fallback. Active participants still follow existing forfeit rules. |
| `/mr playagain` | `maceroulette.play` | Requests a new eligible match, excluding the previous match when possible. |
| `/mr matches` | none | Displays instance ID, state and occupancy. |
| `/mr info`, `/mr help` | none | Displays status and usage. |
| `/swap` | `maceroulette.swap` | Same one-use swap behavior as the tagged lobby/match item. |

## Administrators

| Command | Permission | Description |
|---|---|---|
| `/mr start` | `maceroulette.admin.start` | Starts the primary queued match now, still enforcing configured minimum. |
| `/mr forcestart` (`/mr fs`) | `maceroulette.admin.forcestart` | Bypasses countdown and configured minimum; four-player absolute floor remains. |
| `/mr stop` | `maceroulette.admin.stop` | Stops and cleans up the primary instance. |
| `/mr reload` | `maceroulette.admin.reload` | Reloads config/messages and reapplies to idle runtimes. |
| `/mr setcenter`, `/mr setlobby`, `/mr sethub`, `/mr setup` | `maceroulette.admin.setup` | Configure arena, local waiting-area, exact central-hub locations and initial build. |
| `/mr buildarena`, `/mr resetarena`, `/mr buildlobby`, `/mr removelobby` | `maceroulette.admin.setup` | Builds/restores the primary configured regions. Use only after backup and when idle. |
| `/mr arenas` | `maceroulette.admin.setup` | Shows configured instance regions. |
| `/mr repair <match-id>` | `maceroulette.admin.setup` | Retries cleanup for an instance held behind the reset barrier. |
| `/mr npc bind`, `/mr npc unbind` | `maceroulette.admin.setup` | Bind/unbind selected Citizens NPC when Citizens is installed. |
| `/mr skindiag` | `maceroulette.admin.skindiag` or `maceroulette.admin` | Describes clone skin source diagnostics. |

The `maceroulette.admin` permission grants child permissions declared under it in `plugin.yml` (start, forcestart, stop, reload, setup). `skindiag` is not included as a child unless the plugin descriptor explicitly grants it. All admin permissions default to operators. `maceroulette.play` and `maceroulette.swap` default to true.

**Implementation audit note:** `/mr start`, `/mr forcestart`, `/mr stop`, `/mr setup`, and the build/reset commands operate on the primary runtime. Player actions and selector clicks resolve the player's own instance. Inspect `/mr matches` before administrative action in a multi-match server. A per-match admin targeting syntax is not currently provided.
