package dev.maceroulette.game.clone;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Packet based fake-player renderer.
 *
 * <p>A clone is <em>not</em> a server entity: the plugin announces a fake game profile (with the
 * real skin texture taken from the owner) and spawns a client-side player entity at the mirrored
 * position. That gives a convincing clone (real skin, correct model, armour, held item) without
 * creating entities that could ever be targeted, counted, damaged or dropped.</p>
 *
 * <p>All Minecraft internals are accessed reflectively and every step degrades gracefully:
 * if anything is missing on the server build the renderer reports itself unavailable and the
 * {@link CloneManager} falls back to the {@link MannequinCloneRenderer}.</p>
 */
public final class PacketCloneRenderer implements CloneRenderer {

    private final JavaPlugin plugin;
    private final Map<UUID, Clone> clones = new HashMap<>();
    private final AtomicBoolean active = new AtomicBoolean(false);
    private int nextEntityId = 2_000_000;
    private String status = "not initialised";
    private boolean equipmentSupported = true;
    private boolean teleportSupported = true;

    private Class<?> addEntityClass;
    private Class<?> removeEntitiesClass;
    private Class<?> playerInfoUpdateClass;
    private Class<?> playerInfoEntryClass;
    private Class<?> playerInfoRemoveClass;
    private Class<?> actionClass;
    private Class<?> teleportClass;
    private Class<?> positionSyncClass;
    private Class<?> positionMoveRotationClass;
    private Class<?> vec3Class;
    private Class<?> entityTypeClass;
    private Class<?> gameTypeClass;
    private Class<?> equipmentPacketClass;
    private Class<?> equipmentSlotClass;
    private Class<?> nmsItemStackClass;
    private Class<?> craftItemStackClass;
    private Class<?> pairClass;
    private Class<?> relativeClass;
    private Class<?> posRotClass;
    private Class<?> posClass;

    public PacketCloneRenderer(JavaPlugin plugin) {
        this.plugin = plugin;
        this.status = "probing server classes";
    }

    @Override
    public String name() {
        return "packets";
    }

    /** Resolves every class/method once. Returns true when the renderer can be used. */
    public boolean initialise() {
        try {
            addEntityClass = Reflect.cls("net.minecraft.network.protocol.game.ClientboundAddEntityPacket");
            removeEntitiesClass = Reflect.cls("net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket");
            playerInfoUpdateClass = Reflect.cls("net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket");
            playerInfoEntryClass = Reflect.cls("net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket$Entry");
            playerInfoRemoveClass = Reflect.cls("net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket");
            actionClass = Reflect.cls("net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket$Action");
            teleportClass = Reflect.cls("net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket");
            positionSyncClass = Reflect.cls("net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket");
            positionMoveRotationClass = Reflect.cls("net.minecraft.world.entity.PositionMoveRotation");
            vec3Class = Reflect.cls("net.minecraft.world.phys.Vec3");
            entityTypeClass = Reflect.cls("net.minecraft.world.entity.EntityType");
            gameTypeClass = Reflect.cls("net.minecraft.world.level.GameType");
            equipmentPacketClass = Reflect.cls("net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket");
            equipmentSlotClass = Reflect.cls("net.minecraft.world.entity.EquipmentSlot");
            nmsItemStackClass = Reflect.cls("net.minecraft.world.item.ItemStack");
            craftItemStackClass = Reflect.cls("org.bukkit.craftbukkit.inventory.CraftItemStack");
            pairClass = Reflect.cls("com.mojang.datafixers.util.Pair");
            relativeClass = Reflect.cls("net.minecraft.world.entity.RelativeMovement");
            posRotClass = Reflect.cls("net.minecraft.network.protocol.game.ClientboundMoveEntityPacket$PosRot");
            posClass = Reflect.cls("net.minecraft.network.protocol.game.ClientboundMoveEntityPacket$Pos");

            List<String> missing = new ArrayList<>();
            if (addEntityClass == null) missing.add("ClientboundAddEntityPacket");
            if (removeEntitiesClass == null) missing.add("ClientboundRemoveEntitiesPacket");
            if (playerInfoUpdateClass == null) missing.add("ClientboundPlayerInfoUpdatePacket");
            if (playerInfoEntryClass == null) missing.add("Entry");
            if (actionClass == null) missing.add("Action");
            if (entityTypeClass == null) missing.add("EntityType");
            if (gameTypeClass == null) missing.add("GameType");
            if (!missing.isEmpty()) {
                status = "missing NMS classes: " + String.join(", ", missing);
                plugin.getLogger().warning("[clones] Packet renderer unavailable (" + status
                        + "); falling back to mannequin clones.");
                return false;
            }
            teleportSupported = (positionSyncClass != null && positionMoveRotationClass != null)
                    || hasAbsoluteTeleportConstructor() || posRotClass != null;
            if (!teleportSupported) {
                status = "no usable movement packet found";
                plugin.getLogger().warning("[clones] Packet renderer cannot move clones (" + status + ").");
                return false;
            }
            if (craftItemStackClass == null || equipmentPacketClass == null || pairClass == null) {
                equipmentSupported = false;
            }
            status = "ready (movement=" + movementMode() + ", equipment=" + equipmentSupported + ")";
            plugin.getLogger().info("[clones] Packet renderer " + status);
            return true;
        } catch (Throwable t) {
            status = "initialisation failed: " + t.getClass().getSimpleName() + " " + t.getMessage();
            plugin.getLogger().log(Level.WARNING, "[clones] Packet renderer initialisation failed", t);
            return false;
        }
    }

