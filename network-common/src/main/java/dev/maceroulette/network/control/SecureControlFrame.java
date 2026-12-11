package dev.maceroulette.network.control;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Authenticated, bounded wire envelope for the network control plane. This is a codec, not a
 * transport: callers must provide a private authenticated channel, durable request handling, and
 * connection-level rate limits. HMAC authenticates integrity/peer possession but does not encrypt.
 */
public final class SecureControlFrame {
    public static final int MAX_FRAME_BYTES = 16 * 1024;
    public static final int MAX_BODY_BYTES = 12 * 1024;
    public static final int MAX_SENDER_BYTES = 64;
    public static final Duration MAX_LIFETIME = Duration.ofSeconds(30);
    private static final int MAGIC = 0x4d524e31; // MRN1
    private static final byte VERSION = 1;
    private static final int MAC_BYTES = 32;
    private static final int PREFIX_BYTES = Integer.BYTES;
    private static final int FIXED_HEADER_BYTES = Integer.BYTES + 1 + 1 + Long.BYTES * 3
            + Long.BYTES * 2 + Short.BYTES;

    private final String sender;
    private final long sequence;
    private final Instant issuedAt;
    private final Instant expiresAt;
    private final UUID requestId;
    private final byte[] body;

    public SecureControlFrame(String sender, long sequence, Instant issuedAt, Instant expiresAt,
            UUID requestId, byte[] body) {
        this.sender = validateSender(sender);
        if (sequence < 1) throw new IllegalArgumentException("sequence must be positive");
        this.sequence = sequence;
        this.issuedAt = Objects.requireNonNull(issuedAt, "issuedAt");
        this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
        if (!expiresAt.isAfter(issuedAt) || Duration.between(issuedAt, expiresAt).compareTo(MAX_LIFETIME) > 0) {
            throw new IllegalArgumentException("invalid frame lifetime");
        }
        this.requestId = Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(body, "body");
        if (body.length > MAX_BODY_BYTES) throw new IllegalArgumentException("body exceeds limit");
        this.body = body.clone();
    }

    public String sender() { return sender; }
    public long sequence() { return sequence; }
    public Instant issuedAt() { return issuedAt; }
    public Instant expiresAt() { return expiresAt; }
    public UUID requestId() { return requestId; }
    public byte[] body() { return body.clone(); }

