package dev.maceroulette.network.control;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Combines the typed schema with the bounded HMAC envelope. Replay state is peer-specific. */
public final class AuthenticatedMessageCodec {
    private final String localIdentity;
    private final byte[] secret;
    private final SecureControlFrame.ReplayGuard replayGuard;
    private long outboundSequence;

    public AuthenticatedMessageCodec(String localIdentity, byte[] secret,
            SecureControlFrame.ReplayGuard replayGuard, long restoredOutboundSequence) {
        this.localIdentity = Objects.requireNonNull(localIdentity, "localIdentity");
        if (localIdentity.isBlank() || localIdentity.length() > SecureControlFrame.MAX_SENDER_BYTES) {
            throw new IllegalArgumentException("invalid local identity");
        }
        Objects.requireNonNull(secret, "secret");
        if (secret.length < 32) throw new IllegalArgumentException("control secret must be at least 32 bytes");
        this.secret = secret.clone();
        this.replayGuard = Objects.requireNonNull(replayGuard, "replayGuard");
        if (restoredOutboundSequence < 0) throw new IllegalArgumentException("negative outbound sequence");
        this.outboundSequence = restoredOutboundSequence;
    }

    public synchronized byte[] encode(NetworkMessage message, Instant now, Duration lifetime) {
        Objects.requireNonNull(message, "message");
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(lifetime, "lifetime");
        if (lifetime.isZero() || lifetime.isNegative() || lifetime.compareTo(SecureControlFrame.MAX_LIFETIME) > 0) {
            throw new IllegalArgumentException("invalid envelope lifetime");
        }
        if (outboundSequence == Long.MAX_VALUE) throw new IllegalStateException("outbound sequence exhausted");
        Instant expiry = now.plus(lifetime);
        if (message.expiresAtMillis() > 0 && message.expiresAtMillis() <= now.toEpochMilli()) {
            throw new IllegalArgumentException("application ticket is already expired");
        }
        if (message.expiresAtMillis() > 0 && message.expiresAtMillis() > expiry.toEpochMilli()) {
            throw new IllegalArgumentException("application ticket outlives authenticated envelope");
        }
        SecureControlFrame frame = new SecureControlFrame(localIdentity, ++outboundSequence, now, expiry,
                message.requestId(), message.encode());
        return frame.encode(secret);
    }

    public NetworkMessage decode(byte[] wire, Instant now, String expectedPeer) {
        Objects.requireNonNull(expectedPeer, "expectedPeer");
        SecureControlFrame frame = SecureControlFrame.decode(wire, secret, now, replayGuard);
        if (!frame.sender().equals(expectedPeer)) throw new SecurityException("unexpected authenticated peer");
        NetworkMessage message = NetworkMessage.decode(frame.body());
        if (message.expiresAtMillis() > 0 && message.expiresAtMillis() <= now.toEpochMilli()) {
            throw new SecurityException("application reservation expired");
        }
        if (!frame.requestId().equals(message.requestId())) {
            throw new SecurityException("outer and application correlation IDs differ");
        }
        if (message.expiresAtMillis() > 0 && message.expiresAtMillis() > frame.expiresAt().toEpochMilli()) {
            throw new SecurityException("application ticket outlives authenticated envelope");
        }
        return message;
    }

    public synchronized long outboundSequence() { return outboundSequence; }
}
