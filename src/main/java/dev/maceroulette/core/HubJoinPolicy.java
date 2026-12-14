package dev.maceroulette.core;

/** Join-time destination rule: a saved invalid hub must never become an arbitrary-coordinate teleport. */
public final class HubJoinPolicy {
    public enum Action { LEGACY_UNCONFIGURED_HANDLING, TELEPORT_CONFIGURED_HUB, KEEP_SERVER_JOIN_LOCATION }

    private HubJoinPolicy() { }

    public static Action choose(boolean configured, boolean available) {
        if (!configured) return Action.LEGACY_UNCONFIGURED_HANDLING;
        return available ? Action.TELEPORT_CONFIGURED_HUB : Action.KEEP_SERVER_JOIN_LOCATION;
    }
}
