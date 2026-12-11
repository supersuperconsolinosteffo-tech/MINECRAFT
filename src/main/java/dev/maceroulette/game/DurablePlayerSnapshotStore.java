package dev.maceroulette.game;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Atomic, checksummed durable envelope for one player's pre-match snapshot. */
public final class DurablePlayerSnapshotStore {
    private static final int MAGIC = 0x4d505331; // MPS1
    private static final int VERSION = 1;
    private static final int MAC_BYTES = 32;
    private static final int MAX_PAYLOAD = 1024 * 1024;
    private static final int MAX_MATCH_KEY = 64;
    // magic, schema, payload length; player UUID; generation; state and key-length bytes.
    private static final int HEADER_BYTES = Integer.BYTES * 3 + Long.BYTES * 3 + 2;
    private static final int MAX_ENVELOPE_BYTES = HEADER_BYTES + MAX_MATCH_KEY + MAX_PAYLOAD + MAC_BYTES;

    private final Path root;

    public record Record(UUID playerId, String matchKey, long generation, String state, byte[] payload) {
        public Record {
            Objects.requireNonNull(playerId, "playerId");
            Objects.requireNonNull(matchKey, "matchKey");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(payload, "payload");
            if (!matchKey.matches("[A-Za-z0-9._-]{1,64}") || generation < 1
                    || !(state.equals("CAPTURED") || state.equals("RESTORING"))
                    || payload.length > MAX_PAYLOAD) {
                throw new IllegalArgumentException("invalid snapshot record");
            }
            payload = payload.clone();
        }

        @Override
        public byte[] payload() {
            return payload.clone();
        }
    }

    public DurablePlayerSnapshotStore(Path root) throws IOException {
        this.root = Objects.requireNonNull(root, "root").toAbsolutePath().normalize();
        Files.createDirectories(this.root);
        if (Files.isSymbolicLink(this.root) || !Files.isDirectory(this.root, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("snapshot root must be a real directory");
        }
    }

    /** Persist a complete snapshot before any player state is changed; never overwrite a newer record. */
    public synchronized void save(Record record) throws IOException {
        Objects.requireNonNull(record, "record");
        Path target = path(record.playerId());
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            Record existing = readRecord(target);
            if (sameRecord(existing, record)) return; // An exact retry after an uncertain response is safe.
            throw new IOException("player already has a durable snapshot; restore and retire it before recapture");
        }
        persist(record, target);
    }

    /** Mark restoration intent durably before applying the saved state to the player. */
    public synchronized Record markRestoring(UUID playerId, String matchKey, long generation) throws IOException {
        Path target = path(Objects.requireNonNull(playerId, "playerId"));
        Record existing = readRecord(target);
        if (!existing.matchKey().equals(matchKey) || existing.generation() != generation) {
            throw new IOException("snapshot identity does not match the restore request");
        }
        if (existing.state().equals("RESTORING")) return existing;
        Record restoring = new Record(existing.playerId(), existing.matchKey(), existing.generation(),
                "RESTORING", existing.payload());
        persist(restoring, target);
        return restoring;
    }

    public synchronized List<Record> loadAll() throws IOException {
        List<Record> records = new ArrayList<>();
        try (var stream = Files.list(root)) {
            for (Path file : stream.toList()) {
                if (Files.isSymbolicLink(file)) throw new IOException("symlink in player snapshot root");
                if (!file.getFileName().toString().endsWith(".snapshot")) {
                    throw new IOException("unexpected file in player snapshot root; preserve and inspect it");
                }
                records.add(readRecord(file));
            }
        }
        return List.copyOf(records);
    }

    /** Retire only the exact snapshot whose player state and destination the caller verified. */
    public synchronized void deleteVerified(Record expected) throws IOException {
        Objects.requireNonNull(expected, "expected");
        Path file = path(expected.playerId());
        Record current = readRecord(file);
        if (!sameRecord(current, expected)) {
            throw new IOException("snapshot changed since restore verification; retaining it");
        }
        if (!Files.deleteIfExists(file)) throw new IOException("snapshot disappeared before verified retirement");
        forceRoot();
    }

