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
import dev.maceroulette.game.MatchRuntime;
import dev.maceroulette.game.NetworkBackendRegistry;
import dev.maceroulette.network.BackendSettings;
import dev.maceroulette.command.NetworkAdminCommand;
import dev.maceroulette.command.NetworkFrontendCommand;
import dev.maceroulette.command.NetworkJoinCommand;
import dev.maceroulette.network.FrontendSettings;
import dev.maceroulette.network.NetworkFrontend;
import dev.maceroulette.game.MovementFreeze;
import dev.maceroulette.game.PlayerStateManager;
import dev.maceroulette.game.SwapManager;
import dev.maceroulette.ui.UIManager;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

/** Mace Roulette Paper plugin host. Runtime state is owned by {@link MatchRuntime}. */
public final class MaceRoulettePlugin extends JavaPlugin {
    private ConfigManager configManager;
    private Messages messages;
    private MatchRuntime standalone;
    private NetworkBackendRegistry backend;
    private NetworkFrontend frontend;

    @Override
    public void onEnable() {
        getLogger().info("Starting Mace Roulette " + getPluginMeta().getVersion()
                + " (Paper 1.21.4 API / Java 21 toolchain)");
        saveDefaultConfig();
        messages = new Messages(this);
        messages.load();
        configManager = new ConfigManager(this);
        ConfigModel config = configManager.load();
        String role = getConfig().getString("network.role", "standalone").trim().toLowerCase(java.util.Locale.ROOT);
        if (role.equals("backend")) {
            try {
                backend = new NetworkBackendRegistry(this, BackendSettings.load(getConfig()));
                backend.start();
                registerCommand("mrnetwork", new NetworkAdminCommand(this));
                return;
            } catch (Exception startupFailure) {
                getLogger().severe("Network backend startup failed closed: "
                        + startupFailure.getClass().getSimpleName() + ": " + startupFailure.getMessage());
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
        }
        if (role.equals("frontend")) {
            try {
                frontend = new NetworkFrontend(this, FrontendSettings.load(getConfig()));
                frontend.start();
                registerCommand("mrnetwork", new NetworkFrontendCommand(this));
                registerCommand("maceroulette", new NetworkJoinCommand(this));
                return;
            } catch (Exception startupFailure) {
                getLogger().severe("Citizens frontend startup failed closed: "
                        + startupFailure.getClass().getSimpleName() + ": " + startupFailure.getMessage());
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
        }
        if (!role.equals("standalone")) {
            getLogger().severe("Unsupported network.role '" + role + "'; expected standalone, backend, or frontend."
                    + " No role fallback is permitted.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        try {
            // Preserve the original single-server installation unless an explicit backend role is configured.
            standalone = new MatchRuntime(this, "standalone", 1, config, getDataFolder());
        } catch (RuntimeException recoveryFailure) {
            getLogger().severe("Could not safely initialize Mace Roulette: " + recoveryFailure.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        standalone.registerListeners();
        for (org.bukkit.entity.Player online : getServer().getOnlinePlayers()) {
            boolean pendingSnapshot = standalone.playerStates().has(online.getUniqueId());
            standalone.game().handleJoin(online);
            if (pendingSnapshot && standalone.playerStates().has(online.getUniqueId())) {
                getLogger().severe("Could not verify a pending player restore for " + online.getUniqueId()
                        + "; disabling matchmaking and retaining snapshot evidence.");
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
        }
        registerCommand("maceroulette", new MaceRouletteCommand(this));
        registerCommand("swap", new SwapCommand(this));
        getServer().getScheduler().runTaskTimer(this, standalone::tick, 10L, 10L);
        logStartupSummary();
    }

    private void registerCommand(String name, Object executor) {
        PluginCommand command = getCommand(name);
        if (command == null) {
            getLogger().severe("Command '" + name + "' is missing from plugin.yml!");
            return;
        }
        command.setExecutor((org.bukkit.command.CommandExecutor) executor);
        if (executor instanceof org.bukkit.command.TabCompleter completer) command.setTabCompleter(completer);
    }

    private void logStartupSummary() {
        ConfigModel config = config();
        getLogger().info("Arena center: " + config.arenaWorld + " " + config.centerX + "/"
                + config.centerY + "/" + config.centerZ + " radius " + config.startingRadius
                + " (min " + config.minRadius + ")");
        getLogger().info("Lobby: " + config.lobbyWorld + " " + config.lobbyX + "/" + config.lobbyY
                + "/" + config.lobbyZ + (lobby().isBuilt() ? " [generated]" : " [not generated]"));
        getLogger().info("Clones: " + clones().rendererStatus());
        getLogger().info("Clone skins: source order = skin plugin API (SkinsRestorer) > live GameProfile"
                + " > player profile | integration: " + clones().skinStatus());
        getLogger().info("Players: " + config.minPlayers + "-" + config.maxPlayers
                + ", swaps " + (config.swapEnabled ? "enabled" : "disabled"));
    }

    /** Reloads only while the runtime is idle; world/resource fields remain fail-closed. */
    public void reloadEverything() {
        messages.load();
        ConfigModel next = configManager.load();
        if (standalone != null && standalone.game().isInMatch()) {
            getLogger().warning("Reload deferred: a match is active; no runtime state was replaced.");
            return;
        }
        if (standalone != null) standalone.applyConfig(next);
        logStartupSummary();
    }

    @Override
    public void onDisable() {
        if (backend != null) {
            backend.close();
            if (backend.isCleanShutdown()) getLogger().info("Network backend disabled after verified match cleanup.");
            else getLogger().severe("Network backend disabled with unresolved recovery evidence; admission stays closed.");
            return;
        }
        if (frontend != null) {
            frontend.close();
            return;
        }
        boolean clean = standalone == null || standalone.shutdown();
        if (clean) getLogger().info("Mace Roulette disabled; owned runtime cleanup verified.");
        else getLogger().severe("Mace Roulette disabled with cleanup UNKNOWN/FAILED; preserve journals and world markers.");
    }

    // Compatibility accessors for existing commands/listeners. New network code uses its own runtime.
    public ConfigModel config() { return standalone != null ? standalone.config() : configManager.model(); }
    public ConfigManager configManager() { return configManager; }
    public Messages messages() { return messages; }
    public UIManager ui() { return standalone.ui(); }
    public PlayerStateManager playerStates() { return standalone.playerStates(); }
    public ItemFactory items() { return standalone.items(); }
    public ArenaManager arena() { return standalone.arena(); }
    public LobbyManager lobby() { return standalone.lobby(); }
    public CloneManager clones() { return standalone.clones(); }
    public MaceManager maceManager() { return standalone.maceManager(); }
    public MovementFreeze freeze() { return standalone.freeze(); }
    public SwapManager swaps() { return standalone.swaps(); }
    public EliminationManager eliminations() { return standalone.eliminations(); }
    public GameManager game() { return standalone.game(); }
    public MatchRuntime standaloneRuntime() { return standalone; }
    public NetworkBackendRegistry networkBackend() { return backend; }
    public NetworkFrontend networkFrontend() { return frontend; }
}
