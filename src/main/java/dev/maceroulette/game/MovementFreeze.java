package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.util.Vector;

/**
 * Keeps living players exactly where the round formation put them while the mace chooses.
 *
 * <p>The lock is <em>derived from the state machine</em> ({@link
 * dev.maceroulette.core.GameState#isMovementLocked()}), not from a boolean that some code path has
 * to remember to clear: while the match is in {@code ROUND_INTRO}, {@code ASSASSIN_ANNOUNCE} or
 * {@code MACE_TRAVEL} the players are frozen, and the moment the state becomes {@code ATTACK} -
 * which happens only after the assassin received the mace and the wind charge - they can move
 * again. A periodic {@link #verify()} sweep also releases anybody who is no longer locked, so a
 * disconnect, an exception or an unexpected transition can never leave a player frozen.</p>
 *
 * <p>Frozen means: no walking, no sprinting, no jumping, no knockback drift. Turning the head is
 * still allowed (it changes nothing about the formation) and the plugin's own teleports keep
 * working - they are routed through {@link #teleport(Player, Location)} and allowed explicitly;
 * any sufficiently large jump is accepted as a server-side teleport as well.</p>
 */
public final class MovementFreeze implements Listener {

    /** How far a player may be moved in one step before it is treated as a server teleport. */
    private static final double TELEPORT_DISTANCE = 1.5;

    private final MaceRoulettePlugin plugin;
    private final MatchInstance owner;
    /** Walk/fly speed the player had before the lock, restored on release. */
    private final Map<UUID, Float> savedWalkSpeed = new HashMap<>();
    private final Map<UUID, Float> savedFlySpeed = new HashMap<>();
    /** Position the player is being held at; also the reference for the teleport escape hatch. */
    private final Map<UUID, Location> anchors = new HashMap<>();
    /** Destinations of our own teleports, so they are never mistaken for player movement. */
    private final Map<UUID, Location> expectedTeleports = new HashMap<>();
    private final Set<UUID> frozen = new HashSet<>();

    public MovementFreeze(MaceRoulettePlugin plugin) {
        this(plugin, null);
    }

    public MovementFreeze(MaceRoulettePlugin plugin, MatchInstance owner) {
        this.plugin = plugin;
        this.owner = owner;
    }

    /** True when the state machine currently forbids movement for this player. */
    public boolean shouldLock(Player player) {
        GameManager game = plugin.game();
        return game != null
                && game.state().isMovementLocked()
                && game.isInMatch()
                && game.isLivingPlayer(player);
    }

