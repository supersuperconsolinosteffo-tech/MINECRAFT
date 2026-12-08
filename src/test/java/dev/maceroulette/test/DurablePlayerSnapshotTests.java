package dev.maceroulette.test;

import dev.maceroulette.game.DurablePlayerSnapshotStore;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.UUID;
import java.util.function.BiConsumer;

/** Focused persistence tests for checksummed, correlated player snapshots. */
final class DurablePlayerSnapshotTests {
    private DurablePlayerSnapshotTests() { }

    static void run(BiConsumer<String, Boolean> check) {
        Path directory = null;
        try {
            directory = Files.createTempDirectory("mace-player-snapshot-");
            Path storeRoot = directory.resolve("main");
            DurablePlayerSnapshotStore store = new DurablePlayerSnapshotStore(storeRoot);
            UUID player = UUID.fromString("a4aab18c-7cc1-43a4-bd27-740000000001");
            byte[] payload = new byte[]{0, 1, 2, 3, (byte) 0xff};
            DurablePlayerSnapshotStore.Record captured = new DurablePlayerSnapshotStore.Record(
                    player, "match-42", 9, "CAPTURED", payload);
            store.save(captured);
            byte[] wire = Files.readAllBytes(storeRoot.resolve(player + ".snapshot"));
            int headerBytes = Integer.BYTES * 3 + Long.BYTES * 3 + 2;
            check.accept("snapshot envelope includes all fixed header fields and checksum",
                    wire.length == headerBytes + "match-42".length() + payload.length + 32);
            check.accept("snapshot round-trip preserves player, match, generation and payload",
                    store.loadAll().size() == 1 && same(store.loadAll().get(0), captured));

            byte[] callerArray = captured.payload();
            callerArray[0] = 99;
            check.accept("snapshot record defensively copies payload bytes",
                    captured.payload()[0] == 0);
            store.save(captured);
            check.accept("identical retry is idempotent without replacing durable state",
                    Arrays.equals(wire, Files.readAllBytes(storeRoot.resolve(player + ".snapshot"))));
            boolean overwriteRejected = false;
            try {
                store.save(new DurablePlayerSnapshotStore.Record(player, "match-43", 10, "CAPTURED", payload));
            } catch (IOException expected) {
                overwriteRejected = true;
            }
            check.accept("a pending snapshot cannot be overwritten by a later match", overwriteRejected);

            boolean wrongIdentityRejected = false;
            try {
                store.markRestoring(player, "match-42", 10);
            } catch (IOException expected) {
                wrongIdentityRejected = true;
            }
            DurablePlayerSnapshotStore.Record restoring = store.markRestoring(player, "match-42", 9);
            check.accept("restoration intent is persisted and correlated to the exact match generation",
                    wrongIdentityRejected && restoring.state().equals("RESTORING")
                            && store.loadAll().get(0).state().equals("RESTORING"));
            boolean staleRetirementRejected = false;
            try {
                store.deleteVerified(captured);
            } catch (IOException expected) {
                staleRetirementRejected = true;
            }
            check.accept("stale restore completion cannot retire a newer snapshot state", staleRetirementRejected);

            Path corruptRoot = directory.resolve("corrupt");
            DurablePlayerSnapshotStore corruptStore = new DurablePlayerSnapshotStore(corruptRoot);
            UUID corruptPlayer = UUID.fromString("a4aab18c-7cc1-43a4-bd27-740000000002");
            corruptStore.save(new DurablePlayerSnapshotStore.Record(corruptPlayer, "match-42", 9,
                    "CAPTURED", payload));
            Path corruptFile = corruptRoot.resolve(corruptPlayer + ".snapshot");
            byte[] corrupt = Files.readAllBytes(corruptFile);
            corrupt[corrupt.length / 2] ^= 0x40;
            Files.write(corruptFile, corrupt);
            boolean corruptionRejected = false;
            try {
                corruptStore.loadAll();
            } catch (IOException expected) {
                corruptionRejected = true;
            }
            check.accept("snapshot checksum corruption fails closed and retains evidence", corruptionRejected
                    && Files.exists(corruptFile));

            store.deleteVerified(restoring);
            check.accept("verified exact snapshot can be retired durably", store.loadAll().isEmpty());
        } catch (IOException | RuntimeException failure) {
            check.accept("snapshot persistence tests complete without filesystem/runtime errors: "
                    + failure.getClass().getSimpleName(), false);
        } finally {
            if (directory != null) {
                try (var paths = Files.walk(directory)) {
                    for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                        Files.deleteIfExists(path);
                    }
                } catch (IOException ignored) {
                    // Temporary test data only.
                }
            }
        }
    }

    private static boolean same(DurablePlayerSnapshotStore.Record left,
            DurablePlayerSnapshotStore.Record right) {
        return left.playerId().equals(right.playerId()) && left.matchKey().equals(right.matchKey())
                && left.generation() == right.generation() && left.state().equals(right.state())
                && Arrays.equals(left.payload(), right.payload());
    }
}
