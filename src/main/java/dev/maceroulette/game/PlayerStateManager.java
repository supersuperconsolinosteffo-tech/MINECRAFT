package dev.maceroulette.game;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;

/**
 * Saves everything a player had before the match and restores it afterwards, so joining a
 * minigame never deletes a survival inventory, XP, effects or the previous game mode. Snapshots
 * are persisted before the match inventory replaces the live inventory, so an unclean shutdown
 * can restore participants when they reconnect to a fresh plugin runtime.
 */
public final class PlayerStateManager {

    private final Map<UUID, Snapshot> snapshots = new HashMap<>();
    private final File file;
    private final Logger logger;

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

    public record PendingSnapshot(File source, Snapshot snapshot) {
    }

    public PlayerStateManager() {
        this(null, Logger.getLogger(PlayerStateManager.class.getName()));
    }

    public PlayerStateManager(File file, Logger logger) {
        this.file = file;
        this.logger = logger;
        load();
    }

    public boolean has(UUID uuid) {
        return snapshots.containsKey(uuid);
    }

    public boolean capture(Player player) {
        UUID uuid = player.getUniqueId();
        if (snapshots.containsKey(uuid)) {
            return true;
        }
        Snapshot snapshot = new Snapshot(
                player.getGameMode(),
                player.getLocation().clone(),
                cloneAll(player.getInventory().getContents()),
                cloneAll(player.getInventory().getArmorContents()),
                player.getInventory().getItemInOffHand() == null
                        ? null : player.getInventory().getItemInOffHand().clone(),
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
        snapshots.put(uuid, snapshot);
        return save();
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

    /**
     * Adopts a snapshot left by an instance that no longer exists after restart.
     * The target manager writes its durable copy before removing the old entry.
     */
    public boolean adopt(UUID uuid, PendingSnapshot pending) {
        if (snapshots.containsKey(uuid)) {
            return true;
        }
        snapshots.put(uuid, pending.snapshot());
        if (!save()) {
            snapshots.remove(uuid);
            return false;
        }
        removeEntry(pending.source(), uuid, logger);
        return true;
    }

    /** Moves an active player's original pre-match snapshot to another instance before re-queueing. */
    public boolean transferTo(PlayerStateManager target, UUID uuid) {
        Snapshot snapshot = snapshots.get(uuid);
        if (snapshot == null) return true; // no snapshot exists to move
        if (target.snapshots.containsKey(uuid)) return false;
        target.snapshots.put(uuid, snapshot);
        if (!target.save()) {
            target.snapshots.remove(uuid);
            return false;
        }
        snapshots.remove(uuid);
        if (save()) return true;
        // Keep ownership single even when persistence fails: roll the target back and retain source.
        snapshots.put(uuid, snapshot);
        target.snapshots.remove(uuid);
        target.save();
        save();
        return false;
    }

    /** Puts the player back exactly as they were before the match, including their old position. */
    public boolean restore(Player player) {
        return restore(player, true);
    }

    /** Restores state/inventory while optionally leaving final destination selection to the caller. */
    public boolean restore(Player player, boolean restoreLocation) {
        UUID uuid = player.getUniqueId();
        Snapshot snapshot = snapshots.get(uuid);
        if (snapshot == null) {
            return false;
        }
        try {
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
            if (restoreLocation && snapshot.location() != null && snapshot.location().getWorld() != null) {
                player.teleport(snapshot.location());
            }
            player.setFlying(snapshot.flying() && player.getAllowFlight());
            player.updateInventory();
            snapshots.remove(uuid);
            save();
            return true;
        } catch (Throwable failure) {
            logger.log(Level.SEVERE, "[player-state] Could not restore " + player.getName()
                    + "; keeping its durable snapshot for retry.", failure);
            return false;
        }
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
        save();
    }

    public void forgetAll() {
        snapshots.clear();
        save();
    }

    public int trackedPlayers() {
        return snapshots.size();
    }

    public List<UUID> tracked() {
        return List.copyOf(snapshots.keySet());
    }

    /** Finds a durable player snapshot from a match instance that did not exist at this startup. */
    public static PendingSnapshot findPending(File folder, UUID uuid, Logger logger) {
        File[] files = folder.listFiles((dir, name) -> name.matches("player-snapshots-match-\\d+\\.yml"));
        if (files == null) {
            return null;
        }
        String key = uuid.toString();
        java.util.Arrays.sort(files, java.util.Comparator.comparing(File::getName));
        String base = "players." + key;
        for (File source : files) {
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(source);
            if (!yaml.contains(base)) {
                continue;
            }
            try {
                return new PendingSnapshot(source, readSnapshot(yaml, base));
            } catch (Throwable failure) {
                logger.log(Level.SEVERE, "[player-state] Could not read pending snapshot " + key
                        + " from " + source.getName() + "; keeping the file for manual recovery.", failure);
            }
        }
        return null;
    }

    private void load() {
        if (file == null || !file.isFile()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection section = yaml.getConfigurationSection("players");
        if (section == null) {
            return;
        }
        for (String rawUuid : section.getKeys(false)) {
            try {
                UUID uuid = UUID.fromString(rawUuid);
                snapshots.put(uuid, readSnapshot(yaml, "players." + rawUuid));
            } catch (Throwable failure) {
                logger.log(Level.SEVERE, "[player-state] Could not load snapshot " + rawUuid
                        + " from " + file.getName() + "; preserving the file for manual recovery.", failure);
            }
        }
    }

    private static Snapshot readSnapshot(YamlConfiguration yaml, String base) {
        String worldName = yaml.getString(base + ".location.world", "");
        org.bukkit.World world = worldName.isEmpty() ? null : Bukkit.getWorld(worldName);
        Location location = null;
        if (yaml.contains(base + ".location.x")) {
            location = new Location(world,
                    yaml.getDouble(base + ".location.x"),
                    yaml.getDouble(base + ".location.y"),
                    yaml.getDouble(base + ".location.z"),
                    (float) yaml.getDouble(base + ".location.yaw"),
                    (float) yaml.getDouble(base + ".location.pitch"));
        }
        GameMode mode = GameMode.valueOf(yaml.getString(base + ".game-mode", GameMode.SURVIVAL.name()));
        return new Snapshot(mode, location,
                readItems(yaml.getList(base + ".contents")),
                readItems(yaml.getList(base + ".armor")),
                yaml.getItemStack(base + ".offhand"),
                yaml.getDouble(base + ".health", 20.0),
                yaml.getInt(base + ".food", 20),
                (float) yaml.getDouble(base + ".saturation", 20.0),
                yaml.getInt(base + ".level", 0),
                (float) yaml.getDouble(base + ".exp", 0.0),
                readEffects(yaml.getList(base + ".effects")),
                yaml.getBoolean(base + ".allow-flight"),
                yaml.getBoolean(base + ".flying"),
                (float) yaml.getDouble(base + ".walk-speed", 0.2),
                (float) yaml.getDouble(base + ".fly-speed", 0.1),
                yaml.getBoolean(base + ".glowing"),
                yaml.getInt(base + ".fire-ticks", 0));
    }

    private static ItemStack[] readItems(List<?> raw) {
        if (raw == null) {
            return new ItemStack[0];
        }
        ItemStack[] items = new ItemStack[raw.size()];
        for (int i = 0; i < raw.size(); i++) {
            Object item = raw.get(i);
            items[i] = item instanceof ItemStack stack ? stack.clone() : null;
        }
        return items;
    }

    private static Collection<PotionEffect> readEffects(List<?> raw) {
        if (raw == null) {
            return List.of();
        }
        List<PotionEffect> effects = new ArrayList<>();
        for (Object effect : raw) {
            if (effect instanceof PotionEffect potion) {
                effects.add(potion);
            }
        }
        return List.copyOf(effects);
    }

    private boolean save() {
        if (file == null) {
            return true;
        }
        YamlConfiguration yaml = new YamlConfiguration();
        for (Map.Entry<UUID, Snapshot> entry : snapshots.entrySet()) {
            writeSnapshot(yaml, "players." + entry.getKey(), entry.getValue());
        }
        File parent = file.getParentFile();
        try {
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                throw new IOException("Could not create directory " + parent);
            }
            File temporary = new File(file.getPath() + ".tmp");
            yaml.save(temporary);
            try {
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (Exception failure) {
            logger.log(Level.SEVERE, "[player-state] Could not persist " + file.getName()
                    + "; the active snapshot remains in memory.", failure);
            return false;
        }
    }

    private static void writeSnapshot(YamlConfiguration yaml, String base, Snapshot snapshot) {
        yaml.set(base + ".game-mode", snapshot.gameMode().name());
        Location location = snapshot.location();
        if (location != null) {
            yaml.set(base + ".location.world", location.getWorld() == null ? "" : location.getWorld().getName());
            yaml.set(base + ".location.x", location.getX());
            yaml.set(base + ".location.y", location.getY());
            yaml.set(base + ".location.z", location.getZ());
            yaml.set(base + ".location.yaw", location.getYaw());
            yaml.set(base + ".location.pitch", location.getPitch());
        }
        yaml.set(base + ".contents", java.util.Arrays.asList(cloneAll(snapshot.contents())));
        yaml.set(base + ".armor", java.util.Arrays.asList(cloneAll(snapshot.armor())));
        yaml.set(base + ".offhand", snapshot.offhand() == null ? null : snapshot.offhand().clone());
        yaml.set(base + ".health", snapshot.health());
        yaml.set(base + ".food", snapshot.food());
        yaml.set(base + ".saturation", snapshot.saturation());
        yaml.set(base + ".level", snapshot.level());
        yaml.set(base + ".exp", snapshot.exp());
        yaml.set(base + ".effects", new ArrayList<>(snapshot.effects()));
        yaml.set(base + ".allow-flight", snapshot.allowFlight());
        yaml.set(base + ".flying", snapshot.flying());
        yaml.set(base + ".walk-speed", snapshot.walkSpeed());
        yaml.set(base + ".fly-speed", snapshot.flySpeed());
        yaml.set(base + ".glowing", snapshot.glowing());
        yaml.set(base + ".fire-ticks", snapshot.fireTicks());
    }

    private static void removeEntry(File source, UUID uuid, Logger logger) {
        if (source == null || !source.isFile()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(source);
        yaml.set("players." + uuid, null);
        ConfigurationSection players = yaml.getConfigurationSection("players");
        if (players == null || players.getKeys(false).isEmpty()) {
            if (!source.delete()) {
                logger.warning("[player-state] Could not remove migrated snapshot file " + source.getName());
            }
            return;
        }
        try {
            yaml.save(source);
        } catch (IOException failure) {
            logger.log(Level.SEVERE, "[player-state] Could not remove migrated snapshot " + uuid
                    + " from " + source.getName(), failure);
        }
    }
}
