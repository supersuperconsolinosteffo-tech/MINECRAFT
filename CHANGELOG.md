# Changelog

## 1.3.3 — Manual arena slots and native selector NPC package (2026-12-13)

- Package the current working-tree implementation: eight manually configured arena slots, independent waiting lobbies, custom hub returns, protected hotbar-slot-1 selector compass, and plugin-managed native player-model selector NPC.
- SkinRestorer remains optional; no Citizens dependency is shipped. The API-15 version discovery and NPC failure-cleanup fixes are included.
- Validation: Java 21 build/JAR verification and 447 headless tests passed. Real Paper 1.21.4/client acceptance, NPC rendering, live SkinRestorer lookup/application, inventory event behavior, and two-slot server setup remain **NOT RUN**. This release makes no runtime acceptance claim.

## 1.3.2 — Spawn-spread compass delivery and final Paper acceptance (2026-12-13)

- Give the selector compass to every eligible nonparticipant on join, even if Paper's vanilla spawn spread places them just outside the generated lobby plaza. Keep the plaza geometry check for lobby pad and region behavior.
- Add the real-client regression assertion for all eight clean-install lobby joins under the default Paper spawn spread.
- Persist each match's player-state snapshots before clearing inventories; recover them on reconnect after a shutdown, and retain them across quit events until restoration succeeds.
- Validation: GitHub Actions run 49110346122 passed both build and live Paper jobs, including 364 headless assertions, all eight compass joins, multi-match and smash/end suites, and restart restoration for all eight real clients. Optional Citizens runtime checks were skipped; no compatibility claim is made. See `docs/TESTING.md`.

## 1.3.1 — Reset retry lifecycle and expanded integration acceptance (2026-12-13)

- Track the delayed match-reset retry task and cancel it when cleanup is retried, completes, or the plugin shuts down. This prevents a stale retry from resetting an already recovered/reused match.
- Extend disposable Paper protocol-client coverage for countdown/selector admission, concurrent match isolation, cross-match damage, independent reuse, capacity, the RESETTING/COMPLETE allocation barrier, failed cleanup recovery, and restart inventory restoration.
- Add a test-only Paper probe plugin (never included in the product JAR) for deterministic real-server cleanup failure/retry checks.
- Add optional Citizens runtime coverage; Citizens remains an optional, best-effort dependency.
- Validation: GitHub Actions run 49102248008 passed build, 364 headless assertions, clean install, real-client multi-match and shutdown/restart suites on disposable Paper 1.21.1 build 128. Citizens artifact acquisition did not complete, so its optional runtime test was skipped; see `docs/TESTING.md`.

## 1.3.0 — Multi-match runtime and owner-ready release (2026-12-13)

- Added one-JVM match runtime registry with deterministic allocation, isolated per-match collaborators, offset world regions, per-instance recovery journals, and a non-allocatable reset/complete barrier.
- Added a live match selector, lobby/status sidebar and compass flow, `/mr matches`, `/mr arenas`, cleanup recovery, `/mr playagain`, and optional Citizens NPC selector binding.
- Scoped match listeners, sounds, particles, display entities, and packet/mannequin clone views to their owning match; world block protection scans all managed regions.
- Tightened setup/reload guards while any match is queued or active, and scoped crafted mace/wind-charge prevention to participants.
- Added allocation/state tests and a reproducible disposable-server multi-match suite. Current verification is headless only; see `docs/TESTING.md` for the live Paper environment blocker and unverified paths.
- Produced a versioned owner ZIP with JAR, default config/messages, install/Pterodactyl/troubleshooting/permissions docs, optional integration notes, and external SHA-256 checksums.
- Independently reviewed BedWars1058 and BedWarsProxy architecture and documented the GPL-3.0 boundary; no reference source or assets were copied.

All notable changes to Mace Roulette. The plugin targets Paper 1.21.1+ / Java 21.

## 1.2.5 (third fix) - lobby counter showed the start minimum (1/4) instead of the capacity (1/8)

