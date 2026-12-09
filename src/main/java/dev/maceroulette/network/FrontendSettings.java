package dev.maceroulette.network;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.Objects;
import java.util.regex.Pattern;
import org.bukkit.configuration.file.FileConfiguration;

/** Validated frontend/proxy endpoint configuration. */
public record FrontendSettings(String identity, String destination, InetSocketAddress velocityAddress,
        String velocityIdentity, String secretEnvironmentVariable, int timeoutMillis) {
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    public FrontendSettings {
        Objects.requireNonNull(identity); Objects.requireNonNull(destination);
        Objects.requireNonNull(velocityAddress); Objects.requireNonNull(velocityIdentity);
        Objects.requireNonNull(secretEnvironmentVariable);
        if (!ID.matcher(identity).matches() || !ID.matcher(destination).matches()
                || !ID.matcher(velocityIdentity).matches() || secretEnvironmentVariable.isBlank()
                || !secretEnvironmentVariable.matches("[A-Z][A-Z0-9_]{2,63}")
                || timeoutMillis < 100 || timeoutMillis > 28_000) {
            throw new IllegalArgumentException("invalid network.frontend settings");
        }
    }
    public static FrontendSettings load(FileConfiguration config) {
        String host = config.getString("network.frontend.velocity-host", "127.0.0.1").trim();
        int port = config.getInt("network.frontend.velocity-port", 25589);
        if (port < 1 || port > 65535) throw new IllegalArgumentException("velocity-port must be 1..65535");
        try {
            InetAddress address = InetAddress.getByName(host);
            if (!(address.isLoopbackAddress() || address.isSiteLocalAddress()) || address.isAnyLocalAddress()) {
                throw new IllegalArgumentException("frontend control destination must be private/site-local");
            }
            return new FrontendSettings(
                    config.getString("network.frontend.identity", "hub-paper").trim(),
                    config.getString("network.frontend.destination", "mace-backend").trim(),
                    new InetSocketAddress(address, port),
                    config.getString("network.frontend.velocity-identity", "velocity-main").trim(),
                    config.getString("network.frontend.secret-env", "MACE_NETWORK_SECRET").trim(),
                    config.getInt("network.frontend.timeout-ms", 28_000));
        } catch (UnknownHostException invalid) {
            throw new IllegalArgumentException("invalid Velocity control address", invalid);
        }
    }
}