    private static final class Clone {
        final UUID owner;
        final UUID profileId;
        final String name;
        final int entityId;
        final Object gameProfile;
        Location lastLocation;
        float lastYaw;
        float lastPitch;
        double lastX;
        double lastY;
        double lastZ;
        boolean spawned;
        String lastEquipment = "";

        Clone(UUID owner, UUID profileId, String name, int entityId, Object gameProfile) {
            this.owner = owner;
            this.profileId = profileId;
            this.name = name;
            this.entityId = entityId;
            this.gameProfile = gameProfile;
        }
    }

    @Override
    public void spawn(Player owner) {
        remove(owner);
        try {
            Object handle = craftHandle(owner);
            Object realProfile = handle == null ? null : Reflect.call(handle, "getGameProfile");
            UUID profileId = UUID.randomUUID();
            Object profile = buildProfile(owner, realProfile, profileId);
            if (profile == null) {
                status = "could not build a game profile";
                return;
            }
            Clone clone = new Clone(owner.getUniqueId(), profileId, owner.getName(),
                    nextEntityId++, profile);
            announceProfile(owner, clone);
            clones.put(owner.getUniqueId(), clone);
            active.set(true);
            // The clone is positioned by the first update() call (the mirrored location),
            // never at the owner's own position.
        } catch (Throwable t) {
            status = "spawn failed: " + t.getClass().getSimpleName() + ": " + t.getMessage();
            plugin.getLogger().log(Level.WARNING, "[clones] Could not spawn packet clone for "
                    + owner.getName(), t);
        }
    }

    private Object buildProfile(Player owner, Object realProfile, UUID profileId) {
        try {
            Class<?> profileClass = Class.forName("com.mojang.authlib.GameProfile");
            Object profile;
            if (realProfile != null) {
                profile = profileClass.getConstructor(UUID.class, String.class)
                        .newInstance(profileId, owner.getName());
                Object source = Reflect.call(realProfile, "getProperties");
                Object target = Reflect.call(profile, "getProperties");
                if (source != null && target != null) {
                    Object entries = Reflect.call(source, "entries");
                    if (entries instanceof Iterable<?> iterable) {
                        for (Object entry : iterable) {
                            if (entry instanceof Map.Entry<?, ?> mapEntry) {
                                Reflect.call(target, "put", mapEntry.getKey(), mapEntry.getValue());
                            }
                        }
                    }
                }
            } else {
                profile = profileClass.getConstructor(UUID.class, String.class)
                        .newInstance(profileId, owner.getName());
            }
            return profile;
        } catch (Throwable t) {
            plugin.getLogger().log(Level.FINE, "[clones] profile copy failed", t);
            return null;
        }
    }

    private Object craftHandle(Player player) {
        Object handle = Reflect.call(player, "getHandle");
        if (handle != null) {
            return handle;
        }
        return null;
    }

    // ------------------------------------------------------------------ packets

    private void announceProfile(Player viewer, Clone clone) {
        try {
            Object action = Reflect.enumSet(actionClass, "ADD_PLAYER", "UPDATE_LISTED");
            if (action == null) {
                action = Reflect.enumSet(actionClass, "ADD_PLAYER");
            }
            Object entry = Reflect.newRecord(playerInfoEntryClass, (name, type) -> {
                switch (name) {
                    case "profileId":
                    case "id":
                        return clone.profileId;
                    case "profile":
                    case "gameProfile":
                        return clone.gameProfile;
                    case "listed":
                        return Boolean.FALSE;
                    case "latency":
                        return 0;
                    case "gameMode":
                    case "gameType":
                        return gameMode();
                    case "displayName":
                    case "chatSession":
                        return null;
                    case "listOrder":
                        return 0;
                    case "showHat":
                        return Boolean.TRUE;
                    default:
                        return defaultValue(type);
                }
            });
            if (entry == null) {
                status = "player info entry could not be constructed";
                return;
            }
            Object packet = Reflect.newInstance(playerInfoUpdateClass, action, List.of(entry));
            if (packet == null) {
                packet = Reflect.newInstance(playerInfoUpdateClass, action, entry);
            }
            if (packet == null) {
                status = "player info packet could not be constructed";
                return;
            }
            sendToAll(packet);
        } catch (Throwable t) {
            plugin.getLogger().log(Level.FINE, "[clones] announceProfile failed", t);
        }
    }

