package dev.maceroulette.game.clone;

import java.util.List;
import java.util.UUID;
import java.util.logging.Level;
import org.bukkit.Location;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** Packet-rendered player model for Mace Roulette's native NPC; Interaction is only its server hit target. */
public final class NativeNpcRenderer {
    private final JavaPlugin plugin;
    private final Class<?> addEntity;
    private final Class<?> removeEntities;
    private final Class<?> playerInfoUpdate;
    private final Class<?> playerInfoEntry;
    private final Class<?> playerInfoRemove;
    private final Class<?> playerInfoAction;
    private final Class<?> entityType;
    private final Class<?> gameType;
    private final Class<?> vec3;
    private final Class<?> dataPacket;
    private final Class<?> dataValue;
    private final Class<?> playerEntity;
    private final Object modelPartsAccessor;

    public NativeNpcRenderer(JavaPlugin plugin) {
        this.plugin = plugin;
        addEntity = Reflect.cls("net.minecraft.network.protocol.game.ClientboundAddEntityPacket");
        removeEntities = Reflect.cls("net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket");
        playerInfoUpdate = Reflect.cls("net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket");
        playerInfoEntry = Reflect.cls("net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket$Entry");
        playerInfoRemove = Reflect.cls("net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket");
        playerInfoAction = Reflect.cls("net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket$Action");
        entityType = Reflect.cls("net.minecraft.world.entity.EntityType");
        gameType = Reflect.cls("net.minecraft.world.level.GameType");
        vec3 = Reflect.cls("net.minecraft.world.phys.Vec3");
        dataPacket = Reflect.cls("net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket");
        dataValue = Reflect.cls("net.minecraft.network.syncher.SynchedEntityData$DataValue");
        playerEntity = Reflect.cls("net.minecraft.world.entity.player.Player");
        modelPartsAccessor = Reflect.staticFieldAny(playerEntity, "DATA_PLAYER_MODE_CUSTOMISATION");
    }

    public boolean available() {
        return addEntity != null && removeEntities != null && playerInfoUpdate != null
                && playerInfoEntry != null && playerInfoRemove != null && playerInfoAction != null
                && entityType != null && gameType != null && vec3 != null;
    }

    public boolean render(Player viewer, Interaction hitbox, UUID profileId, String name,
                          SkinSource.SkinProperty skin) {
        if (!available() || !viewer.getWorld().equals(hitbox.getWorld())) return false;
        boolean profileAdded = false;
        try {
            Object profile = buildProfile(profileId, name, skin);
            Object action = Reflect.enumSet(playerInfoAction, "ADD_PLAYER", "UPDATE_LISTED");
            Object entry = Reflect.newRecord(playerInfoEntry, (component, type) -> switch (component) {
                case "profileId", "id" -> profileId;
                case "profile", "gameProfile" -> profile;
                case "listed" -> Boolean.FALSE;
                case "latency" -> 0;
                case "gameMode", "gameType" -> Reflect.staticField(gameType, "SURVIVAL");
                case "displayName", "chatSession" -> null;
                case "listOrder" -> 0;
                case "showHat" -> Boolean.TRUE;
                default -> primitiveDefault(type);
            });
            if (profile == null || entry == null) return false;
            Object info = Reflect.newInstance(playerInfoUpdate, action, List.of(entry));
            if (info == null || !send(viewer, info)) return false;
            profileAdded = true;
            Location location = hitbox.getLocation();
            Object zero = Reflect.newInstance(vec3, 0.0D, 0.0D, 0.0D);
            Object playerType = Reflect.staticField(entityType, "PLAYER");
            Object add = Reflect.newInstance(addEntity, hitbox.getEntityId(), profileId,
                    location.getX(), location.getY(), location.getZ(), location.getPitch(), location.getYaw(),
                    playerType, 0, zero, (double) location.getYaw());
            if (add == null) {
                remove(viewer, hitbox.getEntityId(), profileId);
                return false;
            }
            if (!send(viewer, add)) {
                remove(viewer, hitbox.getEntityId(), profileId);
                return false;
            }
            sendSkinLayers(viewer, hitbox.getEntityId());
            return true;
        } catch (Throwable failure) {
            if (profileAdded) remove(viewer, hitbox.getEntityId(), profileId);
            plugin.getLogger().log(Level.WARNING, "[native-npc] Could not render player NPC for a viewer.", failure);
            return false;
        }
    }

