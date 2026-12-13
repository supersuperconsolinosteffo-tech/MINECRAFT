# Optional integrations

Mace Roulette's core startup and standalone Paper gameplay have no required third-party plugins.

## Citizens NPC (soft dependency)

Citizens is listed as a Bukkit soft dependency. If absent, no Citizens class is required at startup; players can open the selector using `/mr menu` or the lobby compass. With Citizens installed and loaded, an operator selects an NPC and runs `/mr npc bind`; `/mr npc unbind` removes the binding. Stored binding data includes the stable numeric NPC ID and UUID, and the click hook opens the regular selector (which revalidates live capacity/state on selection). NPC binding is optional, not matchmaking authority.

The source has not been runtime-tested against a real Citizens build in this environment. Validate the exact Citizens/Paper versions on a disposable server before enabling it.

## SkinsRestorer (soft dependency)

Optional for custom/offline-mode skins. Native player profile textures are preferred when available. SkinsRestorer API is accessed reflectively, so the plugin should fall back to native profile rendering if the plugin or compatible API is unavailable. This integration affects appearance only; not gameplay or admission.

## Optional proxy return

`network.lobby-server` can name an already configured destination on a BungeeCord-compatible proxy (Velocity must have its BungeeCord plugin-message channel enabled). Empty string is the standalone default. This plugin only sends the standard player `Connect` message on the ordinary outgoing plugin-message channel. It does not expose an inbound socket, custom port, API secret, TCP/JSON control plane, or require an additional proxy plugin. Transfer is best effort and does not verify that the proxy accepted it.

Do not weaken secure forwarding or expose backend servers to direct untrusted connections to enable this option. The core local lobby remains functional without proxy connectivity.

## Separation and licensing note

BedWars1058 and BedWarsProxy source were examined for product architecture and declared GPL-3.0. Mace Roulette independently implements its own match lifecycle and integration paths; no reference source/assets are included. See [`REFERENCE_REVIEW.md`](REFERENCE_REVIEW.md) for the audited boundary.
