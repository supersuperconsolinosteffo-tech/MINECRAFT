package dev.maceroulette.core;

import java.util.Collection;
import java.util.Optional;

/** Validates that a 50-cube surface cannot cut through another configured arena or waiting region. */
public final class SpectatorBoundaryPolicy {
    public enum RegionKind { OTHER_ARENA, OTHER_WAITING_AREA, OWN_WAITING_AREA }

    public record Conflict(int slotId, RegionKind regionKind) { }
    public record Bounds(double minX, double maxX, double minY, double maxY, double minZ, double maxZ) {
        public boolean contains(double x, double y, double z) {
            return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
        }
        public double clampX(double x) { return Math.max(minX, Math.min(maxX, x)); }
        public double clampY(double y) { return Math.max(minY, Math.min(maxY, y)); }
        public double clampZ(double z) { return Math.max(minZ, Math.min(maxZ, z)); }
    }
    public record Region(String world, double x, double yMin, double yMax,
                         double z, double radius, RegionKind kind) { }

    private SpectatorBoundaryPolicy() { }

    /** Player-space bounds stop noclip spectators at the inner face of the six Barrier surfaces. */
    public static Bounds bounds(double centerX, double centerY, double centerZ) {
        int minX = (int) Math.floor(centerX) - BarrierGeometry.SPECTATOR_HALF;
        int minY = (int) Math.floor(centerY) - BarrierGeometry.SPECTATOR_HALF;
        int minZ = (int) Math.floor(centerZ) - BarrierGeometry.SPECTATOR_HALF;
        int maxX = minX + BarrierGeometry.SPECTATOR_SIDE - 1;
        int maxY = minY + BarrierGeometry.SPECTATOR_SIDE - 1;
        int maxZ = minZ + BarrierGeometry.SPECTATOR_SIDE - 1;
        return new Bounds(minX + 1.01, maxX - 0.01, minY + 1.01, maxY - 0.01,
                minZ + 1.01, maxZ - 0.01);
    }

    public static Optional<Conflict> conflict(ArenaSlot candidate, Collection<ArenaSlot> slots,
                                               double arenaRadius, double lobbyRadius,
                                               int floorThickness, int clearAboveHeight) {
        if (candidate == null || !candidate.centerConfigured()) return Optional.empty();
        int cx = (int) Math.floor(candidate.centerX());
        int cy = (int) Math.floor(candidate.centerY());
        int cz = (int) Math.floor(candidate.centerZ());
        int minX = cx - BarrierGeometry.SPECTATOR_HALF;
        int maxX = minX + BarrierGeometry.SPECTATOR_SIDE - 1;
        int minY = cy - BarrierGeometry.SPECTATOR_HALF;
        int maxY = minY + BarrierGeometry.SPECTATOR_SIDE - 1;
        int minZ = cz - BarrierGeometry.SPECTATOR_HALF;
        int maxZ = minZ + BarrierGeometry.SPECTATOR_SIDE - 1;

        // The candidate's arena is deliberately enclosed by its own boundary. Its own waiting area
        // is not: its perimeter walls must never overwrite the lobby structure.
        if (candidate.lobbyConfigured()) {
            Region ownLobby = lobby(candidate, lobbyRadius, RegionKind.OWN_WAITING_AREA);
            if (touchesCubeSurface(ownLobby, candidate.world(), minX, maxX, minY, maxY, minZ, maxZ)) {
                return Optional.of(new Conflict(candidate.id(), RegionKind.OWN_WAITING_AREA));
            }
        }
        for (ArenaSlot other : slots) {
            if (other.id() == candidate.id()) continue;
            if (other.centerConfigured() && touchesCubeSurface(
                    arena(other, arenaRadius, floorThickness, clearAboveHeight),
                    candidate.world(), minX, maxX, minY, maxY, minZ, maxZ)) {
                return Optional.of(new Conflict(other.id(), RegionKind.OTHER_ARENA));
            }
            if (other.lobbyConfigured() && touchesCubeSurface(lobby(other, lobbyRadius, RegionKind.OTHER_WAITING_AREA),
                    candidate.world(), minX, maxX, minY, maxY, minZ, maxZ)) {
                return Optional.of(new Conflict(other.id(), RegionKind.OTHER_WAITING_AREA));
            }
        }
        return Optional.empty();
    }

    private static Region arena(ArenaSlot slot, double radius, int floorThickness, int clearAboveHeight) {
        double floor = Math.floor(slot.centerY());
        return new Region(slot.world(), slot.centerX(), floor - Math.max(1, floorThickness),
                floor + Math.max(1, clearAboveHeight), slot.centerZ(), radius, RegionKind.OTHER_ARENA);
    }

    private static Region lobby(ArenaSlot slot, double radius, RegionKind kind) {
        double floor = Math.floor(slot.lobbyY());
        return new Region(slot.lobbyWorld(), slot.lobbyX(), floor - 1.0, floor + 4.0,
                slot.lobbyZ(), radius, kind);
    }

    private static boolean touchesCubeSurface(Region region, String cubeWorld,
                                              int minX, int maxX, int minY, int maxY, int minZ, int maxZ) {
        if (region.world() == null || region.world().isBlank() || cubeWorld == null
                || !region.world().equalsIgnoreCase(cubeWorld)) return false;
        double dx = Math.min(Math.hypot(region.x() - minX,
                        Math.max(minZ - region.z(), Math.max(0.0, region.z() - maxZ))),
                Math.hypot(region.x() - maxX,
                        Math.max(minZ - region.z(), Math.max(0.0, region.z() - maxZ))));
        double dz = Math.min(Math.hypot(region.z() - minZ,
                        Math.max(minX - region.x(), Math.max(0.0, region.x() - maxX))),
                Math.hypot(region.z() - maxZ,
                        Math.max(minX - region.x(), Math.max(0.0, region.x() - maxX))));
        double horizontalDistance = Math.min(dx, dz);
        double verticalGap = region.yMax() < minY ? minY - region.yMax()
                : region.yMin() > maxY ? region.yMin() - maxY : 0.0;
        return Math.hypot(horizontalDistance, verticalGap) <= region.radius();
    }
}