    private Record readRecord(Path file) throws IOException {
        if (Files.isSymbolicLink(file) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("snapshot is not a regular file");
        }
        long size = Files.size(file);
        if (size < HEADER_BYTES + MAC_BYTES || size > MAX_ENVELOPE_BYTES) {
            throw new IOException("invalid snapshot envelope length");
        }
        return decode(file, Files.readAllBytes(file));
    }

    private void persist(Record record, Path target) throws IOException {
        byte[] matchKey = record.matchKey().getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        byte[] payload = record.payload();
        ByteBuffer signed = ByteBuffer.allocate(HEADER_BYTES + matchKey.length + payload.length);
        signed.putInt(MAGIC).putInt(VERSION)
                .putLong(record.playerId().getMostSignificantBits())
                .putLong(record.playerId().getLeastSignificantBits())
                .putLong(record.generation())
                .put((byte) (record.state().equals("CAPTURED") ? 1 : 2))
                .put((byte) matchKey.length).putInt(payload.length).put(matchKey).put(payload);
        byte[] body = signed.array();
        ByteBuffer envelope = ByteBuffer.allocate(body.length + MAC_BYTES).put(body).put(sha256(body));
        envelope.flip();
        Path temp = Files.createTempFile(root, ".player-snapshot-", ".tmp");
        boolean moved = false;
        try {
            try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE,
                    StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS)) {
                while (envelope.hasRemaining()) channel.write(envelope);
                channel.force(true);
            }
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                throw new IOException("snapshot filesystem lacks atomic replacement", unsupported);
            }
            moved = true;
            forceRoot();
        } finally {
            if (!moved) Files.deleteIfExists(temp);
        }
    }

    private Record decode(Path file, byte[] bytes) throws IOException {
        if (bytes.length < HEADER_BYTES + MAC_BYTES || bytes.length > MAX_ENVELOPE_BYTES) {
            throw new IOException("invalid snapshot envelope length");
        }
        byte[] body = Arrays.copyOf(bytes, bytes.length - MAC_BYTES);
        byte[] checksum = Arrays.copyOfRange(bytes, bytes.length - MAC_BYTES, bytes.length);
        if (!MessageDigest.isEqual(sha256(body), checksum)) throw new IOException("snapshot checksum mismatch");
        ByteBuffer in = ByteBuffer.wrap(body);
        if (in.getInt() != MAGIC || in.getInt() != VERSION) throw new IOException("unknown snapshot schema");
        UUID uuid = new UUID(in.getLong(), in.getLong());
        long generation = in.getLong();
        int stateByte = Byte.toUnsignedInt(in.get());
        int keyLength = Byte.toUnsignedInt(in.get());
        int payloadLength = in.getInt();
        if (keyLength < 1 || keyLength > MAX_MATCH_KEY || payloadLength < 0 || payloadLength > MAX_PAYLOAD
                || in.remaining() != keyLength + payloadLength) {
            throw new IOException("invalid snapshot fields");
        }
        byte[] keyBytes = new byte[keyLength];
        in.get(keyBytes);
        byte[] payload = new byte[payloadLength];
        in.get(payload);
        try {
            String key = new String(keyBytes, java.nio.charset.StandardCharsets.US_ASCII);
            String state = stateByte == 1 ? "CAPTURED" : stateByte == 2 ? "RESTORING" : "INVALID";
            Record record = new Record(uuid, key, generation, state, payload);
            if (!file.getFileName().toString().equals(fileName(uuid))) {
                throw new IOException("snapshot filename and embedded player UUID differ");
            }
            return record;
        } catch (RuntimeException invalid) {
            throw new IOException("invalid snapshot record", invalid);
        }
    }

    private static boolean sameRecord(Record left, Record right) {
        return left.playerId().equals(right.playerId()) && left.matchKey().equals(right.matchKey())
                && left.generation() == right.generation() && left.state().equals(right.state())
                && Arrays.equals(left.payload(), right.payload());
    }

    private Path path(UUID uuid) { return root.resolve(fileName(uuid)); }
    private static String fileName(UUID uuid) { return uuid + ".snapshot"; }

    private void forceRoot() throws IOException {
        try (FileChannel channel = FileChannel.open(root, StandardOpenOption.READ)) {
            channel.force(true);
        } catch (UnsupportedOperationException unsupported) {
            throw new IOException("snapshot directory fsync unavailable", unsupported);
        }
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }
}
