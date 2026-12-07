package dev.maceroulette.game;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;

/**
 * Saves everything a player had before the match and restores it afterwards, so joining a
 * minigame never deletes a survival inventory, XP, effects or the previous game mode.
 */
public final class PlayerStateManager {

    private final Map<UUID, Snapshot> snapshots = new HashMap<>();

    public record Snapshot(
            GameMode gameMode,
            Location location,
            ItemStack[] contents,
            ItemStack[] armor,
            ItemStack offhand,
            double health,
            int food,
            float saturation,
            int level,
            float exp,
            Collection<PotionEffect> effects,
            boolean allowFlight,
            boolean flying,
            float walkSpeed,
            float flySpeed,
            boolean glowing,
            int fireTicks) {
    }

    public boolean has(UUID uuid) {
        return snapshots.containsKey(uuid);
    }

    public void capture(Player player) {
        if (snapshots.containsKey(player.getUniqueId())) {
            return;
        }
        Snapshot snapshot = new Snapshot(
                player.getGameMode(),
                player.getLocation().clone(),
                cloneAll(player.getInventory().getContents()),
                cloneAll(player.getInventory().getArmorContents()),
                player.getInventory().getItemInOffHand().clone(),
                player.getHealth(),
                player.getFoodLevel(),
                player.getSaturation(),
                player.getLevel(),
                player.getExp(),
                List.copyOf(player.getActivePotionEffects()),
                player.getAllowFlight(),
                player.isFlying(),
                player.getWalkSpeed(),
                player.getFlySpeed(),
                player.isGlowing(),
                player.getFireTicks());
        snapshots.put(player.getUniqueId(), snapshot);
    }

    private static ItemStack[] cloneAll(ItemStack[] stacks) {
        if (stacks == null) {
            return new ItemStack[0];
        }
        ItemStack[] copy = new ItemStack[stacks.length];
        for (int i = 0; i < stacks.length; i++) {
            copy[i] = stacks[i] == null ? null : stacks[i].clone();
        }
        return copy;
    }

    /** Puts the player back exactly as they were before the match. */
    public boolean restore(Player player) {
        Snapshot snapshot = snapshots.remove(player.getUniqueId());
        if (snapshot == null) {
            return false;
        }
        player.setFireTicks(0);
        player.setGlowing(snapshot.glowing());
        player.setWalkSpeed(snapshot.walkSpeed());
        player.setFlySpeed(snapshot.flySpeed());
        player.setAllowFlight(snapshot.allowFlight());
        player.setGameMode(snapshot.gameMode());
        player.getInventory().clear();
        player.getInventory().setContents(cloneAll(snapshot.contents()));
        player.getInventory().setArmorContents(cloneAll(snapshot.armor()));
        player.getInventory().setItemInOffHand(snapshot.offhand() == null ? null : snapshot.offhand().clone());
        for (PotionEffect effect : player.getActivePotionEffects()) {
            player.removePotionEffect(effect.getType());
        }
        for (PotionEffect effect : snapshot.effects()) {
            player.addPotionEffect(effect);
        }
        player.setLevel(snapshot.level());
        player.setExp(snapshot.exp());
        player.setFoodLevel(snapshot.food());
        player.setSaturation(snapshot.saturation());
        player.setHealth(Math.max(1.0, Math.min(player.getMaxHealth(), snapshot.health())));
        if (snapshot.location() != null && snapshot.location().getWorld() != null) {
            player.teleport(snapshot.location());
        }
        player.setFlying(snapshot.flying() && player.getAllowFlight());
        player.updateInventory();
        return true;
    }

    /** Applies the standard "match participant" state (fresh survival player, no leftovers). */
    public void enterMatchState(Player player) {
        player.setGameMode(GameMode.SURVIVAL);
        player.setAllowFlight(false);
        player.setFlying(false);
        player.setFireTicks(0);
        player.setFallDistance(0.0f);
        player.getInventory().clear();
        player.setHealth(player.getMaxHealth());
        player.setFoodLevel(20);
        player.setSaturation(20.0f);
        player.setLevel(0);
        player.setExp(0.0f);
        player.setGlowing(false);
        for (PotionEffect effect : player.getActivePotionEffects()) {
            player.removePotionEffect(effect.getType());
        }
        player.setWalkSpeed(0.2f);
        player.setFlySpeed(0.1f);
    }

    public void forget(UUID uuid) {
        snapshots.remove(uuid);
    }

    public void forgetAll() {
        snapshots.clear();
    }

    public int trackedPlayers() {
        return snapshots.size();
    }

    public List<UUID> tracked() {
        return List.copyOf(snapshots.keySet());
    }
}
