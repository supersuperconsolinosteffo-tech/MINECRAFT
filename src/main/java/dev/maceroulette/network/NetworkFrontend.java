package dev.maceroulette.network;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.network.control.AuthenticatedControlClient;
import dev.maceroulette.network.control.NetworkMessage;
import dev.maceroulette.network.control.SecureControlFrame;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventException;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.Plugin;

/** Citizens-enabled frontend role. All TCP calls run asynchronously and carry only the player request. */
public final class NetworkFrontend implements AutoCloseable {
    public enum EntrySource { NPC, COMMAND }

    private final MaceRoulettePlugin plugin;
    private final FrontendSettings settings;
    private final Path bindingFile;
    private final AuthenticatedControlClient proxy;
    private final ConcurrentHashMap<UUID, Boolean> inFlight = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Long> lastEntryRequest = new ConcurrentHashMap<>();
    private final Listener eventListener = new Listener() { };
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile int npcId = -1;
    private volatile UUID npcUuid;
    private volatile String bindingStatus = "UNBOUND";

    public NetworkFrontend(MaceRoulettePlugin plugin, FrontendSettings settings) {
        this.plugin = plugin;
        this.settings = settings;
        this.bindingFile = plugin.getDataFolder().toPath().resolve("network-npc-binding.properties");
        byte[] secret = NetworkSecret.fromEnvironment(settings.secretEnvironmentVariable());
        try {
            this.proxy = new AuthenticatedControlClient(settings.velocityAddress(), settings.identity(),
                    settings.velocityIdentity(), secret, settings.timeoutMillis(), 0,
                    new SecureControlFrame.ReplayGuard());
        } finally {
            java.util.Arrays.fill(secret, (byte) 0);
        }
    }

    /** Requires Citizens and validates any persisted numeric-ID/UUID pair before registration. */
    public void start() throws Exception {
        Plugin citizens = plugin.getServer().getPluginManager().getPlugin("Citizens");
        if (citizens == null || !citizens.isEnabled()) throw new IllegalStateException("Citizens is required for frontend role");
        loadBinding();
        if (npcId >= 0) {
            try { verifyBinding(); }
            catch (Exception stale) {
                bindingStatus = "INVALID";
                plugin.getLogger().warning("Persisted Citizens NPC binding does not match current registry;"
                        + " requests disabled until an administrator rebinds it.");
            }
        }
        Class<?> eventClass = Class.forName("net.citizensnpcs.api.event.NPCRightClickEvent", true,
                citizens.getClass().getClassLoader());
        if (!Event.class.isAssignableFrom(eventClass)) throw new IllegalStateException("Citizens click event is not a Bukkit Event");
        @SuppressWarnings("unchecked")
        Class<? extends Event> typed = (Class<? extends Event>) eventClass;
        EventExecutor executor = this::onCitizensRightClick;
        plugin.getServer().getPluginManager().registerEvent(typed, eventListener, EventPriority.NORMAL,
                executor, plugin, true);
        plugin.getLogger().info("Citizens frontend ready as " + settings.identity() + "; binding " + bindingStatus);
    }

    public synchronized void bind(int id) throws Exception {
        if (id < 0) throw new IllegalArgumentException("Citizens NPC ID must be non-negative");
        Object npc = lookupNpc(id);
        if (npc == null) throw new IllegalArgumentException("Citizens has no NPC with ID " + id);
        int actualId = ((Number) invoke(npc, "getId")).intValue();
        UUID actualUuid = (UUID) invoke(npc, "getUniqueId");
        if (actualId != id || actualUuid == null) throw new IllegalStateException("Citizens NPC identity is inconsistent");
        Properties properties = new Properties();
        properties.setProperty("schema", "1");
        properties.setProperty("npc-id", Integer.toString(actualId));
        properties.setProperty("npc-uuid", actualUuid.toString());
        persistBinding(properties);
        npcId = actualId;
        npcUuid = actualUuid;
        bindingStatus = "VALID";
    }

    public synchronized void unbind() throws IOException {
        if (Files.isSymbolicLink(bindingFile)) throw new IOException("NPC binding path is a symlink");
        Files.deleteIfExists(bindingFile);
        npcId = -1;
        npcUuid = null;
        bindingStatus = "UNBOUND";
    }

    public String status() {
        if (npcId < 0 || npcUuid == null) return "UNBOUND";
        try { verifyBinding(); return "VALID Citizens NPC id=" + npcId + " uuid=" + npcUuid; }
        catch (Exception invalid) { return "INVALID Citizens binding id=" + npcId + " (rebind required)"; }
    }

