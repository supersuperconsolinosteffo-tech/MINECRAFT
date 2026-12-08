package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.ArenaPlan;
import dev.maceroulette.core.BlockPos;
import dev.maceroulette.core.BlockRole;
import dev.maceroulette.core.CircleGeometry;
import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.core.PlannedBlock;
import dev.maceroulette.core.SpawnPoint;
import dev.maceroulette.core.Vec2;
import java.io.File;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.UUID;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;

/**
 * Owns the physical arena: generation, shrinking, restoration and the geometric queries the
 * rest of the game needs (spawn points, bounds, "is this inside the arena").
 */
public final class ArenaManager {

    private final MaceRoulettePlugin plugin;
    private final Map<BlockRole, BlockData> roleData = new EnumMap<>(BlockRole.class);
    private BlockJournal journal;
    private boolean built;
    private double currentRadius;
    private boolean recoveryReady;

    public ArenaManager(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
    }

    private ConfigModel config() {
        return plugin.config();
    }

    public boolean prepare() {
        buildPalette();
        File file = new File(plugin.getDataFolder(), "arena-journal.yml");
        journal = BlockJournal.load(file, plugin.getLogger());
        if (!journal.isEmpty()) {
            plugin.getLogger().warning("[arena] Found unretired journal evidence - performing full preflight recovery.");
            dev.maceroulette.network.domain.CleanupResult result = journal.restoreVerified();
            if (!result.isComplete()) {
                recoveryReady = false;
                plugin.getLogger().severe("[arena] Recovery did not complete (" + result.status()
                        + "): " + result.detail() + ". Matchmaking is disabled; preserve the journal.");
                return false;
            }
            plugin.getLogger().info("[arena] Recovery completed: " + result.detail());
        }
        built = false;
        currentRadius = 0;
        recoveryReady = true;
        return true;
    }

    public boolean recoveryReady() {
        return recoveryReady && journal != null && !journal.isQuarantined();
    }

    private void buildPalette() {
        roleData.clear();
        ConfigModel cfg = config();
        put(BlockRole.FLOOR_PRIMARY, cfg.matPrimary, Material.QUARTZ_BLOCK);
        put(BlockRole.FLOOR_SECONDARY, cfg.matSecondary, Material.SMOOTH_QUARTZ);
        put(BlockRole.RING_MARKER, cfg.matRing, Material.LIGHT_BLUE_CONCRETE);
        put(BlockRole.CENTER_INLAY, cfg.matCenter, Material.AMETHYST_BLOCK);
        put(BlockRole.CENTER_CORE, cfg.matCore, Material.SEA_LANTERN);
        put(BlockRole.RIM, cfg.matRim, Material.POLISHED_BLACKSTONE);
        put(BlockRole.UNDERSIDE, cfg.matUnderside, Material.SMOOTH_STONE);
    }

    private void put(BlockRole role, String name, Material fallback) {
        Material material = Material.matchMaterial(name == null ? "" : name);
        if (material == null) {
            plugin.getLogger().warning("[arena] Unknown material '" + name + "' for " + role
                    + " - using " + fallback);
            material = fallback;
        }
        if (!material.isBlock()) {
            plugin.getLogger().warning("[arena] Material " + material + " for " + role
                    + " is not a block - using " + fallback);
            material = fallback;
        }
        roleData.put(role, material.createBlockData());
    }

    public World world() {
        String name = config().arenaWorld;
        World world = Bukkit.getWorld(name);
        if (world == null) {
            plugin.getLogger().severe("[arena] World '" + name + "' is not loaded!");
        }
        return world;
    }

    public Vec2 center() {
        return config().center();
    }

    public int floorY() {
        return (int) Math.floor(config().centerY);
    }

    public Location centerLocation() {
        return new Location(world(), config().centerX, floorY() + 1.0, config().centerZ, 0.0f, 0.0f);
    }

    /** Location of the decorative mace floating above the exact center. */
    public Location displayLocation() {
        return new Location(world(), config().centerX, floorY() + 2.6, config().centerZ, 0.0f, 0.0f);
    }

    /** Safe observation point above the arena used for eliminated players. */
    public Location spectatorLocation() {
        World world = world();
        if (world == null) {
            return null;
        }
        return new Location(world, config().centerX, floorY() + 12.0, config().centerZ, 0.0f, 60.0f);
    }

    public boolean isBuilt() {
        return built;
    }

    public double currentRadius() {
        return built ? currentRadius : config().startingRadius;
    }

