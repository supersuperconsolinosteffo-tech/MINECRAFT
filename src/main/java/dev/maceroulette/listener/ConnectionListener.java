package dev.maceroulette.listener;

import dev.maceroulette.game.MatchRuntime;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/** Player lifecycle: queue bookkeeping, disconnect elimination and pending state restore. */
public final class ConnectionListener implements Listener {

    private final MatchRuntime plugin;

    public ConnectionListener(MatchRuntime plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        if (plugin.isNetworkManaged() && !plugin.game().ownsPlayer(event.getPlayer().getUniqueId())
                && !plugin.playerStates().has(event.getPlayer().getUniqueId())) return;
        plugin.getServer().getScheduler().runTask(plugin.plugin(), () -> plugin.game().handleJoin(event.getPlayer()));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        if (plugin.isNetworkManaged() && !plugin.game().ownsPlayer(event.getPlayer().getUniqueId())
                && !plugin.playerStates().has(event.getPlayer().getUniqueId())) return;
        plugin.game().handleQuit(event.getPlayer());
        if (plugin.isNetworkManaged()
                && plugin.playerStates().has(event.getPlayer().getUniqueId())) {
            // A transferred or match participant may disconnect before this runtime can finish.
            // Restore and retire the durable backend snapshot while the Player is still available;
            // otherwise the isolated runtime cannot be safely destroyed and the saved backend
            // player data would retain a location inside a disposable match world.
            plugin.playerStates().restore(event.getPlayer());
        }
    }
}
