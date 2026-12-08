package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.CircleGeometry;
import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.core.Vec2;
import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Rotatable;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

/**
 * Builds and manages the public lobby: a small plaza with instruction signs and a safe spawn,
 * placed at the configurable lobby coordinates.
 */
public final class LobbyManager {

    private static final int LOBBY_RADIUS = 11;

    private final MaceRoulettePlugin plugin;
    private final Logger logger;
    private BlockJournal journal;
    private boolean built;

    public LobbyManager(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
    }

    private ConfigModel config() {
        return plugin.config();
    }

    public boolean prepare() {
        journal = BlockJournal.load(new File(plugin.getDataFolder(), "lobby-journal.yml"), logger);
        if (!journal.isEmpty()) {
            dev.maceroulette.network.domain.CleanupResult recovered = journal.restoreVerified();
            if (!recovered.isComplete()) {
                logger.severe("[lobby] Recovery failed closed (" + recovered.status() + "): "
                        + recovered.detail() + "; journal retained and lobby disabled.");
                built = false;
                return false;
            }
            built = false;
            File flag = new File(plugin.getDataFolder(), "lobby-built.flag");
            if (flag.exists() && !flag.delete()) logger.warning("[lobby] Could not retire stale built flag after recovery.");
            return true;
        }
        if (journal.isQuarantined()) return false;
        built = flagMatchesConfig();
        return true;
    }

    /**
     * The generated flag stores where the lobby was built; a moved lobby - or a world that was
     * deleted/reset while the flag survived - is treated as missing and rebuilt.
     */
    private boolean flagMatchesConfig() {
        File flag = new File(plugin.getDataFolder(), "lobby-built.flag");
        if (!flag.isFile()) {
            return false;
        }
        YamlConfiguration marker = YamlConfiguration.loadConfiguration(flag);
        ConfigModel cfg = config();
        boolean samePlace = cfg.lobbyWorld.equals(marker.getString("world"))
                && Math.abs(cfg.lobbyX - marker.getDouble("x")) < 0.51
                && Math.abs(cfg.lobbyY - marker.getDouble("y")) < 0.51
                && Math.abs(cfg.lobbyZ - marker.getDouble("z")) < 0.51;
        if (!samePlace) {
            return false;
        }
        World world = Bukkit.getWorld(cfg.lobbyWorld);
        if (world == null) {
            return false;
        }
        // The plaza centre is a light block: if it is air, the world no longer contains our lobby
        // (fresh world, restored backup, ...) and generating it again is the safe choice.
        Block centreBlock = world.getBlockAt((int) Math.floor(cfg.lobbyX),
                (int) Math.floor(cfg.lobbyY) - 1, (int) Math.floor(cfg.lobbyZ));
        if (centreBlock.getType().isAir()) {
            logger.warning("[lobby] The generated lobby is missing from the world - it will be rebuilt "
                    + "by /maceroulette setup (and the world spawn re-pointed).");
            return false;
        }
        return true;
    }

    /** True when the plaza exists in the world right now (used before teleporting players). */
    public boolean isUsable() {
        return built || flagMatchesConfig();
    }

    public World world() {
        World world = Bukkit.getWorld(config().lobbyWorld);
        if (world == null) {
            logger.severe("[lobby] World '" + config().lobbyWorld + "' is not loaded!");
        }
        return world;
    }

    public Location lobbyLocation() {
        ConfigModel cfg = config();
        return new Location(world(), cfg.lobbyX, cfg.lobbyY, cfg.lobbyZ, cfg.lobbyYaw, cfg.lobbyPitch);
    }

    public boolean isBuilt() {
        return built;
    }

    public void teleport(Player player) {
        Location location = lobbyLocation();
        if (location == null || location.getWorld() == null) {
            plugin.ui().send(player, "error.no-world", "world", config().lobbyWorld);
            return;
        }
        if (!isUsable()) {
            // Never drop a player into a lobby that is not actually there.
            plugin.getLogger().warning("[lobby] Lobby is not generated - keeping the player's own "
                    + "position instead of teleporting into empty air.");
            return;
        }
        player.teleport(location);
    }

