package dev.maceroulette.core;

/**
 * Decides whether a match may start, for a normal start and for the administrative
 * {@code /maceroulette forcestart}.
 *
 * <p>Pure on purpose (no Bukkit types) so every rule can be asserted headlessly. The rules are:</p>
 * <ul>
 *   <li>an empty queue can never start a match, forced or not;</li>
 *   <li>the configured maximum is never exceeded;</li>
 *   <li>a normal start needs {@code match.min-players};</li>
 *   <li>a forced start deliberately ignores that minimum, but never drops below
 *       {@link #ABSOLUTE_MINIMUM}: with a single participant there is no possible target, no
 *       assassin to draw and {@code MatchSession.winner()} would declare the winner instantly, so
 *       such a "match" would be a broken no-op rather than a game.</li>
 * </ul>
 */
public final class StartPolicy {

    /** Smallest number of participants that can play a real round (one assassin, one target). */
    public static final int ABSOLUTE_MINIMUM = 2;

    public enum Decision {
        /** The match may start. */
        START,
        /** Nobody in the queue. */
        NO_PLAYERS,
        /** Fewer than {@link #ABSOLUTE_MINIMUM} players - a round could not be played. */
        NEEDS_TWO,
        /** Below {@code match.min-players} and the start was not forced. */
        BELOW_MINIMUM,
        /** More players than {@code match.max-players}. */
        TOO_MANY
    }

    private StartPolicy() {
    }

    /**
     * @param queued     players currently waiting in the queue
     * @param minPlayers configured minimum for a normal start
     * @param maxPlayers configured maximum
     * @param forced     {@code true} for the administrative forcestart
     */
    public static Decision evaluate(int queued, int minPlayers, int maxPlayers, boolean forced) {
        if (queued <= 0) {
            return Decision.NO_PLAYERS;
        }
        if (maxPlayers > 0 && queued > maxPlayers) {
            return Decision.TOO_MANY;
        }
        if (!forced && queued < Math.max(ABSOLUTE_MINIMUM, minPlayers)) {
            return Decision.BELOW_MINIMUM;
        }
        if (queued < ABSOLUTE_MINIMUM) {
            return Decision.NEEDS_TWO;
        }
        return Decision.START;
    }

    /** True when this start goes below the configured minimum and should be announced as forced. */
    public static boolean isBelowConfiguredMinimum(int queued, int minPlayers) {
        return queued < minPlayers;
    }
}
