package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.MatchSession;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * Central elimination logic. Every way a player can leave the match (mace hit, void fall,
 * disconnect, admin stop) goes through here exactly once, which is what keeps clones, items,
 * swaps and the win condition consistent.
 */
public final class EliminationManager {

    private final MaceRoulettePlugin plugin;
    private final List<UUID> eliminatedThisMatch = new ArrayList<>();

    public EliminationManager(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Eliminates a player.
     *
     * @return true when this call actually eliminated the player (false when already gone)
     */
    public boolean eliminate(Player victim, String reasonKey, boolean disconnected) {
        GameManager game = plugin.game();
        MatchSession session = game.session();
        if (session == null || victim == null) {
            return false;
        }
        MatchSession.EliminateResult result = session.eliminate(victim.getUniqueId());
        if (result == MatchSession.EliminateResult.NOT_PARTICIPANT
                || result == MatchSession.EliminateResult.ALREADY_GONE) {
            return false;
        }
        if (eliminatedThisMatch.add(victim.getUniqueId())) {
            // An eliminated player is free again immediately (and leaves the formation).
            plugin.freeze().release(victim);
        }
        plugin.clones().removeClone(victim);
        plugin.items().purge(victim);

        String remaining = String.valueOf(session.livingCount());
        plugin.ui().broadcast("eliminated.broadcast", "player", victim.getName(), "remaining", remaining);
        plugin.ui().sound(victim.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 0.6f, 1.4f);

        if (victim.isOnline()) {
            sendToSpectator(victim);
            if (!disconnected) {
                plugin.ui().title(victim, "eliminated.title", "eliminated.subtitle");
                plugin.ui().send(victim, reasonKey == null ? "eliminated.hint" : reasonKey);
                plugin.ui().send(victim, "eliminated.hint");
                plugin.ui().send(victim, "eliminated.return-guidance");
            }
        }
        game.onEliminationResolved(victim, result == MatchSession.EliminateResult.LAST_STANDING);
        return true;
    }

    public void forget(UUID uuid) {
        eliminatedThisMatch.remove(uuid);
    }

    public void remember(UUID uuid) {
        if (!eliminatedThisMatch.contains(uuid)) eliminatedThisMatch.add(uuid);
    }

    /** Puts a player into spectator mode above the arena, unable to interfere. */
    public void sendToSpectator(Player player) {
        sendToSpectator(player, true);
    }

    /** Strict reconnect mode avoids any match-coordinate teleport when the configured hub is invalid. */
    public void sendToSpectator(Player player, boolean teleportToArena) {
        Location target = teleportToArena ? plugin.arena().spectatorLocation() : null;
        player.setGameMode(GameMode.SPECTATOR);
        player.setFireTicks(0);
        player.setFallDistance(0.0f);
        player.setHealth(player.getMaxHealth());
        player.setFoodLevel(20);
        for (PotionEffect effect : player.getActivePotionEffects()) {
            player.removePotionEffect(effect.getType());
        }
        player.addPotionEffect(new PotionEffect(PotionEffectType.NIGHT_VISION, Integer.MAX_VALUE, 0, false, false, false));
        if (target != null && target.getWorld() != null) {
            plugin.freeze().teleport(player, target);
        }
        plugin.items().giveSpectatorItems(player);
        plugin.ui().particles(target, Particle.SOUL, 15, 0.6);
    }

    /** Called when a participant dies from a non-plugin cause (void, etc). */
    public void handleUnexpectedDeath(Player player) {
        GameManager game = plugin.game();
        if (!game.isInMatch() || !game.isLivingPlayer(player)) {
            return;
        }
        // A living player may only leave the match through a verified mace smash. If something
        // outside the game rules manages to kill a participant (/kill, another plugin, a bug), the
        // player is put back on their feet instead of being eliminated: an accidental death must
        // never decide a round. Damage protection usually prevents this path entirely.
        plugin.getLogger().warning("[game] " + player.getName()
                + " died during a match - reviving instead of eliminating"
                + " (only a verified mace smash eliminates a player).");
        plugin.getServer().getScheduler().runTask(plugin, plugin.bindTask(() -> revive(player)));
    }

    /** Puts a living participant back into the arena after an unexpected death. */
    private void revive(Player player) {
        if (!player.isOnline()) {
            return;
        }
        MatchSession session = plugin.game().session();
        if (session == null || !session.isLiving(player.getUniqueId())) {
            return;
        }
        if (player.isDead()) {
            player.spigot().respawn();
        }
        player.setGameMode(GameMode.SURVIVAL);
        player.setHealth(player.getMaxHealth());
        player.setFoodLevel(20);
        player.setSaturation(20.0f);
        player.setFallDistance(0.0f);
        plugin.freeze().teleport(player,
                plugin.arena().clampInsideArena(player.getLocation(), 1.2));
        plugin.clones().refresh(player);
        plugin.ui().send(player, "round.revived");
    }

    public List<UUID> eliminatedThisMatch() {
        return List.copyOf(eliminatedThisMatch);
    }

    public void clear() {
        eliminatedThisMatch.clear();
    }
}
