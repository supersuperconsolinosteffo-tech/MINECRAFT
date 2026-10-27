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
     * Evenly distributed spawn points.
     *
     * <p>Angles follow the canonical {@code angle = 2*PI*i/N} distribution. Because a mirror image
     * of an evenly spaced ring point lands exactly on another ring point for even player counts
     * (which would make two figures stand inside each other at match start), half of the players
     * are placed on a slightly smaller concentric band when the count is even. The distribution
     * stays symmetric and no spawn point overlaps a mirrored one.</p>
     *
     * @param count       number of players (1..8)
     * @param center      arena center
     * @param spawnRadius base spawn radius (already inset from the platform edge)
     * @param bandOffset  radial offset applied to the second half (>= 0)
     */
    public static List<SpawnPoint> spawnLayout(int count, Vec2 center, double spawnRadius, double bandOffset) {
        List<SpawnPoint> points = new ArrayList<>();
        if (count <= 0) {
            return points;
        }
        boolean even = count % 2 == 0;
        double safeBand = Math.max(0.0, bandOffset);
        for (int i = 0; i < count; i++) {
            double angle = 2.0 * Math.PI * i / count;
            double radius = (even && i >= count / 2) ? spawnRadius - safeBand : spawnRadius;
            if (radius < 1.5) {
                radius = safeBand >= 0 ? Math.max(1.5, spawnRadius * 0.55) : radius;
            }
            double x = center.x() + radius * Math.cos(angle);
            double z = center.z() + radius * Math.sin(angle);
            // Face the arena center (Minecraft yaw: 0 = south/+Z, 90 = west/-X,
            // look vector = (-sin(yaw), cos(yaw))).
            float yaw = (float) Math.toDegrees(Math.atan2(x - center.x(), center.z() - z));
            points.add(new SpawnPoint(i, angle, radius, x, z, normalizeYaw(yaw)));
        }
        return points;
    }
}
