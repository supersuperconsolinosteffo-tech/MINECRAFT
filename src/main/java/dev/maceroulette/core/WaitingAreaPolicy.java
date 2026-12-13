package dev.maceroulette.core;

/** Keeps per-slot waiting pads enabled when full plaza generation is disabled. */
public final class WaitingAreaPolicy {
    public enum BuildMode { DISABLED, COMPACT_PAD, FULL_PLAZA }

    private WaitingAreaPolicy() { }

    public static BuildMode choose(boolean buildLobby, boolean buildCentralLobby) {
        if (!buildLobby) return BuildMode.DISABLED;
        return buildCentralLobby ? BuildMode.FULL_PLAZA : BuildMode.COMPACT_PAD;
    }
}
