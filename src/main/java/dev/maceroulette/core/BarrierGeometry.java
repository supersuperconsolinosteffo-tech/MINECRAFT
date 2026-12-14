package dev.maceroulette.core;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Pure block-coordinate geometry for per-instance waiting walls and spectator boundary cubes. */
public final class BarrierGeometry {
    public static final int SPECTATOR_SIDE = 50;
    public static final int SPECTATOR_HALF = SPECTATOR_SIDE / 2;
    public static final int WAITING_WALL_HEIGHT = 4;

    private BarrierGeometry() { }

    /** Rectangular perimeter, closed on all four sides, excluding the playable interior. */
    public static List<BlockPos> waitingWalls(double centerX, int bottomY, double centerZ, int halfWidth) {
        if (halfWidth < 1) throw new IllegalArgumentException("halfWidth must be positive");
        int cx = (int) Math.floor(centerX);
        int cz = (int) Math.floor(centerZ);
        int minX = cx - halfWidth;
        int maxX = cx + halfWidth;
        int minZ = cz - halfWidth;
        int maxZ = cz + halfWidth;
        List<BlockPos> result = new ArrayList<>((halfWidth * 8) * WAITING_WALL_HEIGHT);
        for (int y = bottomY; y < bottomY + WAITING_WALL_HEIGHT; y++) {
            for (int x = minX; x <= maxX; x++) {
                result.add(new BlockPos(x, y, minZ));
                result.add(new BlockPos(x, y, maxZ));
            }
            for (int z = minZ + 1; z < maxZ; z++) {
                result.add(new BlockPos(minX, y, z));
                result.add(new BlockPos(maxX, y, z));
            }
        }
        return List.copyOf(result);
    }

    /**
     * Six surfaces of an exact 50-block cube. Coordinates are centered on the configured center
     * block; the interior is not filled.
     */
    public static List<BlockPos> spectatorCube(double centerX, double centerY, double centerZ) {
        int cx = (int) Math.floor(centerX);
        int cy = (int) Math.floor(centerY);
        int cz = (int) Math.floor(centerZ);
        int minX = cx - SPECTATOR_HALF;
        int maxX = minX + SPECTATOR_SIDE - 1;
        int minY = cy - SPECTATOR_HALF;
        int maxY = minY + SPECTATOR_SIDE - 1;
        int minZ = cz - SPECTATOR_HALF;
        int maxZ = minZ + SPECTATOR_SIDE - 1;
        LinkedHashSet<BlockPos> result = new LinkedHashSet<>();
        for (int y = minY; y <= maxY; y++) {
            for (int x = minX; x <= maxX; x++) {
                result.add(new BlockPos(x, y, minZ));
                result.add(new BlockPos(x, y, maxZ));
            }
            for (int z = minZ + 1; z < maxZ; z++) {
                result.add(new BlockPos(minX, y, z));
                result.add(new BlockPos(maxX, y, z));
            }
        }
        for (int x = minX + 1; x < maxX; x++) {
            for (int z = minZ + 1; z < maxZ; z++) {
                result.add(new BlockPos(x, minY, z));
                result.add(new BlockPos(x, maxY, z));
            }
        }
        return List.copyOf(result);
    }
}
