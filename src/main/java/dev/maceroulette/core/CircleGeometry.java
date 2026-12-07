package dev.maceroulette.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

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
        return spawnLayout(count, center, spawnRadius, 0.0);
    }

    /**
     * The same ring, rotated by {@code angleOffset}.
     *
     * <p>Every round picks a new offset, so the formation does not sit on the same compass points
     * twice: without it a player could memorize "the one at the north slot is the assassin". The
     * offset is applied to the whole ring at once, so the spacing between neighbours, the 2N slot
     * structure and the mirror relation ({@code Q = 2C - P}) are all unchanged - only the rotation
     * of the pattern is different.</p>
     *
     * @param angleOffset rotation of the complete formation in radians
     */
    public static List<SpawnPoint> spawnLayout(int count, Vec2 center, double spawnRadius,
                                               double angleOffset) {
        List<SpawnPoint> points = new ArrayList<>();
        if (count <= 0) {
            return points;
        }
        double radius = Math.max(1.0, spawnRadius);
        double step = spawnAngleStep(count);
        for (int i = 0; i < count; i++) {
            double angle = step * i + angleOffset;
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
     * A complete round formation: a randomised ring plus the assignment of the living players to it.
     *
     * <p>Two independent randomisation dimensions are applied (see the design note on
     * {@link Formation}):</p>
     *
     * <ol>
     *   <li>the whole ring is rotated by a fresh random angle, and</li>
     *   <li>the players are shuffled across the player slots of that ring.</li>
     * </ol>
     *
     * <p>What is <em>not</em> randomised is the geometry: the {@code 2N} slots, their equal spacing
     * and the mirror rule. A clone is always the reflection of its own owner, so it is never placed
     * independently.</p>
     *
     * @param count    number of living players
     * @param center   arena center
     * @param radius   spawn radius for this round
     * @param playerIds the players, in any order
     * @param random   the source of randomness (seeded in tests)
     */
    public static Formation formation(int count, Vec2 center, double radius,
                                      List<UUID> playerIds, Random random) {
        if (count <= 0 || playerIds == null || playerIds.isEmpty()) {
            return new Formation(0.0, List.of(), List.of());
        }
        int players = Math.min(count, playerIds.size());
        double angleOffset = random.nextDouble() * 2.0 * Math.PI;
        List<SpawnPoint> ring = spawnLayout(players, center, radius, angleOffset);
        // Shuffle the players over the player slots: two rounds in a row must not hand the same
        // player the same slot. The clone slots are derived from the ring, never shuffled.
        List<UUID> order = new ArrayList<>(playerIds.subList(0, players));
        java.util.Collections.shuffle(order, random);
        return new Formation(angleOffset, ring, order);
    }

    /**
     * One round's formation: the rotation that was used, the ring it produced and the player order
     * that maps onto {@code ring.get(i)}.
     *
     * @param angleOffset  rotation of the ring in radians, already normalised to [0, 2*PI)
     * @param slots        the {@code N} player positions, in ring order
     * @param playerOrder  the players, positioned at {@code slots.get(i)}
     */
    public record Formation(double angleOffset, List<SpawnPoint> slots, List<UUID> playerOrder) {

        /** The spawn point assigned to {@code player}, or {@code null} when not in this round. */
        public SpawnPoint slotOf(UUID player) {
            int index = playerOrder.indexOf(player);
            return index < 0 || index >= slots.size() ? null : slots.get(index);
        }

        /** The mirrored position of {@code player}'s clone ({@code Q = 2C - P}). */
        public Vec2 cloneOf(UUID player, Vec2 center) {
            SpawnPoint slot = slotOf(player);
            return slot == null ? null : mirror(new Vec2(slot.x(), slot.z()), center);
        }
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
