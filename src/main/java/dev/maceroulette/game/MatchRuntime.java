package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.config.Messages;
import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.ui.UIManager;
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
    private boolean closed;

    public MatchRuntime(MaceRoulettePlugin plugin, String instanceKey, long generation,
            ConfigModel config, File dataFolder) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.instanceKey = Objects.requireNonNull(instanceKey, "instanceKey");
        if (!instanceKey.matches("[A-Za-z0-9._-]{1,48}") || generation < 0) {
            throw new IllegalArgumentException("invalid match runtime identity");
        }
        this.generation = generation;
        this.config = Objects.requireNonNull(config, "config");
        this.dataFolder = Objects.requireNonNull(dataFolder, "dataFolder").getAbsoluteFile();
        this.messages = plugin.messages();
        this.playerStates = new PlayerStateManager();
        this.ui = new UIManager(plugin, messages, config);
        this.items = new ItemFactory(this);
        this.arena = new ArenaManager(this);
        this.lobby = new LobbyManager(this);
        if (!arena.prepare() || !lobby.prepare()) {
            throw new IllegalStateException("world journal recovery failed for instance " + instanceKey);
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

    public void tick() {
        if (closed) return;
        game.tick();
        freeze.verify();
    }

    /** Shuts down this runtime only; never touches another instance's collaborators. */
    public boolean shutdown() {
        if (closed) return true;
        closed = true;
        game.shutdown();
        freeze.releaseAll();
        clones.clearImmediately();
        maceManager.cleanup();
        ui.destroyBossBar();
        return arena.recoveryReady();
    }

    public void applyConfig(ConfigModel next) {
        if (game.isInMatch()) throw new IllegalStateException("cannot replace runtime config during a match");
        config = Objects.requireNonNull(next, "next");
        ui.applyConfig(next);
        clones.prepare();
    }

    public MaceRoulettePlugin plugin() { return plugin; }
    public String instanceKey() { return instanceKey; }
    public long generation() { return generation; }
    public boolean isClosed() { return closed; }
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
