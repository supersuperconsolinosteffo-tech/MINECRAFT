# Optional integrations

Mace Roulette boots and plays standalone. Neither Citizens nor SkinsRestorer is a hard dependency. The plugin declares only SkinsRestorer as a soft dependency so its API is available before Mace Roulette when installed.

## Plugin-managed native selector NPC

Mace Roulette owns a single NPC configured with:

```text
/mr npc create [profile-name] [skin-username-or-uuid]
/mr npc remove
```

The location is persisted as the exact world, XYZ, yaw, and pitch. The model is a packet-rendered native player profile; a small Bukkit `Interaction` entity is the server-side target that receives right-clicks. The listener cancels the NPC interaction and opens the same live selector used by `/mr menu` and the compass. Removal clears the hitbox, profile from viewer clients, and stored configuration. The NPC is not an Armor Stand and does not use Citizens.

SkinRestorer support is optional and reflective (no compile-time dependency). Startup checks the installed API's version compatibility; for supported API 15 builds it calls the public Mojang skin lookup with a Minecraft username/UUID and requires a signed `textures` property. That property is attached to the native player profile rendered to clients. It is not passed to an API that claims to skin arbitrary NPC entities. If the plugin/API/skin lookup is absent or fails, the NPC is created with the client default skin. Clone-player skin resolution continues to use the player's live profile as fallback.

The NMS packet renderer is deliberately reflective and server mappings can change. There is **no compatibility claim based on compilation**: a real Paper 1.21.4 + supported SkinRestorer runtime test was **NOT RUN** for this work. Validate NPC creation, exact orientation, visibility to late joiners, right-click behavior, removal, restart restoration, and skin appearance on a disposable server matching production versions before relying on it.

## Proxy lobby transfer

If configured, Mace Roulette can send an outbound standard BungeeCord `Connect` plugin message to the exact registered proxy server name. It does not open an inbound service, accept arbitrary host/port strings, or require a companion plugin. Leave `network.lobby-server` empty for standalone local return behavior. The custom hub is preferred; the proxy lobby and local generated waiting area are safe fallbacks after cleanup/restoration.

## Citizens

Citizens is not declared, required, or used by the native selector NPC. Legacy `citizens.bindings` config is inert and is not used as a match selector. Use `/mr npc create` or the compass/menu instead.
