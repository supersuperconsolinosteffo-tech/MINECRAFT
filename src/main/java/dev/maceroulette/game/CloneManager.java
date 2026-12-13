package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.CircleGeometry;
import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.core.Vec2;
import dev.maceroulette.game.clone.CloneRenderer;
import dev.maceroulette.game.clone.MannequinCloneRenderer;
import dev.maceroulette.game.clone.PacketCloneRenderer;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

/**
 * Keeps one clone per living player and drives the exact reflection relationship
 * {@code Q = 2C - P} on every tick - continuously, never only at spawn.
 *
 * <p>The clone visuals come from a {@link CloneRenderer}. An invisible armour-stand hitbox is
 * attached to every clone so "the assassin hit a mirror image" can be detected and handled as a
 * failed attempt instead of being an invisible miss.</p>
 */
public final class CloneManager {

    private final MaceRoulettePlugin plugin;
    private final Set<UUID> tracked = new LinkedHashSet<>();
    private final Map<UUID, ArmorStand> hitboxes = new HashMap<>();
    private final Map<UUID, Location> mirrors = new HashMap<>();
    private final NamespacedKey hitboxKey;
    private CloneRenderer renderer;
    private BukkitTask task;
    private String rendererStatus = "not started";

    public CloneManager(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
        this.hitboxKey = new NamespacedKey(plugin, "clone_hitbox");
    }

    private java.util.function.Predicate<Player> matchAudience() {
        MatchInstance owner = plugin.currentInstance();
        return viewer -> owner != null && owner.game().isParticipant(viewer);
    }

    private MannequinCloneRenderer mannequinRenderer() {
        MannequinCloneRenderer mannequin = new MannequinCloneRenderer(plugin);
        mannequin.setAudience(matchAudience());
        return mannequin;
    }

    public void prepare() {
        ConfigModel cfg = plugin.config();
        if (!cfg.clonesEnabled) {
            renderer = mannequinRenderer();
            rendererStatus = "disabled by configuration";
            return;
        }
        String mode = cfg.cloneRenderer;
        if (mode.equals("mannequin")) {
            renderer = mannequinRenderer();
            rendererStatus = "mannequin (forced by config)";
            return;
        }
        PacketCloneRenderer packetRenderer = new PacketCloneRenderer(plugin);
        packetRenderer.setAudience(matchAudience());
        if (packetRenderer.initialise()) {
            renderer = packetRenderer;
            rendererStatus = "packets (fake players)";
            // Tell the owner up front whether skins can work at all on this server (offline-mode
            // servers have no Mojang textures), so a default skin is never mistaken for a bug.
            packetRenderer.logSkinCapability();
            return;
        }
        if (mode.equals("packets")) {
            plugin.getLogger().warning("[clones] clones.renderer is 'packets' but the server classes "
                    + "are not compatible; using mannequin clones instead.");
        }
        renderer = mannequinRenderer();
        rendererStatus = "mannequin (packet fallback)";
    }

    /**
     * Re-reads a player's skin and repaints their clone when it changed.
     *
     * <p>A skin plugin can resolve a skin a moment after the player joined. A clone created before
     * that carries the default skin, and without this it would keep it for the whole match.</p>
     *
     * @return true when a new skin was applied
     */
    public boolean reassertSkin(Player player) {
        if (renderer instanceof PacketCloneRenderer packets) {
            try {
                return packets.reassertSkin(player);
            } catch (Throwable t) {
                plugin.getLogger().log(java.util.logging.Level.FINE,
                        "[clones] skin re-assert failed", t);
            }
        }
        return false;
    }

    /** Human readable skin pipeline status (source + optional plugin integration). */
    public String skinStatus() {
        return renderer instanceof PacketCloneRenderer packets
                ? packets.skinDiagnostics()
                : "n/a (" + rendererName() + ")";
    }

    /** One line per live clone: what a client will draw, and why. Used by /mr skindiag. */
    public java.util.List<String> skinReport() {
        return renderer instanceof PacketCloneRenderer packets
                ? packets.skinReport()
                : java.util.List.of("n/a (" + rendererName() + ")");
    }

    /** True when the optional SkinsRestorer integration is active. */
    public boolean skinPluginActive() {
        return renderer instanceof PacketCloneRenderer packets && packets.skinPluginActive();
    }

    /** Drops every cached player skin (join, skin change, match start). */
    public void invalidateSkins() {
        if (renderer instanceof PacketCloneRenderer packets) {
            packets.invalidateSkins();
        }
    }

