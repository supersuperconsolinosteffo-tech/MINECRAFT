package dev.maceroulette.velocity;

import com.google.inject.Inject;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ConnectionRequestBuilder;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import dev.maceroulette.network.control.AuthenticatedControlClient;
import dev.maceroulette.network.control.AuthenticatedControlServer;
import dev.maceroulette.network.control.NetworkMessage;
import dev.maceroulette.network.control.SecureControlFrame;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;

/** Actual Velocity bridge for frontend admission, backend reservation, transfer, and verified arrival. */
@Plugin(id = "maceroulette-velocity", name = "Mace Roulette Network", version = "1.3.1",
        description = "Admission and transfer bridge for Mace Roulette", authors = {"Mace Roulette Team"})
public final class MaceRouletteVelocity {
    private static final long TRANSFER_TIMEOUT_MILLIS = 25_000L;
    private final ProxyServer proxy;
    private final Logger logger;
    private final Path dataDirectory;
    private final Map<UUID, PendingTransfer> pending = new ConcurrentHashMap<>();
    private final java.util.concurrent.locks.ReentrantLock[] playerLocks = locks();
    private final AtomicBoolean accepting = new AtomicBoolean();
    private VelocitySettings settings;
    private AuthenticatedControlServer frontendListener;
    private AuthenticatedControlClient backendClient;

    @Inject
    public MaceRouletteVelocity(ProxyServer proxy, Logger logger, @DataDirectory Path dataDirectory) {
        this.proxy = proxy;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
    }

    @Subscribe
    public void onInitialize(ProxyInitializeEvent event) {
        byte[] secret = null;
        try {
            settings = VelocitySettings.load(dataDirectory);
            secret = VelocitySecret.fromEnvironment(settings.secretEnvironment());
            backendClient = new AuthenticatedControlClient(settings.backendEndpoint(), settings.identity(),
                    settings.backendIdentity(), secret, settings.timeoutMillis(), 0,
                    new SecureControlFrame.ReplayGuard());
            frontendListener = new AuthenticatedControlServer(settings.bind(), settings.identity(), secret,
                    java.util.Set.copyOf(settings.controlPeers()), 8, 128, this::handleControlRequest);
            frontendListener.start();
            // Velocity automatically registers the @Plugin main instance as an event listener.
            accepting.set(true);
            proxy.getCommandManager().register(proxy.getCommandManager().metaBuilder("mrnetwork")
                    .plugin(this).build(), new SimpleCommand() {
                @Override public void execute(Invocation invocation) {
                    if (!invocation.source().hasPermission("maceroulette.network.admin")) {
                        invocation.source().sendMessage(Component.text("You do not have permission."));
                        return;
                    }
                    invocation.source().sendMessage(Component.text("Mace Roulette Velocity: "
                            + (accepting.get() ? "ADMITTING" : "CLOSED") + "; pending transfers=" + pending.size()
                            + "; backend=" + settings.backendServer()));
                }
            });
            proxy.getScheduler().buildTask(this, this::expireTransfers)
                    .repeat(1, TimeUnit.SECONDS).schedule();
            logger.info("Mace Roulette Velocity bridge ready as " + settings.identity()
                    + "; authenticated control endpoint on " + settings.bind().getAddress().getHostAddress()
                    + ":" + frontendListener.port());
        } catch (Exception failure) {
            accepting.set(false);
            if (frontendListener != null) frontendListener.close();
            logger.log(Level.SEVERE, "Mace Roulette Velocity startup failed closed", failure);
        } finally {
            if (secret != null) java.util.Arrays.fill(secret, (byte) 0);
        }
    }

    private NetworkMessage handleControlRequest(String authenticatedPeer, NetworkMessage request) {
        if (!accepting.get()) return error(request, "PROXY_CLOSED");
        return switch (request.type()) {
            case RESERVE_REQUEST -> startAdmission(authenticatedPeer, request);
            case RETURN_REQUEST -> startReturn(authenticatedPeer, request);
            case CANCEL_REQUEST -> cancelTransfer(authenticatedPeer, request);
            default -> error(request, "UNSUPPORTED_REQUEST");
        };
    }

    private NetworkMessage startAdmission(String peer, NetworkMessage request) {
        java.util.concurrent.locks.ReentrantLock lock = playerLocks[
                Math.floorMod(request.playerId().hashCode(), playerLocks.length)];
        if (!lock.tryLock()) return error(request, "PLAYER_TRANSFER_IN_PROGRESS");
        try { return startAdmissionLocked(peer, request); }
        finally { lock.unlock(); }
    }

