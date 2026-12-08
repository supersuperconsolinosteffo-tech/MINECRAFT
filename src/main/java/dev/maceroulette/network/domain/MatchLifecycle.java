package dev.maceroulette.network.domain;

/** Lifecycle of a logical match, separate from the existing round-level {@code GameState}. */
public enum MatchLifecycle {
    WAITING,
    COUNTDOWN,
    STARTING,
    RUNNING,
    CLOSING,
    CLOSED;

    /** Reservations are accepted only before the countdown has completed. */
    public boolean acceptsReservations() {
        return this == WAITING || this == COUNTDOWN;
    }

    /** True only for the directed lifecycle edges supported by the domain. */
    public boolean canTransitionTo(MatchLifecycle next) {
        if (next == null || next == this) {
            return false;
        }
        return switch (this) {
            case WAITING -> next == COUNTDOWN || next == CLOSING;
            case COUNTDOWN -> next == WAITING || next == STARTING || next == CLOSING;
            case STARTING -> next == WAITING || next == RUNNING || next == CLOSING;
            case RUNNING -> next == CLOSING;
            case CLOSING -> next == CLOSED;
            case CLOSED -> false;
        };
    }
}