    /** Freezes every currently living participant (used at the start of a round). */
    public void lockLivingPlayers() {
        GameManager game = plugin.game();
        if (game == null || game.session() == null) {
            return;
        }
        for (UUID uuid : game.livingPlayers()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                lock(player);
            }
        }
        verify();
    }

    /** Freezes one player. Idempotent. */
    public void lock(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (frozen.contains(uuid)) {
            anchors.put(uuid, player.getLocation().clone());
            return;
        }
        savedWalkSpeed.put(uuid, player.getWalkSpeed());
        savedFlySpeed.put(uuid, player.getFlySpeed());
        frozen.add(uuid);
        anchors.put(uuid, player.getLocation().clone());
        player.setWalkSpeed(0.0f);
        player.setFlySpeed(0.0f);
        player.setSprinting(false);
        if (player.isFlying()) {
            player.setFlying(false);
        }
        player.setFallDistance(0.0f);
        player.setVelocity(new Vector(0.0, 0.0, 0.0));
    }

    /** Releases one player and restores the speeds they had before the lock. */
    public void release(Player player) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (!frozen.remove(uuid)) {
            anchors.remove(uuid);
            expectedTeleports.remove(uuid);
            return;
        }
        anchors.remove(uuid);
        expectedTeleports.remove(uuid);
        Float walk = savedWalkSpeed.remove(uuid);
        Float fly = savedFlySpeed.remove(uuid);
        if (player.isOnline()) {
            player.setWalkSpeed(walk == null ? 0.2f : walk);
            player.setFlySpeed(fly == null ? 0.1f : fly);
        }
    }

    /** Releases every frozen player. Safe to call at any time, from any phase. */
    public void releaseAll() {
        for (UUID uuid : new HashSet<>(frozen)) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.isOnline()) {
                release(player);
            } else {
                // Offline: drop the bookkeeping, there is no speed to restore.
                forget(uuid);
            }
        }
        frozen.clear();
        anchors.clear();
        expectedTeleports.clear();
        savedWalkSpeed.clear();
        savedFlySpeed.clear();
    }

    /** Drops every trace of a player that is no longer online. */
    private void forget(UUID uuid) {
        frozen.remove(uuid);
        savedWalkSpeed.remove(uuid);
        savedFlySpeed.remove(uuid);
        anchors.remove(uuid);
        expectedTeleports.remove(uuid);
    }

    /**
     * Teleports a player even while they are frozen. The destination is registered first so the
     * move event lets this exact step through.
     */
    public void teleport(Player player, Location destination) {
        if (player == null || destination == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        boolean locked = frozen.contains(uuid);
        if (locked) {
            expectedTeleports.put(uuid, destination.clone());
            anchors.put(uuid, destination.clone());
        }
        player.teleport(destination);
        if (locked) {
            player.setVelocity(new Vector(0.0, 0.0, 0.0));
            player.setFallDistance(0.0f);
        }
    }

    /** True when the player is currently held in place. */
    public boolean isFrozen(Player player) {
        return player != null && frozen.contains(player.getUniqueId());
    }

    /** Number of players currently frozen (diagnostics and tests). */
    public int frozenCount() {
        return frozen.size();
    }

    /**
     * Safety sweep: releases players whose lock no longer applies and keeps the anchors of the
     * others in sync. Called from the plugin's 10-tick safety task, so a missed release can never
     * leave somebody unable to move.
     */
    public void verify() {
        if (frozen.isEmpty()) {
            return;
        }
        for (UUID uuid : new HashSet<>(frozen)) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline()) {
                forget(uuid);
            } else if (!shouldLock(player)) {
                release(player);
            }
        }
    }

    // ------------------------------------------------------------------ events

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (owner != null && plugin.matches().forPlayer(player) != owner) return;
        if (owner != null && plugin.currentInstance() != owner) {
            owner.run(() -> onMove(event));
            return;
        }
        UUID uuid = player.getUniqueId();
        if (!frozen.contains(uuid)) {
            return;
        }
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null) {
            return;
        }
        // The state changed (round resolved, player eliminated, match ended): stop holding them
        // immediately instead of waiting for the safety sweep.
        if (!shouldLock(player)) {
            release(player);
            return;
        }
        // Our own teleport (formation reform, revive) - let it through and re-anchor there.
        Location expected = expectedTeleports.remove(uuid);
        if (expected != null && expected.getWorld() == to.getWorld()
                && expected.distanceSquared(to) < 0.01) {
            anchors.put(uuid, to.clone());
            return;
        }
        double dx = to.getX() - from.getX();
        double dy = to.getY() - from.getY();
        double dz = to.getZ() - from.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        if (horizontal < 1.0E-4 && Math.abs(dy) < 1.0E-4) {
            return; // looking around only
        }
        // A server-side teleport performed by something else (another plugin, /tp, a revive).
        Location anchor = anchors.get(uuid);
        if (anchor != null && anchor.getWorld() == to.getWorld()
                && Math.max(horizontal, Math.abs(dy)) > TELEPORT_DISTANCE) {
            anchors.put(uuid, to.clone());
            return;
        }
        if (horizontal < 1.0E-4 && dy < 0.0) {
            // Falling straight down: allow gravity so nobody hovers, but no horizontal travel.
            Location fall = from.clone();
            fall.setY(to.getY());
            fall.setDirection(to.getDirection());
            event.setTo(fall);
            player.setVelocity(new Vector(0.0, player.getVelocity().getY(), 0.0));
            return;
        }
        // Anything else (walking, sprinting, jumping, knockback) is undone.
        Location stay = from.clone();
        stay.setDirection(to.getDirection());
        event.setTo(stay);
        player.setFallDistance(0.0f);
        Vector velocity = player.getVelocity();
        if (velocity.getX() != 0.0 || velocity.getZ() != 0.0) {
            player.setVelocity(new Vector(0.0, Math.min(0.0, velocity.getY()), 0.0));
        }
    }
}
