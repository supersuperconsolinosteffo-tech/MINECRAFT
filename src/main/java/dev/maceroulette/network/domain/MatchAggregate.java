package dev.maceroulette.network.domain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Deterministic domain state for one logical match. It has no server, clock, scheduler, or I/O
 * dependencies. Cross-match uniqueness and allocation are coordinated by {@link MatchAllocator}.
 */
public final class MatchAggregate {

    public static final int MIN_PLAYERS = 4;
    public static final int MAX_PLAYERS = 8;
    public static final int COUNTDOWN_SECONDS = 4;

    public enum ReservationStatus {
        RESERVED,
        ALREADY_RESERVED,
        ALREADY_MEMBER,
        FULL,
        NOT_ACCEPTING
    }

    public record ReservationAttempt(ReservationStatus status, Optional<ReservationToken> token) {
        public ReservationAttempt {
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(token, "token");
        }
    }

    public enum ConfirmationStatus {
        ADMITTED,
        ALREADY_CONFIRMED,
        STALE_RESERVATION,
        NOT_ACCEPTING,
        ALREADY_MEMBER
    }

    public record ConfirmationAttempt(ConfirmationStatus status, Optional<MembershipToken> token) {
        public ConfirmationAttempt {
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(token, "token");
        }
    }

    public enum ReservationCancellationStatus {
        CANCELLED,
        ALREADY_CANCELLED,
        ALREADY_CONFIRMED,
        STALE_RESERVATION
    }

    public enum MembershipMutationStatus {
        CHANGED,
        ALREADY_IN_STATE,
        STALE_MEMBERSHIP,
        INVALID_TRANSITION,
        PRECONDITION_FAILED
    }

    public enum LifecycleTransitionStatus {
        TRANSITIONED,
        ALREADY_IN_STATE,
        INVALID_TRANSITION,
        PRECONDITION_FAILED
    }

    public enum CountdownStatus {
        ADVANCED,
        STARTING,
        CANCELLED,
        NOT_COUNTING_DOWN,
        INVALID_SECONDS
    }

    public enum CloseStatus {
        CLOSING,
        ALREADY_CLOSING,
        ALREADY_CLOSED
    }

    public enum CleanupUpdateStatus {
        RECORDED,
        CLOSED,
        NOT_CLOSING,
        ALREADY_CLOSED
    }

    public record MembershipView(MembershipToken token, MembershipState state) {
        public MembershipView {
            Objects.requireNonNull(token, "token");
            Objects.requireNonNull(state, "state");
        }
    }

    private record Member(MembershipToken token, MembershipState state) {
    }

    private final MatchId id;
    private final long generation;
    private final Map<PlayerId, ReservationToken> reservations = new LinkedHashMap<>();
    private final Map<PlayerId, Member> members = new LinkedHashMap<>();
    private final Map<ReservationToken, MembershipToken> confirmations = new HashMap<>();
    private final Set<ReservationToken> cancelledReservations = new HashSet<>();

    private MatchLifecycle lifecycle = MatchLifecycle.WAITING;
    private long version;
    private long nextReservationSequence = 1;
    private long nextMembershipSequence = 1;
    private int countdownRemainingSeconds;
    private CleanupResult cleanupResult;

    public MatchAggregate(MatchId id, long generation) {
        this.id = Objects.requireNonNull(id, "id");
        if (generation < 1) {
            throw new IllegalArgumentException("generation must be positive");
        }
        this.generation = generation;
    }

    public MatchId id() {
        return id;
    }

    public long generation() {
        return generation;
    }

    /** Monotonic within this aggregate; changes only when domain state changes. */
    public synchronized long version() {
        return version;
    }

    public synchronized MatchLifecycle lifecycle() {
        return lifecycle;
    }

    public synchronized int countdownRemainingSeconds() {
        return countdownRemainingSeconds;
    }

    public synchronized Optional<CleanupResult> cleanupResult() {
        return Optional.ofNullable(cleanupResult);
    }

    /** Reservations and seated (non-departed) members consume a slot; reservations are not members. */
    public synchronized int capacityUsed() {
        int used = reservations.size();
        for (Member member : members.values()) {
            if (member.state().consumesCapacity()) {
                used++;
            }
        }
        return used;
    }

    public synchronized int availableCapacity() {
        return MAX_PLAYERS - capacityUsed();
    }

