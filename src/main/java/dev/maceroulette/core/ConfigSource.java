package dev.maceroulette.core;

/**
 * Minimal configuration abstraction. The Bukkit implementation wraps {@code FileConfiguration},
 * tests use a plain map. This keeps configuration validation server independent and testable.
 */
public interface ConfigSource {

    Object raw(String path);

    boolean isSet(String path);

    String getString(String path, String fallback);

    int getInt(String path, int fallback);

    double getDouble(String path, double fallback);

    boolean getBoolean(String path, boolean fallback);
}
