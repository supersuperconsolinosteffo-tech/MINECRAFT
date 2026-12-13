package dev.maceroulette.core;

import java.util.Collection;
import java.util.OptionalInt;

/** Pure deterministic eligibility and selection rules for auto-allocation between match runtimes. */
public final class MatchAllocationPolicy {
    public record Candidate(int id, GameState state, int queued, int capacity,
                            boolean hasSession, boolean resetComplete) { }

    private MatchAllocationPolicy() { }

    public static boolean eligible(Candidate candidate, int excludedId) {
        return candidate != null
                && candidate.id() != excludedId
                && candidate.resetComplete()
                && !candidate.hasSession()
                && candidate.queued() >= 0
                && candidate.capacity() > candidate.queued()
                && (candidate.state() == GameState.WAITING || candidate.state() == GameState.COUNTDOWN);
    }

    /** Returns the lowest eligible instance ID, independent of collection iteration order. */
    public static OptionalInt choose(Collection<Candidate> candidates, int excludedId) {
        return candidates.stream()
                .filter(candidate -> eligible(candidate, excludedId))
                .mapToInt(Candidate::id)
                .min();
    }

    public static Candidate snapshot(int id, GameState state, int queued, int capacity,
                                     boolean hasSession, boolean resetComplete) {
        return new Candidate(id, state, queued, capacity, hasSession, resetComplete);
    }
}