Reported: in the same lobby, chat said `You joined the queue (1/8)` while the boss bar and the text
above the hotbar said `Waiting for players (1/4)`. The maximum lobby size is 8; 4 is only the number
of players needed to start a countdown. Two different numbers were being rendered from two different
sources, and the wrong one won on the two surfaces players watch while waiting.

### Root cause

The shipped `messages.yml` is correct - `queue.waiting` and `bossbar.waiting` both use `{max}` - so
this was never a "wrong default" bug. It only appeared on servers that had started the plugin at
least once, because the migration that rewrites old `{min}` templates never matched:

* `Messages.migrate()` read the file **as raw lines** and looked for **flat** keys (`queue.waiting: ...`).
* `Messages.writeMissingKeys()` saves through `YamlConfiguration`, which rewrites the file as
  **nested YAML** (`queue:` / `  waiting:`).

So on every already-running server the pattern matched nothing, migration silently did nothing, the
file kept `{min}`, and the counter rendered `1/4` forever. Chat was unaffected because that line is
built through `join.success`, which never used `{min}`. Reproduced on Paper 1.21.1 before the fix:
planted nested `{min}` file, server logged no migration at all, boss bar read `Waiting for players
(1/4)` while chat read `(1/8)`.

### Fixed

`Messages` now migrates **the parsed values**, not the file text, so the YAML shape cannot matter:

* `migrateLoadedValues(file)` runs after the values are loaded and before missing keys are written.
* Only the two capacity keys are touched (`queue.waiting`, `bossbar.waiting`) and only when a template
  mentions `{min}` and does **not** mention `{max}` already - an admin who deliberately writes
  `({current}/{max}, {min} to start)` keeps their text.
* `capacityTemplate` / `showsMinimumAsCapacity` are public pure helpers, so the rule is unit-tested.
* Each rewrite is logged, the original file is backed up as `messages.yml.v<version>.bak`, and the
  change is persisted in place.

The start minimum itself is untouched: `match.min-players` still decides when the countdown starts,
and `{min}` remains available for messages that genuinely want it.

### Verified

* Headless: **341 checks, 0 failures** (+7 for the migration rule).
* Live, 1 player, min 4 / capacity 8: chat `(1/8)`, above-hotbar `(1/8)`, boss bar `(1/8)`.
* Live, 2 players: all three surfaces `(2/8)`.
* `tools/live/fix_queue_counts.js`: **9/9**. Negative control on the previous build reproduces the
  report: `chat=1/8 bar=1/4 boss=1/4`, 5 of 9 checks failing.

## 1.2.5 (second fix) - clone skin *layers*: hat, jacket, sleeves, trousers

Reported after the texture fix landed: from the TLauncher client the clone's **base** skin matched
the premium player's, but the clone was missing the skin's decorative layers - hat, jacket, sleeves,
trouser trim - while the real player showed all of them. Screenshot: two `Itz_RealAle` figures, one
flat, one with the gold/cyan detailing and a visibly offset outer layer.

### Root cause

A player model's outer layers are enabled by one entity metadata field:

```java
// net.minecraft.world.entity.player.Player (Paper 1.21.1)
DATA_PLAYER_MODE_CUSTOMISATION : EntityDataAccessor<Byte>   // accessor index 17
DEFAULT_MODEL_CUSTOMIZATION = 126                           // 0x7E = every layer except the cape
```

A real player's entity carries it from the moment it exists. A **packet-only clone is not a server
entity**, so nothing ever sent it, and a client paints an entity it was never told about with the
new-entity default: **0, i.e. every outer layer hidden**. The base skin still renders because it
comes from the profile - which is exactly the symptom: same skin, fewer details.

### Fixed

* The accessor is resolved **by name** at startup (no hardcoded index) and is only used after
  verifying it is backed by `EntityDataSerializers.BYTE` (compared by identity - `EntityDataSerializer`
  exposes a `StreamCodec`, not the wrapped type, so "what type does it carry" cannot be queried).
