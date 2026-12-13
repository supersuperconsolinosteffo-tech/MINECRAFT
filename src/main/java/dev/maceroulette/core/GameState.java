package dev.maceroulette.core;

/**
 * Every state the match can be in. The game is driven by an explicit state machine,
 * never by a bundle of unrelated booleans.
 */
public enum GameState {
    /** No match running, players can join the queue. */
    WAITING(false, false, false),
    /** Enough players are queued, start countdown running. */
    COUNTDOWN(false, false, false),
    /** Countdown finished, arena is being prepared. */
    STARTING(false, false, false),
    /**
     * Players teleported into the ring, arena built, clones spawned, round banner.
     * Movement is locked: the formation must not drift before the mace chooses.
     */
    ROUND_INTRO(true, true, true),
    /** Assassin has been drawn, the mace is announcing its choice. Movement still locked. */
    ASSASSIN_ANNOUNCE(true, true, true),
    /** Decorative mace is flying from the center to the assassin. Movement still locked. */
    MACE_TRAVEL(true, true, true),
    /**
     * Assassin holds the mace + wind charge and may strike. This is the only state in which
     * players may move - it is entered exactly when the items are handed over.
     */
    ATTACK(true, true, false),
    /** The single attempt was resolved, result is being shown. */
    ROUND_RESOLVING(false, false, false),
    /** Arena is shrinking between rounds. */
    SHRINKING(false, false, false),
    /** Someone won, victory screen is showing. */
    ENDING(false, false, false),
    /** Everything is being cleaned up and restored; this state is never allocatable. */
    RESETTING(false, false, false),
    /** Cleanup is complete; the next scheduler turn opens the instance for allocation. */
    COMPLETE(false, false, false);

    private final boolean inMatch;
    private final boolean swapAllowed;
    private final boolean movementLocked;

    GameState(boolean inMatch, boolean swapAllowed, boolean movementLocked) {
        this.inMatch = inMatch;
        this.swapAllowed = swapAllowed;
        this.movementLocked = movementLocked;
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

    /**
     * True while living players must stay exactly where the round formation put them.
     *
     * <p>The lock covers the whole mace-selection sequence ({@code ROUND_INTRO} →
     * {@code ASSASSIN_ANNOUNCE} → {@code MACE_TRAVEL}) and ends in {@code ATTACK}, which is entered
     * only after the assassin actually received the mace and the wind charge. Deriving the lock
     * from the state machine (instead of a separate flag that is toggled by hand) means it can
     * never disagree with the phase the match is really in.</p>
     */
    public boolean isMovementLocked() {
        return movementLocked;
    }

    /** Round preparation states in which the arena is stable. */
    public boolean isStableArena() {
        return this == ROUND_INTRO || this == ASSASSIN_ANNOUNCE || this == MACE_TRAVEL || this == ATTACK;
    }

    public boolean isCombatLocked() {
        return !(this == ATTACK);
    }
}
