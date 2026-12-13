package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.MatchSession;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

/**
 * The one-time swap: the real player takes the place of their mirrored clone and the clone
 * instantly jumps to the old position, keeping the reflection relationship valid.
 */
public final class SwapManager {

    private final MaceRoulettePlugin plugin;

    public SwapManager(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
    }

    public void requestSwap(Player player) {
        GameManager game = plugin.game();
        if (!game.isRunning()) {
            plugin.ui().send(player, "swap.not-participant");
            return;
        }
        if (!game.state().isSwapAllowed()) {
            plugin.ui().send(player, "swap.denied-state");
            return;
        }
        MatchSession session = game.session();
        if (session == null) {
            plugin.ui().send(player, "swap.not-participant");
            return;
        }
        Location origin = player.getLocation().clone();
        Location mirror = plugin.clones().mirrorLocation(player);
        if (origin.distanceSquared(mirror) < 0.5625) {
            plugin.ui().send(player, "swap.too-close");
            return;
        }
        MatchSession.SwapResult result = session.useSwap(player.getUniqueId());
        switch (result) {
            case SUCCESS -> performSwap(player, origin, mirror);
            case NOT_PARTICIPANT -> plugin.ui().send(player, "swap.not-participant");
            case ELIMINATED -> plugin.ui().send(player, "swap.eliminated");
            case ALREADY_USED -> {
                plugin.ui().send(player, "swap.already");
                plugin.ui().swapIndicator(player, true);
            }
            case DISCONNECTED -> plugin.ui().send(player, "swap.denied-state");
            case DISABLED -> plugin.ui().send(player, "swap.disabled");
        }
    }

    private void performSwap(Player player, Location origin, Location mirror) {
        // Teleport first, then immediately re-sync the clone: the pair changes places in one tick,
        // so nobody can observe a duplicated or missing figure.
        Location destination = mirror.clone();
        destination.setYaw(origin.getYaw());
        destination.setPitch(origin.getPitch());
        player.setFallDistance(0.0f);
        player.teleport(destination);
        plugin.clones().refresh(player);

        if (plugin.config().swapEffects) {
            spawnEffects(origin);
            spawnEffects(destination);
            for (java.util.UUID uuid : plugin.game().session().participants()) {
                Player viewer = plugin.getServer().getPlayer(uuid);
                if (viewer != null && viewer.isOnline()) {
                    viewer.playSound(viewer.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 0.6f, 1.6f);
                }
            }
        }
        // The swap item and the /swap command share this exact path, so the one-use-per-match
        // limit and the removal of the item can never disagree.
        plugin.items().removeSwapItem(player);
        plugin.ui().send(player, "swap.used");
        plugin.ui().swapIndicator(player, true);
        plugin.ui().actionBar(player, "swap.used-bar");
    }

    private void spawnEffects(Location location) {
        plugin.ui().particles(location.clone().add(0, 1.0, 0), Particle.PORTAL, 40, 0.5, 0.9, 0.5, 0.4);
        plugin.ui().particles(location.clone().add(0, 1.0, 0), Particle.REVERSE_PORTAL, 25, 0.4, 0.8, 0.4, 0.05);
        plugin.ui().sound(location, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 1.2f);
    }
}
