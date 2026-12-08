package dev.maceroulette.network;

import dev.maceroulette.network.control.NetworkMessage;
import dev.maceroulette.network.domain.AllocationResult;
import dev.maceroulette.network.domain.CreationPolicy;
import dev.maceroulette.network.domain.MatchAggregate;
import dev.maceroulette.network.domain.MatchAllocator;
import dev.maceroulette.network.domain.MatchId;
import dev.maceroulette.network.domain.MembershipState;
import dev.maceroulette.network.domain.PlayerId;
import dev.maceroulette.network.domain.ReservationToken;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;

/**
 * Adapts the in-memory match allocator to the authenticated control message schema. Arrival is
 * deliberately confirmed only when a server-owned verifier says the player is present at the target;
 * a proxy assertion alone is insufficient. The verifier must be bound to the actual Paper join path.
 * This class is a domain adapter, not yet wired by plugin startup.
 */
public final class AllocatorControlHandler implements BiFunction<String, NetworkMessage, NetworkMessage> {
    @FunctionalInterface
    public interface ArrivalVerifier {
        boolean isVerifiedAtTarget(String authenticatedPeer, NetworkMessage arrival);
    }

    @FunctionalInterface
    public interface MatchProvisioner {
        boolean ensureProvisioned(int numericMatchId, long generation);
    }

    @FunctionalInterface
    public interface AdmissionCommitter {
        boolean admitOnMainThread(String authenticatedPeer, NetworkMessage arrival,
                dev.maceroulette.network.domain.MembershipToken membership);
    }

    private final String backendIdentity;
    private final MatchAllocator allocator;
    private final ArrivalVerifier arrivalVerifier;
    private final MatchProvisioner provisioner;
    private final AdmissionCommitter admissionCommitter;
    private final Map<ReservationToken, Long> reservationExpiries = new HashMap<>();

    public AllocatorControlHandler(String backendIdentity, MatchAllocator allocator,
            ArrivalVerifier arrivalVerifier) {
        this(backendIdentity, allocator, arrivalVerifier, (id, generation) -> true,
                (peer, arrival, membership) -> true);
    }

    public AllocatorControlHandler(String backendIdentity, MatchAllocator allocator,
            ArrivalVerifier arrivalVerifier, MatchProvisioner provisioner,
            AdmissionCommitter admissionCommitter) {
        if (backendIdentity == null || !backendIdentity.matches("[A-Za-z0-9._-]{1,64}")) {
            throw new IllegalArgumentException("invalid backend identity");
        }
        this.backendIdentity = backendIdentity;
        this.allocator = Objects.requireNonNull(allocator, "allocator");
        this.arrivalVerifier = Objects.requireNonNull(arrivalVerifier, "arrivalVerifier");
        this.provisioner = Objects.requireNonNull(provisioner, "provisioner");
        this.admissionCommitter = Objects.requireNonNull(admissionCommitter, "admissionCommitter");
    }

    @Override public NetworkMessage apply(String peer, NetworkMessage message) {
        Objects.requireNonNull(peer, "peer");
        Objects.requireNonNull(message, "message");
        return switch (message.type()) {
            case RESERVE_REQUEST -> reserve(peer, message);
            case ARRIVAL_REQUEST -> arrive(peer, message);
            case CANCEL_REQUEST -> cancel(peer, message);
            case RETURN_REQUEST -> error(message, "RETURN_UNWIRED", "return flow is not wired yet");
            default -> error(message, "UNSUPPORTED_MESSAGE", "message type is not a backend request");
        };
    }

    private synchronized NetworkMessage reserve(String peer, NetworkMessage request) {
        if (!peer.equals(request.source())) return error(request, "PEER_MISMATCH", "authenticated source mismatch");
        expireReservations(System.currentTimeMillis());
        PlayerId player = new PlayerId(request.playerId());
        AllocationResult allocation = allocator.allocate(player, Optional.empty(), CreationPolicy.CREATE_IF_NEEDED);
        if (allocation.reservation().isEmpty()) {
            return new NetworkMessage(NetworkMessage.Type.RESERVATION_RESULT, request.requestId(), request.playerId(),
                    "", backendIdentity, 0, 0, 0, "", allocation.status().name(), "");
        }
        ReservationToken token = allocation.reservation().orElseThrow();
        if (!provisioner.ensureProvisioned(token.matchId().value(), token.matchGeneration())) {
            allocator.cancel(token);
            return error(request, "MATCH_PROVISION_FAILED", "match resources are not safely available");
        }
        long expiry = reservationExpiries.computeIfAbsent(token, ignored -> System.currentTimeMillis() + 20_000);
        return new NetworkMessage(NetworkMessage.Type.RESERVATION_RESULT, request.requestId(), request.playerId(),
                "", backendIdentity, token.matchId().value(), token.matchGeneration(),
                expiry, encodeToken(token), allocation.status().name(), "");
    }

