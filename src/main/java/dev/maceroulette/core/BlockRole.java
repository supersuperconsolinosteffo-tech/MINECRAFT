package dev.maceroulette.core;

/**
 * Functional role of a generated arena block. The material that is actually placed for each
 * role is configurable, which keeps the geometry (and its tests) independent of block types.
 */
public enum BlockRole {
    /** Main floor material. */
    FLOOR_PRIMARY,
    /** Alternating floor material used for the ring pattern. */
    FLOOR_SECONDARY,
    /** Highlighted circle drawn every N blocks (competition rings). */
    RING_MARKER,
    /** Inlay around the exact arena center (the mace display hovers above it). */
    CENTER_INLAY,
    /** Glowing center block. */
    CENTER_CORE,
    /** Outer edge of the platform. */
    RIM,
    /** Solid layer below the floor so the platform does not look paper thin. */
    UNDERSIDE,
    /** Air - used when shrinking (block removed). */
    AIR
}
