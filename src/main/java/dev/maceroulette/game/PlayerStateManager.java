package dev.maceroulette.game;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;

/**
 * Persists each participant's pre-match state before destructive changes and retains it until the
 * restored fields and destination have been verified. No direct Paper playerdata-file edits occur.
 */
public final class PlayerStateManager {
    private final Map<UUID, Snapshot> snapshots = new HashMap<>();
    private final Map<UUID, DurablePlayerSnapshotStore.Record> persisted = new HashMap<>();
    private final java.util.Set<UUID> networkAdmissionCaptures = new java.util.HashSet<>();
    private final DurablePlayerSnapshotStore store;
    private final String matchKey;
    private final long generation;

    public record Snapshot(
            GameMode gameMode,
            Location location,
            ItemStack[] contents,
            ItemStack[] armor,
            ItemStack offhand,
            double health,
            int food,
            float saturation,
            int level,
            float exp,
            Collection<PotionEffect> effects,
            boolean allowFlight,
            boolean flying,
            float walkSpeed,
            float flySpeed,
            boolean glowing,
            int fireTicks) { }

    public PlayerStateManager(DurablePlayerSnapshotStore store, String matchKey, long generation)
            throws IOException {
        this(store, matchKey, generation, false);
    }

    private PlayerStateManager(DurablePlayerSnapshotStore store, String matchKey, long generation,
            boolean allowForeignRecords) throws IOException {
        this.store = Objects.requireNonNull(store, "store");
        this.matchKey = Objects.requireNonNull(matchKey, "matchKey");
        if (!matchKey.matches("[A-Za-z0-9._-]{1,64}") || generation < 1) {
            throw new IllegalArgumentException("invalid snapshot owner identity");
        }
        this.generation = generation;
        for (DurablePlayerSnapshotStore.Record record : store.loadAll()) {
            if (!allowForeignRecords
                    && (!record.matchKey().equals(matchKey) || record.generation() != generation)) {
                throw new IOException("pending player snapshot belongs to a different match generation; preserve it");
            }
            Snapshot snapshot = decode(record.payload());
            if (snapshots.putIfAbsent(record.playerId(), snapshot) != null) {
                throw new IOException("duplicate pending player snapshot identity");
            }
            persisted.put(record.playerId(), record);
        }
    }

    public boolean has(UUID uuid) {
        return snapshots.containsKey(uuid);
    }

    /** Loads a shared network recovery store whose records retain their original match identities. */
    public static PlayerStateManager forNetworkRecovery(DurablePlayerSnapshotStore store) throws IOException {
        return new PlayerStateManager(store, "network-recovery", 1, true);
    }