    /** Builds (or rebuilds) the platform at the given radius. */
    public boolean build(double radius) {
        World world = world();
        if (world == null || !recoveryReady()) {
            return false;
        }
        buildPalette();
        if (journal == null) {
            journal = BlockJournal.load(new File(plugin.getDataFolder(), "arena-journal.yml"), plugin.getLogger());
        }
        if (journal.isQuarantined()) return false;
        ConfigModel cfg = config();
        int floorY = floorY();
        List<PlannedBlock> platform = ArenaPlan.buildPlatform(cfg.centerX, cfg.centerZ, radius, floorY,
                cfg.ringEvery, cfg.floorThickness);
        try {
            for (PlannedBlock planned : platform) {
                journal.record(world.getBlockAt(planned.pos().x(), planned.pos().y(), planned.pos().z()));
            }
            recordAbove(world, cfg, radius, floorY);
        } catch (RuntimeException unsafe) {
            plugin.getLogger().severe("[arena] Preflight refused to mutate the arena: " + unsafe.getMessage());
            return false;
        }
        if (!journal.saveVerified()) {
            recoveryReady = false;
            plugin.getLogger().severe("[arena] Preimage journal was not durable; refusing arena mutation.");
            return false;
        }
        for (PlannedBlock planned : platform) {
            Block block = world.getBlockAt(planned.pos().x(), planned.pos().y(), planned.pos().z());
            BlockData data = roleData.get(planned.role());
            if (data != null && !block.getBlockData().matches(data)) {
                block.setBlockData(data, false);
            }
        }
        clearAbove(world, cfg, radius, floorY);
        built = true;
        currentRadius = radius;
        plugin.getLogger().info("[arena] Built circular arena (radius " + radius + ", "
                + platform.size() + " blocks) at " + cfg.centerX + "," + floorY + "," + cfg.centerZ);
        return true;
    }

