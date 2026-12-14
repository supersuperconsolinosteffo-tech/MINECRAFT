package dev.maceroulette.listener;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.game.GameManager;
import org.bukkit.Material;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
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
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import dev.maceroulette.core.CombatRules;
import dev.maceroulette.core.GameState;
import dev.maceroulette.core.QueueLeavePolicy;
import dev.maceroulette.core.NetworkHubCommand;
import dev.maceroulette.util.RayCast;
import org.bukkit.damage.DamageSource;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.entity.WindCharge;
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

    private boolean route(Player player, Runnable callback) {
        if (player == null || plugin.matches() == null) return false;
        var instance = plugin.matches().forPlayer(player);
        if (instance == null || plugin.currentInstance() == instance) return false;
        instance.run(callback);
        return true;
    }

    // ------------------------------------------------------------------ combat

    /** Barriers are collision-proof in Spectator mode, so also enforce their inner cube limits. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSpectatorMove(PlayerMoveEvent event) {
        if (event instanceof PlayerTeleportEvent) return;
        Player player = event.getPlayer();
        var owner = plugin.matches().forPlayer(player);
        if (owner == null) return;
        if (!owner.game().isEliminated(player)) return;
        owner.run(() -> {
            org.bukkit.Location destination = event.getTo();
            if (destination == null) return;
            if (destination.getWorld() == null || !destination.getWorld().equals(owner.arena().world())) {
                event.setTo(event.getFrom());
                return;
            }
            org.bukkit.Location clamped = owner.arena().clampSpectatorBoundary(destination);
            if (clamped != null && (clamped.getX() != destination.getX()
                    || clamped.getY() != destination.getY() || clamped.getZ() != destination.getZ())) {
                event.setTo(clamped);
            }
        });
    }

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
    /**
     * Mirrors every arm swing on the player's clone.
     *
     * <p>Registered separately from {@link #onSwing} on purpose: this handler only sends a cosmetic
     * animation packet for the fake entity, while {@link #onSwing} is the gameplay ray-cast. Keeping
     * them apart means a visual animation can never be mistaken for an attack - no damage, no hit
     * detection, no attempt is spent, no round state changes.</p>
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onSwingVisual(PlayerAnimationEvent event) {
        if (route(event.getPlayer(), () -> onSwingVisual(event))) return;
        if (event.getAnimationType() != PlayerAnimationType.ARM_SWING) {
            return;
        }
        plugin.clones().animateSwing(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSwing(PlayerAnimationEvent event) {
        if (route(event.getPlayer(), () -> onSwing(event))) return;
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
        Player attackerPlayer = event.getDamager() instanceof Player attackerCandidate ? attackerCandidate : null;
        Player victimPlayer = event.getEntity() instanceof Player victimCandidate ? victimCandidate : null;
        var attackerMatch = attackerPlayer == null ? null : plugin.matches().forPlayer(attackerPlayer);
        var victimMatch = victimPlayer == null ? null : plugin.matches().forPlayer(victimPlayer);
        if (attackerMatch != null && victimMatch != null && attackerMatch != victimMatch) {
            event.setCancelled(true);
            return;
        }
        Player actor = attackerPlayer != null ? attackerPlayer : victimPlayer;
        if (route(actor, () -> onDamageByEntity(event))) return;
        if (attackerPlayer != null && plugin.items().isQueueLeaveItem(
                attackerPlayer.getInventory().getItemInMainHand())) {
            event.setCancelled(true); // this rod is a control, never a weapon
            leaveQueueFromItem(attackerPlayer);
            return;
        }
        if (attackerPlayer != null && plugin.items().isHubReturnMace(
                attackerPlayer.getInventory().getItemInMainHand())) {
            event.setCancelled(true); // the lobby Mace is a command item, never a weapon
            return;
        }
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
            // Projectiles and explosions never eliminate anybody; the damage guard in onDamage()
            // keeps participants from dying to them.
            return;
        }
        if (!game.isInMatch() || !game.isParticipant(attacker)) {
            if (event.getEntity() instanceof Player victim && game.isParticipant(victim)
                    && !plugin.config().allowForeignDamage) {
                event.setCancelled(true);
            }
            return;
        }
        if (!game.isLivingPlayer(attacker)) {
            // Spectators and the eliminated cannot fight.
            event.setCancelled(true);
            return;
        }
        boolean victimIsLivingPlayer = event.getEntity() instanceof Player victim
                && game.isLivingPlayer(victim) && !victim.equals(attacker);
        CombatRules.Verdict verdict = CombatRules.evaluate(new CombatRules.Attack(
                game.isActiveAssassin(attacker),
                game.state() == GameState.ATTACK,
                game.attemptActive(),
                plugin.items().isMace(attacker.getInventory().getItemInMainHand()),
                victimIsLivingPlayer,
                causeOf(event),
                attacker.getFallDistance(),
                attacker.isGliding(),
                isMaceSmashDamage(event)));
        switch (verdict) {
            case VALID_SMASH -> {
                // A mace smash is the round's single attack: resolve it before vanilla damage is
                // applied, so exactly one elimination can ever come out of one smash.
                event.setCancelled(true);
                game.onMaceHit(attacker, (Player) event.getEntity());
            }
            case NORMAL_HIT -> {
                // Deliberately harmless: only a smash ends a round, and a plain hit must not burn
                // the assassin's single attempt either.
                event.setCancelled(true);
                plugin.ui().send(attacker, "round.needs-smash");
                plugin.ui().sound(attacker, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.5f, 0.7f);
            }
            case NOT_ASSASSIN -> {
                event.setCancelled(true);
                if (victimIsLivingPlayer) {
                    plugin.ui().send(attacker, "round.interference");
                    plugin.ui().sound(attacker, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.6f, 0.6f);
                }
            }
            case WRONG_ITEM -> {
                event.setCancelled(true);
                plugin.ui().send(attacker, "round.wrong-item");
            }
            default -> event.setCancelled(true);
        }
    }

    /** Groups a Bukkit damage cause into what the smash rule cares about. */
    private static CombatRules.Cause causeOf(EntityDamageEvent event) {
        return switch (event.getCause()) {
            case ENTITY_ATTACK -> CombatRules.Cause.MELEE;
            case ENTITY_SWEEP_ATTACK -> CombatRules.Cause.SWEEP;
            case PROJECTILE -> CombatRules.Cause.PROJECTILE;
            case ENTITY_EXPLOSION, BLOCK_EXPLOSION -> CombatRules.Cause.EXPLOSION;
            default -> CombatRules.Cause.ENVIRONMENTAL;
        };
    }

    /**
     * True when the running server itself tags this hit as {@code minecraft:mace_smash}.
     *
     * <p>Paper 1.21.1 has no such damage type (both a normal hit and a smash are
     * {@code minecraft:player_attack}), so this is a bonus signal for newer builds: when it is
     * present it is conclusive, when it is absent the fall-distance rule decides. The lookup is by
     * key at runtime, so the plugin never links against a field that does not exist here.</p>
     */
    private static boolean isMaceSmashDamage(EntityDamageEvent event) {
        try {
            DamageSource source = event.getDamageSource();
            if (source == null || source.getDamageType() == null) {
                return false;
            }
            var key = source.getDamageType().getKey();
            return key != null && "minecraft".equals(key.getNamespace())
                    && "mace_smash".equals(key.getKey());
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Damage protection for participants.
     *
     * <p>Participants are protected for the <b>whole</b> match, not only while the state machine
     * says "in match": during {@code ROUND_RESOLVING}, {@code SHRINKING} and {@code ENDING} the
     * arena keeps shrinking under the players' feet, and a fall that became lethal there used to
     * kill a player and eliminate them without any mace smash (observed live: the arena shrank out
     * from under a player who then died of fall damage).</p>
     *
     * <p>Nothing may kill a living participant: the only elimination is the scripted, verified mace
     * smash, so vanilla damage is cancelled outright. The knockback of a wind charge or a smash
     * explosion is applied by the game independently of the damage event.</p>
     *
     * <p><b>Priority matters.</b> This must run <em>after</em> {@link #onDamageByEntity}, which
     * decides whether a melee hit is a legal smash. Two handlers of the same priority run in an
     * order Bukkit does not define (it depends on the JVM's method-scan order), and this handler
     * cancels melee damage — so with both at {@code HIGH} a server restart could silently turn
     * every smash into "cancelled, no elimination" (observed exactly once, between two JVM
     * sessions of the same jar). {@code HIGHEST} makes the order explicit; because the smash
     * handler cancels what it resolves, this handler is simply skipped for a resolved hit
     * ({@code ignoreCancelled = true}) and only ever sees the damage nobody claimed.</p>
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player routed && route(routed, () -> onDamage(event))) return;
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        GameManager game = plugin.game();
        if (!game.isInMatch() || !game.isParticipant(player)) {
            return;
        }
        if (player.getGameMode() == org.bukkit.GameMode.SPECTATOR) {
            event.setCancelled(true);
            return;
        }
        // Blast damage (the wind charge the assassin throws and the shock wave of the mace smash) is
        // allowed, because the game applies the *knockback* inside the damage handling: cancelling
        // the event silently removes the jump the wind charge is for. It is never allowed to kill.
        EntityDamageEvent.DamageCause cause = event.getCause();
        boolean blast = cause == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION
                || cause == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION;
        // combat.allow-foreign-damage keeps its meaning: outsiders may hurt a participant (never
        // kill one) when the server admin opted in.
        boolean foreignHit = plugin.config().allowForeignDamage
                && cause == EntityDamageEvent.DamageCause.ENTITY_ATTACK;
        if (!(blast || foreignHit) || player.getHealth() - event.getFinalDamage() <= 1.0) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        if (route(event.getEntity(), () -> onDeath(event))) return;
        Player player = event.getEntity();
        GameManager game = plugin.game();
        event.getDrops().removeIf(plugin.items()::isProtectedItem);
        if (game.isInMatch() && game.isParticipant(player)) {
            // Only a verified mace smash eliminates a living player. A death during a match can
            // therefore only be something external (/kill, another plugin); the player is put back
            // on their feet instead of being eliminated.
            plugin.eliminations().handleUnexpectedDeath(player);
            event.setKeepInventory(true);
            event.getDrops().clear();
        }
    }

    // ------------------------------------------------------------------ items

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        if (route(event.getPlayer(), () -> onDrop(event))) return;
        ItemStack stack = event.getItemDrop().getItemStack();
        if (plugin.items().isProtectedItem(stack)) {
            event.setCancelled(true);
            return;
        }
        event.setCancelled(true);
        plugin.ui().send(event.getPlayer(),
                plugin.items().isGameSwap(stack) ? "item.swap.drop-denied" : "round.drop-denied");
    }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && route(player, () -> onPickup(event))) return;
        if (plugin.items().isProtectedItem(event.getItem().getItemStack())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onCraft(PrepareItemCraftEvent event) {
        if (!(event.getView().getPlayer() instanceof Player player)) return;
        var owner = plugin.matches().forPlayer(player);
        if (owner == null || !owner.game().isRunning()) return;
        owner.run(() -> {
            ItemStack result = event.getInventory().getResult();
            if (result != null && (result.getType() == Material.MACE
                    || result.getType() == Material.WIND_CHARGE)) {
                event.getInventory().setResult(null);
            }
        });
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player routed && route(routed, () -> onInventoryClick(event))) return;
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        InventoryType type = event.getView().getTopInventory().getType();
        boolean external = type != InventoryType.CRAFTING && type != InventoryType.PLAYER
                && type != InventoryType.WORKBENCH;
        ItemStack current = event.getCurrentItem();
        ItemStack cursor = event.getCursor();
        boolean protectedItemInvolved = plugin.items().isProtectedItem(current)
                || plugin.items().isProtectedItem(cursor)
                || event.getHotbarButton() >= 0
                && plugin.items().isProtectedItem(player.getInventory().getItem(event.getHotbarButton()));
        boolean offhandSwap = QueueLeavePolicy.isOffhandSwap(event.getClick(), event.getAction(),
                event.getHotbarButton());
        protectedItemInvolved = QueueLeavePolicy.blocksInventoryClick(protectedItemInvolved,
                plugin.items().isQueueLeaveItem(player.getInventory().getItemInOffHand()), offhandSwap);
        boolean targetsProtectedSlot = event.getClickedInventory() == player.getInventory()
                && (event.getSlot() == 0 || event.getSlot() == 8)
                && plugin.items().isProtectedItem(player.getInventory().getItem(event.getSlot()));
        if (protectedItemInvolved || targetsProtectedSlot || external && protectedItemInvolved) {
            event.setCancelled(true);
            player.updateInventory();
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        boolean dragProtected = plugin.items().isProtectedItem(event.getOldCursor());
        boolean touchesProtectedSlot = event.getRawSlots().stream().anyMatch(raw ->
                raw >= event.getView().getTopInventory().getSize()
                        && plugin.items().isProtectedItem(player.getInventory().getItem(
                                event.getView().convertSlot(raw))));
        if (dragProtected || touchesProtectedSlot) {
            event.setCancelled(true);
            player.updateInventory();
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onSwapHandItems(PlayerSwapHandItemsEvent event) {
        if (plugin.items().isProtectedItem(event.getMainHandItem())
                || plugin.items().isProtectedItem(event.getOffHandItem())) {
            event.setCancelled(true);
            event.getPlayer().updateInventory();
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryMove(InventoryMoveItemEvent event) {
        if (plugin.matches().hasGameItem(event.getItem()) || plugin.items().isProtectedItem(event.getItem())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryPickup(InventoryPickupItemEvent event) {
        if (plugin.items().isProtectedItem(event.getItem().getItemStack())) event.setCancelled(true);
    }

    // ------------------------------------------------------------------ interaction & world protection

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (route(event.getPlayer(), () -> onInteract(event))) return;
        Player player = event.getPlayer();
        ItemStack item = event.getItem();
        GameManager game = plugin.game();

        if (plugin.items().isQueueLeaveItem(item)) {
            event.setCancelled(true);
            QueueLeavePolicy.Click click = switch (event.getAction()) {
                case LEFT_CLICK_AIR -> QueueLeavePolicy.Click.LEFT_AIR;
                case LEFT_CLICK_BLOCK -> QueueLeavePolicy.Click.LEFT_BLOCK;
                case RIGHT_CLICK_AIR -> QueueLeavePolicy.Click.RIGHT_AIR;
                case RIGHT_CLICK_BLOCK -> QueueLeavePolicy.Click.RIGHT_BLOCK;
                default -> QueueLeavePolicy.Click.OTHER;
            };
            if (QueueLeavePolicy.handles(click)) leaveQueueFromItem(player);
            return;
        }
        if (item != null && plugin.items().isHubReturnMace(item)) {
            if (event.getAction() == Action.RIGHT_CLICK_AIR || event.getAction() == Action.RIGHT_CLICK_BLOCK) {
                event.setCancelled(true);
                if (event.getHand() == org.bukkit.inventory.EquipmentSlot.HAND) returnWithHubMace(player);
            }
            return;
        }
        if (item != null && plugin.items().isSpectatorAction(item)) {
            if (event.getAction() == Action.RIGHT_CLICK_AIR || event.getAction() == Action.RIGHT_CLICK_BLOCK) {
                event.setCancelled(true);
                if (event.getHand() == org.bukkit.inventory.EquipmentSlot.HAND) useSpectatorAction(player, item);
            }
            return;
        }
        if (item != null && plugin.items().isJoinCompass(item)) {
            if (event.getAction() == Action.RIGHT_CLICK_AIR || event.getAction() == Action.RIGHT_CLICK_BLOCK) {
                event.setCancelled(true);
                if (!player.hasPermission("maceroulette.play")) {
                    plugin.ui().send(player, "admin.no-permission");
                } else {
                    plugin.selectorMenu().open(player);
                }
            }
            return;
        }
        if (item != null && plugin.items().isGameSwap(item)) {
            // The swap item only ever reacts to a right-click of the main hand. Left clicks (which is
            // also what an attack is) never reach this branch, so the item cannot accidentally
            // trigger, and it can never attack either - a swap item in hand is not a mace, so the
            // combat handler refuses it as WRONG_ITEM.
            boolean rightClick = event.getAction() == Action.RIGHT_CLICK_AIR
                    || event.getAction() == Action.RIGHT_CLICK_BLOCK;
            if (!rightClick) {
                return;
            }
            // Cancel the vanilla use: the item is a plain, harmless material and must never place,
            // eat, throw or open anything. The swap itself is performed server-side below.
            event.setCancelled(true);
            if (event.getHand() != org.bukkit.inventory.EquipmentSlot.HAND) {
                return; // the off-hand copy of the same click; the main hand already handled it
            }
            // One entry point for both the item and /swap: SwapManager owns the one-use-per-match
            // check, the mirror maths and the item removal.
            plugin.swaps().requestSwap(player);
            return;
        }
        if (item != null && plugin.items().isGameWindCharge(item)
                && (event.getAction() == Action.RIGHT_CLICK_AIR || event.getAction() == Action.RIGHT_CLICK_BLOCK)) {
            // The wind charge is mobility only: it never consumes the mace attempt, but it must
            // actually leave the player's hand.
            //
            // Vanilla's chain for a block click is: useOn() -> PASS (a wind charge has no block
            // interaction) -> fall back to use() -> throw. Anything that turns the event into DENY
            // produces InteractionResult.FAIL, which *suppresses* that fallback - the throw is then
            // silently eaten. Cancelling the whole event (what the generic block protection below
            // does for every participant) is exactly why the charge never worked while aiming at
            // the arena floor, i.e. in almost every attempt.
            //
            // So for the assassin in the attack phase the event is left completely untouched and
            // vanilla does the throwing. Everybody else keeps the normal protection.
            boolean canThrow = game.isActiveAssassin(player) && game.state() == GameState.ATTACK
                    && game.isLivingPlayer(player);
            if (canThrow) {
                return;
            }
            event.setCancelled(true);
            return;
        }
        if (event.getAction() == Action.PHYSICAL) {
            if (plugin.matches().isInsideAnyArena(event.getClickedBlock() != null
                    ? event.getClickedBlock().getLocation() : player.getLocation(), false)) {
                event.setCancelled(true);
            }
            return;
        }
        if (game.isParticipant(player) && event.getAction() == Action.RIGHT_CLICK_BLOCK) {
            event.setCancelled(true);
            return;
        }
        if (event.getAction() == Action.LEFT_CLICK_BLOCK
                && plugin.matches().isInsideAnyArena(player.getLocation(), true)) {
            event.setCancelled(true);
        }
    }

    private void leaveQueueFromItem(Player player) {
        if (!plugin.matches().leaveQueued(player)) {
            // Clean a stale tagged copy, but never route /leave through GameManager's active-match path.
            plugin.items().removeQueueLeaveItem(player);
        }
    }

    private void returnWithHubMace(Player player) {
        var owner = plugin.matches().forPlayer(player);
        if (owner != null && owner.game().isQueued(player)) {
            if (!plugin.matches().leaveQueuedForExternalReturn(player)) {
                plugin.ui().send(player, "item.hub-return-command-failed");
                return;
            }
            // Queue removal updates membership, countdown and bossbar; purge the remaining controls
            // before handing the player to the network's own hub command.
            plugin.items().purge(player);
            dispatchNetworkHub(player);
            return;
        }
        if (owner != null && owner.game().isParticipant(player)) {
            if (!owner.game().isEliminated(player)) {
                // Never remove a living participant from an active match through a stale lobby item.
                plugin.ui().send(player, "item.hub-return-match-denied");
                return;
            }
            // Keep the spectator in a valid match state if the network command is absent or rejects it.
            if (!dispatchNetworkHub(player)) return;
            if (!plugin.matches().detachEliminatedForExternalReturn(player)) {
                plugin.getLogger().warning("[hub] Network /hub accepted for an eliminated player, but "
                        + "match spectator cleanup did not complete for " + player.getName() + ".");
            }
            return;
        }
        // A lobby player has no active match state to preserve. Never substitute the internal Mace hub.
        plugin.items().purge(player);
        dispatchNetworkHub(player);
    }

    private boolean dispatchNetworkHub(Player player) {
        try {
            if (NetworkHubCommand.dispatch(command -> {
                org.bukkit.event.player.PlayerCommandPreprocessEvent preprocess =
                        new org.bukkit.event.player.PlayerCommandPreprocessEvent(player, command);
                Bukkit.getPluginManager().callEvent(preprocess);
                return new NetworkHubCommand.PreprocessResult(preprocess.isCancelled(), preprocess.getMessage());
            }, command -> Bukkit.dispatchCommand(player, command))) return true;
        } catch (RuntimeException failure) {
            plugin.getLogger().log(java.util.logging.Level.WARNING,
                    "[hub] Could not dispatch the network hub command for " + player.getName() + ".", failure);
        }
        plugin.ui().send(player, "item.hub-return-command-failed");
        return false;
    }

    private void useSpectatorAction(Player player, ItemStack item) {
        if (plugin.items().isPlayAgain(item)) {
            if (plugin.matches().playAgain(player) == null) {
                plugin.ui().send(player, "spectator.play-again-unavailable");
            }
        } else if (plugin.items().isBackToLobby(item)
                && !plugin.matches().returnEliminatedToHub(player)) {
            plugin.ui().send(player, "spectator.back-unavailable");
        }
    }

    /**
     * Confirms a wind charge actually left the hand. Feedback is sent only from a real launch, so a
     * cancelled or refused use can never claim to have spent the charge, and the charge itself is
     * consumed by vanilla exactly once (no duplication path: the item is dropped by use, cannot be
     * picked up again and is purged when the round ends).
     */
    @EventHandler(ignoreCancelled = true)
    public void onProjectileLaunch(ProjectileLaunchEvent event) {
        if (event.getEntity().getShooter() instanceof Player routed
                && route(routed, () -> onProjectileLaunch(event))) return;
        if (!(event.getEntity() instanceof WindCharge)) {
            return;
        }
        if (!(event.getEntity().getShooter() instanceof Player player)) {
            return;
        }
        GameManager game = plugin.game();
        if (!game.isInMatch() || !game.isActiveAssassin(player)) {
            return;
        }
        plugin.ui().send(player, "round.wind-charge");
        plugin.ui().sound(player, org.bukkit.Sound.ENTITY_BREEZE_WIND_BURST, 0.8f, 1.2f);
    }

    @EventHandler
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        if (route(event.getPlayer(), () -> onInteractEntity(event))) return;
        // Right-clicking a player or an invisible clone hitbox must behave like right-clicking air:
        // normal clients aim at whatever is in front of them, and an entity cancels the block/air
        // interact event entirely.
        ItemStack hand = event.getPlayer().getInventory().getItemInMainHand();
        if (plugin.items().isQueueLeaveItem(hand)) {
            event.setCancelled(true);
            leaveQueueFromItem(event.getPlayer());
            return;
        }
        if (plugin.items().isHubReturnMace(hand) || plugin.items().isSpectatorAction(hand)) {
            event.setCancelled(true);
            if (event.getHand() == org.bukkit.inventory.EquipmentSlot.HAND) {
                if (plugin.items().isHubReturnMace(hand)) returnWithHubMace(event.getPlayer());
                else useSpectatorAction(event.getPlayer(), hand);
            }
            return;
        }
        if (plugin.items().isGameSwap(hand)) {
            event.setCancelled(true);
            if (event.getHand() == org.bukkit.inventory.EquipmentSlot.HAND) {
                plugin.swaps().requestSwap(event.getPlayer());
            }
            return;
        }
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
        if (event.getEntity() instanceof Player routed && route(routed, () -> onFood(event))) return;
        if (event.getEntity() instanceof Player player && plugin.game().isParticipant(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        if (route(event.getPlayer(), () -> onRespawn(event))) return;
        GameManager game = plugin.game();
        if (game.isInMatch() && game.isParticipant(event.getPlayer())) {
            org.bukkit.Location location = game.isLivingPlayer(event.getPlayer())
                    ? plugin.arena().clampInsideArena(event.getPlayer().getLocation(), 1.2)
                    : plugin.arena().spectatorLocation();
            if (location != null) {
                event.setRespawnLocation(location);
            }
        } else {
            var instance = plugin.matches().forPlayer(event.getPlayer());
            if (instance == null) instance = plugin.matches().primary();
            if (instance != null) {
                dev.maceroulette.game.MatchInstance owner = instance;
                owner.run(() -> {
                    if (owner.slot().lobbyConfigured() && owner.lobby().isUsable()) {
                        event.setRespawnLocation(owner.lobby().lobbyLocation());
                    }
                });
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                var current = plugin.matches().forPlayer(event.getPlayer());
                if (current == null) current = plugin.matches().primary();
                if (current != null) {
                    dev.maceroulette.game.MatchInstance owner = current;
                    owner.run(() -> owner.lobby().giveLobbyItems(event.getPlayer()));
                }
            });
        }
    }

    private boolean blockProtected(org.bukkit.Location location) {
        return location != null && plugin.matches() != null && plugin.matches().isProtected(location);
    }
}
