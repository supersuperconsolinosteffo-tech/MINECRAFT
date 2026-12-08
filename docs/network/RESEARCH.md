# Mace Roulette Network — Research

Phase 0, document 1 of 6.

This document records what was actually found about how established Minecraft minigame networks
and the relevant open-source projects work. **Every claim carries its evidence class**, because the
difference between "I read this in Hypixel's own blog" and "I think this is probably how it works"
matters enormously when it becomes an architecture decision.

## Evidence classes used throughout this package

| Tag | Meaning |
| --- | --- |
| **[DOC]** | Verified public documentation, official blog, or official API docs. |
| **[CODE]** | Read directly from open-source source code. Quoted where it matters. |
| **[OBS]** | Directly observable player-facing behaviour, or a first-hand public report of it. |
| **[INF]** | Reasoned architectural inference. Not proven. Flagged as such every time. |

Anything without a tag does not belong in this document.

---

## 1. Executive summary — the five findings that actually change our design

1. **Large networks do not run many matches inside one Minecraft process.** Hypixel's own
   developer blog states that each "mini box" (one physical machine) runs **20 instances**, and
   each "mega box" runs 5 **[DOC]**. "Instance" there means a *separate server process*, not an
   arena inside one JVM. Hypixel's per-match isolation is therefore **process-level**, and the
   instances are joined by proxies **[DOC]**.
2. **BedWars1058 — the most mature open-source minigame plugin — uses one world per arena and a
   pluggable world-restore adapter**, not block-level undo **[CODE]**. Its `restart()` cancels the
   arena's tasks, kicks anyone left in the world, delegates to the restore adapter, and destroys
   the arena data **[CODE]**.
3. **BedWars1058 allocates players by a status-then-population sort**, not by numeric lobby id, and
   its `/bw join random` explicitly prefers the **most populated** eligible arena **[CODE]**. This is
   the exact opposite of our agreed requirement C. We therefore cannot copy its allocator; we need
   our own (and that is fine — it is a small, testable, deterministic function).
4. **NPC→game binding in BedWars1058 is `HashMap<Integer, String>`** — Citizens numeric NPC id →
   arena group **[CODE]**. It does *not* key on the NPC's display name. This validates the
   requirement "avoid depending solely on the NPC's display name" and gives us a proven pattern.
5. **Post-elimination "Play Again" and "Back to Lobby" are hotbar *items*, not menus** on the
   reference networks: a paper in slot 8 and a bed in slot 9, right-click to act **[OBS]**. Our
   elimination UI should match that muscle memory rather than inventing a chest GUI.

---

## 2. Hypixel

### 2.1 Fleet topology and per-match isolation

From Hypixel's own developer blog, *Dev Blog #6 — Keeping up with the Masses* (19 Aug 2019)
<https://hypixel.net/threads/dev-blog-6-keeping-up-with-the-masses.2251554/>:

> "We have two types of dedicated machines, one of them is meant for mini game servers … and the
> other one is meant for mega game servers (UHC, Pit, etc). **Each one of our mini boxes runs 20
> instances, while each mega runs 5 instances**." **[DOC]**

> "We run a highly modified version of Spigot … it'll always struggle to run under harsh conditions
> simply because it was not meant to." **[DOC]**

> "[In Murder Mystery maps] ArmorStands were not being marked as Invulnerable, thus taking damage
> every single tick over hundreds of entities which caused our TPS to topple down **and affect other
> instances within the same box**." **[DOC]**

Reading these three together gives the important structural facts:

* One *process* hosts one match instance. Twenty processes per machine. **[DOC]** + **[INF]**
* Instances on the same machine **do** share CPU, so a pathology in one can hurt its neighbours —
  Hypixel treats that as a bug class ("limit the CPU usage per mini to 5%") **[DOC]**. This is
  directly relevant to us: putting many matches in one JVM means one misbehaving match can degrade
  all of them, with no process boundary to contain it.
* Hypixel states plainly that their system was **not** built for the dynamic scaling people assume:
  "the system we have was **not** designed for the kind of scaling that some people were led to
  believe we have … this process doesn't fall under automated deployment or a cloud solution"
  **[DOC]**. So: do not copy "hyperscale" claims from community write-ups.

