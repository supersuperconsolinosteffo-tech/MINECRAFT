package dev.maceroulette.game.clone;

import dev.maceroulette.core.ClonePose;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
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
    private final Supplier<? extends Collection<? extends Player>> viewers;
    private final Map<UUID, Clone> clones = new HashMap<>();
    private final AtomicBoolean active = new AtomicBoolean(false);
    private String status = "not initialised";
    private String skinStatus = "unknown";
    private SkinSource skinSource = SkinSource.NONE;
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
    private Class<?> setEntityDataClass;
    private Class<?> dataValueClass;
    private Object sharedFlagsAccessor;
    private Object poseAccessor;
    private Object modelPartsAccessor;
    private boolean modelPartsSupported = false;
    private boolean modelPartsFailureLogged = false;
    private Object standingPose;
    private Object crouchingPose;
    private boolean poseSupported = false;
    private boolean poseFailureLogged = false;
    private String lastPoseError;

    private Class<?> rotateHeadClass;
    private Class<?> animateClass;
    private Class<?> friendlyBufClass;
    private boolean headSupported = false;
    private boolean swingSupported = false;
    private boolean headFailureLogged = false;
    private boolean swingFailureLogged = false;

    /** Which skin a player is really wearing, and where it came from (SkinsRestorer aware). */
    private final PlayerSkinResolver skins;

    public PacketCloneRenderer(JavaPlugin plugin) {
        this(plugin, Bukkit::getOnlinePlayers);
    }

    /** Creates a renderer whose raw packets can only reach its owner match's current audience. */
    public PacketCloneRenderer(JavaPlugin plugin, Supplier<? extends Collection<? extends Player>> viewers) {
        this.plugin = plugin;
        this.viewers = java.util.Objects.requireNonNull(viewers, "viewers");
        this.skins = new PlayerSkinResolver(plugin);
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
            poseSupported = resolvePose();
            headSupported = resolveHeadRotation();
            swingSupported = resolveSwingAnimation();
            status = "ready (movement=" + movementMode() + ", equipment=" + equipmentSupported
                    + ", crouch=" + poseSupported + ", head=" + headSupported
                    + ", swing=" + swingSupported + ")";
            plugin.getLogger().info("[clones] Packet renderer " + status);
            if (!poseSupported) {
                plugin.getLogger().info("[clones] Crouch mirroring is unavailable on this server "
                        + "build; clones will keep a standing pose (position and rotation are "
                        + "unaffected).");
            }
            return true;
        } catch (Throwable t) {
            status = "initialisation failed: " + t.getClass().getSimpleName() + " " + t.getMessage();
            plugin.getLogger().log(Level.WARNING, "[clones] Packet renderer initialisation failed", t);
            return false;
        }
    }

    /**
     * Resolves everything needed to mirror crouching.
     *
     * <p>A fake player has no server entity, so its pose can only be changed with a raw
     * {@code ClientboundSetEntityDataPacket}. Both the metadata indexes and the {@code Pose}
     * constants are looked up reflectively (names, not ordinals), so a future server build that
     * renumbers them is detected here instead of silently sending the wrong index.</p>
     */
    private boolean resolvePose() {
        setEntityDataClass = Reflect.cls("net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket");
        dataValueClass = Reflect.cls("net.minecraft.network.syncher.SynchedEntityData$DataValue");
        Class<?> entityClass = Reflect.cls("net.minecraft.world.entity.Entity");
        Class<?> poseClass = Reflect.cls("net.minecraft.world.entity.Pose");
        if (setEntityDataClass == null || dataValueClass == null || entityClass == null
                || poseClass == null) {
            return false;
        }
        // These accessors are protected in the server jar, so they are read with setAccessible.
        sharedFlagsAccessor = Reflect.staticFieldAny(entityClass, "DATA_SHARED_FLAGS_ID");
        poseAccessor = Reflect.staticFieldAny(entityClass, "DATA_POSE");
        resolveModelParts();
        standingPose = poseConstant(poseClass, ClonePose.POSE_STANDING);
        crouchingPose = poseConstant(poseClass, ClonePose.POSE_CROUCHING);
        boolean usable = sharedFlagsAccessor != null && poseAccessor != null
                && standingPose != null && crouchingPose != null;
        if (!usable) {
            plugin.getLogger().log(Level.FINE, "[clones] pose metadata unavailable: flags="
                    + (sharedFlagsAccessor != null) + " pose=" + (poseAccessor != null)
                    + " standing=" + (standingPose != null) + " crouching=" + (crouchingPose != null));
        }
        return usable;
    }

    /**
     * Resolves {@code DATA_PLAYER_MODE_CUSTOMISATION} - the metadata field that tells a client which
     * of a player model's <em>outer layers</em> to draw (cape, jacket, both sleeves, both trouser
     * legs, hat).
     *
     * <p>This is the difference between a clone that looks like its owner and one that only looks
     * roughly like them. A real player's entity carries this field from the moment it exists, with
     * the value the client chose in "Skin Customization". A clone is not a server entity, so unless
     * the plugin sends the field explicitly the client keeps whatever a brand-new player entity
     * starts with - zero, i.e. every outer layer hidden. The base skin still shows (it comes from
     * the profile), which is exactly the reported symptom: same skin, fewer details.</p>
     *
     * <p>The index is read from the server's own accessor at runtime instead of being hardcoded
     * (it is 17 on 1.21.1, but that is not something to bake in), and both the "all layers" value
     * and the server's default are taken from the class itself so the semantics cannot drift.</p>
     */
    private void resolveModelParts() {
        Class<?> playerClass = Reflect.cls("net.minecraft.world.entity.player.Player");
        if (playerClass == null) {
            return;
        }
        Object accessor = Reflect.staticFieldAny(playerClass, "DATA_PLAYER_MODE_CUSTOMISATION");
        // The field is EntityDataAccessor<Byte>: the value on the wire is a byte, and sending an
        // Integer makes the packet fail to encode and drops every client in the round. The type is
        // therefore checked here, not assumed, and the value is always a Byte below.
        if (accessor != null && !isByteAccessor(accessor)) {
            plugin.getLogger().warning("[clones] DATA_PLAYER_MODE_CUSTOMISATION is not a Byte "
                    + "accessor on this server build; clone skin layers are not sent.");
            accessor = null;
        }
        modelPartsAccessor = accessor;
        modelPartsSupported = accessor != null && setEntityDataClass != null && dataValueClass != null;
        if (!modelPartsSupported) {
            plugin.getLogger().log(Level.FINE, "[clones] skin-layer metadata unavailable: accessor="
                    + (modelPartsAccessor != null));
        }
    }

    /**
     * The skin-customisation flag bits, as a client-side bit set of the player model's outer
     * layers: cape, jacket, left sleeve, right sleeve, left trouser leg, right trouser leg, hat.
     * {@code 0x7F} is all seven. The server's own default on 1.21.1 is {@code 0x7E} (all but the
     * cape, an int constant); the clone uses all seven so an owner wearing a cape is reproduced too.
     *
     * <p>This is a {@code byte} because the metadata field is {@code EntityDataAccessor<Byte>} and
     * the value goes through the Byte serializer.</p>
     */
    public static final byte MODEL_PARTS_ALL = (byte) 0x7F;

    /**
     * True when this accessor is backed by the {@code Byte} serializer - i.e. the value has to be a
     * {@code Byte} or packet encoding fails. Read from the accessor's own {@code serializer} field
     * rather than its generic declaration, which erasure can hide.
     */
    private static boolean isByteAccessor(Object accessor) {
        Object serializer = Reflect.call(accessor, "serializer");   // public in some versions
        if (serializer == null) {
            try {
                java.lang.reflect.Field f = accessor.getClass().getDeclaredField("serializer");
                f.setAccessible(true);
                serializer = f.get(accessor);
            } catch (Throwable ignored) {
                return false;
            }
        }
        Class<?> serializers = Reflect.cls("net.minecraft.network.syncher.EntityDataSerializers");
        Object byteSerializer = serializers == null ? null
                : Reflect.staticFieldAny(serializers, "BYTE");
        // Identity against EntityDataSerializers.BYTE. The serializer instance is a singleton, so
        // this is exact - and it is the only reliable test: EntityDataSerializer exposes a
        // StreamCodec, not the wrapped value type, so "what type does it carry" is not queryable.
        return byteSerializer != null && byteSerializer == serializer;
    }

    /**
     * Sends the clone's outer-layer flags, so a client draws the same hat/jacket/sleeves/trousers
     * the owner's own entity has. Sent right after the spawn packet (a client that has not received
     * this field paints the model with every outer layer off) and again after a re-spawn, since a
     * client rebuilds the entity with default metadata.
     *
     * <p>The value mirrors the owner's own entity metadata when it can be read, so a player who
     * turned layers off in their client is reproduced faithfully rather than being forced back to
     * "everything on". Falls back to {@link #modelPartsAll} when the owner's entity is unavailable.</p>
     */
    private void sendModelPartsIfChanged(Player owner, Clone clone) {
        if (!modelPartsSupported || !clone.spawned) {
            return;
        }
        int wanted = ownerModelParts(owner);
        if (clone.modelParts != null && clone.modelParts == wanted) {
            return;
        }
        try {
            Object value = dataValue(modelPartsAccessor, (byte) (wanted & 0xFF));
            if (value == null) {
                disableModelParts("metadata value could not be built: " + lastPoseError);
                return;
            }
            Object packet = Reflect.newInstance(setEntityDataClass, clone.entityId, List.of(value));
            if (packet == null) {
                disableModelParts("ClientboundSetEntityDataPacket constructor not found");
                return;
            }
            sendToAll(packet);
            clone.modelParts = wanted;
        } catch (Throwable t) {
            disableModelParts(t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    /**
     * Reads the owner's own skin-customisation byte straight off their entity metadata, which is
     * what their client sent and therefore what every other client is already drawing for them.
     * Returns {@link #modelPartsAll} if it cannot be read.
     */
    private int ownerModelParts(Player owner) {
        try {
            Object handle = craftHandle(owner);
            Object values = handle == null ? null : Reflect.call(handle, "getEntityData");
            Object accessor = modelPartsAccessor;
            if (values != null && accessor != null) {
                Object got = Reflect.call(values, "get", accessor);
                if (got instanceof Integer bits) {
                    return bits;
                }
                if (got instanceof Number number) {
                    return number.intValue();
                }
            }
        } catch (Throwable t) {
            plugin.getLogger().log(Level.FINE, "[clones] could not read owner skin layers: "
                    + t.getMessage());
        }
        return MODEL_PARTS_ALL & 0xFF;
    }

    private void disableModelParts(String reason) {
        if (!modelPartsFailureLogged) {
            modelPartsFailureLogged = true;
            plugin.getLogger().warning("[clones] Skin-layer metadata could not be sent ("
                    + reason + "); clones will render without their hat/jacket/sleeves/trousers.");
        }
        modelPartsSupported = false;
    }

    private static Object poseConstant(Class<?> poseClass, String name) {
        Object[] constants = poseClass.getEnumConstants();
        if (constants == null) {
            return null;
        }
        for (Object constant : constants) {
            if (constant instanceof Enum<?> value && value.name().equals(name)) {
                return constant;
            }
        }
        return null;
    }

    /**
     * Resolves the two "look" packets a real player uses: {@code ClientboundRotateHeadPacket} for
     * the head and {@code ClientboundAnimatePacket} for the arm swing.
     *
     * <p>Neither packet has a constructor that takes an entity id on 1.21.1 - the server builds
     * them from a live {@code Entity}, which a fake clone does not have. Both, however, have the
     * {@code (FriendlyByteBuf)} constructor that the network layer uses to decode them, so the
     * packet is built by writing exactly the two fields the codec writes and then verifying the
     * decoded values. If a future build changes the layout the verification fails and the feature
     * is switched off with a single warning instead of sending a corrupt packet.</p>
     */
    private boolean resolveHeadRotation() {
        rotateHeadClass = Reflect.cls("net.minecraft.network.protocol.game.ClientboundRotateHeadPacket");
        return rotateHeadClass != null && resolveBufferSupport();
    }

    /** See {@link #resolveHeadRotation()}. */
    private boolean resolveSwingAnimation() {
        animateClass = Reflect.cls("net.minecraft.network.protocol.game.ClientboundAnimatePacket");
        return animateClass != null && resolveBufferSupport();
    }

    /** A {@code FriendlyByteBuf} is the only public way to build those packets without an entity. */
    private boolean resolveBufferSupport() {
        if (friendlyBufClass != null) {
            return true;
        }
        Class<?> buffer = Reflect.cls("net.minecraft.network.FriendlyByteBuf");
        Class<?> unpooled = Reflect.cls("io.netty.buffer.Unpooled");
        if (buffer == null || unpooled == null) {
            return false;
        }
        for (java.lang.reflect.Constructor<?> ctor : buffer.getDeclaredConstructors()) {
            if (ctor.getParameterCount() == 1 && ctor.getParameterTypes()[0].getName()
                    .equals("io.netty.buffer.ByteBuf")) {
                friendlyBufClass = buffer;
                return true;
            }
        }
        return false;
    }

    /**
     * Writes {@code varInt id, byte value} into a fresh buffer - the wire form shared by the head
     * and animate packets - and proves the layout by reading it back before it is used.
     *
     * <p>The read-back happens on a <em>duplicate</em> of the backing byte buffer wrapped in a new
     * {@code FriendlyByteBuf}, never on {@code buffer.copy()}. Copying looked shorter but resolved
     * to netty's {@code AbstractByteBuf.copy()}, which returns a plain {@code ByteBuf} without
     * {@code readVarInt()}: the layout check then failed on every call, both packets were declared
     * "unsupported" on a perfectly healthy server and the head rotation and arm swing were silently
     * switched off (measured live: no {@code entity_head_rotation} / {@code animation} packet ever
     * reached a client). Duplicating the netty buffer keeps the writer/reader indexes intact and
     * leaves the buffer the packet is built from untouched.</p>
     */
    private Object writeIdAndByte(int entityId, int value) {
        try {
            Object byteBuf = Reflect.staticCall(unpooledClass(), "buffer");
            if (byteBuf == null) {
                return null;
            }
            Object buffer = Reflect.newInstance(friendlyBufClass, byteBuf);
            if (buffer == null) {
                return null;
            }
            Reflect.call(buffer, "writeVarInt", entityId);
            Reflect.call(buffer, "writeByte", value);
            Object duplicate = Reflect.call(byteBuf, "duplicate");
            Object reader = duplicate == null ? null : Reflect.newInstance(friendlyBufClass, duplicate);
            if (reader == null) {
                plugin.getLogger().log(Level.FINE, "[clones] could not duplicate the packet buffer");
                return null;
            }
            Object decodedId = Reflect.call(reader, "readVarInt");
            Object decodedValue = Reflect.call(reader, "readByte");
            if (decodedId instanceof Integer id && id == entityId
                    && decodedValue instanceof Byte b && b == (byte) value) {
                return buffer;
            }
            plugin.getLogger().log(Level.FINE, "[clones] packet buffer layout check failed: id="
                    + decodedId + " value=" + decodedValue);
            return null;
        } catch (Throwable t) {
            plugin.getLogger().log(Level.FINE, "[clones] could not build a packet buffer", t);
            return null;
        }
    }

    private Class<?> unpooledClass;

    private Class<?> unpooledClass() {
        if (unpooledClass == null) {
            unpooledClass = Reflect.cls("io.netty.buffer.Unpooled");
        }
        return unpooledClass;
    }

    /**
     * Builds a {@code ClientboundRotateHeadPacket} for the fake entity and verifies that the packet
     * really carries our id and angle before it is sent.
     */
    private Object buildRotateHeadPacket(int entityId, byte headYaw) {
        Object buffer = writeIdAndByte(entityId, headYaw);
        if (buffer == null) {
            return null;
        }
        Object packet = Reflect.newInstance(rotateHeadClass, buffer);
        if (packet == null) {
            return null;
        }
        Object decodedId = Reflect.field(packet, "entityId");
        Object decodedYaw = Reflect.field(packet, "yHeadRot");
        if (decodedId instanceof Integer id && id == entityId
                && decodedYaw instanceof Byte yaw && yaw == headYaw) {
            return packet;
        }
        return null;
    }

    /** Builds a {@code ClientboundAnimatePacket} (id + action) and verifies it. */
    private Object buildAnimatePacket(int entityId, int action) {
        Object buffer = writeIdAndByte(entityId, action);
        if (buffer == null) {
            return null;
        }
        Object packet = Reflect.newInstance(animateClass, buffer);
        if (packet == null) {
            return null;
        }
        Object decodedId = Reflect.field(packet, "id");
        Object decodedAction = Reflect.field(packet, "action");
        if (decodedId instanceof Integer id && id == entityId
                && decodedAction instanceof Integer value && value == action) {
            return packet;
        }
        return null;
    }

    /** The action id vanilla uses for a main-hand swing. */
    private int swingMainHandAction() {
        Object value = Reflect.staticField(animateClass, "SWING_MAIN_HAND");
        return value instanceof Integer action ? action : 0;
    }

    /**
     * Mirrors the owner's head direction.
     *
     * <p>A player's <em>body</em> yaw travels in the move packet, but the head is a separate value:
     * the vanilla server sends {@code ClientboundRotateHeadPacket} whenever a player's head turns.
     * Without it the clone's head stays at the yaw it was spawned with (which is why it looked
     * "stuck" while the body rotated), so the two are always sent together.</p>
     */
    private void sendHeadIfChanged(Clone clone, float mirroredYaw) {
        if (!headSupported || !clone.spawned) {
            return;
        }
        byte head = angleByte(mirroredYaw);
        if (clone.lastHeadYaw != null && clone.lastHeadYaw == head) {
            return;
        }
        Object packet = buildRotateHeadPacket(clone.entityId, head);
        if (packet == null) {
            headSupported = false;
            if (!headFailureLogged) {
                headFailureLogged = true;
                plugin.getLogger().warning("[clones] Head rotation packets are unavailable on this "
                        + "server build; clone heads follow the body. Position/rotation unaffected.");
            }
            return;
        }
        sendToAll(packet);
        clone.lastHeadYaw = head;
    }

    /**
     * Plays the arm-swing animation on the clone. Purely visual: it sends one animate packet for
     * the fake entity, which cannot damage, be hit or influence the round.
     */
    public void animateSwing(Player owner) {
        if (!swingSupported) {
            return;
        }
        Clone clone = clones.get(owner.getUniqueId());
        if (clone == null || !clone.spawned) {
            return;
        }
        Object packet = buildAnimatePacket(clone.entityId, swingMainHandAction());
        if (packet == null) {
            swingSupported = false;
            if (!swingFailureLogged) {
                swingFailureLogged = true;
                plugin.getLogger().warning("[clones] Arm-swing packets are unavailable on this "
                        + "server build; clone swings are not mirrored.");
            }
            return;
        }
        sendToAll(packet);
    }

    /**
     * Sends the sneak pose to every client when (and only when) it changed.
     *
     * <p>Two entries are packed together: the shared flag byte and the {@code Pose}. Both are what a
     * vanilla server syncs for a player that starts or stops crouching. The hitbox used for the
     * "you hit a mirror image" ray-cast is not affected by any of this - the clone has no server
     * entity at all.</p>
     */
    private void sendPoseIfChanged(Player owner, Clone clone) {
        if (!poseSupported || !clone.spawned) {
            return;
        }
        boolean sneaking = owner.isSneaking();
        if (clone.sneaking != null && clone.sneaking == sneaking) {
            return;
        }
        try {
            Object flags = dataValue(sharedFlagsAccessor, ClonePose.sharedFlags(sneaking));
            Object pose = dataValue(poseAccessor, sneaking ? crouchingPose : standingPose);
            if (flags == null || pose == null) {
                disablePose("metadata value could not be built: " + lastPoseError);
                return;
            }
            Object packet = Reflect.newInstance(setEntityDataClass, clone.entityId, List.of(flags, pose));
            if (packet == null) {
                disablePose("ClientboundSetEntityDataPacket constructor not found");
                return;
            }
            sendToAll(packet);
            clone.sneaking = sneaking;
        } catch (Throwable t) {
            disablePose(t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    /**
     * Builds one metadata entry. The record gained a {@code serializer} component in newer
     * versions, so both shapes are tried; the accessor itself knows which serializer it needs.
     */
    private Object dataValue(Object accessor, Object value) {
        // The record's shape moved between versions:
        //   1.21.1 : DataValue(int id, EntityDataSerializer serializer, T value)
        //   other  : DataValue(EntityDataAccessor id, [EntityDataSerializer,] T value)
        // so the first argument is chosen from the constructor's own parameter type instead of
        // being assumed. The accessor's serializer is obtained through whichever getter exists.
        Object serializer = Reflect.call(accessor, "serializer");
        if (serializer == null) {
            serializer = Reflect.call(accessor, "getSerializer");
        }
        Object id = Reflect.call(accessor, "id");
        for (java.lang.reflect.Constructor<?> ctor : dataValueClass.getDeclaredConstructors()) {
            Class<?>[] params = ctor.getParameterTypes();
            if (params.length < 2 || params.length > 3) {
                continue;
            }
            Object first = params[0] == int.class ? id : accessor;
            if (params[0] == int.class && !(first instanceof Integer)) {
                continue;
            }
            Object[] args;
            if (params.length == 3) {
                if (serializer == null || !params[1].isInstance(serializer)) {
                    continue;
                }
                args = new Object[]{first, serializer, value};
            } else {
                args = new Object[]{first, value};
            }
            try {
                ctor.setAccessible(true);
                return ctor.newInstance(args);
            } catch (Throwable t) {
                lastPoseError = "DataValue(" + params.length + " args): "
                        + t.getClass().getSimpleName() + ": " + t.getMessage();
            }
        }
        if (lastPoseError == null) {
            lastPoseError = "no usable DataValue constructor (serializer=" + describe(serializer) + ")";
        }
        return null;
    }

    private static String describe(Object value) {
        return value == null ? "null" : value.getClass().getName();
    }

    /** Turns crouch mirroring off for this session instead of throwing on every tick. */
    private void disablePose(String reason) {
        poseSupported = false;
        if (!poseFailureLogged) {
            poseFailureLogged = true;
            plugin.getLogger().warning("[clones] Crouch mirroring disabled (" + reason
                    + "); clones keep a standing pose. Position/rotation are unaffected.");
        }
    }

    private static final class Clone {
        final UUID owner;
        final UUID profileId;
        final String name;
        final int entityId;
        /** Replaced when the owner's skin is resolved or changed after the clone was announced. */
        Object gameProfile;
        Location lastLocation;
        float lastYaw;
        float lastPitch;
        double lastX;
        double lastY;
        double lastZ;
        boolean spawned;
        String lastEquipment = "";
        /** Last sneak state sent to the clients; {@code null} forces a resend after a respawn. */
        Boolean sneaking;
        /** Last skin-customisation byte (outer layers) sent; {@code null} forces a resend. */
        Integer modelParts;
        /** Last head yaw byte sent; {@code null} forces a resend after a respawn. */
        Byte lastHeadYaw;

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
            UUID profileId = cloneProfileId(owner.getUniqueId());
            Object profile = buildProfile(owner, realProfile, profileId);
            if (profile == null) {
                status = "could not build a game profile";
                return;
            }
            int entityId = FakeEntityIdAllocator.allocate();
            Clone clone = new Clone(owner.getUniqueId(), profileId, owner.getName(), entityId, profile);
            try {
                announceProfile(owner, clone);
                clones.put(owner.getUniqueId(), clone);
                active.set(true);
            } catch (RuntimeException | Error failure) {
                FakeEntityIdAllocator.retire(entityId);
                throw failure;
            }
            // The clone is positioned by the first update() call (the mirrored location),
            // never at the owner's own position.
        } catch (Throwable t) {
            status = "spawn failed: " + t.getClass().getSimpleName() + ": " + t.getMessage();
            plugin.getLogger().log(Level.WARNING, "[clones] Could not spawn packet clone for "
                    + owner.getName(), t);
        }
    }

    /**
     * Re-reads the owner's skin and, when it differs from what this clone was announced with,
     * re-announces the clone's profile so the clients repaint it.
     *
     * <p>This is the repair path for the one case that cannot be fixed at creation time: a skin
     * plugin may resolve and apply a player's skin a moment after they joined, so a clone that was
     * created before that carries no textures. Without this, such a clone would keep the default
     * skin for the whole match even though its owner is wearing a skin.</p>
     *
     * <p>The entity is not respawned: the profile is re-sent for the same profile UUID (the client
     * replaces the entry) and the entity is re-spawned only if that is the only way to make the
     * client rebuild the model. Returns {@code true} when a new skin was applied.</p>
     */
    public boolean reassertSkin(Player owner) {
        Clone clone = clones.get(owner.getUniqueId());
        if (clone == null || !isActive()) {
            return false;
        }
        try {
            Object handle = craftHandle(owner);
            Object realProfile = handle == null ? null : Reflect.call(handle, "getGameProfile");
            Object bukkitProfile = Reflect.call(owner, "getPlayerProfile");
            PlayerSkinResolver.Result resolved = skins.resolve(owner, realProfile, bukkitProfile);
            if (!resolved.hasSkin()) {
                return false;
            }
            String current = currentTexture(clone.gameProfile);
            if (resolved.property().value().equals(current)) {
                return false; // already carries exactly this skin
            }
            Object refreshed = buildProfile(owner, realProfile, clone.profileId);
            if (refreshed == null) {
                return false;
            }
            clone.gameProfile = refreshed;
            // 1) replace the profile entry, so the client knows the new textures for this UUID.
            announceProfile(owner, clone);
            // 2) re-add the entity: a client that has already built the player model does not
            //    always rebuild it from a profile update alone, and a re-spawn is cheap and
            //    invisible during the round intro (the clone is standing still).
            if (clone.spawned) {
                Location at = clone.lastLocation;
                despawnEntity(clone);
                if (at != null) {
                    spawnEntity(owner, clone, at);
                    sendEquipmentIfChanged(owner, clone);
                    sendPoseIfChanged(owner, clone);
                }
            }
            lastSkinLog.put(owner.getUniqueId(), "custom (" + resolved.property().value().length()
                    + "-char signed textures)");
            plugin.getLogger().info("[clones] skin updated for " + owner.getName() + ": "
                    + resolved.detail());
            return true;
        } catch (Throwable t) {
            plugin.getLogger().log(Level.FINE, "[clones] skin re-assert failed", t);
            return false;
        }
    }

    /**
     * True when this clone already carries a signed {@code textures} property.
     *
     * <p>Cheap enough for the clone tick: it only looks at the profile that was built for the
     * clone, never at the player or at a skin plugin.</p>
     */
    public boolean hasSkin(Player owner) {
        Clone clone = clones.get(owner.getUniqueId());
        return clone != null && currentTexture(clone.gameProfile) != null;
    }

    /**
     * Re-reads the owner's skin and repaints the clone if it changed. Safe to call repeatedly:
     * nothing is sent when the skin is unchanged.
     */
    public void assertSkin(Player owner) {
        if (reassertSkin(owner)) {
            return;
        }
        // Not repainted (the skin is unchanged, or the owner has none): record what the clone
        // carries right now, so the log always ends with the true state of this clone. Only when it
        // differs from the last thing logged for this owner - the check runs every two seconds and
        // repeating the same line forever would drown the log.
        Clone clone = clones.get(owner.getUniqueId());
        if (clone == null) {
            return;
        }
        String now = describeCurrent(clone, owner);
        if (now.equals(lastSkinLog.get(owner.getUniqueId()))) {
            return;
        }
        lastSkinLog.put(owner.getUniqueId(), now);
        plugin.getLogger().info("[clones] skin for " + owner.getName() + " stays: " + now);
    }

    /** Last "stays" line per owner, so an unchanged skin is not re-logged every check. */
    private final java.util.Map<UUID, String> lastSkinLog = new java.util.HashMap<>();

    /**
     * One-line description of what a clone's profile carries right now.
     *
     * <p>When it carries nothing this re-runs the lookup so the line states *why* ("no signed
     * textures property - the server is offline-mode", "plugin API: no stored skin") instead of
     * leaving the reader to guess.</p>
     */
    private String describeCurrent(Clone clone, Player owner) {
        String value = currentTexture(clone.gameProfile);
        if (value != null) {
            return "custom (" + value.length() + "-char signed textures)";
        }
        Object handle = craftHandle(owner);
        Object liveProfile = handle == null ? null : Reflect.call(handle, "getGameProfile");
        return skins.resolve(owner, liveProfile, Reflect.call(owner, "getPlayerProfile")).detail();
    }

    /** The textures value currently on a profile, or {@code null}. */
    private String currentTexture(Object profile) {
        try {
            Object properties = Reflect.call(profile, "getProperties");
            Object set = properties == null ? null : Reflect.call(properties, "get", "textures");
            if (set instanceof Iterable<?> iterable) {
                for (Object property : iterable) {
                    Object value = property instanceof java.util.Map.Entry<?, ?> entry
                            ? entry.getValue() : property;
                    String text = propertyValue(value);
                    if (text != null && !text.isBlank()) {
                        return text;
                    }
                }
            }
        } catch (Throwable t) {
            plugin.getLogger().log(Level.FINE, "[clones] could not read the clone texture", t);
        }
        return null;
    }

    /** Human readable status of the skin pipeline, for {@code /maceroulette info} and startup. */
    public String skinDiagnostics() {
        return skinStatus + " | source: " + skinSource.label() + " | " + skins.status();
    }

    /** True when the optional SkinsRestorer integration is active. */
    public boolean skinPluginActive() {
        return skins.skinsRestorerActive();
    }

    /** Drops every cached player skin (join, skin change, match start). */
    public void invalidateSkins() {
        skins.invalidateAll();
    }

    /** Drops the cached skin of one player. */
    public void invalidateSkin(UUID player) {
        skins.invalidate(player);
    }

    /**
     * Builds the fake profile the clone is announced with.
     *
     * <p>The clone must wear the owner's real skin, so the skin properties ({@code textures} with
     * its signature) are copied onto a <em>new</em> profile whose id is unique per clone - reusing
     * the owner's own id would collide with the real player in the tab list.</p>
     *
     * <p>Properties are collected from the public Paper API first
     * ({@code Player#getPlayerProfile()}), then from the server's {@code GameProfile} as a fallback,
     * because the two can differ across builds. A profile only carries a texture if the player
     * actually signed in with a Mojang skin: on an offline-mode server (or for a player who uses the
     * default skin) there is nothing to copy and the client renders a default Steve/Alex - which is
     * correct, not a bug. The outcome is logged once per clone so this is never a guess.</p>
     */
    /**
     * A profile id for the clone that makes the client fall back to the <em>same</em> default skin
     * as its owner.
     *
     * <p>Why this matters. When a client has no {@code textures} property for a player - which is
     * always the case on an offline-mode server, and is the case for anyone whose skin the server
     * could not resolve - it does not draw "the default skin": it draws
     * {@code DefaultPlayerSkin.getDefaultSkin(uuid)}, and vanilla picks between the two defaults by
     * UUID parity:</p>
     *
     * <pre>isSlimSkin(uuid) = (uuid.hashCode() &amp; 1) == 1   // -&gt; alex, else steve</pre>
     *
     * <p>That is a <em>client-side</em> decision; the server has no say in it. A clone announced
     * under {@code UUID.randomUUID()} therefore renders alex-or-steve at random, independent of its
     * owner - so the real player and their clone show two different skins on every client that has
     * to fall back. That was the reproduced bug: a premium player rendered as steve while their
     * clone rendered as alex, on an offline-mode observer's screen.</p>
     *
     * <p>The fix keeps the clone's UUID random (it must stay a UUID the player does not have, or the
     * client would merge the two profiles) but forces its parity to match the owner's. Only the
     * low bit of the least significant half changes, so the id stays a valid, unique, v4-shaped
     * UUID.</p>
     *
     * <p>Note the limitation this cannot remove: the two defaults are still <em>defaults</em>. If
     * the observer receives no textures for the owner at all, both entities show the same neutral
     * skin rather than the owner's real one. Making the clone wear the real skin needs a signed
     * {@code textures} property, which an offline-mode server can only get from a skin plugin
     * (SkinsRestorer) or a proxy that forwards textures - never from the owner's own client.</p>
     */
    public static UUID cloneProfileId(UUID owner) {
        UUID candidate = UUID.randomUUID();
        if ((owner.hashCode() & 1) == (candidate.hashCode() & 1)) {
            return candidate;
        }
        // Flip the lowest bit of the least significant half: hashCode() = (int)(hilo >> 32) ^ (int)hilo,
        // so toggling the lowest bit of `lsb` toggles exactly the lowest bit of the hash - parity.
        return new UUID(candidate.getMostSignificantBits(),
                candidate.getLeastSignificantBits() ^ 1L);
    }

    private Object buildProfile(Player owner, Object realProfile, UUID profileId) {
        try {
            Class<?> profileClass = Class.forName("com.mojang.authlib.GameProfile");
            Object profile = profileClass.getConstructor(UUID.class, String.class)
                    .newInstance(profileId, owner.getName());
            Object target = Reflect.call(profile, "getProperties");

            // The skin is decided in one place (PlayerSkinResolver) and it is the *effective* skin:
            // a skin plugin's API first, then the live server-side GameProfile, then Paper's player
            // profile. Whichever answers first wins, and only that signed value is put on the clone.
            Object bukkitProfile = Reflect.call(owner, "getPlayerProfile");
            PlayerSkinResolver.Result skin = skins.resolve(owner, realProfile, bukkitProfile);

            List<Object[]> properties = new ArrayList<>();
            if (skin.hasSkin()) {
                var property = skin.property();
                Object authlibProperty = newProperty(property.name(), property.value(),
                        property.signature());
                if (authlibProperty != null) {
                    properties.add(new Object[]{property.name(), authlibProperty});
                }
            }
            // Other properties (for example a cape-only profile from a plugin) are still copied from
            // the two native sources so nothing that used to work is lost; the `textures` entry is
            // filtered out because the resolver already decided on exactly one.
            List<Object[]> extra = new ArrayList<>();
            collectBukkitProperties(owner, extra);
            collectNmsProperties(realProfile, extra);
            for (Object[] property : mergeProperties(extra)) {
                if ("textures".equals(property[0])) {
                    continue;
                }
                properties.add(property);
            }

            for (Object[] property : properties) {
                if (target == null) {
                    break;
                }
                Reflect.call(target, "put", property[0], property[1]);
            }
            Object textures = target == null ? null : Reflect.call(target, "get", "textures");
            boolean hasTexture = textures instanceof Iterable<?> iterable && iterable.iterator().hasNext();
            skinStatus = hasTexture
                    ? "custom (" + skin.source().label() + ", " + skin.property().describe() + ")"
                    : skin.detail();
            skinSource = skin.hasSkin() ? skin.source() : SkinSource.NONE;
            plugin.getLogger().info("[clones] skin for " + owner.getName() + ": " + skinStatus);
            // A contradiction worth shouting about: the resolver handed out a signed texture but the
            // clone's profile ended up without one. The client then paints a default skin for the
            // clone while the real player (whose profile does carry the texture) paints the real
            // skin - exactly the "the clone does not match its owner" report.
            if (!hasTexture && skin.hasSkin()) {
                plugin.getLogger().warning("[clones] CONTRADICTION: " + owner.getName()
                        + " has a signed skin (" + skin.property().describe()
                        + ") but the clone profile ended up without it - clients will show a"
                        + " default skin for the clone and the real skin for the player.");
            }
            return profile;
        } catch (Throwable t) {
            plugin.getLogger().log(Level.FINE, "[clones] profile copy failed", t);
            return null;
        }
    }

    /**
     * Merges property copies from both sources, keeping one entry per {@code (name, value)} pair and
     * preferring the signed copy when the same pair is offered with and without a signature.
     */
    private List<Object[]> mergeProperties(List<Object[]> properties) {
        Map<String, Object[]> merged = new java.util.LinkedHashMap<>();
        for (Object[] property : properties) {
            String key = property[0] + "|" + propertyValue(property[1]);
            Object[] existing = merged.get(key);
            if (existing == null) {
                merged.put(key, property);
                continue;
            }
            boolean existingSigned = propertySignature(existing[1]) != null;
            boolean candidateSigned = propertySignature(property[1]) != null;
            if (!existingSigned && candidateSigned) {
                merged.put(key, property);
            }
        }
        // A profile must carry at most one `textures` value: the client skins the model from the
        // first one it finds and ignores the rest, so a second entry with a different value (the two
        // profile sources can disagree - the Bukkit copy is a snapshot, the GameProfile is live)
        // would make which skin gets rendered depend on iteration order. Keep the signed one, and
        // among equals the most recent, i.e. the value the server currently holds.
        List<Object[]> result = new ArrayList<>();
        Object[] textures = null;
        for (Object[] property : merged.values()) {
            if (!"textures".equals(property[0])) {
                result.add(property);
                continue;
            }
            if (textures == null) {
                textures = property;
                continue;
            }
            boolean haveSignature = propertySignature(textures[1]) != null;
            boolean candidateSignature = propertySignature(property[1]) != null;
            if (candidateSignature || !haveSignature) {
                textures = property;
            }
        }
        if (textures != null) {
            result.add(0, textures); // first, so a client that stops at the first entry sees it
        }
        return result;
    }

    /** Short, log friendly description of the copied texture payload (never the whole base64). */
    private String textureDetail(Object textures) {
        try {
            if (textures instanceof Iterable<?> iterable) {
                for (Object property : iterable) {
                    String value = propertyValue(property);
                    String signature = propertySignature(property);
                    int length = value == null ? 0 : value.length();
                    return ", value=" + length + " chars, signed=" + (signature != null);
                }
            }
        } catch (Throwable t) {
            plugin.getLogger().log(Level.FINE, "[clones] texture detail unavailable", t);
        }
        return "";
    }

    /** Copies the properties Paper exposes through {@code Player#getPlayerProfile()}. */
    private void collectBukkitProperties(Player owner, List<Object[]> out) {
        try {
            Object playerProfile = Reflect.call(owner, "getPlayerProfile");
            if (playerProfile == null) {
                return;
            }
            Object set = Reflect.call(playerProfile, "getProperties");
            if (!(set instanceof Iterable<?> iterable)) {
                return;
            }
            for (Object property : iterable) {
                String name = propertyName(property);
                String value = propertyValue(property);
                String signature = propertySignature(property);
                Object authlibProperty = newProperty(name, value, signature);
                if (authlibProperty != null) {
                    out.add(new Object[]{name, authlibProperty});
                }
            }
        } catch (Throwable t) {
            plugin.getLogger().log(Level.FINE, "[clones] PlayerProfile properties unavailable", t);
        }
    }

    /** Copies the properties of the server-side {@code GameProfile} (works without the API path). */
    private void collectNmsProperties(Object realProfile, List<Object[]> out) {
        try {
            if (realProfile == null) {
                return;
            }
            Object map = Reflect.call(realProfile, "getProperties");
            Object entries = map == null ? null : Reflect.call(map, "entries");
            if (!(entries instanceof Iterable<?> iterable)) {
                return;
            }
            for (Object entry : iterable) {
                if (!(entry instanceof Map.Entry<?, ?> mapEntry)) {
                    continue;
                }
                Object value = mapEntry.getValue();
                String name = propertyName(value);
                String textureValue = propertyValue(value);
                String signature = propertySignature(value);
                Object authlibProperty = newProperty(name, textureValue, signature);
                if (authlibProperty != null) {
                    out.add(new Object[]{name, authlibProperty});
                }
            }
        } catch (Throwable t) {
            plugin.getLogger().log(Level.FINE, "[clones] GameProfile properties unavailable", t);
        }
    }

    /**
     * Reads one field of a profile property across authlib versions.
     *
     * <p>authlib 6 (the one shipped with 1.21.1) turned {@code Property} into a record with
     * {@code name()/value()/signature()} accessors; the older builds only have
     * {@code getName()/getValue()/getSignature()}. Reading only the legacy names silently returned
     * {@code null} on modern servers - the copy of the server-side GameProfile then carried a
     * nameless, valueless "textures" property. That is why a clone could end up without the owner's
     * skin (and, before the validation below, why a malformed entry could even break the
     * player-info encoding for every client).</p>
     */
    private String propertyField(Object property, String legacy, String modern) {
        if (property == null) {
            return null;
        }
        Object value = Reflect.call(property, legacy);
        if (value instanceof String text) {
            return text;
        }
        value = Reflect.call(property, modern);
        return value instanceof String text ? text : null;
    }

    private String propertyName(Object property) {
        return propertyField(property, "getName", "name");
    }

    private String propertyValue(Object property) {
        return propertyField(property, "getValue", "value");
    }

    private String propertySignature(Object property) {
        return propertyField(property, "getSignature", "signature");
    }

    private Object newProperty(String name, String value, String signature) {
        // A property with a missing name or value cannot be encoded: the authlib Property accepts
        // nulls, but the encoder then throws while writing the player-info packet, and a thrown
        // encoder exception disconnects *every* client that receives it. Skipping the broken entry
        // keeps the clone (and everybody else) connected.
        if (name == null || name.isBlank() || value == null || value.isEmpty()) {
            plugin.getLogger().log(Level.FINE, "[clones] skipping unusable profile property name="
                    + name + " valueLength=" + (value == null ? "null" : value.length()));
            return null;
        }
        try {
            Class<?> propertyClass = Class.forName("com.mojang.authlib.properties.Property");
            if (signature != null) {
                return propertyClass.getConstructor(String.class, String.class, String.class)
                        .newInstance(name, value, signature);
            }
            return propertyClass.getConstructor(String.class, String.class)
                    .newInstance(name, value);
        } catch (Throwable t) {
            plugin.getLogger().log(Level.FINE, "[clones] could not build a skin property", t);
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
        clone.sneaking = null; // a (re)spawned entity starts with default metadata: send the pose
        clone.modelParts = null; // ditto for the outer skin layers: a fresh entity has none
        clone.lastHeadYaw = null; // the spawn packet carries the head yaw, but re-assert it
        sendModelPartsIfChanged(owner, clone);
        sendPoseIfChanged(owner, clone);
        sendHeadIfChanged(clone, loc.getYaw());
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
            sendPoseIfChanged(owner, clone);
            return;
        }
        Location previous = clone.lastLocation;
        if (previous != null && previous.getWorld() == mirrored.getWorld()
                && previous.distanceSquared(mirrored) < 0.0009
                && Math.abs(previous.getYaw() - mirrored.getYaw()) < 1.0f
                && Math.abs(clone.lastPitch - mirrored.getPitch()) < 1.0f) {
            sendEquipmentIfChanged(owner, clone);
            sendPoseIfChanged(owner, clone);
            sendModelPartsIfChanged(owner, clone);
            return;
        }
        Object packet = buildMovePacket(clone, mirrored);
        if (packet == null) {
            // The position jumped further than a relative packet can express: re-add the entity.
            despawnEntity(clone);
            spawnEntity(owner, clone, mirrored);
            sendEquipmentIfChanged(owner, clone);
            sendPoseIfChanged(owner, clone);
            return;
        }
        // A relative move packet carries a delta, so the reference position has to advance with it.
        // Leaving these at the spawn position made every packet carry the *total* offset since the
        // spawn, and the client adds each delta to what it already has: the rendered clone ran away
        // from the real mirror as soon as its owner moved (measured live: 21 blocks off after a
        // 4-block walk, growing with every step). Keeping the reference up to date fixes that, and
        // also stops a stale yaw from making every update look like a turn.
        clone.lastX = mirrored.getX();
        clone.lastY = mirrored.getY();
        clone.lastZ = mirrored.getZ();
        clone.lastYaw = mirrored.getYaw();
        clone.lastLocation = mirrored.clone();
        clone.lastPitch = mirrored.getPitch();
        sendToAll(packet);
        sendHeadIfChanged(clone, mirrored.getYaw());
        sendEquipmentIfChanged(owner, clone);
        sendPoseIfChanged(owner, clone);
        sendModelPartsIfChanged(owner, clone);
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
        } finally {
            FakeEntityIdAllocator.retire(clone.entityId);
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
            } finally {
                FakeEntityIdAllocator.retire(clone.entityId);
            }
        }
        clones.clear();
        active.set(false);
    }

    /**
     * Explains skin capability once at startup.
     *
     * <p>A clone can only wear the owner's skin if the server actually has texture data for that
     * player, and an offline-mode server never does: without a Mojang session there is no
     * {@code textures} property, for the real player as much as for the clone, so every client
     * renders the default skin for that player. The player looking at their own body still sees
     * their own skin (their client knows its own session profile), which makes it look as if only
     * the clone is wrong - so this is logged explicitly instead of leaving the owner guessing.</p>
     */
    public void logSkinCapability() {
        if (plugin.getServer().getOnlineMode()) {
            plugin.getLogger().info("[clones] Server is online-mode: players' Mojang skin textures are"
                    + " available and are copied onto every clone profile.");
            return;
        }
        plugin.getLogger().warning("[clones] Server is OFFLINE-MODE: Mojang provides no skin textures,"
                + " so clones use the default skin - and so does the real player as seen by everyone"
                + " else. This is the server mode, not a plugin failure; set online-mode=true (or"
                + " front the server with a proxy that forwards textures) for real skins.");
    }

    private void sendToAll(Object packet) {
        Collection<? extends Player> audience = viewers.get();
        if (audience == null || audience.isEmpty()) return;
        for (Player viewer : new ArrayList<>(audience)) {
            if (viewer != null && viewer.isOnline()) send(viewer, packet);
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
        return status + " / " + clones.size() + " clones / skin: " + skinStatus;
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

    /**
     * One line per clone explaining what a client can and cannot paint, for {@code /mr skindiag}.
     *
     * <p>This exists because the difference between "the client received the owner's signed
     * textures and will draw them" and "the client received nothing and made up a default skin"
     * is invisible in a screenshot - two players showing different default skins look exactly like
     * a broken texture copy. The line names the effective source, whether a signature was present,
     * the model, and whether the clone's fallback default matches the owner's.</p>
     */
    /** Renders a skin-customisation byte as the layer names a client would draw. */
    private static String bits(int value) {
        StringBuilder sb = new StringBuilder(Integer.toBinaryString(value));
        sb.append(" [");
        String[] names = {"cape", "jacket", "left sleeve", "right sleeve",
                "left trouser", "right trouser", "hat"};
        boolean first = true;
        for (int i = 0; i < names.length; i++) {
            if ((value & (1 << i)) != 0) {
                if (!first) {
                    sb.append(", ");
                }
                sb.append(names[i]);
                first = false;
            }
        }
        return sb.append(first ? "none" : "").append("]").toString();
    }

    /**
     * The player model a profile's skin declares: {@code slim} (Alex) or {@code default} (Steve).
     * Read out of the base64 texture payload, which is where the client reads it from - the model
     * is not a separate field on the wire.
     */
    private static String modelOf(Object profile) {
        try {
            Object properties = Reflect.call(profile, "getProperties");
            Object list = properties == null ? null : Reflect.call(properties, "get", "textures");
            if (!(list instanceof Iterable<?> iterable)) {
                return "no textures";
            }
            for (Object property : iterable) {
                Object value = Reflect.call(property, "getValue");
                if (!(value instanceof String base64)) {
                    continue;
                }
                String json = new String(java.util.Base64.getDecoder().decode(base64),
                        java.nio.charset.StandardCharsets.UTF_8);
                int at = json.indexOf("\"model\":\"");
                if (at >= 0) {
                    int start = at + 9;
                    return json.substring(start, json.indexOf('"', start));
                }
                return "default";
            }
        } catch (Throwable ignored) {
            // a malformed or absent payload is reported as unknown rather than failing the command
        }
        return "?";
    }

    public List<String> skinReport() {
        List<String> out = new ArrayList<>();
        for (Clone clone : clones.values()) {
            Player owner = plugin.getServer().getPlayer(clone.owner);
            String textures = currentTexture(clone.gameProfile);
            String fallback = (clone.profileId.hashCode() & 1) == 1 ? "alex (slim)" : "steve (classic)";
            String ownerFallback = (clone.owner.hashCode() & 1) == 1 ? "alex (slim)" : "steve (classic)";
            String state = textures == null
                    ? "NO textures -> client paints its default " + fallback
                    : "signed textures (" + textures.length() + " chars) -> client paints the skin";
            // Outer layers: what the client was told to draw, next to what the owner draws.
            String layers;
            if (!modelPartsSupported) {
                layers = "skin layers: NOT SENT (clones render without hat/jacket/sleeves/trousers)";
            } else {
                int sent = clone.modelParts == null ? -1 : clone.modelParts;
                int owners = owner == null ? -1 : ownerModelParts(owner);
                layers = "skin layers: clone=" + (sent < 0 ? "pending" : bits(sent))
                        + (owners < 0 ? "" : " owner=" + bits(owners))
                        + (sent >= 0 && owners >= 0 && sent != owners ? " MISMATCH" : "");
            }
            // The signed texture the client actually received, and the model it implies.
            String model = clone.gameProfile == null ? "?" : modelOf(clone.gameProfile);
            String ownerModel = owner == null ? "?" : modelOf(Reflect.call(owner, "getPlayerProfile"));
            out.add(clone.name + ": " + state
                    + " | fallback matches owner: "
                    + (fallback.equals(ownerFallback) ? "yes" : "NO")
                    + " | model: " + model
                    + (ownerModel.equals("?") ? "" : " owner=" + ownerModel)
                    + " | " + layers
                    + " | source: " + skinSource.label());
            if (owner != null && textures == null) {
                out.add("  " + clone.name + ": why no textures -> "
                        + skins.resolve(owner, liveProfileOf(owner), Reflect.call(owner, "getPlayerProfile"))
                                .detail());
            }
        }
        if (out.isEmpty()) {
            out.add("no clones right now - run this during a round");
        }
        return out;
    }

    /** The server-side {@code GameProfile} of a player, or {@code null}. */
    private Object liveProfileOf(Player player) {
        Object handle = craftHandle(player);
        return handle == null ? null : Reflect.call(handle, "getGameProfile");
    }

    public EnumSet<?> actions() {
        try {
            return Reflect.enumSet(actionClass, "ADD_PLAYER");
        } catch (Throwable t) {
            return null;
        }
    }
}