    /** Only confirmed admitted participants count toward the minimum and countdown. */
    public synchronized int eligiblePlayerCount() {
        int count = 0;
        for (Member member : members.values()) {
            if (member.state().countsTowardStarting()) {
                count++;
            }
        }
        return count;
    }

    public synchronized boolean isEligibleForAllocation() {
        return lifecycle.acceptsReservations() && availableCapacity() > 0;
    }

    public synchronized Optional<ReservationToken> reservationFor(PlayerId playerId) {
        return Optional.ofNullable(reservations.get(Objects.requireNonNull(playerId, "playerId")));
    }

    public synchronized Optional<MembershipView> membershipFor(PlayerId playerId) {
        Member member = members.get(Objects.requireNonNull(playerId, "playerId"));
        return member == null ? Optional.empty() : Optional.of(new MembershipView(member.token(), member.state()));
    }

    public synchronized List<ReservationToken> reservations() {
        return List.copyOf(new ArrayList<>(reservations.values()));
    }

    public synchronized List<MembershipView> memberships() {
        List<MembershipView> result = new ArrayList<>(members.size());
        for (Member member : members.values()) {
            result.add(new MembershipView(member.token(), member.state()));
        }
        return List.copyOf(result);
    }

    /**
     * Reserves capacity without creating membership or contributing to the countdown. Repeating a
     * live reservation request for the same player is idempotent and returns its current token.
     */
    public synchronized ReservationAttempt reserve(PlayerId playerId) {
        Objects.requireNonNull(playerId, "playerId");
        if (!lifecycle.acceptsReservations()) {
            return new ReservationAttempt(ReservationStatus.NOT_ACCEPTING, Optional.empty());
        }
        Member member = members.get(playerId);
        if (member != null && member.state().consumesCapacity()) {
            return new ReservationAttempt(ReservationStatus.ALREADY_MEMBER, Optional.empty());
        }
        ReservationToken current = reservations.get(playerId);
        if (current != null) {
            return new ReservationAttempt(ReservationStatus.ALREADY_RESERVED, Optional.of(current));
        }
        if (availableCapacity() <= 0) {
            return new ReservationAttempt(ReservationStatus.FULL, Optional.empty());
        }
        ReservationToken token = new ReservationToken(id, generation, playerId, nextReservationSequence++);
        reservations.put(playerId, token);
        version++;
        return new ReservationAttempt(ReservationStatus.RESERVED, Optional.of(token));
    }

    /** Confirms arrival/admission only when the exact current reservation token is supplied. */
    public synchronized ConfirmationAttempt confirm(ReservationToken token) {
        Objects.requireNonNull(token, "token");
        if (!belongsHere(token.matchId(), token.matchGeneration())) {
            return new ConfirmationAttempt(ConfirmationStatus.STALE_RESERVATION, Optional.empty());
        }
        MembershipToken alreadyConfirmed = confirmations.get(token);
        if (alreadyConfirmed != null) {
            return new ConfirmationAttempt(ConfirmationStatus.ALREADY_CONFIRMED, Optional.of(alreadyConfirmed));
        }
        if (cancelledReservations.contains(token)) {
            return new ConfirmationAttempt(ConfirmationStatus.STALE_RESERVATION, Optional.empty());
        }
        if (!lifecycle.acceptsReservations()) {
            return new ConfirmationAttempt(ConfirmationStatus.NOT_ACCEPTING, Optional.empty());
        }
        if (!token.equals(reservations.get(token.playerId()))) {
            return new ConfirmationAttempt(ConfirmationStatus.STALE_RESERVATION, Optional.empty());
        }
        Member existing = members.get(token.playerId());
        if (existing != null && existing.state().consumesCapacity()) {
            return new ConfirmationAttempt(ConfirmationStatus.ALREADY_MEMBER, Optional.empty());
        }

        reservations.remove(token.playerId());
        MembershipToken memberToken = new MembershipToken(id, generation, token.playerId(),
                nextMembershipSequence++);
        members.put(token.playerId(), new Member(memberToken, MembershipState.ADMITTED));
        confirmations.put(token, memberToken);
        version++;
        refreshCountdownAfterEligibilityChange();
        return new ConfirmationAttempt(ConfirmationStatus.ADMITTED, Optional.of(memberToken));
    }