* The clone is sent **the owner's own byte**, read from the owner's entity metadata, so a player who
  switched layers off in their client is reproduced faithfully instead of being forced to "all on".
  Falls back to `0x7F` (all seven) when the owner's value cannot be read.
* Sent immediately after the spawn packet, again after every re-spawn (a client rebuilds the entity
  with default metadata), and re-checked every update tick so a mid-round change is picked up.
* If the accessor is missing or is not a Byte accessor, the feature logs once and disables itself -
  never sending a value the serializer cannot encode.

> **A wrong value type here is worse than the bug.** Sending an `Integer` makes
> `ClientboundSetEntityDataPacket` fail to encode and **kicks every client in the round**. That was
> hit during development and is now guarded by the type check above and by a regression assertion.

### `/mr skindiag` now also reports

model type (`slim`/`default`) for the clone and the owner, the layer bits sent vs the owner's
(`clone=1111111 [cape, jacket, ...]`), and `MISMATCH` if they differ.

### Tests

* headless **334/334** (+10): mask bits, byte round-trip, superset of the vanilla default 126.
  Mutation-verified - setting the mask to `0x00` fails 8 of them.
* live **`fix_skin_layers.js` 14/14**, asserted on decoded packet bytes: the byte is present, is not
  zero, equals the owner's, every one of the seven layers is on, it survives a crouch, no client is
  kicked, and `skindiag` agrees. A **pre-fix control run** of the same probe shows the byte was
  simply `NOT SENT` for clones (`2000000 -> NOT SENT`) while real players had it - so the test is
  known to fail on the old build rather than merely passing on the new one.

### Also fixed: a `fix_head_swing` flake (test, not plugin)

`MatchListener.onSwing()` treats the assassin's arm swing as an attack attempt: if a mirrored clone
is in the swing ray and no real player is in front, it resolves the round as `HIT_CLONE` and the
assassin is eliminated. The suite swung without controlling what the assassin faced, which produced
intermittent `alive 4->3` with everyone at full health. The suite now points the assassin at open sky
before the swing tests: 3 consecutive clean runs (26/26).

## 1.2.5 — clone skins: match the owner's fallback, and make the client's choice visible

Reported: from an SP/TLauncher client, a premium player (`Itz_RealAle`) and their clone showed two
**different** skins, while the same scene looked correct from the premium client.

### Root cause (established before any code changed)

A client does not draw "the default skin" when a profile has no `textures` property. It calls the
vanilla `DefaultPlayerSkin.getDefaultSkin(uuid)`, which picks between the two defaults **by UUID**:

```java
private static boolean isSlimSkin(UUID playerUUID) {
    return (playerUUID.hashCode() & 1) == 1;   // -> alex, else steve
}
```

That is a client-side decision the server cannot influence. Clones were announced under
`UUID.randomUUID()`, whose parity is independent of the owner's, so roughly half of all clones fell
back to the *other* default skin than their owner. The two default skins are visibly different
(orange-haired slim model vs brown-haired classic), which is exactly what the screenshot shows.

### Fixed

* **`cloneProfileId()`** keeps the clone's UUID random and unique - it must stay different from the
  owner's, or the client would merge the two profiles - but forces its `hashCode()` parity to match
  the owner's by flipping one bit. The id stays a valid v4 UUID.
* **A contradiction is now logged** if a resolved signed skin fails to land on the clone profile
  (the other way this can look: clone shows a default while the real player shows the real skin).
* **`/maceroulette skindiag`** reports, per clone, what a client will paint and why: signed textures
  or "NO textures -> client paints its default X", whether that matches the owner, the source, and
  the lookup detail when nothing was found. A screenshot cannot distinguish these cases; this can.

### Limitation this does not remove

Parity only makes the two fall back *to the same default*. A clone that received **no** textures
still shows a default skin - it just matches now. Making the clone wear the owner's real skin
requires a signed `textures` property, which an offline-mode server can only obtain from a skin
plugin (SkinsRestorer) or a proxy that forwards textures, never from the owner's own client. Run
`/mr skindiag` during a round to see which case applies.

