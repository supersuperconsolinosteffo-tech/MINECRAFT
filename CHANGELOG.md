# Changelog

All notable changes to Mace Roulette. The plugin targets Paper 1.21.1+ / Java 21.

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