    private synchronized NetworkMessage arrive(String peer, NetworkMessage request) {
        if (!peer.equals(request.source()) || !backendIdentity.equals(request.target())) {
            return admissionResult(request, "PEER_MISMATCH", 0, 0);
        }
        if (!arrivalVerifier.isVerifiedAtTarget(peer, request)) {
            return admissionResult(request, "ARRIVAL_UNVERIFIED", 0, 0);
        }
        ReservationToken token;
        try {
            token = decodeToken(request.token());
        } catch (IllegalArgumentException invalid) {
            return admissionResult(request, "INVALID_TICKET", 0, 0);
        }
        if (!token.playerId().value().equals(request.playerId()) || token.matchId().value() != request.matchId()
                || token.matchGeneration() != request.generation()) {
            return admissionResult(request, "TICKET_IDENTITY_MISMATCH", 0, 0);
        }
        long expectedExpiry = reservationExpiries.getOrDefault(token, 0L);
        if (expectedExpiry == 0) {
            Optional<MatchAggregate> match = allocator.find(token.matchId());
            boolean alreadyAdmitted = match.filter(candidate -> candidate.generation() == token.matchGeneration())
                    .flatMap(candidate -> candidate.membershipFor(token.playerId()))
                    .filter(member -> member.state() == MembershipState.ADMITTED).isPresent();
            if (alreadyAdmitted) {
                return admissionResult(request, "ADMITTED", token.matchId().value(), token.matchGeneration());
            }
            return admissionResult(request, "RESERVATION_EXPIRED", 0, 0);
        }
        if (expectedExpiry != request.expiresAtMillis()) {
            return admissionResult(request, "TICKET_EXPIRY_MISMATCH", 0, 0);
        }
        if (expectedExpiry <= System.currentTimeMillis()) {
            allocator.cancel(token);
            reservationExpiries.remove(token);
            return admissionResult(request, "RESERVATION_EXPIRED", 0, 0);
        }
        MatchAggregate.ConfirmationAttempt confirmation = allocator.confirm(token);
        if (confirmation.status() != MatchAggregate.ConfirmationStatus.ADMITTED
                && confirmation.status() != MatchAggregate.ConfirmationStatus.ALREADY_CONFIRMED) {
            return admissionResult(request, confirmation.status().name(), 0, 0);
        }
        dev.maceroulette.network.domain.MembershipToken membership = confirmation.token().orElseThrow();
        if (!admissionCommitter.admitOnMainThread(peer, request, membership)) {
            allocator.find(token.matchId()).ifPresent(match -> match.depart(membership));
            reservationExpiries.remove(token);
            return admissionResult(request, "GAMEPLAY_QUEUE_FAILED", 0, 0);
        }
        reservationExpiries.remove(token);
        return admissionResult(request, "ADMITTED", token.matchId().value(), token.matchGeneration());
    }

    private synchronized NetworkMessage cancel(String peer, NetworkMessage request) {
        if (!peer.equals(request.source())) return error(request, "PEER_MISMATCH", "authenticated source mismatch");
        try {
            ReservationToken token = decodeToken(request.token());
            if (!token.playerId().value().equals(request.playerId()) || token.matchId().value() != request.matchId()
                    || token.matchGeneration() != request.generation()) {
                return error(request, "TICKET_IDENTITY_MISMATCH", "reservation identity mismatch");
            }
            MatchAggregate.ReservationCancellationStatus result = allocator.cancel(token);
            if (result == MatchAggregate.ReservationCancellationStatus.CANCELLED
                    || result == MatchAggregate.ReservationCancellationStatus.ALREADY_CANCELLED) {
                reservationExpiries.remove(token);
            }
            return error(request, result.name(), "");
        } catch (IllegalArgumentException invalid) {
            return error(request, "INVALID_TICKET", "");
        }
    }

    private NetworkMessage admissionResult(NetworkMessage request, String status, long matchId, long generation) {
        return new NetworkMessage(NetworkMessage.Type.ADMISSION_RESULT, request.requestId(), request.playerId(),
                "", backendIdentity, matchId, generation, 0, "", status, "");
    }

    private NetworkMessage error(NetworkMessage request, String code, String detail) {
        return new NetworkMessage(NetworkMessage.Type.ERROR, request.requestId(), request.playerId(),
                "", backendIdentity, 0, 0, 0, "", code, detail);
    }

    private void expireReservations(long nowMillis) {
        Iterator<Map.Entry<ReservationToken, Long>> iterator = reservationExpiries.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<ReservationToken, Long> entry = iterator.next();
            if (entry.getValue() <= nowMillis) {
                allocator.cancel(entry.getKey());
                iterator.remove();
            }
        }
    }

    private static String encodeToken(ReservationToken token) {
        return "v1:" + token.matchId().value() + ":" + token.matchGeneration() + ":"
                + token.playerId().value() + ":" + token.sequence();
    }

    private static ReservationToken decodeToken(String encoded) {
        if (encoded == null || encoded.length() > 128) throw new IllegalArgumentException("invalid ticket");
        String[] parts = encoded.split(":", -1);
        if (parts.length != 5 || !parts[0].equals("v1")) throw new IllegalArgumentException("invalid ticket");
        try {
            return new ReservationToken(new MatchId(Integer.parseInt(parts[1])), Long.parseLong(parts[2]),
                    new PlayerId(UUID.fromString(parts[3])), Long.parseLong(parts[4]));
        } catch (NumberFormatException | NullPointerException invalid) {
            throw new IllegalArgumentException("invalid ticket", invalid);
        }
    }
}
