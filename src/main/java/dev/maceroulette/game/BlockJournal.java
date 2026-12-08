package dev.maceroulette.game;

import dev.maceroulette.core.BlockPos;
import dev.maceroulette.network.domain.CleanupResult;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Versioned, world-UUID-bound block recovery journal. It fully preflights every entry before any
 * restore write and retains the journal on any failure or uncertainty. Format 1 journals are
 * intentionally quarantined in place: their name-only world identity is not safe to replay.
 */
public final class BlockJournal {
    private static final String HEADER = "# MaceRoulette block journal - preserve until verified recovery.";
    private static final int FORMAT = 2;

    private final File file;
    private final Logger logger;
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private boolean dirty;
    private boolean untrustedEvidence;
    private String quarantineReason;

    public BlockJournal(File file, Logger logger) {
        this.file = Objects.requireNonNull(file, "file").getAbsoluteFile();
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    private record Entry(String world, UUID worldId, int x, int y, int z, String data) {
        String key() { return worldId + ":" + x + ":" + y + ":" + z; }
        String encode() { return world + ";" + worldId + ";" + x + ";" + y + ";" + z + ";" + data; }
    }

    /** Captures an original value. Tile entities are rejected because block-data strings omit NBT. */
    public void record(Block block) {
        if (untrustedEvidence) throw new IllegalStateException("journal is quarantined; refusing world mutation");
        Objects.requireNonNull(block, "block");
        BlockState state = block.getState();
        if (state instanceof TileState) {
            throw new IllegalStateException("tile-state mutation is not journal-supported at "
                    + block.getWorld().getName() + " " + block.getX() + "," + block.getY() + "," + block.getZ());
        }
        String worldName = block.getWorld().getName();
        if (!worldName.matches("[A-Za-z0-9._ -]{1,64}")) {
            throw new IllegalStateException("world name is outside journal-safe grammar");
        }
        Entry entry = new Entry(worldName, block.getWorld().getUID(), block.getX(), block.getY(),
                block.getZ(), block.getBlockData().getAsString());
        if (!entries.containsKey(entry.key())) {
            entries.put(entry.key(), entry);
            dirty = true;
        }
    }

    public int size() { return entries.size(); }
    public boolean isEmpty() { return entries.isEmpty() && !untrustedEvidence; }
    public boolean isDirty() { return dirty; }
    public boolean isQuarantined() { return untrustedEvidence; }
    public String quarantineReason() { return quarantineReason == null ? "" : quarantineReason; }

    public void markSaved() { dirty = false; }

    /** Persists the entire preimage before caller mutates blocks. False means mutation must not proceed. */
    public boolean saveVerified() {
        if (untrustedEvidence) return false;
        YamlConfiguration yaml = new YamlConfiguration();
        List<String> encoded = entries.values().stream().map(Entry::encode).toList();
        yaml.set("format", FORMAT);
        yaml.set("count", encoded.size());
        yaml.set("blocks", encoded);
        yaml.set("sha256", checksum(encoded));
        yaml.options().setHeader(List.of(HEADER));
        Path target = file.toPath();
        Path temporary = null;
        try {
            Path parent = target.toAbsolutePath().normalize().getParent();
            if (parent == null) throw new IOException("journal has no parent directory");
            Files.createDirectories(parent);
            if (Files.isSymbolicLink(target)) throw new IOException("journal path is a symlink");
            temporary = Files.createTempFile(parent, ".mr-journal-", ".tmp");
            Files.writeString(temporary, yaml.saveToString(), StandardCharsets.UTF_8,
                    StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS);
            try (var channel = java.nio.channels.FileChannel.open(temporary, StandardOpenOption.WRITE,
                    LinkOption.NOFOLLOW_LINKS)) {
                channel.force(true);
            }
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                temporary = null;
            } catch (AtomicMoveNotSupportedException unsupported) {
                throw new IOException("filesystem does not support atomic journal replacement", unsupported);
            }
            try (var directory = java.nio.channels.FileChannel.open(parent, StandardOpenOption.READ)) {
                directory.force(true);
            } catch (UnsupportedOperationException unsupported) {
                throw new IOException("filesystem cannot flush journal directory", unsupported);
            }
            dirty = false;
            return true;
        } catch (IOException | RuntimeException failure) {
            logger.log(Level.SEVERE, "[journal] Could not durably save " + file.getName(), failure);
            return false;
        } finally {
            if (temporary != null) {
                try { Files.deleteIfExists(temporary); }
                catch (IOException cleanup) { logger.log(Level.WARNING, "[journal] Could not remove temp file", cleanup); }
            }
        }
    }

    /** Compatibility wrapper; callers that mutate blocks must check {@link #saveVerified()}. */
    public void save() { saveVerified(); }

