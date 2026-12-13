package dev.maceroulette.core;

/** Chooses the safest match-exit destination without mutating player or world state. */
public final class HubReturnPolicy {
    public enum Destination { CUSTOM_HUB, PROXY_LOBBY, LOCAL_WAITING_AREA, RESTORED_LOCATION }

    private HubReturnPolicy() { }

    public static Destination choose(boolean customHubAvailable, boolean proxyLobbyAvailable,
                                     boolean localWaitingAreaAvailable) {
        if (customHubAvailable) return Destination.CUSTOM_HUB;
        if (proxyLobbyAvailable) return Destination.PROXY_LOBBY;
        if (localWaitingAreaAvailable) return Destination.LOCAL_WAITING_AREA;
        return Destination.RESTORED_LOCATION;
    }
}
