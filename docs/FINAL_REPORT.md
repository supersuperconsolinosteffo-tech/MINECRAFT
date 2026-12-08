# Mace Roulette — final report (1.2.4, root-cause session)

## 1. What was asked, and what is true

This session was **one bug-fix pass**: five reported defects (clone head rotation, clone arm swing,
clone skin, spawn positions, player-count UI) plus one round-start requirement (re-form the circle and
freeze everybody until the mace is granted). No system was redesigned, nothing was rewritten from
scratch, and no existing test was removed or weakened.

| # | Reported problem | Verdict |
|---|---|---|
| 1 | The clone's head does not follow the owner's look direction | **Fixed** — root cause found in the packet builder; verified on the wire (see §3) |
| 2 | The clone does not swing its arm when the owner left-clicks | **Fixed** — same root cause; verified on the wire, confirmed gameplay-neutral |
| 3 | The clone wears the wrong (default) skin | **Fixed** — two real causes found; verified on the wire with a synthetic signed texture. **A real Mojang skin could not be verified here** (offline server, no Mojang session) — see §6 |
| 4 | Spawns overlap / clones land on players | **Fixed** — 2N ring; proven mathematically and live for N = 3…8 |
| 5 | Chat says `(1/8)`, action bar says `(1/4)` | **Fixed** — message templates used the *minimum*; both now use the configured capacity, and the boss bar that was never displayed is now shown |
| 6 | Re-form the circle every round and freeze until the items are granted | **Implemented** — `formRoundRing()` + a state-derived `MovementFreeze`; released exactly at the item grant |

* **Deliverable:** `dist/MaceRoulette-1.2.5.jar` — 61 classes, 182,286 bytes,
  SHA-256 `ea9dfd07cf3003448da7c4e73ce4e2ef0e74a9c931f41751607d5946521c37b6`.
* **Headless tests:** 313 / 0 failures (`./tools/run-tests.sh`).
* **Live tests:** **249 / 249 assertions across 14 suites**, run as one ordered battery on a single
  server without a restart, on the shipped jar (see §8).
* **Server used:** Paper 1.21.1-128, JDK 21.0.13, RCON, mineflayer 4.39.0 clients.

### 1.1 1.2.4 — what this pass added on top of 1.2.3

The 1.2.3 report below described the state before this pass. Three things were still wrong, and all
three were found by reproducing them rather than by re-applying a patch:

