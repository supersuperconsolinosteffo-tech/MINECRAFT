package dev.maceroulette.game;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/** Pure-Java codec for one version-2 journal record and its ordered SHA-256 manifest. */
public final class BlockJournalCodec {
    private BlockJournalCodec() { }

    public record Entry(String world, UUID worldId, int x, int y, int z, String data) {
        public Entry {
            if (world == null || !world.matches("[A-Za-z0-9._ -]{1,64}") || worldId == null
                    || data == null || data.isBlank() || Math.abs((long) x) > 29_999_984L
                    || Math.abs((long) z) > 29_999_984L) {
                throw new IllegalArgumentException("journal entry fields outside safe bounds");
            }
        }
        public String key() { return worldId + ":" + x + ":" + y + ":" + z; }
        public String encode() { return world + ";" + worldId + ";" + x + ";" + y + ";" + z + ";" + data; }
    }

    public static Entry parse(String raw) throws IOException {
        if (raw == null) throw new IOException("null entry");
        String[] parts = raw.split(";", 6);
        if (parts.length != 6) throw new IOException("malformed entry");
        try {
            return new Entry(parts[0], UUID.fromString(parts[1]), Integer.parseInt(parts[2]),
                    Integer.parseInt(parts[3]), Integer.parseInt(parts[4]), parts[5]);
        } catch (IllegalArgumentException failure) {
            throw new IOException("invalid journal entry", failure);
        }
    }

    public static String checksum(List<String> encodedEntries) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String entry : encodedEntries) {
                digest.update(entry.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) '\n');
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }
}