### Tests

* headless 324/324 (11 new checks for the parity rule, uniqueness, v4 shape and the client's
  fallback consequence; mutation-verified - restoring `randomUUID()` fails 3 of them)
* `tools/live/fix_skin_fallback.js` 13/13: owner/clone fallback match for both parities, a textured
  owner (premium case), a skin-plugin-supplied skin, profile/entity UUID linking, `skindiag` output
* `preserve.js`: waits for `WAITING` before starting and picks the swap subject by aliveness

## 1.2.4 — root-cause pass: clone skins, queue capacity, randomised formation

The three reported issues were reproduced first, then fixed at the cause. No working system was
rewritten: the clone mirror, the arena, the combat rules and the swap are unchanged.

### Fixed

* **A clone kept a skin the player no longer had.** The skin resolver remembered its answer for
  thirty seconds. On a match that is longer than half a minute, a skin changed through the skin
  plugin - or applied a moment after the clone was announced - was ignored for the rest of the
  round, and the next thing that read the clone saw a skin that no longer existed. The cache is now
  keyed on the *content* it derived its answer from (both profiles plus the skin plugin's stored
  value) and lives one second, so a change is picked up on the next tick instead of being frozen
  out. This is the cause of the intermittent "clone shows the wrong skin" reports.
* **A clone stopped looking for a skin after six tries.** The old bounded retry gave up roughly two
  seconds after the clone was created, which is exactly when a skin plugin is often still resolving.
  The check now continues for the life of the clone, but cheaply: once every two seconds, and nothing
  is sent unless the fingerprint really changed.
* **Skin diagnostics told the truth.** The "skin for X stays" line re-runs the lookup, so a clone
  without textures states *why* ("no signed textures property - the server is offline-mode")
  instead of a bare "default". Lookup and "stays" lines are only written when the answer changes, so
  a quiet match no longer fills the log with the same line every two seconds.

### Verified (no change needed)

* **Queue capacity.** Minimum 4, capacity 8, every counter `n/8`, countdown starts at 4 and is not
  restarted when a player joins during it, the queue rejects a ninth player and the countdown is
  cancelled and restarted when it drops below four. `fix_rootcause.js` checks all of it, including
  that no surface still shows `4` as the maximum.
* **Randomised formation.** Every round shuffles the player-to-slot assignment and draws a new
  angular offset; clones stay mirrored at `Q = 2C - P`; the formation is complete before the assassin
  is chosen and movement unlocks only after the mace is granted.

## 1.2.3 — follow-up: the two issues that survived 1.2.2

Same two reports (clone skin, count UI), re-investigated from the installed state instead of
re-applying the 1.2.2 patch. Both had a second, independent cause; nothing else was touched.

### Fixed

* **The count fix now also reaches existing installs.** Fixing the shipped `messages.yml` was not
  enough: that file overrides the built-in defaults, and `writeMissingKeys` only adds *absent* keys,
  so an upgraded server kept `{min}` in two structures forever and still printed `(1/4)` above the
  hotbar. `messages.yml` now carries a `messages-version` marker; on load, older files are migrated
  **line by line on the raw text** (a YAML round-trip would reformat the whole file and drop every
  comment) with a log line per rewritten value, and the previous file is kept as
  `messages.yml.v<old>.bak`.
* **One `textures` property per clone.** The Bukkit and the server-side profiles can disagree (the
  former is a snapshot taken at clone creation), and the merge kept both, so a clone could be
  announced with two different `textures` entries — which skin is rendered then depends on the order
  the client walks the list. The merge now keeps exactly one, preferring the signed value and, among
  equals, the most recent one, placed first.

### Diagnostics

* The plugin logs one line at startup when it detects an **offline-mode** server, because in that
  mode Mojang supplies no skin textures at all: clones fall back to the default skin *and so do the
  real players as seen by everyone else*. That is the server mode, not a plugin failure — it is now
  stated instead of silently producing skinless models.

