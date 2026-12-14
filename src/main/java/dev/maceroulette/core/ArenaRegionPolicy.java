package dev.maceroulette.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

/** Conservative horizontal arena/lobby footprint checks with an 8-block clearance buffer. */
public final class ArenaRegionPolicy {
    public static final double SAFETY_BUFFER = 8.0;

    public enum ConflictType { OTHER_SLOT, OWN_ARENA_AND_WAITING_LOBBY }

    /** Identifies which configured footprints conflict, so setup can report a useful diagnosis. */
    public record Conflict(ConflictType type, int slotId, double actualDistance, double requiredDistance) { }

    public record Region(int id, String world, double x, double z, double radius) { }

    private ArenaRegionPolicy() { }

    /**
     * Detect overlaps for every configured half of a slot, including incomplete slots. This keeps
     * a partial location reserved before its second location is entered and before any generation.
     * A slot is never compared to itself as a second slot; its own arena/lobby separation is checked
     * separately and reported as such.
     */
    public static Optional<Conflict> conflict(ArenaSlot candidate, Collection<ArenaSlot> configured,
                                              double arenaRadius, double lobbyRadius) {
        List<Region> proposed = regions(candidate, arenaRadius, lobbyRadius);
        for (ArenaSlot other : configured) {
            if (other.id() == candidate.id()) continue;
            for (Region first : proposed) {
                for (Region second : regions(other, arenaRadius, lobbyRadius)) {
                    double distance = distance(first, second);
                    double required = requiredDistance(first, second);
                    if (distance < required) {
                        return Optional.of(new Conflict(ConflictType.OTHER_SLOT, other.id(), distance, required));
                    }
                }
            }
        }
        if (candidate.centerConfigured() && candidate.lobbyConfigured()) {
            Region arena = new Region(candidate.id(), candidate.world(), candidate.centerX(),
                    candidate.centerZ(), arenaRadius);
            Region lobby = new Region(candidate.id(), candidate.lobbyWorld(), candidate.lobbyX(),
                    candidate.lobbyZ(), lobbyRadius);
            double distance = distance(arena, lobby);
            double required = requiredDistance(arena, lobby);
            if (distance < required) {
                return Optional.of(new Conflict(ConflictType.OWN_ARENA_AND_WAITING_LOBBY,
                        candidate.id(), distance, required));
            }
        }
        return Optional.empty();
    }

    /** Compatibility helper used by callers that only need the conflicting slot ID. */
    public static OptionalInt overlappingSlot(ArenaSlot candidate, Collection<ArenaSlot> configured,
                                              double arenaRadius, double lobbyRadius) {
        Optional<Conflict> conflict = conflict(candidate, configured, arenaRadius, lobbyRadius);
        return conflict.isEmpty() ? OptionalInt.empty() : OptionalInt.of(conflict.get().slotId());
    }

    public static double requiredDistance(double arenaRadius, double lobbyRadius) {
        return arenaRadius + lobbyRadius + SAFETY_BUFFER;
    }

    private static double requiredDistance(Region first, Region second) {
        return first.radius() + second.radius() + SAFETY_BUFFER;
    }

    private static double distance(Region first, Region second) {
        if (!first.world().equalsIgnoreCase(second.world())) return Double.POSITIVE_INFINITY;
        return Math.hypot(first.x() - second.x(), first.z() - second.z());
    }

    private static List<Region> regions(ArenaSlot slot, double arenaRadius, double lobbyRadius) {
        List<Region> regions = new ArrayList<>(2);
        if (slot.centerConfigured() && !slot.world().isBlank()) {
            regions.add(new Region(slot.id(), slot.world(), slot.centerX(), slot.centerZ(), arenaRadius));
        }
        if (slot.lobbyConfigured() && !slot.lobbyWorld().isBlank()) {
            regions.add(new Region(slot.id(), slot.lobbyWorld(), slot.lobbyX(), slot.lobbyZ(), lobbyRadius));
        }
        return regions;
    }
}
