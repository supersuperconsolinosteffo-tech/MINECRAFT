package dev.maceroulette.listener;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.game.ItemFactory;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/** Player lifecycle: reconnect to the owning runtime, queue bookkeeping and pending state restore. */
public final class ConnectionListener implements Listener {
    private final MaceRoulettePlugin plugin;

    public ConnectionListener(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        plugin.statusBoard().forget(event.getPlayer());
        // Wait one tick so the server and other plugins have finished their join/spawn handling.
        // A configured hub is authoritative and is applied after snapshot reconciliation.
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            var player = event.getPlayer();
            if (!player.isOnline()) return;
            // Queue membership is process-local. Remove only the plugin's PDC-tagged control
            // before matchmaking reconciliation, without depending on a ready match instance.
            ItemFactory.removeQueueLeaveItem(player, plugin);
            var action = dev.maceroulette.core.HubJoinPolicy.choose(
                    plugin.hasConfiguredHub(), plugin.hubLocation() != null);
            boolean strictHubArrival = action != dev.maceroulette.core.HubJoinPolicy.Action.LEGACY_UNCONFIGURED_HANDLING;
            plugin.matches().handleJoin(player, strictHubArrival);
            if (action == dev.maceroulette.core.HubJoinPolicy.Action.TELEPORT_CONFIGURED_HUB
                    && !plugin.teleportToConfiguredHub(player)) {
                plugin.getLogger().warning("[join] Configured hub teleport was refused; leaving " + player.getName()
                        + " at the server's join location rather than using arbitrary saved coordinates.");
            } else if (action == dev.maceroulette.core.HubJoinPolicy.Action.KEEP_SERVER_JOIN_LOCATION) {
                plugin.getLogger().warning("[join] Configured hub is unavailable; leaving " + player.getName()
                        + " at the server's join location rather than using arbitrary saved coordinates.");
            }
            var owner = plugin.matches().forPlayer(player);
            if (owner == null && plugin.matches().primary() != null) {
                var home = plugin.matches().primary();
                home.run(() -> home.lobby().giveLobbyItems(player));
            }
        }, 1L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        plugin.matches().handleQuit(event.getPlayer());
        plugin.selectorMenu().forget(event.getPlayer().getUniqueId());
        plugin.statusBoard().forget(event.getPlayer());
    }
}
