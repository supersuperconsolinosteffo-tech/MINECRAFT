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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BiFunction;
import java.util.function.LongSupplier;

/**
 * Adapts the in-memory match allocator to the authenticated control message schema. Arrival is
 * deliberately confirmed only when a server-owned verifier says the player is present at the target;
 * a proxy assertion alone is insufficient. The verifier must be bound to the actual Paper join path.
 * Calls to provisioning and admission callbacks marshal Bukkit work to the Paper main thread.
 *
 * <p>Never hold the shared response-cache monitor while provisioning a world or calling a Bukkit
 * callback. Per-reservation stripes serialize arrival, cancellation and expiry for one ticket, while
 * independent players and matches continue through the control plane concurrently. Expiry uses
 * {@link ReentrantLock#tryLock()} so the Paper heartbeat cannot deadlock against a ticket callback
 * that is synchronously waiting for a main-thread task.</p>
 */
public final class AllocatorControlHandler implements BiFunction<String, NetworkMessage, NetworkMessage> {
    public static final long RESERVATION_TTL_MILLIS = 20_000L;
    private static final int RESPONSE_CACHE_LIMIT = 4096;
    private static final int RESERVATION_LOCK_STRIPES = 64;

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
    private final ConcurrentHashMap<ReservationToken, Long> reservationExpiries = new ConcurrentHashMap<>();
    private final ReentrantLock[] reservationLocks = new ReentrantLock[RESERVATION_LOCK_STRIPES];
    private final Object responseLock = new Object();
    private final LinkedHashMap<UUID, CachedResponse> requestResponses = new LinkedHashMap<>();
    private final Map<UUID, InFlightReservation> inFlightReservations = new HashMap<>();

    private record CachedResponse(NetworkMessage request, NetworkMessage response, long expiresAtMillis) { }
    private record InFlightReservation(NetworkMessage request, CompletableFuture<NetworkMessage> response) { }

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
        for (int index = 0; index < reservationLocks.length; index++) {
            reservationLocks[index] = new ReentrantLock();
        }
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

    private NetworkMessage reserve(String peer, NetworkMessage request) {
        if (!peer.equals(request.source())) return error(request, "PEER_MISMATCH", "authenticated source mismatch");

        InFlightReservation flight;
        boolean owner = false;
        synchronized (responseLock) {
            expireRequestResponsesLocked(clockMillis.getAsLong());
            CachedResponse prior = requestResponses.get(request.requestId());
            if (prior != null) {
                return prior.request().equals(request) ? prior.response()
                        : error(request, "REQUEST_ID_REUSE", "request ID was already used for different fields");
            }
            flight = inFlightReservations.get(request.requestId());
            if (flight != null) {
                if (!flight.request().equals(request)) {
                    return error(request, "REQUEST_ID_REUSE", "request ID is in flight for different fields");
                }
            } else {
                flight = new InFlightReservation(request, new CompletableFuture<>());
                inFlightReservations.put(request.requestId(), flight);
                owner = true;
            }
        }
        if (!owner) return await(flight.response());

        NetworkMessage response;
        try {
            response = createReservation(request);
        } catch (RuntimeException failure) {
            response = error(request, "RESERVATION_FAILED", "reservation processing failed safely");
        }
        synchronized (responseLock) {
            long cacheExpiry = response.expiresAtMillis() > 0
                    ? response.expiresAtMillis() : Math.addExact(clockMillis.getAsLong(), RESERVATION_TTL_MILLIS);
            rememberLocked(request, response, cacheExpiry);
            inFlightReservations.remove(request.requestId(), flight);
        }
        flight.response().complete(response);
        return response;
    }

    private NetworkMessage createReservation(NetworkMessage request) {
        long now = clockMillis.getAsLong();
        expireReservations(now);
        expireRequestResponses(now);
        PlayerId player = new PlayerId(request.playerId());
        AllocationResult allocation = allocator.allocate(player, Optional.empty(), CreationPolicy.CREATE_IF_NEEDED);
        if (allocation.reservation().isEmpty()) {
            return new NetworkMessage(NetworkMessage.Type.RESERVATION_RESULT, request.requestId(), request.playerId(),
                    "", backendIdentity, 0, 0, 0, "", allocation.status().name(), "");
        }

        ReservationToken token = allocation.reservation().orElseThrow();
        ReentrantLock reservationLock = reservationLock(token);
        reservationLock.lock();
        try {
            if (!provisioner.ensureProvisioned(token.matchId().value(), token.matchGeneration())) {
                allocator.cancel(token);
                reservationExpiries.remove(token);
                forgetCachedToken(token);
                return error(request, "MATCH_PROVISION_FAILED", "match resources are not safely available");
            }
            // World creation may take many seconds. Start the lease after provisioning so cold startup
            // does not consume the transfer window before Velocity has received the reservation.
            long expiry = reservationExpiries.compute(token, (ignored, prior) ->
                    prior == null || prior <= clockMillis.getAsLong()
                            ? Math.addExact(clockMillis.getAsLong(), RESERVATION_TTL_MILLIS) : prior);
            return new NetworkMessage(NetworkMessage.Type.RESERVATION_RESULT, request.requestId(), request.playerId(),
                    "", backendIdentity, token.matchId().value(), token.matchGeneration(), expiry,
                    encodeToken(token), allocation.status().name(), "");
        } catch (RuntimeException failure) {
            allocator.cancel(token);
            reservationExpiries.remove(token);
            forgetCachedToken(token);
            throw failure;
        } finally {
            reservationLock.unlock();
        }
    }