    /**
     * Safely moves snapshots for offline players to the backend-wide recovery store before an
     * isolated match runtime is retired. Online players must be restored in-place by shutdown.
     */
    public boolean handoffOfflineSnapshots(DurablePlayerSnapshotStore target) {
        Objects.requireNonNull(target, "target");
        for (UUID uuid : List.copyOf(snapshots.keySet())) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.isOnline()) continue;
            DurablePlayerSnapshotStore.Record record = persisted.get(uuid);
            if (record == null) {
                Bukkit.getLogger().severe("Cannot hand off unpersisted player snapshot for " + uuid);
                return false;
            }
            try {
                target.save(record);
                store.deleteVerified(record);
                persisted.remove(uuid);
                snapshots.remove(uuid);
                networkAdmissionCaptures.remove(uuid);
            } catch (IOException failure) {
                Bukkit.getLogger().log(Level.SEVERE, "Could not hand off offline player snapshot for " + uuid
                        + "; preserving recovery evidence", failure);
                return false;
            }
        }
        return snapshots.isEmpty();
    }

    /** Returns false on persistence failure; callers must not change player state unless true. */
    public boolean capture(Player player) {
        UUID uuid = player.getUniqueId();
        DurablePlayerSnapshotStore.Record existing = persisted.get(uuid);
        if (existing != null) {
            return existing.state().equals("CAPTURED") && networkAdmissionCaptures.contains(uuid);
        }
        if (snapshots.containsKey(uuid)) return true;
        Snapshot snapshot = new Snapshot(
                player.getGameMode(), player.getLocation().clone(),
                cloneAll(player.getInventory().getContents()),
                cloneAll(player.getInventory().getArmorContents()),
                cloneItem(player.getInventory().getItemInOffHand()),
                player.getHealth(), player.getFoodLevel(), player.getSaturation(), player.getLevel(),
                player.getExp(), List.copyOf(player.getActivePotionEffects()), player.getAllowFlight(),
                player.isFlying(), player.getWalkSpeed(), player.getFlySpeed(), player.isGlowing(),
                player.getFireTicks());
        try {
            DurablePlayerSnapshotStore.Record record = new DurablePlayerSnapshotStore.Record(uuid,
                    matchKey, generation, "CAPTURED", encode(snapshot));
            store.save(record); // durable commit precedes publication and all player mutations
            snapshots.put(uuid, snapshot);
            persisted.put(uuid, record);
            return true;
        } catch (IOException | RuntimeException failure) {
            Bukkit.getLogger().log(Level.SEVERE, "Could not persist pre-match state for " + uuid
                    + "; refusing to change player state", failure);
            return false;
        }
    }

    /** Durable pre-queue capture so the network admission teleport is reversible even before countdown. */
    public boolean captureForNetworkAdmission(Player player) {
        UUID uuid = player.getUniqueId();
        if (!capture(player)) return false;
        networkAdmissionCaptures.add(uuid);
        return true;
    }

    private static ItemStack cloneItem(ItemStack stack) { return stack == null ? null : stack.clone(); }

    private static ItemStack[] cloneAll(ItemStack[] stacks) {
        if (stacks == null) return new ItemStack[0];
        ItemStack[] copy = new ItemStack[stacks.length];
        for (int i = 0; i < stacks.length; i++) copy[i] = cloneItem(stacks[i]);
        return copy;
    }

    /**
     * Atomically hands the pre-match recovery envelope to another runtime before a spectator is
     * admitted to that match. Target durability is established before the source record retires.
     */
    public boolean handoffSnapshotTo(PlayerStateManager target, UUID playerId) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(playerId, "playerId");
        if (target == this) return false;
        synchronized (this) {
            synchronized (target) {
                DurablePlayerSnapshotStore.Record sourceRecord = persisted.get(playerId);
                Snapshot snapshot = snapshots.get(playerId);
                if (sourceRecord == null || snapshot == null || !sourceRecord.state().equals("CAPTURED")
                        || target.persisted.containsKey(playerId) || target.snapshots.containsKey(playerId)) return false;
                DurablePlayerSnapshotStore.Record targetRecord = new DurablePlayerSnapshotStore.Record(playerId,
                        target.matchKey, target.generation, "CAPTURED", sourceRecord.payload());
                try {
                    target.store.save(targetRecord);
                } catch (IOException | RuntimeException failure) {
                    Bukkit.getLogger().log(Level.SEVERE, "Could not durably hand off player snapshot " + playerId
                            + "; source record remains authoritative", failure);
                    return false;
                }
                try {
                    store.deleteVerified(sourceRecord);
                } catch (IOException failure) {
                    try { target.store.deleteVerified(targetRecord); }
                    catch (IOException rollbackFailure) {
                        failure.addSuppressed(rollbackFailure);
                        Bukkit.getLogger().log(Level.SEVERE, "Snapshot handoff left duplicate durable evidence for "
                                + playerId + "; preserve both records", failure);
                    }
                    return false;
                }
                persisted.remove(playerId);
                snapshots.remove(playerId);
                networkAdmissionCaptures.remove(playerId);
                target.persisted.put(playerId, targetRecord);
                target.snapshots.put(playerId, snapshot);
                target.networkAdmissionCaptures.add(playerId);
                return true;
            }
        }
    }

    /** Applies the established clean-survival participant state after durable capture succeeded. */
    public void enterMatchState(Player player) {
        player.setGameMode(GameMode.SURVIVAL);
        player.setAllowFlight(false);
        player.setFlying(false);
        player.setFireTicks(0);
        player.setFallDistance(0.0f);
        player.getInventory().clear();
        player.setHealth(player.getMaxHealth());
        player.setFoodLevel(20);
        player.setSaturation(20.0f);
        player.setLevel(0);
        player.setExp(0.0f);
        player.setGlowing(false);
        for (PotionEffect effect : player.getActivePotionEffects()) player.removePotionEffect(effect.getType());
        player.setWalkSpeed(0.2f);
        player.setFlySpeed(0.1f);
    }

    /** Applies state, verifies it, then retires the durable record. Any uncertainty retains evidence. */
    public boolean restore(Player player) {
        UUID uuid = player.getUniqueId();
        Snapshot snapshot = snapshots.get(uuid);
        if (snapshot == null) return false;
        Location destination = snapshot.location();
        if (destination == null || destination.getWorld() == null) return false;

        DurablePlayerSnapshotStore.Record record = persisted.get(uuid);
        if (record != null) {
            try {
                record = store.markRestoring(uuid, record.matchKey(), record.generation());
                persisted.put(uuid, record);
            } catch (IOException failure) {
                Bukkit.getLogger().log(Level.SEVERE, "Could not mark player restore intent for " + uuid
                        + "; preserving snapshot", failure);
                return false;
            }
        }

        try {
            player.setFireTicks(0);
            player.setGlowing(snapshot.glowing());
            player.setWalkSpeed(snapshot.walkSpeed());
            player.setFlySpeed(snapshot.flySpeed());
            player.setAllowFlight(snapshot.allowFlight());
            player.setGameMode(snapshot.gameMode());
            player.getInventory().clear();
            player.getInventory().setContents(cloneAll(snapshot.contents()));
            player.getInventory().setArmorContents(cloneAll(snapshot.armor()));
            player.getInventory().setItemInOffHand(cloneItem(snapshot.offhand()));
            for (PotionEffect effect : player.getActivePotionEffects()) player.removePotionEffect(effect.getType());
            for (PotionEffect effect : snapshot.effects()) player.addPotionEffect(effect);
            player.setLevel(snapshot.level());
            player.setExp(snapshot.exp());
            player.setFoodLevel(snapshot.food());
            player.setSaturation(snapshot.saturation());
            player.setHealth(Math.max(1.0, Math.min(player.getMaxHealth(), snapshot.health())));
            if (!player.teleport(destination.clone())) return false;
            player.setFlying(snapshot.flying() && player.getAllowFlight());
            player.updateInventory();
            if (!matchesSnapshot(player, snapshot)) return false;
            if (record != null) store.deleteVerified(record);
            persisted.remove(uuid);
            snapshots.remove(uuid);
            boolean networkAdmission = networkAdmissionCaptures.remove(uuid);
            if (networkAdmission) {
                Bukkit.getLogger().info("[network-op] player-state-restore player=" + uuid
                        + " match=" + matchKey + " generation=" + generation + " result=VERIFIED");
            }
            return true;
        } catch (IOException | RuntimeException failure) {
            Bukkit.getLogger().log(Level.SEVERE, "Player state restore is unverified for " + uuid
                    + "; durable snapshot retained for retry", failure);
            return false;
        }
    }

    private static boolean matchesSnapshot(Player player, Snapshot snapshot) {
        double expectedHealth = Math.max(1.0, Math.min(player.getMaxHealth(), snapshot.health()));
        Location expected = snapshot.location();
        Location actual = player.getLocation();
        return player.getGameMode() == snapshot.gameMode()
                && Arrays.equals(player.getInventory().getContents(), snapshot.contents())
                && Arrays.equals(player.getInventory().getArmorContents(), snapshot.armor())
                && Objects.equals(player.getInventory().getItemInOffHand(), snapshot.offhand())
                && Math.abs(player.getHealth() - expectedHealth) < 0.01
                && player.getFoodLevel() == snapshot.food()
                && Math.abs(player.getSaturation() - snapshot.saturation()) < 0.01f
                && player.getLevel() == snapshot.level()
                && Math.abs(player.getExp() - snapshot.exp()) < 0.001f
                && new HashSet<>(player.getActivePotionEffects()).equals(new HashSet<>(snapshot.effects()))
                && player.getAllowFlight() == snapshot.allowFlight()
                && player.isFlying() == (snapshot.flying() && snapshot.allowFlight())
                && Math.abs(player.getWalkSpeed() - snapshot.walkSpeed()) < 0.001f
                && Math.abs(player.getFlySpeed() - snapshot.flySpeed()) < 0.001f
                && player.isGlowing() == snapshot.glowing()
                && player.getFireTicks() == 0
                && actual.getWorld() != null && actual.getWorld().getUID().equals(expected.getWorld().getUID())
                && actual.distanceSquared(expected) < 0.01;
    }

    private static byte[] encode(Snapshot snapshot) throws IOException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("game-mode", snapshot.gameMode().name());
        Location location = snapshot.location();
        if (location == null || location.getWorld() == null) throw new IOException("snapshot location has no world");
        yaml.set("location.world", location.getWorld().getName());
        yaml.set("location.x", location.getX());
        yaml.set("location.y", location.getY());
        yaml.set("location.z", location.getZ());
        yaml.set("location.yaw", location.getYaw());
        yaml.set("location.pitch", location.getPitch());
        yaml.set("inventory", Arrays.asList(snapshot.contents()));
        yaml.set("armor", Arrays.asList(snapshot.armor()));
        yaml.set("offhand", snapshot.offhand());
        yaml.set("health", snapshot.health());
        yaml.set("food", snapshot.food());
        yaml.set("saturation", snapshot.saturation());
        yaml.set("level", snapshot.level());
        yaml.set("exp", snapshot.exp());
        yaml.set("effects", new ArrayList<>(snapshot.effects()));
        yaml.set("allow-flight", snapshot.allowFlight());
        yaml.set("flying", snapshot.flying());
        yaml.set("walk-speed", snapshot.walkSpeed());
        yaml.set("fly-speed", snapshot.flySpeed());
        yaml.set("glowing", snapshot.glowing());
        yaml.set("fire-ticks", snapshot.fireTicks());
        return yaml.saveToString().getBytes(StandardCharsets.UTF_8);
    }

    private static Snapshot decode(byte[] payload) throws IOException {
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString(new String(payload, StandardCharsets.UTF_8));
            GameMode mode = GameMode.valueOf(requiredString(yaml, "game-mode"));
            String worldName = requiredString(yaml, "location.world");
            World world = Bukkit.getWorld(worldName);
            Location location = new Location(world, yaml.getDouble("location.x"), yaml.getDouble("location.y"),
                    yaml.getDouble("location.z"), (float) yaml.getDouble("location.yaw"),
                    (float) yaml.getDouble("location.pitch"));
            ItemStack[] contents = itemArray(yaml.getList("inventory"));
            ItemStack[] armor = itemArray(yaml.getList("armor"));
            ItemStack offhand = yaml.getItemStack("offhand");
            List<PotionEffect> effects = new ArrayList<>();
            for (Object value : requiredList(yaml, "effects")) {
                if (!(value instanceof PotionEffect effect)) throw new IOException("invalid potion effect in snapshot");
                effects.add(effect);
            }
            return new Snapshot(mode, location, contents, armor, offhand,
                    yaml.getDouble("health"), yaml.getInt("food"), (float) yaml.getDouble("saturation"),
                    yaml.getInt("level"), (float) yaml.getDouble("exp"), List.copyOf(effects),
                    yaml.getBoolean("allow-flight"), yaml.getBoolean("flying"),
                    (float) yaml.getDouble("walk-speed"), (float) yaml.getDouble("fly-speed"),
                    yaml.getBoolean("glowing"), yaml.getInt("fire-ticks"));
        } catch (InvalidConfigurationException | IllegalArgumentException failure) {
            throw new IOException("invalid serialized player state", failure);
        }
    }

    private static String requiredString(YamlConfiguration yaml, String path) throws IOException {
        String value = yaml.getString(path);
        if (value == null || value.isBlank()) throw new IOException("missing snapshot field: " + path);
        return value;
    }

    private static List<?> requiredList(YamlConfiguration yaml, String path) throws IOException {
        List<?> value = yaml.getList(path);
        if (value == null) throw new IOException("missing snapshot list: " + path);
        return value;
    }

    private static ItemStack[] itemArray(List<?> values) throws IOException {
        if (values == null || values.size() > 128) throw new IOException("invalid snapshot inventory array");
        ItemStack[] items = new ItemStack[values.size()];
        for (int i = 0; i < values.size(); i++) {
            Object value = values.get(i);
            if (value != null && !(value instanceof ItemStack)) throw new IOException("invalid snapshot item stack");
            items[i] = (ItemStack) value;
        }
        return items;
    }

    /** Player snapshot evidence is durable: these methods only affect transient decoded memory. */
    public void forget(UUID uuid) {
        if (!persisted.containsKey(uuid)) snapshots.remove(uuid);
    }

    public void forgetAll() {
        snapshots.keySet().removeIf(uuid -> !persisted.containsKey(uuid));
    }

    public int trackedPlayers() { return snapshots.size(); }
    public List<UUID> tracked() { return List.copyOf(snapshots.keySet()); }
}
