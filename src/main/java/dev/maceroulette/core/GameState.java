package dev.maceroulette.core;

/**
 * Every state the match can be in. The game is driven by an explicit state machine,
 * never by a bundle of unrelated booleans.
 */
public enum GameState {
    /** No match running, players can join the queue. */
    WAITING(false, false),
    /** Enough players are queued, start countdown running. */
    COUNTDOWN(false, false),
    /** Countdown finished, arena is being prepared. */
    STARTING(false, false),
    /** Players teleported in, arena built, clones spawned, round banner. */
    ROUND_INTRO(true, true),
    /** Assassin has been drawn, the mace is announcing its choice. */
    ASSASSIN_ANNOUNCE(true, true),
    /** Decorative mace is flying from the center to the assassin. */
    MACE_TRAVEL(true, true),
    /** Assassin holds the mace + wind charge and may strike. */
    ATTACK(true, true),
    /** The single attempt was resolved, result is being shown. */
    ROUND_RESOLVING(false, false),
    /** Arena is shrinking between rounds. */
    SHRINKING(false, false),
    /** Someone won, victory screen is showing. */
    ENDING(false, false),
    /** Everything is being cleaned up and restored. */
    RESETTING(false, false);

    private final boolean inMatch;
    private final boolean swapAllowed;

    GameState(boolean inMatch, boolean swapAllowed) {
        this.inMatch = inMatch;
        this.swapAllowed = swapAllowed;
    }

    /** True while a match is running (players are on the arena). */
    public boolean isInMatch() {
        return inMatch;
    }

    /**
     * Swaps are allowed while the round is live (intro, announcement, mace travel, attack)
     * but never while the arena is changing or after the round was resolved.
     */
    public boolean isSwapAllowed() {
        return swapAllowed;
    }

    /** Round preparation states in which the arena is stable. */
    public boolean isStableArena() {
        return this == ROUND_INTRO || this == ASSASSIN_ANNOUNCE || this == MACE_TRAVEL || this == ATTACK;
    }

    public boolean isCombatLocked() {
        return !(this == ATTACK);
    }
}
