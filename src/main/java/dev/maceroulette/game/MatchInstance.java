package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.ConfigModel;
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
    private final double offsetX;
    private final double offsetZ;
    private final UIManager ui;
    private final PlayerStateManager playerStates;
    private final ItemFactory items;
    private final ArenaManager arena;
    private final LobbyManager lobby;
    private final CloneManager clones;
    private final MaceManager maceManager;
    private final MovementFreeze freeze;
    private final SwapManager swaps;
    private final EliminationManager eliminations;
    private final GameManager game;
    private boolean resetBarrierComplete = true;

    public MatchInstance(MaceRoulettePlugin plugin, int id, ConfigModel base, double offsetX, double offsetZ) {
        this.plugin = plugin;
        this.id = id;
        this.offsetX = offsetX;
        this.offsetZ = offsetZ;
        this.config = base.withInstanceOffset(offsetX, offsetZ);
        try (MaceRoulettePlugin.InstanceScope ignored = plugin.enterInstance(this)) {
            this.ui = new UIManager(plugin, plugin.messages(), config);
            this.playerStates = new PlayerStateManager(new File(plugin.getDataFolder(),
                    "player-snapshots-match-" + id + ".yml"), plugin.getLogger());
            this.items = new ItemFactory(plugin, id);
            this.arena = new ArenaManager(plugin, id);
            this.lobby = new LobbyManager(plugin, id);
            this.clones = new CloneManager(plugin);
            this.maceManager = new MaceManager(plugin);
            this.freeze = new MovementFreeze(plugin, this);
            this.swaps = new SwapManager(plugin);
            this.eliminations = new EliminationManager(plugin);
            this.game = new GameManager(plugin, this);
            this.ui.setAudience(player -> game.isQueued(player) || game.isParticipant(player));
            arena.prepare();
            lobby.prepare();
            if (config.buildLobby && !lobby.isBuilt()) {
                if (id == 1 && !config.buildCentralLobby) lobby.buildWaitingArea();
                else lobby.build();
            }
            clones.prepare();
            plugin.getServer().getPluginManager().registerEvents(freeze, plugin);
        }
    }

    public int id() { return id; }
    public ConfigModel config() { return config; }
    public void reconfigure(ConfigModel base) { this.config = base.withInstanceOffset(offsetX, offsetZ); }
    public UIManager ui() { return ui; }
    public PlayerStateManager playerStates() { return playerStates; }
    public ItemFactory items() { return items; }
    public ArenaManager arena() { return arena; }
    public LobbyManager lobby() { return lobby; }
    public CloneManager clones() { return clones; }
    public MaceManager maceManager() { return maceManager; }
    public MovementFreeze freeze() { return freeze; }
    public SwapManager swaps() { return swaps; }
    public EliminationManager eliminations() { return eliminations; }
    public GameManager game() { return game; }
    public boolean resetBarrierComplete() { return resetBarrierComplete; }
    public boolean resetting() { return !resetBarrierComplete; }

    public boolean acceptsPlayers() {
        return resetBarrierComplete && game.canAccept();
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
