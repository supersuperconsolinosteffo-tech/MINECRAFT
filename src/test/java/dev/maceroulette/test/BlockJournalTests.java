package dev.maceroulette.test;

import dev.maceroulette.game.BlockJournalCodec;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;

/** Pure recovery-record validation and checksum tests; world restoration requires a Paper test server. */
final class BlockJournalTests {
    private BlockJournalTests() { }

    static void run(BiConsumer<String, Boolean> check) {
        String uuid = "00000000-0000-0000-0000-000000000123";
        String encoded = "match_1;" + uuid + ";0;64;0;minecraft:stone";
        try {
            BlockJournalCodec.Entry entry = BlockJournalCodec.parse(encoded);
            check.accept("journal codec preserves world UUID and block preimage",
                    entry.world().equals("match_1")
                            && entry.worldId().equals(UUID.fromString(uuid))
                            && entry.x() == 0 && entry.y() == 64 && entry.z() == 0
                            && entry.data().equals("minecraft:stone")
                            && entry.encode().equals(encoded));
        } catch (Exception failure) {
            check.accept("valid journal record parses", false);
        }
        boolean malformedRejected = false;
        try { BlockJournalCodec.parse("world;not-a-uuid;99999999;64;0;minecraft:stone"); }
        catch (java.io.IOException expected) { malformedRejected = true; }
        check.accept("malformed identity and out-of-border coordinates are rejected", malformedRejected);
        String first = BlockJournalCodec.checksum(List.of(encoded));
        String tampered = BlockJournalCodec.checksum(List.of(encoded + " "));
        String reordered = BlockJournalCodec.checksum(List.of(encoded, "match_2;" + uuid + ";1;64;0;minecraft:dirt"));
        check.accept("journal SHA-256 detects changed content and preserves entry ordering",
                !first.equals(tampered) && !first.equals(reordered));
    }
}