### Tests

* `fix_counts.js` grew the upgrade path (1.2.1-shaped `messages.yml` → reload → migration, `{max}`,
  `.v0.bak`, late joiner sees `n/8`) and now seeds the shipped config so an interrupted run cannot
  poison the next one; `fix_skin.js` was rewritten around two distinct synthetic skins, real-vs-clone
  UUID separation, verbatim payload copy, exactly one property, and profile-before-spawn ordering.
* `consistency_check.py` fails the build if a capacity template goes back to `{min}`, if
  `join.success` stops using `{max}`, or if `messages-version` disappears.
* Headless **260/260**, `consistency_check.py` `OK`, live **214/214** across thirteen suites (run on
  the 1.2.2 build of this code — 1.2.3 differs only in the version string; `fix_counts.js`,
  `preserve.js` and `fix_polish.js` were re-run green on the 1.2.3 jar).

## 1.2.2 — bug-fix session

Five reported defects and one round-start requirement. Nothing was redesigned; the arena, the clone
system, the combat rules and the match architecture are untouched.

### Fixed

* **The clone's head now follows the owner's look direction** (left/right, up/down, rapid turns, while
  moving, while crouching). The body yaw already arrived in the move packet, but no
  `ClientboundRotateHeadPacket` was ever sent, so the client kept the spawn-time head yaw. Root cause
  of *both* this and the missing arm swing: the packet builder verified its own buffer with
  `FriendlyByteBuf.copy()`, which resolves to netty's `AbstractByteBuf.copy()` and returns a plain
  `ByteBuf` without `readVarInt()` — the check failed on every call and both features were silently
  disabled at runtime. The verification now reads a `duplicate()` of the backing buffer.
* **The clone reproduces the owner's arm swing** (one `ClientboundAnimatePacket` per real swing),
  including rapid swings, while moving and while crouching. Purely visual: no damage, no hit
  detection, no attempt spent, no round-state change. A real smash afterwards still eliminates.
* **The clone wears the owner's skin.** Two real causes: the Bukkit-API property copy short-circuited
  the server-side `GameProfile` copy, and authlib 6's `Property` exposes record accessors
  (`name()/value()/signature()`), so reading `getName()/getValue()/getSignature()` produced nameless,
  valueless properties. Both sources are now merged (signed copies preferred) through a
  version-agnostic accessor. A malformed property is skipped instead of being sent — sending one made
  the `player_info_update` encoding throw and **disconnected every client**.
* **Spawn positions**: one alternating ring of `2N` slots (`2π/(2N)`), players on N consecutive slots,
  clones diametrically opposite. Before, players were spread at `2π/N`, so with an even player count
  every clone landed exactly on another player's spawn.
* **Count UI**: `queue.waiting` and `bossbar.waiting` printed the *minimum* (`4`) while the chat line
  printed the *maximum* (`8`). Both now use the configured capacity. The waiting/countdown boss bar,
  which was configured but never shown (the bar was only created when a match started), is now shown
  to queued players.

### Added

* **Round-start formation**: every round recomputes the 2N circle for the current living count,
  teleports the survivors onto it and recreates/updates their clones before the mace selection starts.
* **Round-start freeze**: players cannot walk, sprint, jump or be knocked around from the formation
  until the mace **and** the wind charge are in the assassin's inventory; movement is released exactly
  at that moment. The lock is derived from the state machine (`ROUND_INTRO`, `ASSASSIN_ANNOUNCE`,
  `MACE_TRAVEL`), so no code path can forget to clear it, and a 10-tick safety sweep plus
  `releaseAll()` on every exit path guarantee nobody stays frozen. Plugin teleports, the mace
  animation and clone updates are unaffected.
