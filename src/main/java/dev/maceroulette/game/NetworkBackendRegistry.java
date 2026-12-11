package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.MatchSession;
import dev.maceroulette.network.AllocatorControlHandler;
import dev.maceroulette.network.BackendSettings;
import dev.maceroulette.network.control.AuthenticatedControlServer;
import dev.maceroulette.network.control.AuthenticatedControlClient;
import dev.maceroulette.network.control.SecureControlFrame;
import dev.maceroulette.network.domain.CleanupResult;
import dev.maceroulette.network.domain.DurableMatchIdStore;
import dev.maceroulette.network.domain.MatchAggregate;
import dev.maceroulette.network.domain.MatchAllocator;
import dev.maceroulette.network.domain.MatchId;
import dev.maceroulette.network.domain.MatchLifecycle;
import dev.maceroulette.network.domain.MembershipState;
import dev.maceroulette.network.domain.MembershipToken;
import dev.maceroulette.network.domain.PlayerId;
import dev.maceroulette.network.control.NetworkMessage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

/** Dedicated Paper backend owner: recovery gates control admission and all matches share this JVM. */
public final class NetworkBackendRegistry implements AutoCloseable {
    // Bounded cold world/runtime creation budget, with margin below the authenticated control socket deadlines.
    private static final long MAIN_THREAD_TIMEOUT_SECONDS = 23;

    private final MaceRoulettePlugin plugin;
    private final BackendSettings settings;
    private final Path backendData;
    private final ManagedMatchWorlds worlds;
    private final Path pendingSnapshotRoot;
    private final Map<Integer, Entry> entries = new ConcurrentHashMap<>();
    private final Map<UUID, Long> backendJoinTimes = new ConcurrentHashMap<>();
    private final AtomicBoolean accepting = new AtomicBoolean();
    private DurableMatchIdStore durableIds;
    private MatchAllocator allocator;
    private AllocatorControlHandler controlHandler;
    private AuthenticatedControlServer controlServer;
    private AuthenticatedControlClient velocityClient;
    private Listener connectionObserver;
    private Listener pendingSnapshotRecovery;
    private DurablePlayerSnapshotStore pendingSnapshots;
    private BukkitTask heartbeat;
    private volatile boolean cleanShutdown = true;
    private volatile boolean permanentShutdownFailure;

    public NetworkBackendRegistry(MaceRoulettePlugin plugin, BackendSettings settings) {
        this.plugin = plugin;
        this.settings = settings;
        this.backendData = plugin.getDataFolder().toPath().resolve("network-backend").toAbsolutePath().normalize();
        this.pendingSnapshotRoot = plugin.getDataFolder().toPath().resolve("network-pending-player-snapshots");
        this.worlds = new ManagedMatchWorlds(plugin, backendData.resolve("world-owners"), plugin.getLogger());
    }