    private NetworkMessage startAdmissionLocked(String peer, NetworkMessage request) {
        if (!peer.equals(request.source()) || !settings.backendServer().equals(request.target())) {
            return error(request, "UNAUTHORIZED_DESTINATION");
        }
        Optional<Player> playerOptional = proxy.getPlayer(request.playerId());
        if (playerOptional.isEmpty()) return error(request, "PLAYER_NOT_CONNECTED");
        Player player = playerOptional.get();
        String sourceServer = currentServerName(player);
        if (sourceServer == null || !settings.frontendServers().contains(sourceServer)) {
            return error(request, "PLAYER_NOT_ON_FRONTEND");
        }
        PendingTransfer existing = pending.get(player.getUniqueId());
        if (existing != null && existing.expiresAtMillis > System.currentTimeMillis()) {
            if (existing.frontendRequestId.equals(request.requestId())) return transferPending(request, existing);
            return error(request, "PLAYER_TRANSFER_IN_PROGRESS");
        }
        RegisteredServer destination = proxy.getServer(settings.backendServer()).orElse(null);
        if (destination == null) return error(request, "BACKEND_SERVER_UNREGISTERED");

        logger.info("[network-op] request=" + request.requestId() + " stage=BACKEND_RESERVE player="
                + request.playerId() + " source=" + sourceServer + " target=" + settings.backendServer());
        NetworkMessage allocate = new NetworkMessage(NetworkMessage.Type.RESERVE_REQUEST, request.requestId(),
                request.playerId(), settings.identity(), settings.backendIdentity(), 0, 0, 0, "", "", "");
        final NetworkMessage reservation;
        try { reservation = backendClient.exchange(allocate); }
        catch (IOException | RuntimeException unavailable) {
            logger.warning("Backend reservation request failed for player " + request.playerId()
                    + " (" + unavailable.getClass().getSimpleName() + ")");
            return error(request, "BACKEND_UNAVAILABLE");
        }
        logger.info("[network-op] request=" + request.requestId() + " stage=BACKEND_RESERVATION player="
                + request.playerId() + " result=" + reservation.status() + " match=" + reservation.matchId()
                + " generation=" + reservation.generation());
        if (reservation.type() != NetworkMessage.Type.RESERVATION_RESULT
                || !reservation.status().startsWith("RESERVED")
                && !reservation.status().equals("PLAYER_ALREADY_RESERVED")) {
            return error(request, safeCode(reservation.status(), "NO_MATCH_AVAILABLE"));
        }
        PendingTransfer transfer = new PendingTransfer(request.requestId(), request.playerId(), sourceServer,
                settings.backendServer(), reservation.matchId(), reservation.generation(),
                reservation.expiresAtMillis(), reservation.token());
        PendingTransfer raced = pending.putIfAbsent(player.getUniqueId(), transfer);
        if (raced != null) {
            sendCancel(transfer);
            if (raced.frontendRequestId.equals(request.requestId())) return transferPending(request, raced);
            return error(request, "PLAYER_TRANSFER_IN_PROGRESS");
        }
        logger.info("[network-op] request=" + transfer.frontendRequestId + " stage=TRANSFER_REQUESTED player="
                + transfer.playerId + " match=" + transfer.matchId + " generation=" + transfer.generation
                + " source=" + transfer.sourceServer + " target=" + transfer.backendServer
                + " leaseRemainingMs=" + Math.max(0L, transfer.expiresAtMillis - System.currentTimeMillis()));
        player.createConnectionRequest(destination).connect().whenComplete((result, failure) -> {
            if (failure != null || result == null || !result.isSuccessful()) {
                if (pending.remove(player.getUniqueId(), transfer)) {
                    sendCancel(transfer);
                    player.sendMessage(Component.text("Could not connect to the Mace Roulette backend. Your entry reservation was released."));
                    String detail = failure != null ? failure.getClass().getSimpleName() + ":" + failure.getMessage()
                            : result == null ? "no-result" : String.valueOf(result.getStatus());
                    detail = detail.replaceAll("[\\r\\n\\t]", " ");
                    if (detail.length() > 240) detail = detail.substring(0, 240);
                    logger.warning("[network-op] request=" + transfer.frontendRequestId + " stage=CONNECTION_RESULT "
                            + "player=" + transfer.playerId + " result=FAILED detail=" + detail);
                }
            } else {
                logger.info("[network-op] request=" + transfer.frontendRequestId + " stage=CONNECTION_RESULT player="
                        + transfer.playerId + " result=CONNECTED match=" + transfer.matchId
                        + " generation=" + transfer.generation);
            }
        });
        return transferPending(request, transfer);
    }

