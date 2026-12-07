package dev.maceroulette.util;

import org.bukkit.util.Vector;

/**
 * Ray/axis-aligned-box maths used by the swing-based attack detection.
 *
 * <p>The server can suppress {@code EntityDamageEvent}s for entities a client cannot "pick"
 * (armour stands behave differently across versions and game modes), so "the assassin hit a
 * mirror image" is also resolved from the arm-swing packet and the authoritative clone position.
 * The maths below is the standard slab test: it returns the distance along the ray at which the
 * box is entered, or {@code -1} when the ray misses.</p>
 */
public final class RayCast {

    private RayCast() {
    }

    /**
     * Distance from {@code origin} along {@code direction} to the given box, or {@code -1} when the
     * ray does not intersect the box within {@code maxDistance}.
     */
    public static double boxDistance(Vector origin, Vector direction, Vector min, Vector max, double maxDistance) {
        double tMin = 0.0;
        double tMax = maxDistance;
        double[] o = {origin.getX(), origin.getY(), origin.getZ()};
        double[] d = {direction.getX(), direction.getY(), direction.getZ()};
        double[] lo = {min.getX(), min.getY(), min.getZ()};
        double[] hi = {max.getX(), max.getY(), max.getZ()};
        for (int axis = 0; axis < 3; axis++) {
            double dir = d[axis];
            if (Math.abs(dir) < 1.0E-8) {
                if (o[axis] < lo[axis] || o[axis] > hi[axis]) {
                    return -1;
                }
                continue;
            }
            double inv = 1.0 / dir;
            double t1 = (lo[axis] - o[axis]) * inv;
            double t2 = (hi[axis] - o[axis]) * inv;
            if (t1 > t2) {
                double swap = t1;
                t1 = t2;
                t2 = swap;
            }
            tMin = Math.max(tMin, t1);
            tMax = Math.min(tMax, t2);
            if (tMin > tMax) {
                return -1;
            }
        }
        return tMin;
    }

    /** Box of a player-sized body (0.6 x 1.8) standing at {@code feet}. */
    public static Vector[] bodyBox(org.bukkit.Location feet, double width, double height) {
        double half = width / 2.0;
        Vector min = new Vector(feet.getX() - half, feet.getY(), feet.getZ() - half);
        Vector max = new Vector(feet.getX() + half, feet.getY() + height, feet.getZ() + half);
        return new Vector[] {min, max};
    }
}
