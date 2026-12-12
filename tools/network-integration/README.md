# Isolated live Minecraft network acceptance harness

This is an actual staged three-process Minecraft test: one Citizens-enabled Hub Paper server, one dedicated backend Paper process hosting multiple match runtimes, and one Velocity proxy. It starts real Paper/Velocity plugin jars and real offline-protocol Mineflayer clients, creates and binds a Citizens NPC, verifies genuine client positions in interaction range (using ordinary walking controls if needed), clicks it, observes reservation/transfer/backend join/admission, exercises a lobby return, and checks two running logical matches (4+8 clients) for separate managed worlds and a match-scoped block write. It then disconnects real match clients to exercise both match completions, cleanup and survivor returns to the Hub. It does **not** create one server per match.

The test-only `TestProbePlugin` runs only in the disposable servers and queries actual Bukkit/plugin state. It is not a mock and is not packaged into the release. `click_npc.js` uses Mineflayer 4.39.0 pinned by `package-lock.json`; when clients need to approach, it uses ordinary forward-walking controls with sprinting and jumping disabled. The disposable Hub's normal spawn point is set on the local terrain beside the first real player and Citizens NPC before the remaining clients connect, avoiding midair join-time spawn coordinates. The Hub world's respawn-radius game rule is set to zero and player collisions are disabled in the disposable test server, so later clients spawn beside the NPC without mutual pushes or server-side player positioning. The Paper probe only verifies observed same-world, grounded client positions and never teleports players. The runner checks Java 21 and Java 25 executables, pinned Paper 1.21.4 and Velocity 4.3.1 version labels, Citizens 2.0.37 metadata, and SHA-256 for all three external server/plugin runtime jars using a supplied `runtime-lock.json`.

## Required staged inputs

- Paper server jar from the exact reviewed 1.21.4 build.
- Velocity server jar from the exact reviewed 4.3.1 build.
- Citizens jar from the reviewed 2.0.37 release/source build compatible with Paper 1.21.4.
- Locally built `MaceRoulette-Frontend-1.2.5.jar`, `MaceRoulette-Backend-1.2.5.jar`, and `MaceRoulette-Velocity-1.3.1.jar`.
- JDK 21 (`java` and sibling `javac`), JDK 25, Node.js 22–26, npm, and the repository's bundled Paper API libraries. The acceptance client pins Mineflayer 4.39.0: Minecraft 1.21.4 uses nested entity-velocity vectors and its client-settings packet includes `particleStatus`. The earlier client stack decoded velocity through obsolete fields and omitted `particleStatus`; the live failure was a zero-length `ClientSettingsPacket` rejected by Velocity during reconfiguration. Regression tests exercise the nested velocity and complete settings fields.
- An independently prepared runtime lock containing the exact versions and SHA-256 digests for the Paper, Velocity, and Citizens jars. The runner refuses an absent/mismatched digest; it does not fetch an unpinned `latest` build.

## Exact pinned runtime inputs and acquisition

The CI acquisition script uses these immutable version/build coordinates, never a floating `latest` selector:

| Role | Exact runtime | Official source | Process Java |
|---|---|---|---:|
| Paper frontend and backend | Paper 1.21.4 build 232 | PaperMC Fill v3 build metadata and the API-provided `server:default` URL/checksum | 21 |
| Velocity proxy | Velocity 4.3.1 build 45 | PaperMC Fill v3 build metadata and the API-provided `server:default` URL/checksum | 25 |
| Citizens on frontend | Citizens 2.0.37 build 3714, Paper 1.21.4 `v1_21_R3` | Official Citizens Jenkins job build 3714, upstream source revision `0349b1ecb10aa8fe91fa502e9e5ba110eb85ad08` | 21 (host Paper process) |

