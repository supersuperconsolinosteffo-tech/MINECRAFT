package dev.maceroulette.network.domain;

import java.util.Objects;

/** Opaque, deterministic proof of one reservation attempt in one match generation. */
public record ReservationToken(MatchId matchId, long matchGeneration, PlayerId playerId, long sequence) {

    public ReservationToken {
        Objects.requireNonNull(matchId, "matchId");
        Objects.requireNonNull(playerId, "playerId");
        if (matchGeneration < 1 || sequence < 1) {
            throw new IllegalArgumentException("generation and sequence must be positive");
        }
    }
}
