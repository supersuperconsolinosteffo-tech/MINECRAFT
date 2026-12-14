package dev.maceroulette.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Pure bookkeeping for one match: who is in it, who is still alive, who already swapped,
 * whose turn it is, and whether the round has been resolved.
 *
 * <p>No Bukkit types are used here so the rules can be tested exhaustively without a server.
 * The Bukkit layer is only allowed to mutate the match through this class, which is what makes
 * duplicate eliminations, double swaps and double round-resolutions impossible.</p>
 */
public final class MatchSession {

    public enum JoinResult { JOINED, ALREADY_JOINED, FULL, ELIMINATED_THIS_MATCH, MATCH_RUNNING, CLOSED }

    public enum SwapResult { SUCCESS, NOT_PARTICIPANT, ELIMINATED, ALREADY_USED, DISCONNECTED, DISABLED }

    public enum EliminateResult { ELIMINATED, ALREADY_GONE, NOT_PARTICIPANT, LAST_STANDING }

    public enum AttemptResult { ACCEPTED, ALREADY_RESOLVED, NO_ACTIVE_ATTEMPT }

    private final int maxPlayers;
    private final boolean swapEnabled;
    private final Set<UUID> participants = new LinkedHashSet<>();
    private final Set<UUID> living = new LinkedHashSet<>();
    private final Set<UUID> eliminated = new LinkedHashSet<>();
    private final Set<UUID> disconnected = new LinkedHashSet<>();
    private final Set<UUID> swapUsed = new LinkedHashSet<>();

    private int round;
    private UUID assassin;
    private boolean attemptActive;
    private boolean roundResolved;
    private boolean closed;
    private boolean started;

    public MatchSession(int maxPlayers, boolean swapEnabled) {
        this.maxPlayers = Math.max(1, maxPlayers);
        this.swapEnabled = swapEnabled;
    }

    // ------------------------------------------------------------------ membership

    public JoinResult join(UUID uuid) {
        Objects.requireNonNull(uuid, "uuid");
        if (closed) {
            return JoinResult.CLOSED;
        }
        if (started) {
            return eliminated.contains(uuid) ? JoinResult.ELIMINATED_THIS_MATCH : JoinResult.MATCH_RUNNING;
        }
        if (participants.contains(uuid)) {
            return JoinResult.ALREADY_JOINED;
        }
        if (participants.size() >= maxPlayers) {
            return JoinResult.FULL;
        }
        participants.add(uuid);
        living.add(uuid);
        return JoinResult.JOINED;
    }

    /** Removes a player before the match starts (queue leave). */
    public boolean leaveQueue(UUID uuid) {
        if (started) {
            return false;
        }
        living.remove(uuid);
        return participants.remove(uuid);
    }

    public void markStarted() {
        this.started = true;
    }

    public boolean isStarted() {
        return started;
    }

    public boolean isClosed() {
        return closed;
    }

    public void close() {
        this.closed = true;
    }

    public int participantCount() {
        return participants.size();
    }

    public int livingCount() {
        return living.size();
    }

    public List<UUID> participants() {
        return List.copyOf(participants);
    }

    public List<UUID> livingPlayers() {
        return List.copyOf(living);
    }

    public List<UUID> eliminatedPlayers() {
        return List.copyOf(eliminated);
    }

    public boolean isParticipant(UUID uuid) {
        return participants.contains(uuid);
    }

    public boolean isLiving(UUID uuid) {
        return living.contains(uuid);
    }

    public boolean isEliminated(UUID uuid) {
        return eliminated.contains(uuid);
    }

    public boolean isDisconnected(UUID uuid) {
        return disconnected.contains(uuid);
    }

    /** Detaches an already eliminated spectator without changing the living-player/winner set. */
    public boolean leaveEliminated(UUID uuid) {
        if (!participants.contains(uuid) || living.contains(uuid) || !eliminated.contains(uuid)) return false;
        participants.remove(uuid);
        eliminated.remove(uuid);
        disconnected.remove(uuid);
        swapUsed.remove(uuid);
        return true;
    }

    /** Rollback helper for a failed cross-instance Play Again admission. */
    public boolean rejoinDetachedEliminated(UUID uuid) {
        if (!started || participants.contains(uuid) || living.contains(uuid)) return false;
        participants.add(uuid);
        eliminated.add(uuid);
        return true;
    }

    // ------------------------------------------------------------------ elimination

