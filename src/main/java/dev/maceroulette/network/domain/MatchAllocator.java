package dev.maceroulette.network.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/**
 * In-memory deterministic match directory and allocator. All allocation scans are ordered by
 * numeric match ID; no random or population-based policy is used.
 */
public final class MatchAllocator {

    private final NavigableMap<MatchId, MatchAggregate> matches = new TreeMap<>();
    private int nextNumericId = 1;
    private long nextGeneration = 1;
    private final DurableMatchIdStore durableIds;
    private final int maxInstances;

    /** Creates an unbounded in-memory allocator for deterministic domain tests and standalone use. */
    public MatchAllocator() {
        this(null, Integer.MAX_VALUE);
    }

    /** Creates a bounded allocator backed by a burn-before-return persistent ID sequence. */
    public MatchAllocator(DurableMatchIdStore durableIds, int maxInstances) {
        if (maxInstances < 1) throw new IllegalArgumentException("maxInstances must be positive");
        this.durableIds = durableIds;
        this.maxInstances = maxInstances;
    }

    /** Explicitly creates a logical match; allocation never creates one unless policy says so. */
    public synchronized MatchAggregate createMatch() {
        if (matches.size() >= maxInstances) throw new IllegalStateException("match instance limit reached");
        MatchId id;
        long generation;
        if (durableIds != null) {
            try {
                id = durableIds.allocate();
                generation = id.value();
            } catch (java.io.IOException failure) {
                throw new IllegalStateException("durable match identity unavailable", failure);
            }
            nextNumericId = id.value() == Integer.MAX_VALUE ? -1 : id.value() + 1;
            nextGeneration = generation == Long.MAX_VALUE ? -1 : generation + 1;
        } else {
            if (nextNumericId < 1 || nextGeneration < 1) {
                throw new IllegalStateException("match identity space exhausted");
            }
            id = new MatchId(nextNumericId);
            generation = nextGeneration;
            nextNumericId = nextNumericId == Integer.MAX_VALUE ? -1 : nextNumericId + 1;
            nextGeneration = nextGeneration == Long.MAX_VALUE ? -1 : nextGeneration + 1;
        }
        MatchAggregate match = new MatchAggregate(id, generation);
        matches.put(id, match);
        return match;
    }

    public synchronized boolean canCreateMatch() {
        return matches.size() < maxInstances;
    }

    /**
     * Removes a logical match from the active directory only after cleanup is COMPLETE and all
     * reservations/memberships have been explicitly retired. Numeric IDs are never reused.
     */
    public synchronized boolean retireClosed(MatchId id) {
        Objects.requireNonNull(id, "id");
        MatchAggregate match = matches.get(id);
        if (match == null || match.lifecycle() != MatchLifecycle.CLOSED
                || match.cleanupResult().filter(CleanupResult::isComplete).isEmpty()
                || !match.reservations().isEmpty()
                || match.memberships().stream().anyMatch(member -> member.state() != MembershipState.DEPARTED)) {
            return false;
        }
        matches.remove(id);
        return true;
    }

    public synchronized Optional<MatchAggregate> find(MatchId id) {
        return Optional.ofNullable(matches.get(Objects.requireNonNull(id, "id")));
    }

    /** Returns a stable numeric-ID-ordered snapshot of the current match objects. */
    public synchronized List<MatchAggregate> matches() {
        return List.copyOf(new ArrayList<>(matches.values()));
    }

    /**
     * Reserves the lowest eligible match. If {@code excludedSource} is present, it is never a
     * candidate and may contain this player's one inactive (eliminated/spectator) attachment.
     */
    public synchronized AllocationResult allocate(PlayerId playerId, Optional<MatchId> excludedSource,
            CreationPolicy creationPolicy) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(excludedSource, "excludedSource");
        Objects.requireNonNull(creationPolicy, "creationPolicy");
        if (excludedSource.isPresent() && !matches.containsKey(excludedSource.get())) {
            return AllocationResult.failure(AllocationResult.Status.INVALID_SOURCE);
        }

        ReservationToken pending = reservationFor(playerId);
        if (pending != null) {
            return new AllocationResult(AllocationResult.Status.PLAYER_ALREADY_RESERVED,
                    Optional.of(pending.matchId()), Optional.of(pending));
        }
        if (!membershipAllowsAllocation(playerId, excludedSource)) {
            return AllocationResult.failure(AllocationResult.Status.PLAYER_ALREADY_ATTACHED);
        }