    public void startTicking() {
        stopTicking();
        ConfigModel cfg = plugin.config();
        int interval = Math.max(1, cfg.cloneUpdateIntervalTicks);
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, plugin.bindTask(this::tick), 1L, interval);
    }

    public void stopTicking() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    /** Mirror of the player's current position across the arena center. */
    public Location mirrorLocation(Player player) {
        ConfigModel cfg = plugin.config();
        Vec2 mirror = CircleGeometry.mirror(new Vec2(player.getLocation().getX(), player.getLocation().getZ()),
                cfg.center());
        Location out = player.getLocation().clone();
        out.setX(mirror.x());
        out.setZ(mirror.z());
        out.setYaw(CircleGeometry.mirrorYaw(player.getLocation().getYaw()));
        out.setPitch(CircleGeometry.mirrorPitch(player.getLocation().getPitch()));
        return out;
    }

    public void spawnClone(Player player) {
        if (renderer == null) {
            prepare();
        }
        try {
            renderer.spawn(player);
        } catch (Throwable t) {
            plugin.getLogger().warning("[clones] " + renderer.name() + " failed to spawn a clone for "
                    + player.getName() + ": " + t.getMessage());
        }
        tracked.add(player.getUniqueId());
        Location mirrored = mirrorLocation(player);
        try {
            renderer.update(player, mirrored);
        } catch (Throwable ignored) {
            // the next tick will retry
        }
        mirrors.put(player.getUniqueId(), mirrored.clone());
        updateHitbox(player, mirrored);
        if (!renderer.isActive() && renderer instanceof MannequinCloneRenderer) {
            rendererStatus = "mannequin (" + renderer.status() + ")";
        }
    }

    /**
     * Mirrors an arm swing on the owner's clone.
     *
     * <p>Strictly visual - it sends an animation packet for the fake entity and touches no game
     * state, so it can never damage, be hit, spend the round's attempt or change the phase. A
     * player without a clone (lobby, spectator, eliminated) is ignored.</p>
     */
    public void animateSwing(Player player) {
        if (renderer == null || !tracked.contains(player.getUniqueId())) {
            return;
        }
        try {
            renderer.animateSwing(player);
        } catch (Throwable t) {
            plugin.getLogger().fine("[clones] swing animation failed: " + t.getMessage());
        }
    }

    /** Forces an immediate refresh (used right after a swap so no duplicate is visible). */
    public void refresh(Player player) {
        if (!tracked.contains(player.getUniqueId()) || renderer == null) {
            return;
        }
        Location mirrored = mirrorLocation(player);
        try {
            renderer.update(player, mirrored);
        } catch (Throwable t) {
            plugin.getLogger().fine("[clones] refresh failed: " + t.getMessage());
        }
        mirrors.put(player.getUniqueId(), mirrored.clone());
        updateHitbox(player, mirrored);
    }

    public void removeClone(Player player) {
        tracked.remove(player.getUniqueId());
        mirrors.remove(player.getUniqueId());
        if (renderer != null) {
            try {
                renderer.remove(player);
            } catch (Throwable t) {
                plugin.getLogger().fine("[clones] remove failed for " + player.getName() + ": " + t.getMessage());
            }
        }
        ArmorStand hitbox = hitboxes.remove(player.getUniqueId());
        if (hitbox != null && hitbox.isValid()) {
            hitbox.remove();
        }
    }

    public void removeAll() {
        for (UUID uuid : Set.copyOf(tracked)) {
            Player player = plugin.getServer().getPlayer(uuid);
            if (player != null) {
                removeClone(player);
            } else {
                tracked.remove(uuid);
            }
        }
        for (ArmorStand stand : hitboxes.values()) {
            if (stand != null && stand.isValid()) {
                stand.remove();
            }
        }
        hitboxes.clear();
        mirrors.clear();
        tracked.clear();
        if (renderer != null) {
            try {
                renderer.removeAll();
            } catch (Throwable t) {
                plugin.getLogger().fine("[clones] renderer cleanup failed: " + t.getMessage());
            }
        }
    }

    private void updateHitbox(Player player, Location mirrored) {
        ConfigModel cfg = plugin.config();
        if (renderer != null && renderer.providesHitbox()) {
            // The visual body itself is the hitbox and is already positioned by renderer.update().
            ArmorStand existing = hitboxes.remove(player.getUniqueId());
            if (existing != null && existing.isValid()) {
                existing.remove();
            }
            return;
        }
        if (!cfg.cloneHitbox) {
            ArmorStand existing = hitboxes.remove(player.getUniqueId());
            if (existing != null && existing.isValid()) {
                existing.remove();
            }
            return;
        }
        // The armour stand stands on the same block as the mirrored player: its 1.975 block tall
        // hitbox then covers exactly the same volume as the real player model.
        Location hitboxLocation = mirrored.clone();
        ArmorStand stand = hitboxes.get(player.getUniqueId());
        if (stand == null || !stand.isValid()) {
            stand = mirrored.getWorld().spawn(hitboxLocation, ArmorStand.class, entity -> {
                // Order matters: marker stands have no hitbox at all, and some armour-stand
                // setters imply it, so marker is cleared last and verified below.
                entity.setInvisible(true);
                entity.setBasePlate(false);
                entity.setArms(false);
                entity.setSmall(false);
                entity.setGravity(false);
                entity.setInvulnerable(false);
                entity.setSilent(true);
                entity.setPersistent(false);
                entity.setCollidable(false);
                entity.setCanPickupItems(false);
                entity.setCustomNameVisible(false);
                entity.setRemoveWhenFarAway(false);
                entity.setMarker(false);
                entity.getPersistentDataContainer().set(hitboxKey, PersistentDataType.STRING,
                        player.getUniqueId().toString());
            });
            if (stand.isMarker() || stand.isInvulnerable()) {
                // A marker/invulnerable stand can never receive a hit, which would silently turn
                // "the assassin hit a mirror image" into an ordinary miss.
                stand.setMarker(false);
                stand.setInvulnerable(false);
                plugin.getLogger().warning("[clones] Hitbox for " + player.getName()
                        + " was not hittable (marker=" + stand.isMarker()
                        + ", invulnerable=" + stand.isInvulnerable() + ") - corrected.");
            }
            hitboxes.put(player.getUniqueId(), stand);
        } else {
            stand.teleport(hitboxLocation);
        }
    }

    /**
     * Current mirror position of every tracked clone. The values are the authoritative
     * {@code Q = 2C - P} position used for rendering, so a swing test always agrees with what the
     * player sees.
     */
    public Map<UUID, Location> cloneLocations() {
        return Map.copyOf(mirrors);
    }

    /** Mirror position of one clone, or {@code null} when that player has no clone. */
    public Location cloneLocation(UUID owner) {
        return mirrors.get(owner);
    }

    /** Returns the owner UUID when the entity is a clone hitbox. */
    public UUID ownerOfHitbox(Entity entity) {
        if (!(entity instanceof ArmorStand stand)) {
            return null;
        }
        String raw = stand.getPersistentDataContainer().get(hitboxKey, PersistentDataType.STRING);
        if (raw == null) {
            return null;
        }
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    public boolean isCloneHitbox(Entity entity) {
        return ownerOfHitbox(entity) != null;
    }

    /**
     * How often a clone's skin is re-checked (ticks).
     *
     * <p>There is no bounded retry any more: a skin can change at any time - a skin plugin finishes
     * resolving it after the join, an admin applies one, the player buys one - and a clone that
     * stops looking would keep the old skin for the whole match. The check itself is cheap: the
     * renderer compares a short fingerprint of the player's profile with the skin the clone already
     * carries, and nothing is sent unless it really changed. Once every two seconds is far below the
     * cost of anything else the clone tick does.</p>
     */
    private static final int SKIN_RECHECK_TICKS = 40;

    private void tick() {
        if (tracked.isEmpty()) {
            return;
        }
        for (UUID uuid : Set.copyOf(tracked)) {
            Player player = plugin.getServer().getPlayer(uuid);
            if (player == null || !player.isOnline()) {
                continue;
            }
            if (player.getWorld() != plugin.arena().world()) {
                continue;
            }
            Location mirrored = mirrorLocation(player);
            mirrors.put(uuid, mirrored.clone());
            if (plugin.config().clonesEnabled) {
                try {
                    renderer.update(player, mirrored);
                } catch (Throwable t) {
                    plugin.getLogger().fine("[clones] update failed: " + t.getMessage());
                }
            }
            updateHitbox(player, mirrored);
            retrySkin(player);
        }
    }

    /**
     * Gives a skinless clone a few chances to pick up a skin that a skin plugin resolves late.
     *
     * <p>Retries are bounded: after {@link #SKIN_RETRY_ATTEMPTS} the clone keeps whatever it has
     * (normally the default skin, which is the honest result for a player who has none). The
     * player's skin cache is dropped before each retry - otherwise the resolver would answer with
     * the same cached "no skin" and the retry could never succeed.</p>
     */
    private void retrySkin(Player player) {
        if (!(renderer instanceof PacketCloneRenderer packets)) {
            return;
        }
        // Every couple of seconds, not every tick. The renderer decides whether anything changed;
        // this only bounds how often it is asked.
        if (plugin.getServer().getCurrentTick() % SKIN_RECHECK_TICKS != 0) {
            return;
        }
        packets.assertSkin(player);
    }

    public void setTracked(Set<UUID> players) {
        for (UUID uuid : Set.copyOf(tracked)) {
            if (!players.contains(uuid)) {
                Player player = plugin.getServer().getPlayer(uuid);
                if (player != null) {
                    removeClone(player);
                } else {
                    tracked.remove(uuid);
                }
            }
        }
    }

    public int cloneCount() {
        return tracked.size();
    }

    public String rendererStatus() {
        return rendererStatus + (renderer == null ? "" : " [" + renderer.status() + "]");
    }

    public boolean isPacketsActive() {
        return renderer instanceof PacketCloneRenderer && renderer.isActive();
    }

    public String rendererName() {
        return renderer == null ? "none" : renderer.name();
    }

    /** Called when the match ends: hides every remaining clone instantly. */
    public void clearImmediately() {
        stopTicking();
        removeAll();
    }

    public Material hitboxIcon() {
        return Material.ARMOR_STAND;
    }
}
