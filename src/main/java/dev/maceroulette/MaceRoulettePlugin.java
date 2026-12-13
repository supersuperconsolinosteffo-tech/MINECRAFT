package dev.maceroulette;

import dev.maceroulette.command.MaceRouletteCommand;
import dev.maceroulette.command.SwapCommand;
import dev.maceroulette.config.ConfigManager;
import dev.maceroulette.config.Messages;
import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.game.ArenaManager;
import dev.maceroulette.game.CloneManager;
import dev.maceroulette.game.EliminationManager;
import dev.maceroulette.game.GameManager;
import dev.maceroulette.game.ItemFactory;
import dev.maceroulette.game.LobbyManager;
import dev.maceroulette.game.MaceManager;
import dev.maceroulette.game.MovementFreeze;
import dev.maceroulette.game.PlayerStateManager;
import dev.maceroulette.game.SwapManager;
import dev.maceroulette.listener.ConnectionListener;
import dev.maceroulette.listener.MatchListener;
import dev.maceroulette.network.ProxyTransfer;
import dev.maceroulette.ui.UIManager;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Mace Roulette - a mirrored-clone mace elimination minigame.
 *
 * <p>Target: Paper 1.21.1+ / Java 21 (verified live on Paper 1.21.1-128). No client mods, no
 * required dependencies.</p>
 */
public final class MaceRoulettePlugin extends JavaPlugin {

    private ConfigManager configManager;
    private Messages messages;
    private UIManager ui;
    private PlayerStateManager playerStates;
    private ItemFactory items;
    private ArenaManager arena;
    private LobbyManager lobby;
    private CloneManager clones;
    private MaceManager maceManager;
    private MovementFreeze freeze;
    private SwapManager swaps;
    private EliminationManager eliminations;
    private GameManager game;
    private ProxyTransfer proxyTransfer;

    @Override
    public void onEnable() {
        getLogger().info("Starting Mace Roulette " + getPluginMeta().getVersion()
                + " (Paper 1.21.1+ / Java 21)");

        saveDefaultConfig();
        messages = new Messages(this);
        messages.load();

        configManager = new ConfigManager(this);
        ConfigModel config = configManager.load();
        proxyTransfer = new ProxyTransfer(this);
        ui = new UIManager(this, messages, config);

        playerStates = new PlayerStateManager();
        items = new ItemFactory(this);
        arena = new ArenaManager(this);
        lobby = new LobbyManager(this);
        arena.prepare();
        lobby.prepare();

        clones = new CloneManager(this);
        clones.prepare();

        maceManager = new MaceManager(this);
        freeze = new MovementFreeze(this);
        swaps = new SwapManager(this);
        eliminations = new EliminationManager(this);
        game = new GameManager(this);

        getServer().getPluginManager().registerEvents(new MatchListener(this), this);
        getServer().getPluginManager().registerEvents(freeze, this);
        getServer().getPluginManager().registerEvents(new ConnectionListener(this), this);

        registerCommand("maceroulette", new MaceRouletteCommand(this));
        registerCommand("swap", new SwapCommand(this));

        // 10 ticks: void checks, boss bar and action bar refresh (cheap, no per-tick scans) plus the
        // sweep that guarantees nobody stays frozen after an unexpected transition.
        getServer().getScheduler().runTaskTimer(this, () -> {
            game.tick();
            freeze.verify();
        }, 10L, 10L);

        logStartupSummary();
    }

    private void registerCommand(String name, Object executor) {
        PluginCommand command = getCommand(name);
        if (command == null) {
            getLogger().severe("Command '" + name + "' is missing from plugin.yml!");
            return;
        }
        command.setExecutor((org.bukkit.command.CommandExecutor) executor);
        if (executor instanceof org.bukkit.command.TabCompleter completer) {
            command.setTabCompleter(completer);
        }
    }

    private void logStartupSummary() {
        ConfigModel config = config();
        getLogger().info("Arena center: " + config.arenaWorld + " " + config.centerX + "/"
                + config.centerY + "/" + config.centerZ + " radius " + config.startingRadius
                + " (min " + config.minRadius + ")");
        getLogger().info("Lobby: " + config.lobbyWorld + " " + config.lobbyX + "/" + config.lobbyY
                + "/" + config.lobbyZ + (lobby.isBuilt() ? " [generated]" : " [not generated]"));
        getLogger().info("Clones: " + clones.rendererStatus());
        // State up front where clone skins come from, before the first match, so a default skin in
        // game is never a mystery: offline mode and a missing skin plugin are both reported here.
        getLogger().info("Clone skins: source order = "
                + "skin plugin API (SkinsRestorer) > live GameProfile > player profile"
                + " | integration: " + clones.skinStatus());
        getLogger().info("Players: " + config.minPlayers + "-" + config.maxPlayers
                + ", swaps " + (config.swapEnabled ? "enabled" : "disabled"));
        getLogger().info("Proxy lobby transfer: " + (config.proxyLobbyServer.isEmpty()
                ? "disabled (local lobby)" : "configured via standard BungeeCord Connect channel"));
    }

    /** Reloads config.yml + messages.yml and reapplies everything that is safe to change live. */
    public void reloadEverything() {
        messages.load();
        ConfigModel config = configManager.load();
        ui.applyConfig(config);
        if (!game.isRunning()) {
            // Replacing the renderer mid-match would orphan live clone entities.
            clones.prepare();
        }
        logStartupSummary();
    }

    @Override
    public void onDisable() {
        if (game != null) {
            game.shutdown();
        }
        if (clones != null) {
            clones.clearImmediately();
        }
        if (maceManager != null) {
            maceManager.cleanup();
        }
        getLogger().info("Mace Roulette disabled - world and players restored.");
    }

    // ------------------------------------------------------------------ accessors

    public ConfigModel config() {
        return configManager.model();
    }

    public ConfigManager configManager() {
        return configManager;
    }

    public Messages messages() {
        return messages;
    }

    public UIManager ui() {
        return ui;
    }

    public PlayerStateManager playerStates() {
        return playerStates;
    }

    public ItemFactory items() {
        return items;
    }

    public ArenaManager arena() {
        return arena;
    }

    public LobbyManager lobby() {
        return lobby;
    }

    public CloneManager clones() {
        return clones;
    }

    public MaceManager maceManager() {
        return maceManager;
    }

    public MovementFreeze freeze() {
        return freeze;
    }

    public SwapManager swaps() {
        return swaps;
    }

    public EliminationManager eliminations() {
        return eliminations;
    }

    public GameManager game() {
        return game;
    }

    public ProxyTransfer proxyTransfer() {
        return proxyTransfer;
    }
}
