package dev.maceroulette.network;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import org.bukkit.configuration.file.FileConfiguration;

/** Validated backend role settings; the shared secret itself is loaded only from the process environment. */
public record BackendSettings(String identity, InetSocketAddress bindAddress, List<String> peers,
        String secretEnvironmentVariable, int maximumMatches, int workerCount, int queueCapacity) {
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    private static final Pattern ENV = Pattern.compile("[A-Z][A-Z0-9_]{2,63}");

    public BackendSettings {
        Objects.requireNonNull(identity, "identity");
        Objects.requireNonNull(bindAddress, "bindAddress");
        peers = List.copyOf(Objects.requireNonNull(peers, "peers"));
        Objects.requireNonNull(secretEnvironmentVariable, "secretEnvironmentVariable");
        if (!ID.matcher(identity).matches() || peers.isEmpty()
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
            return new BackendSettings(identity, new InetSocketAddress(address, port),
                    config.getStringList("network.backend.peers"),
                    config.getString("network.backend.secret-env", "MACE_NETWORK_SECRET").trim(),
                    config.getInt("network.backend.max-matches", 32),
                    config.getInt("network.backend.workers", 4),
                    config.getInt("network.backend.queue-capacity", 64));
        } catch (UnknownHostException invalid) {
            throw new IllegalArgumentException("invalid network.backend.bind address", invalid);
        }
    }

    /** Accepts a 64+ character hexadecimal key or Base64; callers must never log this value. */
    public byte[] loadSecret() {
        String value = System.getenv(secretEnvironmentVariable);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("required control secret environment variable is unset");
        }
        byte[] secret;
        if (value.matches("(?i)([0-9a-f]{2}){32,}")) {
            secret = new byte[value.length() / 2];
            for (int index = 0; index < secret.length; index++) {
                secret[index] = (byte) Integer.parseInt(value.substring(index * 2, index * 2 + 2), 16);
            }
        } else {
            try { secret = Base64.getDecoder().decode(value); }
            catch (IllegalArgumentException invalid) {
                throw new IllegalStateException("control secret environment value is not valid Base64 or hex");
            }
        }
        if (secret.length < 32) throw new IllegalStateException("control secret must decode to at least 32 bytes");
        return secret;
    }
}
