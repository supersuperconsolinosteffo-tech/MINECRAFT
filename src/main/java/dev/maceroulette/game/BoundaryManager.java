package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.BarrierGeometry;
import dev.maceroulette.core.BlockPos;
import dev.maceroulette.core.ConfigModel;
import java.io.File;
import java.util.List;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;

/** Per-arena journaled barriers for the waiting pad and active spectator cube. */
public final class BoundaryManager {
    private final MaceRoulettePlugin plugin;
    private final int instanceId;
    private final Logger logger;
    private BlockJournal waitingJournal;
    private BlockJournal spectatorJournal;
    private boolean waitingInstalled;
    private boolean spectatorInstalled;

    public BoundaryManager(MaceRoulettePlugin plugin, int instanceId) {
        this.plugin = plugin;
        this.instanceId = instanceId;
        this.logger = plugin.getLogger();
    }

    private File journalFile(String type) {
        return new File(plugin.getDataFolder(), type + "-barrier-journal-match-" + instanceId + ".yml");
    }

    /** Recovers either temporary boundary after an unclean stop before arenas are made selectable. */
    public void prepare() {
        waitingJournal = BlockJournal.load(journalFile("waiting"), logger);
        spectatorJournal = BlockJournal.load(journalFile("spectator"), logger);
        if (!waitingJournal.isEmpty()) restoreWaitingBarrier();
        if (!spectatorJournal.isEmpty()) restoreSpectatorBoundary();
        waitingInstalled = false;
        spectatorInstalled = false;
    }

    public boolean isWaitingInstalled() {
        return waitingInstalled && waitingJournal != null && !waitingJournal.isEmpty();
    }
    public boolean isSpectatorInstalled() {
        return spectatorInstalled && spectatorJournal != null && !spectatorJournal.isEmpty();
    }

    /** Four-block-high perimeter around a generated waiting area; only air is eligible for change. */
    public boolean installWaitingBarrier() {
        if (waitingInstalled) return true;
        if (waitingJournal == null) prepare();
        if (!waitingJournal.isEmpty()) return false;
        ConfigModel cfg = plugin.config();
        World world = Bukkit.getWorld(cfg.lobbyWorld);
        if (world == null) return false;
        int halfWidth = cfg.buildCentralLobby ? 12 : 3;
        List<BlockPos> positions = BarrierGeometry.waitingWalls(cfg.lobbyX,
                (int) Math.floor(cfg.lobbyY), cfg.lobbyZ, halfWidth);
        if (!preflight(world, positions, true)) {
            logger.warning("[barrier] Waiting barrier for slot #" + instanceId
                    + " was not placed: its four-block wall cells must be loaded air.");
            return false;
        }
        if (!install(world, positions, waitingJournal)) return false;
        waitingInstalled = true;
        return true;
    }

    /** Preflight only; no block is changed and no journal is created. */
    public boolean canInstallSpectatorBoundary() {
        ConfigModel cfg = plugin.config();
        World world = Bukkit.getWorld(cfg.arenaWorld);
        return world != null && preflight(world,
                BarrierGeometry.spectatorCube(cfg.centerX, cfg.centerY, cfg.centerZ), false);
    }

    /** Exact 50 x 50 x 50 six-face boundary, journaled independently for this instance. */
    public boolean installSpectatorBoundary() {
        if (spectatorJournal == null) prepare();
        if (!spectatorJournal.isEmpty()) return false;
        ConfigModel cfg = plugin.config();
        World world = Bukkit.getWorld(cfg.arenaWorld);
        if (world == null) return false;
        List<BlockPos> positions = BarrierGeometry.spectatorCube(cfg.centerX, cfg.centerY, cfg.centerZ);
        if (!preflight(world, positions, false)) {
            logger.warning("[barrier] Spectator boundary for slot #" + instanceId
                    + " was not placed: boundary chunks must be loaded and no wall may cross a tile entity.");
            return false;
        }
        if (!install(world, positions, spectatorJournal)) return false;
        spectatorInstalled = true;
        return true;
    }

    private boolean preflight(World world, List<BlockPos> positions, boolean requireAir) {
        int minY = world.getMinHeight();
        int maxY = world.getMaxHeight();
        for (BlockPos position : positions) {
            if (position.y() < minY || position.y() >= maxY) return false;
            int chunkX = position.x() >> 4;
            int chunkZ = position.z() >> 4;
            if (!world.isChunkLoaded(chunkX, chunkZ) && !world.loadChunk(chunkX, chunkZ, false)) return false;
            Block block = world.getBlockAt(position.x(), position.y(), position.z());
            if (block.getState() instanceof TileState) return false;
            if (requireAir && !block.getType().isAir()) return false;
        }
        return true;
    }

    private boolean install(World world, List<BlockPos> positions, BlockJournal journal) {
        for (BlockPos position : positions) journal.record(world.getBlockAt(position.x(), position.y(), position.z()));
        if (!journal.saveDurably()) {
            journal.clear();
            journal.save();
            return false;
        }
        try {
            for (BlockPos position : positions) {
                world.getBlockAt(position.x(), position.y(), position.z()).setType(Material.BARRIER, false);
            }
            return true;
        } catch (Throwable failure) {
            logger.log(java.util.logging.Level.SEVERE,
                    "[barrier] Could not install boundary for slot #" + instanceId + "; restoring its journal.", failure);
            journal.restore();
            journal.save();
            return false;
        }
    }

    public boolean restoreWaitingBarrier() {
        if (waitingJournal == null) waitingJournal = BlockJournal.load(journalFile("waiting"), logger);
        if (!waitingJournal.isEmpty()) waitingJournal.restore();
        boolean persisted = waitingJournal.saveDurably();
        waitingInstalled = !waitingJournal.isEmpty() || !persisted;
        return !waitingInstalled;
    }

    public boolean restoreSpectatorBoundary() {
        if (spectatorJournal == null) spectatorJournal = BlockJournal.load(journalFile("spectator"), logger);
        if (!spectatorJournal.isEmpty()) spectatorJournal.restore();
        boolean persisted = spectatorJournal.saveDurably();
        spectatorInstalled = !spectatorJournal.isEmpty() || !persisted;
        return !spectatorInstalled;
    }

    public boolean restoreAll() {
        boolean spectatorOk = restoreSpectatorBoundary();
        boolean waitingOk = restoreWaitingBarrier();
        return spectatorOk && waitingOk;
    }
}