    /** Cancels only the matching live reservation; an old token cannot cancel a later reservation. */
    public synchronized ReservationCancellationStatus cancelReservation(ReservationToken token) {
        Objects.requireNonNull(token, "token");
        if (!belongsHere(token.matchId(), token.matchGeneration())) {
            return ReservationCancellationStatus.STALE_RESERVATION;
        }
        if (confirmations.containsKey(token)) {
            return ReservationCancellationStatus.ALREADY_CONFIRMED;
        }
        if (cancelledReservations.contains(token)) {
            return ReservationCancellationStatus.ALREADY_CANCELLED;
        }
        if (!token.equals(reservations.get(token.playerId()))) {
            return ReservationCancellationStatus.STALE_RESERVATION;
        }
        reservations.remove(token.playerId());
        cancelledReservations.add(token);
        version++;
        return ReservationCancellationStatus.CANCELLED;
    }

    public synchronized MembershipMutationStatus eliminate(MembershipToken token) {
        if (lifecycle != MatchLifecycle.RUNNING) {
            return MembershipMutationStatus.PRECONDITION_FAILED;
        }
        return transitionMembership(token, MembershipState.ELIMINATED);
    }

    /** Converts an eliminated attachment into a non-playing spectator; it never restores admission. */
    public synchronized MembershipMutationStatus spectate(MembershipToken token) {
        return transitionMembership(token, MembershipState.SPECTATOR);
    }

    public synchronized MembershipMutationStatus depart(MembershipToken token) {
        return transitionMembership(token, MembershipState.DEPARTED);
    }

    /** Applies a directed lifecycle transition only when its domain preconditions are satisfied. */
    public synchronized LifecycleTransitionStatus transitionTo(MatchLifecycle next) {
        Objects.requireNonNull(next, "next");
        if (lifecycle == next) {
            return LifecycleTransitionStatus.ALREADY_IN_STATE;
        }
        if (!lifecycle.canTransitionTo(next)) {
            return LifecycleTransitionStatus.INVALID_TRANSITION;
        }
        if (!lifecyclePreconditionsHold(next)) {
            return LifecycleTransitionStatus.PRECONDITION_FAILED;
        }
        applyLifecycleTransition(next);
        return LifecycleTransitionStatus.TRANSITIONED;
    }

    /** Advances only by caller-supplied whole seconds; no clock, timer, or thread is used. */
    public synchronized CountdownStatus advanceCountdown(int elapsedSeconds) {
        if (elapsedSeconds < 0) {
            return CountdownStatus.INVALID_SECONDS;
        }
        if (lifecycle != MatchLifecycle.COUNTDOWN) {
            return CountdownStatus.NOT_COUNTING_DOWN;
        }
        if (eligiblePlayerCount() < MIN_PLAYERS) {
            transitionTo(MatchLifecycle.WAITING);
            return CountdownStatus.CANCELLED;
        }
        if (elapsedSeconds == 0) {
            return CountdownStatus.ADVANCED;
        }
        countdownRemainingSeconds = Math.max(0, countdownRemainingSeconds - elapsedSeconds);
        version++;
        if (countdownRemainingSeconds == 0) {
            LifecycleTransitionStatus transition = transitionTo(MatchLifecycle.STARTING);
            return transition == LifecycleTransitionStatus.TRANSITIONED
                    ? CountdownStatus.STARTING : CountdownStatus.CANCELLED;
        }
        return CountdownStatus.ADVANCED;
    }

    /** Explicit close request; reservations are invalidated before cleanup can begin. */
    public synchronized CloseStatus requestClose() {
        if (lifecycle == MatchLifecycle.CLOSED) {
            return CloseStatus.ALREADY_CLOSED;
        }
        if (lifecycle == MatchLifecycle.CLOSING) {
            return CloseStatus.ALREADY_CLOSING;
        }
        transitionTo(MatchLifecycle.CLOSING);
        return CloseStatus.CLOSING;
    }

    /** Records a structured cleanup outcome. Only COMPLETE is allowed to close the match. */
    public synchronized CleanupUpdateStatus recordCleanupResult(CleanupResult result) {
        Objects.requireNonNull(result, "result");
        if (lifecycle == MatchLifecycle.CLOSED) {
            return CleanupUpdateStatus.ALREADY_CLOSED;
        }
        if (lifecycle != MatchLifecycle.CLOSING) {
            return CleanupUpdateStatus.NOT_CLOSING;
        }
        cleanupResult = result;
        version++;
        if (result.isComplete()) {
            transitionTo(MatchLifecycle.CLOSED);
            return CleanupUpdateStatus.CLOSED;
        }
        return CleanupUpdateStatus.RECORDED;
    }

