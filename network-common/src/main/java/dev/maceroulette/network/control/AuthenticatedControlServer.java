package dev.maceroulette.network.control;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;

/**
 * Bounded one-message-per-connection TCP control endpoint. Bind only to an explicit loopback or
 * site-local interface; expose it only on a private network. This transport is authenticated, not
 * encrypted. Replay state and sequence numbers are intentionally not durable; a caller must persist
 * and restore them before enabling admission after restart.
 */
public final class AuthenticatedControlServer implements AutoCloseable {
    private static final int SOCKET_TIMEOUT_MILLIS = 10_000;
    private static final int MAX_REQUESTS_PER_SECOND = 32;

    private final InetSocketAddress bindAddress;
    private final String localIdentity;
    private final byte[] secret;
    private final Set<String> allowedPeers;
    private final BiFunction<String, NetworkMessage, NetworkMessage> handler;
    private final ThreadPoolExecutor workers;
    private final Map<String, SecureControlFrame.ReplayGuard> inboundReplay = new ConcurrentHashMap<>();
    private final Map<String, AtomicLong> outboundSequences = new ConcurrentHashMap<>();
    private final Map<String, RateWindow> rateWindows = new ConcurrentHashMap<>();
    private final AtomicBoolean running = new AtomicBoolean();
    private final AtomicBoolean started = new AtomicBoolean();
    private volatile ServerSocket listener;
    private volatile Thread acceptThread;

