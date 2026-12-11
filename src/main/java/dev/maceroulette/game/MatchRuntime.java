package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.config.Messages;
import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.ui.UIManager;
import dev.maceroulette.listener.ConnectionListener;
import dev.maceroulette.listener.MatchListener;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import java.io.File;
import java.util.Objects;
import java.util.logging.Logger;
import org.bukkit.Server;

/**
 * Mutable services owned by exactly one logical match. The JavaPlugin is only a scheduler/metadata
 * host; game state, tasks, arena journal, clones, UI, freeze state and gameplay managers are per
 * runtime. A registry may create several runtimes in the same Paper JVM.
 */
public final class MatchRuntime {
    private final MaceRoulettePlugin plugin;
    private final String instanceKey;
    private final long generation;
    private final File dataFolder;
    private final boolean privateLobbyBuilt;
    private final boolean networkManaged;
    private ConfigModel config;
    private final Messages messages;
    private final PlayerStateManager playerStates;
    private final UIManager ui;
    private final ItemFactory items;
    private final ArenaManager arena;
    private final LobbyManager lobby;
    private final CloneManager clones;
    private final MaceManager maceManager;
    private final MovementFreeze freeze;
    private final SwapManager swaps;
    private final EliminationManager eliminations;
    private final GameManager game;
    private Listener matchListener;
    private Listener connectionListener;
    private boolean listenersRegistered;
    private boolean closed;
    private boolean shutdownComplete;

    public MatchRuntime(MaceRoulettePlugin plugin, String instanceKey, long generation,
            ConfigModel config, File dataFolder) {
        this(plugin, instanceKey, generation, config, dataFolder, false, false);
    }

    public MatchRuntime(MaceRoulettePlugin plugin, String instanceKey, long generation,
            ConfigModel config, File dataFolder, boolean buildPrivateLobby) {
        this(plugin, instanceKey, generation, config, dataFolder, buildPrivateLobby, false);
    }