    private void recordAbove(World world, ConfigModel cfg, double radius, int floorY) {
        int height = cfg.clearAboveHeight;
        if (height <= 0) return;
        int minX = (int) Math.floor(cfg.centerX - radius);
        int maxX = (int) Math.ceil(cfg.centerX + radius);
        int minZ = (int) Math.floor(cfg.centerZ - radius);
        int maxZ = (int) Math.ceil(cfg.centerZ + radius);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (!CircleGeometry.inside(x + 0.5, z + 0.5, cfg.centerX, cfg.centerZ, radius)) continue;
                for (int y = floorY + 1; y <= floorY + height; y++) {
                    Block block = world.getBlockAt(x, y, z);
                    if (!block.getType().isAir()) journal.record(block);
                }
            }
        }
    }

    private void clearAbove(World world, ConfigModel cfg, double radius, int floorY) {
        int height = cfg.clearAboveHeight;
        if (height <= 0) return;
        int minX = (int) Math.floor(cfg.centerX - radius);
        int maxX = (int) Math.ceil(cfg.centerX + radius);
        int minZ = (int) Math.floor(cfg.centerZ - radius);
        int maxZ = (int) Math.ceil(cfg.centerZ + radius);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (!CircleGeometry.inside(x + 0.5, z + 0.5, cfg.centerX, cfg.centerZ, radius)) continue;
                for (int y = floorY + 1; y <= floorY + height; y++) {
                    Block block = world.getBlockAt(x, y, z);
                    if (!block.getType().isAir()) block.setBlockData(Material.AIR.createBlockData(), false);
                }
            }
        }
    }

    /** Shrinks the arena, removing only the annulus between the old and the new radius. */
    public boolean shrink(double newRadius) {
        World world = world();
        if (world == null || !built) {
            return false;
        }
        ConfigModel cfg = config();
        double effective = Math.max(cfg.minRadius, Math.min(newRadius, currentRadius));
        if (effective >= currentRadius - 1.0E-4) {
            return false;
        }
        if (!recoveryReady() || journal == null || journal.isQuarantined()) return false;
        List<BlockPos> removal = ArenaPlan.shrinkRemoval(cfg.centerX, cfg.centerZ, currentRadius,
                effective, floorY(), cfg.floorThickness);
        List<PlannedBlock> rim = ArenaPlan.rimRing(cfg.centerX, cfg.centerZ, effective, floorY());
        try {
            for (BlockPos pos : removal) journal.record(world.getBlockAt(pos.x(), pos.y(), pos.z()));
            for (PlannedBlock planned : rim) {
                journal.record(world.getBlockAt(planned.pos().x(), planned.pos().y(), planned.pos().z()));
            }
        } catch (RuntimeException unsafe) {
            plugin.getLogger().severe("[arena] Shrink preflight refused: " + unsafe.getMessage());
            recoveryReady = false;
            return false;
        }
        if (!journal.saveVerified()) {
            plugin.getLogger().severe("[arena] Shrink preimage was not durable; refusing block changes.");
            recoveryReady = false;
            return false;
        }
        for (BlockPos pos : removal) {
            Block block = world.getBlockAt(pos.x(), pos.y(), pos.z());
            if (!block.getType().isAir()) block.setBlockData(Material.AIR.createBlockData(), false);
        }
        // Redraw the rim so the new edge is clearly readable.
        for (PlannedBlock planned : rim) {
            Block block = world.getBlockAt(planned.pos().x(), planned.pos().y(), planned.pos().z());
            BlockData data = roleData.get(BlockRole.RIM);
            if (data != null) block.setBlockData(data, false);
        }
        currentRadius = effective;
        plugin.getLogger().info("[arena] Shrunk to radius " + effective + " (" + removal.size()
                + " blocks removed)");
        return true;
    }

    /** Number of blocks that the next shrink would remove (used for diagnostics). */
    public int plannedRemovalSize(double newRadius) {
        ConfigModel cfg = config();
        return ArenaPlan.shrinkRemoval(cfg.centerX, cfg.centerZ, currentRadius, newRadius,
                floorY(), cfg.floorThickness).size();
    }

    /** Restores the world to exactly the state before the arena was generated. */
    public boolean restore() {
        if (journal == null) {
            journal = BlockJournal.load(new File(plugin.getDataFolder(), "arena-journal.yml"), plugin.getLogger());
        }
        if (journal.isEmpty()) {
            built = false;
            currentRadius = 0;
            return true;
        }
        dev.maceroulette.network.domain.CleanupResult result = journal.restoreVerified();
        if (!result.isComplete()) {
            recoveryReady = false;
            plugin.getLogger().severe("[arena] Cleanup not complete (" + result.status() + "): "
                    + result.detail() + "; instance must remain quarantined.");
            return false;
        }
        built = false;
        currentRadius = 0;
        recoveryReady = true;
        plugin.getLogger().info("[arena] Cleanup complete: " + result.detail());
        return true;
    }

    // ------------------------------------------------------------------ queries

    public boolean isInsideArena(Location location) {
        if (location == null || location.getWorld() == null) {
            return false;
        }
        if (!location.getWorld().getName().equalsIgnoreCase(config().arenaWorld)) {
            return false;
        }
        return CircleGeometry.inside(location.getX(), location.getZ(), config().centerX, config().centerZ,
                currentRadius + 0.75);
    }

    /** True when the given location is inside the arena footprint but above/below the platform. */
    public boolean isInsideArenaColumns(Location location) {
        if (location == null || location.getWorld() == null) {
            return false;
        }
        if (!location.getWorld().getName().equalsIgnoreCase(config().arenaWorld)) {
            return false;
        }
        if (Math.abs(location.getY() - floorY()) > 40) {
            return false;
        }
        return CircleGeometry.inside(location.getX(), location.getZ(), config().centerX, config().centerZ,
                currentRadius + 6.0);
    }

    public boolean isBelowVoidThreshold(Location location) {
        return location.getY() < floorY() - 8.0;
    }

    /** Evenly distributed spawn locations for {@code count} players. */
    public List<Location> spawnLocations(int count, double radiusForRound) {
        ConfigModel cfg = config();
        double spawnRadius = cfg.spawnRadiusFor(radiusForRound);
        List<SpawnPoint> points = CircleGeometry.spawnLayout(count, cfg.center(), spawnRadius);
        List<Location> out = new ArrayList<>(points.size());
        World world = world();
        for (SpawnPoint point : points) {
            out.add(new Location(world, point.x(), floorY() + 1.0, point.z(), point.yaw(), 0.0f));
        }
        return out;
    }

    /**
     * A randomised round formation, converted to world locations.
     *
     * <p>Same slot geometry as {@link #spawnLocations(int, double)} (the tested 2N alternating
     * ring), but the ring is rotated by a fresh random angle and the given players are shuffled
     * over the player slots, so no two rounds look alike.</p>
     *
     * @param playerIds the living players, in any order
     * @param radiusForRound the round's arena radius
     * @param random the randomness source (seeded in tests)
     */
    public CircleGeometry.Formation formation(List<UUID> playerIds, double radiusForRound,
                                              java.util.Random random) {
        ConfigModel cfg = config();
        double spawnRadius = cfg.spawnRadiusFor(radiusForRound);
        return CircleGeometry.formation(playerIds.size(), cfg.center(), spawnRadius, playerIds,
                random);
    }

    /** The world location of one slot of a formation. */
    public Location locationOf(CircleGeometry.Formation formation, int slotIndex) {
        SpawnPoint point = formation.slots().get(slotIndex);
        return new Location(world(), point.x(), floorY() + 1.0, point.z(), point.yaw(), 0.0f);
    }

    /** The world location of {@code player} in this formation, or {@code null}. */
    public Location locationOf(CircleGeometry.Formation formation, UUID player) {
        int index = formation.playerOrder().indexOf(player);
        return index < 0 ? null : locationOf(formation, index);
    }

    /** Mirror location (horizontal reflection through the arena center). */
    public Location mirrorOf(Location location) {
        Vec2 mirrored = CircleGeometry.mirror(new Vec2(location.getX(), location.getZ()), center());
        Location out = location.clone();
        out.setX(mirrored.x());
        out.setZ(mirrored.z());
        out.setYaw(CircleGeometry.mirrorYaw(location.getYaw()));
        out.setPitch(CircleGeometry.mirrorPitch(location.getPitch()));
        return out;
    }

    /** Keeps a player inside the playable area after a shrink. */
    public Location clampInsideArena(Location location, double margin) {
        Vec2 clamped = CircleGeometry.clampInside(new Vec2(location.getX(), location.getZ()), center(),
                Math.max(1.0, currentRadius - 0.2), margin);
        Location out = location.clone();
        out.setX(clamped.x());
        out.setZ(clamped.z());
        return out;
    }
}
