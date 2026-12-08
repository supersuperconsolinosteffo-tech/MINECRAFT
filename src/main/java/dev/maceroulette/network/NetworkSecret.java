package dev.maceroulette.network;

import java.util.Base64;

/** Shared-key loader: key bytes are supplied by the process environment, never plugin YAML. */
public final class NetworkSecret {
    private NetworkSecret() { }

    public static byte[] fromEnvironment(String variable) {
        String value = System.getenv(variable);
        if (value == null || value.isBlank()) throw new IllegalStateException("required control secret environment variable is unset");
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
