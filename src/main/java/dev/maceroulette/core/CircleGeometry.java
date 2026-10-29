package dev.maceroulette.core;

import java.util.ArrayList;
import java.util.List;

/**
 * All circular-arena math in one tested place: reflection of positions and orientation,
 * inside/outside tests, safe clamping and the evenly distributed spawn layout.
 */
public final class CircleGeometry {

    private CircleGeometry() {
    }

    /** Q = 2C - P. The mirror image of a point across the arena center. */
    public static Vec2 mirror(Vec2 point, Vec2 center) {
        return new Vec2(2.0 * center.x() - point.x(), 2.0 * center.z() - point.z());
    }

    /**
     * Mirrored yaw for a reflection through the arena center.
     * A horizontal reflection maps a facing direction onto its opposite, so the yaw is rotated
     * by 180 degrees (never copied unchanged - the clone must look like a mirror image).
     */
    public static float mirrorYaw(float yaw) {
        return normalizeYaw(yaw + 180.0f);
    }

    /** Normalizes an angle to the vanilla range (-180, 180]. */
    public static float normalizeYaw(float yaw) {
        float result = yaw % 360.0f;
        if (result >= 180.0f) {
            result -= 360.0f;
        }
        if (result < -180.0f) {
            result += 360.0f;
        }
        return result;
    }

    /** Pitch is preserved by a horizontal reflection (looking up still looks up). */
    public static float mirrorPitch(float pitch) {
        if (pitch > 90.0f) {
            return 90.0f;
        }
        return Math.max(pitch, -90.0f);
    }

    public static double distance(Vec2 point, Vec2 center) {
        return point.distanceTo(center);
    }

    public static boolean inside(Vec2 point, Vec2 center, double radius) {
        return distance(point, center) <= radius;
    }

    public static boolean inside(double x, double z, double centerX, double centerZ, double radius) {
        double dx = x - centerX;
        double dz = z - centerZ;
        return dx * dx + dz * dz <= radius * radius;
    }

    /** Clamps a point into the disc, keeping a safety margin from the edge. */
    public static Vec2 clampInside(Vec2 point, Vec2 center, double radius, double margin) {
        double maxRadius = Math.max(0.0, radius - Math.max(0.0, margin));
        double dx = point.x() - center.x();
        double dz = point.z() - center.z();
        double dist = Math.sqrt(dx * dx + dz * dz);
        if (dist <= maxRadius || dist < 1.0E-6) {
            return point;
        }
        double scale = maxRadius / dist;
        return new Vec2(center.x() + dx * scale, center.z() + dz * scale);
    }

    /**
     * Number of distinct positions on the spawn ring for {@code players} real players.
     *
     * <p>The ring has <strong>2N</strong> slots, because every player is accompanied by a clone at
     * the diametrically opposite point. Players and clones therefore never share a position.</p>
     */
    public static int spawnSlots(int players) {
        return Math.max(0, players) * 2;
    }

    /**
     * Angle step between two neighbouring positions on the 2N slot ring.
     *
     * @param players number of <em>real</em> players in the round
     */
    public static double spawnAngleStep(int players) {
        return players <= 0 ? 0.0 : 2.0 * Math.PI / spawnSlots(players);
    }

    /**
     * Spawn points for {@code count} players on a single alternating ring.
     *
     * <p>With N players there are 2N visually distinct positions on one circle, spaced
     * {@code 2*PI/(2N)} apart: the players occupy the N consecutive slots {@code 0..N-1} and their
     * clones - which the reflection rule places at {@code Q = 2C - P}, i.e. exactly half a turn
     * away - occupy the N consecutive slots {@code N..2N-1}. The result is one clean
     * {@code P0 P1 ... P(N-1) C0 C1 ... C(N-1)} ring.</p>
     *
     * <p>This deliberately does <em>not</em> spread the players over the full circle at
     * {@code 2*PI*i/N}: with an even player count that puts every clone exactly on top of another
     * real player, which is what made players look like they spawned "where an opponent's clone
     * should be".</p>
     *
     * @param count       number of real players (1..8)
     * @param center      arena center
     * @param spawnRadius base spawn radius (already inset from the platform edge)
     */
    public static List<SpawnPoint> spawnLayout(int count, Vec2 center, double spawnRadius) {
        List<SpawnPoint> points = new ArrayList<>();
        if (count <= 0) {
            return points;
        }
        double radius = Math.max(1.0, spawnRadius);
        double step = spawnAngleStep(count);
        for (int i = 0; i < count; i++) {
            double angle = step * i;
            double x = center.x() + radius * Math.cos(angle);
            double z = center.z() + radius * Math.sin(angle);
            // Face the arena center (Minecraft yaw: 0 = south/+Z, 90 = west/-X,
            // look vector = (-sin(yaw), cos(yaw))).
            float yaw = (float) Math.toDegrees(Math.atan2(x - center.x(), center.z() - z));
            points.add(new SpawnPoint(i, angle, radius, x, z, normalizeYaw(yaw)));
        }
        return points;
    }

    /**
     * Position of the clone that belongs to slot {@code playerSlot} of a {@code players}-player
     * round, mirrored through the arena centre. Used by the tests to prove that the ring has no
     * overlapping player/clone pair.
     */
    public static Vec2 cloneSlot(int playerSlot, int players, Vec2 center, double spawnRadius) {
        List<SpawnPoint> layout = spawnLayout(players, center, spawnRadius);
        if (playerSlot < 0 || playerSlot >= layout.size()) {
            return null;
        }
        SpawnPoint point = layout.get(playerSlot);
        return mirror(new Vec2(point.x(), point.z()), center);
    }
}
