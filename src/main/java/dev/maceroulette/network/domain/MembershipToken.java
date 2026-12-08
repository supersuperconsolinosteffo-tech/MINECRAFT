package dev.maceroulette.network.domain;

import java.util.Objects;

/** Opaque proof of one admitted membership; stale tokens cannot mutate a later attachment. */
public record MembershipToken(MatchId matchId, long matchGeneration, PlayerId playerId, long sequence) {

    public MembershipToken {
        Objects.requireNonNull(matchId, "matchId");
        Objects.requireNonNull(playerId, "playerId");
        if (matchGeneration < 1 || sequence < 1) {
            throw new IllegalArgumentException("generation and sequence must be positive");
        }
    }
}
