package dev.maceroulette.core;

/**
 * One circular spawn position.
 *
 * @param index  player index used for the angle
 * @param angle  angle in radians (2*PI*index/count)
 * @param radius distance from the arena center
 * @param x      world X
 * @param z      world Z
 * @param yaw    yaw facing the center
 */
public record SpawnPoint(int index, double angle, double radius, double x, double z, float yaw) {
}
