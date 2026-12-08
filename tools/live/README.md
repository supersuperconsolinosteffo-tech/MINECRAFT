# Live regression suites

These are the scripts that produced the live evidence in
[`docs/TESTING.md`](../../docs/TESTING.md) §5.6–§5.8. They drive **real protocol clients**
(`mineflayer`) against a **real Paper server**, so they exercise packets, inventories, damage
events, chat and the state machine end to end — not mocks.

They are *not* part of the plugin build and are never shipped in the jar.

Two **test-only** plugins live in `probe/` and must be on the test server for the suites to run:

* `probe/probe.jar` — logs the server-side view (interact, swing, damage, the yaw/pitch a client
  really sent) and provides `/addskin` / `/clearsskin` so a signed `textures` property can be injected
  into a player's profile without a Mojang session. It clears existing entries before injecting: a
  second `textures` property on one profile is something no real Mojang profile has, and leaving one
  behind made the skin suites fail on rerun (see `docs/TESTING.md` §5.8b).
* `probe/fakeskinsrestorer/fake-skinsrestorer.jar` — a stand-in for SkinsRestorer implementing just
  the `15` API surface the plugin touches, because the real jar is not downloadable from this
  sandbox. It provides `/ssskin` and `/clearsskin`. **Never install either on a production server** —
  the real SkinsRestorer is what production uses, and it is an optional soft dependency.

## What each suite proves