    private NetworkMessage await(CompletableFuture<NetworkMessage> response) {
        try { return response.join(); }
        catch (CompletionException failed) { throw new IllegalStateException("in-flight reserve failed", failed.getCause()); }
    }

    private void rememberLocked(NetworkMessage request, NetworkMessage response, long expiresAtMillis) {
        requestResponses.put(request.requestId(), new CachedResponse(request, response, expiresAtMillis));
        while (requestResponses.size() > RESPONSE_CACHE_LIMIT) {
            requestResponses.remove(requestResponses.keySet().iterator().next());
        }
    }

    private void expireRequestResponses(long nowMillis) {
        synchronized (responseLock) { expireRequestResponsesLocked(nowMillis); }
    }

    private void expireRequestResponsesLocked(long nowMillis) {
        requestResponses.entrySet().removeIf(entry -> entry.getValue().expiresAtMillis() <= nowMillis);
    }

    private void forgetCachedToken(ReservationToken token) {
        String encoded = encodeToken(token);
        synchronized (responseLock) {
            requestResponses.entrySet().removeIf(entry -> entry.getValue().response().token().equals(encoded));
        }
    }

    private NetworkMessage arrive(String peer, NetworkMessage request) {
        if (!peer.equals(request.source()) || !backendIdentity.equals(request.target())) {
            return admissionResult(request, "PEER_MISMATCH", 0, 0);
        }
        ReservationToken token;
        try { token = decodeToken(request.token()); }
        catch (IllegalArgumentException invalid) { return admissionResult(request, "INVALID_TICKET", 0, 0); }
        if (!token.playerId().value().equals(request.playerId()) || token.matchId().value() != request.matchId()
                || token.matchGeneration() != request.generation()) {
            return admissionResult(request, "TICKET_IDENTITY_MISMATCH", 0, 0);
        }

        ReentrantLock reservationLock = reservationLock(token);
        reservationLock.lock();
        try {
            if (!arrivalVerifier.isVerifiedAtTarget(peer, request)) {
                return admissionResult(request, "ARRIVAL_UNVERIFIED", 0, 0);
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
                reservationExpiries.remove(token, expectedExpiry);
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
                reservationExpiries.remove(token, expectedExpiry);
                forgetCachedToken(token);
                return admissionResult(request, "GAMEPLAY_QUEUE_FAILED", 0, 0);
            }
            reservationExpiries.remove(token, expectedExpiry);
            return admissionResult(request, "ADMITTED", token.matchId().value(), token.matchGeneration());
        } finally {
            reservationLock.unlock();
        }
    }

    private NetworkMessage cancel(String peer, NetworkMessage request) {
        if (!peer.equals(request.source())) return error(request, "PEER_MISMATCH", "authenticated source mismatch");
        ReservationToken token;
        try { token = decodeToken(request.token()); }
        catch (IllegalArgumentException invalid) { return error(request, "INVALID_TICKET", ""); }
        if (!token.playerId().value().equals(request.playerId()) || token.matchId().value() != request.matchId()
                || token.matchGeneration() != request.generation()) {
            return error(request, "TICKET_IDENTITY_MISMATCH", "reservation identity mismatch");
        }
        ReentrantLock reservationLock = reservationLock(token);
        reservationLock.lock();
        try {
            MatchAggregate.ReservationCancellationStatus result = allocator.cancel(token);
            if (result == MatchAggregate.ReservationCancellationStatus.CANCELLED
                    || result == MatchAggregate.ReservationCancellationStatus.ALREADY_CANCELLED) {
                reservationExpiries.remove(token);
                forgetCachedToken(token);
            }
            return error(request, result.name(), "");
        } finally {
            reservationLock.unlock();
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

    private ReentrantLock reservationLock(ReservationToken token) {
        return reservationLocks[Math.floorMod(token.hashCode(), reservationLocks.length)];
    }

    /** Called by the backend heartbeat so abandoned seats expire even when no new request arrives. */
    public int expireExpiredReservations() {
        return expireReservations(clockMillis.getAsLong());
    }

    /** Exposed with an explicit instant for deterministic expiry tests. */
    public int expireReservationsAt(long nowMillis) {
        return expireReservations(nowMillis);
    }

    private int expireReservations(long nowMillis) {
        int expired = 0;
        for (Map.Entry<ReservationToken, Long> entry : reservationExpiries.entrySet()) {
            ReservationToken token = entry.getKey();
            Long expiry = entry.getValue();
            if (expiry > nowMillis) continue;
            ReentrantLock reservationLock = reservationLock(token);
            // This runs on Paper's main-thread heartbeat. Never block here: a control worker may
            // own the same ticket lock while it waits for a Bukkit main-thread callback.
            if (!reservationLock.tryLock()) continue;
            try {
                Long currentExpiry = reservationExpiries.get(token);
                if (currentExpiry != null && currentExpiry <= nowMillis) {
                    allocator.cancel(token);
                    if (reservationExpiries.remove(token, currentExpiry)) {
                        forgetCachedToken(token);
                        expired++;
                    }
                }
            } finally {
                reservationLock.unlock();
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