    /** Generates the lobby plaza. Safe to call repeatedly (idempotent per position). */
    public boolean build() {
        World world = world();
        if (world == null) {
            return false;
        }
        if (built) {
            return true;
        }
        if (journal == null) {
            journal = BlockJournal.load(new File(plugin.getDataFolder(), "lobby-journal.yml"), logger);
        }
        if (journal.isQuarantined()) {
            logger.severe("[lobby] Refusing build while journal evidence is quarantined.");
            return false;
        }
        ConfigModel cfg = config();
        int y = (int) Math.floor(cfg.lobbyY) - 1;
        Vec2 center = new Vec2(cfg.lobbyX, cfg.lobbyZ);
        BlockData floorA = data(Material.QUARTZ_BLOCK);
        BlockData floorB = data(Material.SMOOTH_QUARTZ);
        BlockData rim = data(Material.POLISHED_BLACKSTONE);
        BlockData light = data(Material.SEA_LANTERN);
        BlockData pillar = data(Material.QUARTZ_PILLAR);
        BlockData air = Material.AIR.createBlockData();

        int minX = (int) Math.floor(center.x() - LOBBY_RADIUS - 1);
        int maxX = (int) Math.ceil(center.x() + LOBBY_RADIUS + 1);
        int minZ = (int) Math.floor(center.z() - LOBBY_RADIUS - 1);
        int maxZ = (int) Math.ceil(center.z() + LOBBY_RADIUS + 1);

        // Record the complete mutation footprint and durably flush it before the first block write.
        // The sign positions are within this footprint; outlying corner pillars are added explicitly.
        try {
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    double dist = Math.hypot((x + 0.5) - center.x(), (z + 0.5) - center.z());
                    if (dist > LOBBY_RADIUS) continue;
                    journal.record(world.getBlockAt(x, y, z));
                    for (int dy = 1; dy <= 4; dy++) {
                        Block above = world.getBlockAt(x, y + dy, z);
                        if (!above.getType().isAir()) journal.record(above);
                    }
                }
            }
            double[][] corners = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
            for (double[] corner : corners) {
                int px = (int) Math.floor(center.x() + corner[0] * (LOBBY_RADIUS - 2.0));
                int pz = (int) Math.floor(center.z() + corner[1] * (LOBBY_RADIUS - 2.0));
                for (int dy = 0; dy < 4; dy++) journal.record(world.getBlockAt(px, y + dy, pz));
            }
        } catch (RuntimeException unsafe) {
            logger.severe("[lobby] Preflight refused to mutate the lobby: " + unsafe.getMessage());
            return false;
        }
        if (!journal.saveVerified()) {
            logger.severe("[lobby] Preimage journal was not durable; refusing lobby mutation.");
            return false;
        }

        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                double dist = Math.hypot((x + 0.5) - center.x(), (z + 0.5) - center.z());
                if (dist > LOBBY_RADIUS) {
                    continue;
                }
                Block block = world.getBlockAt(x, y, z);
                if (dist > LOBBY_RADIUS - 1.0) {
                    block.setBlockData(rim, false);
                } else if (dist <= 2.5) {
                    block.setBlockData(light, false);
                } else {
                    int band = (int) Math.ceil(dist);
                    block.setBlockData(band % 2 == 0 ? floorA : floorB, false);
                }
                // clear head room
                for (int dy = 1; dy <= 4; dy++) {
                    Block above = world.getBlockAt(x, y + dy, z);
                    if (!above.getType().isAir()) above.setBlockData(air, false);
                }
            }
        }

        // Four corner pillars with lanterns.
        double[][] corners = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
        for (double[] corner : corners) {
            int px = (int) Math.floor(center.x() + corner[0] * (LOBBY_RADIUS - 2.0));
            int pz = (int) Math.floor(center.z() + corner[1] * (LOBBY_RADIUS - 2.0));
            for (int dy = 0; dy < 3; dy++) {
                Block block = world.getBlockAt(px, y + dy, pz);
                block.setBlockData(pillar, false);
            }
            Block lantern = world.getBlockAt(px, y + 3, pz);
            lantern.setBlockData(data(Material.SEA_LANTERN), false);
        }

        // Instruction signs facing the plaza center.
        placeSign(world, center, y, 0.0, 7.0, 0.0,
                plugin.messages().text("sign.lobby-1"),
                plugin.messages().text("sign.lobby-2"),
                "",
                "&8Join with /mr join");
        placeSign(world, center, y, Math.PI / 2, 7.0, 90.0,
                plugin.messages().text("sign.rules-1"),
                plugin.messages().text("sign.rules-2"),
                plugin.messages().text("sign.rules-3"),
                "");
        placeSign(world, center, y, Math.PI, 7.0, 180.0,
                plugin.messages().text("sign.swap-1"),
                plugin.messages().text("sign.swap-2"),
                plugin.messages().text("sign.swap-3"),
                "");
        placeSign(world, center, y, -Math.PI / 2, 7.0, 270.0,
                plugin.messages().text("sign.clone-1"),
                plugin.messages().text("sign.clone-2"),
                "",
                "&8Mace Roulette");

        built = true;
        File flag = new File(plugin.getDataFolder(), "lobby-built.flag");
        YamlConfiguration marker = new YamlConfiguration();
        marker.set("world", cfg.lobbyWorld);
        marker.set("x", cfg.lobbyX);
        marker.set("y", cfg.lobbyY);
        marker.set("z", cfg.lobbyZ);
        try {
            marker.save(flag);
        } catch (IOException ex) {
            logger.warning("[lobby] Could not write lobby-built.flag: " + ex.getMessage());
        }
        logger.info("[lobby] Lobby plaza generated at " + cfg.lobbyX + "," + cfg.lobbyY + "," + cfg.lobbyZ);
        return true;
    }

    private void placeSign(World world, Vec2 center, int floorY, double angle, double radius, double facingYaw,
                           String... lines) {
        int x = (int) Math.floor(center.x() + Math.cos(angle) * radius);
        int z = (int) Math.floor(center.z() + Math.sin(angle) * radius);
        Block block = world.getBlockAt(x, floorY + 1, z);
        BlockData signData = data(Material.OAK_SIGN);
        block.setBlockData(signData, false);
        if (block.getBlockData() instanceof Rotatable rotatable) {
            rotatable.setRotation(org.bukkit.block.BlockFace.valueOf(yawToFace(facingYaw)));
            block.setBlockData(rotatable, false);
        }
        if (block.getState() instanceof Sign sign) {
            for (int i = 0; i < Math.min(4, lines.length); i++) {
                sign.setLine(i, lines[i] == null ? "" : lines[i]);
            }
            sign.setGlowingText(true);
            sign.update(true, false);
        } else {
            logger.warning("[lobby] Could not create sign at " + x + "," + (floorY + 1) + "," + z);
        }
    }

    private static String yawToFace(double yaw) {
        double normalized = ((yaw % 360.0) + 360.0) % 360.0;
        if (normalized < 45 || normalized >= 315) {
            return "SOUTH";
        }
        if (normalized < 135) {
            return "WEST";
        }
        if (normalized < 225) {
            return "NORTH";
        }
        return "EAST";
    }

    private BlockData data(Material material) {
        return material.createBlockData();
    }

    /** Restores the world where the lobby was built. */
    public boolean remove() {
        if (journal == null) {
            journal = BlockJournal.load(new File(plugin.getDataFolder(), "lobby-journal.yml"), logger);
        }
        if (journal.isEmpty()) {
            return false;
        }
        dev.maceroulette.network.domain.CleanupResult result = journal.restoreVerified();
        if (!result.isComplete()) {
            logger.severe("[lobby] Removal not complete (" + result.status() + "): " + result.detail()
                    + "; journal retained and lobby remains quarantined.");
            return false;
        }
        built = false;
        File flag = new File(plugin.getDataFolder(), "lobby-built.flag");
        if (flag.isFile() && !flag.delete()) {
            logger.warning("[lobby] Could not delete lobby-built.flag after verified restore.");
            return false;
        }
        logger.info("[lobby] Removed lobby: " + result.detail());
        return true;
    }

    public List<String> describe() {
        ConfigModel cfg = config();
        return List.of(cfg.lobbyWorld, String.format("%.1f, %.1f, %.1f", cfg.lobbyX, cfg.lobbyY, cfg.lobbyZ));
    }

    /** Gives the join compass to a player standing in the lobby (never inside a match). */
    public void giveCompass(Player player) {
        if (!config().giveLobbyCompass || player == null) {
            return;
        }
        if (plugin.game().isParticipant(player)) {
            return;
        }
        if (!isInLobby(player.getLocation())) {
            return;
        }
        org.bukkit.inventory.PlayerInventory inventory = player.getInventory();
        for (org.bukkit.inventory.ItemStack stack : inventory.getContents()) {
            if (plugin.items().isJoinCompass(stack)) {
                return;
            }
        }
        if (plugin.items().isGameItem(inventory.getItem(8))) {
            return;
        }
        if (inventory.getItem(8) != null && !inventory.getItem(8).getType().isAir()) {
            inventory.addItem(plugin.items().joinCompass());
        } else {
            inventory.setItem(8, plugin.items().joinCompass());
        }
        player.updateInventory();
    }

    public void giveCompass() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            giveCompass(player);
        }
    }

    /** True when the given location is on the lobby plaza (used for the join pad). */
    public boolean isInLobby(Location location) {
        if (location == null || location.getWorld() == null) {
            return false;
        }
        ConfigModel cfg = config();
        if (!location.getWorld().getName().equalsIgnoreCase(cfg.lobbyWorld)) {
            return false;
        }
        return Math.abs(location.getY() - cfg.lobbyY) < 6.0
                && CircleGeometry.inside(location.getX(), location.getZ(), cfg.lobbyX, cfg.lobbyZ,
                LOBBY_RADIUS + 1.0);
    }
}
