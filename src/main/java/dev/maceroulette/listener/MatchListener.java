package dev.maceroulette.listener;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.game.GameManager;
import org.bukkit.Material;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import dev.maceroulette.core.GameState;
import dev.maceroulette.util.RayCast;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;

/**
 * Combat rules, item protection and world protection.
 *
 * <p>Damage validation never relies on what the client shows: only the server-side participant
 * set, the active assassin and the authoritative item in hand decide whether a hit counts.</p>
 */
public final class MatchListener implements Listener {

    private final MaceRoulettePlugin plugin;

    public MatchListener(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ combat

    /** Reach used for the swing test; matches the vanilla survival attack range. */
    private static final double ATTACK_REACH = 3.2;

    /**
     * Detects "the assassin hit a mirror image" from the arm swing itself.
     *
     * <p>Server-side damage events are not a reliable signal for this: whether an invisible hitbox
     * entity may be attacked depends on the entity type, the game mode and the server build, and a
     * client can legitimately be unable to report a hit on a stand even though the mace visibly
     * connected. The swing packet, however, is always sent, so the authoritative clone position is
     * ray-cast here. Real players are resolved by {@link #onDamageByEntity} as usual, so this
     * handler only ever ends the round when a clone is the nearest thing in front of the mace.</p>
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSwing(PlayerAnimationEvent event) {
        if (event.getAnimationType() != PlayerAnimationType.ARM_SWING) {
            return;
        }
        GameManager game = plugin.game();
        if (game.state() != GameState.ATTACK || !game.isRunning()) {
            return;
        }
        Player attacker = event.getPlayer();
        if (!game.isLivingPlayer(attacker) || !game.isActiveAssassin(attacker)) {
            return;
        }
        if (!plugin.items().isMace(attacker.getInventory().getItemInMainHand())) {
            return;
        }
        Location eye = attacker.getEyeLocation();
        Vector direction = eye.getDirection().normalize();
        double nearest = ATTACK_REACH;
        boolean playerInFront = false;
        for (UUID id : game.livingPlayers()) {
            Player other = Bukkit.getPlayer(id);
            if (other == null || other.equals(attacker) || !other.getWorld().equals(eye.getWorld())) {
                continue;
            }
            double d = bodyDistance(eye, direction, other.getLocation(), nearest);
            if (d >= 0) {
                playerInFront = true;
                nearest = d;
            }
        }
        if (playerInFront) {
            // A real player is in front of the mace: the damage event decides that hit.
            return;
        }
        for (Map.Entry<UUID, Location> entry : plugin.clones().cloneLocations().entrySet()) {
            Location mirror = entry.getValue();
            if (mirror == null || !eye.getWorld().equals(mirror.getWorld())) {
                continue;
            }
            double d = bodyDistance(eye, direction, mirror, nearest);
            if (d >= 0 && d <= nearest) {
                nearest = d;
                game.onCloneHit(attacker);
                return;
            }
        }
    }

    private static double bodyDistance(Location eye, Vector direction, Location feet, double maxDistance) {
        Vector[] box = RayCast.bodyBox(feet, 0.6, 1.8);
        return RayCast.boxDistance(eye.toVector(), direction, box[0], box[1], maxDistance);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamageByEntity(EntityDamageByEntityEvent event) {
        GameManager game = plugin.game();
        if (event.getEntity() instanceof ArmorStand stand && plugin.clones().isCloneHitbox(stand)) {
            event.setCancelled(true);
            if (event.getDamager() instanceof Player attacker && game.isActiveAssassin(attacker)
                    && game.state() == GameState.ATTACK && plugin.items().isMace(
                    attacker.getInventory().getItemInMainHand())) {
                game.onCloneHit(attacker);
            }
            return;
        }
        if (!(event.getDamager() instanceof Player attacker)) {
            return;
        }
        if (!game.isRunning() || !game.isParticipant(attacker)) {
            if (event.getEntity() instanceof Player victim && game.isParticipant(victim)
                    && !plugin.config().allowForeignDamage) {
                event.setCancelled(true);
            }
            return;
        }
        if (!game.isLivingPlayer(attacker)) {
            event.setCancelled(true);
            return;
        }
        boolean victimIsLivingPlayer = event.getEntity() instanceof Player victim
                && game.isLivingPlayer(victim) && !victim.equals(attacker);
        if (game.state() != GameState.ATTACK || !game.isActiveAssassin(attacker)) {
            event.setCancelled(true);
            if (victimIsLivingPlayer) {
                plugin.ui().send(attacker, "round.interference");
                plugin.ui().sound(attacker, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.6f, 0.6f);
            }
            return;
        }
        ItemStack hand = attacker.getInventory().getItemInMainHand();
        if (!plugin.items().isMace(hand)) {
            event.setCancelled(true);
            plugin.ui().send(attacker, "round.wrong-item");
            return;
        }
        // A mace swing is the one attack of this round: resolve it before vanilla damage is applied
        // so exactly one elimination can ever come out of it.
        event.setCancelled(true);
        if (victimIsLivingPlayer) {
            game.onMaceHit(attacker, (Player) event.getEntity());
        } else {
            game.resolveRound(dev.maceroulette.game.RoundOutcome.HIT_CLONE, null, null);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        GameManager game = plugin.game();
        if (!game.isRunning() || !game.isParticipant(player)) {
            return;
        }
        EntityDamageEvent.DamageCause cause = event.getCause();
        boolean allowed = cause == EntityDamageEvent.DamageCause.ENTITY_ATTACK
                || cause == EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK
                || cause == EntityDamageEvent.DamageCause.PROJECTILE
                || cause == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION
                || cause == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION
                || cause == EntityDamageEvent.DamageCause.THORNS;
        if (!allowed) {
            // Fall damage, void, fire, ... never decides a Mace Roulette round.
            event.setCancelled(true);
            return;
        }
        if (player.getHealth() - event.getFinalDamage() <= 1.0 && !(event instanceof EntityDamageByEntityEvent)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        GameManager game = plugin.game();
        event.getDrops().removeIf(plugin.items()::isGameItem);
        if (game.isRunning() && game.isParticipant(player)) {
            event.setKeepInventory(false);
            plugin.eliminations().handleNaturalDeath(player);
        }
    }

    // ------------------------------------------------------------------ items

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        ItemStack stack = event.getItemDrop().getItemStack();
        if (!plugin.items().isGameItem(stack)) {
            return;
        }
        event.setCancelled(true);
        plugin.ui().send(event.getPlayer(), "round.drop-denied");
    }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (plugin.items().isGameItem(event.getItem().getItemStack())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onCraft(PrepareItemCraftEvent event) {
        if (!plugin.game().isRunning()) {
            return;
        }
        ItemStack result = event.getInventory().getResult();
        if (result == null) {
            return;
        }
        if (result.getType() == Material.MACE || result.getType() == Material.WIND_CHARGE) {
            event.getInventory().setResult(null);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        InventoryType type = event.getView().getTopInventory().getType();
        boolean external = type != InventoryType.CRAFTING && type != InventoryType.PLAYER
                && type != InventoryType.WORKBENCH;
        ItemStack current = event.getCurrentItem();
        ItemStack cursor = event.getCursor();
        boolean involvesGameItem = plugin.items().isGameItem(current) || plugin.items().isGameItem(cursor);
        if (external && involvesGameItem) {
            event.setCancelled(true);
            player.updateInventory();
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryMove(InventoryMoveItemEvent event) {
        if (plugin.items().isGameItem(event.getItem())) {
            event.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ interaction & world protection

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        ItemStack item = event.getItem();
        GameManager game = plugin.game();

        if (item != null && plugin.items().isJoinCompass(item)) {
            if (event.getAction() == Action.RIGHT_CLICK_AIR || event.getAction() == Action.RIGHT_CLICK_BLOCK) {
                event.setCancelled(true);
                plugin.ui().send(player, "lobby.joined-via-compass");
                game.join(player);
            }
            return;
        }
        if (item != null && plugin.items().isGameWindCharge(item)
                && (event.getAction() == Action.RIGHT_CLICK_AIR || event.getAction() == Action.RIGHT_CLICK_BLOCK)) {
            if (game.isActiveAssassin(player)) {
                // Mobility only: using the wind charge never consumes the single mace attempt,
                // the attack window and the mace hit/miss decide the round.
                plugin.ui().send(player, "round.wind-charge");
            }
        }
        if (event.getAction() == Action.PHYSICAL) {
            if (plugin.arena().isInsideArena(event.getClickedBlock() != null
                    ? event.getClickedBlock().getLocation() : player.getLocation())) {
                event.setCancelled(true);
            }
            return;
        }
        if (game.isParticipant(player) && event.getAction() == Action.RIGHT_CLICK_BLOCK) {
            event.setCancelled(true);
            return;
        }
        if (event.getAction() == Action.LEFT_CLICK_BLOCK && plugin.arena().isInsideArenaColumns(player.getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        if (plugin.clones().isCloneHitbox(event.getRightClicked())) {
            event.setCancelled(true);
            return;
        }
        if (plugin.maceManager().isDisplayEntity(event.getRightClicked())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (blockProtected(event.getBlock().getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        if (blockProtected(event.getBlock().getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onFood(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player && plugin.game().isParticipant(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        if (plugin.game().isRunning() && plugin.game().isParticipant(event.getPlayer())) {
            org.bukkit.Location location = plugin.arena().spectatorLocation();
            if (location != null) {
                event.setRespawnLocation(location);
            }
        } else if (plugin.lobby().isBuilt()) {
            event.setRespawnLocation(plugin.lobby().lobbyLocation());
        }
    }

    private boolean blockProtected(org.bukkit.Location location) {
        if (location == null || !plugin.config().protectArena) {
            return false;
        }
        if (plugin.game().isRunning() && plugin.arena().isInsideArenaColumns(location)) {
            return true;
        }
        return plugin.lobby().isInLobby(location);
    }
}