| Script | Clients | Checks | Covers |
|---|---|---|---|
| `fix_wind.js` | 4 | 13 | A wind charge actually leaves the assassin's hand: block click not denied, the follow-up `use_item` launches it, knockback is real, the item is consumed, no duplication, mace retained, non-assassins have none |
| `fix_combat.js` | 4 | 14 | Run **once per server JVM** — it is the suite that caught the event-priority bug; a single run is not enough. Only a genuine mace smash eliminates: flat hit refused and harmless, sub-1.5-block fall refused, real smash eliminates, second attack cannot eliminate again, sword/fist refused, non-assassin refused, environmental damage cannot kill, mirror hit fails the round and eliminates nobody |
| `fix_match.js` | 4 | 13 | Two consecutive matches won with smashes only, everyone else spectating, lobby return, clones gone, clean log |
| `preserve.js` | 4 | 19 | No collateral regression: `/mr setup`, mirror maths, boss bar, flight `item_display` lifecycle, `/swap`, shrink, restore, lobby return, `/mr fs` |
| `fix_death.js` | 4 | 7 | Death vectors (ring shrink under your feet, 45-block fall, `/kill`) cannot eliminate; a real smash still can |
| `fix_blast.js` | 4 | 7 | A mace smash is an explosion: a bystander standing next to the target is not eliminated, not damaged, and exactly one elimination is announced |
| `fix_rootcause.js` | 4/8 | 35 | **1.2.4.** The three reported issues, end to end: a signed skin stored only in the skin *plugin* reaches the clone byte for byte (value **and** signature), every counter is `n/8` on chat/action bar/boss bar, the countdown starts at 4 and is not restarted by a late join, a ninth player is refused, every round gets a new shuffle + angular offset with the clones mirrored and the ring frozen before the assassin is chosen, and — new in 1.2.4 — a skin changed **after** the clone exists is picked up (this is the assertion that catches the stale-cache bug) |
| `fix_queue_counts.js` | 4 | 9 | **1.2.5.** The lobby counter. Chat, the above-hotbar action bar and the boss bar must all show the count against the **capacity** (`n/8`), never the start minimum (`n/4`). Reads the three surfaces off the wire - `packet_system_chat`, `packet_action_bar` and `packet_boss_bar` (ADD **and** UPDATE_TITLE, action 3: a title change arrives as 3, so watching only 0/2 misses every update after the bar is created). Also checks a second joiner moves all three. Verified to FAIL on the pre-fix build with the reported symptom, `chat=1/8 bar=1/4 boss=1/4` |
| `fix_skin_layers.js` | 4 | 14 | **1.2.5.** The outer skin layers. A player model's hat/jacket/sleeves/trousers are enabled by `DATA_PLAYER_MODE_CUSTOMISATION` (index 17, `EntityDataAccessor<Byte>`); a clone that is never sent it is painted with 0, i.e. every outer layer hidden, while its base skin still shows. Asserts on decoded packet bytes: present, non-zero, equal to the owner's, all seven bits, survives crouch, no client kicked, `skindiag` agrees. Verified to FAIL on the pre-fix build (byte NOT SENT) |
| `fix_skin_fallback.js` | 4 | 13 | **1.2.5.** Which default skin a client actually draws. A client with no textures picks `DefaultPlayerSkin.getDefaultSkin(uuid)` = `uuid.hashCode() & 1 ? alex : steve` - client-side, so the clone's UUID must have its owner's parity. Asserts owner/clone fallback equality for both parities, that clone UUIDs stay unique and distinct from the owner's, that each clone's `spawn_entity` carries its profile UUID, that a texture the server resolved (premium case) and one a skin plugin supplied both land on the clone byte for byte, and the `/mr skindiag` output. **Not** a pixel test - see docs/TESTING.md |
| `fix_skin.js` | 4 | 12 | **1.2.3.** Skin on the wire (needs the probe plugin's `/addskin`, see below): two different synthetic signed textures on two players, `custom`/`default` reported per player, clone profile UUID ≠ owner UUID, the injected value copied byte for byte, **exactly one** `textures` property, a decodable blob with the right URL and slim/classic model, the profile announced **before** the clone's `spawn_entity` (which carries the same UUID), and the skin surviving the round transition |
| `fix_polish.js` | 4 | 27 | **1.2.1.** Clone crouching, read from a *second* client's raw `entity_metadata` packet (`flags=2 pose=5` on sneak, `0/0` on stand, 10/10 rapid toggles, still mirrored, no cross-talk, survives a round change, the rendered clone stays on the mirror while the player walks) plus the swap item end to end (one per living player in slot 8, right-click lands exactly on the mirror spot, item consumed, second click inert, `/swap` refused by the same rule, drop refused, revoked on elimination and at match end) |
| `fix_swap_lifecycle.js` | 4 | 9 | **1.2.1.** Item lifecycle: one per living player, left-click inert, another hotbar slot inert, mid-round disconnect survived, a rejoining player gets none, a disconnect cannot duplicate it, an out-of-match player cannot swap, nothing survives `/mr stop`, only the join compass remains |
| `fix_spawn_ring.js` | 4/6/8 | 23 | **1.2.2.** The 2N spawn ring: 8/12/16 distinct slots at N = 4/6/8, every player on the ring (radius 13.00), every clone exactly opposite its owner, the closest player↔clone pair 5.07 blocks apart at N = 8, nobody on another player's clone, the centre and the reflection formula unchanged, and the formation recomputed every round |
| `fix_head_swing.js` | 4 | 26 | **1.2.2.** Clone head + arm swing on the wire: `entity_head_rotation` and `animation` addressed to the clone id, left/right/up/down, during the freeze, while walking and crouching, eight alternating rotations, zero packets while the owner is still, ≤ 1 packet per tick while turning, one animate packet per swing (5/10/moving/crouching), and proof that the swings are purely visual (healths, alive count and round state unchanged, a real smash still works) |
| `fix_freeze.js` | 4 | 24 | **1.2.2.** Round-start freeze and its exact release: walk/sprint/jump/knockback blocked (0.00 blocks), formation unchanged, movement unlocked within 700 ms of the mace + wind charge grant and only in `ATTACK`, the next round re-freezes the survivors, a disconnect during the freeze removes the player and leaves nobody frozen, and the attack timeout ends the round without leaving anybody frozen |
| `fix_counts.js` | 8 + 1 | 20 | **1.2.3.** Chat vs **action bar** vs **boss bar** for 1…8 queued players (all `n/8`), the 8-player countdown and its bar, a ninth player refused, leaving cancels the countdown, the in-match bar, the bar between matches, no UI ever showing the 4-player minimum, and the **upgrade path**: a 1.2.1-shaped `messages.yml` (placeholders `{min}`) is migrated on reload to `{max}` with `messages-version: 1` and a `.v0.bak`, and a late joiner then sees `n/8` in both places |
| `diag_mirror.js` | 2 | — | Diagnostic (no assertions): samples the clone a second client renders while its owner walks, jumps and turns, printing the error against `Q = 2C − P`. This is how the relative-move drift was measured (21.20 blocks off after a 4-block walk before the fix, 0.00 after) |
| `diag_clonehit.js` | 4 | — | Diagnostic (no assertions): swings at a clone and prints the round state, every player's position, the item in hand, the client and server rotations and the chat reply, so a missing hit can be attributed |
| `vanilla.js` | 1 | — | Control experiment: proves a block click alone launches 0 wind charges and the follow-up `use_item` launches 1 (i.e. the throw is vanilla's own fallback path) |

## Requirements

1. **Paper 1.21.1+** server, offline mode, `online-mode=false`, `enable-rcon=true` with
   `rcon.password=testrcon` and `rcon.port=25575` (override with `MR_RCON_PASS`/`MR_RCON_PORT`).
   Set `max-players` to **at least 9** — `fix_counts.js` joins nine clients at once and the vanilla
   default of 20 is fine, but a small value makes the ninth join hang the suite (it now fails with
   `no spawn within 30s (join refused?)` instead of hanging). Also set
   `enforce-secure-profile=false` and pre-seed `usercache.json` on a host without internet access:
   otherwise every join blocks on a Mojang profile lookup that cannot complete, and the suite looks
   slow instead of failing for a real reason.
2. The plugin jar in `plugins/`. The server must have been started with it at least once.
3. Node.js 18+ and the client library:
   ```bash
   cd tools/live && npm install     # mineflayer ^4.39.0
   ```
4. For `fix_skin.js` only: the throw-away diagnostic plugin:
   ```bash
   tools/live/probe/build.sh && cp tools/live/probe/probe.jar <server>/plugins/
   ```
   It logs the raw `DAMAGE`/`INTERACT`/`LAUNCH`/`SWING` events and adds `/addskin <player> [b64]`,
   which injects a synthetic `textures` profile property (offline-mode servers have none, so there
   would otherwise be nothing to copy).
   `fix_wind.js` and `fix_combat.js` use it for *evidence only* — they pass without it, but you lose
   the server-side log lines that prove what the server really saw.

## Running

```bash
cd tools/live
MR_LOG=/path/to/server/logs/latest.log node fix_combat.js
```

Environment overrides for `lib.js`: `MR_HOST`, `MR_PORT`, `MR_RCON_PORT`, `MR_RCON_PASS`, `MR_LOG`.

Each script prints `PASS`/`FAIL` lines with the observed value and a final
`passed: N   failed: M`. Suites assume the server is idle (no match running) when they start; they
start their own matches and clean up with `/mr stop`.

## Notes and gotchas (learned the hard way)

* Teleporting an attacker next to a rim clone is snapped back by the arena clamp — approach from the
  centre side.
* Ending a round by hitting a mirror is not deterministic; use a real smash when a specific arena
  shrink is needed.
* `maceroulette info` prints `Arena radius:`; command replies arrive as RCON text padded with NULs —
  pipe through `grep -a`.
* `mineflayer` has no reliable `player.uuid`; take the real UUID from the server log
  (`UUID of player X is …`). The tab list also collapses a clone and its owner when they share a
  name, so `bot.players[name]` may point at the clone — select the clone's profile entry by *UUID
  different from the owner's*, never by name alone.
* **A clone spawn packet is an ordinary `spawn_entity` with `type` = player** (1.20.2+ merged
  `named_entity_spawn` into it). On 1.21.1 mineflayer only attaches a name to the resulting entity if
  the profile was announced first, so `bot.entities[<clone id>].username` is `undefined` even when
  everything is correct — read the raw `player_info` and `spawn_entity` packets, and correlate them
  by UUID. `bot.entities` alone cannot tell you whether a clone was ever spawned.
* Benign log noise to ignore: protodef `SlotComponent`/`ArmorTrimMaterial` warnings, yggdrasil
  public-key failures on a sandboxed host, `moved too quickly!`.
* **Crouch evidence is a packet read, not a screenshot.** The clone is a fake entity, so
  `bot.entities[id].metadata` for it is always `[]`; the values only exist in the raw
  `entity_metadata` packet (hook `viewer._client.on('entity_metadata', …)`), and clone entity ids are
  `>= 2,000,000`. `fix_polish.js` reads them from a client that does **not** own the clone.
* **Swap-item state is hotbar slot 8** (`inventory slot 44`). Right-click with `bot.activateItem()`
  after `setQuickBarSlot(8)`; that produces the same `PlayerInteractEvent` a real right-click does.
* Switching a bot to slot 8 to *attack* proves left-click is inert — the item only ever reacts to the
  right-click path.
* Clone entities are **reused across rounds** (the server keeps one per player and repositions it), so
  a round change does not necessarily change the entity id.
* **`bot.lookAt(point, true)` never reaches the server.** mineflayer's `force` path updates the local
  yaw/pitch *and* marks them as already sent, so the physics tick that transmits rotations sees no
  change and sends nothing: the client turns, the server keeps the old rotation, and any server-side
  ray-cast is evaluated against a direction the client never had. This produced around one false
  "mirror hit failed" failure in four. Always use the `lookAt(bot, point)` helper in `lib.js`
  (`lookAt(point, force = false)`, which resolves once the rotation is on the wire).
* **Timed falls are fragile; swing repeatedly instead.** A smash needs the attacker within reach *and*
  more than 1.5 blocks of fall distance, and landing early turns the swing into a harmless flat hit.
  `lib.js`'s `smash(rcon, bot, target)` looks down while the bot is still on the ground, teleports it
  above the target and swings several times during the drop — flat hits cost nothing and do not spend
  the round's single attempt.
* **A real player standing at a clone's spot wins the ray-cast** (by design: the damage event decides
  that hit), and with an even player count a mirror position can coincide with another player's
  spawn. `fix_combat.js` therefore parks the other players away before testing a mirror hit.