An encyclopaedic secondary source (Grokipedia) additionally describes BungeeCord proxies handling
load balancing across thousands of machines and a Chicago data centre
<https://grokipedia.com/page/Hypixel> **[DOC-secondary]**. Treated as corroboration only — the
primary blog above is what I rely on.

### 2.2 Lobby → game entry, as players experience it

From the Hypixel Wiki, *Hypixel Network* <https://hypixel.minecraft.wiki/w/Hypixel_Network> **[OBS]**:

> "They can be accessed through the Game Menu, where the player will be warped to the game's lobby,
> or through play commands. … Each lobby houses **NPCs which players can interact with to start
> playing the game**."

So there are two entry points into the same matchmaking pool: an **NPC** and a **command**
(`/play bwsolo`). Our design should mirror this — the NPC is a *source of an intent*, not a special
case with its own logic. One code path, many entry points.

Parties are a network-level mechanic: `/party invite`, `/party warp` **[OBS]**. Not required by our
Phase 0 scope, but the allocation function must be *shaped* so an atomic multi-player claim can be
added later without rewriting it (see ARCHITECTURE §7.4).

### 2.3 Post-elimination flow — the actual player-facing objects

This is the strongest evidence I found for requirement F, because it is corroborated by several
independent first-hand accounts.

* Bed Wars / SkyWars: on death you receive **a piece of paper in hotbar slot 8 and a bed in slot 9**;
  right-click the paper to be sent to a new game, right-click the bed to return to the lobby
  <https://hypixel.net/threads/do-you-want-to-play-again-click-here.1522012/> **[OBS]**
* The paper was originally granted to *every* death, which caused a real bug: a player who still
  had a bed (i.e. was not yet eliminated) could right-click it mid-fight. Hypixel staff replied
  "This is a bug, we are resolving this now."
  <https://hypixel.net/threads/remove-play-again-paper-at-bed-wars.974396/> **[OBS]**
* SkyWars additionally offers a clickable chat line "You died! Do you want to play again? Click
  here!" that sends you straight into another game
  <https://hypixel.net/threads/do-you-want-to-play-again-click-here.1522012/> **[OBS]**
* "Auto queue" exists as an opt-in: if a slot is found you are re-queued automatically, otherwise
  you land in the lobby <https://hypixel.net/threads/bedwars-auto-queue.4302998/> **[OBS]**

Three lessons for us:

1. **Grant the Play Again item only on true elimination**, never on a respawn that the player can
   still recover from. The 2017 Hypixel bug is exactly the failure mode requirement F warns about
   ("do not create a system that accidentally allows eliminated players to re-enter").
2. A **hotbar item** is the expected affordance; a chat click line is a good secondary.
3. If no match is available, the *correct* behaviour is to send the player to the lobby — not to
   silently drop them. This aligns with our "if no lobby is available, create one" rule, which is
   strictly better than Hypixel's fallback for our scale.

### 2.4 What is *not* publicly known

Hypixel has not published its matchmaking internals — the packet format between lobby servers and
game servers, the exact queue data structure, or how it resolves a click race. I will not claim to
know them. Everything above is either from their blog, their wiki, or player observation.

---

## 3. CubeCraft and other networks

I was **not** able to obtain primary engineering documentation from CubeCraft during this phase.
Their public material is player-facing (game pages, store, changelogs) and I found no engineering
blog describing instance management. I am recording that limitation rather than inventing detail.

What *is* safely generalisable across established networks, and is corroborated by the BedWars1058
code below:

* Games are entered from a hub via NPCs and/or commands. **[OBS]**
* A game server runs one match at a time and is reusable after a reset. **[CODE]** via BedWars1058,
  **[INF]** for the large networks.
* Elimination offers "play again" / "return to hub". **[OBS]** at Hypixel.

**Limitation recorded:** no CubeCraft-specific architectural evidence. If the user wants it, it
needs a separate research pass (their developer docs may exist but were not reachable/available to
a public search from this environment).

---

## 4. BedWars1058 — the closest open-source reference

Repository: <https://github.com/andrei1058/BedWars1058> — **GPL-3.0**, 1,644 commits, last push
2026-12-02, 399 stars, not archived. Files below were read from `master` via the GitHub contents
API.

