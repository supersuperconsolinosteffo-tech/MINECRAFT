package dev.maceroulette.core;

/** Persisted manual arena slot. Each slot is independently configured and explicitly generated. */
public record ArenaSlot(int id, String world, double centerX, double centerY, double centerZ,
                        String lobbyWorld, double lobbyX, double lobbyY, double lobbyZ,
                        float lobbyYaw, float lobbyPitch,
                        boolean centerConfigured, boolean lobbyConfigured, boolean generated) {
    public static final int MIN_ID = 1;
    public static final int MAX_ID = 8;

    public ArenaSlot {
        if (!validId(id)) throw new IllegalArgumentException("Arena ID must be from 1 through 8");
        world = world == null ? "" : world.trim();
        lobbyWorld = lobbyWorld == null ? "" : lobbyWorld.trim();
        if (!centerConfigured || !lobbyConfigured) generated = false;
    }

    public static boolean validId(int id) {
        return id >= MIN_ID && id <= MAX_ID;
    }

    public boolean configured() {
        return centerConfigured && lobbyConfigured && !world.isBlank() && !lobbyWorld.isBlank();
    }

    public boolean ready() {
        return configured() && generated;
    }

    public ArenaSlot withCenter(String world, double x, double floorY, double z) {
        return new ArenaSlot(id, world, x, floorY, z, lobbyWorld, lobbyX, lobbyY, lobbyZ,
                lobbyYaw, lobbyPitch, true, lobbyConfigured, false);
    }

    public ArenaSlot withLobby(String world, double x, double y, double z, float yaw, float pitch) {
        return new ArenaSlot(id, this.world, centerX, centerY, centerZ, world, x, y, z,
                yaw, pitch, centerConfigured, true, false);
    }

    public ArenaSlot withGenerated(boolean generated) {
        return new ArenaSlot(id, world, centerX, centerY, centerZ, lobbyWorld, lobbyX, lobbyY, lobbyZ,
                lobbyYaw, lobbyPitch, centerConfigured, lobbyConfigured, generated);
    }

    public static ArenaSlot empty(int id) {
        return new ArenaSlot(id, "", 0.5, 100.0, 0.5, "", 0.5, 120.0, 40.5,
                180.0f, 0.0f, false, false, false);
    }
}