    private Object gameMode() {
        return Reflect.staticField(gameTypeClass, "SURVIVAL");
    }

    private Object entityTypePlayer() {
        return Reflect.staticField(entityTypeClass, "PLAYER");
    }

    private void spawnEntity(Player owner, Clone clone, Location loc) {
        Object type = entityTypePlayer();
        if (type == null) {
            status = "EntityType.PLAYER missing";
            return;
        }
        Object vec = Reflect.newInstance(vec3Class, 0.0D, 0.0D, 0.0D);
        Object packet = Reflect.newInstance(addEntityClass,
                clone.entityId, clone.profileId, loc.getX(), loc.getY(), loc.getZ(),
                loc.getPitch(), loc.getYaw(), type, 0, vec, (double) loc.getYaw());
        if (packet == null) {
            status = "AddEntityPacket constructor not found";
            plugin.getLogger().warning("[clones] Could not build spawn packet (" + status + ")");
            return;
        }
        sendToAll(packet);
        clone.spawned = true;
        clone.lastX = loc.getX();
        clone.lastY = loc.getY();
        clone.lastZ = loc.getZ();
        clone.lastYaw = loc.getYaw();
        clone.lastPitch = loc.getPitch();
        clone.lastLocation = loc.clone();
    }

    /** Removes the client side entity so it can be re-added at a distant position. */
    private void despawnEntity(Clone clone) {
        try {
            Object packet = Reflect.newInstance(removeEntitiesClass, new int[]{clone.entityId});
            if (packet != null) {
                sendToAll(packet);
            }
        } catch (Throwable t) {
            plugin.getLogger().log(Level.FINE, "[clones] despawn failed", t);
        }
        clone.spawned = false;
    }

    @Override
    public void update(Player owner, Location mirrored) {
        Clone clone = clones.get(owner.getUniqueId());
        if (clone == null) {
            return;
        }
        if (!clone.spawned) {
            spawnEntity(owner, clone, mirrored);
            sendEquipmentIfChanged(owner, clone);
            return;
        }
        Location previous = clone.lastLocation;
        if (previous != null && previous.getWorld() == mirrored.getWorld()
                && previous.distanceSquared(mirrored) < 0.0009
                && Math.abs(previous.getYaw() - mirrored.getYaw()) < 1.0f
                && Math.abs(clone.lastPitch - mirrored.getPitch()) < 1.0f) {
            sendEquipmentIfChanged(owner, clone);
            return;
        }
        Object packet = buildMovePacket(clone, mirrored);
        if (packet == null) {
            // The position jumped further than a relative packet can express: re-add the entity.
            despawnEntity(clone);
            spawnEntity(owner, clone, mirrored);
            sendEquipmentIfChanged(owner, clone);
            return;
        }
        clone.lastLocation = mirrored.clone();
        clone.lastPitch = mirrored.getPitch();
        sendToAll(packet);
        sendEquipmentIfChanged(owner, clone);
    }

    private boolean hasAbsoluteTeleportConstructor() {
        if (teleportClass == null) {
            return false;
        }
        for (java.lang.reflect.Constructor<?> ctor : teleportClass.getDeclaredConstructors()) {
            Class<?>[] params = ctor.getParameterTypes();
            if (params.length >= 4 && params[0] == int.class) {
                return true;
            }
        }
        return false;
    }

    private String movementMode() {
        if (positionSyncClass != null && positionMoveRotationClass != null) {
            return "PositionSync";
        }
        if (hasAbsoluteTeleportConstructor()) {
            return "Teleport";
        }
        return posClass != null ? "MoveEntity(PosRot+Pos)" : "MoveEntity(PosRot)";
    }