`python3 tools/network-integration/acquire_runtime.py --output /tmp/mr-runtime` resolves and downloads only those pinned artifacts. It verifies the PaperMC-published SHA-256 values, validates the Citizens Jenkins build page/source revision and plugin metadata, and computes Citizens' SHA-256 locally because the pinned Jenkins build exposes no publisher SHA-256. It writes `runtime-lock.json` with source URLs, build IDs, versions, Java matrix, checksums, and provenance. Citizens is OSL-3.0; it is staged only for the disposable test and is not placed in the distributable package or Git. Paper and Velocity are also temporary integration inputs, not package members.

The runtime-lock format is:

```json
{
  "schema": 1,
  "artifacts": {
    "paper": {"version": "Paper 1.21.4 build …", "sha256": "<64 lowercase hex>"},
    "velocity": {"version": "Velocity 4.3.1 build …", "sha256": "<64 lowercase hex>"},
    "citizens": {"version": "Citizens 2.0.37 …", "sha256": "<64 lowercase hex>"}
  }
}
```

Derive each digest from the reviewed immutable upstream artifact/checksum and preserve the lock beside the test evidence. Paper and Velocity downloads are not checked into Git. No production address, credential, world, or server directory is accepted by the harness.

## Run

Build the project role jars first (`./build.sh`, then the pinned Velocity Maven build under Java 25). Run this from the repository root, pointing only to staged binaries and isolated temporary input files:

```sh
python3 tools/network-integration/run.py \
  --paper /staging/paper-1.21.4.jar \
  --velocity /staging/velocity-4.3.1.jar \
  --citizens /staging/Citizens-2.0.37.jar \
  --frontend-plugin dist/MaceRoulette-Frontend-1.2.5.jar \
  --backend-plugin dist/MaceRoulette-Backend-1.2.5.jar \
  --velocity-plugin dist/MaceRoulette-Velocity-1.3.1.jar \
  --runtime-lock /staging/runtime-lock.json \
  --java21 /path/to/jdk-21/bin/java \
  --java25 /path/to/jdk-25/bin/java
```

`--keep-workdir` retains the complete temporary worlds, generated 256-bit secret, server/client logs, and report below `/tmp/mr-network-acceptance-*` for diagnosis. Without it, those are removed after a sanitized `tools/network-integration/output/evidence.json` is written. The harness accepts the Mojang EULA only in its disposable server folders. It binds every Minecraft/control listener to loopback and shuts down every test process on exit.

The current runner's successful gates are specifically: actual Citizens NPC spawn and numeric-ID/UUID binding; real Mineflayer NPC interaction; correlated frontend → Velocity backend reservation → successful proxy connect → actual backend PlayerJoinEvent → backend admission; a real Back-to-Lobby transfer and re-entry; two simultaneously running matches on the same backend Paper process with 4 and 8 admitted clients; and a cross-world block-isolation check. It exits nonzero for a failed gate or unclean process shutdown.

The runner exercises disconnect elimination, full completion of both matches, and managed-world retirement. It requires each correlated request to traverse exactly one frontend entry, proxy reservation, backend reservation, connect, backend arrival, confirmed membership, and proxy admission stage. It verifies separate per-match runtime collaborators and tick tasks, clone ownership, real client UI-audience isolation, distinct managed worlds, and a scoped block write. For each retiring match it checks ordered runtime shutdown → successful zero-player evacuation → world destruction → registry retirement. It requires a verified snapshot restore for every admission, and confirms the first player's re-entry request occurs only after the first restore. After both original matches are fully retired and the backend is directly queried empty, four fresh real clients re-enter: three through actual Citizens NPC interactions and one through `/mr join`; the command is deliberately repeated and must be suppressed without a second admission. The new match is completed through real disconnect elimination and the cleanup/leak checks repeat. A final backend report directly queries allocator matches/reservations/memberships, runtime entries, loaded and on-disk managed worlds, ownership markers, and snapshot/partial-snapshot files; these must all be empty. The harness does **not yet** cover spectator Play Again, stale-ticket/failure injection, durable proxy/backend restart reconciliation, or crash-time snapshot/world recovery. A successful run establishes only the listed disposable staging acceptance gates; it is not a production deployment claim. Local validation must use the pinned toolchain and staged runtime artifacts described above.
