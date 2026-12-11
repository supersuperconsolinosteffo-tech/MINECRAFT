package dev.maceroulette.game;

import dev.maceroulette.network.domain.CleanupResult;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Objects;
import java.util.Properties;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.generator.ChunkGenerator;

/** Cold lifecycle for isolated, plugin-owned worlds. Ambiguous markers/paths are never reused. */
public final class ManagedMatchWorlds {
    private static final String PREFIX = "mr_match_";
    private final Path worldContainer;
    private final Path markerDirectory;
    private final org.bukkit.plugin.Plugin plugin;
    private final Logger logger;

    public record OwnedWorld(int numericId, long generation, String name, UUID worldId, World world,
            Path markerPath) { }

    public ManagedMatchWorlds(org.bukkit.plugin.Plugin plugin, Path markerDirectory, Logger logger) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.worldContainer = plugin.getServer().getWorldContainer().toPath().toAbsolutePath().normalize();
        this.markerDirectory = Objects.requireNonNull(markerDirectory, "markerDirectory").toAbsolutePath().normalize();
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /** Creates an empty-world candidate and durably records CREATING before touching the world folder. */
    public OwnedWorld create(int id, long generation) throws IOException {
        requireMainThread();
        if (id < 1 || generation < 1) throw new IllegalArgumentException("positive identity required");
        String name = PREFIX + id + "_" + generation;
        Path worldPath = managedWorldPath(name);
        Path marker = markerDirectory.resolve(name + ".properties");
        Files.createDirectories(markerDirectory);
        if (Files.exists(marker, LinkOption.NOFOLLOW_LINKS) || Bukkit.getWorld(name) != null
                || Files.exists(worldPath, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("world identity/path already exists; refusing reuse: " + name);
        }
        writeMarker(marker, id, generation, name, null, "CREATING");
        World created;
        try {
            created = new WorldCreator(name).environment(World.Environment.NORMAL)
                    .generator(new VoidGenerator()).createWorld();
        } catch (RuntimeException failure) {
            logger.log(Level.SEVERE, "[world] creation outcome uncertain for " + name, failure);
            throw new IOException("world creation uncertain; marker retained for quarantine", failure);
        }
        if (created == null) throw new IOException("Paper did not create world; CREATING marker retained");
        UUID uuid = created.getUID();
        writeMarker(marker, id, generation, name, uuid, "PREPARING");
        return new OwnedWorld(id, generation, name, uuid, created, marker);
    }

    /** Publishes the world as allocation-ready only after caller prepared and verified its runtime/lobby. */
    public OwnedWorld markReady(OwnedWorld owned) throws IOException {
        requireOwned(owned);
        writeMarker(owned.markerPath(), owned.numericId(), owned.generation(), owned.name(), owned.worldId(), "READY");
        return owned;
    }

    /** Verifies ownership, unloads, deletes, and retires its marker. No partial cleanup reports success. */
    public CleanupResult destroy(OwnedWorld owned) {
        try {
            requireMainThread();
            requireOwned(owned);
            if (!owned.world().getPlayers().isEmpty()) return CleanupResult.failed("world still contains players");
            writeMarker(owned.markerPath(), owned.numericId(), owned.generation(), owned.name(),
                    owned.worldId(), "DESTROYING");
            if (!Bukkit.unloadWorld(owned.world(), false)) return CleanupResult.unknown("Paper refused world unload");
            if (Bukkit.getWorld(owned.name()) != null) return CleanupResult.unknown("world remains loaded after unload");
            Path path = managedWorldPath(owned.name());
            if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(path)
                    || !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                return CleanupResult.unknown("owned world directory missing or not a real directory");
            }
            deleteTreeNoLinks(path);
            if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return CleanupResult.unknown("world directory remains after deletion");
            Files.delete(owned.markerPath());
            forceDirectory(markerDirectory);
            return CleanupResult.complete("world unloaded and owned directory removed");
        } catch (Exception failure) {
            logger.log(Level.SEVERE, "[world] cleanup outcome uncertain; preserving marker where possible", failure);
            return CleanupResult.unknown(failure.getClass().getSimpleName() + ": " + failure.getMessage());
        }
    }

    /** Existing markers require explicit restart reconciliation; they are never treated as a warm pool. */
    public boolean hasUnresolvedMarkers() throws IOException {
        Files.createDirectories(markerDirectory);
        try (var stream = Files.list(markerDirectory)) {
            return stream.anyMatch(path -> path.getFileName().toString().endsWith(".properties"));
        }
    }

