package dev.maceroulette.test;

import dev.maceroulette.network.AllocatorControlHandler;
import dev.maceroulette.network.domain.AllocationResult;
import dev.maceroulette.network.domain.CleanupResult;
import dev.maceroulette.network.domain.CreationPolicy;
import dev.maceroulette.network.domain.MatchAggregate;
import dev.maceroulette.network.domain.MatchAllocator;
import dev.maceroulette.network.domain.MatchId;
import dev.maceroulette.network.domain.MatchLifecycle;
import dev.maceroulette.network.domain.MembershipState;
import dev.maceroulette.network.domain.MembershipToken;
import dev.maceroulette.network.domain.PlayAgainResult;
import dev.maceroulette.network.domain.PlayerId;
import dev.maceroulette.network.domain.ReservationToken;
import dev.maceroulette.network.control.SecureControlFrame;
import dev.maceroulette.network.control.NetworkMessage;
import dev.maceroulette.network.control.AuthenticatedMessageCodec;
import dev.maceroulette.network.control.AuthenticatedControlServer;
import dev.maceroulette.network.domain.DurableMatchIdStore;
import dev.maceroulette.game.clone.FakeEntityIdAllocator;
import dev.maceroulette.core.MatchSession;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;

/** Deterministic tests for the isolated Phase 3A network domain. */
final class NetworkDomainTests {

    private NetworkDomainTests() {
    }

    static void run(BiConsumer<String, Boolean> check) {
        identityAndLifecycle(check);
        allocatorSelectionAndCreation(check);
        reservationAndTokenSafety(check);
        capacityAndCountdown(check);
        playAgainAndFallback(check);
        cleanupContract(check);
        deterministicIsolationAndIdempotency(check);
        concurrentAllocationIsAtomic(check);
        authenticatedControlFrames(check);
        applicationProtocolMessages(check);
        authenticatedApplicationChannel(check);
        authenticatedTransportLoopback(check);
        reservationBeforeVerifiedArrival(check);
        controlCallbacksDoNotBlockHeartbeatOrIndependentReservations(check);
        reservationLeaseStartsAfterProvisioning(check);
        durableMatchIds(check);
        fakeEntityIdAllocation(check);
        reservationExpiry(check);
    }

    private static void authenticatedControlFrames(BiConsumer<String, Boolean> check) {
        byte[] secret = new byte[32];
        java.util.Arrays.fill(secret, (byte) 0x5a);
        Instant now = Instant.parse("2026-12-08T12:00:00Z");
        UUID requestId = UUID.fromString("00000000-0000-0000-0000-000000000123");
        SecureControlFrame frame = new SecureControlFrame("proxy-east", 1, now, now.plusSeconds(10),
                requestId, new byte[]{1, 2, 3});
        byte[] wire = frame.encode(secret);
        SecureControlFrame.ReplayGuard guard = new SecureControlFrame.ReplayGuard();
        SecureControlFrame decoded = SecureControlFrame.decode(wire, secret, now.plusSeconds(1), guard);
        check.accept("authenticated control frame preserves bounded body and correlation ID",
                decoded.sender().equals("proxy-east") && decoded.requestId().equals(requestId)
                        && java.util.Arrays.equals(decoded.body(), new byte[]{1, 2, 3}));
        check.accept("authenticated control frame consumes sequence only once",
                throwsSecurity(() -> SecureControlFrame.decode(wire, secret, now.plusSeconds(1), guard)));
        byte[] tampered = wire.clone();
        tampered[tampered.length - 1] ^= 0x01;
        check.accept("authenticated control frame rejects altered MAC-covered bytes",
                throwsSecurity(() -> SecureControlFrame.decode(tampered, secret, now.plusSeconds(1),
                        new SecureControlFrame.ReplayGuard())));
        check.accept("authenticated control frame rejects expiration",
                throwsSecurity(() -> SecureControlFrame.decode(wire, secret, now.plusSeconds(11),
                        new SecureControlFrame.ReplayGuard())));
        check.accept("authenticated control frame rejects weak configured secrets",
                throwsIllegalArgument(() -> frame.encode(new byte[16])));
        check.accept("replay state can be snapshotted and restored without sequence rollback",
                guard.snapshot().get("proxy-east") == 1L);
        SecureControlFrame.ReplayGuard restored = new SecureControlFrame.ReplayGuard();
        restored.restore(guard.snapshot());
        check.accept("restored replay high-water mark rejects a frame replay after restart",
                throwsSecurity(() -> SecureControlFrame.decode(wire, secret, now.plusSeconds(1), restored)));
        check.accept("replay-state restore rejects rollback atomically",
                throwsIllegalArgument(() -> restored.restore(java.util.Map.of("proxy-east", 0L,
                        "proxy-west", 4L))) && !restored.snapshot().containsKey("proxy-west"));
    }

    private static boolean throwsSecurity(Runnable operation) {
        try { operation.run(); return false; } catch (SecurityException expected) { return true; }
    }

    private static boolean throwsIllegalArgument(Runnable operation) {
        try { operation.run(); return false; } catch (IllegalArgumentException expected) { return true; }
    }

    private static void applicationProtocolMessages(BiConsumer<String, Boolean> check) {
        UUID correlation = UUID.fromString("a0000000-0000-4000-8000-000000000001");
        UUID player = UUID.fromString("a0000000-0000-4000-8000-000000000002");
        NetworkMessage reserve = new NetworkMessage(NetworkMessage.Type.RESERVE_REQUEST, correlation, player,
                "hub-paper", "", 0, 0, 0, "", "", "");
        check.accept("typed protocol preserves reservation requests and correlation identity",
                NetworkMessage.decode(reserve.encode()).equals(reserve));
        NetworkMessage ticket = new NetworkMessage(NetworkMessage.Type.RESERVATION_RESULT, correlation, player,
                "", "mace-backend", 12, 31, 1_799_000_000_000L,
                "0123456789abcdef0123456789abcdef0123456789A", "RESERVED_EXISTING", "");
        NetworkMessage decoded = NetworkMessage.decode(ticket.encode());
        check.accept("typed protocol preserves backend match generation and opaque reservation ticket",
                decoded.equals(ticket) && decoded.matchId() == 12 && decoded.generation() == 31);
        byte[] truncated = java.util.Arrays.copyOf(reserve.encode(), reserve.encode().length - 1);
        check.accept("typed protocol rejects truncated and oversized application frames",
                throwsIllegalArgument(() -> NetworkMessage.decode(truncated))
                        && throwsIllegalArgument(() -> NetworkMessage.decode(new byte[NetworkMessage.MAX_BYTES + 1])));
        check.accept("typed protocol refuses reservation success without a ticket or expiry",
                throwsIllegalArgument(() -> new NetworkMessage(NetworkMessage.Type.RESERVATION_RESULT,
                        correlation, player, "", "mace-backend", 12, 31, 0, "", "RESERVED", "")));
    }