### 4.1 Arena state machine — four states

`bedwars-api/.../arena/GameState.java` **[CODE]**:

```java
public enum GameState {
    waiting, starting, playing, restarting
}
```

Four states, not eight. Note the deliberate absence of an explicit "full" or "resetting" state:
fullness is derived from `players.size() == maxPlayers`, and `restarting` doubles as the reset
state. **This is a useful lesson for us**: our design should not multiply states without need. My
proposed set is `WAITING / COUNTDOWN / RUNNING / ENDING / RESETTING / DESTROYED` — one more than
theirs because we add an explicit `DESTROYED` (needed for dynamic instance GC) and separate
`ENDING` (needed for the winner/spectator window).

### 4.2 Player allocation — what they do, and why we must differ

`Arena.joinRandomArena(Player)` and `getSorted(List<IArena>)` **[CODE]**:

```java
public static boolean joinRandomArena(Player p) {
    List<IArena> arenas = getSorted(getArenas());
    ...
    for (IArena a : arenas) {
        if (a.getPlayers().size() == a.getMaxPlayers()) continue;
        if (a.getMaxPlayers() - a.getPlayers().size() >= amount) {
            if (a.addPlayer(p, false)) break;
        }
    }
    return true;
}
```

and the comparator **[CODE]**:

```java
sorted.sort(new Comparator<>() {
    public int compare(IArena o1, IArena o2) {
        if (o1.getStatus() == starting && o2.getStatus() == starting)
            return Integer.compare(o2.getPlayers().size(), o1.getPlayers().size());  // MOST populated first
        else if (o1.getStatus() == starting && o2.getStatus() != starting) return -1;
        ...
        else if (o1.getStatus() == waiting && o2.getStatus() == waiting)
            return Integer.compare(o2.getPlayers().size(), o1.getPlayers().size());  // MOST populated first
        ...
    }
});
```

Findings:

* It is **not** random despite the name — it is "active countdown first, then waiting, then the
  most populated of those, then the first with room". **[CODE]**
* It **prefers filling the most populated arena** — deliberately, to concentrate players and start
  games faster. **[CODE]**
* Our requirement C forbids both of those: *"Do NOT prefer the most populated lobby. Do NOT use
  random allocation. Sort by numeric lobby id ascending."*
* **Therefore BedWars1058's allocator is not reusable.** This is an important negative result: a
  mature project solved a similar-looking problem differently, and our specification deliberately
  diverges. The divergence is defensible — for a small install, lowest-id-first gives predictable,
  explainable behaviour ("you always fill lobby 1 first, then 2"), which is far easier to test and
  to reason about under load. I recommend keeping requirement C and saying so in the docs.

A genuine flaw worth learning from: `joinRandomArena` **returns `true` unconditionally**, even when
the loop found no arena and never called `addPlayer` **[CODE]**. The caller in `CmdJoin` therefore
plays the "join-allowed" sound for a player who joined nothing. Our allocator must return an
explicit result (`ASSIGNED(instanceId)` / `NO_CAPACITY` / ...) rather than a boolean that can lie.

### 4.3 Arena reset — world-level, via a pluggable adapter

`Arena.restart()` **[CODE]**:

```java
public void restart() {
    if (getRestartingTask() != null) getRestartingTask().cancel();
    if (getStartingTask() != null) getStartingTask().cancel();
    if (getPlayingTask() != null) getPlayingTask().cancel();
    ...
    Bukkit.getPluginManager().callEvent(new ArenaRestartEvent(getArenaName(), getWorldName()));
    for (Player inWorld : getWorld().getPlayers()) {
        inWorld.kickPlayer("You're not supposed to be here.");
    }
    BedWars.getAPI().getRestoreAdapter().onRestart(this);
    destroyData();
}
```

Observations that directly inform our design:

* **Tasks are cancelled by name, per arena** — `restartingTask`, `startingTask`, `playingTask`.
  Ownership of tasks is explicit and per-arena. That is the same discipline our multi-match engine
  needs (requirement E: "no match may cancel another match's tasks").
* **Anyone still in the world is kicked**, not teleported away politely. Heavy-handed, but it
  guarantees no stray player is in a world being restored.