    private void requireOwned(OwnedWorld owned) throws IOException {
        if (owned == null || !owned.name().matches("mr_match_[1-9][0-9]*_[1-9][0-9]*")
                || !owned.name().equals(PREFIX + owned.numericId() + "_" + owned.generation())) {
            throw new IOException("invalid owned-world handle");
        }
        Path expectedMarker = markerDirectory.resolve(owned.name() + ".properties").normalize();
        if (!expectedMarker.getParent().equals(markerDirectory) || !expectedMarker.equals(owned.markerPath())) {
            throw new IOException("owner marker path is outside managed metadata root");
        }
        Properties marker = readMarker(expectedMarker);
        if (!marker.getProperty("id", "").equals(Integer.toString(owned.numericId()))
                || !marker.getProperty("generation", "").equals(Long.toString(owned.generation()))
                || !marker.getProperty("name", "").equals(owned.name())
                || !marker.getProperty("world-uuid", "").equals(owned.worldId().toString())) {
            throw new IOException("world owner marker identity mismatch");
        }
        World loaded = Bukkit.getWorld(owned.name());
        if (loaded == null || !loaded.getUID().equals(owned.worldId()) || loaded != owned.world()) {
            throw new IOException("world UUID or loaded object mismatch");
        }
        managedWorldPath(owned.name());
    }

    private Path managedWorldPath(String worldName) throws IOException {
        if (!worldName.matches("mr_match_[1-9][0-9]*_[1-9][0-9]*")) throw new IOException("invalid generated world name");
        Path resolved = worldContainer.resolve(worldName).normalize();
        if (!resolved.getParent().equals(worldContainer) || Files.isSymbolicLink(resolved)) {
            throw new IOException("world path escapes or links outside managed container");
        }
        return resolved;
    }

    private static Properties readMarker(Path marker) throws IOException {
        if (Files.isSymbolicLink(marker) || !Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("owner marker missing or unsafe");
        }
        Properties properties = new Properties();
        try (var input = Files.newInputStream(marker, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            properties.load(input);
        }
        return properties;
    }

    private static void writeMarker(Path marker, int id, long generation, String name, UUID uuid, String state)
            throws IOException {
        Files.createDirectories(marker.getParent());
        if (Files.isSymbolicLink(marker)) throw new IOException("owner marker is a symlink");
        Properties properties = new Properties();
        properties.setProperty("schema", "1");
        properties.setProperty("id", Integer.toString(id));
        properties.setProperty("generation", Long.toString(generation));
        properties.setProperty("name", name);
        properties.setProperty("state", state);
        if (uuid != null) properties.setProperty("world-uuid", uuid.toString());
        Path temp = Files.createTempFile(marker.getParent(), ".world-owner-", ".tmp");
        boolean moved = false;
        try {
            try (OutputStream output = Files.newOutputStream(temp, StandardOpenOption.WRITE,
                    StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS)) {
                properties.store(output, "Mace Roulette managed world ownership");
            }
            try (var channel = java.nio.channels.FileChannel.open(temp, StandardOpenOption.WRITE,
                    LinkOption.NOFOLLOW_LINKS)) { channel.force(true); }
            Files.move(temp, marker, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            moved = true;
            forceDirectory(marker.getParent());
        } finally {
            if (!moved) Files.deleteIfExists(temp);
        }
    }

    private static void forceDirectory(Path directory) throws IOException {
        try (var channel = java.nio.channels.FileChannel.open(directory, StandardOpenOption.READ)) {
            channel.force(true);
        } catch (UnsupportedOperationException unsupported) {
            throw new IOException("filesystem cannot flush ownership directory", unsupported);
        }
    }

    private static void deleteTreeNoLinks(Path root) throws IOException {
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                if (Files.isSymbolicLink(dir)) throw new IOException("symlink found in managed world tree");
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (Files.isSymbolicLink(file)) throw new IOException("symlink found in managed world tree");
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult postVisitDirectory(Path dir, IOException failure) throws IOException {
                if (failure != null) throw failure;
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private void requireMainThread() {
        if (!Bukkit.isPrimaryThread()) throw new IllegalStateException("world lifecycle must run on the Paper main thread");
    }

    private static final class VoidGenerator extends ChunkGenerator {
        @Override
        public ChunkData generateChunkData(World world, java.util.Random random, int x, int z, BiomeGrid biomes) {
            return createChunkData(world);
        }
    }
}
