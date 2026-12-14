# Commands and permissions

The main command is `/maceroulette`, with aliases `/mr` and `/mace`. Swap is also exposed as `/swap`.

## Players

| Command | Permission | Description |
|---|---|---|
| `/mr join` | `maceroulette.play` | Quick Join chooses an available configured/generated slot; it does not create an arena. |
| `/mr menu` | `maceroulette.play` | Opens the live selector. Only eligible slots are shown; queue-leave is revalidated when clicked. |
| `/mr leave` | `maceroulette.play` | Leaves a queue or forfeits through the usual cleanup/restoration path. |
| `/mr lobby` | `maceroulette.play` | Leaves queue or safely forfeits, then returns after cleanup: custom hub, proxy lobby, local waiting area, or restored location. |
| `/mr playagain` | `maceroulette.play` | Requests another eligible slot, avoiding the previous slot when possible. |
| `/mr matches` | none | Displays each slot's readiness/state and occupancy. |
| `/mr info`, `/mr help` | none | Displays current runtime information or usage. |
| `/swap` | `maceroulette.swap` | Uses the same once-per-match swap as the tagged item. |

## Administrators

| Command | Permission | Description |
|---|---|---|
| `/mr setcenter <id>` | `maceroulette.admin.setup` | Saves the arena world and floor-centered XYZ for ID 1–8. |
| `/mr setlobby <id>` | `maceroulette.admin.setup` | Saves that slot's waiting world, exact XYZ, yaw, and pitch. It does not change the central hub. |
| `/mr setup <id>` | `maceroulette.admin.setup` | Validates configuration/worlds/overlap/idle state, then generates that slot and its waiting area. |
| `/mr sethub` | `maceroulette.admin.setup` | Saves the independent exact central return destination. |
| `/mr arenas` | `maceroulette.admin.setup` | Lists manual slot coordinates and configuration/generation state. |
| `/mr npc create [profile-name] [skin-username-or-uuid]` | `maceroulette.admin.setup` | Creates Mace Roulette's native packet-rendered selector NPC at the operator's exact location/facing. |
| `/mr npc remove` | `maceroulette.admin.setup` | Removes the NPC hit target/model and stored config. |
| `/mr start` | `maceroulette.admin.start` | Starts the current slot's queued match if the configured minimum is met. |
| `/mr forcestart <arenaId>` (`/mr fs <arenaId>`) | `maceroulette.admin.forcestart` | Starts only that ready arena's waiting/countdown match with at least two real online queued players; respects that arena's maximum and leaves other instances unchanged. |
| `/mr stop` | `maceroulette.admin.stop` | Stops and cleans up the current slot's match. |
| `/mr repair <id>` | `maceroulette.admin.setup` | Retries cleanup for a runtime held behind its reset barrier. |
| `/mr reload` | `maceroulette.admin.reload` | Reloads messages/config when all runtimes are idle. |
| `/mr skindiag` | `maceroulette.admin.skindiag` or `maceroulette.admin` | Reports clone-skin source diagnostics. |

Legacy no-ID region commands (`buildarena`, `resetarena`, `buildlobby`, `removelobby`) are retained only to print migration guidance; they no longer modify an implicit/default region. Use the ID-specific three-command workflow instead.

`maceroulette.admin` grants its declared children in `plugin.yml` (start, forcestart, stop, reload, setup). `maceroulette.play` and `maceroulette.swap` default to true. Administrative commands require operator/admin permissions by default. See `plugin.yml` for the source of truth.
