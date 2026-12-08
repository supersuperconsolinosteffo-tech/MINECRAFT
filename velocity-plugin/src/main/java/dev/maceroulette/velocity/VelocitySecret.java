package dev.maceroulette.velocity;

import java.util.Base64;

final class VelocitySecret {
    private VelocitySecret() { }
    static byte[] fromEnvironment(String variable) {
        String value = System.getenv(variable);
        if (value == null || value.isBlank()) throw new IllegalStateException("required control secret environment variable is unset");
        byte[] secret;
        if (value.matches("(?i)([0-9a-f]{2}){32,}")) {
            secret = new byte[value.length() / 2];
            for (int i = 0; i < secret.length; i++) secret[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        } else {
            try { secret = Base64.getDecoder().decode(value); }
            catch (IllegalArgumentException invalid) { throw new IllegalStateException("control secret must be Base64 or hex"); }
        }
        if (secret.length < 32) throw new IllegalStateException("control secret must decode to at least 32 bytes");
        return secret;
    }
}
