package dev.maceroulette.network;

import dev.maceroulette.MaceRoulettePlugin;
import org.bukkit.entity.Player;

/**
 * Minimal outbound-only proxy bridge using the standard BungeeCord-compatible plugin-message
 * channel. It never accepts or interprets client-originated messages.
 */
public final class ProxyTransfer {
    public static final String CHANNEL = "BungeeCord";

    private final MaceRoulettePlugin plugin;

    public ProxyTransfer(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
        plugin.getServer().getMessenger().registerOutgoingPluginChannel(plugin, CHANNEL);
    }

    public boolean isConfigured() {
        return !plugin.config().proxyLobbyServer.isEmpty();
    }

    /**
     * Ask the proxy to connect this already-authenticated player to the configured lobby. The
     * player is the carrier for the standard Connect subchannel; no public control listener or
     * inbound message handler is involved.
     */
    public boolean connectToLobby(Player player) {
        String target = plugin.config().proxyLobbyServer;
        if (target.isEmpty() || !player.isOnline()) {
            return false;
        }
        if (!ProxyServerName.isValid(target)) {
            // Defensive re-check: validated configuration is the primary guard.
            plugin.getLogger().severe("Refusing proxy transfer: invalid network.lobby-server label.");
            return false;
        }
        player.sendPluginMessage(plugin, CHANNEL, ProxyMessageCodec.connect(target));
        return true;
    }
}
