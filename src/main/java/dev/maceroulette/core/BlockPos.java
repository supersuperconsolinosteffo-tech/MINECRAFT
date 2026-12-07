package dev.maceroulette.core;

/** Block coordinate (immutable, hashable, ordering-independent). */
public record BlockPos(int x, int y, int z) {

    public long key() {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (y & 0xFFF) << 26) | (z & 0x3FFFFFF);
    }

    public BlockPos offset(int dx, int dy, int dz) {
        return new BlockPos(x + dx, y + dy, z + dz);
    }
}
