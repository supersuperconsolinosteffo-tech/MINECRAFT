package dev.maceroulette.core;

/**
 * The pose bits a mirrored clone needs, kept in one place and free of Bukkit/NMS types so the
 * values can be asserted without a server.
 *
 * <p>Minecraft tracks "is this entity sneaking" twice: as a bit in the entity's shared flags
 * (metadata {@code DATA_SHARED_FLAGS_ID}) and as its {@code Pose}. The client uses both when it
 * renders a player, so the renderer sends both - this class only decides <em>which</em> values are
 * correct. Nothing here touches collision, hitboxes or any gameplay state: the clone is a
 * client-side fake entity, so its pose can only ever be visual.</p>
 */
public final class ClonePose {

    /** Bit 0x02 of the shared entity flags means "sneaking". */
    public static final byte FLAG_SNEAKING = 0x02;

    /** The vanilla pose name used while standing. */
    public static final String POSE_STANDING = "STANDING";

    /** The vanilla pose name used while sneaking/crouching. */
    public static final String POSE_CROUCHING = "CROUCHING";

    private ClonePose() {
    }

    /**
     * Value for the shared-flags metadata entry. Every other bit is left at zero: the clone must not
     * be on fire, sprinting, invisible or glowing just because it crouches.
     */
    public static byte sharedFlags(boolean sneaking) {
        return sneaking ? FLAG_SNEAKING : 0;
    }

    /** Pose name that matches {@link #sharedFlags(boolean)}. */
    public static String pose(boolean sneaking) {
        return sneaking ? POSE_CROUCHING : POSE_STANDING;
    }

    /** True when the shared-flags value says the entity is sneaking. */
    public static boolean isSneaking(byte flags) {
        return (flags & FLAG_SNEAKING) != 0;
    }
}
