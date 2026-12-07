package dev.maceroulette.config;

import dev.maceroulette.core.ConfigSource;
import org.bukkit.configuration.file.FileConfiguration;

/** Adapts a Bukkit {@link FileConfiguration} to the server independent {@link ConfigSource}. */
public final class BukkitConfigSource implements ConfigSource {

    private final FileConfiguration config;

    public BukkitConfigSource(FileConfiguration config) {
        this.config = config;
    }

    @Override
    public Object raw(String path) {
        return config.get(path);
    }

    @Override
    public boolean isSet(String path) {
        return config.isSet(path);
    }

    @Override
    public String getString(String path, String fallback) {
        String value = config.getString(path);
        return value == null ? fallback : value;
    }

    @Override
    public int getInt(String path, int fallback) {
        return config.getInt(path, fallback);
    }

    @Override
    public double getDouble(String path, double fallback) {
        return config.getDouble(path, fallback);
    }

    @Override
    public boolean getBoolean(String path, boolean fallback) {
        return config.getBoolean(path, fallback);
    }
}
