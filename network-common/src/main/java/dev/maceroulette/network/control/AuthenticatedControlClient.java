package dev.maceroulette.network.control;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/** Bounded synchronous request client. Call it only from an async scheduler, never a Minecraft main thread. */
public final class AuthenticatedControlClient {
    private final InetSocketAddress endpoint;
    private final String localIdentity;
    private final String expectedPeer;
    private final int timeoutMillis;
    private final AuthenticatedMessageCodec codec;

    public AuthenticatedControlClient(InetSocketAddress endpoint, String localIdentity, String expectedPeer,
            byte[] secret, int timeoutMillis, long restoredOutboundSequence,
            SecureControlFrame.ReplayGuard replayGuard) {
        this.endpoint = Objects.requireNonNull(endpoint, "endpoint");
        if (endpoint.isUnresolved() || timeoutMillis < 100 || timeoutMillis > 20_000) {
            throw new IllegalArgumentException("invalid control endpoint or timeout");
        }
        this.localIdentity = Objects.requireNonNull(localIdentity, "localIdentity");
        this.expectedPeer = Objects.requireNonNull(expectedPeer, "expectedPeer");
        this.timeoutMillis = timeoutMillis;
        this.codec = new AuthenticatedMessageCodec(localIdentity, secret, replayGuard, restoredOutboundSequence);
    }

    public synchronized NetworkMessage exchange(NetworkMessage request) throws IOException {
        Objects.requireNonNull(request, "request");
        byte[] wire;
        try { wire = codec.encode(request, Instant.now(), Duration.ofSeconds(30)); }
        catch (RuntimeException invalid) { throw new IOException("could not encode authenticated request", invalid); }
        try (Socket socket = new Socket()) {
            socket.connect(endpoint, timeoutMillis);
            socket.setSoTimeout(timeoutMillis);
            socket.setTcpNoDelay(true);
            try (DataOutputStream output = new DataOutputStream(socket.getOutputStream());
                    DataInputStream input = new DataInputStream(socket.getInputStream())) {
                output.write(wire);
                output.flush();
                int contentLength = input.readInt();
                if (contentLength < 1 || contentLength > SecureControlFrame.MAX_FRAME_BYTES) {
                    throw new IOException("control peer returned invalid frame length");
                }
                byte[] responseWire = new byte[Integer.BYTES + contentLength];
                java.nio.ByteBuffer.wrap(responseWire).putInt(contentLength);
                input.readFully(responseWire, Integer.BYTES, contentLength);
                try {
                    NetworkMessage response = codec.decode(responseWire, Instant.now(), expectedPeer);
                    if (!response.requestId().equals(request.requestId())
                            || !response.playerId().equals(request.playerId())) {
                        throw new SecurityException("control response correlation mismatch");
                    }
                    return response;
                } catch (SecurityException | IllegalArgumentException invalid) {
                    throw new IOException("control peer response failed authentication or schema validation", invalid);
                }
            }
        }
    }

    public long outboundSequence() { return codec.outboundSequence(); }
}