    private NetworkMessage startReturn(String peer, NetworkMessage request) {
        if (!peer.equals(settings.backendIdentity()) || !peer.equals(request.source())
                || !settings.lobbyServer().equals(request.target())) {
            return error(request, "UNAUTHORIZED_RETURN_DESTINATION");
        }
        Optional<Player> playerOptional = proxy.getPlayer(request.playerId());
        if (playerOptional.isEmpty()) return error(request, "PLAYER_NOT_CONNECTED");
        Player player = playerOptional.get();
        if (!settings.backendServer().equals(currentServerName(player))) return error(request, "PLAYER_NOT_ON_BACKEND");
        RegisteredServer destination = proxy.getServer(settings.lobbyServer()).orElse(null);
        if (destination == null) return error(request, "LOBBY_SERVER_UNREGISTERED");
        player.createConnectionRequest(destination).connect().whenComplete((result, failure) -> {
            if (failure != null || result == null || !result.isSuccessful()) {
                player.sendMessage(Component.text("Could not return you to the lobby. Please ask an administrator."));
            }
        });
        return new NetworkMessage(NetworkMessage.Type.ADMISSION_RESULT, request.requestId(), request.playerId(),
                "", settings.identity(), 0, 0, 0, "", "RETURN_PENDING", "");
    }

    private NetworkMessage cancelTransfer(String peer, NetworkMessage request) {
        if (!peer.equals(settings.backendIdentity()) || !peer.equals(request.source())
                || !peer.equals(request.target())) return error(request, "PEER_MISMATCH");
        PendingTransfer transfer = pending.get(request.playerId());
        if (transfer == null) return error(request, "NO_PENDING_TRANSFER");
        if (!transfer.ticket.equals(request.token()) || transfer.matchId != request.matchId()
                || transfer.generation != request.generation()) return error(request, "STALE_RESERVATION");
        pending.remove(request.playerId(), transfer);
        sendCancel(transfer);
        return error(request, "CANCELLED");
    }

    @Subscribe(async = true)
    public void onServerPostConnect(ServerPostConnectEvent event) {
        Player player = event.getPlayer();
        PendingTransfer transfer = pending.get(player.getUniqueId());
        String connectedServer = serverName(player.getCurrentServer()
                .map(connection -> connection.getServer()).orElse(null));
        logger.info("[network-op] stage=POST_CONNECT_EVENT player=" + player.getUniqueId()
                + " server=" + connectedServer + " pending=" + (transfer != null)
                + (transfer == null ? "" : " target=" + transfer.backendServer));
        if (transfer == null || !transfer.backendServer.equals(connectedServer)) return;
        notifyBackendArrival(player, transfer);
    }

    private void notifyBackendArrival(Player player, PendingTransfer transfer) {
        if (!transfer.arrivalSent.compareAndSet(false, true)) return;
        logger.info("[network-op] request=" + transfer.frontendRequestId + " stage=BACKEND_ARRIVAL player="
                + transfer.playerId + " match=" + transfer.matchId + " generation=" + transfer.generation);
        NetworkMessage arrival = new NetworkMessage(NetworkMessage.Type.ARRIVAL_REQUEST,
                transfer.frontendRequestId, transfer.playerId, settings.identity(), settings.backendIdentity(),
                transfer.matchId, transfer.generation, transfer.expiresAtMillis, transfer.ticket, "", "");
        try {
            NetworkMessage response = backendClient.exchange(arrival);
            logger.info("[network-op] request=" + transfer.frontendRequestId + " stage=BACKEND_ADMISSION player="
                    + transfer.playerId + " result=" + response.status() + " match=" + response.matchId() + " generation=" + response.generation());
            if (response.type() == NetworkMessage.Type.ADMISSION_RESULT
                    && response.status().equals("ADMITTED") && response.matchId() == transfer.matchId
                    && response.generation() == transfer.generation) {
                pending.remove(transfer.playerId, transfer);
                player.sendMessage(Component.text("You joined Mace Roulette match " + transfer.matchId + "."));
                logger.info("Mace Roulette admission confirmed for player " + transfer.playerId
                        + " in match " + transfer.matchId + " generation " + transfer.generation);
                return;
            }
            logger.warning("Backend rejected verified-connection admission for player " + transfer.playerId
                    + " with status " + safeCode(response.status(), "REJECTED"));
        } catch (IOException | RuntimeException failure) {
            logger.warning("Backend arrival acknowledgement failed for player " + transfer.playerId
                    + " (" + failure.getClass().getSimpleName() + ")");
        }
        player.sendMessage(Component.text("Mace Roulette could not confirm your admission. You have been returned to the lobby."));
        pending.remove(transfer.playerId, transfer);
        sendCancel(transfer);
        player.createConnectionRequest(proxy.getServer(settings.lobbyServer()).orElseThrow()).connect();
    }

