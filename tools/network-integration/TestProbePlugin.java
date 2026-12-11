package dev.maceroulette.networktest;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.logging.Level;
import com.destroystokyo.paper.event.player.PlayerUseUnknownEntityEvent;
import io.papermc.paper.event.player.PlayerClientLoadedWorldEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.Plugin;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerKickEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** Test-only instrumentation against actual loaded plugins and Bukkit state; never shipped in releases. */
public final class TestProbePlugin extends JavaPlugin implements Listener {
    private final Map<UUID, ConcurrentLinkedDeque<String>> movementPacketTrace = new ConcurrentHashMap<>();

    @Override public void onEnable() {
        saveDefaultConfig();
        getServer().getPluginManager().registerEvents(this, this);
        var citizens = getServer().getPluginManager().getPlugin("Citizens");
        if (citizens != null && citizens.isEnabled()) registerCitizensClickProbe(citizens);
        getLogger().info("MRTEST_PROBE_READY role=" + getConfig().getString("role", "unknown"));
    }

    private void registerCitizensClickProbe(Plugin citizens) {
        try {
            Class<?> raw = Class.forName("net.citizensnpcs.api.event.NPCRightClickEvent", true,
                    citizens.getClass().getClassLoader());
            if (!Event.class.isAssignableFrom(raw)) throw new IllegalStateException("Citizens click event is not a Bukkit Event");
            @SuppressWarnings("unchecked") Class<? extends Event> eventType = (Class<? extends Event>) raw;
            Listener listener = this;
            EventExecutor executor = (registered, event) -> {
                try {
                    Object npc = event.getClass().getMethod("getNPC").invoke(event);
                    Object clicker = event.getClass().getMethod("getClicker").invoke(event);
                    getLogger().info("MRTEST_CITIZENS_RIGHT_CLICK npcId="
                            + npc.getClass().getMethod("getId").invoke(npc) + " npcUuid="
                            + npc.getClass().getMethod("getUniqueId").invoke(npc) + " clicker="
                            + clicker.getClass().getMethod("getUniqueId").invoke(clicker) + " cancelled="
                            + event.getClass().getMethod("isCancelled").invoke(event));
                } catch (ReflectiveOperationException failure) {
                    getLogger().log(Level.WARNING, "MRTEST_CITIZENS_CLICK_PROBE_FAILED", failure);
                }
            };
            getServer().getPluginManager().registerEvent(eventType, listener, EventPriority.MONITOR,
                    executor, this, false);
        } catch (Throwable failure) {
            // Diagnostics must never prevent the actual test probe or production plugin from enabling.
            getLogger().log(Level.WARNING, "MRTEST_CITIZENS_CLICK_PROBE_UNAVAILABLE "
                    + failure.getClass().getName() + ": " + String.valueOf(failure.getMessage()), failure);
        }
    }

