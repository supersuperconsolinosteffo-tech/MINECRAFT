package dev.maceroulette.network.domain;

/** Stable, deterministic numeric identity for one logical match. */
public record MatchId(int value) implements Comparable<MatchId> {

    public MatchId {
        if (value < 1) {
            throw new IllegalArgumentException("match id must be positive");
        }
    }

    @Override
    public int compareTo(MatchId other) {
        return Integer.compare(value, other.value);
    }
}
