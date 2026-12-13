package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.config.BukkitConfigSource;
import dev.maceroulette.core.ArenaSlot;
import dev.maceroulette.core.ConfigSource;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.configuration.file.FileConfiguration;

/** Reads and writes the eight manually placed arena slots; performs a one-way, non-destructive v1 migration. */
public final class ArenaSlotStore {
    private static final int SCHEMA = 1;
    private final MaceRoulettePlugin plugin;

    public ArenaSlotStore(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Convert only the old primary coordinates. The returned slot remains ungenerated, and no
     * secondary slot is inferred or offset from it.
     */
    public static ArenaSlot legacySlotOne(ConfigSource source) {
        if (source == null || !source.isSet("arena.world")) return null;
        String arenaWorld = source.getString("arena.world", "");
        if (arenaWorld == null || arenaWorld.isBlank()) return null;
        return new ArenaSlot(1,
                arenaWorld,
                source.getDouble("arena.center.x", 0.5),
                source.getDouble("arena.center.y", 100.0),
                source.getDouble("arena.center.z", 0.5),
                source.getString("lobby.world", arenaWorld),
                source.getDouble("lobby.x", 0.5),
                source.getDouble("lobby.y", 120.0),
                source.getDouble("lobby.z", 40.5),
                (float) source.getDouble("lobby.yaw", 180.0),
                (float) source.getDouble("lobby.pitch", 0.0),
                true, true, false);
    }

    /** Migrate legacy primary coordinates to slot 1 only; never claim that it is generated. */
    public void migrateLegacyPrimary() {
        FileConfiguration config = plugin.getConfig();
        if (config.getInt("arenas.schema-version", 0) >= SCHEMA) return;
        if (!config.isConfigurationSection("arenas.1")) {
            ArenaSlot legacy = legacySlotOne(new BukkitConfigSource(config));
            if (legacy != null) {
                write(config, legacy);
                plugin.getLogger().warning("[arenas] Migrated the legacy primary coordinates to slot 1 only. "
                        + "No arena was generated and no other slot was created; run /mr setup 1 to prepare it.");
            }
        }
        config.set("arenas.schema-version", SCHEMA);
        plugin.saveConfig();
    }

    public ArenaSlot get(int id) {
        requireId(id);
        FileConfiguration config = plugin.getConfig();
        String path = "arenas." + id;
        if (!config.isConfigurationSection(path)) return ArenaSlot.empty(id);
        return new ArenaSlot(id,
                config.getString(path + ".arena.world", ""),
                config.getDouble(path + ".arena.center.x", 0.5),
                config.getDouble(path + ".arena.center.y", 100.0),
                config.getDouble(path + ".arena.center.z", 0.5),
                config.getString(path + ".lobby.world", ""),
                config.getDouble(path + ".lobby.x", 0.5),
                config.getDouble(path + ".lobby.y", 120.0),
                config.getDouble(path + ".lobby.z", 40.5),
                (float) config.getDouble(path + ".lobby.yaw", 180.0),
                (float) config.getDouble(path + ".lobby.pitch", 0.0),
                config.getBoolean(path + ".center-configured", false),
                config.getBoolean(path + ".lobby-configured", false),
                config.getBoolean(path + ".generated", false));
    }

    public List<ArenaSlot> all() {
        List<ArenaSlot> slots = new ArrayList<>(ArenaSlot.MAX_ID);
        for (int id = ArenaSlot.MIN_ID; id <= ArenaSlot.MAX_ID; id++) slots.add(get(id));
        return List.copyOf(slots);
    }

    public void save(ArenaSlot slot) {
        requireId(slot.id());
        FileConfiguration config = plugin.getConfig();
        write(config, slot);
        config.set("arenas.schema-version", SCHEMA);
        plugin.saveConfig();
    }

    private static void write(FileConfiguration config, ArenaSlot slot) {
        String path = "arenas." + slot.id();
        config.set(path + ".arena.world", slot.world());
        config.set(path + ".arena.center.x", slot.centerX());
        config.set(path + ".arena.center.y", slot.centerY());
        config.set(path + ".arena.center.z", slot.centerZ());
        config.set(path + ".lobby.world", slot.lobbyWorld());
        config.set(path + ".lobby.x", slot.lobbyX());
        config.set(path + ".lobby.y", slot.lobbyY());
        config.set(path + ".lobby.z", slot.lobbyZ());
        config.set(path + ".lobby.yaw", (double) slot.lobbyYaw());
        config.set(path + ".lobby.pitch", (double) slot.lobbyPitch());
        config.set(path + ".center-configured", slot.centerConfigured());
        config.set(path + ".lobby-configured", slot.lobbyConfigured());
        config.set(path + ".generated", slot.generated());
    }

    private static void requireId(int id) {
        if (!ArenaSlot.validId(id)) throw new IllegalArgumentException("Arena ID must be from 1 through 8");
    }
}
