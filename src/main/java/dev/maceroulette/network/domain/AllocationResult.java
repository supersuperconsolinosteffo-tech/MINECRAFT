package dev.maceroulette.network.domain;

import java.util.Objects;
import java.util.Optional;

/** Result of reserving the lowest eligible match, with creation reported explicitly. */
public record AllocationResult(Status status, Optional<MatchId> matchId,
        Optional<ReservationToken> reservation) {

    public enum Status {
        RESERVED_EXISTING,
        RESERVED_NEW,
        NO_ELIGIBLE_MATCH,
        PLAYER_ALREADY_RESERVED,
        PLAYER_ALREADY_ATTACHED,
        INVALID_SOURCE,
        CREATION_EXHAUSTED,
        INSTANCE_LIMIT_REACHED
    }

    public AllocationResult {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(matchId, "matchId");
        Objects.requireNonNull(reservation, "reservation");
    }

    public static AllocationResult failure(Status status) {
        return new AllocationResult(status, Optional.empty(), Optional.empty());
    }

    static AllocationResult reserved(Status status, ReservationToken token) {
        return new AllocationResult(status, Optional.of(token.matchId()), Optional.of(token));
    }
}