    private MembershipMutationStatus transitionMembership(MembershipToken token, MembershipState next) {
        Objects.requireNonNull(token, "token");
        Objects.requireNonNull(next, "next");
        if (!belongsHere(token.matchId(), token.matchGeneration())) {
            return MembershipMutationStatus.STALE_MEMBERSHIP;
        }
        Member member = members.get(token.playerId());
        if (member == null || !member.token().equals(token)) {
            return MembershipMutationStatus.STALE_MEMBERSHIP;
        }
        if (member.state() == next) {
            return MembershipMutationStatus.ALREADY_IN_STATE;
        }
        if (lifecycle == MatchLifecycle.CLOSED
                || (lifecycle == MatchLifecycle.CLOSING && next != MembershipState.DEPARTED)) {
            return MembershipMutationStatus.INVALID_TRANSITION;
        }
        if (!membershipTransitionAllowed(member.state(), next)) {
            return MembershipMutationStatus.INVALID_TRANSITION;
        }
        members.put(token.playerId(), new Member(token, next));
        version++;
        refreshCountdownAfterEligibilityChange();
        return MembershipMutationStatus.CHANGED;
    }

    private boolean membershipTransitionAllowed(MembershipState from, MembershipState to) {
        return switch (from) {
            case ADMITTED -> to == MembershipState.ELIMINATED || to == MembershipState.DEPARTED;
            case ELIMINATED -> to == MembershipState.SPECTATOR || to == MembershipState.DEPARTED;
            case SPECTATOR -> to == MembershipState.DEPARTED;
            case DEPARTED -> false;
        };
    }

    private void refreshCountdownAfterEligibilityChange() {
        if (lifecycle == MatchLifecycle.WAITING && eligiblePlayerCount() >= MIN_PLAYERS) {
            transitionTo(MatchLifecycle.COUNTDOWN);
        } else if ((lifecycle == MatchLifecycle.COUNTDOWN || lifecycle == MatchLifecycle.STARTING)
                && eligiblePlayerCount() < MIN_PLAYERS) {
            transitionTo(MatchLifecycle.WAITING);
        }
    }

    private boolean lifecyclePreconditionsHold(MatchLifecycle next) {
        return switch (next) {
            case COUNTDOWN -> lifecycle == MatchLifecycle.WAITING && eligiblePlayerCount() >= MIN_PLAYERS;
            case WAITING -> (lifecycle == MatchLifecycle.COUNTDOWN || lifecycle == MatchLifecycle.STARTING)
                    && eligiblePlayerCount() < MIN_PLAYERS;
            case STARTING -> lifecycle == MatchLifecycle.COUNTDOWN
                    && countdownRemainingSeconds == 0 && eligiblePlayerCount() >= MIN_PLAYERS;
            case RUNNING -> lifecycle == MatchLifecycle.STARTING && eligiblePlayerCount() >= MIN_PLAYERS;
            case CLOSING -> lifecycle != MatchLifecycle.CLOSED;
            case CLOSED -> lifecycle == MatchLifecycle.CLOSING
                    && cleanupResult != null && cleanupResult.isComplete();
        };
    }

    private void applyLifecycleTransition(MatchLifecycle next) {
        MatchLifecycle previous = lifecycle;
        lifecycle = next;
        if (previous == MatchLifecycle.COUNTDOWN || next != MatchLifecycle.COUNTDOWN) {
            countdownRemainingSeconds = 0;
        }
        if (next == MatchLifecycle.COUNTDOWN) {
            countdownRemainingSeconds = COUNTDOWN_SECONDS;
        }
        if (next == MatchLifecycle.STARTING || next == MatchLifecycle.CLOSING || next == MatchLifecycle.CLOSED) {
            invalidateReservations();
        }
        version++;
    }

    private void invalidateReservations() {
        cancelledReservations.addAll(reservations.values());
        reservations.clear();
    }

    private boolean belongsHere(MatchId matchId, long matchGeneration) {
        return id.equals(matchId) && generation == matchGeneration;
    }
}