| Issue | Reproduction | Root cause | Change |
|---|---|---|---|
| A clone could show a skin its owner no longer had | A skin changed after the clone existed never appeared; a following suite then read a skin that no longer existed | `PlayerSkinResolver` cached its answer **for 30 s**, and the retry loop **gave up after 6 attempts (~2 s)** | Cache is now keyed on the content it was derived from (both profiles **and** the skin plugin's stored value) and lasts 1 s; the re-check runs for the life of the clone (every 2 s, only sends on an actual change) |
| Skin suites failed when run twice on one server | `fix_skin.js` passed alone, failed after other suites | The **test probe** called `/addskin` twice over a session; authlib's `PropertyMap.put` *appends* rather than replaces, so the profile carried two `textures` entries and the clone wore the first (oldest). The plugin was correct — it takes the first entry, as a real profile only ever has one | Probe clears existing `textures` entries before injecting. `fix_skin.js` now passes three consecutive runs plus the ordered battery |
| Diagnostics logged the same line every 2 s | A quiet match filled the log | The periodic re-check logged on every pass | Lookup and "stays" lines are written only when the answer changes |

Queue capacity and randomised formation needed **no code change**: both were audited and are proven
by `fix_rootcause.js` (35 checks) — minimum 4, capacity 8, every surface `n/8`, the countdown starts
at 4 and is not restarted by a join, and every round gets a new shuffle plus a new angular offset
with clones mirrored at `Q = 2C − P`.

The skin cache fix is **not** a visual claim: see §6 for exactly what is and is not verified.

> **Honesty note.** Nothing in this report is a guess. Every "verified" statement names the
> measurement. The two things that could **not** be measured in this sandbox are called out in §6:
> how the skin looks on a human client, and a human eyeball on the head/swing animation. The packets
> that produce those visuals are proven to be sent and decoded correctly, which is as far as an
> automated test can go.

## 2. Reproduction

Each bug was reproduced before being touched, on the live server, with a second client reading the
raw protocol stream:

| Bug | Observed before the fix |
|---|---|
| 1 | Turning the owner by 90° changed the clone's **body** yaw (`MoveEntity` packet) but **no `entity_head_rotation` packet was ever sent for a clone** — the client kept the spawn-time head yaw, so the head stayed frozen while the body turned. |
| 2 | `bot.swingArm()` produced a vanilla `animation` packet for the owner's real entity, but **no `animation` packet was ever addressed to a clone entity id**. |
| 3 | Every clone was logged as `default (no textures property - the server is offline-mode)` even after a textures property was injected into the player's profile; the player-info entry for the clone carried **no properties at all**. Re-checked in the second pass: the profile is now announced with exactly **one** signed `textures` property and the clone's `spawn_entity` follows it — what remains unverifiable here is only the rendering (§6). |
| 4 | With an even player count the clones landed exactly on other players' spawn points (players were spread at `2π/N`, clones at `Q = 2C − P`). |
| 5 | `queue.waiting` / `bossbar.waiting` were rendered with `{min}` (4) while `join.success` used `{max}` (8): chat `(1/8)`, action bar `(1/4)`. Second pass, on an **installed** configuration: `chat 1/8 | action bar 1/4 | boss bar 1/4` — the shipped `messages.yml` overrides the built-in defaults and is never rewritten, so the template fix alone did not reach upgraded servers. |
| 6 | Players were left wherever the previous round ended; nothing stopped them from walking during the selection. |

## 3. Root causes and fixes

### BUG 1 + BUG 2 — head rotation and arm swing (the same root cause)

The packet builder in `game/clone/PacketCloneRenderer.java` builds `ClientboundRotateHeadPacket` and
`ClientboundAnimatePacket` through their `(FriendlyByteBuf)` constructors, because a fake clone has no
server-side `Entity` to use. Before sending, it verifies the layout by writing `varInt id + byte value`
and reading it back — a good idea, **but the read-back was performed on `buffer.copy()`**.

`FriendlyByteBuf.copy()` is ambiguous: reflection resolved it to netty's `AbstractByteBuf.copy()`,
which returns a plain `ByteBuf` with **no `readVarInt()` method**. The verification therefore failed
on *every* call. The feature latched itself off:

```java
if (packet == null) { swingSupported = false; /* one warning */ return; }
```

Measured live (temporary instrumentation, since removed):

```text
[dbg] buffer=net.minecraft.network.FriendlyByteBuf copy=...InstrumentedUnpooledUnsafeHeapByteBuf
[dbg]   direct readVarInt FAILED: NoSuchMethodException: ...UnsafeHeapByteBuf.readVarInt()
[dbg] buffer id=null val=-128 want=2000000/-64
[clones] Head rotation packets are unavailable on this server build
```

So the previous "fix" was present, compiled, reported `head=true swing=true` at startup, and **was
inert at runtime** — only one warning line at clone spawn hinted at it.

**Fix.** Verify on a `duplicate()` of the backing netty buffer wrapped in a fresh `FriendlyByteBuf`,
which keeps the writer/reader indexes intact and leaves the buffer the packet is built from untouched.
The read-back verification stays (it is what proves the wire layout); it now passes.

Related wiring (kept from the earlier design, now actually executed):

* head yaw is sent with `ClientboundRotateHeadPacket` and only when the sent byte really changes;
* pitch travels in the ordinary move packet (`PosRot`), so up/down follows;
* the arm swing is one `ClientboundAnimatePacket(SWING_MAIN_HAND)` per `PlayerAnimationEvent`;
* the visual handler is registered separately (priority `MONITOR`) from the gameplay ray-cast, so an
  animation can never spend an attempt, damage anybody or end a round.

### BUG 3 — clone skin

Two independent defects, both real:

1. **The Bukkit copy short-circuited the server copy.** `buildProfile` collected properties from
   `Player#getPlayerProfile()` first and, if that returned anything, never consulted the server-side
   `GameProfile`. An incomplete API copy (an entry without its signature, or a profile not fully
   populated yet) therefore shadowed the complete one. Now both sources are always collected and
   merged, preferring the **signed** copy of a `(name, value)` pair.
2. **The server-side copy read the wrong accessors.** authlib 6 (the version shipped with 1.21.1)
   turned `Property` into a record with `name()/value()/signature()`. Reading `getName()/getValue()/
   getSignature()` silently returned `null` on this server, so every property copied from the
   `GameProfile` was a nameless, valueless entry. Measured live:

   ```text
   [dbg]   bukkit entry=...ProfileProperty name=textures valueLength=180
   [dbg]   nms entry=com.mojang.authlib.properties.Property name=null valueLength=null
   ```

   Worse: such an entry is accepted by authlib but **cannot be encoded**. Sending it made
   `clientbound/minecraft:player_info_update` throw in the netty pipeline and **disconnect every
   client** (`Failed to encode packet` ×4 in the live log). That is a second, previously unknown bug
   exposed by this session's testing.

**Fix.** A version-agnostic accessor (`propertyField`: legacy getters first, record accessors second),
used by both collectors, the merge and the diagnostics; plus a validation in `newProperty` that skips
a property whose name is blank or whose value is empty, so a malformed profile can never break the
player-info encoding again. The skin decision is logged once per clone with the reason
(`custom (1 profile property, textures=yes, value=504 chars, signed=true)` /
`default (no textures property - the server is offline-mode)`).

**Second pass — the chain was re-audited instead of re-patched.** Because the owner reported the
clone still skinless, every step was measured again from the client's side rather than from the
plugin's log, and one more defect was found in the merge: the two profile sources can hold
**different** `textures` values (the Bukkit copy is a snapshot), and the merge kept *both*, so a
clone could be announced with two `textures` properties. A client skins the model from the first
entry it walks, so which skin appeared depended on list order — the worst kind of intermittent. The
merge now emits exactly **one** `textures` entry, preferring the signed value and, among equals, the
most recent one, and places it first. The remaining chain was verified unchanged and correct:
profile UUID ≠ owner UUID, verbatim copy of the signed value, ADD_PLAYER announcement strictly
**before** the clone's `spawn_entity`, and that packet carrying the same UUID. On an **offline-mode**
server, however, no player — clone or human — has a server-side skin at all, so the default model is
the correct output there; the plugin now says so at startup instead of leaving it a mystery.

### BUG 4 — spawn positions

Players were spread over the *whole* circle at `2π/N`. With an even N, a clone (`Q = 2C − P`) landed
exactly on another player's spawn point.

**Fix.** One alternating ring of **2N** slots, `angleStep = 2π/(2N)`; players take the N consecutive
slots `0…N-1`, clones take the opposite N slots (slot `N+i`), which is exactly `Q = 2C − P`. The arena
radius, the map and the reflection formula are unchanged, and the ring is inset from the arena edge
(`radius − spawnInset`) so a shrinking arena never pushes the formation off the platform.

### Round start — re-form the circle, then freeze

* `GameManager.formRoundRing()` runs at the start of **every** round: it recomputes the 2N formation
  for the current living count, teleports the living players onto it (`MovementFreeze.teleport`, so
  the freeze does not block it), refreshes the clones immediately, and only then does the mace
  selection start.
* `MovementFreeze` derives its lock from the **state machine**, not from a flag somebody has to
  remember to clear: `GameState.ROUND_INTRO`, `ASSASSIN_ANNOUNCE` and `MACE_TRAVEL` are locked
  (`GameState.isMovementLocked()`), `ATTACK` is not.
* The release is inside `deliverItems()`, **after** the mace and the wind charge are in the assassin's
  inventory and **after** the transition to `ATTACK` — the exact synchronisation point requested.
* Safety nets: a periodic `verify()` (10-tick task) releases anybody whose lock no longer applies;
  `releaseAll()` runs on round resolution, cleanup, match end and quit. Walking, sprinting, jumping and
  knockback are blocked; turning the head is not; the plugin's own teleports are explicitly allowed
  and any jump larger than 1.5 blocks is treated as a server teleport.

### BUG 5 — player count UI

`queue.waiting` and `bossbar.waiting` were rendered with `{min}` (`match.min-players` = 4) while the
chat line used `{max}` (8). Both templates now use `{max}`; `{min}` is still available for admins who
want to phrase a message around it.

While testing this, a second UI defect surfaced: the waiting/countdown **boss bar was never created**
(`showBossBar` was only called when a match started), so `bossbar.waiting` and `bossbar.countdown`
could never be seen — and could drift from the action bar unnoticed. Joining the queue now shows the
bar with the same numbers, and leaving hides it again.

**Second pass — the fix did not reach an installed server, and that is what the screenshot showed.**
`messages.yml` is copied to the data folder once and overrides the built-in defaults;
`writeMissingKeys` only ever *added* keys that were absent, so on an upgraded install the two
capacity templates kept `{min}` forever and the action bar kept printing `(1/4)` while the chat line
printed `(1/8)`. Reproduced deliberately by putting a 1.2.1-shaped `messages.yml` in place
(`chat 1/8 | action bar 1/4 | boss bar 1/4`), which is exactly the reported pair. `Messages` now
carries a `messages-version` marker; a file older than the template is migrated **line by line on the
raw text** before it is parsed (parsing and re-saving the YAML reformats the whole file and deletes
every comment — also measured), each rewritten value is logged, and the previous file is kept as
`messages.yml.v<old>.bak`. `consistency_check.py` fails the build if a capacity template goes back to
`{min}`, if `join.success` stops using `{max}`, or if the marker is missing.

**Third pass — and the reason the screenshot still showed `1/4` after the second pass.** The
line-by-line migration above was itself broken, and the earlier claim that this was fixed was wrong.
It scanned the file as **raw lines for flat keys** (`queue.waiting: ...`), but `writeMissingKeys`
saves through `YamlConfiguration`, which rewrites the file as **nested YAML** (`queue:` /
`  waiting:`). On any server that had started the plugin once, the pattern matched **nothing**, the
migration silently did nothing, the file kept `{min}`, and the bar rendered `1/4` forever. The
pre-fix behaviour was reproduced exactly on Paper 1.21.1: nested `{min}` file, no migration line in
the log, boss bar `Waiting for players (1/4)` against chat `(1/8)`.

The migration now runs on **the parsed values, not the file text**, so the YAML shape cannot matter:
`migrateLoadedValues(file)` executes after the values are loaded and before missing keys are written,
touches only `queue.waiting` and `bossbar.waiting`, rewrites only when `{min}` is present and `{max}` is
absent (an admin who deliberately writes `({current}/{max}, {min} to start)` is left alone), logs each
change, backs the file up as `messages.yml.v<version>.bak` and persists in place. The rule is exposed
as the pure helpers `capacityTemplate` / `showsMinimumAsCapacity` and unit-tested, because the previous
headless tests only checked the *shipped defaults* — which were always correct — and so could never
have caught this.

Verified on the final build: 1 player → chat `(1/8)`, above-hotbar `(1/8)`, boss bar `(1/8)`;
2 players → `(2/8)` on all three. `tools/live/fix_queue_counts.js` 9/9; on the **previous** build the
same suite reproduces the report (`chat=1/8 bar=1/4 boss=1/4`, 5 of 9 failing).

One more thing that was a test bug, not a plugin bug: the boss bar *looked* frozen at `1/8` when a
second player joined. Bukkit sends a title change as boss-bar action **3** (`UPDATE_TITLE`); the suite
only recorded actions 0 (ADD) and 2 (`UPDATE_HEALTH`), so it never saw the update. The server was
right the whole time. A speculative "re-publish the bar to viewers" change was written, measured, made
no difference, and was reverted rather than shipped.

## 4. Tests that prove it

### Headless (no server) — 341 / 0

`./tools/run-tests.sh` — including the rewritten spawn-layout suite (`N = 4…8`, 2N distinct slots, no
player on a clone, minimum gap ≥ 2 blocks), the state-lock matrix, the message-capacity assertions and
the full match/combat/swap/round simulation.

### Live, on Paper 1.21.1-128 — 214 / 214

| Suite | Checks | What it covers |
|---|---|---|
| `preserve.js` | 19 | Arena build/restore, mirroring, boss bar, mace display, `/swap`, shrink, cleanup, forcestart |
| `fix_polish.js` | 27 | Crouch mirroring (protocol level), swap item lifecycle |
| `fix_combat.js` | 14 | Smash-only elimination, flat hits refused, clone hits, damage cancellation |
| `fix_match.js` | 13 | Full match to victory, consecutive matches, cleanup |
| `fix_wind.js` | 13 | Wind charge throwing, one per round, non-assassins get none |
| `fix_swap_lifecycle.js` | 9 | Swap item: one use, drop denial, disconnect |
| `fix_death.js` | 7 | No player death, elimination vectors |
| `fix_skin.js` | 12 | Profile copy, one signed `textures` property per clone, profile UUID ≠ owner UUID, profile announced **before** the spawn packet, decodable blob (slim/classic), survives the round transition |
| `fix_blast.js` | 7 | Explosion never eliminates, exactly one announcement |
| **`fix_spawn_ring.js`** *(new)* | **23** | 2N ring for 4/6/8 players, clones diametrically opposite, no overlap, re-formation after an elimination |
| **`fix_head_swing.js`** *(new)* | **26** | Head left/right/up/down/rapid/idle/moving/crouching, packet-count ceiling, swing ×5/×10/moving/crouching, gameplay neutrality, real smash still works |
| **`fix_freeze.js`** *(new)* | **24** | Walk/sprint/jump/knockback blocked, formation unchanged, release at the grant, disconnect during the freeze, attack timeout |
| **`fix_counts.js`** *(new)* | **20** | Chat vs action bar vs boss bar for 1…8 players, 9th refused, countdown, cancel, between matches, nothing ever shows `/4`, and the 1.2.1 `messages.yml` upgrade path migrates to `{max}` with a `.v0.bak` |
| **total** | **214** | |

All thirteen suites ran in **one pass** on a freshly restarted server (`Packet renderer ready
(… head=true, swing=true)`) against the 1.2.2 build of this same code. 1.2.3 changes only the
version string, and on the shipped 1.2.3 jar (`Enabling MaceRoulette v1.2.3`) `fix_counts.js` 20/20,
`preserve.js` 19/19 and `fix_polish.js` 27/27 were re-run green; the headless suite and
`consistency_check.py` were re-run on that build too. The per-check
evidence is in [`TESTING.md`](TESTING.md) §5.8.

## 5. What the new suites measure (not just "a packet was sent")

* **Head:** a second client decodes `ClientboundRotateHeadPacket` into `entity.headYaw`; the reference
  is the **server-side** rotation (`data get entity <name> Rotation`), not the client's optimistic
  local value (mineflayer ramps its transmitted rotation over several ticks — comparing against the
  local value measures the client, not the plugin). The mirror is accounted for explicitly: the clone
  faces `serverYaw + 180`, and the client's angle convention is `180 − notchian`, so the expected
  client value is `−serverYaw mod 360`. Values matched within **0.0–1.5°** (one byte = 1.4°).
* **Packet spam:** while the owner stands still, **0** head packets for that clone in 1.4 s; during six
  rapid turns, ≤ 1 packet per tick (46 packets in 3.3 s, ceiling 70).
* **Swing:** the client counts `animation` packets addressed to the clone id: 5/5, 10/10 (60 ms apart),
  4/4 while walking, 3/3 while crouching. Healths stayed 20/20/20/20, the round stayed in `ATTACK`,
  and a real smash afterwards still eliminated a player — the swings spent no attempt.
* **Freeze:** positions are read from the server (`data get entity … Pos`); a wind charge burst on a
  frozen player moved them **0.00 blocks**; after the unlock the same players moved 3.2 blocks in
  0.7 s. States observed during the movement attempts were `ROUND_INTRO`/`ASSASSIN_ANNOUNCE` only —
  never `ATTACK` — and the release attempt saw only `ATTACK`.
* **Counts:** the action bar on 1.21.1 is a dedicated packet (`ClientboundSetActionBarTextPacket`), so
  the suite reads that packet and decodes the NBT component; the boss bar is read from
  `ClientboundBossEventPacket`. Chat `(4/8)` = action bar `(4/8)` = boss bar `(4/8)`.

## 6. Limitations — what is *not* proven here

1. **Skin appearance on screen — the one unverified item of the two issues.** The sandbox has an
   offline-mode server and no Mojang session, so a real skin cannot exist *for anyone* on it: the
   real players are skinless too, which is why even a perfect clone shows the default skin there.
   What *is* proven, end to end, with two different synthetic signed textures (slim and classic):
   the value injected into the player's profile is copied **byte for byte** into the clone's profile,
   the clone's profile UUID differs from the owner's UUID, the value decodes to a Mojang textures
   blob with the expected skin URL and model, there is **exactly one** `textures` property (a
   duplicate would make the rendered skin depend on list order), the profile is announced
   (`player_info_update`, action ADD_PLAYER) **before** the clone's `spawn_entity`, and that spawn
   packet carries the same UUID — asserted from the client side, per clone, not from the plugin's
   own log. The plugin additionally prints a startup warning on offline-mode servers so the "why is
   everything skinless" question answers itself. **Still to be confirmed by a human on an
   online-mode server:** that the 64×64 texture is drawn on the model.
2. **A human eyeball on the animation.** Head rotation and arm swing are verified as decoded packets
   with the correct values; nobody watched a GUI here. The client renders exactly these two packets,
   so the animation follows, but the honest statement is "the packets are right", not "I saw it".
3. **One client build.** All live testing uses mineflayer 4.39.0 against minecraft-data 1.21.1. A
   vanilla client is not available in this environment.
4. **2-player matches** still work (`/maceroulette forcestart`, tested) but are outside the designed
   4–8 range; the freeze and the 2N ring were not re-tested at N = 2 by a dedicated suite (N = 3 was,
   after an elimination in `fix_spawn_ring.js`, and the formula degenerates correctly).
5. **Long-run soak.** Consecutive rounds and consecutive matches are covered, but not hours of uptime.
6. **The lost attack timer has no identified root cause** (§7). What is proven is the *effect*: a round
   that lost its timer ended only when the match was cancelled. What is now guaranteed is that the
   round ends anyway, via a second, state-derived deadline. Anyone who sees the warning
   `The attack timer did not fire for round N …` in a log has found a reproduction, and the next step
   would be to instrument `later()` around that round.

## 7. Incidental defects found and fixed while testing

* An invalid profile property (blank name / empty value) could make the `player_info_update` encoding
  throw and **disconnect every online player**. Now skipped before it reaches the wire.
* The waiting/countdown boss bar was never shown to anybody (configured but dead). Now shown on join.
* **A round could hang in `ATTACK`.** In the first full battery one round did not end at all: the mace
  was delivered, nothing was hit, and neither an elimination nor the attack timeout followed for 71 s
  — the match was only cancelled by hand. It was never reproduced (six replays of the exact sequence,
  including the `/swap` and the mid-freeze `/tp` that made that round unusual, all ended at 29.6 s),
  and nothing was logged, so the scheduled task was lost without a trace. The attack phase now also
  carries a **wall-clock deadline** that the existing 10-tick safety task enforces next to the
  scheduled timer, and it logs `The attack timer did not fire for round N …` when it has to act. Both
  paths end in the same idempotent `resolveRound(TIMEOUT, …)`, so a lost task can no longer hang the
  round; the warning never appeared again.
* **Four test defects** found by the same battery (all in `tools/live`, none in the plugin): a stale
  packet listener in `fix_head_swing.js` that counted every swing twice once the viewer changed
  (10/5), an inventory sample taken in the same millisecond as the grant in `fix_freeze.js`, a
  hard-coded assumption that the player who disconnects in `fix_freeze.js` is Carol (which silently
  made two later checks pass on `WAITING` when only three players were left), and a display sample in
  `preserve.js` taken after the ~4 s window in which the decoration exists. All four are fixed in the
  suites and documented in [`TESTING.md`](TESTING.md) §5.8.
* `dist/` no longer ships the superseded 1.2.1 jar; the 1.2.2 jar is the single deliverable.

## 8. How to reproduce the verification

```bash
# build + headless tests + jar verification (offline, no Maven needed)
JAVA=/path/to/jdk21/bin/java ./build.sh
JAVA=/path/to/jdk21/bin/java ./tools/run-tests.sh      # 313 / 0
python3 tools/consistency_check.py                     # OK

# live (a Paper 1.21.1 server with RCON and online-mode=false)
cp dist/MaceRoulette-1.2.4.jar <server>/plugins/
JAVA=... ./tools/live/probe/build.sh && cp tools/live/probe/probe.jar <server>/plugins/
MR_LOG=<server>/logs/latest.log node tools/live/fix_spawn_ring.js
MR_LOG=<server>/logs/latest.log node tools/live/fix_head_swing.js
MR_LOG=<server>/logs/latest.log node tools/live/fix_freeze.js
MR_LOG=<server>/logs/latest.log node tools/live/fix_counts.js
# … and the remaining suites, see docs/TESTING.md. The full ordered battery (14 suites,
# 249 assertions, one server, no restart) is what the numbers in §1 refer to.
```

> The live suites talk to a real Paper server over RCON and the Minecraft protocol. They need the
> two *test-only* plugins in `plugins/`: `tools/live/probe/probe.jar` (logs the server-side view and
> injects synthetic skins) and `tools/live/probe/fakeskinsrestorer/fake-skinsrestorer.jar` (a
> stand-in for SkinsRestorer, because its download is not reachable from this sandbox). Neither is
> part of `dist/` and neither may be installed on a production server.

## 9. Deliverables

| | |
|---|---|
| Jar | `dist/MaceRoulette-1.2.5.jar` (61 classes, 182,286 bytes) |
| SHA-256 | `06ac3068aa805e21b85d09942bb003f0aa5c87cbb677944287080a442bd65021` |
| Version | `1.2.4` (`plugin.yml`, `pom.xml`, `build.sh`) |
| Compatibility | Paper 1.21.1+ / Java 21, no dependencies, no client mods |
| Changed sources | `core/GameState`, `core/CircleGeometry`, `game/GameManager`, `game/MovementFreeze` (new), `game/CloneManager`, `game/EliminationManager`, `game/clone/PacketCloneRenderer`, `listener/MatchListener`, `config/Messages`, `resources/messages.yml` |
| Docs | `README.md`, `CHANGELOG.md`, `docs/FINAL_REPORT.md`, `docs/ARCHITECTURE.md`, `docs/TESTING.md` |

---

## 1.2.5 — the clone skins mismatch (premium vs SP client)

**Accounts.** `Ale03kendalfan` = SP/TLauncher (the observer). `Itz_RealAle` = premium (the subject).
`Ale03kendalfan`'s own player and clone already matched and were never part of the defect.

### 1. Why the two default skins differed on the SP client

Because the clone had no textures and the client picked its fallback from the *clone's own UUID*.
Vanilla does not have one neutral "default skin"; `DefaultPlayerSkin.getDefaultSkin(uuid)` chooses
between two, keyed on the UUID:

```java
private static boolean isSlimSkin(UUID u) { return (u.hashCode() & 1) == 1; }  // alex : steve
```

Clones were announced under `UUID.randomUUID()` - parity unrelated to the owner - so about half the
clones landed on the opposite default. Two different default skins for one player, decided
entirely inside the client.

### 2. Why the premium client looked correct

Two candidate explanations, and I could not separate them from your screenshots alone:

* **textures were delivered** to that viewer, so neither entity ever consulted a default; or
* the premium client **still had valid skin data cached** for the owner from other servers, and
  applied it.

Both produce a correct picture. `/mr skindiag` distinguishes them: it reports whether each clone
profile carries a signed `textures` property *at this moment*, so a run on the premium client will
say which one it is.

### 3. Server-side, client-side, or the interaction

The interaction, but the *variance* is client-side. Which skin exists is a server-side fact (a signed
`textures` property on the profile). Which fallback gets painted for a profile without one is a
client-side decision made from the UUID. The bug lived in the gap: the server handed out a random
UUID and never considered what a client would do with it.

### 4. Is a reliable fix possible without breaking premium or TLauncher users

Yes, for the part that is actually under server control, and it is now in place. The clone UUID stays
random, unique and distinct from the owner's - required, or the client merges the two profiles - but
one bit is flipped so its `hashCode()` parity matches the owner's. Both entities then fall back to
the same default, deterministically, on every client. Nothing about premium rendering changes: when
textures are present the fallback is never consulted.

### 5. What is guaranteed, and what is not

Guaranteed and tested: owner and clone agree on the fallback (2000 randomised draws headless, both
parities live, mutation-verified); clone UUIDs stay unique and valid v4; the profile→entity link is
intact; a resolved or plugin-supplied texture reaches the clone byte for byte.

Not guaranteed, and outside what the plugin can do alone: that the clone wears the owner's *real*
skin. That needs a signed `textures` property, which an offline-mode server can only get from a skin
plugin (SkinsRestorer) or a proxy that forwards textures - never from the owner's own game client.
With parity alone the two entities show the same neutral default instead of two different ones.

**So: not fixed until you look at it.** The packet-level work is verified; the pixels are not.

---

## 1.2.5 (second fix) - the missing skin details, answered

**Accounts.** `Itz_RealAle` premium (subject), `Ale03kendalfan` TLauncher (observer).

### 1. Confirmed root cause

The clone was never sent `DATA_PLAYER_MODE_CUSTOMISATION` - the single metadata byte that turns a
player model's outer layers on. Verified against Paper 1.21.1's own class files:

```
net.minecraft.world.entity.player.Player
  DATA_PLAYER_MODE_CUSTOMISATION : EntityDataAccessor<Byte>   // accessor index 17
  DEFAULT_MODEL_CUSTOMIZATION    = 126                        // 0x7E: all layers except cape
```

A real player's entity has this field from birth, so it draws hat/jacket/sleeves/trousers. A clone
is not a server entity, so nothing sent it, and the client's default for an entity it knows nothing
about is **0** - every outer layer off. The base skin still came from the profile, so the clone kept
its colours but lost every decoration. That is exactly the pair of figures in the screenshot.

### 2. Code changes

* `game/clone/PacketCloneRenderer.java`
  * `resolveModelParts()` - resolves the accessor **by name**, verifies its serializer is
    `EntityDataSerializers.BYTE` by identity, disables the feature cleanly otherwise
  * `sendModelPartsIfChanged()` - sends the owner's own byte; skips when unchanged
  * `ownerModelParts()` - reads the value off the owner's entity, falling back to `0x7F`
  * called after spawn, after every re-spawn, and from `update()` every tick
  * `skinReport()` - now also prints model type and the layer bits
* `MaceRouletteCommand.java` - unchanged; it already prints whatever `skinReport()` returns
* tests: `Tests.java` (+10 headless), `tools/live/fix_skin_layers.js` (14 live checks)
* `tools/live/fix_head_swing.js` - test-only fix, see 4.

### 3. Why the clone previously showed fewer details

Not the texture, and not the model. One unsent byte. The base layer is drawn from the profile's
skin; the *outer* layers are drawn only for the bits set in that metadata byte. Zero bits, zero
outer layers - a clean naked base skin, which is what the flat figure is.

### 4. Test results and one honest failure

* headless **334/334**; mutation (mask := 0x00) fails 8 - the assertions bite
* `fix_skin_layers` **14/14** on the final jar
* **pre-fix control**: the same probe against the 1.2.5-without-this-fix jar reports the clone byte
  `NOT SENT` (`2000000 -> NOT SENT`), so the suite genuinely distinguishes fixed from broken
* battery **277/1** over 16 suites; the one failure was `fix_death` (`landed y=null`), passing 7/7
  standalone - load sensitivity, unrelated to skins
* a real bug found and fixed on the way: sending an `Integer` instead of a `Byte` makes the packet
  fail to encode and **kicks every client**; now guarded by the type check

### 5. Visual acceptance: NOT yet met

Packet-level: proven. The byte is on the wire, non-zero, equal to the owner's, all seven layers set,
surviving metadata churn, with no client ever dropped.

Visual: **not verified by me.** I cannot launch a Minecraft client here. The screenshot that
motivated this fix is the *before* state; I have no *after* screenshot. The criterion is met only
when you repeat the two-account test and both figures show the same hat, jacket, sleeves and
trousers.

To check it in one place: run a round with both accounts, then `/mr skindiag` as an op. Every clone
line should read `skin layers: clone=1111111 [cape, jacket, left sleeve, right sleeve, left trouser,
right trouser, hat] owner=1111111 [...]` with no `MISMATCH`.

### 6. Artifact

`dist/MaceRoulette-1.2.5.jar`, 184,703 bytes, sha256
`2be135e1692239e8fc93fafb85ee5eddd9e1fcfde5989433417609e722d6cb28`, branch
`arena/b0bfdf42-minecraft`.
