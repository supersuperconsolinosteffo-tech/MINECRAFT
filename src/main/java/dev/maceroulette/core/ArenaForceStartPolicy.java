package dev.maceroulette.core;

/** Pure guard policy for an arena-addressed administrative force start. */
public final class ArenaForceStartPolicy {
    public enum Decision {
        START, WRONG_ARENA, UNAVAILABLE, NOT_WAITING, TOO_FEW, TOO_MANY
    }

    private ArenaForceStartPolicy() { }

    /**
     * Confirms the requested slot is the exact ready instance and is idle/waiting, then applies
     * the forced-start participant floor and that arena's configured capacity.
     */
    public static Decision evaluate(int requestedId, int instanceId, boolean ready,
            GameState state, boolean activeSession, int eligiblePlayers, int maxPlayers) {
        if (requestedId < 1 || requestedId > 8 || requestedId != instanceId) {
            return Decision.WRONG_ARENA;
        }
        if (!ready) return Decision.UNAVAILABLE;
        if (state == null || activeSession
                || (state != GameState.WAITING && state != GameState.COUNTDOWN)) {
            return Decision.NOT_WAITING;
        }
        if (eligiblePlayers < StartPolicy.FORCE_MINIMUM) return Decision.TOO_FEW;
        if (maxPlayers > 0 && eligiblePlayers > maxPlayers) return Decision.TOO_MANY;
        return Decision.START;
    }
}
