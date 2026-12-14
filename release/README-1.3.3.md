# Mace Roulette 1.3.3 — Owner installation

This archive contains the Mace Roulette **Paper plugin**, its shipped defaults, setup and reference documentation, and checksums. It does **not** contain a Minecraft/Paper server, a SkinRestorer JAR, a client, or Citizens. Install a normal Paper server separately.

## Requirements

- **Paper 1.21.4** and **Java 21**. Folia is not supported.
- Normal automatic matches require four to eight players. An administrator can force-start a selected arena with at least two real online queued players. Up to eight arena slots are supported.
- **Optional:** SkinRestorer **15.9.3 Paper plugin** for custom NPC skin lookup. Mace Roulette itself runs without it.
- Citizens is neither used nor required.

## Fresh installation

1. Install a normal Paper 1.21.4 server and run it with Java 21. Accept the Minecraft EULA for that server in the normal way.
2. Copy `MaceRoulette-1.3.3.jar` from this archive into the server's `plugins/` directory.
3. Optionally install the separate SkinRestorer 15.9.3 Paper plugin into `plugins/` if you want its skin lookup for the selector NPC. Do not install a Fabric build for Paper. No SkinRestorer binary is included here.
4. Start Paper. Mace Roulette creates its `plugins/MaceRoulette/config.yml` and `messages.yml` defaults on first startup. The copies in `defaults/` are reference copies; do not copy them over generated server data unless you intend to replace that configuration.
5. In game, set the central return destination with `/mr sethub`. This is separate from every arena's waiting lobby. This command records the executing player's exact current location and orientation.
6. Configure each arena you want to make available. Stand at the desired position in loaded worlds and run the following for slot 1:

   ```text
   /mr setcenter 1
   /mr setlobby 1
   /mr setup 1
   ```

   Repeat with slot IDs 2–8 only for additional arenas. Each slot has its own arena world/center and waiting world/location. Setup rejects incomplete locations, unloaded worlds, overlap with configured regions, and busy/resetting runtimes before it writes blocks. **Only explicitly configured and successfully generated slots become available.** Missing slots are never auto-created and coordinates are never inferred from another slot. Use `/mr arenas` to review readiness.
7. Optionally create the native selector NPC at your current exact position and facing:

   ```text
   /mr npc create Selector Notch
   ```

   The actual syntax is `/mr npc create [name] [skin-name-or-uuid]`; omitted values default to `MaceRoulette` and `Steve`. With SkinRestorer installed, a premium player name or UUID can be looked up; without it or when lookup is unavailable, the NPC uses a default skin. Remove it with `/mr npc remove`. The implementation renders a native player model with an `Interaction` hit target; it is not a Citizens NPC.
8. Test Quick Join with `/mr join`, or open the selector with `/mr menu`. The selector compass is placed in hotbar slot 1 (inventory index 0); right-click it to open the same selector. `/mr matches` reports runtime state.

Arena/admin setup commands require operator/admin permission `maceroulette.admin.setup`; player join/menu commands use `maceroulette.play`. See `docs/COMMANDS_PERMISSIONS.md` for the full permission table.

## Central hub and waiting areas

`/mr sethub` defines the central return point. `/mr setlobby <id>` defines the separate waiting point for that arena slot. With `lobby.build: true` and `lobby.build-central: false`, setup builds a compact journaled waiting pad per configured slot instead of a full plaza. Setup will not make an arena selectable if its waiting area is disabled or unavailable.

## Important validation limitation

The source build and 447 automated tests passed, but **real Paper 1.21.4/client runtime acceptance has not been completed**. In particular, do not treat NPC rendering/orientation, the live SkinRestorer integration, or inventory event protections as runtime-accepted. See `docs/TESTING.md` and `docs/TROUBLESHOOTING.md` for the evidence and practical diagnostics.

## Integrity

After extracting, verify every bundled file from the package root:

```bash
sha256sum -c checksums/SHA256SUMS.txt
```

For the downloaded ZIP, use the accompanying `SHA256SUMS-1.3.3.txt` sidecar from the same directory as the ZIP.
