package dev.maceroulette.listener;

import dev.maceroulette.MaceRoulettePlugin;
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
        plugin.getServer().getScheduler().runTask(plugin, () ->
                plugin.matches().handleJoin(event.getPlayer()));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        plugin.matches().handleQuit(event.getPlayer());
    }
}
