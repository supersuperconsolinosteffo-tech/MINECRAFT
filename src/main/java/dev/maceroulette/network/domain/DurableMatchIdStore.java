package dev.maceroulette.network.domain;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Objects;
import java.util.zip.CRC32C;

/**
 * Single-writer, monotonic match-ID store. Persists the next ID before returning an allocated ID,
 * so a crash burns an ID rather than reusing it. Corrupt or ambiguous state fails closed.
 *
 * <p>The supplied directory must already exist and be deployment-validated as the private managed
 * data directory. This class deliberately does not create or canonicalize an operator-selected
 * root.</p>
 */
public final class DurableMatchIdStore implements AutoCloseable {
    private static final int MAGIC = 0x4d524944; // MRID
    private static final int VERSION = 1;
    private static final int RECORD_BYTES = Integer.BYTES * 4;

    private final Path file;
    private final Path parent;
    private final FileChannel lockChannel;
    private final FileLock lock;
    private int nextId;
    private boolean closed;
    private boolean failed;

    public DurableMatchIdStore(Path file) throws IOException {
        this.file = Objects.requireNonNull(file, "file").toAbsolutePath().normalize();
        this.parent = this.file.getParent();
        if (parent == null || !Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)
                || Files.isSymbolicLink(parent) || Files.isSymbolicLink(this.file)) {
            throw new IOException("ID store parent must exist as a real directory and store must not be a symlink");
        }
        Path lockFile = parent.resolve(this.file.getFileName() + ".lock");
        if (Files.isSymbolicLink(lockFile)) throw new IOException("ID store lock path is a symlink");
        FileChannel channel = FileChannel.open(lockFile, StandardOpenOption.CREATE,
                StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        FileLock acquired;
        try {
            acquired = channel.tryLock();
        } catch (OverlappingFileLockException alreadyOpen) {
            channel.close();
            throw new IOException("another ID store writer is active", alreadyOpen);
        } catch (IOException | RuntimeException failure) {
            channel.close();
            throw failure;
        }
        if (acquired == null) {
            channel.close();
            throw new IOException("another ID store writer is active");
        }
        this.lockChannel = channel;
        this.lock = acquired;
        try {
            if (Files.exists(this.file, LinkOption.NOFOLLOW_LINKS)) {
                this.nextId = readNextId();
            } else {
                this.nextId = 1;
                persistNextId(this.nextId);
            }
        } catch (IOException | RuntimeException failure) {
            close();
            throw failure;
        }
    }

    /** Burns and returns the next ID only after the increment is durable. */
    public synchronized MatchId allocate() throws IOException {
        ensureOpen();
        if (nextId == -1) throw new IOException("numeric match ID space exhausted");
        int allocated = nextId;
        int successor = allocated == Integer.MAX_VALUE ? -1 : allocated + 1;
        try {
            persistNextId(successor);
        } catch (IOException | RuntimeException persistenceFailure) {
            // A rename or directory flush may have partially succeeded. Do not retry from stale
            // in-memory state and risk returning the same ID twice.
            failed = true;
            throw persistenceFailure;
        }
        nextId = successor;
        return new MatchId(allocated);
    }

    /** Returns the next unissued ID, or -1 once the positive integer space is exhausted. */
    public synchronized int nextId() throws IOException {
        ensureOpen();
        return nextId;
    }

    private int readNextId() throws IOException {
        if (Files.isSymbolicLink(file) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("ID store is not a regular non-symlink file");
        }
        byte[] bytes = Files.readAllBytes(file);
        if (bytes.length != RECORD_BYTES) throw new IOException("invalid ID store length; refusing reuse");
        ByteBuffer record = ByteBuffer.wrap(bytes);
        int magic = record.getInt();
        int version = record.getInt();
        int storedNext = record.getInt();
        int storedCrc = record.getInt();
        CRC32C crc = new CRC32C();
        crc.update(bytes, 0, RECORD_BYTES - Integer.BYTES);
        if (magic != MAGIC || version != VERSION || storedCrc != (int) crc.getValue()
                || storedNext == 0 || storedNext < -1) {
            throw new IOException("invalid ID store checksum or schema; refusing ID allocation");
        }
        return storedNext;
    }

    private void persistNextId(int value) throws IOException {
        if (value == 0 || value < -1) throw new IllegalArgumentException("invalid next ID state");
        ByteBuffer record = ByteBuffer.allocate(RECORD_BYTES);
        record.putInt(MAGIC).putInt(VERSION).putInt(value);
        CRC32C crc = new CRC32C();
        crc.update(record.array(), 0, RECORD_BYTES - Integer.BYTES);
        record.putInt((int) crc.getValue()).flip();
        Path temporary = Files.createTempFile(parent, ".mace-id-", ".tmp");
        boolean moved = false;
        try {
            try (FileChannel output = FileChannel.open(temporary, StandardOpenOption.WRITE,
                    StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS)) {
                while (record.hasRemaining()) output.write(record);
                output.force(true);
            }
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                throw new IOException("filesystem does not support atomic ID-store replacement", unsupported);
            }
            moved = true;
            // Linux/POSIX directory fsync makes the rename durable across power loss.
            try (FileChannel directory = FileChannel.open(parent, StandardOpenOption.READ)) {
                directory.force(true);
            } catch (UnsupportedOperationException unsupported) {
                throw new IOException("filesystem cannot durably sync ID-store directory", unsupported);
            }
        } finally {
            if (!moved) Files.deleteIfExists(temporary);
        }
    }

    private void ensureOpen() throws IOException {
        if (closed || failed || !lock.isValid()) throw new IOException("ID store is unavailable");
    }

    @Override
    public synchronized void close() throws IOException {
        if (closed) return;
        closed = true;
        IOException failure = null;
        try { lock.release(); } catch (IOException e) { failure = e; }
        try { lockChannel.close(); } catch (IOException e) {
            if (failure == null) failure = e; else failure.addSuppressed(e);
        }
        if (failure != null) throw failure;
    }
}