* **A hung round can no longer stay hung**: the attack phase now carries a wall-clock deadline next to
  the scheduled timer, enforced by the existing 10-tick safety task (which already re-derives the
  movement freeze from the state machine). One round in the first full 1.2.2 battery stayed in
  `ATTACK` for 71 s without an elimination, a timeout or any log line, and never reproduced in six
  replays; both mechanisms now call the same idempotent `resolveRound(TIMEOUT, …)`, and the safety
  task logs `The attack timer did not fire for round N …` when it has to step in.
* New live suites `fix_spawn_ring.js` (23), `fix_head_swing.js` (26), `fix_freeze.js` (24) and
  `fix_counts.js` (15). Headless suite grew from 222 to **260** assertions.
* Suites fixed while running the final battery (test defects, not plugin defects): a stale packet
  listener in `fix_head_swing.js` that counted every swing twice once the viewer changed, an
  inventory sample taken in the same millisecond as the grant and a hard-coded "the quitter is Carol"
  assumption in `fix_freeze.js`, a display sample taken outside the ~4 s window in which the
  decoration exists in `preserve.js`, and a hard-coded "four players are alive" in
  `fix_head_swing.js` that is wrong in a round that continues with three. `fix_counts.js` now also asserts the **boss bar** and the
  **action bar** on every count 1…8, not only their texts.

## 1.2.1 — polish release

Two requested gameplay refinements, verified on a live Paper 1.21.1-128 server. No existing system was
rewritten; the arena, cloning, mace flight, smash rule, round loop and cleanup are untouched.

### Added

* **Clones now mirror crouching.** A sneaking owner's clone sneaks, stands up when they do, and keeps
  up through rapid toggling. It is sent as the same synched-entity-data a vanilla client uses for its
  own player — entity data key `0` (`DATA_SHARED_FLAGS_ID`) with bit `0x02` and key `6`
  (`DATA_POSE`) with `Pose.CROUCHING` (5) / `Pose.STANDING` (0) — in a single
  `ClientboundSetEntityDataPacket`, only when the state changes. Purely visual: the clone is a
  client-side fake entity, so it has no hitbox, collision, damage or player-state effect, and clone
  hit detection (swing ray-cast) is unchanged. New pure class `core/ClonePose` + 8 headless
  assertions (including 100 rapid toggles).
* **The swap is now an item.** Every living player who still owns their swap receives a
  **`CLONE SWAP`** (`ECHO_SHARD` by default, `swap.item-material` to change it) in hotbar slot 8,
  named and with lore explaining the right-click, when the ability becomes available. Right-clicking
  it calls the **existing** `SwapManager.requestSwap` — the same method `/swap` uses. It is removed
  the moment it is used, on elimination, on leave/disconnect and at match end. Because the item is
  recognised by its persistent-data tag rather than its material, a lookalike item can never swap;
  dropping and pickups are refused, and the grant is count-based so it cannot stack.

### Changed

* `/swap` is kept (admins, habits, older docs) but obeys **exactly the same one-use-per-match
  rule** — it is refused with the same message once the item has been used, and both paths share one
  entry point, so there are not two swap systems.
* `messages.yml` gains `item.swap.name`, `item.swap.lore` and `item.swap.drop-denied` (109 keys in
  total; dropping the swap now says "You cannot drop the swap - it belongs to the match." instead of
  the mace message).
* `plugin.yml`'s `version:` is now stamped from `build.sh`'s `VERSION` when the jar is packaged, so a
  stale literal can no longer make the plugin report the wrong version.
* The live suites turn the bot with a rotation that is actually transmitted and drop the attacker onto
  the victim with several swings during the fall (`tools/live/lib.js`). `mineflayer`'s
  `lookAt(point, true)` marks the rotation as sent without sending it, which made server-side ray-casts
  (mirror hits) fail at random — a test artifact, not a plugin bug, but it had been hiding the real
  evidence.

### Fixed