    private static void authenticatedApplicationChannel(BiConsumer<String, Boolean> check) {
        Instant now = Instant.parse("2026-12-08T00:00:00Z");
        UUID request = UUID.fromString("a0000000-0000-4000-8000-000000000011");
        UUID player = UUID.fromString("a0000000-0000-4000-8000-000000000012");
        byte[] secret = new byte[32];
        java.util.Arrays.fill(secret, (byte) 0x4c);
        AuthenticatedMessageCodec sender = new AuthenticatedMessageCodec("hub-paper", secret,
                new SecureControlFrame.ReplayGuard(), 0);
        AuthenticatedMessageCodec receiver = new AuthenticatedMessageCodec("backend", secret,
                new SecureControlFrame.ReplayGuard(), 0);
        NetworkMessage message = new NetworkMessage(NetworkMessage.Type.RESERVE_REQUEST, request, player,
                "hub-paper", "", 0, 0, 0, "", "", "");
        byte[] wire = sender.encode(message, now, java.time.Duration.ofSeconds(15));
        check.accept("authenticated typed channel binds sender identity and application correlation",
                receiver.decode(wire, now, "hub-paper").equals(message));
        check.accept("authenticated typed channel rejects a replayed sequence",
                throwsSecurity(() -> receiver.decode(wire, now, "hub-paper")));
        check.accept("authenticated typed channel rejects a mismatched expected peer",
                throwsSecurity(() -> new AuthenticatedMessageCodec("other", secret,
                        new SecureControlFrame.ReplayGuard(), 0).decode(wire, now, "proxy")));
        byte[] wrongSecret = new byte[32];
        check.accept("authenticated typed channel rejects forged traffic",
                throwsSecurity(() -> new AuthenticatedMessageCodec("backend", wrongSecret,
                        new SecureControlFrame.ReplayGuard(), 0).decode(wire, now, "hub-paper")));
    }

