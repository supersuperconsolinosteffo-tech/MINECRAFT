package dev.maceroulette.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.OptionalInt;

/** Conservative horizontal arena/lobby footprint checks with an 8-block clearance buffer. */
public final class ArenaRegionPolicy {
    private static final double SAFETY_BUFFER = 8.0;

    public record Region(int id, String world, double x, double z, double radius) { }

    private ArenaRegionPolicy() { }

    /**
     * Detect overlaps for every configured half of a slot, including incomplete slots. This keeps
     * a partial location reserved before its second location is entered and before any generation.
     */
    public static OptionalInt overlappingSlot(ArenaSlot candidate, Collection<ArenaSlot> configured,
                                              double arenaRadius, double lobbyRadius) {
        List<Region> proposed = regions(candidate, arenaRadius, lobbyRadius);
        for (ArenaSlot other : configured) {
            if (other.id() == candidate.id()) continue;
            for (Region first : proposed) {
                for (Region second : regions(other, arenaRadius, lobbyRadius)) {
                    if (overlaps(first, second)) return OptionalInt.of(other.id());
                }
            }
        }
        if (candidate.centerConfigured() && candidate.lobbyConfigured()) {
            Region arena = new Region(candidate.id(), candidate.world(), candidate.centerX(),
                    candidate.centerZ(), arenaRadius);
            Region lobby = new Region(candidate.id(), candidate.lobbyWorld(), candidate.lobbyX(),
                    candidate.lobbyZ(), lobbyRadius);
            if (overlaps(arena, lobby)) return OptionalInt.of(candidate.id());
        }
        return OptionalInt.empty();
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

    private static boolean overlaps(Region first, Region second) {
        if (!first.world().equalsIgnoreCase(second.world())) return false;
        double required = first.radius() + second.radius() + SAFETY_BUFFER;
        return Math.hypot(first.x() - second.x(), first.z() - second.z()) < required;
    }
}