    public void remove(Player viewer, int entityId, UUID profileId) {
        try {
            Object remove = Reflect.newInstance(removeEntities, new int[]{entityId});
            if (remove != null) send(viewer, remove);
            Object profileRemove = Reflect.newInstance(playerInfoRemove, List.of(profileId));
            if (profileRemove != null) send(viewer, profileRemove);
        } catch (Throwable failure) {
            plugin.getLogger().log(Level.FINE, "[native-npc] NPC remove packet failed.", failure);
        }
    }

    private Object buildProfile(UUID id, String name, SkinSource.SkinProperty skin) throws Exception {
        Class<?> gameProfile = Class.forName("com.mojang.authlib.GameProfile");
        Object profile = gameProfile.getConstructor(UUID.class, String.class).newInstance(id, name);
        if (skin != null && skin.usable()) {
            Class<?> propertyClass = Class.forName("com.mojang.authlib.properties.Property");
            Object property = Reflect.newInstance(propertyClass, "textures", skin.value(), skin.signature());
            Object properties = Reflect.call(profile, "getProperties");
            if (property == null || properties == null) {
                throw new IllegalStateException("Could not attach the signed textures property");
            }
            var put = Reflect.find(properties.getClass(), "put", "textures", property);
            if (put == null) throw new IllegalStateException("Authlib property map has no compatible put method");
            put.setAccessible(true);
            put.invoke(properties, "textures", property);
        }
        return profile;
    }

    private void sendSkinLayers(Player viewer, int entityId) {
        if (dataPacket == null || dataValue == null || modelPartsAccessor == null) return;
        try {
            int accessorId = ((Number) Reflect.call(modelPartsAccessor, "id")).intValue();
            Object serializer = Reflect.call(modelPartsAccessor, "serializer");
            Object value = null;
            for (var constructor : dataValue.getDeclaredConstructors()) {
                Class<?>[] types = constructor.getParameterTypes();
                Object[] args;
                if (types.length == 3 && types[0] == int.class) args = new Object[]{accessorId, serializer, (byte) 0x7f};
                else if (types.length == 3) args = new Object[]{modelPartsAccessor, serializer, (byte) 0x7f};
                else if (types.length == 2 && types[0] == int.class) args = new Object[]{accessorId, (byte) 0x7f};
                else if (types.length == 2) args = new Object[]{modelPartsAccessor, (byte) 0x7f};
                else continue;
                try {
                    constructor.setAccessible(true);
                    value = constructor.newInstance(args);
                    break;
                } catch (ReflectiveOperationException ignored) { }
            }
            if (value == null) return;
            Object packet = Reflect.newInstance(dataPacket, entityId, List.of(value));
            if (packet != null) send(viewer, packet);
        } catch (Throwable ignored) {
            // Skin-layer metadata is cosmetic; the actual signed texture and NPC remain usable.
        }
    }

    private boolean send(Player viewer, Object packet) {
        Object handle = Reflect.call(viewer, "getHandle");
        Object connection = handle == null ? null : Reflect.field(handle, "connection");
        if (connection == null && handle != null) connection = Reflect.call(handle, "connection");
        if (connection == null) return false;
        var method = Reflect.find(connection.getClass(), "send", packet);
        if (method == null) method = Reflect.find(connection.getClass(), "sendPacket", packet);
        if (method == null) return false;
        try {
            method.setAccessible(true);
            method.invoke(connection, packet);
            return true;
        } catch (ReflectiveOperationException failure) {
            plugin.getLogger().log(Level.FINE, "[native-npc] Could not send player NPC packet.", failure);
            return false;
        }
    }

    private static Object primitiveDefault(Class<?> type) {
        if (type == boolean.class) return false;
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0.0f;
        if (type == double.class) return 0.0d;
        if (type == char.class) return '\0';
        return null;
    }
}
