package dev.maceroulette.game;

import dev.maceroulette.config.BukkitConfigSource;
import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.core.ConfigSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.bukkit.configuration.file.FileConfiguration;

/** Derives an immutable gameplay config for an owned world without mutating global server config. */
public final class MatchConfigFactory {
    private MatchConfigFactory() { }

    public static ConfigModel forWorld(FileConfiguration source, String worldName) {
        ConfigSource base = new BukkitConfigSource(source);
        Map<String, Object> overrides = Map.of(
                "arena.world", worldName,
                "lobby.world", worldName,
                "lobby.build", true,
                "match.min-players", 4,
                "match.max-players", 8,
                "match.start-countdown-seconds", 4,
                "match.auto-start", true);
        ConfigSource scoped = new ConfigSource() {
            @Override public Object raw(String path) { return overrides.containsKey(path) ? overrides.get(path) : base.raw(path); }
            @Override public boolean isSet(String path) { return overrides.containsKey(path) || base.isSet(path); }
            @Override public String getString(String path, String fallback) {
                Object value = overrides.get(path);
                return value == null ? base.getString(path, fallback) : String.valueOf(value);
            }
            @Override public int getInt(String path, int fallback) {
                Object value = overrides.get(path);
                return value instanceof Number number ? number.intValue() : base.getInt(path, fallback);
            }
            @Override public double getDouble(String path, double fallback) {
                Object value = overrides.get(path);
                return value instanceof Number number ? number.doubleValue() : base.getDouble(path, fallback);
            }
            @Override public boolean getBoolean(String path, boolean fallback) {
                Object value = overrides.get(path);
                return value instanceof Boolean b ? b : base.getBoolean(path, fallback);
            }
        };
        List<String> warnings = new ArrayList<>();
        ConfigModel model = ConfigModel.load(scoped, warnings);
        if (!warnings.isEmpty()) throw new IllegalArgumentException("invalid match config: " + String.join("; ", warnings));
        return model;
    }
}