    /**
     * Builds a movement packet for the given location. Paper 1.21.2+ accepts an absolute
     * {@code ClientboundEntityPositionSyncPacket}; on 1.21.x builds where the only teleport packet
     * takes a live {@code Entity}, relative {@code ClientboundMoveEntityPacket} packets are used
     * instead (and the clone is re-spawned when the jump is too large for one packet).
     */
    private Object buildMovePacket(Clone clone, Location loc) {
        Object absolute = buildAbsoluteMovePacket(clone, loc);
        if (absolute != null) {
            return absolute;
        }
        return buildRelativeMovePacket(clone, loc);
    }

    private Object buildAbsoluteMovePacket(Clone clone, Location loc) {
        Object rotation = buildPositionMoveRotation(loc);
        if (positionSyncClass != null && rotation != null) {
            Object packet = Reflect.newInstance(positionSyncClass, clone.entityId, rotation, Boolean.FALSE);
            if (packet != null) {
                return packet;
            }
        }
        if (teleportClass == null) {
            return null;
        }
        if (rotation != null && relativeClass != null) {
            Object rel = relativeSet();
            if (rel != null) {
                Object packet = Reflect.newInstance(teleportClass, clone.entityId, rotation, rel, Boolean.FALSE);
                if (packet != null) {
                    return packet;
                }
            }
        }
        if (!hasAbsoluteTeleportConstructor()) {
            return null;
        }
        // Last resort on builds that expose a plain numeric constructor.
        Object legacy = Reflect.newInstance(teleportClass, clone.entityId,
                loc.getX(), loc.getY(), loc.getZ(), loc.getYaw(), loc.getPitch(), false);
        return legacy;
    }

    /** Relative move packets carry deltas in 1/4096 of a block and a signed byte rotation. */
    private Object buildRelativeMovePacket(Clone clone, Location loc) {
        double dx = loc.getX() - clone.lastX;
        double dy = loc.getY() - clone.lastY;
        double dz = loc.getZ() - clone.lastZ;
        boolean moved = Math.abs(dx) > 1.0E-4 || Math.abs(dy) > 1.0E-4 || Math.abs(dz) > 1.0E-4;
        boolean turned = Math.abs(loc.getYaw() - clone.lastYaw) > 0.5f
                || Math.abs(loc.getPitch() - clone.lastPitch) > 0.5f;
        if (!moved && !turned) {
            return null; // nothing to send; caller keeps the clone still
        }
        short sx = (short) Math.round(dx * 4096.0);
        short sy = (short) Math.round(dy * 4096.0);
        short sz = (short) Math.round(dz * 4096.0);
        if (moved) {
            long max = 32767L;
            if (Math.abs(Math.round(dx * 4096.0)) > max || Math.abs(Math.round(dy * 4096.0)) > max
                    || Math.abs(Math.round(dz * 4096.0)) > max) {
                return null; // too far for a relative packet: the caller re-spawns the clone
            }
        }
        byte yaw = angleByte(loc.getYaw());
        byte pitch = angleByte(loc.getPitch());
        if (moved && posRotClass != null) {
            return Reflect.newInstance(posRotClass, clone.entityId, sx, sy, sz, yaw, pitch, Boolean.FALSE);
        }
        if (moved && posClass != null) {
            return Reflect.newInstance(posClass, clone.entityId, sx, sy, sz, Boolean.FALSE);
        }
        // Rotation only: PosRot with zero deltas is what vanilla uses for a pure head turn.
        if (posRotClass != null) {
            return Reflect.newInstance(posRotClass, clone.entityId, (short) 0, (short) 0, (short) 0,
                    yaw, pitch, Boolean.FALSE);
        }
        return null;
    }

    private static byte angleByte(float degrees) {
        return (byte) Math.round(degrees * 256.0f / 360.0f);
    }

    private Object relativeSet() {
        if (relativeClass == null) {
            return null;
        }
        try {
            return Reflect.enumSet(relativeClass);
        } catch (Throwable t) {
            return null;
        }
    }

    private Object buildPositionMoveRotation(Location loc) {
        if (positionMoveRotationClass == null) {
            return null;
        }
        try {
            Object absolute = null;
            for (java.lang.reflect.Method method : positionMoveRotationClass.getMethods()) {
                if (method.getName().equals("absolute") && method.getParameterCount() == 5) {
                    absolute = method.invoke(null, loc.getX(), loc.getY(), loc.getZ(),
                            loc.getYaw(), loc.getPitch());
                    break;
                }
            }
            if (absolute != null) {
                return absolute;
            }
            Object vec = Reflect.newInstance(vec3Class, loc.getX(), loc.getY(), loc.getZ());
            Object zero = Reflect.newInstance(vec3Class, 0.0D, 0.0D, 0.0D);
            return Reflect.newInstance(positionMoveRotationClass, vec, zero,
                    loc.getYaw(), loc.getPitch());
        } catch (Throwable t) {
            return null;
        }
    }