    /** Reconciliation runs before the control socket is opened. Ambiguous evidence fails closed. */
    public void start() throws IOException {
        if (!Bukkit.isPrimaryThread()) throw new IllegalStateException("backend bootstrap must run on the Paper thread");
        Files.createDirectories(backendData);
        if (Files.isSymbolicLink(backendData) || !Files.isDirectory(backendData, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("backend state path is not a real directory");
        }
        if (worlds.hasUnresolvedMarkers()) {
            throw new IOException("owned-world markers require recovery; backend admission remains closed");
        }
        rejectOrphanSnapshots(plugin.getDataFolder().toPath().resolve("matches"));
        pendingSnapshots = new DurablePlayerSnapshotStore(pendingSnapshotRoot);
        pendingSnapshots.loadAll(); // validate every deferred recovery record before admission opens
        durableIds = new DurableMatchIdStore(backendData.resolve("match-ids.bin"));
        allocator = new MatchAllocator(durableIds, settings.maximumMatches());
        byte[] secret = settings.loadSecret();
        try {
            velocityClient = new AuthenticatedControlClient(settings.velocityAddress(), settings.identity(),
                    settings.velocityIdentity(), secret, 28_000, 0, new SecureControlFrame.ReplayGuard());
            controlHandler = new AllocatorControlHandler(settings.identity(), allocator,
                    this::verifyArrival, this::ensureProvisioned, this::commitAdmission);
            controlServer = new AuthenticatedControlServer(settings.bindAddress(), settings.identity(), secret,
                    java.util.Set.copyOf(settings.peers()), settings.workerCount(), settings.queueCapacity(),
                    this::handleControlMessage);
            connectionObserver = new BackendConnectionObserver();
            pendingSnapshotRecovery = new PendingSnapshotRecoveryListener();
            plugin.getServer().getPluginManager().registerEvents(pendingSnapshotRecovery, plugin);
            plugin.getServer().getPluginManager().registerEvents(connectionObserver, plugin);
            controlServer.start();
            accepting.set(true);
            heartbeat = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
            plugin.getLogger().info("Network backend ready as " + settings.identity() + "; control listener on "
                    + settings.bindAddress().getAddress().getHostAddress() + ":" + controlServer.port()
                    + ", concurrent match limit " + settings.maximumMatches());
        } catch (RuntimeException | IOException failure) {
            accepting.set(false);
            if (controlServer != null) controlServer.close();
            if (durableIds != null) durableIds.close();
            throw failure;
        } finally {
            java.util.Arrays.fill(secret, (byte) 0);
        }
    }

    private NetworkMessage handleControlMessage(String peer, NetworkMessage request) {
        if (controlHandler == null) return new NetworkMessage(NetworkMessage.Type.ERROR, request.requestId(),
                request.playerId(), "", settings.identity(), 0, 0, 0, "", "BACKEND_STARTING", "");
        long started = System.nanoTime();
        plugin.getLogger().info("[network-op] request=" + request.requestId() + " stage=CONTROL_RECEIVED type="
                + request.type() + " player=" + request.playerId() + " peer=" + peer);
        NetworkMessage response = controlHandler.apply(peer, request);
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        long leaseRemainingMillis = response.expiresAtMillis() > 0
                ? Math.max(0L, response.expiresAtMillis() - System.currentTimeMillis()) : 0L;
        plugin.getLogger().info("[network-op] request=" + request.requestId() + " stage=CONTROL_COMPLETED type="
                + request.type() + " player=" + request.playerId() + " peer=" + peer + " result="
                + response.status() + " match=" + response.matchId() + " generation=" + response.generation()
                + " leaseRemainingMs=" + leaseRemainingMillis + " elapsedMs=" + elapsedMillis);
        plugin.getLogger().info("[network-op] request=" + request.requestId() + " type=" + request.type()
                + " player=" + request.playerId() + " peer=" + peer + " result=" + response.status() + " match=" + response.matchId()
                + " generation=" + response.generation());
        return response;
    }

    private static void rejectOrphanSnapshots(Path root) throws IOException {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return;
        if (Files.isSymbolicLink(root) || !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("match state root is not a real directory");
        }
        try (var walk = Files.walk(root)) {
            if (walk.anyMatch(path -> path.getFileName().toString().endsWith(".snapshot")
                    || path.getFileName().toString().endsWith(".tmp"))) {
                throw new IOException("unresolved player snapshot/journal evidence requires recovery");
            }
        }
    }

    private boolean ensureProvisioned(int matchId, long generation) {
        if (!accepting.get() && controlServer != null) return false;
        long started = System.nanoTime();
        plugin.getLogger().info("[network-op] match-provision id=" + matchId + " generation=" + generation
                + " stage=QUEUED_ON_MAIN");
        try {
            boolean ready = callMain(() -> provisionOnMain(matchId, generation));
            plugin.getLogger().info("[network-op] match-provision id=" + matchId + " generation=" + generation
                    + " stage=FINISHED result=" + ready + " elapsedMs="
                    + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            return ready;
        } catch (Exception failure) {
            plugin.getLogger().log(Level.SEVERE, "Could not provision match " + matchId
                    + "; reservation will be rejected and evidence retained after "
                    + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) + "ms", failure);
            return false;
        }
    }

    private boolean provisionOnMain(int matchId, long generation) {
        Entry existing = entries.get(matchId);
        if (existing != null) return existing.world.generation() == generation && !existing.runtime.isClosed();
        ManagedMatchWorlds.OwnedWorld world = null;
        MatchRuntime runtime = null;
        try {
            plugin.getLogger().info("[network-op] match-provision id=" + matchId + " stage=WORLD_CREATE_START");
            long phaseStarted = System.nanoTime();
            world = worlds.create(matchId, generation);
            plugin.getLogger().info("[network-op] match-provision id=" + matchId + " stage=WORLD_CREATED elapsedMs="
                    + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - phaseStarted));
            phaseStarted = System.nanoTime();
            var scopedConfig = MatchConfigFactory.forWorld(plugin.getConfig(), world.name());
            runtime = new MatchRuntime(plugin, "match-" + matchId, generation, scopedConfig,
                    plugin.getDataFolder(), true, true);
            plugin.getLogger().info("[network-op] match-provision id=" + matchId + " stage=RUNTIME_CREATED elapsedMs="
                    + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - phaseStarted));
            runtime.registerListeners();
            world = worlds.markReady(world);
            plugin.getLogger().info("[network-op] match-provision id=" + matchId + " stage=READY");
            Entry entry = new Entry(world, runtime);
            entry.tickTask = plugin.getServer().getScheduler().runTaskTimer(plugin, runtime::tick, 10L, 10L);
            entries.put(matchId, entry);
            return true;
        } catch (Exception failure) {
            plugin.getLogger().log(Level.SEVERE, "Match " + matchId + " failed isolated-world preparation;"
                    + " its generation will not be reused", failure);
            if (runtime != null) {
                boolean clean = runtime.shutdown();
                if (!clean) return false;
            }
            if (world != null) {
                CleanupResult cleanup = worlds.destroy(world);
                if (!cleanup.isComplete()) plugin.getLogger().severe("Failed provisioning cleanup for match "
                        + matchId + ": " + cleanup.detail());
            }
            return false;
        }
    }

    private boolean verifyArrival(String peer, NetworkMessage arrival) {
        try {
            return callMain(() -> {
                if (!accepting.get()) return false;
                Player player = Bukkit.getPlayer(arrival.playerId());
                Entry target = entries.get((int) arrival.matchId());
                Long joined = backendJoinTimes.get(arrival.playerId());
                long reservedAt = arrival.expiresAtMillis() - AllocatorControlHandler.RESERVATION_TTL_MILLIS;
                String rejection = null;
                if (player == null || !player.isOnline()) rejection = "PLAYER_NOT_ONLINE";
                else if (target == null || target.world.generation() != arrival.generation()) rejection = "MATCH_GENERATION_MISSING";
                else if (joined == null || joined < reservedAt || joined > arrival.expiresAtMillis()) {
                    rejection = "JOIN_OUTSIDE_RESERVATION_WINDOW";
                }
                if (rejection == null) {
                    for (Map.Entry<Integer, Entry> candidate : entries.entrySet()) {
                        if (candidate.getKey() != arrival.matchId()
                                && candidate.getValue().runtime.game().ownsPlayer(arrival.playerId())) {
                            rejection = "PLAYER_OWNED_BY_OTHER_MATCH";
                            break;
                        }
                    }
                }
                if (rejection != null) {
                    plugin.getLogger().warning("[network-op] request=" + arrival.requestId()
                            + " stage=BACKEND_ARRIVAL_REJECTED player=" + arrival.playerId()
                            + " match=" + arrival.matchId() + " generation=" + arrival.generation()
                            + " reason=" + rejection);
                    return false;
                }
                plugin.getLogger().info("[network-op] request=" + arrival.requestId()
                        + " stage=BACKEND_ARRIVAL_VALIDATED player=" + arrival.playerId()
                        + " match=" + arrival.matchId() + " generation=" + arrival.generation());
                return true;
            });
        } catch (Exception failure) {
            return false;
        }
    }

    private boolean commitAdmission(String peer, NetworkMessage arrival, MembershipToken membership) {
        try {
            return callMain(() -> {
                int matchId = (int) membership.matchId().value();
                long generation = membership.matchGeneration();
                UUID playerId = membership.playerId().value();
                Entry target = entries.get(matchId);
                Player player = Bukkit.getPlayer(playerId);
                String earlyRejection = null;
                if (!accepting.get()) earlyRejection = "BACKEND_NOT_ACCEPTING";
                else if (target == null) earlyRejection = "MATCH_RUNTIME_MISSING";
                else if (target.world.generation() != generation || target.runtime.generation() != generation)
                    earlyRejection = "MATCH_GENERATION_MISMATCH";
                else if (target.runtime.isClosed()) earlyRejection = "MATCH_RUNTIME_CLOSED";
                else if (player == null || !player.isOnline()) earlyRejection = "PLAYER_NOT_ONLINE_AT_COMMIT";
                MatchAggregate aggregate = allocator.find(membership.matchId()).orElse(null);
                MatchAggregate.MembershipView confirmed = aggregate == null ? null
                        : aggregate.membershipFor(membership.playerId()).orElse(null);
                if (earlyRejection == null && (aggregate == null || aggregate.generation() != generation
                        || confirmed == null || !confirmed.token().equals(membership)
                        || confirmed.state() != MembershipState.ADMITTED)) {
                    earlyRejection = "CONFIRMED_MEMBERSHIP_MISSING";
                }
                if (earlyRejection == null) {
                    for (Map.Entry<Integer, Entry> candidate : entries.entrySet()) {
                        if (candidate.getKey() != matchId
                                && candidate.getValue().runtime.game().ownsPlayer(playerId)) {
                            earlyRejection = "PLAYER_OWNED_BY_OTHER_MATCH:" + candidate.getKey();
                            break;
                        }
                    }
                }
                if (earlyRejection != null) {
                    plugin.getLogger().warning("[network-op] request=" + arrival.requestId()
                            + " stage=BACKEND_ADMISSION_REJECTED player=" + playerId
                            + " match=" + matchId + " generation=" + generation
                            + " reservationState=CONFIRMED lifecycle="
                            + (aggregate == null ? "MISSING" : aggregate.lifecycle())
                            + " capacityUsed=" + (aggregate == null ? "unknown" : aggregate.capacityUsed())
                            + " reason=" + earlyRejection);
                    return false;
                }
                if (!target.runtime.playerStates().captureForNetworkAdmission(player)) {
                    plugin.getLogger().warning("[network-op] request=" + arrival.requestId()
                            + " stage=BACKEND_ADMISSION_REJECTED player=" + playerId
                            + " username=" + player.getName() + " match=" + matchId
                            + " generation=" + generation + " reservationState=CONFIRMED lifecycle="
                            + aggregate.lifecycle() + " reason=PLAYER_STATE_CAPTURE_FAILED");
                    return false;
                }
                GameManager.NetworkJoinResult joinResult = target.runtime.game().joinNetworkDetailed(player);
                if (!joinResult.joined()) {
                    boolean restored = target.runtime.playerStates().restore(player);
                    plugin.getLogger().warning("[network-op] request=" + arrival.requestId()
                            + " stage=BACKEND_ADMISSION_REJECTED player=" + playerId
                            + " username=" + player.getName() + " match=" + matchId
                            + " generation=" + generation + " reservationState=CONFIRMED lifecycle="
                            + aggregate.lifecycle() + " reason=" + joinResult.reason()
                            + " snapshotRollback=" + restored + " gameState=" + target.runtime.game().state()
                            + " queueSize=" + target.runtime.game().queue().size()
                            + " maxPlayers=" + target.runtime.config().maxPlayers
                            + " recoveryReady=" + target.runtime.arena().recoveryReady()
                            + " inLobby=" + target.runtime.lobby().isInLobby(player.getLocation())
                            + " playerWorld=" + player.getWorld().getName()
                            + " playerXYZ=" + String.format(java.util.Locale.ROOT, "%.3f,%.3f,%.3f",
                                    player.getLocation().getX(), player.getLocation().getY(), player.getLocation().getZ()));
                    return false;
                }
                target.touchedPlayers.add(playerId);
                aggregate = allocator.find(membership.matchId()).orElse(null);
                plugin.getLogger().info("[network-op] request=" + arrival.requestId()
                        + " stage=BACKEND_MATCH_MEMBERSHIP_CONFIRMED player=" + membership.playerId().value()
                        + " username=" + player.getName() + " match=" + membership.matchId().value()
                        + " generation=" + membership.matchGeneration() + " capacity="
                        + (aggregate == null ? "unknown" : aggregate.capacityUsed()) + "/8 queued="
                        + target.runtime.game().isQueued(player));
                return true;
            });
        } catch (Exception failure) {
            plugin.getLogger().log(Level.WARNING, "Verified backend arrival could not be attached to a match", failure);
            return false;
        }
    }

    private void tick() {
        if (!accepting.get()) return;
        if (controlHandler != null) controlHandler.expireExpiredReservations();
        for (Map.Entry<Integer, Entry> item : List.copyOf(entries.entrySet())) {
            MatchAggregate aggregate = allocator.find(new MatchId(item.getKey())).orElse(null);
            if (aggregate == null) continue;
            Entry entry = item.getValue();
            // Observe a just-started runtime before disconnect reconciliation can drop its roster
            // below the startup threshold. Once gameplay has begun, departures must not rewind
            // STARTING to WAITING and strand the managed world outside the retirement path.
            syncLifecycle(aggregate, entry);
            reconcileMemberships(aggregate, entry);
            dev.maceroulette.core.GameState gameState = entry.runtime.game().state();
            if ((aggregate.lifecycle() == MatchLifecycle.RUNNING
                    || aggregate.lifecycle() == MatchLifecycle.STARTING
                    || aggregate.lifecycle() == MatchLifecycle.CLOSING)
                    && !entry.runtime.game().isInMatch()
                    && gameState == dev.maceroulette.core.GameState.WAITING) {
                retireOnMain(item.getKey(), entry, aggregate);
            }
        }
    }

    private static void reconcileMemberships(MatchAggregate aggregate, Entry entry) {
        GameManager game = entry.runtime.game();
        for (MatchAggregate.MembershipView member : aggregate.memberships()) {
            UUID playerId = member.token().playerId().value();
            if (member.state() == MembershipState.ADMITTED && !game.ownsPlayer(playerId)) {
                aggregate.depart(member.token());
                if (aggregate.lifecycle() != MatchLifecycle.RUNNING) entry.touchedPlayers.remove(playerId);
            }
        }
    }

    private static void syncLifecycle(MatchAggregate aggregate, Entry entry) {
        dev.maceroulette.core.GameState state = entry.runtime.game().state();
        if (state == dev.maceroulette.core.GameState.COUNTDOWN) {
            int current = entry.runtime.game().countdownRemaining();
            if (entry.lastCountdown < 0) entry.lastCountdown = current;
            int elapsed = Math.max(0, entry.lastCountdown - current);
            if (elapsed > 0) aggregate.advanceCountdown(elapsed);
            entry.lastCountdown = current;
        } else {
            entry.lastCountdown = -1;
        }
        if ((state == dev.maceroulette.core.GameState.ROUND_INTRO
                || state == dev.maceroulette.core.GameState.ASSASSIN_ANNOUNCE
                || state == dev.maceroulette.core.GameState.MACE_TRAVEL
                || state == dev.maceroulette.core.GameState.ATTACK)
                && aggregate.lifecycle() == MatchLifecycle.STARTING) {
            aggregate.transitionTo(MatchLifecycle.RUNNING);
        }
    }

    private void retireOnMain(int id, Entry entry, MatchAggregate aggregate) {
        if (aggregate.lifecycle() != MatchLifecycle.CLOSING
                && !aggregate.lifecycle().canTransitionTo(MatchLifecycle.CLOSING)) return;
        if (aggregate.lifecycle() != MatchLifecycle.CLOSING) aggregate.requestClose();
        if (entry.tickTask != null) entry.tickTask.cancel();
        java.util.Set<UUID> returnPlayers = new java.util.LinkedHashSet<>(entry.touchedPlayers);
        returnPlayers.addAll(entry.runtime.game().queue());
        if (entry.runtime.game().session() != null) returnPlayers.addAll(entry.runtime.game().session().participants());
        boolean runtimeClean = entry.runtime.shutdown();
        if (!runtimeClean) {
            cleanShutdown = false;
            aggregate.recordCleanupResult(CleanupResult.unknown("runtime recovery incomplete"));
            plugin.getLogger().severe("[network-op] match-retire id=" + id + " generation="
                    + entry.world.generation() + " stage=RUNTIME_SHUTDOWN result=UNKNOWN");
            return;
        }
        plugin.getLogger().info("[network-op] match-retire id=" + id + " generation="
                + entry.world.generation() + " stage=RUNTIME_SHUTDOWN result=COMPLETE");
        for (MatchAggregate.MembershipView member : aggregate.memberships()) {
            if (member.state() != MembershipState.DEPARTED) aggregate.depart(member.token());
        }
        if (!evacuateManagedWorldPlayers(entry.world, returnPlayers)) {
            cleanShutdown = false;
            aggregate.recordCleanupResult(CleanupResult.failed("managed world still contains players after evacuation"));
            plugin.getLogger().severe("[network-op] match-retire id=" + id + " generation="
                    + entry.world.generation() + " stage=WORLD_EVACUATION result=FAILED");
            return;
        }
        plugin.getLogger().info("[network-op] match-retire id=" + id + " generation="
                + entry.world.generation() + " stage=WORLD_EVACUATION result=COMPLETE remainingPlayers="
                + entry.world.world().getPlayers().size());
        CleanupResult worldResult = worlds.destroy(entry.world);
        aggregate.recordCleanupResult(worldResult);
        plugin.getLogger().info("[network-op] match-retire id=" + id + " generation="
                + entry.world.generation() + " stage=WORLD_DESTROY cleanup=" + worldResult.status()
                + " detail=" + worldResult.detail().replaceAll("[\\r\\n\\t]", " "));
        if (worldResult.isComplete() && allocator.retireClosed(new MatchId(id))) {
            entries.remove(id, entry);
            cleanShutdown = entries.isEmpty() && !permanentShutdownFailure;
            plugin.getLogger().info("[network-op] match-retire id=" + id + " generation="
                    + entry.world.generation() + " stage=RETIRED cleanup=COMPLETE");
            for (UUID playerId : returnPlayers) {
                if (Bukkit.getPlayer(playerId) != null) {
                    plugin.getServer().getScheduler().runTaskAsynchronously(plugin,
                            () -> sendLobbyReturn(playerId));
                }
            }
        } else cleanShutdown = false;
    }

    private boolean evacuateManagedWorldPlayers(ManagedMatchWorlds.OwnedWorld owned,
            java.util.Set<UUID> returnPlayers) {
        World destinationWorld = Bukkit.getWorld(plugin.config().lobbyWorld);
        if (destinationWorld == null || destinationWorld == owned.world()) {
            destinationWorld = Bukkit.getWorlds().stream().filter(world -> world != owned.world())
                    .findFirst().orElse(null);
        }
        if (destinationWorld == null) return owned.world().getPlayers().isEmpty();
        org.bukkit.Location destination = destinationWorld.getSpawnLocation();
        for (Player player : List.copyOf(owned.world().getPlayers())) {
            returnPlayers.add(player.getUniqueId());
            if (!player.teleport(destination)) return false;
        }
        return owned.world().getPlayers().isEmpty();
    }

    private <T> T callMain(java.util.concurrent.Callable<T> operation) throws Exception {
        if (Bukkit.isPrimaryThread()) return operation.call();
        var future = plugin.getServer().getScheduler().callSyncMethod(plugin, operation);
        try { return future.get(MAIN_THREAD_TIMEOUT_SECONDS, TimeUnit.SECONDS); }
        catch (ExecutionException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof Exception exception) throw exception;
            throw new IllegalStateException("Paper main-thread operation failed", cause);
        } catch (TimeoutException timeout) {
            future.cancel(false);
            throw timeout;
        }
    }

    /** Local backend Play Again: reserve another match, hand off the durable snapshot, then admit. */
    public String playAgain(UUID playerId) {
        if (!accepting.get() || !Bukkit.isPrimaryThread()) return "BACKEND_UNAVAILABLE";
        Player player = Bukkit.getPlayer(playerId);
        if (player == null || !player.isOnline()) return "PLAYER_NOT_CONNECTED";
        Entry source = null;
        int sourceId = -1;
        for (Map.Entry<Integer, Entry> item : entries.entrySet()) {
            MatchAggregate aggregate = allocator.find(new MatchId(item.getKey())).orElse(null);
            MatchSession session = item.getValue().runtime.game().session();
            if (aggregate != null && session != null && session.isParticipant(playerId)
                    && session.isEliminated(playerId)) {
                source = item.getValue(); sourceId = item.getKey(); break;
            }
        }
        if (source == null) return "PLAYER_NOT_ELIGIBLE";
        var result = allocator.playAgain(new PlayerId(playerId), new MatchId(sourceId),
                dev.maceroulette.network.domain.CreationPolicy.CREATE_IF_NEEDED);
        if (result.status() == dev.maceroulette.network.domain.PlayAgainResult.Status.SPECTATOR_FALLBACK) {
            return "SPECTATOR_FALLBACK";
        }
        if (result.reservation().isEmpty() || result.targetMatch().isEmpty()) return result.status().name();
        var reservation = result.reservation().orElseThrow();
        int targetId = reservation.matchId().value();
        if (!ensureProvisioned(targetId, reservation.matchGeneration())) {
            allocator.cancel(reservation);
            return "MATCH_PROVISION_FAILED";
        }
        Entry target = entries.get(targetId);
        if (target == null || !source.runtime.playerStates().handoffSnapshotTo(target.runtime.playerStates(), playerId)) {
            allocator.cancel(reservation);
            return "SNAPSHOT_HANDOFF_FAILED";
        }
        if (!target.runtime.game().joinNetwork(player)) {
            boolean restored = rollbackPlayAgain(source, target, player);
            allocator.cancel(reservation);
            return restored ? "TARGET_QUEUE_FAILED" : "PLAY_AGAIN_RECOVERY_REQUIRED";
        }
        MatchAggregate.ConfirmationAttempt confirmation = allocator.confirm(reservation);
        if (confirmation.status() != MatchAggregate.ConfirmationStatus.ADMITTED
                && confirmation.status() != MatchAggregate.ConfirmationStatus.ALREADY_CONFIRMED) {
            target.runtime.game().leave(player);
            boolean restored = rollbackPlayAgain(source, target, player);
            allocator.cancel(reservation);
            return restored ? "ADMISSION_COMMIT_FAILED" : "PLAY_AGAIN_RECOVERY_REQUIRED";
        }
        if (!source.runtime.game().detachEliminated(playerId)) {
            permanentShutdownFailure = true;
            cleanShutdown = false;
            plugin.getLogger().severe("Play Again committed to match " + targetId
                    + " but source spectator detach failed; backend requires operator review.");
            return "PLAY_AGAIN_RECOVERY_REQUIRED";
        }
        target.touchedPlayers.add(playerId);
        plugin.getLogger().info("[network-op] local-play-again player=" + playerId + " source=" + sourceId
                + " target=" + targetId + " result=ADMITTED");
        return "PLAY_AGAIN_STARTED:" + targetId;
    }

    private boolean rollbackPlayAgain(Entry source, Entry target, Player player) {
        UUID playerId = player.getUniqueId();
        if (target.runtime.playerStates().has(playerId)
                && !target.runtime.playerStates().handoffSnapshotTo(source.runtime.playerStates(), playerId)) return false;
        if (source.runtime.playerStates().has(playerId) && !source.runtime.playerStates().restore(player)) return false;
        if (!source.runtime.playerStates().has(playerId)
                && !source.runtime.playerStates().captureForNetworkAdmission(player)) return false;
        source.runtime.eliminations().sendToSpectator(player);
        return true;
    }

    /** Prepare an idle/queued/eliminated spectator safely, then request a real Velocity connection to the Hub. */
    public String requestLobbyReturn(UUID playerId) {
        if (!accepting.get() || velocityClient == null) return "BACKEND_CLOSED";
        try {
            boolean prepared = callMain(() -> {
                Player player = Bukkit.getPlayer(playerId);
                if (player == null || !player.isOnline()) return false;
                for (Map.Entry<Integer, Entry> item : entries.entrySet()) {
                    Entry entry = item.getValue();
                    GameManager game = entry.runtime.game();
                    if (game.session() != null && game.session().isParticipant(playerId)) {
                        if (!game.session().isEliminated(playerId)
                                || !entry.runtime.playerStates().restore(player)
                                || !game.detachEliminated(playerId)) return false;
                        allocator.find(new MatchId(item.getKey())).ifPresent(aggregate ->
                                aggregate.memberships().stream()
                                        .filter(member -> member.token().playerId().value().equals(playerId))
                                        .findFirst().ifPresent(member -> aggregate.depart(member.token())));
                        entry.touchedPlayers.remove(playerId);
                    } else if (game.isQueued(player)) {
                        game.leave(player);
                        entry.touchedPlayers.remove(playerId);
                        if (entry.runtime.playerStates().has(playerId)
                                && !entry.runtime.playerStates().restore(player)) return false;
                    }
                }
                return true;
            });
            if (!prepared) return "ACTIVE_MATCH_OR_PLAYER_OFFLINE";
            return sendLobbyReturn(playerId);
        } catch (Exception failure) {
            return "RETURN_FAILED";
        }
    }

    private String sendLobbyReturn(UUID playerId) {
        NetworkMessage request = new NetworkMessage(NetworkMessage.Type.RETURN_REQUEST, UUID.randomUUID(),
                playerId, settings.identity(), settings.lobbyServer(), 0, 0, 0, "", "", "");
        try {
            NetworkMessage response = velocityClient.exchange(request);
            return response.type() == NetworkMessage.Type.ADMISSION_RESULT
                    && response.status().equals("RETURN_PENDING") ? "RETURN_PENDING" : response.status();
        } catch (IOException | RuntimeException failure) {
            return "PROXY_UNAVAILABLE";
        }
    }

    public boolean isAccepting() { return accepting.get(); }
    public boolean isCleanShutdown() { return cleanShutdown; }
    public int activeMatchCount() { return entries.size(); }
    public List<Integer> matchIds() { return entries.keySet().stream().sorted().toList(); }
    public Optional<EntryView> match(int id) {
        Entry entry = entries.get(id);
        if (entry == null) return Optional.empty();
        MatchAggregate aggregate = allocator.find(new MatchId(id)).orElse(null);
        return aggregate == null ? Optional.empty() : Optional.of(new EntryView(id, entry.world.name(),
                entry.world.generation(), aggregate.lifecycle().name(), aggregate.capacityUsed(),
                aggregate.eligiblePlayerCount(), aggregate.version()));
    }
    public record EntryView(int id, String world, long generation, String lifecycle,
            int capacityUsed, int eligiblePlayers, long version) { }

    @Override public void close() {
        accepting.set(false);
        if (controlServer != null) controlServer.close();
        if (heartbeat != null) heartbeat.cancel();
        if (connectionObserver != null) org.bukkit.event.HandlerList.unregisterAll(connectionObserver);
        if (pendingSnapshotRecovery != null) org.bukkit.event.HandlerList.unregisterAll(pendingSnapshotRecovery);
        if (Bukkit.isPrimaryThread()) {
            for (Map.Entry<Integer, Entry> item : List.copyOf(entries.entrySet())) {
                MatchAggregate aggregate = allocator.find(new MatchId(item.getKey())).orElse(null);
                if (aggregate != null) retireOnMain(item.getKey(), item.getValue(), aggregate);
                else item.getValue().runtime.shutdown();
            }
        }
        if (!entries.isEmpty()) cleanShutdown = false;
        if (durableIds != null) {
            try { durableIds.close(); }
            catch (IOException failure) {
                permanentShutdownFailure = true;
                cleanShutdown = false;
                plugin.getLogger().log(Level.SEVERE, "Could not release durable match-ID store", failure);
            }
        }
    }

    private final class PendingSnapshotRecoveryListener implements Listener {
        @EventHandler(priority = EventPriority.LOWEST)
        public void onJoin(PlayerJoinEvent event) {
            Player player = event.getPlayer();
            try {
                PlayerStateManager recovery = PlayerStateManager.forNetworkRecovery(pendingSnapshots);
                if (!recovery.has(player.getUniqueId())) return;
                if (recovery.restore(player)) {
                    plugin.getLogger().info("[network-op] pending-player-recovery player=" + player.getUniqueId()
                            + " result=RESTORED");
                } else {
                    plugin.getLogger().severe("[network-op] pending-player-recovery player=" + player.getUniqueId()
                            + " result=UNRESOLVED; disconnecting to preserve snapshot evidence");
                    player.kickPlayer("Your previous match state is still being recovered. Please reconnect shortly.");
                }
            } catch (IOException failure) {
                plugin.getLogger().log(Level.SEVERE, "Could not inspect pending network player recovery for "
                        + player.getUniqueId() + "; disconnecting to preserve state", failure);
                player.kickPlayer("Your previous match state could not be verified. Please contact an administrator.");
            }
        }
    }

    private final class BackendConnectionObserver implements Listener {
        @EventHandler(priority = EventPriority.MONITOR)
        public void onJoin(PlayerJoinEvent event) {
            backendJoinTimes.put(event.getPlayer().getUniqueId(), System.currentTimeMillis());
        }
        @EventHandler(priority = EventPriority.MONITOR)
        public void onQuit(PlayerQuitEvent event) {
            backendJoinTimes.remove(event.getPlayer().getUniqueId());
        }
    }

    private static final class Entry {
        private final ManagedMatchWorlds.OwnedWorld world;
        private final MatchRuntime runtime;
        private BukkitTask tickTask;
        private int lastCountdown = -1;
        private final java.util.Set<UUID> touchedPlayers = new java.util.LinkedHashSet<>();
        private Entry(ManagedMatchWorlds.OwnedWorld world, MatchRuntime runtime) {
            this.world = world; this.runtime = runtime;
        }
    }
}