    private void onCitizensRightClick(Listener listener, Event event) throws EventException {
        Player player = null;
        try {
            Object npc = invoke(event, "getNPC");
            Object clicker = invoke(event, "getClicker");
            if (!(clicker instanceof Player clickedPlayer)) return;
            player = clickedPlayer;
            if (npcId < 0 || npcUuid == null) {
                message(player.getUniqueId(), "This game NPC is not configured yet.");
                return;
            }
            int clickedId = ((Number) invoke(npc, "getId")).intValue();
            UUID clickedUuid = (UUID) invoke(npc, "getUniqueId");
            if (clickedId != npcId) return;
            if (!npcUuid.equals(clickedUuid)) {
                message(player.getUniqueId(), "This game NPC was replaced; ask an administrator to rebind it.");
                return;
            }
            verifyBinding();
            plugin.getLogger().info("[network-op] stage=CITIZENS_CLICK_ACCEPTED player=" + player.getUniqueId()
                    + " username=" + player.getName() + " npcId=" + clickedId + " npcUuid=" + clickedUuid
                    + " frontend=" + settings.identity() + " destination=" + settings.destination());
            requestEntry(player, EntrySource.NPC);
        } catch (Exception failure) {
            if (player != null) message(player.getUniqueId(), "The game NPC is not ready; please contact an administrator.");
            plugin.getLogger().warning("Citizens interaction rejected: " + failure.getClass().getSimpleName());
        }
    }

    /** Submit the same authenticated admission request used by the Citizens NPC flow. */
    public boolean requestEntry(Player player, EntrySource source) {
        if (player == null || source == null || closed.get()) return false;
        UUID playerId = player.getUniqueId();
        if (!player.isOnline()) return false;
        if (!player.hasPermission("maceroulette.play")) {
            message(playerId, NetworkEntryFeedback.permissionDenied());
            return false;
        }

        long now = System.currentTimeMillis();
        Long last = lastEntryRequest.get(playerId);
        if (last != null && now - last < 1500L) {
            message(playerId, inFlight.containsKey(playerId)
                    ? NetworkEntryFeedback.requestInProgress()
                    : "Please wait before requesting another Mace Roulette match.");
            plugin.getLogger().info("[network-op] stage=ENTRY_REQUEST_SUPPRESSED player=" + playerId
                    + " source=" + source + " reason=per-player-cooldown elapsedMs=" + (now - last));
            return false;
        }
        if (inFlight.putIfAbsent(playerId, Boolean.TRUE) != null) {
            message(playerId, NetworkEntryFeedback.requestInProgress());
            plugin.getLogger().info("[network-op] stage=ENTRY_REQUEST_SUPPRESSED player=" + playerId
                    + " source=" + source + " reason=per-player-request-in-flight");
            return false;
        }
        lastEntryRequest.put(playerId, now);
        message(playerId, "Requesting a Mace Roulette match...");
        String username = player.getName();
        try {
            plugin.getServer().getScheduler().runTaskAsynchronously(plugin,
                    () -> requestEntry(playerId, username, source));
            return true;
        } catch (RuntimeException schedulingFailure) {
            inFlight.remove(playerId);
            message(playerId, NetworkEntryFeedback.proxyUnavailable());
            plugin.getLogger().warning("Could not schedule network entry for player " + playerId
                    + " (" + schedulingFailure.getClass().getSimpleName() + ")");
            return false;
        }
    }

    private void requestEntry(UUID playerId, String username, EntrySource source) {
        String responseText;
        UUID requestId = UUID.randomUUID();
        try {
            NetworkMessage request = new NetworkMessage(NetworkMessage.Type.RESERVE_REQUEST,
                    requestId, playerId, settings.identity(), settings.destination(),
                    0, 0, 0, "", "", "");
            String stage = source == EntrySource.NPC ? "NPC_ENTRY" : "COMMAND_ENTRY";
            plugin.getLogger().info("[network-op] request=" + requestId + " stage=" + stage + " player="
                    + playerId + " username=" + username + " entrySource=" + source
                    + (source == EntrySource.NPC ? " npcId=" + npcId + " npcUuid=" + npcUuid : "")
                    + " frontend=" + settings.identity() + " destination=" + settings.destination()
                    + " peer=" + settings.velocityIdentity());
            NetworkMessage response = proxy.exchange(request);
            plugin.getLogger().info("[network-op] request=" + requestId + " stage=PROXY_RESULT result="
                    + response.status() + " match=" + response.matchId() + " generation=" + response.generation());
            responseText = NetworkEntryFeedback.forResponse(response);
        } catch (IOException | RuntimeException failure) {
            String detail = String.valueOf(failure.getMessage()).replaceAll("[\\r\\n\\t]", " ");
            if (detail.length() > 180) detail = detail.substring(0, 180);
            plugin.getLogger().warning("[network-op] request=" + requestId + " stage=PROXY_EXCHANGE_FAILED player="
                    + playerId + " failure=" + failure.getClass().getSimpleName() + " detail=" + detail);
            responseText = NetworkEntryFeedback.proxyUnavailable();
        } finally {
            inFlight.remove(playerId);
        }
        message(playerId, responseText);
    }