    public AuthenticatedControlServer(InetSocketAddress bindAddress, String localIdentity, byte[] secret,
            Set<String> allowedPeers, int workerCount, int queueCapacity,
            BiFunction<String, NetworkMessage, NetworkMessage> handler) {
        this.bindAddress = Objects.requireNonNull(bindAddress, "bindAddress");
        InetAddress address = Objects.requireNonNull(bindAddress.getAddress(), "bind address must be resolved");
        if (!(address.isLoopbackAddress() || address.isSiteLocalAddress()) || address.isAnyLocalAddress()) {
            throw new IllegalArgumentException("control endpoint must bind an explicit loopback/site-local address");
        }
        if (bindAddress.getPort() < 0 || bindAddress.getPort() > 65535) {
            throw new IllegalArgumentException("invalid control port");
        }
        if (localIdentity == null || !localIdentity.matches("[A-Za-z0-9._-]{1,64}")) {
            throw new IllegalArgumentException("invalid local identity");
        }
        Objects.requireNonNull(secret, "secret");
        if (secret.length < 32) throw new IllegalArgumentException("control secret must be at least 32 bytes");
        this.secret = secret.clone();
        this.localIdentity = localIdentity;
        this.allowedPeers = Set.copyOf(Objects.requireNonNull(allowedPeers, "allowedPeers"));
        if (this.allowedPeers.isEmpty() || this.allowedPeers.stream()
                .anyMatch(peer -> peer == null || !peer.matches("[A-Za-z0-9._-]{1,64}"))) {
            throw new IllegalArgumentException("at least one valid peer identity is required");
        }
        if (workerCount < 1 || workerCount > 64 || queueCapacity < 1 || queueCapacity > 4096) {
            throw new IllegalArgumentException("worker and queue bounds are outside supported range");
        }
        this.handler = Objects.requireNonNull(handler, "handler");
        AtomicLong workerIds = new AtomicLong();
        ThreadFactory factory = task -> {
            Thread thread = new Thread(task, "maceroulette-control-worker-" + workerIds.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        workers = new ThreadPoolExecutor(workerCount, workerCount, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(queueCapacity), factory, new ThreadPoolExecutor.AbortPolicy());
    }

    /** Starts once; the caller must finish recovery before calling this method. */
    public synchronized void start() throws IOException {
        if (!started.compareAndSet(false, true)) throw new IllegalStateException("control endpoint starts once");
        ServerSocket socket = new ServerSocket();
        try {
            socket.setReuseAddress(false);
            socket.bind(bindAddress, Math.min(256, workers.getQueue().remainingCapacity() + workers.getCorePoolSize()));
        } catch (IOException failure) {
            started.set(false);
            socket.close();
            throw failure;
        }
        listener = socket;
        running.set(true);
        acceptThread = new Thread(this::acceptLoop, "maceroulette-control-accept-" + localIdentity);
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    public int port() {
        ServerSocket current = listener;
        if (current == null || !current.isBound()) throw new IllegalStateException("control endpoint not started");
        return current.getLocalPort();
    }

    public boolean isRunning() { return running.get(); }

    private void acceptLoop() {
        while (running.get()) {
            try {
                Socket socket = listener.accept();
                socket.setSoTimeout(SOCKET_TIMEOUT_MILLIS);
                socket.setTcpNoDelay(true);
                try {
                    workers.execute(() -> serveOne(socket));
                } catch (RuntimeException saturated) {
                    closeQuietly(socket);
                }
            } catch (SocketException closed) {
                if (running.get()) {
                    running.set(false);
                    closeQuietly(listener);
                    workers.shutdown();
                }
            } catch (IOException failure) {
                if (running.get()) {
                    running.set(false);
                    closeQuietly(listener);
                    workers.shutdown();
                }
            }
        }
    }

    private void serveOne(Socket socket) {
        try (socket;
                DataInputStream input = new DataInputStream(socket.getInputStream());
                DataOutputStream output = new DataOutputStream(socket.getOutputStream())) {
            int contentLength = input.readInt();
            if (contentLength < 1 || contentLength > SecureControlFrame.MAX_FRAME_BYTES) return;
            byte[] wire = new byte[Integer.BYTES + contentLength];
            java.nio.ByteBuffer.wrap(wire).putInt(contentLength);
            input.readFully(wire, Integer.BYTES, contentLength);
            String peerHint = SecureControlFrame.peekSender(wire);
            if (!allowedPeers.contains(peerHint)) return;
            SecureControlFrame envelope = SecureControlFrame.decode(wire, secret, Instant.now(),
                    inboundReplay.computeIfAbsent(peerHint, ignored -> new SecureControlFrame.ReplayGuard()));
            String peer = envelope.sender();
            if (!allowedPeers.contains(peer) || !rateWindows.computeIfAbsent(peer, ignored -> new RateWindow())
                    .allow(System.nanoTime())) return;
            NetworkMessage request = NetworkMessage.decode(envelope.body());
            if (!request.requestId().equals(envelope.requestId())) return;
            if (request.type() != NetworkMessage.Type.RESERVE_REQUEST
                    && request.type() != NetworkMessage.Type.ARRIVAL_REQUEST
                    && request.type() != NetworkMessage.Type.CANCEL_REQUEST
                    && request.type() != NetworkMessage.Type.RETURN_REQUEST) return;
            if (!request.source().equals(peer)) return;
            if (request.type() == NetworkMessage.Type.ARRIVAL_REQUEST && !request.target().equals(localIdentity)) return;
            NetworkMessage response;
            try {
                response = Objects.requireNonNull(handler.apply(peer, request), "handler returned null");
            } catch (RuntimeException rejected) {
                response = new NetworkMessage(NetworkMessage.Type.ERROR, request.requestId(), request.playerId(),
                        "", peer, 0, 0, 0, "", "HANDLER_FAILURE", "Request could not be processed");
            }
            if (!response.requestId().equals(request.requestId())
                    || !response.playerId().equals(request.playerId())) return;
            long sequence = outboundSequences.computeIfAbsent(peer, ignored -> new AtomicLong()).incrementAndGet();
            Instant issuedAt = Instant.now();
            SecureControlFrame reply = new SecureControlFrame(localIdentity, sequence, issuedAt,
                    issuedAt.plusSeconds(30), response.requestId(), response.encode());
            byte[] replyBytes = reply.encode(secret);
            output.write(replyBytes);
            output.flush();
        } catch (IOException | RuntimeException ignored) {
            // Peer input and handler failures are isolated to this bounded worker, not server logs.
        }
    }

    @Override public synchronized void close() {
        if (!running.getAndSet(false)) return;
        closeQuietly(listener);
        workers.shutdownNow();
        Thread thread = acceptThread;
        if (thread != null) {
            try { thread.join(1_000); } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        listener = null;
        acceptThread = null;
    }

    private static void closeQuietly(AutoCloseable closeable) {
        if (closeable == null) return;
        try { closeable.close(); } catch (Exception ignored) { }
    }

    private static final class RateWindow {
        private long second = Long.MIN_VALUE;
        private int count;
        synchronized boolean allow(long nowNanos) {
            long currentSecond = TimeUnit.NANOSECONDS.toSeconds(nowNanos);
            if (currentSecond != second) { second = currentSecond; count = 0; }
            return ++count <= MAX_REQUESTS_PER_SECOND;
        }
    }
}