    private static void authenticatedTransportLoopback(BiConsumer<String, Boolean> check) {
        try {
            byte[] secret = new byte[32];
            java.util.Arrays.fill(secret, (byte) 0x27);
            UUID requestId = UUID.fromString("a0000000-0000-4000-8000-000000000021");
            UUID playerId = UUID.fromString("a0000000-0000-4000-8000-000000000022");
            NetworkMessage request = new NetworkMessage(NetworkMessage.Type.RESERVE_REQUEST, requestId, playerId,
                    "hub-paper", "", 0, 0, 0, "", "", "");
            try (AuthenticatedControlServer server = new AuthenticatedControlServer(
                    new java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), 0),
                    "backend", secret, Set.of("hub-paper"), 2, 8,
                    (peer, message) -> new NetworkMessage(NetworkMessage.Type.RESERVATION_RESULT,
                            message.requestId(), message.playerId(), "", "backend", 0, 0, 0,
                            "", "REJECTED", "capacity unavailable"))) {
                server.start();
                byte[] wire = new AuthenticatedMessageCodec("hub-paper", secret,
                        new SecureControlFrame.ReplayGuard(), 0)
                        .encode(request, Instant.now(), java.time.Duration.ofSeconds(10));
                NetworkMessage response = exchange(server.port(), wire, secret);
                check.accept("bounded loopback control endpoint authenticates peers and dispatches one typed request",
                        response != null && response.type() == NetworkMessage.Type.RESERVATION_RESULT
                                && response.status().equals("REJECTED") && response.requestId().equals(requestId));
                boolean replayRejected = exchange(server.port(), wire, secret) == null;
                check.accept("loopback control endpoint rejects a replayed authenticated frame", replayRejected);
            }
        } catch (Exception failure) {
            check.accept("bounded authenticated loopback transport completes request/replay checks", false);
        }
    }

    private static NetworkMessage exchange(int port, byte[] wire, byte[] secret) throws IOException {
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), port), 1_000);
            socket.setSoTimeout(1_000);
            try (java.io.DataOutputStream output = new java.io.DataOutputStream(socket.getOutputStream());
                    java.io.DataInputStream input = new java.io.DataInputStream(socket.getInputStream())) {
                output.write(wire);
                output.flush();
                try {
                    int length = input.readInt();
                    if (length < 1 || length > SecureControlFrame.MAX_FRAME_BYTES) return null;
                    byte[] responseWire = new byte[Integer.BYTES + length];
                    java.nio.ByteBuffer.wrap(responseWire).putInt(length);
                    input.readFully(responseWire, Integer.BYTES, length);
                    return new AuthenticatedMessageCodec("hub-paper", secret,
                            new SecureControlFrame.ReplayGuard(), 0).decode(responseWire, Instant.now(), "backend");
                } catch (IOException | SecurityException rejected) {
                    return null;
                }
            }
        }
    }

    private static void reservationBeforeVerifiedArrival(BiConsumer<String, Boolean> check) {
        MatchAllocator allocator = new MatchAllocator();
        java.util.concurrent.atomic.AtomicBoolean arrivalVerified = new java.util.concurrent.atomic.AtomicBoolean();
        AllocatorControlHandler handler = new AllocatorControlHandler("backend", allocator,
                (peer, arrival) -> arrivalVerified.get() && peer.equals("hub-paper"));
        UUID player = UUID.fromString("a0000000-0000-4000-8000-000000000031");
        UUID reserveId = UUID.fromString("a0000000-0000-4000-8000-000000000032");
        NetworkMessage reserve = new NetworkMessage(NetworkMessage.Type.RESERVE_REQUEST, reserveId, player,
                "hub-paper", "", 0, 0, 0, "", "", "");
        NetworkMessage ticket = handler.apply("hub-paper", reserve);
        MatchId matchId = new MatchId((int) ticket.matchId());
        MatchAggregate match = allocator.find(matchId).orElseThrow();
        NetworkMessage arrival = new NetworkMessage(NetworkMessage.Type.ARRIVAL_REQUEST,
                UUID.fromString("a0000000-0000-4000-8000-000000000033"), player,
                "hub-paper", "backend", ticket.matchId(), ticket.generation(), ticket.expiresAtMillis(),
                ticket.token(), "", "");
        NetworkMessage refused = handler.apply("hub-paper", arrival);
        boolean noMembershipBeforeVerify = refused.status().equals("ARRIVAL_UNVERIFIED")
                && match.membershipFor(new PlayerId(player)).isEmpty();
        arrivalVerified.set(true);
        NetworkMessage admitted = handler.apply("hub-paper", arrival);
        NetworkMessage repeated = handler.apply("hub-paper", arrival);
        check.accept("reservation precedes transfer; membership is absent until backend arrival is verified",
                ticket.status().equals("RESERVED_NEW") && ticket.expiresAtMillis() > System.currentTimeMillis()
                        && noMembershipBeforeVerify && admitted.status().equals("ADMITTED")
                        && repeated.status().equals("ADMITTED")
                        && match.membershipFor(new PlayerId(player)).isPresent());
    }

    private static void controlCallbacksDoNotBlockHeartbeatOrIndependentReservations(
            BiConsumer<String, Boolean> check) {
        MatchAllocator allocator = new MatchAllocator();
        CountDownLatch firstProvisionStarted = new CountDownLatch(1);
        CountDownLatch secondProvisionStarted = new CountDownLatch(1);
        CountDownLatch releaseFirstProvision = new CountDownLatch(1);
        AtomicInteger provisionCalls = new AtomicInteger();
        AllocatorControlHandler handler = new AllocatorControlHandler("backend", allocator,
                (peer, arrival) -> true,
                (id, generation) -> {
                    int call = provisionCalls.incrementAndGet();
                    if (call == 1) {
                        firstProvisionStarted.countDown();
                        try { return releaseFirstProvision.await(2, TimeUnit.SECONDS); }
                        catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            return false;
                        }
                    }
                    secondProvisionStarted.countDown();
                    return true;
                }, (peer, arrival, member) -> true);
        UUID playerA = UUID.fromString("a0000000-0000-4000-8000-000000000051");
        UUID playerB = UUID.fromString("a0000000-0000-4000-8000-000000000052");
        NetworkMessage requestA = new NetworkMessage(NetworkMessage.Type.RESERVE_REQUEST,
                UUID.fromString("a0000000-0000-4000-8000-000000000053"), playerA,
                "velocity-main", "backend", 0, 0, 0, "", "", "");
        NetworkMessage requestB = new NetworkMessage(NetworkMessage.Type.RESERVE_REQUEST,
                UUID.fromString("a0000000-0000-4000-8000-000000000054"), playerB,
                "velocity-main", "backend", 0, 0, 0, "", "", "");
        ExecutorService workers = Executors.newFixedThreadPool(3);
        Future<NetworkMessage> first = null;
        Future<NetworkMessage> second = null;
        boolean heartbeatResponsive = false;
        boolean independentProvisionEntered = false;
        try {
            first = workers.submit(() -> handler.apply("velocity-main", requestA));
            boolean firstEntered = firstProvisionStarted.await(2, TimeUnit.SECONDS);
            Future<Integer> heartbeat = workers.submit(handler::expireExpiredReservations);
            try { heartbeatResponsive = heartbeat.get(1, TimeUnit.SECONDS) == 0; }
            catch (TimeoutException blockedByControlCallback) { heartbeatResponsive = false; }
            second = workers.submit(() -> handler.apply("velocity-main", requestB));
            independentProvisionEntered = secondProvisionStarted.await(1, TimeUnit.SECONDS);
            releaseFirstProvision.countDown();
            NetworkMessage resultA = first.get(2, TimeUnit.SECONDS);
            NetworkMessage resultB = second.get(2, TimeUnit.SECONDS);
            check.accept("a cold provision never holds the shared control monitor across a Paper heartbeat or another player's reservation",
                    firstEntered && heartbeatResponsive && independentProvisionEntered
                            && resultA.status().startsWith("RESERVED")
                            && resultB.status().startsWith("RESERVED")
                            && resultA.matchId() == resultB.matchId()
                            && !resultA.token().equals(resultB.token()));
        } catch (Exception failure) {
            releaseFirstProvision.countDown();
            check.accept("a cold provision never holds the shared control monitor across a Paper heartbeat or another player's reservation",
                    false);
        } finally {
            releaseFirstProvision.countDown();
            workers.shutdownNow();
        }
    }

    private static void reservationLeaseStartsAfterProvisioning(BiConsumer<String, Boolean> check) {
        MatchAllocator allocator = new MatchAllocator();
        AtomicLong clock = new AtomicLong(1_800_000_000_000L);
        AllocatorControlHandler handler = new AllocatorControlHandler("backend", allocator,
                (peer, arrival) -> true,
                (id, generation) -> { clock.addAndGet(15_000L); return true; },
                (peer, arrival, member) -> true, clock::get);
        NetworkMessage request = new NetworkMessage(NetworkMessage.Type.RESERVE_REQUEST,
                UUID.fromString("a0000000-0000-4000-8000-000000000055"),
                UUID.fromString("a0000000-0000-4000-8000-000000000056"),
                "velocity-main", "backend", 0, 0, 0, "", "", "");
        NetworkMessage reserved = handler.apply("velocity-main", request);
        check.accept("reservation transfer window begins after cold match provisioning completes",
                reserved.status().startsWith("RESERVED")
                        && reserved.expiresAtMillis() == clock.get() + AllocatorControlHandler.RESERVATION_TTL_MILLIS);
    }

    private static void reservationExpiry(BiConsumer<String, Boolean> check) {
        MatchAllocator allocator = new MatchAllocator();
        java.util.concurrent.atomic.AtomicLong clock = new java.util.concurrent.atomic.AtomicLong(1_800_000_000_000L);
        AllocatorControlHandler handler = new AllocatorControlHandler("backend", allocator,
                (peer, arrival) -> true, (id, generation) -> true, (peer, arrival, member) -> true, clock::get);
        UUID player = UUID.fromString("a0000000-0000-4000-8000-000000000041");
        NetworkMessage request = new NetworkMessage(NetworkMessage.Type.RESERVE_REQUEST,
                UUID.fromString("a0000000-0000-4000-8000-000000000042"), player,
                "velocity-main", "backend", 0, 0, 0, "", "", "");
        NetworkMessage reserved = handler.apply("velocity-main", request);
        NetworkMessage duplicate = handler.apply("velocity-main", request);
        NetworkMessage reusedId = handler.apply("velocity-main", new NetworkMessage(
                NetworkMessage.Type.RESERVE_REQUEST, request.requestId(),
                UUID.fromString("a0000000-0000-4000-8000-000000000043"),
                "velocity-main", "backend", 0, 0, 0, "", "", ""));
        MatchAggregate match = allocator.find(new MatchId((int) reserved.matchId())).orElseThrow();
        boolean duplicateIsStable = duplicate.equals(reserved)
                && reusedId.status().equals("REQUEST_ID_REUSE") && allocator.matches().size() == 1
                && match.capacityUsed() == 1;
        clock.set(reserved.expiresAtMillis() - 1);
        int beforeExpiry = handler.expireExpiredReservations();
        clock.set(reserved.expiresAtMillis());
        int atExpiry = handler.expireExpiredReservations();
        check.accept("backend heartbeat releases pending reservation at its absolute expiry",
                reserved.status().startsWith("RESERVED") && duplicateIsStable && match.capacityUsed() == 0
                        && beforeExpiry == 0 && atExpiry == 1
                        && handler.expireExpiredReservations() == 0);
    }

    private static void durableMatchIds(BiConsumer<String, Boolean> check) {
        Path directory = null;
        try {
            directory = Files.createTempDirectory("mace-match-ids-");
            Path file = directory.resolve("next-id.bin");
            try (DurableMatchIdStore ids = new DurableMatchIdStore(file)) {
                check.accept("durable match IDs begin at one and burn before returning",
                        ids.allocate().value() == 1 && ids.allocate().value() == 2 && ids.nextId() == 3);
            }
            try (DurableMatchIdStore reopened = new DurableMatchIdStore(file)) {
                check.accept("durable match ID resumes monotonically after close and reopen",
                        reopened.allocate().value() == 3);
            }
            Files.write(file, new byte[]{1, 2, 3});
            boolean corruptRejected;
            try (DurableMatchIdStore ignored = new DurableMatchIdStore(file)) {
                corruptRejected = false;
            } catch (IOException expected) {
                corruptRejected = true;
            }
            check.accept("corrupt durable ID state fails closed without reuse", corruptRejected);

            Path allocatorDirectory = directory.resolve("bounded");
            Files.createDirectories(allocatorDirectory);
            try (DurableMatchIdStore durable = new DurableMatchIdStore(allocatorDirectory.resolve("ids.bin"))) {
                MatchAllocator bounded = new MatchAllocator(durable, 2);
                MatchAggregate one = bounded.createMatch();
                MatchAggregate two = bounded.createMatch();
                one.requestClose();
                two.requestClose();
                AllocationResult limited = bounded.allocate(player(90), Optional.empty(), CreationPolicy.CREATE_IF_NEEDED);
                check.accept("production allocator uses durable increasing IDs and enforces instance cap",
                        one.id().value() == 1 && two.id().value() == 2
                                && one.generation() == 1 && two.generation() == 2
                                && !bounded.canCreateMatch()
                                && limited.status() == AllocationResult.Status.INSTANCE_LIMIT_REACHED);
                check.accept("closing or uncertain matches cannot be retired to free an instance slot",
                        !bounded.retireClosed(one.id()) && !bounded.canCreateMatch());
                one.recordCleanupResult(CleanupResult.complete("verified"));
                two.recordCleanupResult(CleanupResult.complete("verified"));
                check.accept("only cleanup-COMPLETE matches can be retired from the active directory",
                        bounded.retireClosed(one.id()) && bounded.retireClosed(two.id())
                                && bounded.canCreateMatch());
                AllocationResult afterRetire = bounded.allocate(player(91), Optional.empty(),
                        CreationPolicy.CREATE_IF_NEEDED);
                check.accept("retired match capacity is reusable without recycling its durable numeric ID",
                        afterRetire.status() == AllocationResult.Status.RESERVED_NEW
                                && afterRetire.matchId().orElseThrow().value() == 3);
            }
        } catch (IOException failure) {
            check.accept("durable ID persistence test completes on a local filesystem", false);
        } finally {
            if (directory != null) {
                try (var paths = Files.walk(directory)) {
                    for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                        Files.deleteIfExists(path);
                    }
                } catch (IOException ignored) {
                    // Temporary test files are not production state.
                }
            }
        }
    }

    private static void fakeEntityIdAllocation(BiConsumer<String, Boolean> check) {
        Set<Integer> ids = new java.util.HashSet<>();
        int first = FakeEntityIdAllocator.allocate();
        int second = FakeEntityIdAllocator.allocate();
        ids.add(first);
        ids.add(second);
        FakeEntityIdAllocator.retire(first);
        int third = FakeEntityIdAllocator.allocate();
        check.accept("backend-wide fake entity IDs are distinct and retired IDs are not reused",
                third != first && third != second && ids.add(third));
        FakeEntityIdAllocator.retire(second);
        FakeEntityIdAllocator.retire(third);
        check.accept("fake entity ID allocator reports no leaked live IDs after retirement",
                FakeEntityIdAllocator.liveCount() == 0);
    }

    private static void identityAndLifecycle(BiConsumer<String, Boolean> check) {
        MatchAggregate match = new MatchAggregate(new MatchId(41), 7);
        check.accept("match identity retains deterministic ID and generation",
                match.id().value() == 41 && match.generation() == 7 && match.version() == 0);
        check.accept("new match begins waiting with empty membership", match.lifecycle() == MatchLifecycle.WAITING
                && match.capacityUsed() == 0 && match.eligiblePlayerCount() == 0);
        check.accept("waiting cannot jump directly to running",
                match.transitionTo(MatchLifecycle.RUNNING)
                        == MatchAggregate.LifecycleTransitionStatus.INVALID_TRANSITION);
        check.accept("countdown cannot begin below minimum",
                match.transitionTo(MatchLifecycle.COUNTDOWN)
                        == MatchAggregate.LifecycleTransitionStatus.PRECONDITION_FAILED);
        check.accept("lifecycle exposes no direct waiting-to-closed edge",
                !MatchLifecycle.WAITING.canTransitionTo(MatchLifecycle.CLOSED));

        admit(match, player(1));
        admit(match, player(2));
        admit(match, player(3));
        check.accept("three admitted players remain waiting", match.lifecycle() == MatchLifecycle.WAITING);
        admit(match, player(4));
        check.accept("fourth admitted player moves waiting to countdown",
                match.lifecycle() == MatchLifecycle.COUNTDOWN);
        check.accept("countdown to starting is blocked before four seconds elapse",
                match.transitionTo(MatchLifecycle.STARTING)
                        == MatchAggregate.LifecycleTransitionStatus.PRECONDITION_FAILED);
        check.accept("waiting-to-countdown and countdown-to-starting are legal directed edges",
                MatchLifecycle.WAITING.canTransitionTo(MatchLifecycle.COUNTDOWN)
                        && MatchLifecycle.COUNTDOWN.canTransitionTo(MatchLifecycle.STARTING));
        check.accept("countdown reaching zero enters starting",
                match.advanceCountdown(MatchAggregate.COUNTDOWN_SECONDS) == MatchAggregate.CountdownStatus.STARTING
                        && match.lifecycle() == MatchLifecycle.STARTING);
        check.accept("starting enters running with four eligible players",
                match.transitionTo(MatchLifecycle.RUNNING)
                        == MatchAggregate.LifecycleTransitionStatus.TRANSITIONED);
        check.accept("running cannot return to waiting",
                match.transitionTo(MatchLifecycle.WAITING)
                        == MatchAggregate.LifecycleTransitionStatus.INVALID_TRANSITION);

        MatchAggregate belowMinimum = readyToStart(10, 10);
        MembershipToken departing = belowMinimum.membershipFor(player(10)).orElseThrow().token();
        belowMinimum.depart(departing);
        check.accept("start is rejected if eligible count falls below four before start commits",
                belowMinimum.lifecycle() == MatchLifecycle.WAITING
                        && belowMinimum.transitionTo(MatchLifecycle.RUNNING)
                        == MatchAggregate.LifecycleTransitionStatus.INVALID_TRANSITION);
    }

    private static void allocatorSelectionAndCreation(BiConsumer<String, Boolean> check) {
        MatchAllocator allocator = new MatchAllocator();
        MatchAggregate first = allocator.createMatch();
        MatchAggregate second = allocator.createMatch();
        MatchAggregate third = allocator.createMatch();
        check.accept("explicit match creation allocates deterministic increasing numeric IDs",
                first.id().value() == 1 && second.id().value() == 2 && third.id().value() == 3
                        && first.generation() < second.generation());

        AllocationResult lowest = allocator.allocate(player(100), Optional.empty(), CreationPolicy.EXISTING_ONLY);
        check.accept("allocator selects the lowest numeric eligible match, not the most populated",
                lowest.status() == AllocationResult.Status.RESERVED_EXISTING
                        && lowest.matchId().orElseThrow().equals(first.id()));

        MatchAllocator skips = new MatchAllocator();
        MatchAggregate full = skips.createMatch();
        fillToEight(full, 200);
        MatchAggregate closing = skips.createMatch();
        closing.requestClose();
        MatchAggregate closed = skips.createMatch();
        closed.requestClose();
        closed.recordCleanupResult(CleanupResult.complete("verified"));
        MatchAggregate eligible = skips.createMatch();
        AllocationResult selected = skips.allocate(player(300), Optional.empty(), CreationPolicy.EXISTING_ONLY);
        check.accept("full, closing, and closed matches are skipped",
                selected.matchId().orElseThrow().equals(eligible.id())
                        && full.lifecycle() != MatchLifecycle.CLOSED
                        && closing.lifecycle() == MatchLifecycle.CLOSING
                        && closed.lifecycle() == MatchLifecycle.CLOSED);

        MatchAllocator noMatch = new MatchAllocator();
        noMatch.createMatch().requestClose();
        AllocationResult absent = noMatch.allocate(player(400), Optional.empty(), CreationPolicy.EXISTING_ONLY);
        check.accept("existing-only allocation reports no eligible match without creating one",
                absent.status() == AllocationResult.Status.NO_ELIGIBLE_MATCH && noMatch.matches().size() == 1);
        AllocationResult created = noMatch.allocate(player(400), Optional.empty(), CreationPolicy.CREATE_IF_NEEDED);
        check.accept("creation policy explicitly creates and reserves a new logical match",
                created.status() == AllocationResult.Status.RESERVED_NEW
                        && created.matchId().orElseThrow().value() == 2
                        && noMatch.matches().size() == 2);
    }

    private static void reservationAndTokenSafety(BiConsumer<String, Boolean> check) {
        MatchAggregate match = new MatchAggregate(new MatchId(5), 2);
        PlayerId player = player(501);
        MatchAggregate.ReservationAttempt first = match.reserve(player);
        MatchAggregate.ReservationAttempt duplicate = match.reserve(player);
        check.accept("reservation is distinct from membership and duplicate reserve is idempotent",
                first.status() == MatchAggregate.ReservationStatus.RESERVED
                        && duplicate.status() == MatchAggregate.ReservationStatus.ALREADY_RESERVED
                        && first.token().equals(duplicate.token())
                        && match.membershipFor(player).isEmpty()
                        && match.capacityUsed() == 1 && match.eligiblePlayerCount() == 0);
        ReservationToken token = first.token().orElseThrow();
        MatchAggregate.ConfirmationAttempt confirmation = match.confirm(token);
        check.accept("exact reservation confirmation creates admitted membership",
                confirmation.status() == MatchAggregate.ConfirmationStatus.ADMITTED
                        && match.membershipFor(player).orElseThrow().state() == MembershipState.ADMITTED
                        && match.capacityUsed() == 1 && match.eligiblePlayerCount() == 1);
        check.accept("repeated confirmation is safe and returns the same membership token",
                match.confirm(token).status() == MatchAggregate.ConfirmationStatus.ALREADY_CONFIRMED
                        && match.confirm(token).token().equals(confirmation.token()));
        check.accept("admitted player cannot create a second reservation in the same match",
                match.reserve(player).status() == MatchAggregate.ReservationStatus.ALREADY_MEMBER);

        MatchAggregate stale = new MatchAggregate(new MatchId(6), 3);
        PlayerId stalePlayer = player(602);
        ReservationToken old = stale.reserve(stalePlayer).token().orElseThrow();
        check.accept("reservation cancellation releases capacity exactly once",
                stale.cancelReservation(old) == MatchAggregate.ReservationCancellationStatus.CANCELLED
                        && stale.cancelReservation(old)
                        == MatchAggregate.ReservationCancellationStatus.ALREADY_CANCELLED
                        && stale.capacityUsed() == 0);
        ReservationToken newer = stale.reserve(stalePlayer).token().orElseThrow();
        check.accept("stale confirmation and cancellation cannot affect a newer reservation",
                !old.equals(newer)
                        && stale.confirm(old).status() == MatchAggregate.ConfirmationStatus.STALE_RESERVATION
                        && stale.cancelReservation(old)
                        == MatchAggregate.ReservationCancellationStatus.ALREADY_CANCELLED
                        && stale.reservationFor(stalePlayer).orElseThrow().equals(newer));
        check.accept("new reservation remains confirmable after stale operations",
                stale.confirm(newer).status() == MatchAggregate.ConfirmationStatus.ADMITTED);

        MatchAggregate generationMatch = new MatchAggregate(new MatchId(7), 11);
        PlayerId generationPlayer = player(703);
        ReservationToken valid = generationMatch.reserve(generationPlayer).token().orElseThrow();
        ReservationToken wrongGeneration = new ReservationToken(valid.matchId(), valid.matchGeneration() + 1,
                valid.playerId(), valid.sequence());
        check.accept("wrong match generation is rejected as stale",
                generationMatch.confirm(wrongGeneration).status()
                        == MatchAggregate.ConfirmationStatus.STALE_RESERVATION);
        MembershipToken member = generationMatch.confirm(valid).token().orElseThrow();
        MembershipToken staleMember = new MembershipToken(member.matchId(), member.matchGeneration() + 1,
                member.playerId(), member.sequence());
        check.accept("stale membership token cannot depart the current member",
                generationMatch.depart(staleMember) == MatchAggregate.MembershipMutationStatus.STALE_MEMBERSHIP
                        && generationMatch.membershipFor(generationPlayer).orElseThrow().state()
                        == MembershipState.ADMITTED);

        MatchAggregate closing = new MatchAggregate(new MatchId(8), 12);
        ReservationToken pending = closing.reserve(player(804)).token().orElseThrow();
        closing.requestClose();
        check.accept("closing invalidates pending reservation and stops further admission",
                closing.reserve(player(805)).status() == MatchAggregate.ReservationStatus.NOT_ACCEPTING
                        && closing.confirm(pending).status()
                        == MatchAggregate.ConfirmationStatus.STALE_RESERVATION);
    }

    private static void capacityAndCountdown(BiConsumer<String, Boolean> check) {
        MatchAggregate match = new MatchAggregate(new MatchId(20), 20);
        admit(match, player(2001));
        admit(match, player(2002));
        admit(match, player(2003));
        check.accept("countdown does not start at three eligible players",
                match.lifecycle() == MatchLifecycle.WAITING && match.countdownRemainingSeconds() == 0);
        admit(match, player(2004));
        check.accept("countdown starts at exactly four eligible admitted players and exactly four seconds",
                match.lifecycle() == MatchLifecycle.COUNTDOWN
                        && match.eligiblePlayerCount() == 4
                        && match.countdownRemainingSeconds() == MatchAggregate.COUNTDOWN_SECONDS);
        match.advanceCountdown(1);
        int remaining = match.countdownRemainingSeconds();
        admit(match, player(2005));
        check.accept("late arrival does not restart the running countdown",
                match.lifecycle() == MatchLifecycle.COUNTDOWN && match.countdownRemainingSeconds() == remaining);
        check.accept("countdown advances through explicit deterministic time only",
                match.advanceCountdown(2) == MatchAggregate.CountdownStatus.ADVANCED
                        && match.countdownRemainingSeconds() == 1);
        check.accept("negative elapsed time is rejected without changing countdown",
                match.advanceCountdown(-1) == MatchAggregate.CountdownStatus.INVALID_SECONDS
                        && match.countdownRemainingSeconds() == 1);
        check.accept("countdown reaches starting after its remaining explicit second",
                match.advanceCountdown(1) == MatchAggregate.CountdownStatus.STARTING
                        && match.lifecycle() == MatchLifecycle.STARTING);
        check.accept("all five admitted players remain represented after countdown",
                match.eligiblePlayerCount() == 5 && match.capacityUsed() == 5);

        MatchAggregate cancels = new MatchAggregate(new MatchId(21), 21);
        List<MembershipToken> members = new java.util.ArrayList<>();
        for (int i = 0; i < 4; i++) {
            members.add(admit(cancels, player(2100 + i)));
        }
        check.accept("fourth arrival starts countdown at four seconds", cancels.countdownRemainingSeconds() == 4);
        cancels.depart(members.get(0));
        check.accept("dropping below four cancels countdown and returns to waiting",
                cancels.lifecycle() == MatchLifecycle.WAITING && cancels.countdownRemainingSeconds() == 0
                        && cancels.eligiblePlayerCount() == 3);
        admit(cancels, player(2100));
        check.accept("recrossing four starts a fresh four-second countdown",
                cancels.lifecycle() == MatchLifecycle.COUNTDOWN
                        && cancels.countdownRemainingSeconds() == MatchAggregate.COUNTDOWN_SECONDS);

        MatchAggregate full = new MatchAggregate(new MatchId(22), 22);
        fillToEight(full, 2200);
        check.accept("eighth admitted player fills the match at capacity eight",
                full.eligiblePlayerCount() == 8 && full.capacityUsed() == 8 && full.availableCapacity() == 0);
        check.accept("ninth reservation is rejected", full.reserve(player(2299)).status()
                == MatchAggregate.ReservationStatus.FULL);

        MatchAggregate reservations = new MatchAggregate(new MatchId(23), 23);
        for (int i = 0; i < 8; i++) {
            reservations.reserve(player(2300 + i));
        }
        check.accept("reservations consume capacity but do not count toward start eligibility",
                reservations.capacityUsed() == 8 && reservations.eligiblePlayerCount() == 0
                        && reservations.lifecycle() == MatchLifecycle.WAITING
                        && reservations.reserve(player(2399)).status() == MatchAggregate.ReservationStatus.FULL);
    }

    private static void playAgainAndFallback(BiConsumer<String, Boolean> check) {
        MatchAllocator allocator = new MatchAllocator();
        MatchAggregate source = allocator.createMatch();
        MatchAggregate lowestTarget = allocator.createMatch();
        allocator.createMatch();
        MembershipToken eliminated = runningMatchWithOneEliminated(source, 3000);
        PlayerId player = eliminated.playerId();
        PlayAgainResult result = allocator.playAgain(player, source.id(), CreationPolicy.EXISTING_ONLY);
        check.accept("Play Again reserves the lowest eligible different match",
                result.status() == PlayAgainResult.Status.RESERVED_EXISTING
                        && result.targetMatch().orElseThrow().equals(lowestTarget.id()));
        check.accept("Play Again never selects its source match",
                result.reservation().orElseThrow().matchId().equals(lowestTarget.id())
                        && !result.reservation().orElseThrow().matchId().equals(source.id()));
        check.accept("reservation leaves source membership eliminated until target admission",
                source.membershipFor(player).orElseThrow().state() == MembershipState.ELIMINATED);
        MatchAggregate.ConfirmationAttempt admitted = allocator.confirm(result.reservation().orElseThrow());
        check.accept("target confirmation admits player and departs inactive source attachment",
                admitted.status() == MatchAggregate.ConfirmationStatus.ADMITTED
                        && lowestTarget.membershipFor(player).orElseThrow().state() == MembershipState.ADMITTED
                        && source.membershipFor(player).orElseThrow().state() == MembershipState.DEPARTED);

        MatchAllocator fallbackAllocator = new MatchAllocator();
        MatchAggregate onlySource = fallbackAllocator.createMatch();
        MembershipToken eliminatedForFallback = runningMatchWithOneEliminated(onlySource, 3100);
        PlayAgainResult fallback = fallbackAllocator.playAgain(eliminatedForFallback.playerId(), onlySource.id(),
                CreationPolicy.EXISTING_ONLY);
        check.accept("no-capacity Play Again result explicitly communicates spectator fallback",
                fallback.status() == PlayAgainResult.Status.SPECTATOR_FALLBACK
                        && fallback.targetMatch().isEmpty() && fallback.reservation().isEmpty());
        check.accept("fallback retains a non-playing spectator in source without freeing its capacity slot",
                onlySource.membershipFor(eliminatedForFallback.playerId()).orElseThrow().state()
                        == MembershipState.SPECTATOR
                        && onlySource.eligiblePlayerCount() == 3 && onlySource.capacityUsed() == 4);

        MatchAllocator createOnAgain = new MatchAllocator();
        MatchAggregate loneSource = createOnAgain.createMatch();
        MembershipToken eliminatedForCreate = runningMatchWithOneEliminated(loneSource, 3200);
        PlayAgainResult created = createOnAgain.playAgain(eliminatedForCreate.playerId(), loneSource.id(),
                CreationPolicy.CREATE_IF_NEEDED);
        check.accept("Play Again may explicitly create a new target when policy permits",
                created.status() == PlayAgainResult.Status.RESERVED_NEW
                        && created.targetMatch().orElseThrow().value() != loneSource.id().value());

        check.accept("non-eliminated player cannot invoke Play Again",
                createOnAgain.playAgain(player(3999), loneSource.id(), CreationPolicy.EXISTING_ONLY).status()
                        == PlayAgainResult.Status.PLAYER_NOT_ELIGIBLE);

        MatchSession session = new MatchSession(4, true);
        UUID eliminatedPlayer = UUID.fromString("a0000000-0000-4000-8000-000000000051");
        UUID lastPlayer = UUID.fromString("a0000000-0000-4000-8000-000000000052");
        session.join(eliminatedPlayer);
        session.join(lastPlayer);
        session.markStarted();
        session.eliminate(eliminatedPlayer);
        check.accept("explicit eliminated detach removes only spectator bookkeeping and preserves winner",
                session.leaveEliminated(eliminatedPlayer) && !session.isParticipant(eliminatedPlayer)
                        && session.participantCount() == 1 && session.winner().orElseThrow().equals(lastPlayer)
                        && !session.leaveEliminated(eliminatedPlayer));
    }

    private static void cleanupContract(BiConsumer<String, Boolean> check) {
        check.accept("cleanup outcomes are exactly COMPLETE, FAILED, and UNKNOWN",
                Set.of(CleanupResult.Status.values()).equals(Set.of(
                        CleanupResult.Status.COMPLETE, CleanupResult.Status.FAILED, CleanupResult.Status.UNKNOWN)));

        MatchAggregate failed = new MatchAggregate(new MatchId(50), 50);
        failed.requestClose();
        check.accept("FAILED cleanup is structured and leaves match closing",
                failed.recordCleanupResult(CleanupResult.failed("residual resource"))
                        == MatchAggregate.CleanupUpdateStatus.RECORDED
                        && failed.lifecycle() == MatchLifecycle.CLOSING
                        && failed.cleanupResult().orElseThrow().status() == CleanupResult.Status.FAILED);
        MatchAggregate unknown = new MatchAggregate(new MatchId(51), 51);
        unknown.requestClose();
        check.accept("UNKNOWN cleanup never closes the match",
                unknown.recordCleanupResult(CleanupResult.unknown("verification incomplete"))
                        == MatchAggregate.CleanupUpdateStatus.RECORDED
                        && unknown.lifecycle() == MatchLifecycle.CLOSING);
        MatchAggregate complete = new MatchAggregate(new MatchId(52), 52);
        complete.requestClose();
        check.accept("only COMPLETE cleanup closes the match",
                complete.recordCleanupResult(CleanupResult.complete("all checked"))
                        == MatchAggregate.CleanupUpdateStatus.CLOSED
                        && complete.lifecycle() == MatchLifecycle.CLOSED);
        check.accept("closed match is terminal and cannot accept reservations",
                complete.transitionTo(MatchLifecycle.WAITING)
                        == MatchAggregate.LifecycleTransitionStatus.INVALID_TRANSITION
                        && complete.reserve(player(5200)).status()
                        == MatchAggregate.ReservationStatus.NOT_ACCEPTING);
    }

    private static void deterministicIsolationAndIdempotency(BiConsumer<String, Boolean> check) {
        MatchAllocator allocator = new MatchAllocator();
        MatchAggregate first = allocator.createMatch();
        MatchAggregate second = allocator.createMatch();
        PlayerId shared = player(6001);
        MembershipToken firstToken = admit(first, shared);
        AllocationResult duplicateAcrossMatches = allocator.allocate(shared, Optional.empty(),
                CreationPolicy.EXISTING_ONLY);
        check.accept("allocator prevents duplicate active membership across matches",
                duplicateAcrossMatches.status() == AllocationResult.Status.PLAYER_ALREADY_ATTACHED
                        && second.membershipFor(shared).isEmpty());
        check.accept("mutating one match does not change another match's state",
                first.eligiblePlayerCount() == 1 && second.eligiblePlayerCount() == 0
                        && second.capacityUsed() == 0);
        check.accept("repeated departure is idempotent and releases exactly one capacity slot",
                first.depart(firstToken) == MatchAggregate.MembershipMutationStatus.CHANGED
                        && first.depart(firstToken) == MatchAggregate.MembershipMutationStatus.ALREADY_IN_STATE
                        && first.capacityUsed() == 0);
        ReservationToken newReservation = first.reserve(shared).token().orElseThrow();
        MembershipToken newMembership = first.confirm(newReservation).token().orElseThrow();
        check.accept("old membership token cannot depart a later attachment",
                first.depart(firstToken) == MatchAggregate.MembershipMutationStatus.STALE_MEMBERSHIP
                        && first.membershipFor(shared).orElseThrow().token().equals(newMembership)
                        && first.membershipFor(shared).orElseThrow().state() == MembershipState.ADMITTED);

        check.accept("directory exposes matches in stable numeric order",
                allocator.matches().get(0).id().value() == 1
                        && allocator.matches().get(1).id().value() == 2);
    }

    private static void concurrentAllocationIsAtomic(BiConsumer<String, Boolean> check) {
        MatchAllocator samePlayerAllocator = new MatchAllocator();
        samePlayerAllocator.createMatch();
        List<PlayerId> repeatedPlayer = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            repeatedPlayer.add(player(7000));
        }
        List<AllocationResult> repeatedResults = allocateAtOnce(samePlayerAllocator, repeatedPlayer);
        long reservedOnce = repeatedResults.stream()
                .filter(result -> result.status() == AllocationResult.Status.RESERVED_EXISTING).count();
        long duplicateReservations = repeatedResults.stream()
                .filter(result -> result.status() == AllocationResult.Status.PLAYER_ALREADY_RESERVED).count();
        check.accept("concurrent repeated allocation for one player creates exactly one reservation",
                reservedOnce == 1 && duplicateReservations == repeatedPlayer.size() - 1
                        && samePlayerAllocator.matches().get(0).capacityUsed() == 1);

        MatchAllocator lastSeatAllocator = new MatchAllocator();
        MatchAggregate oneSeatLeft = lastSeatAllocator.createMatch();
        for (int i = 0; i < MatchAggregate.MAX_PLAYERS - 1; i++) {
            admit(oneSeatLeft, player(7100 + i));
        }
        List<AllocationResult> competingResults = allocateAtOnce(lastSeatAllocator,
                List.of(player(7190), player(7191)));
        long oneSeatGranted = competingResults.stream()
                .filter(result -> result.status() == AllocationResult.Status.RESERVED_EXISTING).count();
        long oneSeatRejected = competingResults.stream()
                .filter(result -> result.status() == AllocationResult.Status.NO_ELIGIBLE_MATCH).count();
        check.accept("concurrent distinct requests cannot overbook the final capacity slot",
                oneSeatGranted == 1 && oneSeatRejected == 1
                        && oneSeatLeft.capacityUsed() == MatchAggregate.MAX_PLAYERS);
    }

    private static List<AllocationResult> allocateAtOnce(MatchAllocator allocator, List<PlayerId> players) {
        ExecutorService executor = Executors.newFixedThreadPool(players.size());
        CountDownLatch ready = new CountDownLatch(players.size());
        CountDownLatch start = new CountDownLatch(1);
        List<Future<AllocationResult>> futures = new ArrayList<>();
        try {
            for (PlayerId player : players) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return allocator.allocate(player, Optional.empty(), CreationPolicy.EXISTING_ONLY);
                }));
            }
            ready.await();
            start.countDown();
            List<AllocationResult> results = new ArrayList<>(players.size());
            for (Future<AllocationResult> future : futures) {
                results.add(future.get());
            }
            return List.copyOf(results);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError("concurrent domain test interrupted", exception);
        } catch (ExecutionException exception) {
            throw new AssertionError("concurrent domain task failed", exception.getCause());
        } finally {
            executor.shutdownNow();
        }
    }

    private static MembershipToken runningMatchWithOneEliminated(MatchAggregate match, int playerBase) {
        MembershipToken eliminated = null;
        for (int i = 0; i < MatchAggregate.MIN_PLAYERS; i++) {
            MembershipToken token = admit(match, player(playerBase + i));
            if (i == 0) {
                eliminated = token;
            }
        }
        if (match.advanceCountdown(MatchAggregate.COUNTDOWN_SECONDS) != MatchAggregate.CountdownStatus.STARTING) {
            throw new AssertionError("expected countdown to enter STARTING");
        }
        if (match.transitionTo(MatchLifecycle.RUNNING) != MatchAggregate.LifecycleTransitionStatus.TRANSITIONED) {
            throw new AssertionError("expected match to enter RUNNING");
        }
        if (match.eliminate(eliminated) != MatchAggregate.MembershipMutationStatus.CHANGED) {
            throw new AssertionError("expected first player to be eliminated");
        }
        return eliminated;
    }

    private static MembershipToken admit(MatchAggregate match, PlayerId player) {
        MatchAggregate.ReservationAttempt reservation = match.reserve(player);
        if (reservation.status() != MatchAggregate.ReservationStatus.RESERVED) {
            throw new AssertionError("reservation failed for " + player + ": " + reservation.status());
        }
        MatchAggregate.ConfirmationAttempt confirmation = match.confirm(reservation.token().orElseThrow());
        if (confirmation.status() != MatchAggregate.ConfirmationStatus.ADMITTED) {
            throw new AssertionError("confirmation failed for " + player + ": " + confirmation.status());
        }
        return confirmation.token().orElseThrow();
    }

    private static MatchAggregate readyToStart(int matchId, int playerBase) {
        MatchAggregate match = new MatchAggregate(new MatchId(matchId), matchId);
        for (int i = 0; i < MatchAggregate.MIN_PLAYERS; i++) {
            admit(match, player(playerBase + i));
        }
        match.advanceCountdown(MatchAggregate.COUNTDOWN_SECONDS);
        return match;
    }

    private static void fillToEight(MatchAggregate match, int playerBase) {
        for (int i = 0; i < MatchAggregate.MAX_PLAYERS; i++) {
            admit(match, player(playerBase + i));
        }
    }

    private static PlayerId player(long value) {
        return new PlayerId(new UUID(0, value));
    }
}
