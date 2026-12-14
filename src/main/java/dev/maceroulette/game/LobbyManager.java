package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.CircleGeometry;
import dev.maceroulette.core.CompassPlacementPolicy;
import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.core.Vec2;
import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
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
import org.bukkit.inventory.ItemStack;

/**
 * Builds and manages the public lobby: a small plaza with instruction signs and a safe spawn,
 * placed at the configurable lobby coordinates.
 */
public final class LobbyManager {

    private static final int LOBBY_RADIUS = 11;

    private final MaceRoulettePlugin plugin;
    private final int instanceId;
    private final Logger logger;
    private BlockJournal journal;
    private boolean built;
    private boolean waitingPadOnly;
    private final Set<UUID> warnedFullHubSlot = new HashSet<>();

    public LobbyManager(MaceRoulettePlugin plugin) {
        this(plugin, 1);
    }

    public LobbyManager(MaceRoulettePlugin plugin, int instanceId) {
        this.plugin = plugin;
        this.instanceId = instanceId;
        this.logger = plugin.getLogger();
    }

    private ConfigModel config() {
        return plugin.config();
    }

    private File journalFile() {
        return new File(plugin.getDataFolder(), instanceId == 1 ? "lobby-journal.yml"
                : "lobby-journal-match-" + instanceId + ".yml");
    }

    private File flagFile() {
        return new File(plugin.getDataFolder(), instanceId == 1 ? "lobby-built.flag"
                : "lobby-built-match-" + instanceId + ".flag");
    }

    public void prepare() {
        journal = BlockJournal.load(journalFile(), logger);
        built = flagMatchesConfig();
        YamlConfiguration marker = YamlConfiguration.loadConfiguration(flagFile());
        waitingPadOnly = built && marker.getBoolean("waiting-area-only", false);
    }

