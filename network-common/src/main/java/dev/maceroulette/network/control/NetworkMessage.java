package dev.maceroulette.network.control;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

/** Versioned, bounded application protocol carried inside {@link SecureControlFrame}. */
public record NetworkMessage(Type type, UUID requestId, UUID playerId, String source, String target,
        long matchId, long generation, long expiresAtMillis, String token, String status, String detail) {
    public static final int MAX_BYTES = 8 * 1024;
    private static final int MAGIC = 0x4d524d31; // MRM1
    private static final byte VERSION = 1;
    private static final int MAX_IDENTITY_BYTES = 64;
    private static final int MAX_TOKEN_BYTES = 128;
    private static final int MAX_STATUS_BYTES = 32;
    private static final int MAX_DETAIL_BYTES = 512;

    public enum Type {
        RESERVE_REQUEST,
        RESERVATION_RESULT,
        ARRIVAL_REQUEST,
        ADMISSION_RESULT,
        CANCEL_REQUEST,
        RETURN_REQUEST,
        ERROR
    }

    public NetworkMessage {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(playerId, "playerId");
        source = bounded(source, MAX_IDENTITY_BYTES, "source");
        target = bounded(target, MAX_IDENTITY_BYTES, "target");
        token = bounded(token, MAX_TOKEN_BYTES, "token");
        status = bounded(status, MAX_STATUS_BYTES, "status");
        detail = bounded(detail, MAX_DETAIL_BYTES, "detail");
        if (matchId < 0 || generation < 0 || expiresAtMillis < 0) {
            throw new IllegalArgumentException("negative protocol identity/time");
        }
        switch (type) {
            case RESERVE_REQUEST -> {
                require(!source.isBlank() && matchId == 0 && generation == 0 && token.isEmpty(),
                        "invalid reserve request");
            }
            case RESERVATION_RESULT -> {
                require(!status.isBlank(), "reservation result requires status");
                if (status.equals("RESERVED_NEW") || status.equals("RESERVED_EXISTING")
                        || status.equals("PLAYER_ALREADY_RESERVED")) {
                    require(matchId > 0 && generation > 0 && expiresAtMillis > 0 && !token.isBlank(),
                            "successful reservation missing identity/token/expiry");
                } else {
                    require(matchId == 0 && generation == 0 && token.isEmpty(),
                            "rejected reservation must not disclose a ticket");
                }
            }
            case ARRIVAL_REQUEST -> require(matchId > 0 && generation > 0 && expiresAtMillis > 0
                    && !token.isBlank() && !source.isBlank() && !target.isBlank(), "invalid arrival request");
            case ADMISSION_RESULT -> {
                require(!status.isBlank(), "admission result requires status");
                if (status.equals("ADMITTED")) require(matchId > 0 && generation > 0, "admission missing identity");
            }
            case CANCEL_REQUEST -> require(!source.isBlank() && matchId > 0 && generation > 0 && !token.isBlank(),
                    "invalid cancel request");
            case RETURN_REQUEST -> require(!source.isBlank(), "return request requires source role");
            case ERROR -> require(!status.isBlank(), "error requires code");
        }
    }

    public byte[] encode() {
        try {
            byte[] sourceBytes = utf8(source, MAX_IDENTITY_BYTES);
            byte[] targetBytes = utf8(target, MAX_IDENTITY_BYTES);
            byte[] tokenBytes = utf8(token, MAX_TOKEN_BYTES);
            byte[] statusBytes = utf8(status, MAX_STATUS_BYTES);
            byte[] detailBytes = utf8(detail, MAX_DETAIL_BYTES);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(bytes)) {
                out.writeInt(MAGIC);
                out.writeByte(VERSION);
                out.writeByte(type.ordinal());
                out.writeLong(requestId.getMostSignificantBits());
                out.writeLong(requestId.getLeastSignificantBits());
                out.writeLong(playerId.getMostSignificantBits());
                out.writeLong(playerId.getLeastSignificantBits());
                out.writeLong(matchId);
                out.writeLong(generation);
                out.writeLong(expiresAtMillis);
                writeBytes(out, sourceBytes);
                writeBytes(out, targetBytes);
                writeBytes(out, tokenBytes);
                writeBytes(out, statusBytes);
                writeBytes(out, detailBytes);
            }
            byte[] encoded = bytes.toByteArray();
            if (encoded.length > MAX_BYTES) throw new IllegalArgumentException("protocol message exceeds limit");
            return encoded;
        } catch (IOException impossible) {
            throw new IllegalStateException("in-memory protocol encoding failed", impossible);
        }
    }

    public static NetworkMessage decode(byte[] encoded) {
        Objects.requireNonNull(encoded, "encoded");
        if (encoded.length < 4 + 2 + Long.BYTES * 7 + Short.BYTES * 5 || encoded.length > MAX_BYTES) {
            throw new IllegalArgumentException("invalid protocol message length");
        }
        ByteBuffer in = ByteBuffer.wrap(encoded);
        if (in.getInt() != MAGIC || in.get() != VERSION) throw new IllegalArgumentException("unsupported protocol schema");
        int typeOrdinal = Byte.toUnsignedInt(in.get());
        if (typeOrdinal >= Type.values().length) throw new IllegalArgumentException("unknown message type");
        UUID requestId = new UUID(in.getLong(), in.getLong());
        UUID playerId = new UUID(in.getLong(), in.getLong());
        long matchId = in.getLong();
        long generation = in.getLong();
        long expires = in.getLong();
        String source = readString(in, MAX_IDENTITY_BYTES);
        String target = readString(in, MAX_IDENTITY_BYTES);
        String token = readString(in, MAX_TOKEN_BYTES);
        String status = readString(in, MAX_STATUS_BYTES);
        String detail = readString(in, MAX_DETAIL_BYTES);
        if (in.hasRemaining()) throw new IllegalArgumentException("trailing protocol bytes");
        try {
            return new NetworkMessage(Type.values()[typeOrdinal], requestId, playerId, source, target,
                    matchId, generation, expires, token, status, detail);
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("invalid protocol message fields", invalid);
        }
    }

    private static String bounded(String value, int max, String field) {
        Objects.requireNonNull(value, field);
        if (value.getBytes(StandardCharsets.UTF_8).length > max) throw new IllegalArgumentException(field + " too long");
        return value;
    }

    private static byte[] utf8(String value, int max) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > max) throw new IllegalArgumentException("string field too long");
        return bytes;
    }

    private static void writeBytes(DataOutputStream out, byte[] bytes) throws IOException {
        out.writeShort(bytes.length);
        out.write(bytes);
    }

    private static String readString(ByteBuffer in, int max) {
        if (in.remaining() < Short.BYTES) throw new IllegalArgumentException("truncated string length");
        int length = Short.toUnsignedInt(in.getShort());
        if (length > max || in.remaining() < length) throw new IllegalArgumentException("invalid string length");
        byte[] bytes = new byte[length];
        in.get(bytes);
        String value = new String(bytes, StandardCharsets.UTF_8);
        if (!java.util.Arrays.equals(value.getBytes(StandardCharsets.UTF_8), bytes)) {
            throw new IllegalArgumentException("invalid UTF-8 field");
        }
        return value;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }
}
