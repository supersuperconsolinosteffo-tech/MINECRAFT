package dev.maceroulette.test;

import dev.maceroulette.game.BlockJournal;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import java.util.logging.Logger;

/** Server-independent validation tests for journal parsing and fail-closed legacy handling. */
final class BlockJournalTests {
    private BlockJournalTests() { }

    static void run(java.util.function.BiConsumer<String, Boolean> check) {
        Path directory = null;
        try {
            directory = Files.createTempDirectory("mace-block-journal-");
            Logger logger = Logger.getLogger("block-journal-test-" + UUID.randomUUID());
            logger.setUseParentHandlers(false);

            Path legacy = directory.resolve("legacy.yml");
            String oldText = "format: 1\ncount: 1\nblocks:\n  - 'world;0;64;0;minecraft:stone'\n";
            Files.writeString(legacy, oldText);
            BlockJournal old = BlockJournal.load(legacy.toFile(), logger);
            check.accept("legacy name-only journal is quarantined and remains evidence",
                    old.isQuarantined() && !old.isEmpty() && !old.saveVerified()
                            && Files.readString(legacy).equals(oldText));
            check.accept("legacy journal restoration reports UNKNOWN without world writes",
                    old.restoreVerified().status() == dev.maceroulette.network.domain.CleanupResult.Status.UNKNOWN);

            Path valid = directory.resolve("valid.yml");
            String entry = "world;" + UUID.fromString("00000000-0000-0000-0000-000000000123")
                    + ";0;64;0;minecraft:stone";
            String hash = sha256(entry + "\n");
            Files.writeString(valid, "format: 2\ncount: 1\nblocks:\n  - '" + entry
                    + "'\nsha256: " + hash + "\n");
            BlockJournal parsed = BlockJournal.load(valid.toFile(), logger);
            check.accept("format 2 journal parses only after count and SHA-256 validation",
                    !parsed.isQuarantined() && !parsed.isEmpty() && parsed.size() == 1);
            Files.writeString(valid, Files.readString(valid).replace(hash, "0".repeat(64)));
            BlockJournal tampered = BlockJournal.load(valid.toFile(), logger);
            check.accept("checksum mismatch quarantines journal rather than skipping entries",
                    tampered.isQuarantined() && !tampered.saveVerified());
        } catch (Exception failure) {
            check.accept("journal validation tests complete using the local filesystem", false);
        } finally {
            if (directory != null) {
                try (var files = Files.list(directory)) {
                    for (Path file : files.toList()) Files.deleteIfExists(file);
                } catch (IOException ignored) { }
                try { Files.deleteIfExists(directory); } catch (IOException ignored) { }
            }
        }
    }

    private static String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
    }
}
