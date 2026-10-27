package dev.maceroulette.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Deterministic, pure generation of the circular arena.
 *
 * <p>All positions are computed from a mathematical circle (block <em>centres</em> are tested
 * against the radius), so the result is a real disc and not a rounded square. The same code is
 * used for the initial build and for the shrink step, which guarantees both are consistent.</p>
 */
public final class ArenaPlan {

    private ArenaPlan() {
    }

    /**
     * Full platform for the given radius.
     *
     * @param centerX   arena center X
     * @param centerZ   arena center Z
     * @param radius    platform radius in blocks (block centres are used)
     * @param floorY    Y of the walkable floor layer
     * @param ringEvery draw a marker ring every N blocks (0 disables)
     * @param thickness how many solid layers below the floor (>= 1)
     */
    public static List<PlannedBlock> buildPlatform(double centerX, double centerZ, double radius,
                                                   int floorY, int ringEvery, int thickness) {
        List<PlannedBlock> out = new ArrayList<>();
        int minX = (int) Math.floor(centerX - radius - 1);
        int maxX = (int) Math.ceil(centerX + radius + 1);
        int minZ = (int) Math.floor(centerZ - radius - 1);
        int maxZ = (int) Math.ceil(centerZ + radius + 1);
        double rimBand = 1.0;

        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                double bx = x + 0.5;
                double bz = z + 0.5;
                double dx = bx - centerX;
                double dz = bz - centerZ;
                double dist = Math.sqrt(dx * dx + dz * dz);
                if (dist > radius) {
                    continue;
                }
                BlockRole role = roleFor(dist, radius, ringEvery, rimBand);
                out.add(new PlannedBlock(new BlockPos(x, floorY, z), role));
                for (int layer = 1; layer <= thickness; layer++) {
                    out.add(new PlannedBlock(new BlockPos(x, floorY - layer, z), BlockRole.UNDERSIDE));
                }
            }
        }
        return dedupe(out);
    }

    private static BlockRole roleFor(double dist, double radius, int ringEvery, double rimBand) {
        if (dist <= 1.75) {
            return BlockRole.CENTER_CORE;
        }
        if (dist <= 3.2) {
            return BlockRole.CENTER_INLAY;
        }
        if (dist >= radius - rimBand) {
            return BlockRole.RIM;
        }
        int band = (int) Math.ceil(dist);
        if (ringEvery > 0 && band % ringEvery == 0) {
            return BlockRole.RING_MARKER;
        }
        return (band % 2 == 0) ? BlockRole.FLOOR_PRIMARY : BlockRole.FLOOR_SECONDARY;
    }

    /**
     * Blocks that must be removed when shrinking from {@code oldRadius} to {@code newRadius}.
     * Only the annulus inside the old disc and outside the new disc is touched - nothing outside
     * the managed arena is ever deleted.
     */
    public static List<BlockPos> shrinkRemoval(double centerX, double centerZ, double oldRadius,
                                               double newRadius, int floorY, int thickness) {
        if (newRadius >= oldRadius) {
            return List.of();
        }
        List<BlockPos> out = new ArrayList<>();
        int minX = (int) Math.floor(centerX - oldRadius - 1);
        int maxX = (int) Math.ceil(centerX + oldRadius + 1);
        int minZ = (int) Math.floor(centerZ - oldRadius - 1);
        int maxZ = (int) Math.ceil(centerZ + oldRadius + 1);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                double dx = (x + 0.5) - centerX;
                double dz = (z + 0.5) - centerZ;
                double dist = Math.sqrt(dx * dx + dz * dz);
                if (dist <= oldRadius && dist > newRadius) {
                    out.add(new BlockPos(x, floorY, z));
                    for (int layer = 1; layer <= thickness; layer++) {
                        out.add(new BlockPos(x, floorY - layer, z));
                    }
                }
            }
        }
        return out;
    }

    /** Blocks that form the visible edge ring of the platform. */
    public static List<PlannedBlock> rimRing(double centerX, double centerZ, double radius, int floorY) {
        List<PlannedBlock> out = new ArrayList<>();
        int minX = (int) Math.floor(centerX - radius - 1);
        int maxX = (int) Math.ceil(centerX + radius + 1);
        int minZ = (int) Math.floor(centerZ - radius - 1);
        int maxZ = (int) Math.ceil(centerZ + radius + 1);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                double dx = (x + 0.5) - centerX;
                double dz = (z + 0.5) - centerZ;
                double dist = Math.sqrt(dx * dx + dz * dz);
                if (dist <= radius && dist >= radius - 1.0) {
                    out.add(new PlannedBlock(new BlockPos(x, floorY, z), BlockRole.RIM));
                }
            }
        }
        return out;
    }

    /** All block positions the arena manages (floor layers only) for a given radius. */
    public static List<BlockPos> managedVolume(double centerX, double centerZ, double radius,
                                               int floorY, int thickness) {
        List<BlockPos> out = new ArrayList<>();
        int minX = (int) Math.floor(centerX - radius - 1);
        int maxX = (int) Math.ceil(centerX + radius + 1);
        int minZ = (int) Math.floor(centerZ - radius - 1);
        int maxZ = (int) Math.ceil(centerZ + radius + 1);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                double dx = (x + 0.5) - centerX;
                double dz = (z + 0.5) - centerZ;
                if (Math.sqrt(dx * dx + dz * dz) <= radius) {
                    out.add(new BlockPos(x, floorY, z));
                    for (int layer = 1; layer <= thickness; layer++) {
                        out.add(new BlockPos(x, floorY - layer, z));
                    }
                }
            }
        }
        return out;
    }

    private static List<PlannedBlock> dedupe(List<PlannedBlock> blocks) {
        Map<Long, PlannedBlock> map = new LinkedHashMap<>();
        for (PlannedBlock block : blocks) {
            map.putIfAbsent(block.pos().key(), block);
        }
        return new ArrayList<>(map.values());
    }
}
