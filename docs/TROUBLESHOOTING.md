# Troubleshooting

## Plugin does not load

- Confirm the server is Paper **1.21.4**, is running on Java **21**, and the file in `plugins/` is `MaceRoulette-1.3.3.jar`.
- Read the first Mace Roulette startup lines and the exception immediately after them. The plugin is not a server JAR and must not be launched with `java -jar` itself.
- Paper 1.21.4 NPC packet mappings and SkinRestorer NPC integration have not received real-server acceptance for this package; successful plugin startup alone does not verify NPC rendering.

## Quick Join says no arenas are ready

- Configure both locations for each desired slot with `/mr setcenter <id>` and `/mr setlobby <id>`, then run `/mr setup <id>`.
- Use `/mr arenas` to inspect configured/generated/ready status. Both associated worlds must be loaded.
- Slots are manual: slots 1–8 are not created from offsets, and incomplete slots are not selectable. Setting locations alone does not mark a slot ready.
- Check `lobby.build` and `lobby.build-central` in `plugins/MaceRoulette/config.yml`. A ready slot needs a usable generated waiting area.
- If setup reports overlap, choose a different location for the arena or lobby. Setup checks configured regions before writing blocks.

## Hub and waiting lobby are not the same place

- `/mr sethub` saves the central return destination.
- `/mr setlobby <id>` saves one slot's waiting destination. Configure the desired slot's lobby separately.
- A custom hub world must be loaded when players return. If no usable return target exists, the plugin preserves the restored player location rather than generating a destination.

## Selector compass is missing or inventory appears unchanged

- The join compass is protected at hotbar slot 1 (inventory index 0). `/mr menu` opens the selector without using the compass.
- If the selected inventory is full, Mace Roulette leaves existing items alone rather than replacing one to force in the compass. Free a safe slot and revisit the lobby or rejoin.
- Check `lobby.give-join-compass` in the generated config and ensure the player is not an active match participant.

## NPC is absent, uses a default skin, or cannot be removed

- Use the implemented commands `/mr npc create [name] [skin-name-or-uuid]` and `/mr npc remove`; setup permission is required. The NPC is created at the executing player's exact current location and facing.
- Check console lines tagged `[native-npc]`. If the server's native packet classes are unavailable, the plugin reports that and retains the saved NPC config for diagnosis.
- SkinRestorer is optional. Check that the Paper plugin is enabled and reports a compatible API. A missing API, invalid/unavailable skin lookup, or unusable signed texture property falls back to the client default skin; it does not mean SkinRestorer applied a skin to an arbitrary entity.
- On successful creation the signed skin property and NPC location are stored in `plugins/MaceRoulette/config.yml`; do not hand-edit that record while the plugin is running. Remove the NPC with `/mr npc remove`.
- Client rendering, head/body orientation, late-viewer behavior, and real API lookup have not been runtime-accepted. Compilation or the presence of packet construction code is not proof of those behaviors.

## Setup or cleanup is waiting on recovery

- Keep all `arena-journal*.yml` and `lobby-journal*.yml` files in `plugins/MaceRoulette/`; they preserve original block states for recovery.
- Inspect logs and confirm the slot's worlds are loaded. `/mr repair <id>` retries an existing match cleanup barrier; it is not a general world-repair command.
- Do not delete journals or markers to silence warnings. Take a world/plugin-data backup before further setup or restoration work.

## Permissions

- Players need `maceroulette.play` to join or open the selector; `/mr menu` and the compass use the same selector.
- Arena, hub, NPC, repair, and setup operations require `maceroulette.admin.setup` (or the parent `maceroulette.admin`). See `COMMANDS_PERMISSIONS.md` for all command nodes.