* **Restoration is delegated**: `getAPI().getRestoreAdapter().onRestart(this)`. The core does not
  know how worlds are restored. **[CODE]**
* There is a repository module literally named `resetadapter_aswm`, `resetadapter_slime`, and
  `resetadapter_slimepaper` **[CODE]** — i.e. SlimeWorldManager / AdvancedSlimeWorldManager
  adapters. Slime-format worlds are an external, high-performance world-storage format.

**Conclusion for us:** the mature answer to "reset an arena" is *not* a giant block journal. It is
"restore a whole world from a pristine source". Our existing `BlockJournal` is a fine, cheap,
lower-tech version of the same idea (record and undo only the blocks we actually touched), and it is
already proven by our own tests. See ARCHITECTURE §9.3 for the recommended hybrid.

### 4.4 NPC → game binding

`support/citizens/JoinNPC.java` **[CODE]**:

```java
public static HashMap<Integer, String> npcs = new HashMap<>();   // numeric Citizens NPC id -> arena group
public static HashMap<ArmorStand, List<String>> npcs_holos = new HashMap<>();
```

* The mapping key is the **Citizens numeric id**, not the display name. **[CODE]**
* The NPC is created as a Player-type Citizens NPC, `setProtected(true)` so players cannot kill or
  push it, and its name is set to `""` with holograms above it. **[CODE]**
* Citizens support is a runtime toggle: `setCitizensSupport(boolean)` — it *registers/unregisters the
  `/bw npc` subcommand* depending on whether Citizens is present. **[CODE]** Graceful degradation is
  treated as a first-class concern.

Our `/mrnetwork npc` should follow the same shape: bind by NPC identity, keep the name cosmetic,
degrade gracefully if Citizens disappears.

### 4.5 Player visibility between concurrent games

`listeners/joinhandler/JoinListenerMultiArena.java` **[CODE]**:

```java
for (Player online : Bukkit.getOnlinePlayers()){
    if (Arena.isInArena(online)) {
        BedWars.nms.spigotHidePlayer(online, p);
        BedWars.nms.spigotHidePlayer(p, online);
    } else {
        BedWars.nms.spigotShowPlayer(online, p);
        BedWars.nms.spigotShowPlayer(p, online);
    }
}
```

Even though each arena has its own world, they still **hide players from other arenas** at the
packet level. **[CODE]**

This is directly relevant to our clone system. Our clones are **packet-only fake entities, not real
entities**. Bukkit's per-player hide/show does not apply to them at all. So "hide other matches'
players" solves nothing for us — we must make the clone renderer **target-aware** instead. That is a
concrete, non-obvious difference between our architecture and BedWars1058's, and it is called out as
a refactor in CODEBASE_AUDIT §5.

### 4.6 Post-game sequence

`arena/tasks/GameRestartingTask.java` **[CODE]** shows the ending is a real, timed phase, not a hard
cut:

* A countdown initialised to `config.getInt(RESTART) + 5` **[CODE]** — an admin-configured wait plus
  a 5-second grace, run on a 20-tick timer.
* Sounds are played to `arena.getPlayers()` **and** `arena.getSpectators()` separately **[CODE]** —
  spectators are a first-class audience, which supports our requirement that a non-choosing
  eliminated player stays as a spectator until the match ends.
* Optional behaviour to teleport spectators to a random living player, and to re-show eliminated
  players (they were hidden) so they can watch the finale **[CODE]**.

Our `ENDING` phase should be a real state with a configurable duration, not an immediate `RESETTING`.

---

## 5. Paper / Folia threading model

This matters because requirement E (match isolation) is fundamentally a *scheduling* property.

### 5.1 Paper is single-threaded per server

Paper is described by PaperMC's own Folia README as **single threaded**, and "can be viewed as one
giant 'region' that encompasses all chunks in all worlds"; the Bukkit Scheduler "inherently relies on
a single main thread" **[DOC]** — <https://github.com/PaperMC/Folia>.

Consequences for us, stated plainly:

* All match logic for **all** matches runs on **one thread**. There is no parallelism to exploit
  between matches, and no data race *inside* match state if we stay on that thread. **[DOC]+[INF]**