        for (MatchAggregate match : matches.values()) {
            if (excludedSource.filter(match.id()::equals).isPresent() || !match.isEligibleForAllocation()) {
                continue;
            }
            MatchAggregate.ReservationAttempt attempt = match.reserve(playerId);
            if (attempt.status() == MatchAggregate.ReservationStatus.RESERVED
                    || attempt.status() == MatchAggregate.ReservationStatus.ALREADY_RESERVED) {
                return AllocationResult.reserved(AllocationResult.Status.RESERVED_EXISTING,
                        attempt.token().orElseThrow());
            }
        }

        if (creationPolicy == CreationPolicy.EXISTING_ONLY) {
            return AllocationResult.failure(AllocationResult.Status.NO_ELIGIBLE_MATCH);
        }
        if (matches.size() >= maxInstances) {
            return AllocationResult.failure(AllocationResult.Status.INSTANCE_LIMIT_REACHED);
        }
        if (durableIds == null && (nextNumericId < 1 || nextGeneration < 1)) {
            return AllocationResult.failure(AllocationResult.Status.CREATION_EXHAUSTED);
        }
        MatchAggregate created;
        try {
            created = createMatch();
        } catch (IllegalStateException unavailable) {
            return AllocationResult.failure(AllocationResult.Status.CREATION_EXHAUSTED);
        }
        MatchAggregate.ReservationAttempt attempt = created.reserve(playerId);
        if (attempt.status() != MatchAggregate.ReservationStatus.RESERVED) {
            // This is an invariant guard; a newly-created empty match must accept one reservation.
            matches.remove(created.id());
            return AllocationResult.failure(AllocationResult.Status.CREATION_EXHAUSTED);
        }
        return AllocationResult.reserved(AllocationResult.Status.RESERVED_NEW, attempt.token().orElseThrow());
    }

    /**
     * Performs Play Again as a domain decision. If no other existing match is eligible and creation
     * is disabled, the source attachment becomes a non-playing spectator and the result says so.
     */
    public synchronized PlayAgainResult playAgain(PlayerId playerId, MatchId sourceMatch, CreationPolicy creationPolicy) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(sourceMatch, "sourceMatch");
        Objects.requireNonNull(creationPolicy, "creationPolicy");
        MatchAggregate source = matches.get(sourceMatch);
        if (source == null) {
            return PlayAgainResult.blocked(PlayAgainResult.Status.SOURCE_NOT_FOUND, sourceMatch);
        }
        if (source.lifecycle() != MatchLifecycle.RUNNING) {
            return PlayAgainResult.blocked(PlayAgainResult.Status.PLAYER_NOT_ELIGIBLE, sourceMatch);
        }
        Optional<MatchAggregate.MembershipView> membership = source.membershipFor(playerId);
        if (membership.isEmpty()) {
            return PlayAgainResult.blocked(PlayAgainResult.Status.PLAYER_NOT_ELIGIBLE, sourceMatch);
        }
        MembershipState sourceState = membership.get().state();
        if (sourceState != MembershipState.ELIMINATED && sourceState != MembershipState.SPECTATOR) {
            return PlayAgainResult.blocked(PlayAgainResult.Status.PLAYER_NOT_ELIGIBLE, sourceMatch);
        }

        ReservationToken existing = reservationFor(playerId);
        if (existing != null) {
            if (!existing.matchId().equals(sourceMatch)) {
                return PlayAgainResult.reserved(PlayAgainResult.Status.RESERVATION_PENDING,
                        sourceMatch, existing);
            }
            return PlayAgainResult.blocked(PlayAgainResult.Status.ALLOCATION_BLOCKED, sourceMatch);
        }

        AllocationResult allocation = allocate(playerId, Optional.of(sourceMatch), creationPolicy);
        if (allocation.status() == AllocationResult.Status.RESERVED_EXISTING
                || allocation.status() == AllocationResult.Status.RESERVED_NEW) {
            PlayAgainResult.Status status = allocation.status() == AllocationResult.Status.RESERVED_NEW
                    ? PlayAgainResult.Status.RESERVED_NEW : PlayAgainResult.Status.RESERVED_EXISTING;
            return PlayAgainResult.reserved(status, sourceMatch, allocation.reservation().orElseThrow());
        }
        if (allocation.status() == AllocationResult.Status.NO_ELIGIBLE_MATCH
                || allocation.status() == AllocationResult.Status.CREATION_EXHAUSTED
                || allocation.status() == AllocationResult.Status.INSTANCE_LIMIT_REACHED) {
            MatchAggregate.MembershipMutationStatus spectatorResult = source.spectate(membership.get().token());
            if (spectatorResult == MatchAggregate.MembershipMutationStatus.CHANGED
                    || spectatorResult == MatchAggregate.MembershipMutationStatus.ALREADY_IN_STATE) {
                return PlayAgainResult.fallback(sourceMatch);
            }
        }
        return PlayAgainResult.blocked(PlayAgainResult.Status.ALLOCATION_BLOCKED, sourceMatch);
    }

    /** Confirms an exact reservation and detaches an inactive source attachment only after admission. */
    public synchronized MatchAggregate.ConfirmationAttempt confirm(ReservationToken token) {
        Objects.requireNonNull(token, "token");
        MatchAggregate target = matches.get(token.matchId());
        if (target == null) {
            return new MatchAggregate.ConfirmationAttempt(
                    MatchAggregate.ConfirmationStatus.STALE_RESERVATION, Optional.empty());
        }
        if (hasConflictingMembership(token.playerId(), target.id())) {
            return new MatchAggregate.ConfirmationAttempt(
                    MatchAggregate.ConfirmationStatus.ALREADY_MEMBER, Optional.empty());
        }
        MatchAggregate.ConfirmationAttempt result = target.confirm(token);
        if (result.status() == MatchAggregate.ConfirmationStatus.ADMITTED) {
            departInactiveOtherAttachments(token.playerId(), target.id());
        }
        return result;
    }

    public synchronized MatchAggregate.ReservationCancellationStatus cancel(ReservationToken token) {
        Objects.requireNonNull(token, "token");
        MatchAggregate match = matches.get(token.matchId());
        return match == null
                ? MatchAggregate.ReservationCancellationStatus.STALE_RESERVATION
                : match.cancelReservation(token);
    }

    private ReservationToken reservationFor(PlayerId playerId) {
        for (MatchAggregate match : matches.values()) {
            Optional<ReservationToken> reservation = match.reservationFor(playerId);
            if (reservation.isPresent()) {
                return reservation.get();
            }
        }
        return null;
    }

    private boolean membershipAllowsAllocation(PlayerId playerId, Optional<MatchId> excludedSource) {
        boolean foundAllowedSource = false;
        for (MatchAggregate match : matches.values()) {
            Optional<MatchAggregate.MembershipView> maybeMember = match.membershipFor(playerId);
            if (maybeMember.isEmpty() || maybeMember.get().state() == MembershipState.DEPARTED) {
                continue;
            }
            boolean isExcludedSource = excludedSource.filter(match.id()::equals).isPresent();
            MembershipState state = maybeMember.get().state();
            if (isExcludedSource && (state == MembershipState.ELIMINATED || state == MembershipState.SPECTATOR)
                    && !foundAllowedSource) {
                foundAllowedSource = true;
            } else {
                return false;
            }
        }
        return true;
    }

    private boolean hasConflictingMembership(PlayerId playerId, MatchId targetId) {
        for (MatchAggregate match : matches.values()) {
            if (match.id().equals(targetId)) {
                continue;
            }
            Optional<MatchAggregate.MembershipView> member = match.membershipFor(playerId);
            if (member.isPresent() && member.get().state() != MembershipState.DEPARTED) {
                MembershipState state = member.get().state();
                if (state != MembershipState.ELIMINATED && state != MembershipState.SPECTATOR) {
                    return true;
                }
            }
        }
        return false;
    }

    private void departInactiveOtherAttachments(PlayerId playerId, MatchId targetId) {
        for (Map.Entry<MatchId, MatchAggregate> entry : matches.entrySet()) {
            if (entry.getKey().equals(targetId)) {
                continue;
            }
            Optional<MatchAggregate.MembershipView> member = entry.getValue().membershipFor(playerId);
            if (member.isPresent() && (member.get().state() == MembershipState.ELIMINATED
                    || member.get().state() == MembershipState.SPECTATOR)) {
                entry.getValue().depart(member.get().token());
            }
        }
    }
}