    private void message(UUID playerId, String text) {
        if (closed.get()) return;
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null && player.isOnline()) player.sendMessage(text);
        });
    }

    private synchronized void loadBinding() throws IOException {
        if (!Files.exists(bindingFile, LinkOption.NOFOLLOW_LINKS)) return;
        if (Files.isSymbolicLink(bindingFile) || !Files.isRegularFile(bindingFile, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Citizens binding must be a regular non-symlink file");
        }
        Properties properties = new Properties();
        try (var input = Files.newInputStream(bindingFile, LinkOption.NOFOLLOW_LINKS)) { properties.load(input); }
        if (!"1".equals(properties.getProperty("schema"))) throw new IOException("unsupported NPC binding schema");
        try {
            npcId = Integer.parseInt(properties.getProperty("npc-id", ""));
            npcUuid = UUID.fromString(properties.getProperty("npc-uuid", ""));
            if (npcId < 0) throw new IllegalArgumentException("invalid NPC ID");
            bindingStatus = "PENDING_VERIFICATION";
        } catch (RuntimeException invalid) {
            throw new IOException("invalid persisted Citizens numeric ID/UUID pair", invalid);
        }
    }

    private void verifyBinding() throws Exception {
        Object npc = lookupNpc(npcId);
        if (npc == null || ((Number) invoke(npc, "getId")).intValue() != npcId
                || !npcUuid.equals(invoke(npc, "getUniqueId"))) {
            bindingStatus = "INVALID";
            throw new IllegalStateException("configured Citizens NPC identity no longer matches");
        }
        bindingStatus = "VALID";
    }

    private Object lookupNpc(int id) throws Exception {
        Plugin citizens = plugin.getServer().getPluginManager().getPlugin("Citizens");
        if (citizens == null || !citizens.isEnabled()) throw new IllegalStateException("Citizens is unavailable");
        Class<?> api = Class.forName("net.citizensnpcs.api.CitizensAPI", true, citizens.getClass().getClassLoader());
        Object registry = invokeStatic(api, "getNPCRegistry");
        return invoke(registry, "getById", int.class, id);
    }

    private void persistBinding(Properties properties) throws IOException {
        Path parent = bindingFile.getParent();
        Files.createDirectories(parent);
        if (Files.isSymbolicLink(parent) || Files.isSymbolicLink(bindingFile)) throw new IOException("unsafe binding path");
        Path temp = Files.createTempFile(parent, ".npc-binding-", ".tmp");
        boolean moved = false;
        try {
            try (OutputStream out = Files.newOutputStream(temp, StandardOpenOption.WRITE,
                    StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS)) {
                properties.store(out, "Mace Roulette Citizens NPC binding");
            }
            try (var channel = java.nio.channels.FileChannel.open(temp, StandardOpenOption.WRITE,
                    LinkOption.NOFOLLOW_LINKS)) { channel.force(true); }
            Files.move(temp, bindingFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            moved = true;
            try (var channel = java.nio.channels.FileChannel.open(parent, StandardOpenOption.READ)) { channel.force(true); }
        } finally { if (!moved) Files.deleteIfExists(temp); }
    }

    private static Object invokeStatic(Class<?> type, String method) throws Exception {
        Method candidate = type.getMethod(method);
        return candidate.invoke(null);
    }
    private static Object invoke(Object target, String method) throws Exception {
        return target.getClass().getMethod(method).invoke(target);
    }
    private static Object invoke(Object target, String method, Class<?> argumentType, Object argument) throws Exception {
        return target.getClass().getMethod(method, argumentType).invoke(target, argument);
    }

    @Override public void close() {
        if (closed.compareAndSet(false, true)) {
            org.bukkit.event.HandlerList.unregisterAll(eventListener);
            inFlight.clear();
            lastEntryRequest.clear();
        }
    }
}