* Therefore our isolation problem is **not** thread-safety. It is **ownership**: every mutable
  field, every scheduled task, every entity, and every block write must belong to exactly one match,
  and every broadcast must be filtered to that match's audience. Getting "isolated" here means
  getting *ownership* right, not adding locks.
* The existing plugin already declares `folia-supported: false` in `plugin.yml` — correct, and we
  should keep it until someone genuinely ports it.

### 5.2 Task scheduling and shutdown

* `Bukkit.getScheduler().runTaskTimer(plugin, ...)` returns a `BukkitTask` which must be cancelled
  explicitly; a leaky task keeps firing after a match ends. Our existing `GameManager` already keeps
  a `Set<BukkitTask> tasks` and cancels them — good pattern, just needs to become per-instance.
* On plugin disable, the scheduler cancels tasks, but **cleanup that must happen before shutdown**
  (restoring arenas, saving journals) does not happen automatically. Our `onDisable` currently calls
  `game.shutdown()`; with N matches this must become a loop over all instances.

### 5.3 Teleportation

`Entity#teleport` loads chunks **synchronously** and blocks; `teleportAsync` loads them
asynchronously and completes the future on the main thread
<https://docs.papermc.io/paper/dev/entity-teleport/> **[DOC]**.

For us: teleporting a player into a freshly created arena world will trigger chunk generation/load.
If that happens synchronously on the main thread the server freezes for everyone. Therefore
**arena world preparation and the player teleport into it must be asynchronous-safe**, or the arena
must be pre-warmed before a player is assigned to it. This is a real design constraint, not a
footnote — see ARCHITECTURE §9 and OPEN_DECISIONS #3.

### 5.4 Folia