    /**
     * The generated flag stores where the lobby was built; a moved lobby - or a world that was
     * deleted/reset while the flag survived - is treated as missing and rebuilt.
     */
    private boolean flagMatchesConfig() {
        File flag = flagFile();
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

    /**
     * Builds only a compact, journaled spawn pad for this arena slot when automatic central-plaza
     * construction is disabled. It deliberately leaves surrounding world content untouched.
     */
    public boolean buildWaitingArea() {
        World world = world();
        if (world == null) return false;
        if (built) return true;
        if (journal == null) journal = BlockJournal.load(journalFile(), logger);
        ConfigModel cfg = config();
        int y = (int) Math.floor(cfg.lobbyY) - 1;
        int cx = (int) Math.floor(cfg.lobbyX);
        int cz = (int) Math.floor(cfg.lobbyZ);
        for (int x = cx - 2; x <= cx + 2; x++) {
            for (int z = cz - 2; z <= cz + 2; z++) {
                Block block = world.getBlockAt(x, y, z);
                journal.record(block);
                block.setType((Math.abs(x - cx) + Math.abs(z - cz)) % 2 == 0
                        ? Material.SMOOTH_STONE : Material.POLISHED_ANDESITE, false);
            }
        }
        journal.save();
        built = true;
        waitingPadOnly = true;
        writeBuiltMarker(cfg, true);
        logger.info("[lobby] Compact queue waiting area generated at " + cfg.lobbyX + "," + cfg.lobbyY
                + "," + cfg.lobbyZ + " (central plaza generation is disabled).");
        return true;
    }

    private void writeBuiltMarker(ConfigModel cfg, boolean waitingAreaOnly) {
        File flag = flagFile();
        YamlConfiguration marker = new YamlConfiguration();
        marker.set("world", cfg.lobbyWorld);
        marker.set("x", cfg.lobbyX);
        marker.set("y", cfg.lobbyY);
        marker.set("z", cfg.lobbyZ);
        marker.set("waiting-area-only", waitingAreaOnly);
        try {
            marker.save(flag);
        } catch (IOException ex) {
            logger.warning("[lobby] Could not write lobby-built.flag: " + ex.getMessage());
        }
    }

    /** Generates the lobby plaza. Safe to call repeatedly (idempotent per position). */
    public boolean build() {
        World world = world();
        if (world == null) {
            return false;
        }
        if (built && !waitingPadOnly) {
            return true;
        }
        if (journal == null) {
            journal = BlockJournal.load(journalFile(), logger);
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
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                double dist = Math.hypot((x + 0.5) - center.x(), (z + 0.5) - center.z());
                if (dist > LOBBY_RADIUS) {
                    continue;
                }
                Block block = world.getBlockAt(x, y, z);
                journal.record(block);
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
                    if (!above.getType().isAir()) {
                        journal.record(above);
                        above.setBlockData(air, false);
                    }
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
                journal.record(block);
                block.setBlockData(pillar, false);
            }
            Block lantern = world.getBlockAt(px, y + 3, pz);
            journal.record(lantern);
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

        journal.save();
        built = true;
        waitingPadOnly = false;
        writeBuiltMarker(cfg, false);
        logger.info("[lobby] Lobby plaza generated at " + cfg.lobbyX + "," + cfg.lobbyY + "," + cfg.lobbyZ);
        return true;
    }

    private void placeSign(World world, Vec2 center, int floorY, double angle, double radius, double facingYaw,
                           String... lines) {
        int x = (int) Math.floor(center.x() + Math.cos(angle) * radius);
        int z = (int) Math.floor(center.z() + Math.sin(angle) * radius);
        Block block = world.getBlockAt(x, floorY + 1, z);
        journal.record(block);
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

    /** True only after every waiting-area block journal entry has been restored. */
    public boolean isRestored() {
        return journal == null || journal.isEmpty();
    }

    /** Restores the world where this slot's waiting area was built. */
    public boolean remove() {
        if (journal == null) journal = BlockJournal.load(journalFile(), logger);
        if (journal.isEmpty()) {
            built = false;
            waitingPadOnly = false;
            File staleFlag = flagFile();
            if (staleFlag.isFile() && !staleFlag.delete()) {
                logger.warning("[lobby] Could not delete stale lobby marker " + staleFlag.getName());
            }
            return false;
        }
        int restored = journal.restore();
        journal.save();
        built = false;
        waitingPadOnly = false;
        File flag = flagFile();
        if (flag.isFile() && !flag.delete()) {
            logger.warning("[lobby] Could not delete lobby-built.flag");
        }
        logger.info("[lobby] Removed lobby (" + restored + " blocks restored).");
        return true;
    }

    public List<String> describe() {
        ConfigModel cfg = config();
        return List.of(cfg.lobbyWorld, String.format("%.1f, %.1f, %.1f", cfg.lobbyX, cfg.lobbyY, cfg.lobbyZ));
    }

    /** Ensures both lobby controls: selector compass in slot 0 and return Mace in slot 8. */
    public void giveLobbyItems(Player player) {
        if (player == null || plugin.matches().isParticipant(player)) return;
        if (config().giveLobbyCompass) giveCompass(player);
        giveHubReturnMace(player);
    }

    /** Ensures exactly one protected Return to Hub Mace occupies hotbar slot 9 (inventory index 8). */
    public void giveHubReturnMace(Player player) {
        if (player == null || plugin.matches().isParticipant(player)) return;
        org.bukkit.inventory.PlayerInventory inventory = player.getInventory();
        int slot = 8;
        ItemStack existing = inventory.getItem(slot);
        if (plugin.items().isHubReturnMace(existing)) {
            removeExtraHubMaces(inventory, slot);
            warnedFullHubSlot.remove(player.getUniqueId());
            return;
        }
        int existingSlot = -1;
        for (int i = 0; i < 36; i++) {
            if (i != slot && plugin.items().isHubReturnMace(inventory.getItem(i))) {
                existingSlot = i;
                break;
            }
        }
        boolean existingOffhand = plugin.items().isHubReturnMace(inventory.getItemInOffHand());
        if (existingSlot < 0 && !existingOffhand) {
            // Preserve a player's existing stack rather than silently replacing it.
            if (existing != null && !existing.getType().isAir() && !displaceFromHubSlot(inventory, slot)) {
                if (warnedFullHubSlot.add(player.getUniqueId())) {
                    plugin.ui().send(player, "item.hub-return-inventory-full");
                }
                return;
            }
            inventory.setItem(slot, plugin.items().hubReturnMace());
        } else {
            if (existing != null && !existing.getType().isAir() && !displaceFromHubSlot(inventory, slot)) {
                if (warnedFullHubSlot.add(player.getUniqueId())) {
                    plugin.ui().send(player, "item.hub-return-inventory-full");
                }
                return;
            }
            if (existingSlot >= 0) inventory.setItem(existingSlot, null);
            else inventory.setItemInOffHand(null);
            inventory.setItem(slot, plugin.items().hubReturnMace());
        }
        removeExtraHubMaces(inventory, slot);
        warnedFullHubSlot.remove(player.getUniqueId());
        player.updateInventory();
    }

    private boolean displaceFromHubSlot(org.bukkit.inventory.PlayerInventory inventory, int slot) {
        ItemStack original = inventory.getItem(slot);
        if (original == null || original.getType().isAir()) return true;
        for (int i = 9; i < 36; i++) {
            ItemStack target = inventory.getItem(i);
            if (target == null || target.getType().isAir()) {
                inventory.setItem(i, original);
                return true;
            }
        }
        ItemStack offhand = inventory.getItemInOffHand();
        if (offhand == null || offhand.getType().isAir()) {
            inventory.setItemInOffHand(original);
            return true;
        }
        return false;
    }

    private void removeExtraHubMaces(org.bukkit.inventory.PlayerInventory inventory, int keepSlot) {
        for (int i = 0; i < 36; i++) {
            if (i != keepSlot && plugin.items().isHubReturnMace(inventory.getItem(i))) inventory.setItem(i, null);
        }
        if (plugin.items().isHubReturnMace(inventory.getItemInOffHand())) inventory.setItemInOffHand(null);
    }

    /** Ensures exactly one protected selector compass occupies hotbar slot 1 (inventory index 0). */
    public void giveCompass(Player player) {
        if (!config().giveLobbyCompass || player == null || plugin.matches().isParticipant(player)) return;
        org.bukkit.inventory.PlayerInventory inventory = player.getInventory();
        ItemStack first = inventory.getItem(ConfigModel.JOIN_COMPASS_INVENTORY_SLOT);
        if (plugin.items().isJoinCompass(first)) {
            removeExtraCompasses(inventory);
            return;
        }
        if (plugin.items().isGameItem(first)) {
            removeExtraCompasses(inventory);
            return;
        }

        ItemStack existingCompass = null;
        int oldCompassSlot = -1;
        for (int slot = 1; slot < 36; slot++) {
            ItemStack item = inventory.getItem(slot);
            if (!plugin.items().isJoinCompass(item)) continue;
            if (existingCompass == null) {
                existingCompass = item.clone();
                oldCompassSlot = slot;
            }
        }
        boolean offhandCompass = plugin.items().isJoinCompass(inventory.getItemInOffHand());
        if (existingCompass == null && offhandCompass) existingCompass = inventory.getItemInOffHand().clone();
        if (first != null && !first.getType().isAir()) {
            boolean[] occupied = new boolean[36];
            for (int slot = 1; slot < 36; slot++) {
                ItemStack item = inventory.getItem(slot);
                occupied[slot] = item != null && !item.getType().isAir()
                        && !plugin.items().isJoinCompass(item);
            }
            ItemStack offhand = inventory.getItemInOffHand();
            boolean offhandOccupied = offhand != null && !offhand.getType().isAir()
                    && !plugin.items().isJoinCompass(offhand);
            CompassPlacementPolicy.Displacement displacement = CompassPlacementPolicy.choose(
                    occupied, offhandOccupied);
            if (!displacement.possible()) {
                plugin.ui().send(player, "item.compass-inventory-full");
                return; // preserve every existing unrelated stack; do not destroy or replace one
            }
            if (displacement.useOffhand()) inventory.setItemInOffHand(first);
            else inventory.setItem(displacement.inventorySlot(), first);
        }
        if (oldCompassSlot >= 0 || offhandCompass) {
            removeExtraCompasses(inventory);
        } else {
            existingCompass = plugin.items().joinCompass();
        }
        inventory.setItem(ConfigModel.JOIN_COMPASS_INVENTORY_SLOT, existingCompass);
        player.updateInventory();
    }

    private void removeExtraCompasses(org.bukkit.inventory.PlayerInventory inventory) {
        for (int slot = 1; slot < 36; slot++) {
            if (plugin.items().isJoinCompass(inventory.getItem(slot))) inventory.setItem(slot, null);
        }
        if (plugin.items().isJoinCompass(inventory.getItemInOffHand())) {
            inventory.setItemInOffHand(null);
        }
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