    public MatchRuntime(MaceRoulettePlugin plugin, String instanceKey, long generation,
            ConfigModel config, File dataFolder, boolean buildPrivateLobby, boolean networkManaged) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.instanceKey = Objects.requireNonNull(instanceKey, "instanceKey");
        if (!instanceKey.matches("[A-Za-z0-9._-]{1,48}") || generation < 1) {
            throw new IllegalArgumentException("invalid match runtime identity");
        }
        this.generation = generation;
        this.config = Objects.requireNonNull(config, "config");
        this.dataFolder = runtimeDataFolder(instanceKey, generation, dataFolder);
        this.privateLobbyBuilt = buildPrivateLobby;
        this.networkManaged = networkManaged;
        this.messages = plugin.messages();
        try {
            this.playerStates = new PlayerStateManager(new DurablePlayerSnapshotStore(
                    new File(this.dataFolder, "player-snapshots").toPath()), instanceKey, generation);
        } catch (java.io.IOException failure) {
            throw new IllegalStateException("could not load durable player snapshots for " + instanceKey, failure);
        }
        this.ui = new UIManager(plugin, messages, config);
        this.items = new ItemFactory(this);
        this.arena = new ArenaManager(this);
        this.lobby = new LobbyManager(this);
        if (!arena.prepare() || !lobby.prepare()) {
            throw new IllegalStateException("world journal recovery failed for instance " + instanceKey);
        }
        if (buildPrivateLobby && !lobby.build()) {
            throw new IllegalStateException("private waiting lobby could not be built for instance " + instanceKey);
        }
        this.clones = new CloneManager(this);
        this.clones.prepare();
        this.maceManager = new MaceManager(this);
        this.freeze = new MovementFreeze(this);
        this.swaps = new SwapManager(this);
        this.eliminations = new EliminationManager(this);
        this.game = new GameManager(this);
        this.ui.setAudienceSupplier(game::audiencePlayers);
    }

    public void registerListeners() {
        if (listenersRegistered || closed) throw new IllegalStateException("runtime listeners cannot be registered twice or after close");
        matchListener = new MatchListener(this);
        connectionListener = new ConnectionListener(this);
        plugin.getServer().getPluginManager().registerEvents(matchListener, plugin);
        plugin.getServer().getPluginManager().registerEvents(freeze, plugin);
        plugin.getServer().getPluginManager().registerEvents(connectionListener, plugin);
        listenersRegistered = true;
    }

    public void tick() {
        if (closed) return;
        game.tick();
        freeze.verify();
    }

    /** Shuts down this runtime only; never touches another instance's collaborators. */
    public boolean shutdown() {
        if (shutdownComplete) return true;
        closed = true;
        if (listenersRegistered) {
            HandlerList.unregisterAll(matchListener);
            HandlerList.unregisterAll(freeze);
            HandlerList.unregisterAll(connectionListener);
            listenersRegistered = false;
        }
        game.shutdown();
        freeze.releaseAll();
        clones.clearImmediately();
        maceManager.cleanup();
        ui.destroyBossBar();
        boolean lobbyClean = !privateLobbyBuilt || lobby.remove();
        boolean snapshotsClean = playerStates.trackedPlayers() == 0;
        if (networkManaged && !snapshotsClean) {
            try {
                snapshotsClean = playerStates.handoffOfflineSnapshots(new DurablePlayerSnapshotStore(
                        new File(plugin.getDataFolder(), "network-pending-player-snapshots").toPath()));
            } catch (java.io.IOException failure) {
                plugin.getLogger().log(java.util.logging.Level.SEVERE,
                        "Could not open backend-wide player recovery store for " + instanceKey, failure);
                snapshotsClean = false;
            }
        }
        shutdownComplete = arena.recoveryReady() && lobbyClean && snapshotsClean;
        return shutdownComplete;
    }

    public void applyConfig(ConfigModel next) {
        if (game.isInMatch()) throw new IllegalStateException("cannot replace runtime config during a match");
        config = Objects.requireNonNull(next, "next");
        ui.applyConfig(next);
        clones.prepare();
    }

    private static File runtimeDataFolder(String instanceKey, long generation, File baseFolder) {
        Objects.requireNonNull(baseFolder, "dataFolder");
        if (instanceKey.equals("standalone")) return baseFolder.getAbsoluteFile();
        try {
            java.nio.file.Path base = baseFolder.toPath().toAbsolutePath().normalize();
            java.nio.file.Files.createDirectories(base);
            if (java.nio.file.Files.isSymbolicLink(base)
                    || !java.nio.file.Files.isDirectory(base, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                throw new java.io.IOException("plugin data root is not a real directory");
            }
            java.nio.file.Path matches = base.resolve("matches");
            if (java.nio.file.Files.exists(matches, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    && java.nio.file.Files.isSymbolicLink(matches)) {
                throw new java.io.IOException("matches data directory is a symlink");
            }
            java.nio.file.Files.createDirectories(matches);
            java.nio.file.Path runtime = matches.resolve(instanceKey + "-" + generation).normalize();
            if (!runtime.getParent().equals(matches)) throw new java.io.IOException("runtime data path escaped its root");
            if (java.nio.file.Files.exists(runtime, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    && java.nio.file.Files.isSymbolicLink(runtime)) {
                throw new java.io.IOException("runtime data directory is a symlink");
            }
            java.nio.file.Files.createDirectories(runtime);
            if (!java.nio.file.Files.isDirectory(runtime, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                throw new java.io.IOException("runtime data path is not a real directory");
            }
            return runtime.toFile();
        } catch (java.io.IOException failure) {
            throw new IllegalStateException("could not establish isolated data directory for " + instanceKey,
                    failure);
        }
    }

    public MaceRoulettePlugin plugin() { return plugin; }
    public String instanceKey() { return instanceKey; }
    public long generation() { return generation; }
    public boolean isClosed() { return closed; }
    public boolean isNetworkManaged() { return networkManaged; }
    public ConfigModel config() { return config; }
    public Messages messages() { return messages; }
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
    public Server getServer() { return plugin.getServer(); }
    public Logger getLogger() { return plugin.getLogger(); }
    public File getDataFolder() { return dataFolder; }
}
