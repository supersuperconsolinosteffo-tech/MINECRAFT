package dev.maceroulette.core;

import java.util.Objects;
import java.util.function.Predicate;

/** Persisted owner-selected central return point. An empty world name means no hub is configured. */
public record HubDestination(String world, double x, double y, double z, float yaw, float pitch) {
    public HubDestination {
        world = world == null ? "" : world.trim();
    }

    public static HubDestination unconfigured() {
        return new HubDestination("", 0.0, 0.0, 0.0, 0.0f, 0.0f);
    }

    public static HubDestination from(ConfigSource source) {
        String world = source.getString("hub.world", "");
        if (world == null || world.isBlank()) return unconfigured();
        return new HubDestination(world, source.getDouble("hub.x", 0.0), source.getDouble("hub.y", 0.0),
                source.getDouble("hub.z", 0.0), (float) source.getDouble("hub.yaw", 0.0),
                (float) source.getDouble("hub.pitch", 0.0));
    }

    public boolean isConfigured() {
        return !world.isEmpty();
    }

    /** Rejects NaN/infinite coordinates before they reach Bukkit's teleport API. */
    public boolean hasFiniteCoordinates() {
        return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
                && Float.isFinite(yaw) && Float.isFinite(pitch);
    }

    /** A configured point is usable only while its coordinates are valid and its world is loaded. */
    public boolean isAvailable(Predicate<String> loadedWorld) {
        return isConfigured() && hasFiniteCoordinates()
                && Objects.requireNonNull(loadedWorld).test(world);
    }
}
