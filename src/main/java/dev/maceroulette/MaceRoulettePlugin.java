package dev.maceroulette;

import dev.maceroulette.command.MaceRouletteCommand;
import dev.maceroulette.command.SwapCommand;
import dev.maceroulette.config.ConfigManager;
import dev.maceroulette.config.Messages;
import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.core.HubDestination;
import dev.maceroulette.core.HubReturnPolicy;
import dev.maceroulette.config.BukkitConfigSource;
import dev.maceroulette.game.ArenaManager;
import dev.maceroulette.game.CloneManager;
import dev.maceroulette.game.EliminationManager;
import dev.maceroulette.game.GameManager;
import dev.maceroulette.game.ItemFactory;
import dev.maceroulette.game.LobbyManager;
import dev.maceroulette.game.MaceManager;
import dev.maceroulette.game.MatchInstance;
import dev.maceroulette.game.MatchRegistry;
import dev.maceroulette.game.npc.NativeNpcManager;
import dev.maceroulette.game.MovementFreeze;
import dev.maceroulette.game.PlayerStateManager;
import dev.maceroulette.game.SwapManager;
import dev.maceroulette.listener.ConnectionListener;
import dev.maceroulette.listener.MatchListener;
import dev.maceroulette.network.ProxyTransfer;
import dev.maceroulette.ui.MatchSelectorMenu;
import dev.maceroulette.ui.UIManager;
import dev.maceroulette.ui.StatusBoardManager;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** Mace Roulette's application root and owner of its independent match runtimes. */
public final class MaceRoulettePlugin extends JavaPlugin {
    private ConfigManager configManager;
    private Messages messages;
    private ProxyTransfer proxyTransfer;
    private MatchSelectorMenu selectorMenu;
    private StatusBoardManager statusBoard;
    private NativeNpcManager nativeNpcManager;
    private MatchRegistry matches;
    private final ThreadLocal<MatchInstance> activeInstance = new ThreadLocal<>();

    /** Restores the previous scope when nested service calls complete. */
    public final class InstanceScope implements AutoCloseable {
        private final MatchInstance previous;
        private boolean closed;

        private InstanceScope(MatchInstance next) {
            previous = activeInstance.get();
            activeInstance.set(next);
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            if (previous == null) activeInstance.remove();
            else activeInstance.set(previous);
        }
    }

    public InstanceScope enterInstance(MatchInstance instance) {
        if (instance == null) throw new IllegalArgumentException("instance cannot be null");
        return new InstanceScope(instance);
    }

    public MatchInstance currentInstance() {
        return activeInstance.get();
    }

    /** Capture match ownership into a Bukkit callback so a task cannot run through another match's services. */
    public Runnable bindTask(Runnable task) {
        MatchInstance owner = activeInstance.get();
        return owner == null ? task : () -> owner.run(task);
    }