    /** Loads only fully validated format 2 data. Legacy/corrupt files are preserved and quarantined. */
    public static BlockJournal load(File file, Logger logger) {
        BlockJournal journal = new BlockJournal(file, logger);
        if (!file.exists()) return journal;
        try {
            if (Files.isSymbolicLink(file.toPath()) || !Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                return journal.quarantine("journal is not a regular non-symlink file");
            }
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
            if (!yaml.isInt("format") || yaml.getInt("format") != FORMAT) {
                return journal.quarantine("unsupported or legacy name-only journal format");
            }
            if (!yaml.isInt("count") || yaml.getInt("count") < 0) {
                return journal.quarantine("invalid journal count");
            }
            Object rawList = yaml.get("blocks");
            if (!(rawList instanceof List<?> list) || list.size() != yaml.getInt("count")) {
                return journal.quarantine("journal count does not match complete block list");
            }
            List<String> encoded = new ArrayList<>(list.size());
            Map<String, Entry> parsed = new LinkedHashMap<>();
            for (Object item : list) {
                if (!(item instanceof String raw)) return journal.quarantine("non-string block entry");
                Entry entry = parse(raw);
                if (parsed.putIfAbsent(entry.key(), entry) != null) {
                    return journal.quarantine("duplicate world-coordinate entry");
                }
                encoded.add(raw);
            }
            String savedChecksum = yaml.getString("sha256", "");
            if (!MessageDigest.isEqual(checksum(encoded).getBytes(StandardCharsets.US_ASCII),
                    savedChecksum.getBytes(StandardCharsets.US_ASCII))) {
                return journal.quarantine("journal checksum mismatch");
            }
            journal.entries.putAll(parsed);
            return journal;
        } catch (Exception failure) {
            return journal.quarantine("journal parse failed: " + failure.getClass().getSimpleName());
        }
    }

    private static Entry parse(String raw) throws IOException {
        String[] parts = raw.split(";", 6);
        if (parts.length != 6 || !parts[0].matches("[A-Za-z0-9._ -]{1,64}") || parts[5].isBlank()) {
            throw new IOException("malformed entry");
        }
        try {
            UUID worldId = UUID.fromString(parts[1]);
            int x = Integer.parseInt(parts[2]);
            int y = Integer.parseInt(parts[3]);
            int z = Integer.parseInt(parts[4]);
            if (Math.abs((long) x) > 29_999_984L || Math.abs((long) z) > 29_999_984L) {
                throw new IOException("horizontal coordinate exceeds world border range");
            }
            new BlockPos(x, y, z);
            return new Entry(parts[0], worldId, x, y, z, parts[5]);
        } catch (IllegalArgumentException failure) {
            throw new IOException("invalid block entry", failure);
        }
    }

    private BlockJournal quarantine(String reason) {
        untrustedEvidence = true;
        quarantineReason = reason;
        logger.severe("[journal] QUARANTINED " + file.getName() + ": " + reason + "; no blocks will be changed.");
        return this;
    }

    /** Full preflight followed by idempotent restore and persisted journal retirement. */
    public CleanupResult restoreVerified() {
        if (untrustedEvidence) return CleanupResult.unknown("quarantined journal: " + quarantineReason());
        if (entries.isEmpty()) return CleanupResult.complete("no journaled blocks");
        record RestoreTarget(Entry entry, World world, BlockData data, Block block) { }
        List<RestoreTarget> targets = new ArrayList<>(entries.size());
        try {
            // Preflight every target and every block-data string before the first block write.
            for (Entry entry : entries.values()) {
                World world = Bukkit.getWorld(entry.world());
                if (world == null || !world.getUID().equals(entry.worldId())) {
                    return CleanupResult.unknown("world identity unavailable or mismatched for " + entry.world());
                }
                if (entry.y() < world.getMinHeight() || entry.y() >= world.getMaxHeight()) {
                    return CleanupResult.failed("out-of-range Y in journal");
                }
                BlockData data = Bukkit.createBlockData(entry.data());
                int cx = entry.x() >> 4;
                int cz = entry.z() >> 4;
                if (!world.isChunkLoaded(cx, cz) && !world.loadChunk(cx, cz, false)) {
                    return CleanupResult.unknown("could not load target chunk");
                }
                Block block = world.getBlockAt(entry.x(), entry.y(), entry.z());
                targets.add(new RestoreTarget(entry, world, data, block));
            }
        } catch (Throwable failure) {
            return CleanupResult.failed("restore preflight failed: " + failure.getClass().getSimpleName());
        }

        try {
            for (RestoreTarget target : targets) {
                if (!target.world().getUID().equals(target.entry().worldId())) {
                    return CleanupResult.unknown("world identity changed after preflight");
                }
                target.block().setBlockData(target.data(), false);
                if (!target.block().getBlockData().getAsString().equals(target.data().getAsString())) {
                    return CleanupResult.failed("block state verification failed after restore");
                }
            }
        } catch (Throwable failure) {
            return CleanupResult.unknown("partial restore; original journal retained: "
                    + failure.getClass().getSimpleName());
        }

        Map<String, Entry> preserved = new LinkedHashMap<>(entries);
        entries.clear();
        dirty = true;
        if (!saveVerified()) {
            entries.putAll(preserved);
            dirty = true;
            return CleanupResult.unknown("blocks restored but journal retirement durability is uncertain");
        }
        return CleanupResult.complete("restored and verified " + targets.size() + " blocks");
    }

    /** Legacy adapter: negative means no verified completion. */
    public int restore() {
        CleanupResult result = restoreVerified();
        if (!result.isComplete()) return -1;
        String detail = result.detail();
        if (detail.startsWith("restored and verified ")) {
            String count = detail.substring("restored and verified ".length(), detail.indexOf(" blocks"));
            return Integer.parseInt(count);
        }
        return 0;
    }

    public void clear() {
        if (untrustedEvidence) throw new IllegalStateException("cannot clear quarantined journal evidence");
        entries.clear();
        dirty = true;
    }

    private static String checksum(List<String> entries) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String entry : entries) {
                digest.update(entry.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) '\n');
            }
            return java.util.HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }
}