    private void sendEquipmentIfChanged(Player owner, Clone clone) {
        if (!equipmentSupported) {
            return;
        }
        try {
            String signature = equipmentSignature(owner);
            if (signature.equals(clone.lastEquipment)) {
                return;
            }
            Object slotEnum = Reflect.staticField(equipmentSlotClass, "MAINHAND");
            if (slotEnum == null) {
                return;
            }
            Object nmsItem = Reflect.staticCall(craftItemStackClass, "asNMSCopy",
                    owner.getInventory().getItemInMainHand());
            if (nmsItem == null) {
                return;
            }
            Object pair = Reflect.staticCall(pairClass, "of", slotEnum, nmsItem);
            if (pair == null) {
                return;
            }
            Object packet = Reflect.newInstance(equipmentPacketClass, clone.entityId, List.of(pair));
            if (packet == null) {
                return;
            }
            clone.lastEquipment = signature;
            sendToAll(packet);
        } catch (Throwable t) {
            equipmentSupported = false;
            plugin.getLogger().log(Level.FINE, "[clones] equipment sync disabled", t);
        }
    }

    private String equipmentSignature(Player owner) {
        StringBuilder sb = new StringBuilder();
        sb.append(owner.getInventory().getItemInMainHand().getType());
        sb.append('|').append(owner.getInventory().getHelmet() == null ? "none"
                : owner.getInventory().getHelmet().getType());
        sb.append('|').append(owner.getInventory().getChestplate() == null ? "none"
                : owner.getInventory().getChestplate().getType());
        return sb.toString();
    }

    @Override
    public void remove(Player owner) {
        Clone clone = clones.remove(owner.getUniqueId());
        if (clone == null) {
            return;
        }
        try {
            Object packet = Reflect.newInstance(removeEntitiesClass, new int[]{clone.entityId});
            if (packet != null) {
                sendToAll(packet);
            }
            if (playerInfoRemoveClass != null) {
                Object infoRemove = Reflect.newInstance(playerInfoRemoveClass, List.of(clone.profileId));
                if (infoRemove != null) {
                    sendToAll(infoRemove);
                }
            }
        } catch (Throwable t) {
            plugin.getLogger().log(Level.FINE, "[clones] remove failed", t);
        }
    }

    @Override
    public void removeAll() {
        for (Clone clone : new ArrayList<>(clones.values())) {
            try {
                Object packet = Reflect.newInstance(removeEntitiesClass, new int[]{clone.entityId});
                if (packet != null) {
                    sendToAll(packet);
                }
                if (playerInfoRemoveClass != null) {
                    Object infoRemove = Reflect.newInstance(playerInfoRemoveClass, List.of(clone.profileId));
                    if (infoRemove != null) {
                        sendToAll(infoRemove);
                    }
                }
            } catch (Throwable t) {
                plugin.getLogger().log(Level.FINE, "[clones] bulk remove failed", t);
            }
        }
        clones.clear();
        active.set(false);
    }

    private void sendToAll(Object packet) {
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            send(viewer, packet);
        }
    }

    private void send(Player viewer, Object packet) {
        Object handle = craftHandle(viewer);
        if (handle == null) {
            return;
        }
        Object connection = Reflect.field(handle, "connection");
        if (connection == null) {
            connection = Reflect.call(handle, "connection");
        }
        if (connection == null) {
            return;
        }
        try {
            java.lang.reflect.Method send = Reflect.find(connection.getClass(), "send", packet);
            if (send == null) {
                send = Reflect.find(connection.getClass(), "sendPacket", packet);
            }
            if (send == null) {
                return;
            }
            send.setAccessible(true);
            send.invoke(connection, packet);
        } catch (Throwable t) {
            plugin.getLogger().log(Level.FINE, "[clones] packet send failed", t);
        }
    }

    @Override
    public boolean isActive() {
        return active.get();
    }

    @Override
    public String status() {
        return status + " / " + clones.size() + " clones";
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) {
            return null;
        }
        if (type == boolean.class) return Boolean.FALSE;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == double.class) return 0.0D;
        if (type == float.class) return 0.0F;
        if (type == short.class) return (short) 0;
        if (type == byte.class) return (byte) 0;
        if (type == char.class) return (char) 0;
        return null;
    }

    /** Exposed for diagnostics: how many clones this renderer currently owns. */
    public int cloneCount() {
        return clones.size();
    }

    public EnumSet<?> actions() {
        try {
            return Reflect.enumSet(actionClass, "ADD_PLAYER");
        } catch (Throwable t) {
            return null;
        }
    }
}
