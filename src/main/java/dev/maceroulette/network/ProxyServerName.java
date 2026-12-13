package dev.maceroulette.network;

/** Validates a named destination on a BungeeCord-compatible proxy. */
public final class ProxyServerName {
    private ProxyServerName() {
    }

    /**
     * Server names are labels, not addresses. Restrict them to the conservative character set
     * accepted by common proxy configurations; never accept host:port strings here.
     */
    public static boolean isValid(String value) {
        return value != null && value.matches("[A-Za-z0-9_-]{1,64}");
    }
}