    /**
     * Central elimination entry point. Removes the player from the living set exactly once and
     * returns LAST_STANDING when this elimination decided the match.
     */
    public EliminateResult eliminate(UUID uuid) {
        if (!participants.contains(uuid)) {
            return EliminateResult.NOT_PARTICIPANT;
        }
        if (!living.remove(uuid)) {
            return EliminateResult.ALREADY_GONE;
        }
        eliminated.add(uuid);
        if (isActiveAssassin(uuid)) {
            // The current attempt can no longer produce a hit.
            roundResolved = true;
            attemptActive = false;
        }
        return living.size() == 1 ? EliminateResult.LAST_STANDING : EliminateResult.ELIMINATED;
    }

    /** Marks a player as disconnected. Living players are eliminated through the same path. */
    public EliminateResult disconnect(UUID uuid) {
        disconnected.add(uuid);
        if (!living.contains(uuid)) {
            return EliminateResult.ALREADY_GONE;
        }
        return eliminate(uuid);
    }

    public void reconnect(UUID uuid) {
        disconnected.remove(uuid);
    }

    // ------------------------------------------------------------------ rounds

    public int round() {
        return round;
    }

    public void nextRound() {
        round++;
        assassin = null;
        attemptActive = false;
        roundResolved = false;
    }

    public Optional<UUID> assassin() {
        return Optional.ofNullable(assassin);
    }

    public boolean isActiveAssassin(UUID uuid) {
        return assassin != null && assassin.equals(uuid) && attemptActive && !roundResolved;
    }

    /**
     * Draws the assassin for the current round. Only living, connected participants are eligible,
     * which structurally excludes spectators, eliminated players, disconnected players and clones
     * (clones are never registered as participants).
     *
     * @param random    source of randomness (injected so tests are deterministic)
     * @param allowRepeat whether the previous round's assassin may be picked again
     */
    public Optional<UUID> selectAssassin(Random random, boolean allowRepeat) {
        List<UUID> eligible = new ArrayList<>();
        for (UUID uuid : living) {
            if (!disconnected.contains(uuid)) {
                eligible.add(uuid);
            }
        }
        if (eligible.isEmpty()) {
            return Optional.empty();
        }
        UUID previous = assassin;
        if (!allowRepeat && eligible.size() > 1 && previous != null) {
            eligible.remove(previous);
        }
        Collections.sort(eligible);
        UUID picked = eligible.get(random.nextInt(eligible.size()));
        this.assassin = picked;
        this.attemptActive = true;
        this.roundResolved = false;
        return Optional.of(picked);
    }

    /** True once items were handed out and the round waits for exactly one outcome. */
    public boolean attemptActive() {
        return attemptActive;
    }

    public boolean roundResolved() {
        return roundResolved;
    }

    /**
     * Consumes the current attempt. Guards against the double-resolution that multiple damage
     * events (or a damage event plus a timeout) would otherwise cause.
     */
    public AttemptResult consumeAttempt() {
        if (!attemptActive) {
            return AttemptResult.NO_ACTIVE_ATTEMPT;
        }
        if (roundResolved) {
            return AttemptResult.ALREADY_RESOLVED;
        }
        attemptActive = false;
        roundResolved = true;
        return AttemptResult.ACCEPTED;
    }

    /** Ends a round without a hit (timeout, disconnect, wind charge wasted, ...). */
    public boolean resolveRoundWithoutHit() {
        if (roundResolved) {
            return false;
        }
        attemptActive = false;
        roundResolved = true;
        return true;
    }

    // ------------------------------------------------------------------ swaps

    public SwapResult useSwap(UUID uuid) {
        if (!swapEnabled) {
            return SwapResult.DISABLED;
        }
        if (!participants.contains(uuid)) {
            return SwapResult.NOT_PARTICIPANT;
        }
        if (eliminated.contains(uuid) || !living.contains(uuid)) {
            return SwapResult.ELIMINATED;
        }
        if (disconnected.contains(uuid)) {
            return SwapResult.DISCONNECTED;
        }
        if (!swapUsed.add(uuid)) {
            return SwapResult.ALREADY_USED;
        }
        return SwapResult.SUCCESS;
    }

    public boolean hasUsedSwap(UUID uuid) {
        return swapUsed.contains(uuid);
    }

    public void registerSwapUsed(UUID uuid) {
        swapUsed.add(uuid);
    }

    // ------------------------------------------------------------------ win condition

    public Optional<UUID> winner() {
        if (!started || living.size() != 1) {
            return Optional.empty();
        }
        return Optional.of(living.iterator().next());
    }

    public boolean isMatchOver() {
        return winner().isPresent();
    }
}
