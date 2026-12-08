package dev.maceroulette.network;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import org.bukkit.configuration.file.FileConfiguration;

/** Validated backend role settings; the shared secret itself is loaded only from the process environment. */
public record BackendSettings(String identity, InetSocketAddress bindAddress, List<String> peers,
        InetSocketAddress velocityAddress, String velocityIdentity, String lobbyServer,
        String secretEnvironmentVariable, int maximumMatches, int workerCount, int queueCapacity) {
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    private static final Pattern ENV = Pattern.compile("[A-Z][A-Z0-9_]{2,63}");

    public BackendSettings {
        Objects.requireNonNull(identity, "identity");
        Objects.requireNonNull(bindAddress, "bindAddress");
        peers = List.copyOf(Objects.requireNonNull(peers, "peers"));
        Objects.requireNonNull(velocityAddress, "velocityAddress");
        Objects.requireNonNull(velocityIdentity, "velocityIdentity");
        Objects.requireNonNull(lobbyServer, "lobbyServer");
        Objects.requireNonNull(secretEnvironmentVariable, "secretEnvironmentVariable");
        if (!ID.matcher(identity).matches() || !ID.matcher(velocityIdentity).matches()
                || !ID.matcher(lobbyServer).matches() || peers.isEmpty()
                || peers.stream().anyMatch(peer -> peer == null || !ID.matcher(peer).matches())
                || !ENV.matcher(secretEnvironmentVariable).matches()
                || maximumMatches < 1 || maximumMatches > 256
                || workerCount < 1 || workerCount > 64 || queueCapacity < 1 || queueCapacity > 4096) {
            throw new IllegalArgumentException("invalid network.backend settings");
        }
    }

    public static BackendSettings load(FileConfiguration config) {
        String identity = config.getString("network.backend.identity", "mace-backend").trim();
        String host = config.getString("network.backend.bind", "127.0.0.1").trim();
        int port = config.getInt("network.backend.port", 25588);
        if (port < 1 || port > 65535) throw new IllegalArgumentException("network.backend.port must be 1..65535");
        try {
            InetAddress address = InetAddress.getByName(host);
            if (!(address.isLoopbackAddress() || address.isSiteLocalAddress()) || address.isAnyLocalAddress()) {
                throw new IllegalArgumentException("backend control bind must be an explicit loopback/site-local address");
            }
            String velocityHost = config.getString("network.backend.velocity-host", "127.0.0.1").trim();
            int velocityPort = config.getInt("network.backend.velocity-port", 25589);
            if (velocityPort < 1 || velocityPort > 65535) throw new IllegalArgumentException("velocity-port must be 1..65535");
            InetAddress velocityAddress = InetAddress.getByName(velocityHost);
            if (!(velocityAddress.isLoopbackAddress() || velocityAddress.isSiteLocalAddress())
                    || velocityAddress.isAnyLocalAddress()) {
                throw new IllegalArgumentException("Velocity control destination must be private/site-local");
            }
            return new BackendSettings(identity, new InetSocketAddress(address, port),
                    config.getStringList("network.backend.peers"), new InetSocketAddress(velocityAddress, velocityPort),
                    config.getString("network.backend.velocity-identity", "velocity-main").trim(),
                    config.getString("network.backend.lobby-server", "hub").trim(),
                    config.getString("network.backend.secret-env", "MACE_NETWORK_SECRET").trim(),
                    config.getInt("network.backend.max-matches", 32),
                    config.getInt("network.backend.workers", 4),
                    config.getInt("network.backend.queue-capacity", 64));
        } catch (UnknownHostException invalid) {
            throw new IllegalArgumentException("invalid network.backend.bind address", invalid);
        }
    }

    /** Accepts a 64+ character hexadecimal key or Base64; callers must never log this value. */
    public byte[] loadSecret() { return NetworkSecret.fromEnvironment(secretEnvironmentVariable); }
}
