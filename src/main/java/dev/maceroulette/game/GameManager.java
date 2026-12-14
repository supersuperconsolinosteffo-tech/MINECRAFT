package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.CircleGeometry;
import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.core.GameState;
import dev.maceroulette.core.MatchSession;
import dev.maceroulette.core.SpawnPoint;
import dev.maceroulette.core.StartPolicy;
import dev.maceroulette.core.Vec2;
import dev.maceroulette.core.StateMachine;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

/**
 * Orchestrates a whole match: queue, countdown, arena preparation, rounds, mace delivery,
 * attack window, elimination handling, shrinking, victory and cleanup.
 *
 * <p>All transitions go through {@link StateMachine} and all round resolutions through a single
 * guard, so duplicate callbacks (two damage events, a timeout racing a hit, a disconnect during
 * the animation) can never end a round twice or eliminate two players for one attempt.</p>
 */
public final class GameManager {

    private final MaceRoulettePlugin plugin;
    private final MatchInstance owner;
    private final StateMachine state;
    private final Set<UUID> queue = new LinkedHashSet<>();
    private final Set<BukkitTask> tasks = new LinkedHashSet<>();
    private final Random random = new Random();
    private MatchSession session;
    private int countdownRemaining;
    private BukkitTask countdownTask;
    private BukkitTask attackTask;
    private BukkitTask resetRetryTask;
    /**
     * Wall-clock deadline of the current attack phase, in {@link System#currentTimeMillis()}.
     *
     * <p>The scheduled {@link #attackTask} is the primary timer, but a round must never be able to
     * hang on a task that was lost (one such hang was observed live: the mace was delivered, the
     * timeout never fired and the round only ended when the admin cancelled the match). {@link
     * #tick()} therefore derives the deadline from the match state as well - the same approach the
     * movement freeze uses - so the timeout is guaranteed by two independent mechanisms.</p>
     */
    private long attackDeadlineMillis;
    private boolean roundFinalised = true;
    private boolean cleaningUp;
    /** Retained across cleanup retries so already-restored players still receive their hub return. */
    private final Set<UUID> cleanupReturnPlayers = new LinkedHashSet<>();

    public GameManager(MaceRoulettePlugin plugin) {
        this(plugin, null);
    }

    public GameManager(MaceRoulettePlugin plugin, MatchInstance owner) {
        this.plugin = plugin;
        this.owner = owner;
        this.state = new StateMachine(message -> plugin.getLogger().warning("[state #"
                + (owner == null ? 0 : owner.id()) + "] " + message));
    }

    // ------------------------------------------------------------------ accessors

    public GameState state() {
        return state.current();
    }

    public StateMachine stateMachine() {
        return state;
    }

    public MatchSession session() {
        return session;
    }

    public Set<UUID> queue() {
        return Set.copyOf(queue);
    }

    /** Only WAITING and COUNTDOWN queues accept admissions; cleanup must have completed. */
    public boolean canAccept() {
        return !cleaningUp && (owner == null || owner.resetBarrierComplete() && owner.ready())
                && session == null && queue.size() < plugin.config().maxPlayers
                && state.isAny(GameState.WAITING, GameState.COUNTDOWN);
    }

    public boolean isRunning() {
        return session != null && state.current().isInMatch();
    }

    /**
     * True whenever a match exists, including the inter-round phases ({@code ROUND_RESOLVING},
     * {@code SHRINKING}, {@code ENDING}) where the arena is still live and players are still
     * standing on it. Damage protection and "is this player part of the match" checks must use
     * this, not {@link #isRunning()}: while the arena shrinks the players are very much in the
     * match even though the state machine has left the attack phases.
     */
    public boolean isInMatch() {
        return session != null;
    }

    /** True while the current round still has its single, unconsumed attempt. */
    public boolean attemptActive() {
        return session != null && session.attemptActive();
    }

    public boolean isQueued(Player player) {
        return queue.contains(player.getUniqueId());
    }

    public boolean isParticipant(Player player) {
        return session != null && session.isParticipant(player.getUniqueId());
    }

    public boolean isLivingPlayer(Player player) {
        return session != null && session.isLiving(player.getUniqueId());
    }

    public boolean isEliminated(Player player) {
        return session != null && session.isEliminated(player.getUniqueId());
    }

    /** Removes a spectator who chose a lobby navigation action from this match's audience/membership. */
    public boolean detachEliminatedSpectator(UUID uuid) {
        if (session == null || !session.leaveEliminated(uuid)) return false;
        Player player = Bukkit.getPlayer(uuid);
        if (player != null) {
            plugin.freeze().release(player);
            plugin.ui().hideBossBar(player);
        }
        plugin.eliminations().forget(uuid);
        return true;
    }