* **Rendered clones drifted away from their mirror (found while chasing a flaky live check).** On
  1.21.x the only position packet a fake player can use is the *relative* move packet, and the code
  advanced the "last sent" reference only when the entity was spawned. Every packet therefore
  carried the total offset since the spawn, and the client added each delta to what it already had:
  the rendered clone ran away from the true mirror as soon as its owner moved (measured live: the
  clone was **21 blocks off after a 4-block walk**, and it kept growing). The reference position and
  angles now advance with every packet. Server-side mirroring, hit detection and swap were never
  affected — this was a rendering bug — and the new check in `fix_polish.js` walks a player and
  asserts the rendered clone stays on `Q = 2C − P` (error 0.00).
* **Crouch mirroring was impossible on 1.21.1 at first.** `Entity.DATA_SHARED_FLAGS_ID` and
  `Entity.DATA_POSE` are `protected`, so `Class#getField` failed (and `getField` never sees them);
  the lookup now walks declared fields up the hierarchy. `SynchedEntityData$DataValue` is a record
  whose 1.21.1 constructor is `(int id, EntityDataSerializer, T)`, not the accessor-based shape of
  later builds, which made every construction attempt fail with
  `IllegalArgumentException: argument type mismatch`. The value is now built from the constructor's
  own parameter types, so it works on either shape, and if neither exists crouch mirroring degrades
  to one warning instead of an exception.

### Tests and docs

* Headless suite: **222 assertions, 0 failures** (`clone crouch pose` 8, `configuration validation`
  now 23).
* Live release run on the shipped 1.2.1 jar: **115/115** checks — new `fix_polish.js` (26: crouch
  transitions, 10 rapid toggles, mirror intact, no cross-talk, crouch across a round change, swap item
  by right-click, consumption, second click inert, `/swap` refusal, drop refusal, elimination, match
  end) and new `fix_swap_lifecycle.js` (9: one item per living player, left-click inert, other slots
  inert, mid-round disconnect, no duplication on rejoin, out-of-match refusal, no item after
  `/mr stop`), plus a full re-run of the 1.2.0 suites (80: wind charge 13, smash rule 14, consecutive
  matches 13, preservation 19, death vectors 7, skin 7, blast 7).
* **Honest limitation:** the crouch is proven on the **wire** (a second client receives
  `flags=2` + `pose=5`), not by a human watching the crouched model; no vanilla client was available
  to eyeball it. Skin fidelity and all other visuals remain uninspected by a human.
* Reproducible build: `MaceRoulette-1.2.1.jar`, 54 classes, 153,078 bytes,
  SHA-256 `84eee94e4e2acdfaf7fa82a6dcc5d8ba14a06fbede4c82edc254bc9cc674caf4`.
