package dev.maceroulette.core;

/**
 * Decides whether a match may start, for a normal start and for the administrative
 * {@code /maceroulette forcestart}.
 *
 * <p>Pure on purpose (no Bukkit types) so every rule can be asserted headlessly. The rules are:</p>
 * <ul>
 *   <li>an empty queue can never start a match, forced or not;</li>
 *   <li>the configured maximum is never exceeded;</li>
 *   <li>a normal start keeps the existing four-player floor and configured minimum;</li>
 *   <li>a forced start deliberately ignores the configured minimum, but never drops below
 *       {@link #FORCE_MINIMUM}, the two-player floor required for an elimination round.</li>
 * </ul>
 */
public final class StartPolicy {

    /** Existing floor retained for normal starts, even when match.min-players is lower. */
    public static final int ABSOLUTE_MINIMUM = 4;
    /** Arena-specific forced starts need two real players so an elimination is possible. */
    public static final int FORCE_MINIMUM = 2;

    public enum Decision {
        /** The match may start. */
        START,
        /** Nobody in the queue. */
        NO_PLAYERS,
        /** Fewer than {@link #FORCE_MINIMUM} players - a forced round could not be played. */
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
        if (forced) {
            if (queued < FORCE_MINIMUM) return Decision.NEEDS_TWO;
        } else if (queued < Math.max(ABSOLUTE_MINIMUM, minPlayers)) {
            return Decision.BELOW_MINIMUM;
        }
        return Decision.START;
    }

    /** True when this start goes below the configured minimum and should be announced as forced. */
    public static boolean isBelowConfiguredMinimum(int queued, int minPlayers) {
        return queued < minPlayers;
    }
}