    @Override
    public void onEnable() {
        getLogger().info("Starting Mace Roulette " + getPluginMeta().getVersion()
                + " (Paper 1.21.1+ / Java 21)");
        saveDefaultConfig();
        messages = new Messages(this);
        messages.load();
        configManager = new ConfigManager(this);
        configManager.load();
        HubDestination configuredHub = HubDestination.from(new BukkitConfigSource(getConfig()));
        if (configuredHub.isConfigured() && !configuredHub.isAvailable(name -> Bukkit.getWorld(name) != null)) {
            getLogger().severe("Invalid hub configuration: hub.world '" + configuredHub.world()
                    + "' is not loaded. Queue/match exits will use the documented local/proxy fallback; "
                    + "correct the value or run /mr sethub in the desired world.");
        }
        proxyTransfer = new ProxyTransfer(this);
        matches = new MatchRegistry(this);
        matches.initialize();
        selectorMenu = new MatchSelectorMenu(this);
        statusBoard = new StatusBoardManager(this);

        nativeNpcManager = new NativeNpcManager(this);
        getServer().getPluginManager().registerEvents(nativeNpcManager, this);
        nativeNpcManager.start();
        getServer().getPluginManager().registerEvents(selectorMenu, this);
        getServer().getPluginManager().registerEvents(new MatchListener(this), this);
        getServer().getPluginManager().registerEvents(new ConnectionListener(this), this);
        registerCommand("maceroulette", new MaceRouletteCommand(this));
        registerCommand("swap", new SwapCommand(this));
        getServer().getScheduler().runTaskTimer(this, () -> {
            matches.tick();
            statusBoard.tick();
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
        MatchInstance primary = matches == null ? null : matches.primary();
        if (primary == null) return;
        var primarySlot = matches.slot(primary.id());
        if (primarySlot == null || !primarySlot.configured()) {
            getLogger().info("[arenas] Slot #" + primary.id()
                    + " is UNCONFIGURED; no default coordinates or world regions will be used. "
                    + "Run /mr setcenter " + primary.id() + " and /mr setlobby " + primary.id()
                    + ", then /mr setup " + primary.id() + ".");
            return;
        }
        primary.run(() -> {
            ConfigModel config = config();
            getLogger().info("Arena center: " + config.arenaWorld + " " + config.centerX + "/"
                    + config.centerY + "/" + config.centerZ + " radius " + config.startingRadius
                    + " (min " + config.minRadius + ")");
            getLogger().info("Lobby: " + config.lobbyWorld + " " + config.lobbyX + "/" + config.lobbyY
                    + "/" + config.lobbyZ + (lobby().isBuilt() ? " [generated]" : " [not generated]"));
            getLogger().info("Clones: " + clones().rendererStatus());
            getLogger().info("Clone skins: source order = skin plugin API (SkinsRestorer) > live GameProfile > player profile"
                    + " | integration: " + clones().skinStatus());
            getLogger().info("Players per match: " + config.minPlayers + "-" + config.maxPlayers
                    + ", swaps " + (config.swapEnabled ? "enabled" : "disabled"));
            getLogger().info("Manual arena slots: " + matches.instances().size() + "/8 runtimes prepared, "
                    + matches.selectableInstances().size() + " ready for Quick Join"
                    + " | Proxy lobby transfer: " + (config.proxyLobbyServer.isEmpty()
                    ? "disabled (local lobby)" : "standard BungeeCord Connect channel"));
        });
    }

    /** Reloads user configuration and reapplies it only to runtimes that are not playing. */
    public void reloadEverything() {
        messages.load();
        ConfigModel base = configManager.load();
        for (MatchInstance instance : matches.instances()) {
            if (instance.game().isRunning()) continue;
            instance.run(() -> {
                instance.reconfigure(base, matches.slot(instance.id()));
                ui().applyConfig(config());
                clones().prepare();
            });
        }
        logStartupSummary();
    }

    @Override
    public void onDisable() {
        if (statusBoard != null) statusBoard.restoreAll();
        if (nativeNpcManager != null) nativeNpcManager.shutdown();
        if (matches != null) matches.shutdown();
        getLogger().info("Mace Roulette disabled - active match regions and players restored.");
    }

    private MatchInstance context() {
        MatchInstance active = activeInstance.get();
        return active != null ? active : matches == null ? null : matches.primary();
    }

    public ConfigModel config() {
        MatchInstance instance = context();
        return instance == null ? configManager.model() : instance.config();
    }

    /** Returns the persisted custom hub, or null when unset or its world is not loaded. */
    public Location hubLocation() {
        HubDestination destination = HubDestination.from(new BukkitConfigSource(getConfig()));
        if (!destination.isAvailable(name -> Bukkit.getWorld(name) != null)) return null;
        World world = Bukkit.getWorld(destination.world());
        return new Location(world, destination.x(), destination.y(), destination.z(),
                destination.yaw(), destination.pitch());
    }

    /** Join-time arrival is intentionally strict: no proxy or arena fallback can replace an invalid saved hub. */
    public boolean teleportToConfiguredHub(Player player) {
        Location hub = hubLocation();
        if (hub == null || player == null || !player.isOnline()) return false;
        try {
            return player.teleport(hub);
        } catch (IllegalArgumentException invalid) {
            getLogger().warning("Refusing invalid configured hub teleport: " + invalid.getMessage());
            return false;
        }
    }

    public boolean hasConfiguredHub() {
        return HubDestination.from(new BukkitConfigSource(getConfig())).isConfigured();
    }

    /** Custom hub first; otherwise use configured proxy/local waiting-area fallback, never build worlds. */
    public boolean returnPlayer(Player player) {
        Location hub = hubLocation();
        boolean proxyAvailable = proxyTransfer != null && proxyTransfer.isConfigured();
        MatchInstance localInstance = context();
        var localSlot = localInstance == null || matches == null ? null : matches.slot(localInstance.id());
        boolean localAvailable = localInstance != null && localSlot != null && localSlot.configured()
                && localInstance.lobby().isUsable();
        HubReturnPolicy.Destination destination = HubReturnPolicy.choose(hub != null, proxyAvailable,
                localAvailable);
        if (destination == HubReturnPolicy.Destination.CUSTOM_HUB && player.teleport(hub)) return true;
        if (destination == HubReturnPolicy.Destination.CUSTOM_HUB) {
            getLogger().warning("Could not teleport " + player.getName() + " to the configured hub; using fallback.");
            destination = HubReturnPolicy.choose(false, proxyAvailable, localAvailable);
        }
        if (!getConfig().getString("hub.world", "").isBlank()) {
            getLogger().warning("Configured hub world '" + getConfig().getString("hub.world")
                    + "' is not loaded; using the documented fallback.");
        }
        if (destination == HubReturnPolicy.Destination.PROXY_LOBBY && proxyTransfer.connectToLobby(player)) {
            ui().send(player, "hub.fallback-used", "destination", "the configured proxy lobby");
            ui().send(player, "network.returning", "server", config().proxyLobbyServer);
            return true;
        }
        if (destination == HubReturnPolicy.Destination.LOCAL_WAITING_AREA
                || destination == HubReturnPolicy.Destination.PROXY_LOBBY && localAvailable) {
            context().lobby().teleport(player);
            ui().send(player, "hub.fallback-used", "destination", "this match instance's local waiting area");
            return true;
        }
        return false;
    }

    public ConfigManager configManager() { return configManager; }
    public Messages messages() { return messages; }
    public MatchRegistry matches() { return matches; }
    public MatchSelectorMenu selectorMenu() { return selectorMenu; }
    public StatusBoardManager statusBoard() { return statusBoard; }
    public NativeNpcManager nativeNpcManager() { return nativeNpcManager; }
    public ProxyTransfer proxyTransfer() { return proxyTransfer; }
    public UIManager ui() { return context().ui(); }
    public PlayerStateManager playerStates() { return context().playerStates(); }
    public ItemFactory items() { return context().items(); }
    public ArenaManager arena() { return context().arena(); }
    public LobbyManager lobby() { return context().lobby(); }
    public CloneManager clones() { return context().clones(); }
    public MaceManager maceManager() { return context().maceManager(); }
    public MovementFreeze freeze() { return context().freeze(); }
    public SwapManager swaps() { return context().swaps(); }
    public EliminationManager eliminations() { return context().eliminations(); }
    public GameManager game() { return context().game(); }
}