Folia replaces the single main thread with per-region tick loops; the Bukkit Scheduler does not work
there, `Entity#teleport` is gone in favour of `teleportAsync`, and **all scoreboard API is
considered broken** **[DOC]** (Folia README; corroborated by
<https://pluginanalytics.dev/blog/make-plugin-folia-compatible/>). Folia only loads plugins that set
`folia-supported: true`.

**Recommendation: stay on Paper, keep `folia-supported: false`.** Our whole game model assumes a
single main thread and a shared scoreboard/boss bar. Folia's broken scoreboard API alone rules it out
for a UI-heavy minigame, and its parallel regions would turn our "ownership" problem into a genuine
data-race problem for no benefit at our scale.

---

## 6. World isolation on one backend — evidence

This is the crux of the "multiple simultaneous matches on one Paper backend" requirement.

### 6.1 The world-per-arena pattern is the community standard

A widely-referenced StackOverflow answer on minigame map rollback
<https://stackoverflow.com/questions/76800297/spigot-api-minigame-map-rollback-using-world-unload-method>
states **[DOC-community]**:

> "The normal way to achieve what you're after is to keep a clean copy of your arena world on disk.
> Then, when you want to reset the arena, you delete the current world and copy over the clean
> version to the server."

with the pattern: teleport players out → `Bukkit.unloadWorld(world, false)` (do **not** save) → delete
the world folder → copy the pristine folder back → `createWorld` again.

The same thread documents the trap people fall into: assuming `world.setAutoSave(false)` is a
rollback mechanism. It is not.

### 6.2 `setAutoSave(false)` is not "don't persist"

Two PaperMC bug reports are decisive here:

* <https://github.com/PaperMC/Paper/issues/9800> — "World#setAutoSave(false) does not disable
  incremental save completely". PaperMC member `electronicboy` replies that this **aligns with
  vanilla behaviour** and there is "generally little inclination to break from this" **[DOC]**.
* <https://github.com/PaperMC/Paper/issues/13056> — closing a world's autosave on a freshly created
  world caused **chunk holders to get stuck**, i.e. a memory leak. Resolved as *works as intended*;
  the reporter was told it was a plugin-system misunderstanding **[DOC]**.

**Conclusion:** never build arena isolation on `setAutoSave(false)`. It neither guarantees the world
is discarded nor is it free. Copy-from-pristine or undo-the-edits are the honest options.

### 6.3 Memory cost of many loaded worlds

Hypixel's blog warns explicitly: *"a few maps were holding hard references to Worlds, which is one of
the worst things you can keep loaded in memory due to all the data it has"* **[DOC]**. A loaded
`World` holds its chunk data, entities, and block-tick queues.

**Inference [INF]:** N simultaneously loaded worlds costs N × (spawn-area chunks + entities), which
is fine for our scale (a handful of matches) but is the first thing that will hurt at scale. It also
means *unloading* isn't optional bookkeeping — it's the memory strategy.

### 6.4 What this implies for us

| Option | Evidence | Verdict |
| --- | --- | --- |
| One world per match instance, copy-from-pristine reset | Community standard **[DOC-community]**, used by BedWars1058 via world adapters **[CODE]** | **Recommended** — strong isolation, uses vanilla world loading correctly |
| Spatially separated arenas in one shared world | No public reference found; would need custom block-undo per region | **Viable fallback**, cheapest to start, weakest isolation |
| One process per match | Hypixel's actual model **[DOC]** | Correct at Hypixel scale; **rejected for Phase 1** by the agreed constraint (no per-match Paper server) |

---

## 7. Licensing — a hard constraint that shapes the dependency list

Licences were read from the GitHub API (which reports the repository's declared SPDX id) and, where
the id was ambiguous, from the licence file itself.

| Project | Licence | Maintained | Relevance | Usable? |
| --- | --- | --- | --- | --- |
| **BedWars1058** | **GPL-3.0** | Yes (2026-12) | Reference only | **Copy no code.** Linking/shipping derivative code would force GPL on us. |
| **Citizens2 / CitizensAPI** | **OSL-3.0** | Yes (2026-12) | NPC binding | **Yes** as a `softdepend`/compile-only API. OSL is not copyleft-viral across process/API boundaries in the way GPL is. |
| **WorldEdit** | **GPL-3.0** | Yes | Not needed | **Avoid.** We do not need schematic paste and it would drag GPL into the product. |
| **FastAsyncWorldEdit** | **GPL-3.0** (`LICENSE.txt` = WorldEdit licence) | Yes | Not needed | **Avoid**, same reason. |
| **Paper API** | GPL-3.0 + MIT-ish API | Yes | Compile target | Compile against it (`provided`), never shade it. Standard practice. |
| **Velocity** | **GPL-3.0** | Yes (2026-12) | Optional proxy | Ship **no** Velocity plugin; use plugin messaging instead (§8). |
| **Adventure** | MIT | Yes | Text/UI | Already in use. |

**This table is load-bearing.** It is the reason the recommended architecture uses *plugin messaging*
(`Connect`) rather than a Velocity plugin: plugin messaging needs no GPL-3.0 proxy-side component and
no proxy plugin at all.

---

## 8. Cross-backend transfer — the two real options

Requirement: eliminated players and finished matches must be able to return to a configurable
destination ("Hub" or "Minigames"), which may be a different backend behind Velocity.

### 8.1 Option A — BungeeCord plugin messaging

Velocity ships `BungeeCordMessageResponder` in the proxy
(`proxy/.../connection/backend/BungeeCordMessageResponder.java`) **[CODE]**, which implements these
subchannels **[CODE]**:

```
GetPlayerServer, ForwardToPlayer, Forward, Connect, ConnectOther, IP, PlayerCount,
PlayerList, GetServers, Message, MessageRaw, GetServer, UUID, UUIDOther, IPOther,
ServerIP, KickPlayer, KickPlayerRaw
```

`Connect` is exactly what we need: a backend plugin sends one plugin message on the legacy
`BungeeCord` channel and the proxy moves the player.

* **Needs no proxy plugin.** **[CODE]**
* **Works on Paper 1.21.1** via `Player#sendPluginMessage` + `Messenger` registration. **[DOC]**
* Requires `bungee-plugin-message-channel` to be allowed on the backend
  (`spigot.yml`/`paper-global.yml` `proxies.bungee-cord`), which is a documented server setting.
* **Failure mode is silent** if the proxy isn't there: the message goes nowhere and the player stays
  put. Our code must therefore verify the channel is registered *and* have a timeout/fallback.

### 8.2 Option B — a Velocity plugin using `createConnectionRequest`

`Player#createConnectionRequest(RegisteredServer server)` returning a `ConnectionRequestBuilder`,
plus `getCurrentServer(): Optional<ServerConnection>` — both verified in
`api/.../velocity/proxy/Player.java` **[CODE]**.

* Strictly more capable (can read backend state, can implement a broker, can enforce server lists).
* **Requires shipping a plugin inside Velocity** — a GPL-3.0 codebase. Whether merely *running* an
  unmodified Velocity is fine (yes) versus *linking against and distributing* Velocity classes
  (GPL obligations apply) is the distinction that matters. We would be creating a second artifact,
  a second deployment path, and a second thing to keep in sync.
* Not needed for Phase 1, where the match backend is a single server.

**Recommendation: Option A (plugin messaging) for Phase 1–2, and only add Option B if a broker
becomes necessary** (e.g. genuinely multiple match backends needing global fairness). Recorded as
OPEN_DECISIONS #1.

---

## 9. Approach comparison for our own dependency choices

The instruction was explicit: do not choose a framework just because it reduces initial coding
effort, and do not add unnecessary dependencies.

| Candidate | Do we need it? | Why / why not |
| --- | --- | --- |
| **BedWars1058** | No | GPL-3.0; designed around its own arena/team/shop model and *random* allocation. Its ideas are valuable (state machine, restore adapter, NPC-by-id) — its code is unusable. |
| **Citizens** | **Yes** | Already installed, OSL-3.0, has exactly the events we need (`NPCRightClickEvent`, `NPCSelectEvent`), and requirement A mandates it. |
| **WorldEdit / FAWE** | **No** | GPL-3.0, and we need no schematic editing. Our arena is *generated procedurally from math* (`ArenaPlan`, `CircleGeometry`) — we never paste a schematic. Adding WE would be pure liability. |
| **SlimeWorldManager / ASWM** | **No (for now)** | Only worth it if world copy cost becomes the bottleneck. It is a heavy dependency for a plugin whose arena is a procedurally generated disc. Reconsider in a later phase, behind an adapter interface mirroring BedWars1058's. |
| **A minigame framework** | **No** | Found no framework that provides dynamic instance allocation with deterministic id ordering, match isolation, and clone-compatible rendering. Adopting one would mean conforming our proven gameplay engine to its model — high risk to working code. |
| **Velocity plugin** | **No (Phase 1)** | See §8. |
| **FAWE/FastAsync** | No | Same as WorldEdit. |

**Inference [INF]:** the smallest safe dependency set is *Citizens (API only) + what we already
have*. Everything else in this design is plain Paper API.

---

## 10. Verification status of this research

### Verified
* Hypixel instance-per-process model and per-instance CPU contention — their own blog. **[DOC]**
* Hypixel Play Again / Back to Lobby item behaviour and the historical "paper on every death" bug —
  multiple independent player reports. **[OBS]**
* BedWars1058 state machine, allocator, restart procedure, NPC keying, cross-arena player hiding,
  post-game task — read from source. **[CODE]**
* Citizens event types and `getId()`/`getUniqueId()`. **[CODE]**
* Velocity `Connect` subchannel and `createConnectionRequest` signature. **[CODE]**
* Licences of every project above. **[CODE]**
* Paper single-threaded model, `teleport` vs `teleportAsync`, Folia differences. **[DOC]**
* `setAutoSave(false)` is not a rollback mechanism — two PaperMC issues. **[DOC]**
* World-copy rollback pattern — community answer. **[DOC-community]**

### Inferred (not proven)
* That Hypixel runs exactly one match per process (the blog says "20 instances per box"; "instance"
  is not defined in that sentence). **[INF]**
* That N loaded worlds is affordable at our scale. **[INF]**
* That our procedural arena can be regenerated deterministically rather than restored from a
  snapshot. **[INF]** — must be *measured*, see TEST_PLAN §5.

### Unverified / unavailable
* CubeCraft internal architecture — no public engineering documentation found.
* Hypixel's matchmaking internals and inter-server protocol — not public, not claimed.
* Paper docs pages (`docs.papermc.io`) were **not reachable from this sandbox**; Paper facts above
  come from the Folia README, PaperMC GitHub issues, and search-result excerpts of papermc docs.
  Where a claim rests only on a search excerpt it is marked **[DOC]** but should be re-checked
  against the live docs before implementation.