    @EventHandler public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Location joinLocation = player.getLocation();
        Location worldSpawn = player.getWorld().getSpawnLocation();
        getLogger().info("MRTEST_PLAYER_JOIN role=" + getConfig().getString("role", "unknown")
                + " uuid=" + player.getUniqueId() + " world=" + player.getWorld().getName()
                + " xyz=" + xyz(joinLocation) + " worldSpawn=" + xyz(worldSpawn));
        installPacketTap(player);
    }

    private void installPacketTap(Player player) {
        try {
            Object serverPlayer = player.getClass().getMethod("getHandle").invoke(player);
            Object packetListener = field(serverPlayer, "connection");
            Object networkConnection = field(packetListener, "connection");
            Object channel = field(networkConnection, "channel");
            Object pipeline = channel.getClass().getMethod("pipeline").invoke(channel);
            Class<?> pipelineType = Class.forName("io.netty.channel.ChannelPipeline", true,
                    getClass().getClassLoader());
            String handlerName = "mrtest_use_entity_" + player.getUniqueId().toString().replace("-", "");
            if (pipelineType.getMethod("get", String.class).invoke(pipeline, handlerName) != null) return;
            TestPacketReceiveHandler handler = new TestPacketReceiveHandler(packet -> inspectInbound(player, packet));
            Class<?> handlerType = Class.forName("io.netty.channel.ChannelHandler", true,
                    getClass().getClassLoader());
            pipelineType.getMethod("addBefore", String.class, String.class, handlerType)
                    .invoke(pipeline, "packet_handler", handlerName, handler);
            getLogger().info("MRTEST_PACKET_TAP_READY player=" + player.getUniqueId()
                    + " pipelineAnchor=packet_handler position=before");
        } catch (Throwable failure) {
            getLogger().log(Level.WARNING, "MRTEST_PACKET_TAP_UNAVAILABLE player=" + player.getUniqueId()
                    + " reason=" + failure.getClass().getSimpleName() + ": " + failure.getMessage(), failure);
        }
    }

    private void inspectInbound(Player player, Object packet) {
        if (isMovePlayerPacket(packet)) recordMovementPacket(player, packet);
        if (!packet.getClass().getSimpleName().equals("ServerboundInteractPacket")) return;
        try {
            Object entityId = packet.getClass().getMethod("getEntityId").invoke(packet);
            Object attack = packet.getClass().getMethod("isAttack").invoke(packet);
            Object secondary = packet.getClass().getMethod("isUsingSecondaryAction").invoke(packet);
            Object action = optionalField(packet, "action");
            Object hand = action == null ? null : optionalField(action, "hand");
            getLogger().info("MRTEST_USE_ENTITY_RECEIVED player=" + player.getUniqueId()
                    + " entityId=" + entityId + " attack=" + attack
                    + " actionType=" + (action == null ? "unavailable" : action.getClass().getSimpleName())
                    + " hand=" + (hand == null ? "unavailable" : hand)
                    + " sneaking=" + secondary);
            int receivedEntityId = ((Number) entityId).intValue();
            getServer().getScheduler().runTaskLater(this,
                    () -> reportDispatchState(player, receivedEntityId), 1L);
        } catch (Throwable failure) {
            getLogger().log(Level.WARNING, "MRTEST_USE_ENTITY_DECODE_DIAGNOSTIC_FAILED player="
                    + player.getUniqueId() + " reason=" + failure.getClass().getSimpleName(), failure);
        }
    }

    private void reportDispatchState(Player player, int entityId) {
        if (!player.isOnline()) return;
        try {
            var target = player.getWorld().getEntities().stream()
                    .filter(entity -> entity.getEntityId() == entityId).findFirst().orElse(null);
            Object serverPlayer = player.getClass().getMethod("getHandle").invoke(player);
            Object packetListener = field(serverPlayer, "connection");
            Object clientLoaded = optionalInvokeNoArg(serverPlayer, "hasClientLoaded");
            Object immobile = optionalInvokeNoArg(serverPlayer, "isImmobile");
            Object awaitingPosition = optionalField(packetListener, "awaitingPositionFromClient");
            double distanceSquared = target == null ? -1.0 : player.getLocation().distanceSquared(target.getLocation());
            Object interactionRange = player.getAttribute(org.bukkit.attribute.Attribute.ENTITY_INTERACTION_RANGE);
            getLogger().info("MRTEST_USE_ENTITY_DISPATCH_STATE player=" + player.getUniqueId()
                    + " entityId=" + entityId + " targetFound=" + (target != null)
                    + " targetType=" + (target == null ? "none" : target.getType())
                    + " targetXYZ=" + (target == null ? "none" : xyz(target.getLocation()))
                    + " playerXYZ=" + xyz(player.getLocation())
                    + " distanceSquared=" + distanceSquared
                    + " interactionRange=" + (interactionRange == null ? "unavailable"
                            : ((org.bukkit.attribute.AttributeInstance) interactionRange).getValue())
                    + " clientLoaded=" + clientLoaded + " immobile=" + immobile
                    + " awaitingPosition=" + (awaitingPosition != null)
                    + " gameMode=" + player.getGameMode());
        } catch (Throwable failure) {
            getLogger().log(Level.WARNING, "MRTEST_USE_ENTITY_DISPATCH_STATE_FAILED player="
                    + player.getUniqueId() + " entityId=" + entityId + " reason="
                    + failure.getClass().getSimpleName() + ": " + failure.getMessage(), failure);
        }
    }

    private static boolean isMovePlayerPacket(Object packet) {
        for (Class<?> type = packet.getClass(); type != null; type = type.getSuperclass()) {
            if (type.getSimpleName().equals("ServerboundMovePlayerPacket")) return true;
        }
        return false;
    }

    private void recordMovementPacket(Player player, Object packet) {
        try {
            boolean hasPosition = (boolean) packet.getClass().getMethod("hasPosition").invoke(packet);
            boolean hasRotation = (boolean) packet.getClass().getMethod("hasRotation").invoke(packet);
            double x = hasPosition ? packetNumber(packet, "getX") : 0.0;
            double y = hasPosition ? packetNumber(packet, "getY") : 0.0;
            double z = hasPosition ? packetNumber(packet, "getZ") : 0.0;
            float yaw = hasRotation ? packetRotation(packet, "getYRot") : 0.0f;
            float pitch = hasRotation ? packetRotation(packet, "getXRot") : 0.0f;
            String sample = "atMs=" + (System.nanoTime() / 1_000_000L)
                    + ",type=" + packet.getClass().getSimpleName()
                    + ",position=" + hasPosition
                    + (hasPosition ? String.format(java.util.Locale.ROOT, ":%.3f,%.3f,%.3f", x, y, z) : "")
                    + ",rotation=" + hasRotation
                    + (hasRotation ? String.format(java.util.Locale.ROOT, ":%.2f,%.2f", yaw, pitch) : "");
            if ((hasPosition && (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                    || Math.abs(x) > 3.2E7 || Math.abs(y) > 3.2E7 || Math.abs(z) > 3.2E7))
                    || (hasRotation && (!Float.isFinite(yaw) || !Float.isFinite(pitch)))) {
                getLogger().severe("MRTEST_INVALID_MOVEMENT_PACKET player=" + player.getUniqueId()
                        + " type=" + packet.getClass().getSimpleName() + " " + sample);
            }
            ConcurrentLinkedDeque<String> trace = movementPacketTrace.computeIfAbsent(
                    player.getUniqueId(), ignored -> new ConcurrentLinkedDeque<>());
            trace.addLast(sample);
            while (trace.size() > 20) trace.pollFirst();
        } catch (Throwable diagnosticFailure) {
            // The packet observer must never affect normal packet handling.
        }
    }

    private static double packetNumber(Object packet, String method) throws ReflectiveOperationException {
        return ((Number) packet.getClass().getMethod(method, double.class).invoke(packet, 0.0)).doubleValue();
    }

    private static float packetRotation(Object packet, String method) throws ReflectiveOperationException {
        return ((Number) packet.getClass().getMethod(method, float.class).invoke(packet, 0.0f)).floatValue();
    }

    private static Object optionalInvokeNoArg(Object target, String methodName) {
        try { return target.getClass().getMethod(methodName).invoke(target); }
        catch (ReflectiveOperationException unavailable) { return "unavailable"; }
    }

    private static Object optionalField(Object target, String name) {
        try { return field(target, name); }
        catch (ReflectiveOperationException missing) { return null; }
    }

    private static Object field(Object target, String name) throws ReflectiveOperationException {
        Class<?> type = target.getClass();
        while (type != null) {
            try {
                Field declared = type.getDeclaredField(name);
                declared.setAccessible(true);
                return declared.get(target);
            } catch (NoSuchFieldException missing) {
                type = type.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name + " on " + target.getClass().getName());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onLogin(PlayerLoginEvent event) {
        getLogger().info("MRTEST_PLAYER_LOGIN role=" + getConfig().getString("role", "unknown")
                + " uuid=" + event.getPlayer().getUniqueId() + " username=" + event.getPlayer().getName()
                + " result=" + event.getResult() + " address=" + event.getAddress().getHostAddress()
                + " kickMessage=" + String.valueOf(event.getKickMessage()).replace('\n', ' '));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onKick(PlayerKickEvent event) {
        Player player = event.getPlayer();
        ConcurrentLinkedDeque<String> trace = movementPacketTrace.get(player.getUniqueId());
        getLogger().info("MRTEST_PLAYER_KICK role=" + getConfig().getString("role", "unknown")
                + " uuid=" + player.getUniqueId() + " username=" + player.getName()
                + " reason=" + String.valueOf(event.getReason()).replace('\n', ' ')
                + " cause=" + event.getCause() + " xyz=" + xyz(player.getLocation())
                + " movementPackets=" + (trace == null ? "[]" : trace.toString()));
    }

    @EventHandler public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        ConcurrentLinkedDeque<String> trace = movementPacketTrace.get(player.getUniqueId());
        getLogger().info("MRTEST_PLAYER_QUIT role=" + getConfig().getString("role", "unknown")
                + " uuid=" + player.getUniqueId() + " username=" + player.getName()
                + " xyz=" + xyz(player.getLocation())
                + " movementPackets=" + (trace == null ? "[]" : trace.toString()));
        movementPacketTrace.remove(player.getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClientLoaded(PlayerClientLoadedWorldEvent event) {
        getLogger().info("MRTEST_CLIENT_LOADED player=" + event.getPlayer().getUniqueId()
                + " timeout=" + event.isTimeout());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onUnknownEntityInteract(PlayerUseUnknownEntityEvent event) {
        // Paper fires this only after it has decoded and dispatched a real use-entity packet
        // whose entity ID does not resolve in the player's current server world.
        getLogger().warning("MRTEST_USE_ENTITY_UNKNOWN player=" + event.getPlayer().getUniqueId()
                + " entityId=" + event.getEntityId() + " attack=" + event.isAttack()
                + " hand=" + event.getHand() + " clickedRelative=" + event.getClickedRelativePosition()
                + " playerWorld=" + event.getPlayer().getWorld().getName()
                + " playerXYZ=" + xyz(event.getPlayer().getLocation()));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntityInteract(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        var entity = event.getRightClicked();
        getLogger().info("MRTEST_PLAYER_INTERACT_ENTITY player=" + player.getUniqueId()
                + " entityId=" + entity.getEntityId()
                + " entityType=" + entity.getType()
                + " eventType=" + event.getClass().getSimpleName()
                + " hand=" + event.getHand()
                + " playerWorld=" + player.getWorld().getName()
                + " entityWorld=" + entity.getWorld().getName()
                + " playerXYZ=" + xyz(player.getLocation())
                + " entityXYZ=" + xyz(entity.getLocation())
                + " distanceSquared=" + player.getLocation().distanceSquared(entity.getLocation())
                + " gameMode=" + player.getGameMode()
                + " online=" + player.isOnline()
                + " cancelled=" + event.isCancelled());
    }

    private static String xyz(Location location) {
        return String.format(java.util.Locale.ROOT, "%.3f,%.3f,%.3f", location.getX(), location.getY(), location.getZ());
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) return false;
        try {
            switch (args[0]) {
                case "npc" -> createNpc(args);
                case "verify-position" -> verifyPlayerPosition(args);
                case "report" -> report(args);
                case "mark" -> marker(args);
                case "isolation" -> isolation(args);
                case "force-start" -> forceStart(args, sender);
                default -> sender.sendMessage("usage: mrtest npc|verify-position|report|mark|isolation|force-start");
            }
            return true;
        } catch (Throwable failure) {
            getLogger().log(Level.SEVERE, "MRTEST_COMMAND_FAILED action=" + args[0], failure);
            return true;
        }
    }

    private void createNpc(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("npc <name>");
        Class<?> api = Class.forName("net.citizensnpcs.api.CitizensAPI");
        Object registry = api.getMethod("getNPCRegistry").invoke(null);
        Object npc = registry.getClass().getMethod("createNPC", EntityType.class, String.class)
                .invoke(registry, EntityType.PLAYER, args[1]);
        Player testPlayer = Bukkit.getOnlinePlayers().stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("a real test player must be online before NPC creation"));
        Location playerSpawn = testPlayer.getLocation().clone();
        World world = playerSpawn.getWorld();
        int spawnX = playerSpawn.getBlockX();
        int spawnZ = playerSpawn.getBlockZ();
        int spawnY = world.getHighestBlockYAt(spawnX, spawnZ) + 1;
        // Set the disposable world's normal spawn point on the local surface around the first real
        // player before remaining clients connect. Join-time player locations can still be falling;
        // using terrain height avoids placing the spawn and NPC in midair. This is world setup, not
        // a player teleport; Paper performs all subsequent player placement normally.
        world.setSpawnLocation(spawnX, spawnY, spawnZ);
        if (!world.setGameRule(GameRule.SPAWN_RADIUS, 0)) {
            throw new IllegalStateException("could not set disposable Hub respawn radius to zero");
        }
        Location safeSpawn = new Location(world, spawnX + 0.5, spawnY, spawnZ + 0.5,
                playerSpawn.getYaw(), playerSpawn.getPitch());
        Location location = safeSpawn.clone().add(1.0, 0.0, 0.0);
        boolean spawned = (Boolean) npc.getClass().getMethod("spawn", Location.class).invoke(npc, location);
        int id = ((Number) npc.getClass().getMethod("getId").invoke(npc)).intValue();
        UUID uuid = (UUID) npc.getClass().getMethod("getUniqueId").invoke(npc);
        Object entity = npc.getClass().getMethod("getEntity").invoke(npc);
        int entityId = ((Number) entity.getClass().getMethod("getEntityId").invoke(entity)).intValue();
        getLogger().info("MRTEST_NPC_CREATED id=" + id + " uuid=" + uuid + " entityId=" + entityId
                + " name=" + args[1] + " spawned=" + spawned + " world=" + world.getName()
                + " near=" + testPlayer.getName() + " worldSpawn=" + world.getSpawnLocation().getBlockX() + ","
                + world.getSpawnLocation().getBlockY() + "," + world.getSpawnLocation().getBlockZ()
                + " xyz=" + location.getX() + "," + location.getY() + "," + location.getZ());
    }

    private void verifyPlayerPosition(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("verify-position <npcId> <testPlayer>");
        if (!args[2].matches("MRTest(?:0[1-9]|1[0-6])")) {
            throw new IllegalArgumentException("only disposable MRTest01-MRTest16 clients may be verified");
        }
        int npcId = Integer.parseInt(args[1]);
        Player player = Bukkit.getPlayerExact(args[2]);
        if (player == null || !player.isOnline()) {
            throw new IllegalArgumentException("test player is not online: " + args[2]);
        }
        Class<?> api = Class.forName("net.citizensnpcs.api.CitizensAPI");
        Object registry = api.getMethod("getNPCRegistry").invoke(null);
        Object npc = registry.getClass().getMethod("getById", int.class).invoke(registry, npcId);
        if (npc == null) throw new IllegalArgumentException("Citizens NPC does not exist: " + npcId);
        Object rawEntity = npc.getClass().getMethod("getEntity").invoke(npc);
        if (!(rawEntity instanceof org.bukkit.entity.Entity entity) || !entity.isValid()) {
            throw new IllegalStateException("Citizens NPC is not spawned: " + npcId);
        }
        Location playerLocation = player.getLocation();
        Location npcLocation = entity.getLocation();
        boolean sameWorld = playerLocation.getWorld() == npcLocation.getWorld();
        double distanceSquared = sameWorld ? playerLocation.distanceSquared(npcLocation) : Double.POSITIVE_INFINITY;
        boolean onGround = player.isOnGround();
        // Independently confirm the server's player bounding box intersects a real block collision
        // shape immediately below. This supplements Paper's onGround state without teleporting or
        // inferring client state. A tiny epsilon excludes mere face-touching at a ledge.
        org.bukkit.util.BoundingBox playerBox = player.getBoundingBox();
        double feetY = playerBox.getMinY();
        boolean collisionBelow = false;
        if (sameWorld) {
            int minX = (int) Math.floor(playerBox.getMinX());
            int maxX = (int) Math.floor(Math.nextDown(playerBox.getMaxX()));
            int minZ = (int) Math.floor(playerBox.getMinZ());
            int maxZ = (int) Math.floor(Math.nextDown(playerBox.getMaxZ()));
            int blockY = (int) Math.floor(feetY - 1.0E-4);
            org.bukkit.util.BoundingBox feetSlab = new org.bukkit.util.BoundingBox(
                    playerBox.getMinX(), feetY - 1.0E-4, playerBox.getMinZ(),
                    playerBox.getMaxX(), feetY, playerBox.getMaxZ());
            for (int x = minX; x <= maxX && !collisionBelow; x++) {
                for (int z = minZ; z <= maxZ && !collisionBelow; z++) {
                    org.bukkit.block.Block block = playerLocation.getWorld().getBlockAt(x, blockY, z);
                    for (org.bukkit.util.BoundingBox shape : block.getCollisionShape().getBoundingBoxes()) {
                        org.bukkit.util.BoundingBox worldShape = shape.clone().shift(x, blockY, z);
                        if (worldShape.overlaps(feetSlab)) {
                            collisionBelow = true;
                            break;
                        }
                    }
                }
            }
        }
        boolean inRange = sameWorld && distanceSquared <= 6.25;
        if (!sameWorld || !inRange || !onGround || !collisionBelow) {
            getLogger().info("MRTEST_PLAYER_POSITION_NOT_VERIFIED player=" + player.getUniqueId()
                    + " username=" + player.getName() + " npcId=" + npcId
                    + " sameWorld=" + sameWorld + " distanceSquared=" + distanceSquared
                    + " inRange=" + inRange + " onGround=" + onGround + " collisionBelow=" + collisionBelow
                    + " feetY=" + feetY + " xyz=" + xyz(playerLocation) + " npcXYZ=" + xyz(npcLocation));
            return;
        }
        getLogger().info("MRTEST_PLAYER_POSITION_VERIFIED player=" + player.getUniqueId()
                + " username=" + player.getName() + " npcId=" + npcId
                + " distanceSquared=" + distanceSquared + " inRange=" + inRange
                + " onGround=" + onGround + " collisionBelow=" + collisionBelow
                + " feetY=" + feetY + " xyz=" + xyz(playerLocation) + " npcXYZ=" + xyz(npcLocation));
    }

    private void forceStart(String[] args, CommandSender sender) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("force-start <matchId>");
        int matchId = Integer.parseInt(args[1]);
        Plugin gamePlugin = Bukkit.getPluginManager().getPlugin("MaceRoulette");
        if (gamePlugin == null) throw new IllegalStateException("MaceRoulette plugin is not loaded");
        Object backend = gamePlugin.getClass().getMethod("networkBackend").invoke(gamePlugin);
        if (backend == null) throw new IllegalStateException("network backend is not active");
        @SuppressWarnings("unchecked") Map<Integer, Object> entries =
                (Map<Integer, Object>) field(backend, "entries");
        Object entry = entries.get(matchId);
        if (entry == null) throw new IllegalArgumentException("unknown active test match " + matchId);
        Object allocator = field(backend, "allocator");
        Class<?> matchIdType = Class.forName("dev.maceroulette.network.domain.MatchId");
        Object domainId = matchIdType.getConstructor(int.class).newInstance(matchId);
        Optional<?> aggregateResult = (Optional<?>) allocator.getClass()
                .getMethod("find", matchIdType).invoke(allocator, domainId);
        Object aggregate = aggregateResult.orElseThrow(() -> new IllegalStateException("match aggregate is missing"));
        Class<?> lifecycleType = Class.forName("dev.maceroulette.network.domain.MatchLifecycle");
        Object countdown = Enum.valueOf((Class<Enum>) lifecycleType.asSubclass(Enum.class), "COUNTDOWN");
        Object starting = Enum.valueOf((Class<Enum>) lifecycleType.asSubclass(Enum.class), "STARTING");
        Object running = Enum.valueOf((Class<Enum>) lifecycleType.asSubclass(Enum.class), "RUNNING");
        String lifecycle = invoke(aggregate, "lifecycle").toString();
        if (lifecycle.equals("WAITING")) {
            aggregate.getClass().getMethod("transitionTo", lifecycleType).invoke(aggregate, countdown);
            lifecycle = invoke(aggregate, "lifecycle").toString();
        }
        if (lifecycle.equals("COUNTDOWN")) {
            int countdownSeconds = aggregate.getClass().getField("COUNTDOWN_SECONDS").getInt(null);
            aggregate.getClass().getMethod("advanceCountdown", int.class).invoke(aggregate, countdownSeconds);
            lifecycle = invoke(aggregate, "lifecycle").toString();
        }
        if (!lifecycle.equals("STARTING")) {
            throw new IllegalStateException("test match aggregate did not enter STARTING: " + lifecycle);
        }
        Object runtime = field(entry, "runtime");
        Object game = runtime.getClass().getMethod("game").invoke(runtime);
        boolean started = (Boolean) game.getClass().getMethod("forceStart", CommandSender.class)
                .invoke(game, sender);
        if (started) aggregate.getClass().getMethod("transitionTo", lifecycleType).invoke(aggregate, running);
        Object state = game.getClass().getMethod("state").invoke(game);
        getLogger().info("MRTEST_MATCH_FORCE_START match=" + matchId + " result=" + started
                + " state=" + state + " lifecycle=" + invoke(aggregate, "lifecycle"));
        if (!started) throw new IllegalStateException("test match force-start was refused: " + matchId);
    }

    private void report(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("report <correlation>");
        var plugin = Bukkit.getPluginManager().getPlugin("MaceRoulette");
        if (plugin == null) throw new IllegalStateException("MaceRoulette plugin not loaded");
        Method backendMethod = plugin.getClass().getMethod("networkBackend");
        Object backend = backendMethod.invoke(plugin);
        if (backend == null) throw new IllegalStateException("backend role is not active");
        @SuppressWarnings("unchecked") List<Integer> ids = (List<Integer>) backend.getClass().getMethod("matchIds").invoke(backend);
        Field entriesField = backend.getClass().getDeclaredField("entries");
        entriesField.setAccessible(true);
        @SuppressWarnings("unchecked") Map<Integer, Object> entries = (Map<Integer, Object>) entriesField.get(backend);
        Object allocator = readField(backend, "allocator");
        @SuppressWarnings("unchecked") List<Object> aggregateSnapshot = (List<Object>) invoke(allocator, "matches");
        List<Map<String, Object>> allocatorMatches = new ArrayList<>();
        int reservationCount = 0;
        int membershipCount = 0;
        for (Object aggregate : aggregateSnapshot) {
            Map<String, Object> row = new LinkedHashMap<>();
            Object matchId = invoke(aggregate, "id");
            row.put("id", invoke(matchId, "value"));
            row.put("generation", invoke(aggregate, "generation"));
            @SuppressWarnings("unchecked") List<Object> reservations = (List<Object>) invoke(aggregate, "reservations");
            @SuppressWarnings("unchecked") List<Object> memberships = (List<Object>) invoke(aggregate, "memberships");
            Map<String, Integer> states = new LinkedHashMap<>();
            for (Object membership : memberships) {
                String state = invoke(membership, "state").toString();
                states.merge(state, 1, Integer::sum);
            }
            reservationCount += reservations.size();
            membershipCount += memberships.size();
            row.put("reservations", reservations.size());
            row.put("memberships", states);
            allocatorMatches.add(row);
        }
        List<Map<String, Object>> loadedManagedWorlds = new ArrayList<>();
        for (World world : Bukkit.getWorlds()) {
            if (world.getName().startsWith("mr_match_")) {
                loadedManagedWorlds.add(Map.of("name", world.getName(), "players", world.getPlayers().size()));
            }
        }
        Path pluginData = plugin.getDataFolder().toPath();
        int ownerMarkers = countFiles(pluginData.resolve("network-backend/world-owners"), ".properties");
        int snapshotRecords = countFiles(pluginData.resolve("matches"), ".snapshot")
                + countFiles(pluginData.resolve("network-pending-player-snapshots"), ".snapshot");
        int partialSnapshotFiles = countFiles(pluginData.resolve("matches"), ".tmp")
                + countFiles(pluginData.resolve("network-pending-player-snapshots"), ".tmp");
        List<String> managedWorldDirectories = new ArrayList<>();
        Path worldContainer = Bukkit.getWorldContainer().toPath();
        if (java.nio.file.Files.isDirectory(worldContainer)) {
            try (var children = java.nio.file.Files.list(worldContainer)) {
                children.filter(path -> path.getFileName().toString().startsWith("mr_match_"))
                        .forEach(path -> managedWorldDirectories.add(path.getFileName().toString()));
            }
        }
        List<Map<String, Object>> matches = new ArrayList<>();
        for (int id : ids) {
            Object entry = entries.get(id);
            Object runtime = readField(entry, "runtime");
            Object ownedWorld = readField(entry, "world");
            Object game = invoke(runtime, "game");
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", id);
            row.put("generation", invoke(ownedWorld, "generation"));
            row.put("world", invoke(ownedWorld, "name"));
            // Presence in the registry's active runtime map is the backend's live-runtime signal.
            // Avoid NetworkBackendRegistry.match(): it synchronously enters the allocator while
            // network admission workers may be waiting for Paper's main thread.
            row.put("runtimeActive", runtime != null);
            Object matchView = ((Optional<?>) backend.getClass().getMethod("match", int.class)
                    .invoke(backend, id)).orElse(null);
            row.put("lifecycle", matchView == null ? "missing" : invoke(matchView, "lifecycle"));
            String gameState = invoke(game, "state").toString();
            row.put("gameState", gameState);
            List<String> members = new ArrayList<>();
            for (var player : Bukkit.getOnlinePlayers()) {
                if ((Boolean) game.getClass().getMethod("ownsPlayer", UUID.class).invoke(game, player.getUniqueId())) {
                    members.add(player.getUniqueId().toString());
                }
            }
            row.put("members", members);
            Object session = game.getClass().getMethod("session").invoke(game);
            String assassin = "";
            boolean weaponDelivered = false;
            if (session != null) {
                @SuppressWarnings("unchecked") Optional<UUID> chosen = (Optional<UUID>)
                        session.getClass().getMethod("assassin").invoke(session);
                assassin = chosen.map(UUID::toString).orElse("");
                if (chosen.isPresent()) {
                    var player = Bukkit.getPlayer(chosen.get());
                    weaponDelivered = player != null && player.isOnline()
                            && player.getInventory().getItem(0) != null
                            && player.getInventory().getItem(0).getType() == Material.MACE
                            && player.getInventory().getItem(1) != null
                            && player.getInventory().getItem(1).getType() == Material.WIND_CHARGE;
                }
                row.put("livingPlayers", session.getClass().getMethod("livingCount").invoke(session));
            }
            row.put("assassin", assassin);
            row.put("weaponDelivered", weaponDelivered);
            matches.add(row);
        }
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("accepting", backend.getClass().getMethod("isAccepting").invoke(backend));
        report.put("activeMatches", ids.size());
        report.put("matches", matches);
        report.put("allocatorMatches", allocatorMatches);
        report.put("allocatorReservations", reservationCount);
        report.put("allocatorMemberships", membershipCount);
        report.put("registryEntries", entries.size());
        report.put("loadedManagedWorlds", loadedManagedWorlds);
        report.put("managedWorldDirectories", managedWorldDirectories);
        report.put("ownerMarkers", ownerMarkers);
        report.put("snapshotRecords", snapshotRecords);
        report.put("partialSnapshotFiles", partialSnapshotFiles);
        getLogger().info("MRTEST_REPORT correlation=" + args[1] + " data=" + json(report));
    }

    private static int countFiles(Path root, String suffix) throws Exception {
        if (!java.nio.file.Files.exists(root)) return 0;
        try (var paths = java.nio.file.Files.walk(root)) {
            return (int) paths.filter(java.nio.file.Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(suffix)).count();
        }
    }

    private void marker(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("mark <match-id> <marker>");
        if (!args[2].matches("MRTEST_MATCH_AUDIENCE_[0-9]+")) {
            throw new IllegalArgumentException("marker must be a test audience token");
        }
        Object runtime = runtime(Integer.parseInt(args[1]));
        Object ui = invoke(runtime, "ui");
        ui.getClass().getMethod("broadcastRaw", Component.class).invoke(ui, Component.text(args[2]));
        getLogger().info("MRTEST_MARKER_SENT match=" + args[1] + " marker=" + args[2]);
    }

    private void isolation(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("isolation <match-a> <match-b>");
        int idA = Integer.parseInt(args[1]);
        int idB = Integer.parseInt(args[2]);
        Object runtimeA = runtime(idA);
        Object runtimeB = runtime(idB);
        Object arenaA = invoke(runtimeA, "arena");
        Object arenaB = invoke(runtimeB, "arena");
        World worldA = (World) invoke(arenaA, "world");
        World worldB = (World) invoke(arenaB, "world");
        Location center = (Location) invoke(arenaA, "centerLocation");
        int x = center.getBlockX(), y = worldA.getMaxHeight() - 8, z = center.getBlockZ();
        // Reuse the already-loaded arena chunk at a high, unused Y coordinate. Probing an arbitrary
        // distant coordinate made Paper synchronously generate new chunks during an active match.
        worldB.getBlockAt(x, y, z).setType(Material.AIR, false);
        worldA.getBlockAt(x, y, z).setType(Material.GOLD_BLOCK, false);
        boolean separateWorlds = !worldA.getUID().equals(worldB.getUID());
        boolean markerPresent = worldA.getBlockAt(x, y, z).getType() == Material.GOLD_BLOCK;
        boolean isolatedBlock = worldB.getBlockAt(x, y, z).getType() == Material.AIR;
        Object plugin = invoke(runtimeA, "plugin");
        Object backend = plugin.getClass().getMethod("networkBackend").invoke(plugin);
        @SuppressWarnings("unchecked") Map<Integer, Object> entries =
                (Map<Integer, Object>) readField(backend, "entries");
        Object entryA = entries.get(idA);
        Object entryB = entries.get(idB);
        boolean distinctTickTasks = field(entryA, "tickTask") != field(entryB, "tickTask");
        String[] isolatedComponents = {"game", "ui", "clones", "arena", "lobby", "items", "maceManager",
                "freeze", "swaps", "eliminations", "playerStates"};
        boolean componentsDistinct = true;
        for (String component : isolatedComponents) {
            componentsDistinct &= invoke(runtimeA, component) != invoke(runtimeB, component);
        }
        @SuppressWarnings("unchecked") Map<UUID, Location> clonesA = (Map<UUID, Location>) invoke(invoke(runtimeA, "clones"), "cloneLocations");
        @SuppressWarnings("unchecked") Map<UUID, Location> clonesB = (Map<UUID, Location>) invoke(invoke(runtimeB, "clones"), "cloneLocations");
        Set<UUID> overlappingCloneOwners = new HashSet<>(clonesA.keySet());
        overlappingCloneOwners.retainAll(clonesB.keySet());
        boolean clonesDistinct = !clonesA.isEmpty() && !clonesB.isEmpty() && overlappingCloneOwners.isEmpty();
        getLogger().info("MRTEST_ISOLATION matchA=" + idA + " matchB=" + idB
                + " worldA=" + worldA.getName() + " worldB=" + worldB.getName()
                + " distinctWorlds=" + separateWorlds + " markerPresent=" + markerPresent
                + " blockIsolated=" + isolatedBlock + " distinctTickTasks=" + distinctTickTasks
                + " componentsDistinct=" + componentsDistinct + " clonesDistinct=" + clonesDistinct
                + " cloneCounts=" + clonesA.size() + "," + clonesB.size());
        if (!separateWorlds || !markerPresent || !isolatedBlock || !distinctTickTasks
                || !componentsDistinct || !clonesDistinct) {
            throw new AssertionError("managed match runtime isolation failed");
        }
    }

    private Object runtime(int id) throws Exception {
        Object backend = Bukkit.getPluginManager().getPlugin("MaceRoulette").getClass()
                .getMethod("networkBackend").invoke(Bukkit.getPluginManager().getPlugin("MaceRoulette"));
        Field entriesField = backend.getClass().getDeclaredField("entries");
        entriesField.setAccessible(true);
        Object entry = ((Map<?, ?>) entriesField.get(backend)).get(id);
        if (entry == null) throw new IllegalArgumentException("missing active match " + id);
        return field(entry, "runtime");
    }

    private static Object invoke(Object target, String method) throws Exception {
        Method reflected = target.getClass().getDeclaredMethod(method);
        reflected.setAccessible(true);
        return reflected.invoke(target);
    }

    private static Object readField(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static String json(Object value) {
        if (value == null) return "null";
        if (value instanceof String text) return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
        if (value instanceof Number || value instanceof Boolean) return value.toString();
        if (value instanceof Map<?, ?> map) {
            List<String> entries = new ArrayList<>();
            for (var entry : map.entrySet()) entries.add(json(String.valueOf(entry.getKey())) + ":" + json(entry.getValue()));
            return "{" + String.join(",", entries) + "}";
        }
        if (value instanceof Iterable<?> iterable) {
            List<String> entries = new ArrayList<>();
            for (Object item : iterable) entries.add(json(item));
            return "[" + String.join(",", entries) + "]";
        }
        return json(value.toString());
    }
}
