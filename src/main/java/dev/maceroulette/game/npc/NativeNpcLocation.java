package dev.maceroulette.game.npc;

import org.bukkit.Location;
import org.bukkit.World;

/** Persistable exact location and facing for the plugin-owned NPC. */
public record NativeNpcLocation(String world, double x, double y, double z, float yaw, float pitch) {
    public NativeNpcLocation {
        if (world == null || world.isBlank()) throw new IllegalArgumentException("world is required");
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || !Float.isFinite(yaw) || !Float.isFinite(pitch)) {
            throw new IllegalArgumentException("NPC coordinates and orientation must be finite");
        }
    }

    public static NativeNpcLocation capture(Location location) {
        if (location == null || location.getWorld() == null) {
            throw new IllegalArgumentException("NPC location needs a world");
        }
        return new NativeNpcLocation(location.getWorld().getName(), location.getX(), location.getY(),
                location.getZ(), location.getYaw(), location.getPitch());
    }

    public Location toLocation(World loadedWorld) {
        if (loadedWorld == null || !world.equalsIgnoreCase(loadedWorld.getName())) return null;
        return new Location(loadedWorld, x, y, z, yaw, pitch);
    }
}