    @Subscribe(async = true)
    public void onDisconnect(DisconnectEvent event) {
        PendingTransfer transfer = pending.remove(event.getPlayer().getUniqueId());
        if (transfer != null) sendCancel(transfer);
    }

    private void expireTransfers() {
        long now = System.currentTimeMillis();
        for (Map.Entry<UUID, PendingTransfer> item : pending.entrySet()) {
            PendingTransfer transfer = item.getValue();
            if (transfer.expiresAtMillis < now || now - transfer.createdAtMillis > TRANSFER_TIMEOUT_MILLIS) {
                if (pending.remove(item.getKey(), transfer)) {
                    sendCancel(transfer);
                    proxy.getPlayer(item.getKey()).ifPresent(player -> {
                        player.sendMessage(Component.text("Mace Roulette connection timed out. Please try again from the frontend."));
                        if (settings.backendServer().equals(currentServerName(player))) {
                            proxy.getServer(settings.lobbyServer()).ifPresent(server -> player.createConnectionRequest(server).connect());
                        }
                    });
                }
            }
        }
    }

    private void sendCancel(PendingTransfer transfer) {
        if (backendClient == null) return;
        NetworkMessage cancel = new NetworkMessage(NetworkMessage.Type.CANCEL_REQUEST,
                transfer.frontendRequestId, transfer.playerId, settings.identity(), settings.backendIdentity(),
                transfer.matchId, transfer.generation, 0, transfer.ticket, "", "");
        try { backendClient.exchange(cancel); }
        catch (IOException | RuntimeException failure) {
            logger.warning("Could not cancel an abandoned reservation for player " + transfer.playerId
                    + "; backend ticket will expire independently.");
        }
    }

    private NetworkMessage transferPending(NetworkMessage request, PendingTransfer transfer) {
        return new NetworkMessage(NetworkMessage.Type.ADMISSION_RESULT, request.requestId(), request.playerId(),
                "", settings.identity(), transfer.matchId, transfer.generation, transfer.expiresAtMillis,
                "", "TRANSFER_PENDING", "");
    }

    private NetworkMessage error(NetworkMessage request, String code) {
        return new NetworkMessage(NetworkMessage.Type.ERROR, request.requestId(), request.playerId(),
                "", settings.identity(), 0, 0, 0, "", safeCode(code, "REQUEST_REJECTED"), "");
    }

    private static String safeCode(String value, String fallback) {
        return value != null && value.matches("[A-Z0-9_]{1,40}") ? value : fallback;
    }

    private static String currentServerName(Player player) {
        return player.getCurrentServer().map(connection -> connection.getServer().getServerInfo().getName()).orElse(null);
    }

    private static String serverName(RegisteredServer server) {
        return server == null ? null : server.getServerInfo().getName();
    }

    @Subscribe
    public void onShutdown(ProxyShutdownEvent event) {
        accepting.set(false);
        if (frontendListener != null) frontendListener.close();
        for (PendingTransfer transfer : pending.values()) sendCancel(transfer);
        pending.clear();
    }

    private static java.util.concurrent.locks.ReentrantLock[] locks() {
        java.util.concurrent.locks.ReentrantLock[] locks = new java.util.concurrent.locks.ReentrantLock[256];
        for (int i = 0; i < locks.length; i++) locks[i] = new java.util.concurrent.locks.ReentrantLock();
        return locks;
    }

    private static final class PendingTransfer {
        final UUID frontendRequestId;
        final UUID playerId;
        final String sourceServer;
        final String backendServer;
        final long matchId;
        final long generation;
        final long expiresAtMillis;
        final String ticket;
        final long createdAtMillis = System.currentTimeMillis();
        final AtomicBoolean arrivalSent = new AtomicBoolean();
        PendingTransfer(UUID frontendRequestId, UUID playerId, String sourceServer, String backendServer,
                long matchId, long generation, long expiresAtMillis, String ticket) {
            this.frontendRequestId = frontendRequestId; this.playerId = playerId;
            this.sourceServer = sourceServer; this.backendServer = backendServer;
            this.matchId = matchId; this.generation = generation;
            this.expiresAtMillis = expiresAtMillis; this.ticket = ticket;
        }
    }
}
