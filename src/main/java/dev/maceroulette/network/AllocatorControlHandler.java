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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.LongSupplier;

/**
 * Adapts the in-memory match allocator to the authenticated control message schema. Arrival is
 * deliberately confirmed only when a server-owned verifier says the player is present at the target;
 * a proxy assertion alone is insufficient. The verifier must be bound to the actual Paper join path.
 * Calls to provisioning and admission callbacks must marshal Bukkit work to the Paper main thread.
 */
public final class AllocatorControlHandler implements BiFunction<String, NetworkMessage, NetworkMessage> {
    public static final long RESERVATION_TTL_MILLIS = 20_000L;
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
    private final LongSupplier clockMillis;
    private final Map<ReservationToken, Long> reservationExpiries = new HashMap<>();
    private final LinkedHashMap<UUID, CachedResponse> requestResponses = new LinkedHashMap<>();

    private record CachedResponse(NetworkMessage request, NetworkMessage response, long expiresAtMillis) { }

    public AllocatorControlHandler(String backendIdentity, MatchAllocator allocator,
            ArrivalVerifier arrivalVerifier) {
        this(backendIdentity, allocator, arrivalVerifier, (id, generation) -> true,
                (peer, arrival, membership) -> true, System::currentTimeMillis);
    }

    public AllocatorControlHandler(String backendIdentity, MatchAllocator allocator,
            ArrivalVerifier arrivalVerifier, MatchProvisioner provisioner,
            AdmissionCommitter admissionCommitter) {
        this(backendIdentity, allocator, arrivalVerifier, provisioner, admissionCommitter,
                System::currentTimeMillis);
    }

    public AllocatorControlHandler(String backendIdentity, MatchAllocator allocator,
            ArrivalVerifier arrivalVerifier, MatchProvisioner provisioner,
            AdmissionCommitter admissionCommitter, LongSupplier clockMillis) {
        if (backendIdentity == null || !backendIdentity.matches("[A-Za-z0-9._-]{1,64}")) {
            throw new IllegalArgumentException("invalid backend identity");
        }
        this.backendIdentity = backendIdentity;
        this.allocator = Objects.requireNonNull(allocator, "allocator");
        this.arrivalVerifier = Objects.requireNonNull(arrivalVerifier, "arrivalVerifier");
        this.provisioner = Objects.requireNonNull(provisioner, "provisioner");
        this.admissionCommitter = Objects.requireNonNull(admissionCommitter, "admissionCommitter");
        this.clockMillis = Objects.requireNonNull(clockMillis, "clockMillis");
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
        long now = clockMillis.getAsLong();
        expireReservations(now);
        expireRequestResponses(now);
        CachedResponse prior = requestResponses.get(request.requestId());
        if (prior != null) {
            return prior.request().equals(request) ? prior.response()
                    : error(request, "REQUEST_ID_REUSE", "request ID was already used for different fields");
        }
        PlayerId player = new PlayerId(request.playerId());
        AllocationResult allocation = allocator.allocate(player, Optional.empty(), CreationPolicy.CREATE_IF_NEEDED);
        if (allocation.reservation().isEmpty()) {
            NetworkMessage rejected = new NetworkMessage(NetworkMessage.Type.RESERVATION_RESULT,
                    request.requestId(), request.playerId(), "", backendIdentity, 0, 0, 0, "",
                    allocation.status().name(), "");
            return remember(request, rejected, now + RESERVATION_TTL_MILLIS);
        }
        ReservationToken token = allocation.reservation().orElseThrow();
        if (!provisioner.ensureProvisioned(token.matchId().value(), token.matchGeneration())) {
            allocator.cancel(token);
            return remember(request, error(request, "MATCH_PROVISION_FAILED",
                    "match resources are not safely available"), now + RESERVATION_TTL_MILLIS);
        }
        long expiry = reservationExpiries.computeIfAbsent(token,
                ignored -> Math.addExact(now, RESERVATION_TTL_MILLIS));
        NetworkMessage reserved = new NetworkMessage(NetworkMessage.Type.RESERVATION_RESULT, request.requestId(),
                request.playerId(), "", backendIdentity, token.matchId().value(), token.matchGeneration(),
                expiry, encodeToken(token), allocation.status().name(), "");
        return remember(request, reserved, expiry);
    }

    private NetworkMessage remember(NetworkMessage request, NetworkMessage response, long expiresAtMillis) {
        requestResponses.put(request.requestId(), new CachedResponse(request, response, expiresAtMillis));
        while (requestResponses.size() > 4096) {
            requestResponses.remove(requestResponses.keySet().iterator().next());
        }
        return response;
    }

    private void expireRequestResponses(long nowMillis) {
        requestResponses.entrySet().removeIf(entry -> entry.getValue().expiresAtMillis() <= nowMillis);
    }

    private void forgetCachedToken(ReservationToken token) {
        String encoded = encodeToken(token);
        requestResponses.entrySet().removeIf(entry -> entry.getValue().response().token().equals(encoded));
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
        if (expectedExpiry <= clockMillis.getAsLong()) {
            allocator.cancel(token);
            reservationExpiries.remove(token);
            forgetCachedToken(token);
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
            forgetCachedToken(token);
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
                forgetCachedToken(token);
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

    /** Called by the backend heartbeat so abandoned seats expire even when no new request arrives. */
    public synchronized int expireExpiredReservations() {
        return expireReservations(clockMillis.getAsLong());
    }

    /** Exposed with an explicit instant for deterministic expiry tests. */
    public synchronized int expireReservationsAt(long nowMillis) {
        return expireReservations(nowMillis);
    }

    private int expireReservations(long nowMillis) {
        int expired = 0;
        Iterator<Map.Entry<ReservationToken, Long>> iterator = reservationExpiries.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<ReservationToken, Long> entry = iterator.next();
            if (entry.getValue() <= nowMillis) {
                allocator.cancel(entry.getKey());
                forgetCachedToken(entry.getKey());
                iterator.remove();
                expired++;
            }
        }
        return expired;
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
