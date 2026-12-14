package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.core.ArenaSlot;
import dev.maceroulette.ui.UIManager;
import java.io.File;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * A single match runtime: mutable match state and every Bukkit-facing service which must be
 * isolated from other simultaneous matches. The existing game engine is retained as the engine
 * for this instance; no game rules are duplicated here.
 */
public final class MatchInstance {
    private final MaceRoulettePlugin plugin;
    private final int id;
    private ConfigModel config;
    private ArenaSlot slot;
    private final UIManager ui;
    private final PlayerStateManager playerStates;
    private final ItemFactory items;
    private final ArenaManager arena;
    private final LobbyManager lobby;
    private final BoundaryManager boundaries;
    private final CloneManager clones;
    private final MaceManager maceManager;
    private final MovementFreeze freeze;
    private final SwapManager swaps;
    private final EliminationManager eliminations;
    private final GameManager game;
    private boolean resetBarrierComplete = true;

    public MatchInstance(MaceRoulettePlugin plugin, ArenaSlot slot, ConfigModel base) {
        this.plugin = plugin;
        this.id = slot.id();
        this.slot = slot;
        this.config = base.withArenaSlot(slot);
        try (MaceRoulettePlugin.InstanceScope ignored = plugin.enterInstance(this)) {
            this.ui = new UIManager(plugin, plugin.messages(), config);
            this.playerStates = new PlayerStateManager(new File(plugin.getDataFolder(),
                    "player-snapshots-match-" + id + ".yml"), plugin.getLogger());
            this.items = new ItemFactory(plugin, id);
            this.arena = new ArenaManager(plugin, id);
            this.lobby = new LobbyManager(plugin, id);
            this.boundaries = new BoundaryManager(plugin, id);
            this.clones = new CloneManager(plugin);
            this.maceManager = new MaceManager(plugin);
            this.freeze = new MovementFreeze(plugin, this);
            this.swaps = new SwapManager(plugin);
            this.eliminations = new EliminationManager(plugin);
            this.game = new GameManager(plugin, this);
            this.ui.setAudience(player -> game.isQueued(player) || game.isParticipant(player));
            arena.prepare();
            lobby.prepare();
            boundaries.prepare();
            clones.prepare();
            plugin.getServer().getPluginManager().registerEvents(freeze, plugin);
        }
    }

    public int id() { return id; }
    public ConfigModel config() { return config; }
    public ArenaSlot slot() { return slot; }
    public boolean ready() {
        if (!resetBarrierComplete || !slot.ready() || org.bukkit.Bukkit.getWorld(slot.world()) == null
                || org.bukkit.Bukkit.getWorld(slot.lobbyWorld()) == null) return false;
        final boolean[] lobbyAvailable = {false};
        run(() -> {
            boolean usable = lobby.isUsable();
            // During a live match the waiting barrier is intentionally removed. A readiness query
            // must not rebuild it merely because allocation scans every instance.
            if (game.session() != null) {
                lobbyAvailable[0] = usable;
            } else {
                lobbyAvailable[0] = usable
                        && (boundaries.isWaitingInstalled() || boundaries.installWaitingBarrier());
            }
        });
        return lobbyAvailable[0];
    }
    public void reconfigure(ConfigModel base, ArenaSlot nextSlot) {
        this.slot = nextSlot;
        this.config = base.withArenaSlot(nextSlot);
    }
    public UIManager ui() { return ui; }
    public PlayerStateManager playerStates() { return playerStates; }
    public ItemFactory items() { return items; }
    public ArenaManager arena() { return arena; }
    public LobbyManager lobby() { return lobby; }
    public BoundaryManager boundaries() { return boundaries; }
    public CloneManager clones() { return clones; }
    public MaceManager maceManager() { return maceManager; }
    public MovementFreeze freeze() { return freeze; }
    public SwapManager swaps() { return swaps; }
    public EliminationManager eliminations() { return eliminations; }
    public GameManager game() { return game; }
    public boolean resetBarrierComplete() { return resetBarrierComplete; }
    public boolean resetting() { return !resetBarrierComplete; }

    public boolean acceptsPlayers() {
        return ready() && resetBarrierComplete && game.canAccept();
    }

    public Set<UUID> members() {
        LinkedHashSet<UUID> members = new LinkedHashSet<>(game.queue());
        if (game.session() != null) {
            members.addAll(game.session().participants());
        }
        return Set.copyOf(members);
    }

    public void markResetting() {
        resetBarrierComplete = false;
    }

    public void finishReset() {
        resetBarrierComplete = true;
    }

    public void run(Runnable action) {
        try (MaceRoulettePlugin.InstanceScope ignored = plugin.enterInstance(this)) {
            action.run();
        }
    }

    public void tick() {
        run(() -> {
            game.tick();
            freeze.verify();
        });
    }

    public void shutdown() {
        run(() -> {
            shutdownStep("game", game::shutdown);
            shutdownStep("freeze", freeze::releaseAll);
            shutdownStep("clones", clones::clearImmediately);
            shutdownStep("mace", maceManager::cleanup);
            shutdownStep("barrier journals", boundaries::restoreAll);
            shutdownStep("arena journal", arena::restore);
        });
    }

    private void shutdownStep(String name, Runnable action) {
        try {
            action.run();
        } catch (Throwable failure) {
            plugin.getLogger().log(java.util.logging.Level.SEVERE,
                    "[shutdown] Match #" + id + " could not clean " + name + "; its journal is retained where applicable.",
                    failure);
        }
    }
}
