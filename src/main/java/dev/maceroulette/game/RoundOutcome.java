package dev.maceroulette.game;

/** How the single attempt of a round ended. */
public enum RoundOutcome {
    /** The assassin hit a real, living opponent with the mace. */
    HIT_REAL_PLAYER,
    /** The assassin struck a mirrored clone. */
    HIT_CLONE,
    /** The attack window expired without a hit. */
    TIMEOUT,
    /** The assassin disconnected. */
    ASSASSIN_LEFT,
    /** The assassin fell into the void. */
    ASSASSIN_DIED,
    /** The match was decided before the attempt happened. */
    MATCH_DECIDED
}
