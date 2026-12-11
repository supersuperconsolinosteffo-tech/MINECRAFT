package dev.maceroulette.velocity;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.regex.Pattern;

record VelocitySettings(String identity, InetSocketAddress bind, List<String> controlPeers,
        InetSocketAddress backendEndpoint, String backendIdentity, String backendServer,
        List<String> frontendServers, String lobbyServer, String secretEnvironment, int timeoutMillis) {
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    static VelocitySettings load(Path dataDirectory) throws IOException {
        Files.createDirectories(dataDirectory);
        Path file = dataDirectory.resolve("config.properties");
        if (!Files.exists(file)) {
            Properties defaults = new Properties();
            defaults.setProperty("identity", "velocity-main");
            defaults.setProperty("bind", "127.0.0.1");
            defaults.setProperty("port", "25589");
            defaults.setProperty("control-peers", "hub-paper,mace-backend");
            defaults.setProperty("backend-host", "127.0.0.1");
            defaults.setProperty("backend-port", "25588");
            defaults.setProperty("backend-identity", "mace-backend");
            defaults.setProperty("backend-server", "mace-backend");
            defaults.setProperty("frontend-servers", "hub,minigames");
            defaults.setProperty("lobby-server", "hub");
            defaults.setProperty("secret-env", "MACE_NETWORK_SECRET");
            defaults.setProperty("timeout-ms", "28000");
            try (var out = Files.newOutputStream(file)) { defaults.store(out, "Mace Roulette Velocity role configuration"); }
        }
        Properties p = new Properties();
        try (var in = Files.newInputStream(file)) { p.load(in); }
        try {
            String identity = id(p.getProperty("identity"));
            InetSocketAddress bind = address(p.getProperty("bind"), integer(p, "port", 1, 65535));
            List<String> peers = list(p.getProperty("control-peers", ""));
            String backendIdentity = id(p.getProperty("backend-identity"));
            InetSocketAddress backend = address(p.getProperty("backend-host"), integer(p, "backend-port", 1, 65535));
            String backendServer = id(p.getProperty("backend-server"));
            List<String> frontends = list(p.getProperty("frontend-servers", ""));
            String lobbyServer = id(p.getProperty("lobby-server"));
            String env = p.getProperty("secret-env", "MACE_NETWORK_SECRET").trim();
            if (peers.isEmpty() || frontends.isEmpty() || !env.matches("[A-Z][A-Z0-9_]{2,63}")) {
                throw new IllegalArgumentException("control-peers, frontend-servers and secret-env are required");
            }
            int timeout = integer(p, "timeout-ms", 100, 28_000);
            return new VelocitySettings(identity, bind, peers, backend, backendIdentity, backendServer,
                    frontends, lobbyServer, env, timeout);
        } catch (RuntimeException | UnknownHostException invalid) {
            throw new IOException("invalid Velocity role configuration", invalid);
        }
    }

    private static InetSocketAddress address(String host, int port) throws UnknownHostException {
        InetAddress address = InetAddress.getByName(host.trim());
        if (!(address.isLoopbackAddress() || address.isSiteLocalAddress()) || address.isAnyLocalAddress()) {
            throw new IllegalArgumentException("control endpoints must be private/site-local");
        }
        return new InetSocketAddress(address, port);
    }

    private static String id(String value) {
        String normalized = value == null ? "" : value.trim();
        if (!ID.matcher(normalized).matches()) throw new IllegalArgumentException("invalid identity/server key");
        return normalized;
    }

    private static List<String> list(String csv) {
        return Arrays.stream(csv.split(",")).map(String::trim).filter(s -> !s.isEmpty()).map(VelocitySettings::id).distinct().toList();
    }

    private static int integer(Properties properties, String key, int min, int max) {
        int value = Integer.parseInt(properties.getProperty(key, ""));
        if (value < min || value > max) throw new IllegalArgumentException(key + " outside supported range");
        return value;
    }
}