* `docs/TESTING.md` §5.7 + §6.13–§6.14, `docs/FINAL_REPORT.md`, `docs/ARCHITECTURE.md` (new "Clone
  pose" section), `docs/CONFIGURATION.md`, `docs/SETUP.md`, `README.md` and `tools/live/README.md`
  updated.

## 1.2.0 — bugfix release

Three live-behaviour defects found while playing on a real Paper 1.21.1-128 server.

### Fixed

* **The wind charge could not be thrown.** The interaction listener cancelled every block
  interaction to protect the arena. Paper answers a cancelled interaction with
  `InteractionResult.FAIL`, and `FAIL` (unlike `PASS`) suppresses vanilla's `useOn → PASS → use()`
  fallback chain — which is exactly how a wind charge is thrown when the player clicks a block
  (the throw arrives as a follow-up `USE_ITEM` packet, not from the block interaction itself).
  The assassin's interaction during `ATTACK` is now left completely untouched; everyone else is
  still cancelled as before, so arena protection and every state check are intact.
  Live: `fix_wind.js` **13/13** — the charge launches, has real knockback, is consumed, cannot be
  duplicated, and the mace is retained.
* **Any mace hit eliminated the target.** The rule is *a living opponent may only be eliminated by a
  genuine mace smash*. The decision now lives in a pure, unit-tested `CombatRules` class: the
  attacker must be the assassin, in `ATTACK`, with an unspent attempt and a mace in hand; the victim
  a living opponent; the cause a direct melee hit; and the hit must be a real smash — the server's
  `minecraft:mace_smash` damage type when available (1.21.2+), otherwise vanilla's own predicate on
  server-tracked state (`fallDistance > 1.5` and not elytra-flying). Damage *magnitude* is never
  used as evidence. A refused hit is cancelled with feedback and costs nothing.
  Live: `fix_combat.js` **14/14**, and two consecutive matches won with smashes only
  (`fix_match.js` **13/13**).
* **Clone skin property copy hardened (fidelity still unverified).** The fake player profile now
  copies every profile property from the real player explicitly and logs what it found
  (`skin for X: custom (N profile properties, textures=yes)` / `default (no textures property …)`).
  Live: `fix_skin.js` **7/7** — a synthetic `textures` property reaches the clone's own profile under
  its own UUID on the wire, skinless players report `default` without an error, and the mirror is
  untouched. **Skin fidelity needs a human on an online-mode server**: the test server is
  offline-mode and has no skin textures at all.

### Fixed after the first "green" run — event priority

* **The smash rule could stop working after a server restart.** `onDamageByEntity` (decides the
  smash) and `onDamage` (protects participants by cancelling melee damage) were both at
  `EventPriority.HIGH`. Bukkit does not define the order of two handlers at the same priority — it
  follows the JVM's method-scan order — and it differed between two server starts: the same jar
  scored 14/14 in one process and 11/14 in the next, with every smash silently cancelled. The
  protection handler now runs at `HIGHEST`, so "decide first, protect second" is explicit and
  deterministic. Proven by running the combat suite in **three separate server JVMs** (14/14 each).

### Hardened (no behaviour change intended)

* Environmental damage is cancelled for the whole match, including the inter-round shrink; falling
  off the arena is handled by the void check, not by damage.
* `causeOf` maps only `PROJECTILE` to the projectile cause — magic (and every other environmental
  cause) can never eliminate anyone.
* `combat.allow-foreign-damage` now only softens `ENTITY_ATTACK` from outside the match and can never
  be lethal.

### Tests and docs

* Headless suite: **209 assertions, 0 failures** (new `combat rules` group: 27 assertions).
* Live re-run on the shipped jar: **108/108** checks across seven suites and **three separate
  server processes** (wind charge 13, smash-only elimination 14 ×3 JVMs, consecutive full matches 13,
  collateral-regression preservation 19, death vectors 7, smash-explosion bystander 7, skin plumbing
  7) on Paper 1.21.1-128 with 4 protocol clients each.
* `docs/TESTING.md`: new §5.6 with the per-suite evidence, §6.9–§6.11 with the root cause of each
  fix, and an expanded "not covered" list. `docs/ARCHITECTURE.md`, `docs/CONFIGURATION.md`,
  `docs/FINAL_REPORT.md`, `README.md` and `docs/SETUP.md` updated to match.
* Regression suites are now **in the repository** under `tools/live/` (with the throw-away
  diagnostic plugin used for server-side evidence), so the live evidence can be reproduced.
* Reproducible build: `MaceRoulette-1.2.0.jar`, 53 classes, 147,722 bytes,
  SHA-256 `a0486341fbe1277e4911498bb37043b5288bc02281376bc6551785b31678b44c`.

## 1.1.0

* New admin command `/maceroulette forcestart` (alias `/mr fs`): starts a match with as few as two
  players, ignoring the normal minimum, behind `maceroulette.admin` and a config flag. Plain
  `start` keeps honouring the minimum.
* The version banner now reads the real plugin version instead of a hard-coded string.
* A refused start no longer empties the queue.

## 1.0.0

* First complete release: mirrored clones (`Q = 2C − P`), one assassin per round, a flying mace,
  exactly one attempt, shrinking circular arena, generated lobby and arena with full block
  restoration, `/swap`, configuration and message catalogue, 4–8 players, spectating and cleanup.
