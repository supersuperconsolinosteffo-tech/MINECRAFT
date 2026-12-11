package dev.maceroulette.network.domain;

import java.util.Objects;
import java.util.Optional;

/** Allocation decision for an eliminated player; this result never performs a server transfer. */
public record PlayAgainResult(Status status, MatchId sourceMatch,
        Optional<MatchId> targetMatch, Optional<ReservationToken> reservation) {

    public enum Status {
        RESERVED_EXISTING,
        RESERVED_NEW,
        RESERVATION_PENDING,
        SPECTATOR_FALLBACK,
        SOURCE_NOT_FOUND,
        PLAYER_NOT_ELIGIBLE,
        ALLOCATION_BLOCKED
    }

    public PlayAgainResult {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(sourceMatch, "sourceMatch");
        Objects.requireNonNull(targetMatch, "targetMatch");
        Objects.requireNonNull(reservation, "reservation");
    }

    static PlayAgainResult reserved(Status status, MatchId source, ReservationToken token) {
        return new PlayAgainResult(status, source, Optional.of(token.matchId()), Optional.of(token));
    }

    static PlayAgainResult fallback(MatchId source) {
        return new PlayAgainResult(Status.SPECTATOR_FALLBACK, source, Optional.empty(), Optional.empty());
    }

    static PlayAgainResult blocked(Status status, MatchId source) {
        return new PlayAgainResult(status, source, Optional.empty(), Optional.empty());
    }
}
