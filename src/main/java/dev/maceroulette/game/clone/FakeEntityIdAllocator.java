package dev.maceroulette.game.clone;

import java.util.HashSet;
import java.util.Set;

/**
 * Backend-JVM-wide fake entity ID source. IDs are monotonic and never reused during this process;
 * retirement only updates diagnostics. A lost destroy packet therefore cannot make a later match's
 * clone alias a client-side entity that the same connection still knows about.
 */
public final class FakeEntityIdAllocator {
    private static final int FIRST_ID = 2_000_000;
    private static final Set<Integer> LIVE = new HashSet<>();
    private static int next = FIRST_ID;

    private FakeEntityIdAllocator() { }

    public static synchronized int allocate() {
        if (next < FIRST_ID) throw new IllegalStateException("fake entity ID space exhausted");
        int id = next++;
        if (!LIVE.add(id)) throw new IllegalStateException("fake entity ID allocator collision");
        return id;
    }

    /** Retires an ID after destroy/profile-removal packets have been attempted. Never returns it again. */
    public static synchronized void retire(int id) {
        if (id < FIRST_ID || !LIVE.remove(id)) {
            throw new IllegalStateException("unknown or already retired fake entity ID: " + id);
        }
    }

    public static synchronized int liveCount() { return LIVE.size(); }
}