    public void rejoinDetachedEliminated(UUID uuid) {
        if (session != null && session.rejoinDetachedEliminated(uuid)) {
            plugin.eliminations().remember(uuid);
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) plugin.eliminations().sendToSpectator(player);
        }
    }

    public Optional<UUID> assassinId() {
        return session == null ? Optional.empty() : session.assassin();
    }

    public boolean isActiveAssassin(Player player) {
        return session != null && session.isActiveAssassin(player.getUniqueId());
    }

    // ------------------------------------------------------------------ queue

    public void join(Player player) {
        if (!player.hasPermission("maceroulette.play")) {
            plugin.ui().send(player, "admin.no-permission");
            return;
        }
        if (session != null && session.isParticipant(player.getUniqueId())) {
            if (session.isEliminated(player.getUniqueId())) {
                plugin.ui().send(player, "join.eliminated");
            } else {
                plugin.ui().send(player, "join.already");
            }
            return;
        }
        if (session != null) {
            plugin.ui().send(player, "join.running");
            return;
        }
        if (queue.contains(player.getUniqueId())) {
            if (!plugin.items().giveQueueLeaveItem(player)) {
                plugin.ui().send(player, "join.queue-item-inventory-full");
            } else {
                plugin.ui().send(player, "join.already");
            }
            return;
        }
        if (queue.size() >= plugin.config().maxPlayers) {
            plugin.ui().send(player, "join.full");
            return;
        }
        queue.add(player.getUniqueId());
        if (player.getGameMode() == GameMode.SPECTATOR) {
            player.setGameMode(GameMode.ADVENTURE);
        }
        if (!plugin.lobby().isInLobby(player.getLocation())) {
            plugin.lobby().teleport(player);
        }
        plugin.lobby().giveLobbyItems(player);
        if (!plugin.items().giveQueueLeaveItem(player)) {
            queue.remove(player.getUniqueId());
            plugin.ui().send(player, "join.queue-item-inventory-full");
            return; // never admit someone without their queue-leave control or replace their item
        }
        plugin.ui().send(player, "join.success",
                "current", String.valueOf(queue.size()),
                "max", String.valueOf(plugin.config().maxPlayers));
        // Both the action bar and the boss bar show the *capacity* (match.max-players), the same
        // number the chat line uses. The start minimum is still available as {min} for admins who
        // want to phrase a message around it.
        // The same numbers also have to be visible in the boss bar while the queue is filling up;
        // the bar is created for every queued player, not only for the one who joined last.
        plugin.ui().showBossBar(player, bossBarText());
        // One refresh for the whole queue: the player who just joined and everybody already waiting
        // see the same count, in the action bar and in the boss bar.
        refreshQueueDisplay();
        plugin.ui().sound(player, Sound.BLOCK_NOTE_BLOCK_PLING, 0.8f, 1.4f);
        tryStartCountdown();
    }

    public void leave(Player player) {
        UUID uuid = player.getUniqueId();
        if (session != null && session.isParticipant(uuid)) {
            if (session.isLiving(uuid)) {
                plugin.eliminations().eliminate(player, "leave.success", false);
            }
            plugin.ui().send(player, "leave.success");
            return;
        }
        if (!leaveQueued(player)) plugin.ui().send(player, "leave.not-in");
    }

    /** Queue-only leave path used by the hotbar item; it can never eliminate an active participant. */
    public boolean leaveQueued(Player player) {
        return removeQueuedPlayer(player, true);
    }

    /** Queue removal for an external network return; no internal Mace Roulette teleport is attempted. */
    public boolean leaveQueuedForExternalReturn(Player player) {
        return removeQueuedPlayer(player, false);
    }

    private boolean removeQueuedPlayer(Player player, boolean returnToMaceLobby) {
        UUID uuid = player.getUniqueId();
        if (!queue.remove(uuid)) return false;
        plugin.items().removeQueueLeaveItem(player);
        plugin.ui().send(player, "leave.success");
        if (returnToMaceLobby && !plugin.returnPlayer(player)) {
            plugin.ui().send(player, "hub.fallback-unavailable");
        }
        plugin.ui().hideBossBar(player);
        if (state.is(GameState.COUNTDOWN) && queue.size() < plugin.config().minPlayers) {
            cancelCountdown("countdown.cancelled");
        }
        // The remaining players must see the smaller queue immediately.
        refreshQueueDisplay();
        return true;
    }

    private void clearQueue() {
        for (UUID uuid : List.copyOf(queue)) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) plugin.items().removeQueueLeaveItem(player);
        }
        queue.clear();
    }

    // ------------------------------------------------------------------ countdown

    private void tryStartCountdown() {
        if (!plugin.config().autoStart || session != null || !state.is(GameState.WAITING)) {
            return;
        }
        if (queue.size() < plugin.config().minPlayers) {
            return;
        }
        if (!state.transitionTo(GameState.COUNTDOWN)) {
            return;
        }
        countdownRemaining = plugin.config().startCountdownSeconds;
        plugin.ui().broadcast("countdown.start",
                "seconds", String.valueOf(countdownRemaining),
                "current", String.valueOf(queue.size()));
        updateBossBar();
        countdownTask = Bukkit.getScheduler().runTaskTimer(plugin, plugin.bindTask(() -> {
            if (!state.is(GameState.COUNTDOWN)) {
                return;
            }
            if (queue.size() < plugin.config().minPlayers) {
                cancelCountdown("countdown.cancelled");
                return;
            }
            countdownRemaining--;
            if (countdownRemaining <= 0) {
                if (countdownTask != null) {
                    countdownTask.cancel();
                    countdownTask = null;
                }
                startMatch();
                return;
            }
            if (countdownRemaining <= 5 || countdownRemaining % 10 == 0) {
                plugin.ui().broadcast("countdown.tick", "seconds", String.valueOf(countdownRemaining));
                for (UUID uuid : queue) {
                    Player player = Bukkit.getPlayer(uuid);
                    if (player != null) {
                        plugin.ui().sound(player, Sound.BLOCK_NOTE_BLOCK_HAT, 0.6f,
                                1.0f + (10 - Math.min(10, countdownRemaining)) * 0.05f);
                    }
                }
            }
            updateBossBar();
        }), 20L, 20L);
    }

    private void cancelCountdown(String messageKey) {
        if (countdownTask != null) {
            countdownTask.cancel();
            countdownTask = null;
        }
        if (state.transitionTo(GameState.WAITING)) {
            if (messageKey != null) {
                plugin.ui().broadcast(messageKey);
            }
        }
        updateBossBar();
    }

    // ------------------------------------------------------------------ match lifecycle

    /** Starts the match immediately (admin command); requires {@code match.min-players}. */
    public boolean start(org.bukkit.command.CommandSender sender) {
        return start(sender, false);
    }

    /**
     * Starts the match even when fewer than {@code match.min-players} are queued
     * ({@code /maceroulette forcestart}).
     *
     * <p>The two-real-player forced-start floor and the configured maximum are still enforced -
     * see {@link StartPolicy} for the pure policy.</p>
     */
    public boolean forceStart(org.bukkit.command.CommandSender sender) {
        if (cleaningUp || session != null || !state.isAny(GameState.WAITING, GameState.COUNTDOWN)) {
            sender.sendMessage(plugin.ui().messages().prefixed("admin.force-arena-not-waiting",
                    "arena", String.valueOf(owner == null ? 0 : owner.id())));
            return false;
        }
        List<Player> eligible = new ArrayList<>();
        for (UUID uuid : queue) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.isOnline()) eligible.add(player);
        }
        ConfigModel cfg = plugin.config();
        StartPolicy.Decision decision = StartPolicy.evaluate(eligible.size(), cfg.minPlayers,
                cfg.maxPlayers, true);
        if (decision != StartPolicy.Decision.START) {
            sender.sendMessage(forceStartRefusal(decision, eligible.size()));
            return false;
        }
        // Cancel before entering startMatch so the countdown callback cannot race a second start.
        if (countdownTask != null) {
            countdownTask.cancel();
            countdownTask = null;
        }
        return startMatch(true, StartPolicy.isBelowConfiguredMinimum(eligible.size(), cfg.minPlayers));
    }

    private boolean start(org.bukkit.command.CommandSender sender, boolean forced) {
        if (session != null) {
            sender.sendMessage(plugin.ui().messages().prefixed("join.running"));
            return false;
        }
        ConfigModel cfg = plugin.config();
        StartPolicy.Decision decision = StartPolicy.evaluate(queue.size(), cfg.minPlayers,
                cfg.maxPlayers, forced);
        if (decision != StartPolicy.Decision.START) {
            sender.sendMessage(startRefusal(decision));
            return false;
        }
        if (countdownTask != null) {
            countdownTask.cancel();
            countdownTask = null;
        }
        // A match started below the configured minimum is announced to everyone so the players
        // know why the arena opened early.
        boolean belowMinimum = StartPolicy.isBelowConfiguredMinimum(queue.size(), cfg.minPlayers);
        return startMatch(forced, belowMinimum);
    }

    private net.kyori.adventure.text.Component forceStartRefusal(StartPolicy.Decision decision, int eligible) {
        String arena = String.valueOf(owner == null ? 0 : owner.id());
        ConfigModel cfg = plugin.config();
        return switch (decision) {
            case NO_PLAYERS -> plugin.ui().messages().prefixed("admin.force-arena-empty", "arena", arena);
            case NEEDS_TWO -> plugin.ui().messages().prefixed("admin.force-arena-needs-two",
                    "arena", arena, "min", String.valueOf(StartPolicy.FORCE_MINIMUM),
                    "current", String.valueOf(eligible));
            case TOO_MANY -> plugin.ui().messages().prefixed("admin.force-arena-too-many",
                    "arena", arena, "max", String.valueOf(cfg.maxPlayers),
                    "current", String.valueOf(eligible));
            default -> startRefusal(decision);
        };
    }

    /** Human readable, unprompted reason for a refused start. */
    private net.kyori.adventure.text.Component startRefusal(StartPolicy.Decision decision) {
        ConfigModel cfg = plugin.config();
        return switch (decision) {
            case NO_PLAYERS -> plugin.ui().messages().prefixed("admin.no-players");
            case NEEDS_TWO -> plugin.ui().messages().prefixed("admin.force-needs-two",
                    "min", String.valueOf(StartPolicy.FORCE_MINIMUM));
            case TOO_MANY -> plugin.ui().messages().prefixed("admin.too-many-players",
                    "max", String.valueOf(cfg.maxPlayers), "current", String.valueOf(queue.size()));
            default -> plugin.ui().messages().prefixed("admin.players-not-enough",
                    "min", String.valueOf(cfg.minPlayers), "current", String.valueOf(queue.size()));
        };
    }

    private boolean startMatch() {
        return startMatch(false, false);
    }

    private boolean startMatch(boolean forced, boolean announceForced) {
        ConfigModel cfg = plugin.config();
        List<Player> players = new ArrayList<>();
        for (UUID uuid : queue) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.isOnline()) {
                players.add(player);
            }
        }
        // Re-check with the players that are actually online. The queue is kept on a refusal so the
        // admin can simply add players and try again.
        StartPolicy.Decision decision = StartPolicy.evaluate(players.size(), cfg.minPlayers,
                cfg.maxPlayers, forced);
        if (decision != StartPolicy.Decision.START) {
            plugin.ui().broadcastRaw(startRefusal(decision));
            state.transitionTo(GameState.WAITING);
            return false;
        }
        if (owner != null) {
            var boundaryConflict = plugin.matches().spectatorBoundaryConflict(owner.id());
            if (boundaryConflict.isPresent()) {
                plugin.ui().broadcast("match.boundary-conflict", "other",
                        String.valueOf(boundaryConflict.get().slotId()));
                if (state.is(GameState.COUNTDOWN)) cancelCountdown(null);
                return false; // reject before arena/player world state is changed
            }
            if (!owner.boundaries().canInstallSpectatorBoundary()) {
                plugin.ui().broadcast("match.boundary-unavailable");
                if (state.is(GameState.COUNTDOWN)) cancelCountdown(null);
                return false; // bounds, chunks and protected tile entities are checked before mutation
            }
        }
        clearQueue(); // remove all queue controls before player snapshots are captured
        if (!state.is(GameState.STARTING) && !state.transitionTo(GameState.STARTING)) {
            return false;
        }
        session = new MatchSession(cfg.maxPlayers, cfg.swapEnabled);
        for (Player player : players) {
            session.join(player.getUniqueId());
        }
        session.markStarted();
        plugin.eliminations().clear();
        roundFinalised = true;

        if (!plugin.arena().build(cfg.startingRadius)) {
            plugin.getLogger().severe("[game] Could not build the arena - aborting the match.");
            abortToWaiting("match.cancelled");
            return false;
        }
        List<Location> spawns = plugin.arena().spawnLocations(players.size(), cfg.startingRadius);
        for (Player player : players) {
            if (!plugin.playerStates().capture(player)) {
                plugin.getLogger().severe("[game] Could not persist a player snapshot; aborting before "
                        + "replacing any survival inventory.");
                abortToWaiting("match.cancelled");
                return false;
            }
        }
        for (int i = 0; i < players.size(); i++) {
            Player player = players.get(i);
            plugin.playerStates().enterMatchState(player);
            Location spawn = i < spawns.size() ? spawns.get(i) : plugin.arena().centerLocation();
            player.teleport(spawn);
            player.setFallDistance(0.0f);
        }
        syncSwapItems();
        if (announceForced) {
            plugin.ui().broadcast("match.forced-start",
                    "current", String.valueOf(players.size()),
                    "min", String.valueOf(cfg.minPlayers));
        }
        plugin.ui().broadcast("match.start", "players", String.valueOf(players.size()));
        plugin.clones().startTicking();
        for (Player player : players) {
            plugin.clones().spawnClone(player);
            plugin.ui().showBossBar(player, bossBarText());
        }
        if (!state.transitionTo(GameState.ROUND_INTRO)) {
            abortToWaiting("match.cancelled");
            return false;
        }
        if (owner != null) {
            if (!owner.boundaries().restoreWaitingBarrier() || !owner.boundaries().installSpectatorBoundary()) {
                plugin.getLogger().severe("[barrier] Could not safely activate the spectator boundary for slot #"
                        + owner.id() + "; aborting and restoring the match.");
                abortToWaiting("match.cancelled");
                return false;
            }
        }
        plugin.maceManager().showCenterDisplay();
        beginRound(true);
        return true;
    }

    /**
     * Puts every living player back on the alternating player/clone ring.
     *
     * <p>With N living players the ring has 2N slots: the players stand on the N consecutive slots
     * {@code 0..N-1} and their clones - which are always at {@code Q = 2C - P} - occupy the
     * opposite N slots. Because the layout is recomputed from the current living count on every
     * round, the formation stays valid while the match shrinks from 8 to 2 players.</p>
     */
    /**
     * The formation of the current round: which player stands on which slot, and how far the ring
     * was rotated. {@code null} between rounds.
     */
    private CircleGeometry.Formation formation;

    /**
     * The randomness behind the formations. Seeded from {@link System#nanoTime()} at startup and
     * reported in the log for every round, so a surprising round can be reproduced by starting the
     * server with {@code -Dmaceroulette.formationSeed=<seed>}.
     */
    private final java.util.Random formationRandom =
            new java.util.Random(formationSeed0());

    private long lastFormationSeed;

    private static long formationSeed0() {
        String override = System.getProperty("maceroulette.formationSeed");
        if (override != null) {
            try {
                return Long.parseLong(override.trim());
            } catch (NumberFormatException ignored) {
                // fall through to a fresh seed
            }
        }
        return System.nanoTime();
    }

    /** The formation of the round in progress (may be {@code null}). */
    public CircleGeometry.Formation formation() {
        return formation;
    }

    private void formRoundRing() {
        if (session == null) {
            return;
        }
        List<UUID> living = session.livingPlayers();
        if (living.isEmpty()) {
            formation = null;
            return;
        }
        // A fresh formation every round: the ring is rotated by a random angle *and* the living
        // players are shuffled over its player slots, so nobody can learn "the north slot is the
        // assassin" or recognize people by where they stood last round. The geometry itself is not
        // randomised - the 2N slots, their spacing and the mirror rule stay exactly as they are,
        // and every clone is still the reflection of its own owner.
        lastFormationSeed = formationRandom.nextLong();
        java.util.Random roundRandom = new java.util.Random(lastFormationSeed);
        CircleGeometry.Formation next = plugin.arena().formation(living, plugin.arena().currentRadius(),
                roundRandom);
        formation = next;
        plugin.getLogger().info("[arena] Round " + session.round() + " formation: " + living.size()
                + " players, angle offset " + String.format(java.util.Locale.ROOT, "%.1f",
                        Math.toDegrees(next.angleOffset()))
                + " deg, order " + formationOrder(next) + " (seed " + lastFormationSeed + ")");
        for (UUID uuid : living) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) {
                continue;
            }
            Location target = plugin.arena().locationOf(next, uuid);
            if (target == null) {
                continue;
            }
            plugin.freeze().teleport(player, target);
            player.setFallDistance(0.0f);
            player.setVelocity(new Vector(0.0, 0.0, 0.0));
            // Re-derive the clone from the new position immediately: the formation must be complete
            // before the freeze takes effect, not one tick later.
            plugin.clones().refresh(player);
        }
    }

    /** Compact log form of the assignment: {@code Alice@1 Bob@3 ...}. */
    private String formationOrder(CircleGeometry.Formation next) {
        StringBuilder out = new StringBuilder();
        for (UUID uuid : next.playerOrder()) {
            Player player = Bukkit.getPlayer(uuid);
            if (out.length() > 0) {
                out.append(' ');
            }
            out.append(player == null ? uuid.toString().substring(0, 8) : player.getName())
                    .append('@').append(next.playerOrder().indexOf(uuid));
        }
        return out.toString();
    }

    /** Verifies that a formation is complete and mirror-correct before a round starts. */
    private boolean formationValid(CircleGeometry.Formation candidate, List<UUID> living) {
        if (candidate == null || candidate.slots().size() != living.size()
                || candidate.playerOrder().size() != living.size()) {
            return false;
        }
        ConfigModel cfg = plugin.config();
        java.util.Set<String> playerSlots = new java.util.HashSet<>();
        java.util.Set<String> cloneSlots = new java.util.HashSet<>();
        double radius = cfg.spawnRadiusFor(plugin.arena().currentRadius());
        for (UUID uuid : living) {
            SpawnPoint slot = candidate.slotOf(uuid);
            if (slot == null) {
                return false;
            }
            // every player on the ring, at the same radius, on its own slot
            if (Math.abs(CircleGeometry.distance(new Vec2(slot.x(), slot.z()), cfg.center())
                    - radius) > 1.0E-6) {
                return false;
            }
            if (!playerSlots.add(String.format(java.util.Locale.ROOT, "%.3f:%.3f",
                    slot.x(), slot.z()))) {
                return false; // two players on one slot
            }
            // the clone is the mirror image, must be unique too, and must not share a player slot
            Vec2 clone = candidate.cloneOf(uuid, cfg.center());
            String key = String.format(java.util.Locale.ROOT, "%.3f:%.3f", clone.x(), clone.z());
            if (!cloneSlots.add(key)) {
                return false;
            }
            // the arena must stay safe: clone inside the platform, with the same margin as a player
            if (!CircleGeometry.inside(clone.x(), clone.z(), cfg.centerX, cfg.centerZ, radius + 1.0E-6)) {
                return false;
            }
        }
        for (String key : cloneSlots) {
            if (playerSlots.contains(key)) {
                return false; // a clone standing on another player's slot
            }
        }
        return true;
    }

    private void beginRound(boolean firstRound) {
        if (session == null) {
            return;
        }
        session.nextRound();
        roundFinalised = false;
        plugin.maceManager().showCenterDisplay();
        ConfigModel cfg = plugin.config();
        String round = String.valueOf(session.round());
        String radius = String.format("%.0f", plugin.arena().currentRadius());
        // Re-create the alternating player/clone ring for the players that are still alive. This
        // runs at the start of *every* round, so a round that started with players scattered all
        // over the arena still begins from the same deterministic formation.
        formRoundRing();
        // The formation must be complete and mirror-correct *before* the round continues: if it is
        // not, rebuild it once, and refuse to start the selection from a broken formation.
        if (!formationValid(formation, session.livingPlayers())) {
            plugin.getLogger().warning("[arena] Formation for round " + session.round()
                    + " failed validation - rebuilding it.");
            formRoundRing();
            if (!formationValid(formation, session.livingPlayers())) {
                plugin.getLogger().severe("[arena] Could not build a valid formation for round "
                        + session.round() + " - aborting the match.");
                abortToWaiting("match.cancelled");
                return;
            }
        }
        // Nobody moves again until the mace has actually handed the items over (ATTACK).
        plugin.freeze().lockLivingPlayers();
        for (UUID uuid : session.livingPlayers()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) {
                continue;
            }
            plugin.ui().title(player, "round.title", "round.subtitle",
                    "round", round, "radius", radius);
            plugin.ui().sound(player, Sound.BLOCK_BEACON_ACTIVATE, 0.7f, 1.3f);
            plugin.ui().swapIndicator(player, session.hasUsedSwap(uuid));
        }
        syncSwapItems();
        updateBossBar();
        long delay = firstRound ? 50L : 40L;
        later(delay, this::announceAssassin);
    }

    private void announceAssassin() {
        if (session == null || !state.is(GameState.ROUND_INTRO)) {
            return;
        }
        if (session.livingCount() <= 1) {
            resolveRound(RoundOutcome.MATCH_DECIDED, null, null);
            return;
        }
        if (!state.transitionTo(GameState.ASSASSIN_ANNOUNCE)) {
            return;
        }
        Optional<UUID> picked = session.selectAssassin(random, plugin.config().allowRepeatAssassin);
        if (picked.isEmpty()) {
            resolveRound(RoundOutcome.MATCH_DECIDED, null, null);
            return;
        }
        Player assassin = Bukkit.getPlayer(picked.get());
        plugin.ui().broadcast("round.choosing");
        for (Player player : onlineParticipants()) {
            plugin.ui().sound(player, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 0.7f, 0.8f);
        }
        updateBossBar();
        later(28L, () -> {
            if (!state.is(GameState.ASSASSIN_ANNOUNCE)) {
                return;
            }
            plugin.ui().broadcast("round.chosen", "player", assassin != null ? assassin.getName() : "?");
            if (assassin != null && assassin.isOnline()) {
                plugin.ui().title(assassin, "round.chosen-self-title", "round.chosen-self-subtitle");
                plugin.ui().sound(assassin, Sound.ENTITY_WITHER_SPAWN, 0.5f, 1.6f);
            }
            long delay = (long) Math.round(plugin.config().announceSeconds * 20.0);
            later(delay, () -> travelMace(assassin));
        });
    }

    private void travelMace(Player assassin) {
        if (session == null || !state.transitionTo(GameState.MACE_TRAVEL)) {
            return;
        }
        if (assassin == null || !assassin.isOnline()
                || !session.isActiveAssassin(assassin.getUniqueId())
                || !assassin.getUniqueId().equals(session.assassin().orElse(null))) {
            resolveRound(RoundOutcome.ASSASSIN_LEFT, null, null);
            return;
        }
        plugin.maceManager().animateTo(assassin, plugin.config().maceTravelSeconds,
                () -> deliverItems(assassin));
    }

    private void deliverItems(Player assassin) {
        if (session == null || !state.transitionTo(GameState.ATTACK)) {
            return;
        }
        if (assassin == null || !assassin.isOnline() || !session.attemptActive()) {
            resolveRound(RoundOutcome.ASSASSIN_LEFT, null, null);
            return;
        }
        plugin.items().purge(assassin);
        ItemStack mace = plugin.items().mace();
        ItemStack windCharge = plugin.items().windCharge();
        assassin.getInventory().setItem(0, mace);
        assassin.getInventory().setItem(1, windCharge);
        assassin.getInventory().setHeldItemSlot(0);
        assassin.updateInventory();
        plugin.ui().send(assassin, "round.delivered");
        plugin.ui().title(assassin, "round.delivered", "round.attack-begins");
        plugin.ui().broadcast("round.delivered-others", "player", assassin.getName());
        plugin.ui().sound(assassin, Sound.ITEM_TRIDENT_RETURN, 1.0f, 1.2f);
        plugin.ui().particles(assassin.getLocation(), Particle.ENCHANT, 25, 0.5, 0.8, 0.5, 0.1);
        // The mace and the wind charge are in the assassin's inventory and the state is ATTACK:
        // this is the exact synchronisation point at which everybody may move again.
        plugin.freeze().releaseAll();
        plugin.ui().swapIndicator(assassin, session.hasUsedSwap(assassin.getUniqueId()));
        if (!session.hasUsedSwap(assassin.getUniqueId())) {
            plugin.items().ensureSwapItem(assassin);
        }
        updateBossBar();

        long timeout = (long) Math.round(plugin.config().attackSeconds * 20.0);
        // Grace of five ticks: the scheduled task normally fires first, the safety tick only
        // steps in when it did not.
        attackDeadlineMillis = System.currentTimeMillis() + timeout * 50L + 250L;
        attackTask = later(timeout, () -> {
            if (state.is(GameState.ATTACK)) {
                resolveRound(RoundOutcome.TIMEOUT, null, null);
            }
        });
    }

    // ------------------------------------------------------------------ round resolution

    /**
     * Single entry point for ending the current round. Safe to call from any listener:
     * once a round is finalised, further calls are ignored.
     */
    public void resolveRound(RoundOutcome outcome, Player victim, Player killer) {
        if (roundFinalised || session == null) {
            return;
        }
        roundFinalised = true;
        cancelAttackTask();
        plugin.freeze().releaseAll();
        session.resolveRoundWithoutHit();
        if (!state.transitionTo(GameState.ROUND_RESOLVING)) {
            plugin.getLogger().warning("[game] Could not enter ROUND_RESOLVING from " + state.current());
        }
        plugin.maceManager().hideCenterDisplay();
        purgeParticipants();

        if (victim != null && outcome == RoundOutcome.HIT_REAL_PLAYER) {
            plugin.ui().broadcast("round.success",
                    "victim", victim.getName(),
                    "killer", killer != null ? killer.getName() : "?");
            Location location = victim.getLocation();
            plugin.ui().sound(location, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 1.0f, 1.0f);
            plugin.ui().particles(location, Particle.EXPLOSION_EMITTER, 1, 0.1);
            plugin.eliminations().eliminate(victim, null, false);
        } else {
            switch (outcome) {
                case HIT_CLONE -> {
                    plugin.ui().broadcast("round.hit-clone");
                    plugin.ui().broadcast("round.failed");
                }
                case TIMEOUT -> {
                    plugin.ui().broadcast("round.timeout");
                    plugin.ui().broadcast("round.failed");
                }
                case MATCH_DECIDED -> {
                    // no extra message: the win screen follows immediately
                }
                case ASSASSIN_LEFT, ASSASSIN_DIED -> {
                    plugin.ui().broadcast("round.failed");
                }
                default -> plugin.ui().broadcast("round.failed");
            }
            for (Player player : onlineParticipants()) {
                plugin.ui().sound(player, Sound.BLOCK_ANVIL_LAND, 0.5f, 0.7f);
            }
        }
        updateBossBar();
        long delay = (long) Math.round(plugin.config().roundTransitionSeconds * 20.0);
        later(delay, this::afterRound);
    }

    private void afterRound() {
        if (session == null) {
            return;
        }
        Optional<UUID> winner = session.winner();
        if (winner.isPresent()) {
            endMatch(winner.get());
            return;
        }
        if (session.livingCount() <= 0) {
            plugin.getLogger().warning("[game] No living players left - aborting the match.");
            abortToWaiting("match.cancelled");
            return;
        }
        shrinkAndContinue();
    }

    private void shrinkAndContinue() {
        if (!state.transitionTo(GameState.SHRINKING)) {
            return;
        }
        ConfigModel cfg = plugin.config();
        double before = plugin.arena().currentRadius();
        double after = Math.max(cfg.minRadius, before - cfg.shrinkPerRound);
        if (after < before - 1.0E-4) {
            plugin.ui().broadcast("arena.shrinking");
            for (Player player : onlineParticipants()) {
                plugin.ui().sound(player, Sound.BLOCK_BEACON_DEACTIVATE, 0.6f, 0.7f);
            }
            plugin.arena().shrink(after);
            clampLivingPlayers();
            plugin.ui().broadcast("arena.shrunk", "radius", String.format("%.0f", plugin.arena().currentRadius()));
        } else {
            plugin.ui().broadcast("arena.min-radius");
        }
        updateBossBar();
        long delay = (long) Math.round(cfg.shrinkSeconds * 20.0);
        later(delay, () -> {
            if (state.transitionTo(GameState.ROUND_INTRO)) {
                beginRound(false);
            }
        });
    }

    private void clampLivingPlayers() {
        if (session == null) {
            return;
        }
        for (UUID uuid : session.livingPlayers()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) {
                continue;
            }
            if (!plugin.arena().isInsideArena(player.getLocation())) {
                Location safe = plugin.arena().clampInsideArena(player.getLocation(), 1.2);
                player.teleport(safe);
                plugin.clones().refresh(player);
            }
        }
    }

    private void endMatch(UUID winnerId) {
        if (session == null) {
            return;
        }
        if (!state.isAny(GameState.ROUND_RESOLVING, GameState.SHRINKING, GameState.ROUND_INTRO,
                GameState.ASSASSIN_ANNOUNCE, GameState.MACE_TRAVEL, GameState.ATTACK)) {
            return;
        }
        if (!state.transitionTo(GameState.ENDING)) {
            return;
        }
        Player winner = Bukkit.getPlayer(winnerId);
        String name = winner != null ? winner.getName() : "A player";
        plugin.ui().broadcast("win.broadcast", "player", name);
        for (Player player : onlineParticipants()) {
            plugin.ui().title(player, "win.title", "win.subtitle", "player", name);
            plugin.ui().sound(player, Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.0f);
            plugin.ui().particles(player.getLocation().add(0, 1, 0), Particle.FIREWORK, 40, 0.8);
        }
        if (winner != null) {
            plugin.ui().send(winner, "win.you");
        }
        updateBossBar();
        later((long) Math.round(plugin.config().endingSeconds * 20.0), this::cleanupAndReset);
    }

    // ------------------------------------------------------------------ elimination hooks

    /** Called by {@link EliminationManager} after a player was removed from the living set. */
    public void onEliminationResolved(Player victim, boolean lastStanding) {
        if (session == null) {
            return;
        }
        boolean wasAssassin = session.assassin().map(uuid -> uuid.equals(victim.getUniqueId())).orElse(false);
        if (wasAssassin && state.isAny(GameState.ATTACK, GameState.MACE_TRAVEL)) {
            resolveRound(RoundOutcome.ASSASSIN_DIED, null, null);
            return;
        }
        if (lastStanding) {
            resolveRound(RoundOutcome.MATCH_DECIDED, null, null);
        }
    }

    /** Called by combat handling when the assassin's mace connects with a mirrored clone. */
    public void onCloneHit(Player assassin) {
        if (session == null || !session.isActiveAssassin(assassin.getUniqueId())) {
            return;
        }
        resolveRound(RoundOutcome.HIT_CLONE, null, null);
    }

    /** Called when the mace connects with a real, living opponent. */
    public void onMaceHit(Player assassin, Player victim) {
        if (session == null || !session.isActiveAssassin(assassin.getUniqueId())) {
            return;
        }
        if (!session.isLiving(victim.getUniqueId()) || victim.equals(assassin)) {
            return;
        }
        if (roundFinalised) {
            return;
        }
        resolveRound(RoundOutcome.HIT_REAL_PLAYER, victim, assassin);
    }

    // ------------------------------------------------------------------ cleanup

    /** Explicit operator retry for a match held behind a failed cleanup barrier. */
    public boolean retryCleanup() {
        if (owner == null || !owner.resetting()) return false;
        cleanupAndReset();
        return true;
    }

    private void cleanupAndReset() {
        if (cleaningUp) {
            return;
        }
        cancelResetRetry();
        cleaningUp = true;
        if (owner != null) owner.markResetting();
        cleanupReturnPlayers.addAll(plugin.playerStates().tracked());
        Set<UUID> returningPlayers = Set.copyOf(cleanupReturnPlayers);
        if (owner != null) plugin.matches().rememberCompleted(owner, returningPlayers);
        try {
            state.forceReset();
            cancelAllTasks();
            plugin.freeze().releaseAll();
            plugin.maceManager().cleanup();
            plugin.clones().clearImmediately();
            plugin.ui().destroyBossBar();
            plugin.items().purgeAll();
            if (!restoreParticipants()) {
                plugin.getLogger().severe("[game] Player restoration for match #" + (owner == null ? 0 : owner.id())
                        + " is incomplete; keeping the match RESETTING and retrying cleanup.");
                scheduleResetRetry();
                return;
            }
            if (owner != null && !owner.boundaries().restoreAll()) {
                plugin.getLogger().severe("[barrier] Boundary restoration for match #" + owner.id()
                        + " is incomplete; retaining its journals and retrying cleanup.");
                scheduleResetRetry();
                return;
            }
            plugin.arena().restore();
            if (!plugin.arena().isRestored()) {
                plugin.getLogger().severe("[game] Arena #" + (owner == null ? 0 : owner.id())
                        + " still has pending journal entries; keeping the match RESETTING and retrying cleanup.");
                scheduleResetRetry();
                return;
            }
            if (owner != null && owner.slot().generated() && !owner.boundaries().installWaitingBarrier()) {
                plugin.getLogger().severe("[barrier] Could not restore waiting-area containment for slot #"
                        + owner.id() + "; keeping it unavailable and retrying cleanup.");
                scheduleResetRetry();
                return;
            }
            // Return only after player, boundary and arena journals have all been restored.
            for (UUID uuid : returningPlayers) {
                Player player = Bukkit.getPlayer(uuid);
                if (player != null && !plugin.returnPlayer(player)) {
                    plugin.ui().send(player, "hub.fallback-unavailable");
                }
            }
            cleanupReturnPlayers.clear();
            if (session != null) {
                session.close();
                session = null;
            }
            clearQueue();
            roundFinalised = true;
            state.transitionTo(GameState.COMPLETE);
            if (!plugin.config().proxyLobbyServer.isEmpty()) {
                // Lobby inventory items belong to the remote lobby integration, not this backend.
            } else {
                for (UUID uuid : returningPlayers) {
                    Player player = Bukkit.getPlayer(uuid);
                    if (player != null) plugin.lobby().giveLobbyItems(player);
                }
            }
            updateBossBar();
        } catch (Throwable failure) {
            plugin.getLogger().log(java.util.logging.Level.SEVERE,
                    "[game] Cleanup for match #" + (owner == null ? 0 : owner.id())
                            + " failed; match remains non-allocatable and cleanup will retry.", failure);
            scheduleResetRetry();
            return;
        } finally {
            cleaningUp = false;
        }
        if (owner == null) {
            state.transitionTo(GameState.WAITING);
            tryStartCountdown();
            return;
        }
        Bukkit.getScheduler().runTask(plugin, plugin.bindTask(() -> {
            if (!state.transitionTo(GameState.WAITING)) return;
            owner.finishReset();
            plugin.matches().clearMembership(owner);
            tryStartCountdown();
        }));
    }

    private void scheduleResetRetry() {
        if (owner != null) owner.markResetting();
        cancelResetRetry();
        resetRetryTask = Bukkit.getScheduler().runTaskLater(plugin, plugin.bindTask(() -> {
            resetRetryTask = null;
            cleanupAndReset();
        }), 200L);
    }

    private void cancelResetRetry() {
        if (resetRetryTask != null) {
            resetRetryTask.cancel();
            resetRetryTask = null;
        }
    }

    /**
     * Hands the swap item to exactly the players who still own their swap, and takes it away from
     * everybody else.
     *
     * <p>Called when the match starts, at the start of every round (the previous round's cleanup
     * purges every game item) and after the assassin's items are delivered. It is idempotent, so a
     * player who already carries the item keeps the same stack.</p>
     */
    private void syncSwapItems() {
        if (session == null) {
            plugin.items().purgeAll();
            return;
        }
        for (UUID uuid : session.livingPlayers()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) {
                continue;
            }
            if (!plugin.config().swapEnabled || session.hasUsedSwap(uuid)) {
                plugin.items().removeSwapItem(player);
            } else {
                plugin.items().ensureSwapItem(player);
            }
        }
    }

    private void purgeParticipants() {
        if (session == null) {
            plugin.items().purgeAll();
            return;
        }
        for (UUID uuid : session.participants()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                plugin.items().purge(player);
            }
        }
    }

    private boolean restoreParticipants() {
        boolean complete = true;
        for (UUID uuid : plugin.playerStates().tracked()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) {
                continue; // stays pending and is restored when the player rejoins
            }
            if (!plugin.playerStates().restore(player)) complete = false;
        }
        return complete;
    }

    /** Aborts the match and returns to WAITING without a winner (admin stop, fatal error). */
    public void abortToWaiting(String messageKey) {
        if (messageKey != null) {
            plugin.ui().broadcast(messageKey);
        }
        cleanupAndReset();
    }

    public void stop(String messageKey) {
        if (session == null) {
            if (state.is(GameState.COUNTDOWN)) {
                cancelCountdown(messageKey);
            }
            return;
        }
        if (messageKey != null) {
            plugin.ui().broadcast(messageKey);
        }
        cleanupAndReset();
    }

    /** Full shutdown used by {@code onDisable()}: restores the world and every player. */
    public void shutdown() {
        cancelAllTasks();
        plugin.maceManager().cleanup();
        plugin.clones().clearImmediately();
        plugin.ui().destroyBossBar();
        plugin.items().purgeAll();
        for (UUID uuid : plugin.playerStates().tracked()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                plugin.playerStates().restore(player);
            }
        }
        plugin.arena().restore();
        if (session != null) {
            session.close();
            session = null;
        }
        state.forceReset();
        state.transitionTo(GameState.WAITING);
        clearQueue();
    }

    // ------------------------------------------------------------------ player session events

    public void handleQuit(Player player) {
        plugin.freeze().release(player);
        boolean wasQueued = queue.remove(player.getUniqueId());
        plugin.items().removeQueueLeaveItem(player);
        if (session == null) {
            if (wasQueued && state.is(GameState.COUNTDOWN)
                    && queue.size() < plugin.config().minPlayers) {
                cancelCountdown("countdown.cancelled");
            }
            if (wasQueued) refreshQueueDisplay();
            return;
        }
        if (session.isParticipant(player.getUniqueId()) && session.isLiving(player.getUniqueId())) {
            plugin.eliminations().eliminate(player, "round.failed", true);
        }
        if (state.is(GameState.COUNTDOWN) && queue.size() < plugin.config().minPlayers) {
            cancelCountdown("countdown.cancelled");
        }
        refreshQueueDisplay();
    }

    public void handleJoin(Player player) {
        handleJoin(player, false);
    }

    /**
     * Reconciles a reconnect. A strict hub arrival restores saved state without briefly teleporting
     * to the logout location; ConnectionListener applies the configured hub after all join handlers.
     */
    public void handleJoin(Player player, boolean authoritativeHubArrival) {
        UUID uuid = player.getUniqueId();
        if (session != null && session.isParticipant(uuid)) {
            session.reconnect(uuid);
            if (session.isEliminated(uuid)) {
                plugin.eliminations().sendToSpectator(player, !authoritativeHubArrival);
                plugin.ui().send(player, "spectator.hint");
            }
            return;
        }
        if (plugin.playerStates().has(uuid)) {
            // The player was part of an earlier match and left before it ended. On a strict hub
            // arrival, restore inventory/state but never teleport to the saved logout position.
            boolean restored = plugin.playerStates().restore(player, !authoritativeHubArrival);
            if (restored && !authoritativeHubArrival && !plugin.returnPlayer(player)) {
                plugin.ui().send(player, "hub.fallback-unavailable");
            }
            plugin.lobby().giveLobbyItems(player);
        } else if (plugin.config().giveLobbyCompass) {
            plugin.lobby().giveLobbyItems(player);
        }
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Refreshes every queue-related display for every queued player.
     *
     * <p>The count used to be written only to the player who triggered the change (their own join,
     * their own leave), so once a second player joined, the first one kept reading `1/8` above the
     * hotbar while the queue really held two. Both displays are now derived from the same two
     * numbers - {@code queue.size()} and {@code match.max-players} - for everyone in the queue, and
     * the boss bar is updated from the same place, so chat, action bar and boss bar cannot drift.</p>
     */
    private void refreshQueueDisplay() {
        int current = queue.size();
        int max = Math.max(1, plugin.config().maxPlayers);
        int min = plugin.config().minPlayers;
        for (UUID uuid : queue) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) {
                continue;
            }
            plugin.ui().actionBar(player, "queue.waiting",
                    "current", String.valueOf(current),
                    "max", String.valueOf(max),
                    "min", String.valueOf(min));
        }
        updateBossBar();
    }

    private void updateBossBar() {
        String text = bossBarText();
        float progress = 1.0f;
        if (state.is(GameState.COUNTDOWN)) {
            progress = Math.max(0.0f, Math.min(1.0f, countdownRemaining
                    / (float) Math.max(1, plugin.config().startCountdownSeconds)));
        }
        plugin.ui().updateBossBar(text, progress);
    }

    private String bossBarText() {
        ConfigModel cfg = plugin.config();
        String round = session == null ? "0" : String.valueOf(session.round());
        String alive = session == null ? "0" : String.valueOf(session.livingCount());
        String phase = switch (state.current()) {
            case WAITING -> plugin.ui().messages().text("bossbar.waiting",
                    "current", String.valueOf(queue.size()),
                    "max", String.valueOf(cfg.maxPlayers),
                    "min", String.valueOf(cfg.minPlayers));
            case COUNTDOWN -> plugin.ui().messages().text("bossbar.countdown",
                    "seconds", String.valueOf(Math.max(0, countdownRemaining)));
            case ATTACK -> plugin.ui().messages().text("bossbar.attack",
                    "player", session.assassin().map(uuid -> {
                        Player player = Bukkit.getPlayer(uuid);
                        return player != null ? player.getName() : "?";
                    }).orElse("?"));
            default -> plugin.ui().messages().text("bossbar.transition");
        };
        return plugin.ui().messages().text("bossbar.generic", "round", round, "alive", alive, "phase", phase);
    }

    private void cancelAttackTask() {
        attackDeadlineMillis = 0L;
        if (attackTask != null) {
            attackTask.cancel();
            attackTask = null;
        }
    }

    private void cancelAllTasks() {
        for (BukkitTask task : new ArrayList<>(tasks)) {
            task.cancel();
        }
        tasks.clear();
        if (countdownTask != null) {
            countdownTask.cancel();
            countdownTask = null;
        }
        cancelAttackTask();
        cancelResetRetry();
    }

    /** Schedules a task that is automatically cancelled on match cleanup. */
    private BukkitTask later(long delayTicks, Runnable action) {
        BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, plugin.bindTask(() -> {
            tasks.removeIf(BukkitTask::isCancelled);
            action.run();
        }), Math.max(1L, delayTicks));
        tasks.add(task);
        return task;
    }

    public int countdownRemaining() {
        return countdownRemaining;
    }

    public String phaseName() {
        return state.current().name();
    }

    public boolean hasActiveSession() {
        return session != null;
    }

    public List<UUID> livingPlayers() {
        return session == null ? List.of() : session.livingPlayers();
    }

    private List<Player> onlineParticipants() {
        if (session == null) return List.of();
        List<Player> online = new ArrayList<>();
        for (UUID uuid : session.participants()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.isOnline()) online.add(player);
        }
        return online;
    }

    /** Safety tick: keeps the boss bar in sync and detects players who left the arena. */
    public void tick() {
        if (session == null) {
            return;
        }
        if (!state.current().isInMatch()) {
            return;
        }
        // Backstop for the attack timer: the round is over when its time is over, regardless of
        // whether the scheduled task survived. resolveRound() is idempotent, so when both
        // mechanisms race only one of them can resolve the round.
        if (state.is(GameState.ATTACK) && attackDeadlineMillis > 0L
                && System.currentTimeMillis() >= attackDeadlineMillis) {
            attackDeadlineMillis = 0L;
            plugin.getLogger().warning("[game] The attack timer did not fire for round "
                    + session.round() + "; the safety tick resolved the round as a timeout.");
            resolveRound(RoundOutcome.TIMEOUT, null, null);
            return;
        }
        for (UUID uuid : session.livingPlayers()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) {
                continue;
            }
            if (plugin.arena().isBelowVoidThreshold(player.getLocation())) {
                plugin.ui().send(player, "round.failed");
                plugin.eliminations().eliminate(player, "round.failed", false);
            }
        }
        if (state.is(GameState.ATTACK)) {
            for (UUID uuid : session.livingPlayers()) {
                Player player = Bukkit.getPlayer(uuid);
                if (player != null) {
                    plugin.ui().swapIndicator(player, session.hasUsedSwap(uuid));
                }
            }
        }
    }
}