    /** Encodes a four-byte network-order length prefix followed by the authenticated envelope. */
    public byte[] encode(byte[] secret) {
        validateSecret(secret);
        try {
            byte[] senderBytes = sender.getBytes(StandardCharsets.US_ASCII);
            ByteArrayOutputStream contentBytes = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(contentBytes)) {
                out.writeInt(MAGIC);
                out.writeByte(VERSION);
                out.writeByte(senderBytes.length);
                out.writeLong(sequence);
                out.writeLong(issuedAt.toEpochMilli());
                out.writeLong(expiresAt.toEpochMilli());
                out.writeLong(requestId.getMostSignificantBits());
                out.writeLong(requestId.getLeastSignificantBits());
                out.writeShort(body.length);
                out.write(senderBytes);
                out.write(body);
            }
            byte[] signed = contentBytes.toByteArray();
            byte[] mac = hmac(secret, signed);
            int contentLength = Math.addExact(signed.length, mac.length);
            if (contentLength > MAX_FRAME_BYTES) throw new IllegalArgumentException("frame exceeds limit");
            return ByteBuffer.allocate(PREFIX_BYTES + contentLength).putInt(contentLength)
                    .put(signed).put(mac).array();
        } catch (IOException impossible) {
            throw new IllegalStateException("in-memory encoding failed", impossible);
        }
    }

    /** Validates framing, authentication, freshness and one-use sequence before returning a frame. */
    public static SecureControlFrame decode(byte[] wire, byte[] secret, Instant now, ReplayGuard replayGuard) {
        validateSecret(secret);
        Objects.requireNonNull(wire, "wire");
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(replayGuard, "replayGuard");
        if (wire.length < PREFIX_BYTES + FIXED_HEADER_BYTES + MAC_BYTES
                || wire.length > PREFIX_BYTES + MAX_FRAME_BYTES) throw new IllegalArgumentException("invalid frame size");
        ByteBuffer input = ByteBuffer.wrap(wire);
        int contentLength = input.getInt();
        if (contentLength != input.remaining() || contentLength > MAX_FRAME_BYTES) {
            throw new IllegalArgumentException("invalid frame length prefix");
        }
        int signedLength = contentLength - MAC_BYTES;
        byte[] signed = new byte[signedLength];
        input.get(signed);
        byte[] suppliedMac = new byte[MAC_BYTES];
        input.get(suppliedMac);
        if (!MessageDigest.isEqual(hmac(secret, signed), suppliedMac)) throw new SecurityException("frame authentication failed");

        ByteBuffer data = ByteBuffer.wrap(signed);
        if (data.getInt() != MAGIC || data.get() != VERSION) throw new IllegalArgumentException("unsupported frame");
        int senderLength = Byte.toUnsignedInt(data.get());
        long sequence = data.getLong();
        Instant issuedAt = Instant.ofEpochMilli(data.getLong());
        Instant expiresAt = Instant.ofEpochMilli(data.getLong());
        UUID requestId = new UUID(data.getLong(), data.getLong());
        int bodyLength = Short.toUnsignedInt(data.getShort());
        if (senderLength < 1 || senderLength > MAX_SENDER_BYTES || bodyLength > MAX_BODY_BYTES
                || data.remaining() != senderLength + bodyLength) throw new IllegalArgumentException("invalid frame fields");
        byte[] senderBytes = new byte[senderLength];
        data.get(senderBytes);
        for (byte value : senderBytes) {
            int c = Byte.toUnsignedInt(value);
            if (!(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9'
                    || c == '-' || c == '_' || c == '.')) throw new IllegalArgumentException("invalid sender identifier");
        }
        byte[] body = new byte[bodyLength];
        data.get(body);
        SecureControlFrame frame = new SecureControlFrame(new String(senderBytes, StandardCharsets.US_ASCII),
                sequence, issuedAt, expiresAt, requestId, body);
        if (issuedAt.isAfter(now.plusSeconds(2)) || !expiresAt.isAfter(now)
                || Duration.between(issuedAt, expiresAt).compareTo(MAX_LIFETIME) > 0) {
            throw new SecurityException("frame expired or outside allowed clock window");
        }
        replayGuard.accept(frame.sender, frame.sequence);
        return frame;
    }

    private static String validateSender(String sender) {
        Objects.requireNonNull(sender, "sender");
        if (sender.isEmpty() || sender.length() > MAX_SENDER_BYTES
                || !sender.matches("[A-Za-z0-9._-]+")) throw new IllegalArgumentException("invalid sender");
        return sender;
    }

    private static void validateSecret(byte[] secret) {
        Objects.requireNonNull(secret, "secret");
        if (secret.length < 32) throw new IllegalArgumentException("control secret must be at least 32 bytes");
    }

    private static byte[] hmac(byte[] secret, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException("required HMAC unavailable", impossible);
        }
    }

    /**
     * Reads only the bounded unauthenticated sender hint so the caller can select a peer-specific
     * replay guard before full authentication. The returned value is never authorization by itself.
     */
    static String peekSender(byte[] wire) {
        Objects.requireNonNull(wire, "wire");
        if (wire.length < PREFIX_BYTES + FIXED_HEADER_BYTES + 1 + MAC_BYTES
                || wire.length > PREFIX_BYTES + MAX_FRAME_BYTES) throw new IllegalArgumentException("invalid frame size");
        ByteBuffer input = ByteBuffer.wrap(wire);
        int contentLength = input.getInt();
        if (contentLength != input.remaining() || contentLength > MAX_FRAME_BYTES) {
            throw new IllegalArgumentException("invalid frame length prefix");
        }
        input.position(PREFIX_BYTES + Integer.BYTES + 1);
        int senderLength = Byte.toUnsignedInt(input.get());
        if (senderLength < 1 || senderLength > MAX_SENDER_BYTES
                || input.remaining() < Long.BYTES * 5 + Short.BYTES + senderLength + MAC_BYTES) {
            throw new IllegalArgumentException("invalid sender hint");
        }
        input.position(input.position() + Long.BYTES * 5 + Short.BYTES);
        byte[] sender = new byte[senderLength];
        input.get(sender);
        for (byte value : sender) {
            int c = Byte.toUnsignedInt(value);
            if (!(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9'
                    || c == '-' || c == '_' || c == '.')) throw new IllegalArgumentException("invalid sender identifier");
        }
        return new String(sender, StandardCharsets.US_ASCII);
    }

    /** Strict increasing sequence guard. Persist the high-water marks for replay resistance across restarts. */
    public static final class ReplayGuard {
        private final Map<String, Long> highestBySender = new HashMap<>();

        public synchronized void accept(String sender, long sequence) {
            long previous = highestBySender.getOrDefault(sender, 0L);
            if (sequence <= previous) throw new SecurityException("replayed or out-of-order control frame");
            highestBySender.put(sender, sequence);
        }

        public synchronized Map<String, Long> snapshot() { return Map.copyOf(highestBySender); }

        /** Loads persisted high-water marks, refusing rollback or invalid sequence state. */
        public synchronized void restore(Map<String, Long> persisted) {
            Objects.requireNonNull(persisted, "persisted");
            Map<String, Long> validated = new HashMap<>();
            for (Map.Entry<String, Long> entry : persisted.entrySet()) {
                validateSender(entry.getKey());
                if (entry.getValue() == null || entry.getValue() < 0
                        || entry.getValue() < highestBySender.getOrDefault(entry.getKey(), 0L)) {
                    throw new IllegalArgumentException("invalid or rolled-back replay state");
                }
                validated.put(entry.getKey(), entry.getValue());
            }
            highestBySender.putAll(validated);
        }
    }
}
