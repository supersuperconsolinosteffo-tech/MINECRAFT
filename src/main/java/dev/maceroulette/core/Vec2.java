package dev.maceroulette.core;

/** Immutable horizontal position (used for all arena math so it stays testable). */
public record Vec2(double x, double z) {

    public Vec2 add(double dx, double dz) {
        return new Vec2(x + dx, z + dz);
    }

    public double distanceTo(Vec2 other) {
        double dx = other.x - x;
        double dz = other.z - z;
        return Math.sqrt(dx * dx + dz * dz);
    }

    public double length() {
        return Math.sqrt(x * x + z * z);
    }

    public Vec2 normalized() {
        double len = length();
        return len < 1.0E-6 ? new Vec2(0, 0) : new Vec2(x / len, z / len);
    }

    public Vec2 scaled(double factor) {
        return new Vec2(x * factor, z * factor);
    }

    @Override
    public String toString() {
        return String.format("(%.2f, %.2f)", x, z);
    }
}
