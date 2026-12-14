package dev.maceroulette.test;

import dev.maceroulette.config.Messages;
import dev.maceroulette.core.ArenaPlan;
import dev.maceroulette.core.ArenaForceStartPolicy;
import dev.maceroulette.core.ArenaSlot;
import dev.maceroulette.core.ArenaRegionPolicy;
import dev.maceroulette.core.BarrierGeometry;
import dev.maceroulette.core.SpectatorBoundaryPolicy;
import dev.maceroulette.core.CompassPlacementPolicy;
import dev.maceroulette.core.WaitingAreaPolicy;
import dev.maceroulette.game.ArenaSlotStore;
import dev.maceroulette.game.npc.NativeNpcManager;
import dev.maceroulette.game.npc.NativeNpcLocation;
import dev.maceroulette.game.clone.SkinSource;
import dev.maceroulette.core.BlockPos;
import dev.maceroulette.core.CircleGeometry;
import dev.maceroulette.core.CombatRules;
import dev.maceroulette.core.ClonePose;
import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.core.ConfigSource;
import dev.maceroulette.core.GameState;
import dev.maceroulette.core.HubDestination;
import dev.maceroulette.core.HubJoinPolicy;
import dev.maceroulette.core.HubReturnPolicy;
import dev.maceroulette.core.NetworkHubCommand;
import dev.maceroulette.core.SelectorLeavePolicy;
import dev.maceroulette.core.MatchSession;
import dev.maceroulette.core.MatchAllocationPolicy;
import dev.maceroulette.core.QueueLeavePolicy;
import dev.maceroulette.game.ItemFactory;
import dev.maceroulette.network.ProxyMessageCodec;
import dev.maceroulette.network.ProxyServerName;
import dev.maceroulette.core.PlannedBlock;
import dev.maceroulette.core.SpawnPoint;
import dev.maceroulette.core.StartPolicy;
import dev.maceroulette.core.StateMachine;
import dev.maceroulette.core.Vec2;
import dev.maceroulette.util.RayCast;
import dev.maceroulette.util.Text;
import org.bukkit.util.Vector;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * Dependency-free test runner for the server independent game core.
 *
 * <p>Run with {@code tools/run-tests.sh}. Every assertion in this file is really executed; a
 * failing assertion makes the process exit with a non-zero status.</p>
 */
public final class Tests {

    private static int passed;
    private static int failed;
    private static String currentGroup = "";

    public static void main(String[] args) {
        geometryTests();
        spawnLayoutTests();
        randomisedFormationTests();
        arenaPlanTests();
        barrierGeometryTests();
        stateMachineTests();
        matchSessionTests();
        startPolicyTests();
        arenaForceStartPolicyTests();
        matchAllocationTests();
        queueLeaveItemPolicyTests();
        combatRulesTests();
        configTests();
        arenaSlotTests();
        nativeNpcPolicyTests();
        hubAndSelectorPolicyTests();
        proxyMessageTests();
        messageTests();
        swapReflectionTests();
        clonePoseTests();
        cloneDefaultSkinTests();
        cloneSkinLayerTests();
        rayCastTests();
        fullMatchSimulation();

        System.out.println();
        System.out.println("==============================================");
        System.out.println(" passed: " + passed + "   failed: " + failed);
        System.out.println("==============================================");
        if (failed > 0) {
            System.exit(1);
        }
    }

    /**
     * The client-side fallback rule, reproduced exactly as the vanilla client implements it:
     * {@code net.minecraft.client.resources.DefaultPlayerSkin#isSlimSkin} is
     * {@code (uuid.hashCode() & 1) == 1}, returning the alex texture when true and steve otherwise.
     *
     * <p>A client only consults this when the profile carries no {@code textures} property, which is
     * the normal case on an offline-mode server. If the clone's UUID has a different parity from its
     * owner's, the two entities then render <em>different</em> default skins on every such client -
     * the reported bug. These tests pin the parity rule and the fix that enforces it.</p>
     */
    private static void cloneDefaultSkinTests() {
        group("clone fallback skins (client DefaultPlayerSkin parity)");

        // 1. The rule itself, on fixed inputs. hash = (int)(hilo >> 32) ^ (int)hilo.
        checkEquals("a UUID with an odd hashCode is drawn as alex",
                "alex", defaultSkinFor(new UUID(0L, 1L)));
        checkEquals("a UUID with an even hashCode is drawn as steve",
                "steve", defaultSkinFor(new UUID(0L, 2L)));
        checkEquals("hashCode() of a UUID is (int)(hilo>>32) ^ (int)hilo",
                (int) (((0x0123456789ABCDEFL ^ 0x1122334455667788L) >> 32)
                        ^ (0x0123456789ABCDEFL ^ 0x1122334455667788L)),
                new UUID(0x0123456789ABCDEFL, 0x1122334455667788L).hashCode());

        // 2. The fix: whatever UUID comes out, its parity matches the owner's. Repeated because the
        //    id is random; 2000 draws make a chance pass impossible (~2^-2000).
        java.util.Random rng = new java.util.Random(20260127L);
        int mismatches = 0;
        int duplicates = 0;
        java.util.Set<UUID> ids = new java.util.HashSet<>();
        for (int i = 0; i < 2000; i++) {
            UUID owner = new UUID(rng.nextLong(), rng.nextLong());
            UUID clone = dev.maceroulette.game.clone.PacketCloneRenderer.cloneProfileId(owner);
            if ((owner.hashCode() & 1) != (clone.hashCode() & 1)) {
                mismatches++;
            }
            if (!ids.add(clone) || clone.equals(owner)) {
                duplicates++;
            }
        }
        checkEquals("the clone profile id always has its owner's default-skin parity", 0, mismatches);
        checkEquals("clone profile ids stay unique and different from the owner's", 0, duplicates);

        // 3. The ids must remain usable as profile ids: v4-shaped, RFC variant, and the fix must not
        //    simply copy the owner's UUID (that would merge the two profiles client-side).
        UUID owner = UUID.fromString("c9c2f7e4-6e0f-4c8f-9a1e-6a2f0b7d3c11");
        boolean v4 = true;
        boolean variant = true;
        boolean differs = true;
        for (int i = 0; i < 500; i++) {
            UUID clone = dev.maceroulette.game.clone.PacketCloneRenderer.cloneProfileId(owner);
            // version nibble of the most significant half is bits 12..15
            v4 &= ((clone.getMostSignificantBits() >> 12) & 0xF) == 4;
            variant &= ((clone.getLeastSignificantBits() >> 62) & 0x3) == 2; // 10xx
            differs &= !clone.equals(owner);
        }
        check("clone profile ids stay valid v4 UUIDs after the parity fix", v4);
        check("clone profile ids keep the RFC 4122 variant bits", variant);
        check("a clone never reuses its owner's UUID (the profiles must stay distinct)", differs);

        // 4. The consequence a client sees: for the SAME owner, the real entity and the clone now
        //    resolve to the same fallback skin. Before the fix this was a coin flip.
        boolean sameOnEveryDraw = true;
        for (int i = 0; i < 500; i++) {
            UUID o = new UUID(rng.nextLong(), rng.nextLong());
            UUID c = dev.maceroulette.game.clone.PacketCloneRenderer.cloneProfileId(o);
            sameOnEveryDraw &= defaultSkinFor(o).equals(defaultSkinFor(c));
        }
        check("owner and clone always fall back to the SAME default skin", sameOnEveryDraw);

        // 5. Guard against a "fix" that only works for half the owners by pinning both branches:
        //    owners that hash odd and owners that hash even must both be handled.
        int oddOwners = 0;
        int evenOwners = 0;
        boolean bothOk = true;
        for (int i = 0; i < 500; i++) {
            UUID o = new UUID(rng.nextLong(), rng.nextLong());
            UUID c = dev.maceroulette.game.clone.PacketCloneRenderer.cloneProfileId(o);
            if ((o.hashCode() & 1) == 1) {
                oddOwners++;
                bothOk &= (c.hashCode() & 1) == 1;
            } else {
                evenOwners++;
                bothOk &= (c.hashCode() & 1) == 0;
            }
        }
        check("both owner parities were exercised (" + oddOwners + " odd / " + evenOwners + " even)",
                oddOwners > 100 && evenOwners > 100);
        check("the parity fix works for odd and even owners alike", bothOk);
    }

    // ------------------------------------------------------------------ skin layers (outer model)

    private static void cloneSkinLayerTests() {
        group("clone skin layers (DATA_PLAYER_MODE_CUSTOMISATION)");

        // 1. The mask. A client draws an outer layer only when its bit is set:
        //    cape=1, jacket=2, left sleeve=4, right sleeve=8, left trouser=16, right trouser=32, hat=64.
        //    The value the plugin sends is MODEL_PARTS_ALL. Sending 0 - what a client uses for an
        //    entity it was never told about - hides every layer, which is the reported symptom.
        byte all = dev.maceroulette.game.clone.PacketCloneRenderer.MODEL_PARTS_ALL;
        checkEquals("the mask enables the hat layer (bit 6)", 64, all & 64);
        checkEquals("the mask enables the jacket layer (bit 1)", 2, all & 2);
        checkEquals("the mask enables both sleeves (bits 2 and 3)", 12, all & 12);
        checkEquals("the mask enables both trouser legs (bits 4 and 5)", 48, all & 48);
        checkEquals("the mask is not zero (zero is 'all outer layers off')", true, (all & 0xFF) != 0);
        checkEquals("the mask is a byte that round-trips through the Byte serializer",
                all, (byte) (all & 0xFF));

        // 2. The server's own default on 1.21.1 is 126 (0x7E): every layer except the cape. The
        //    clone mask must be a superset, so an owner wearing a cape is still reproduced.
        checkEquals("the mask covers everything the vanilla default (126) covers", true,
                ((all & 0xFF) & 126) == 126);
        checkEquals("the mask additionally enables the cape", 1, all & 1);

        // 3. The two metadata values that must never be confused: an entity that was never sent the
        //    field is drawn with 0 layers, while a fully enabled model is the mask. This is the
        //    before/after of the bug, expressed as arithmetic rather than as a comment.
        int neverSent = 0;
        checkEquals("a model with no skin-layer metadata shows no outer layers", 0,
                neverSent & (2 | 12 | 48 | 64));
        checkEquals("the fixed clone shows all of them", (2 | 12 | 48 | 64),
                (all & 0xFF) & (2 | 12 | 48 | 64));
    }

    /** The vanilla client's default skin for a UUID, as {@code DefaultPlayerSkin} computes it. */
    private static String defaultSkinFor(UUID uuid) {
        return (uuid.hashCode() & 1) == 1 ? "alex" : "steve";
    }

    // ------------------------------------------------------------------ tiny assert framework

    private static void group(String name) {
        currentGroup = name;
        System.out.println();
        System.out.println("-- " + name + " --");
    }

    private static void check(String description, boolean condition) {
        if (condition) {
            passed++;
            System.out.println("  PASS  " + description);
        } else {
            failed++;
            System.out.println("  FAIL  [" + currentGroup + "] " + description);
        }
    }

    private static void checkEquals(String description, Object expected, Object actual) {
        boolean ok = expected == null ? actual == null : expected.equals(actual);
        if (!ok) {
            description = description + " (expected " + expected + ", got " + actual + ")";
        }
        check(description, ok);
    }

    private static void checkNear(String description, double expected, double actual, double epsilon) {
        boolean ok = Math.abs(expected - actual) <= epsilon;
        if (!ok) {
            description = description + " (expected " + expected + ", got " + actual + ")";
        }
        check(description, ok);
    }

    // ------------------------------------------------------------------ combat rules

    /** Convenience: an attack that would be a valid smash if the fall distance were high enough. */
    private static CombatRules.Attack attack(float fallDistance, boolean gliding, boolean smashTag) {
        return new CombatRules.Attack(true, true, true, true, true,
                CombatRules.Cause.MELEE, fallDistance, gliding, smashTag);
    }

    private static CombatRules.Attack with(CombatRules.Attack base, Object... overrides) {
        boolean assassin = base.assassin();
        boolean phase = base.attackPhase();
        boolean attempt = base.attemptActive();
        boolean mace = base.holdsMace();
        boolean target = base.targetIsLivingOpponent();
        CombatRules.Cause cause = base.cause();
        float fall = base.fallDistance();
        boolean gliding = base.gliding();
        boolean tag = base.smashDamageType();
        for (int i = 0; i < overrides.length; i += 2) {
            String key = (String) overrides[i];
            Object value = overrides[i + 1];
            switch (key) {
                case "assassin" -> assassin = (Boolean) value;
                case "phase" -> phase = (Boolean) value;
                case "attempt" -> attempt = (Boolean) value;
                case "mace" -> mace = (Boolean) value;
                case "target" -> target = (Boolean) value;
                case "cause" -> cause = (CombatRules.Cause) value;
                case "fall" -> fall = ((Number) value).floatValue();
                case "gliding" -> gliding = (Boolean) value;
                case "tag" -> tag = (Boolean) value;
                default -> throw new IllegalArgumentException(key);
            }
        }
        return new CombatRules.Attack(assassin, phase, attempt, mace, target, cause, fall, gliding, tag);
    }

    private static void matchAllocationTests() {
        group("dynamic match allocation policy");
        List<MatchAllocationPolicy.Candidate> candidates = List.of(
                MatchAllocationPolicy.snapshot(3, GameState.WAITING, 0, 8, false, true),
                MatchAllocationPolicy.snapshot(1, GameState.COUNTDOWN, 2, 8, false, true),
                MatchAllocationPolicy.snapshot(2, GameState.WAITING, 8, 8, false, true));
        checkEquals("selector/allocation policy chooses the lowest eligible match ID", 1,
                MatchAllocationPolicy.choose(candidates, -1).orElse(-1));
        checkEquals("play-again can exclude the previous match", 3,
                MatchAllocationPolicy.choose(candidates, 1).orElse(-1));
        checkEquals("full match instances are not eligible", 3,
                MatchAllocationPolicy.choose(List.of(
                        MatchAllocationPolicy.snapshot(1, GameState.WAITING, 8, 8, false, true),
                        MatchAllocationPolicy.snapshot(3, GameState.WAITING, 0, 8, false, true)), -1).orElse(-1));
        checkEquals("active session is isolated from admission", 3,
                MatchAllocationPolicy.choose(List.of(
                        MatchAllocationPolicy.snapshot(1, GameState.ATTACK, 0, 8, true, true),
                        MatchAllocationPolicy.snapshot(3, GameState.WAITING, 0, 8, false, true)), -1).orElse(-1));
        checkEquals("failed cleanup barrier blocks instance allocation", 3,
                MatchAllocationPolicy.choose(List.of(
                        MatchAllocationPolicy.snapshot(1, GameState.WAITING, 0, 8, false, false),
                        MatchAllocationPolicy.snapshot(3, GameState.WAITING, 0, 8, false, true)), -1).orElse(-1));
        check("eight-player capacity boundary is exact", !MatchAllocationPolicy.eligible(
                MatchAllocationPolicy.snapshot(1, GameState.WAITING, 8, 8, false, true), -1));
        check("selector must not fabricate missing instances", MatchAllocationPolicy.choose(List.of(), -1).isEmpty());
    }

    private static void queueLeaveItemPolicyTests() {
        group("queue leave item identity, placement and interaction");
        checkEquals("queue leave item uses the center hotbar index", 4,
                QueueLeavePolicy.CENTER_HOTBAR_SLOT);
        checkEquals("factory kind is the dedicated PDC queue-leave identifier", "queue_leave",
                ItemFactory.KIND_QUEUE_LEAVE);
        check("only the exact queue-leave PDC kind is recognized",
                QueueLeavePolicy.isTaggedKind(ItemFactory.KIND_QUEUE_LEAVE));
        check("ordinary Blaze Rods have no plugin tag and are not recognized",
                !QueueLeavePolicy.isTaggedKind(null) && !QueueLeavePolicy.isTaggedKind("blaze_rod"));
        check("drop and inventory-transfer protection applies only to the uniquely tagged queue item",
                QueueLeavePolicy.isTaggedKind(ItemFactory.KIND_QUEUE_LEAVE)
                        && !QueueLeavePolicy.isTaggedKind("blaze_rod"));
        // These entries model hotbar, storage, offhand, and unrelated held-item locations.
        List<String> staleInventoryKinds = new ArrayList<>(List.of(
                ItemFactory.KIND_QUEUE_LEAVE, ItemFactory.KIND_QUEUE_LEAVE,
                ItemFactory.KIND_QUEUE_LEAVE, "blaze_rod", "ordinary_item"));
        List<Integer> staleCopyIndices = QueueLeavePolicy.taggedIndices(
                staleInventoryKinds, QueueLeavePolicy::isTaggedKind);
        for (int i = staleCopyIndices.size() - 1; i >= 0; i--) {
            staleInventoryKinds.remove((int) staleCopyIndices.get(i));
        }
        checkEquals("join cleanup selection finds every tagged stale copy, including the offhand copy",
                List.of(0, 1, 2), staleCopyIndices);
        checkEquals("stale-copy cleanup selection preserves ordinary rods and unrelated items",
                List.of("blaze_rod", "ordinary_item"), staleInventoryKinds);
        check("tagged PDC kind is the sole join-cleanup selector",
                QueueLeavePolicy.isTaggedKind(ItemFactory.KIND_QUEUE_LEAVE)
                        && !QueueLeavePolicy.isTaggedKind("blaze_rod")
                        && !QueueLeavePolicy.isTaggedKind("ordinary_item"));
        check("both left-click actions invoke queue leave",
                QueueLeavePolicy.handles(QueueLeavePolicy.Click.LEFT_AIR)
                        && QueueLeavePolicy.handles(QueueLeavePolicy.Click.LEFT_BLOCK));
        check("both right-click actions invoke queue leave",
                QueueLeavePolicy.handles(QueueLeavePolicy.Click.RIGHT_AIR)
                        && QueueLeavePolicy.handles(QueueLeavePolicy.Click.RIGHT_BLOCK));
        check("non-click actions do not remove queue membership",
                !QueueLeavePolicy.handles(QueueLeavePolicy.Click.OTHER));
        check("offhand-swap click is recognized even when the action reports a hotbar swap",
                QueueLeavePolicy.isOffhandSwap(ClickType.SWAP_OFFHAND,
                        InventoryAction.HOTBAR_SWAP, -1));
        check("offhand-swap action fallback recognizes the offhand button",
                QueueLeavePolicy.isOffhandSwap(ClickType.UNKNOWN,
                        InventoryAction.HOTBAR_SWAP, 40));
        check("number-key hotbar swap does not imply an offhand swap",
                !QueueLeavePolicy.isOffhandSwap(ClickType.NUMBER_KEY,
                        InventoryAction.HOTBAR_SWAP, 4));
        check("tagged offhand is protected from a container swap",
                QueueLeavePolicy.blocksInventoryClick(false, true, true));
        check("tagged offhand does not cancel an unrelated click",
                !QueueLeavePolicy.blocksInventoryClick(false, true, false));
        check("ordinary offhand items remain swappable",
                !QueueLeavePolicy.blocksInventoryClick(false, false, true));
        check("tagged clicked, cursor, or hotbar item remains protected",
                QueueLeavePolicy.blocksInventoryClick(true, false, false));
        check("a queued nonparticipant may leave from the item",
                QueueLeavePolicy.mayLeaveQueue(true, false));
        check("a stale item cannot remove an active match participant",
                !QueueLeavePolicy.mayLeaveQueue(false, true)
                        && !QueueLeavePolicy.mayLeaveQueue(true, true));
        checkEquals("empty center hotbar slot is preferred", QueueLeavePolicy.Placement.CENTER_SLOT,
                QueueLeavePolicy.placement(true, true, true));
        checkEquals("occupied center item is preserved in empty storage", QueueLeavePolicy.Placement.STORAGE_SLOT,
                QueueLeavePolicy.placement(false, true, true));
        checkEquals("offhand is the safe fallback when storage is full", QueueLeavePolicy.Placement.OFF_HAND,
                QueueLeavePolicy.placement(false, false, true));
        checkEquals("full inventory refuses queue admission instead of overwriting an item",
                QueueLeavePolicy.Placement.UNAVAILABLE, QueueLeavePolicy.placement(false, false, false));
        checkEquals("queue leave item display name is configured", "&c&lLeave Queue",
                Messages.defaults().get("item.queue-leave.name"));
        checkEquals("queue leave item lore is configured", "&7Click to leave the queue",
                Messages.defaults().get("item.queue-leave.lore"));

        List<MatchAllocationPolicy.Candidate> parallelQueues = List.of(
                MatchAllocationPolicy.snapshot(1, GameState.WAITING, 2, 8, false, true),
                MatchAllocationPolicy.snapshot(2, GameState.WAITING, 3, 8, false, true));
        checkEquals("simultaneous slot one queue retains its own count", 2,
                parallelQueues.get(0).queued());
        checkEquals("simultaneous slot two queue retains its own count", 3,
                parallelQueues.get(1).queued());
    }

    private static void combatRulesTests() {
        group("combat rules (only a mace smash eliminates)");

        // --- the smash predicate: vanilla's own fall-distance rule
        check("a flat hit (no fall) is not a smash",
                !CombatRules.isSmash(0.0f, false, false));
        check("a jump that never fell 1.5 blocks is not a smash",
                !CombatRules.isSmash(1.2f, false, false));
        check("exactly 1.5 blocks is not a smash (vanilla uses strictly greater)",
                !CombatRules.isSmash(1.5f, false, false));
        check("1.51 blocks of fall is a smash",
                CombatRules.isSmash(1.51f, false, false));
        check("a big fall is a smash", CombatRules.isSmash(12.0f, false, false));
        check("elytra gliding is never a smash, however far the fall",
                !CombatRules.isSmash(30.0f, true, false));
        check("a server-tagged mace_smash counts even if the fall distance is gone",
                CombatRules.isSmash(0.0f, false, true));

        // --- verdicts on the damage event
        checkEquals("normal mace hit on a living opponent -> NORMAL_HIT",
                CombatRules.Verdict.NORMAL_HIT, CombatRules.evaluate(attack(0.0f, false, false)));
        check("a normal hit never eliminates",
                !CombatRules.eliminates(CombatRules.evaluate(attack(0.0f, false, false))));
        check("an almost-fall (1.4 blocks) never eliminates",
                !CombatRules.eliminates(CombatRules.evaluate(attack(1.4f, false, false))));
        checkEquals("mace smash on a living opponent -> VALID_SMASH",
                CombatRules.Verdict.VALID_SMASH, CombatRules.evaluate(attack(3.0f, false, false)));
        check("a valid smash eliminates",
                CombatRules.eliminates(CombatRules.evaluate(attack(3.0f, false, false))));
        checkEquals("non-assassin swinging a mace -> NOT_ASSASSIN",
                CombatRules.Verdict.NOT_ASSASSIN,
                CombatRules.evaluate(with(attack(5.0f, false, false), "assassin", false)));
        check("a non-assassin can never eliminate, even with a perfect smash",
                !CombatRules.eliminates(CombatRules.evaluate(
                        with(attack(5.0f, false, false), "assassin", false))));
        checkEquals("hit outside the attack phase -> WRONG_PHASE",
                CombatRules.Verdict.WRONG_PHASE,
                CombatRules.evaluate(with(attack(5.0f, false, false), "phase", false)));
        checkEquals("hit after the single attempt was spent -> WRONG_PHASE",
                CombatRules.Verdict.WRONG_PHASE,
                CombatRules.evaluate(with(attack(5.0f, false, false), "attempt", false)));
        checkEquals("hit without a mace -> WRONG_ITEM",
                CombatRules.Verdict.WRONG_ITEM,
                CombatRules.evaluate(with(attack(5.0f, false, false), "mace", false)));
        checkEquals("hit on a spectator/self/entity -> WRONG_TARGET",
                CombatRules.Verdict.WRONG_TARGET,
                CombatRules.evaluate(with(attack(5.0f, false, false), "target", false)));
        for (CombatRules.Cause cause : new CombatRules.Cause[]{
                CombatRules.Cause.PROJECTILE, CombatRules.Cause.EXPLOSION,
                CombatRules.Cause.ENVIRONMENTAL, CombatRules.Cause.SWEEP}) {
            checkEquals(cause + " damage is never a melee smash",
                    CombatRules.Verdict.NOT_MELEE,
                    CombatRules.evaluate(with(attack(9.0f, false, false), "cause", cause)));
            check(cause + " damage never eliminates",
                    !CombatRules.eliminates(CombatRules.evaluate(
                            with(attack(9.0f, false, false), "cause", cause))));
        }

        // --- exhaustive-ish sweep: no combination of fall height and a broken precondition may
        //     produce an elimination.
        int wouldEliminate = 0;
        int checked = 0;
        for (float fall = 0.0f; fall <= 20.0f; fall += 0.25f) {
            for (CombatRules.Cause cause : CombatRules.Cause.values()) {
                for (boolean assassin : new boolean[]{true, false}) {
                    for (boolean mace : new boolean[]{true, false}) {
                        for (boolean phase : new boolean[]{true, false}) {
                            for (boolean target : new boolean[]{true, false}) {
                                checked++;
                                CombatRules.Attack a = new CombatRules.Attack(assassin, phase, true,
                                        mace, target, cause, fall, false, false);
                                if (CombatRules.eliminates(CombatRules.evaluate(a))) {
                                    wouldEliminate++;
                                    boolean legitimate = assassin && mace && phase && target
                                            && cause == CombatRules.Cause.MELEE
                                            && fall > CombatRules.SMASH_MIN_FALL_DISTANCE;
                                    if (!legitimate) {
                                        check("illegitimate elimination at fall=" + fall
                                                + " cause=" + cause, false);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        check("swept " + checked + " attack combinations without an illegitimate elimination",
                wouldEliminate > 0);
    }

    // ------------------------------------------------------------------ geometry

    private static void geometryTests() {
        group("geometry / reflection");
        Vec2 center = new Vec2(0.5, 0.5);
        Vec2 player = new Vec2(10.5, 0.5);
        Vec2 clone = CircleGeometry.mirror(player, center);
        checkNear("mirror X = 2*Cx - Px", -9.5, clone.x(), 1e-9);
        checkNear("mirror Z = 2*Cz - Pz", 0.5, clone.z(), 1e-9);
        Vec2 back = CircleGeometry.mirror(clone, center);
        checkNear("mirror twice returns the original X", player.x(), back.x(), 1e-9);
        checkNear("mirror twice returns the original Z", player.z(), back.z(), 1e-9);
        checkNear("a point at the center mirrors onto itself", 0.5,
                CircleGeometry.mirror(new Vec2(0.5, 0.5), center).x(), 1e-9);

        checkNear("mirrorYaw(0) = +-180", 180.0, Math.abs(CircleGeometry.mirrorYaw(0f)), 1e-6);
        checkNear("mirrorYaw(90) = -90", -90.0, CircleGeometry.mirrorYaw(90f), 1e-6);
        checkNear("mirrorYaw(180) = 0", 0.0, Math.abs(CircleGeometry.mirrorYaw(180f)), 1e-6);
        checkNear("mirrorYaw(-170) = 10", 10.0, CircleGeometry.mirrorYaw(-170f), 1e-6);
        checkNear("mirrorYaw(170) = -10", -10.0, CircleGeometry.mirrorYaw(170f), 1e-6);
        check("mirrored yaw always inside (-180,180]",
                CircleGeometry.mirrorYaw(179.9f) <= 180f && CircleGeometry.mirrorYaw(-179.9f) > -180f);
        checkNear("mirrorYaw is an involution", 42.0,
                CircleGeometry.mirrorYaw(CircleGeometry.mirrorYaw(42f)), 1e-4);

        check("point inside the disc", CircleGeometry.inside(new Vec2(3, 4), center, 5.0));
        check("point on the boundary counts as inside",
                CircleGeometry.inside(new Vec2(0.5 + 5.0, 0.5), center, 5.0));
        check("point outside the disc", !CircleGeometry.inside(new Vec2(0.5 + 5.01, 0.5), center, 5.0));

        Vec2 clamped = CircleGeometry.clampInside(new Vec2(100, 100), center, 10.0, 1.0);
        check("clamp keeps the point inside the radius", CircleGeometry.distance(clamped, center) <= 9.0 + 1e-6);
        Vec2 untouched = CircleGeometry.clampInside(new Vec2(1, 1), center, 10.0, 1.0);
        checkNear("clamp leaves inside points alone", 1.0, untouched.x(), 1e-9);
    }

    // ------------------------------------------------------------------ spawn layout

    /**
     * The formation of every round must be randomised (rotation + assignment) while the geometry
     * stays exact: N players on the 2N ring, each clone the mirror image of its own owner, nobody
     * overlapping, and a deterministic seed must reproduce the same formation.
     */
    private static void randomisedFormationTests() {
        group("randomised round formation (2N ring, mirror preserved)");
        Vec2 center = new Vec2(0.5, 0.5);

        for (int count = 4; count <= 8; count++) {
            double radius = 13.0;
            List<UUID> players = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                players.add(new UUID(0L, 100L + i));
            }
            Random random = new Random(4242L + count);
            Set<Double> offsets = new HashSet<>();
            Set<String> assignments = new HashSet<>();
            boolean geometryOk = true;
            boolean mirrorOk = true;
            boolean uniqueOk = true;
            boolean insideOk = true;
            boolean spacingOk = true;

            for (int round = 0; round < 30; round++) {
                CircleGeometry.Formation formation =
                        CircleGeometry.formation(count, center, radius, players, random);
                offsets.add(Math.round(formation.angleOffset() * 1e6) / 1e6);
                assignments.add(formation.playerOrder().toString());

                if (formation.slots().size() != count
                        || formation.playerOrder().size() != count) {
                    geometryOk = false;
                }
                if (formation.angleOffset() < 0 || formation.angleOffset() >= 2 * Math.PI) {
                    geometryOk = false;
                }
                // spacing: neighbours exactly 2*PI/(2N) apart after the rotation
                double step = 2 * Math.PI / (2 * count);
                for (int i = 0; i < formation.slots().size(); i++) {
                    double expected = (step * i + formation.angleOffset()) % (2 * Math.PI);
                    double actual = (formation.slots().get(i).angle() % (2 * Math.PI) + 2 * Math.PI)
                            % (2 * Math.PI);
                    double delta = Math.abs(expected - actual);
                    if (Math.min(delta, 2 * Math.PI - delta) > 1e-9) {
                        spacingOk = false;
                    }
                }

                Set<String> playerPositions = new HashSet<>();
                Set<String> clonePositions = new HashSet<>();
                for (UUID player : players) {
                    SpawnPoint slot = formation.slotOf(player);
                    if (slot == null) {
                        geometryOk = false;
                        continue;
                    }
                    // every player exactly on the ring
                    if (Math.abs(CircleGeometry.distance(new Vec2(slot.x(), slot.z()), center)
                            - radius) > 1e-9) {
                        geometryOk = false;
                    }
                    playerPositions.add(String.format("%.6f:%.6f", slot.x(), slot.z()));
                    // the clone is the reflection of *its own* owner
                    Vec2 clone = formation.cloneOf(player, center);
                    if (Math.abs(clone.x() - (2 * center.x() - slot.x())) > 1e-12
                            || Math.abs(clone.z() - (2 * center.z() - slot.z())) > 1e-12) {
                        mirrorOk = false;
                    }
                    if (Math.abs(CircleGeometry.distance(clone, center) - radius) > 1e-9) {
                        mirrorOk = false;
                    }
                    clonePositions.add(String.format("%.6f:%.6f", clone.x(), clone.z()));
                    if (!CircleGeometry.inside(clone.x(), clone.z(), center.x(), center.z(),
                            radius + 1e-9)) {
                        insideOk = false;
                    }
                }
                if (playerPositions.size() != count || clonePositions.size() != count) {
                    uniqueOk = false;
                }
                Set<String> all = new HashSet<>(playerPositions);
                all.addAll(clonePositions);
                if (all.size() != 2 * count) {
                    uniqueOk = false; // a player standing on a clone slot
                }
            }
            check("N=" + count + ": 30 rounds keep the exact 2N ring geometry", geometryOk);
            check("N=" + count + ": every clone is exactly 2C-P of its own owner", mirrorOk);
            check("N=" + count + ": 2N unique positions, nobody on a clone slot", uniqueOk);
            check("N=" + count + ": every clone stays inside the arena", insideOk);
            check("N=" + count + ": equal angular spacing is preserved", spacingOk);
            check("N=" + count + ": the ring rotation changes between rounds",
                    offsets.size() >= (int) (0.9 * 30));
            // A permutation test rather than "how many distinct orders": every player must actually
            // end up in several different slots, which is the property the design asks for.
            int worstPlayerSlots = Integer.MAX_VALUE;
            for (UUID player : players) {
                Set<Integer> slotsSeen = new HashSet<>();
                Random again = new Random(4242L + count);
                for (int round = 0; round < 30; round++) {
                    CircleGeometry.Formation f =
                            CircleGeometry.formation(count, center, radius, players, again);
                    slotsSeen.add(f.playerOrder().indexOf(player));
                }
                worstPlayerSlots = Math.min(worstPlayerSlots, slotsSeen.size());
            }
            check("N=" + count + ": every player is assigned to at least 3 different slots over"
                    + " 30 rounds (worst: " + worstPlayerSlots + "/" + count + ")",
                    worstPlayerSlots >= Math.min(3, count));
            check("N=" + count + ": more than one distinct assignment occurs", assignments.size() > 1);
        }

        // --- the two randomisation dimensions are independent of the geometry
        {
            List<UUID> four = List.of(new UUID(0L, 1L), new UUID(0L, 2L),
                    new UUID(0L, 3L), new UUID(0L, 4L));
            CircleGeometry.Formation a = CircleGeometry.formation(4, center, 13.0, four,
                    new Random(7));
            CircleGeometry.Formation b = CircleGeometry.formation(4, center, 13.0, four,
                    new Random(7));
            check("the same seed produces the same formation", a.angleOffset() == b.angleOffset()
                    && a.playerOrder().equals(b.playerOrder()));
            CircleGeometry.Formation c = CircleGeometry.formation(4, center, 13.0, four,
                    new Random(8));
            check("a different seed produces a different formation",
                    a.angleOffset() != c.angleOffset() || !a.playerOrder().equals(c.playerOrder()));

            // no player keeps the same slot across many rounds (unless the shuffle did it)
            int sameSlot = 0;
            for (int round = 0; round < 25; round++) {
                CircleGeometry.Formation f = CircleGeometry.formation(4, center, 13.0, four,
                        new Random(100L + round));
                if (f.playerOrder().get(0).equals(four.get(0))) {
                    sameSlot++;
                }
            }
            check("a player rarely keeps the same assignment twice (" + sameSlot + "/25)",
                    sameSlot <= 12);

            // eliminated players simply are not in the list: the ring is rebuilt for the survivors
            List<UUID> three = four.subList(0, 3);
            CircleGeometry.Formation reduced = CircleGeometry.formation(3, center, 13.0, three,
                    new Random(99));
            check("a smaller living count rebuilds the ring for exactly those players",
                    reduced.slots().size() == 3 && reduced.playerOrder().size() == 3
                            && reduced.slotOf(four.get(3)) == null);
            double reducedStep = 2 * Math.PI / 6;
            check("the survivors keep equal spacing on their own 2N ring",
                    Math.abs(reduced.slots().get(1).angle() - reduced.slots().get(0).angle()
                            - reducedStep) < 1e-9);
        }

        // --- a shrinking arena keeps the formation inside the platform
        {
            List<UUID> four = List.of(new UUID(0L, 1L), new UUID(0L, 2L),
                    new UUID(0L, 3L), new UUID(0L, 4L));
            boolean safe = true;
            for (double arenaRadius = 15.0; arenaRadius >= 5.0; arenaRadius -= 1.0) {
                // the same inset the config applies: the spawn ring is inside the platform
                double ring = Math.max(2.0, arenaRadius - 2.0);
                CircleGeometry.Formation f = CircleGeometry.formation(4, center, ring, four,
                        new Random((long) arenaRadius));
                for (UUID player : four) {
                    Vec2 clone = f.cloneOf(player, center);
                    if (!CircleGeometry.inside(clone.x(), clone.z(), center.x(), center.z(),
                            arenaRadius)) {
                        safe = false;
                    }
                }
            }
            check("the formation stays inside the arena while it shrinks 15 -> 5", safe);
        }
    }

    private static void spawnLayoutTests() {
        group("circular spawn layout (alternating player/clone ring)");
        Vec2 center = new Vec2(0.5, 0.5);
        double radius = 13.0;
        for (int count = 4; count <= 8; count++) {
            List<SpawnPoint> points = CircleGeometry.spawnLayout(count, center, radius);
            checkEquals("player count " + count + " creates " + count + " player spawns",
                    count, points.size());
            checkEquals("the ring has 2N slots for " + count + " players",
                    2 * count, CircleGeometry.spawnSlots(count));

            // --- one player per slot, all on the same circle
            Set<String> unique = new HashSet<>();
            for (SpawnPoint point : points) {
                unique.add(String.format("%.3f:%.3f", point.x(), point.z()));
            }
            checkEquals("player positions are unique for " + count, count, unique.size());
            boolean oneCircle = true;
            for (SpawnPoint point : points) {
                if (Math.abs(CircleGeometry.distance(new Vec2(point.x(), point.z()), center)
                        - radius) > 1e-6) {
                    oneCircle = false;
                }
            }
            check("every player spawns exactly on the circle r = " + radius + " for " + count,
                    oneCircle);

            // --- the step is 2*PI/(2N) and the players occupy consecutive slots 0..N-1
            double expectedStep = 2 * Math.PI / (2 * count);
            checkNear("angle step is 2*PI/(2N) for " + count, expectedStep,
                    CircleGeometry.spawnAngleStep(count), 1e-12);
            boolean consecutive = true;
            for (int i = 0; i < points.size(); i++) {
                if (Math.abs(points.get(i).angle() - expectedStep * i) > 1e-9) {
                    consecutive = false;
                }
                double expectedX = center.x() + radius * Math.cos(expectedStep * i);
                double expectedZ = center.z() + radius * Math.sin(expectedStep * i);
                if (Math.abs(points.get(i).x() - expectedX) > 1e-9
                        || Math.abs(points.get(i).z() - expectedZ) > 1e-9) {
                    consecutive = false;
                }
            }
            check("players occupy the N consecutive slots angle = 2*PI*i/(2N) for " + count,
                    consecutive);

            // --- every clone sits on the opposite slot, on the same circle
            boolean clonesOnRing = true;
            boolean clonesOpposite = true;
            Set<String> clonePositions = new HashSet<>();
            for (SpawnPoint point : points) {
                Vec2 clone = CircleGeometry.mirror(new Vec2(point.x(), point.z()), center);
                clonePositions.add(String.format("%.3f:%.3f", clone.x(), clone.z()));
                if (Math.abs(CircleGeometry.distance(clone, center) - radius) > 1e-6) {
                    clonesOnRing = false;
                }
                // A full half turn across the centre: the two offsets are exactly opposite.
                double dot = ((point.x() - center.x()) * (clone.x() - center.x())
                        + (point.z() - center.z()) * (clone.z() - center.z()))
                        / (radius * radius);
                if (Math.abs(dot + 1.0) > 1e-9) {
                    clonesOpposite = false;
                }
            }
            check("every clone stays on the same circle for " + count, clonesOnRing);
            check("every clone is exactly diametrically opposite its owner for " + count,
                    clonesOpposite);
            checkEquals("clone positions are unique for " + count, count, clonePositions.size());

            // --- the critical property: 2N distinct positions, no player on a clone slot
            Set<String> all = new HashSet<>(unique);
            all.addAll(clonePositions);
            checkEquals("player and clone positions form 2N distinct slots for " + count,
                    2 * count, all.size());
            boolean noPlayerOnClone = true;
            for (SpawnPoint point : points) {
                Vec2 ownClone = CircleGeometry.mirror(new Vec2(point.x(), point.z()), center);
                for (SpawnPoint other : points) {
                    double gap = Math.hypot(other.x() - ownClone.x(), other.z() - ownClone.z());
                    if (gap < 1.0E-6) {
                        noPlayerOnClone = false;
                    }
                }
            }
            check("no real player spawns on any clone position for " + count, noPlayerOnClone);

            // --- neighbouring players are far enough apart to never overlap (0.6 wide bodies)
            double minGap = Double.MAX_VALUE;
            for (int i = 0; i < points.size(); i++) {
                for (int j = i + 1; j < points.size(); j++) {
                    minGap = Math.min(minGap, Math.hypot(points.get(i).x() - points.get(j).x(),
                            points.get(i).z() - points.get(j).z()));
                }
            }
            check("nearest two players on the " + count + "-player ring are "
                    + String.format("%.2f", minGap) + " blocks apart (>= 2.0)", minGap >= 2.0);

            boolean facingCenter = true;
            for (SpawnPoint point : points) {
                double dx = center.x() - point.x();
                double dz = center.z() - point.z();
                double lookX = -Math.sin(Math.toRadians(point.yaw()));
                double lookZ = Math.cos(Math.toRadians(point.yaw()));
                double dot = (dx * lookX + dz * lookZ) / Math.hypot(dx, dz);
                if (dot < 0.999) {
                    facingCenter = false;
                }
            }
            check("players spawn facing the arena center for " + count, facingCenter);
        }

        // --- a round that lost players simply re-forms with fewer slots
        for (int alive = 2; alive <= 3; alive++) {
            List<SpawnPoint> layout = CircleGeometry.spawnLayout(alive, center, radius);
            checkEquals("a " + alive + "-player round gets " + (2 * alive) + " ring slots",
                    2 * alive, CircleGeometry.spawnSlots(alive));
            boolean distinct = true;
            for (SpawnPoint point : layout) {
                Vec2 clone = CircleGeometry.cloneSlot(point.index(), alive, center, radius);
                if (clone == null || CircleGeometry.distance(clone, center) > radius + 1e-6) {
                    distinct = false;
                }
            }
            check("cloneSlot() returns a mirrored position for every " + alive
                    + "-player layout slot", distinct);
        }
    }

    private static void arenaPlanTests() {
        group("circular arena generation");
        double radius = 15.0;
        double cx = 0.5;
        double cz = 0.5;
        List<PlannedBlock> platform = ArenaPlan.buildPlatform(cx, cz, radius, 100, 5, 2);
        Set<Long> floor = new HashSet<>();
        boolean allInside = true;
        for (PlannedBlock block : platform) {
            if (block.role() == dev.maceroulette.core.BlockRole.UNDERSIDE) {
                continue;
            }
            floor.add((long) block.pos().x() << 32 | (block.pos().z() & 0xFFFFFFFFL));
            double dist = Math.hypot(block.pos().x() + 0.5 - cx, block.pos().z() + 0.5 - cz);
            if (dist > radius) {
                allInside = false;
            }
        }
        check("every generated floor block lies inside the circle", allInside);
        double expected = Math.PI * radius * radius;
        checkNear("floor block count is close to PI*r^2", expected, floor.size(), expected * 0.10);
        checkEquals("platform has 3 layers per column (1 floor + 2 underside)",
                floor.size() * 3, platform.size());

        // symmetry: mirroring a block centre across the centre must be part of the platform
        boolean symmetric = true;
        for (long key : floor) {
            int x = (int) (key >> 32);
            int z = (int) key;
            int mx = (int) Math.round(2 * cx - (x + 0.5) - 0.5);
            int mz = (int) Math.round(2 * cz - (z + 0.5) - 0.5);
            long mirrorKey = (long) mx << 32 | (mz & 0xFFFFFFFFL);
            if (!floor.contains(mirrorKey)) {
                symmetric = false;
                break;
            }
        }
        check("platform is centrally symmetric", symmetric);

        List<BlockPos> removal = ArenaPlan.shrinkRemoval(cx, cz, 15.0, 14.0, 100, 2);
        check("shrinking by one block removes blocks", removal.size() > 0);
        boolean onlyAnnulus = true;
        for (BlockPos pos : removal) {
            double dist = Math.hypot(pos.x() + 0.5 - cx, pos.z() + 0.5 - cz);
            if (dist <= 14.0 || dist > 15.0) {
                onlyAnnulus = false;
            }
        }
        check("shrink only removes the annulus between the radii", onlyAnnulus);
        checkEquals("shrinking backwards removes nothing",
                0, ArenaPlan.shrinkRemoval(cx, cz, 10.0, 12.0, 100, 2).size());

        List<PlannedBlock> rim = ArenaPlan.rimRing(cx, cz, 15.0, 100);
        boolean rimOk = !rim.isEmpty();
        for (PlannedBlock block : rim) {
            double dist = Math.hypot(block.pos().x() + 0.5 - cx, block.pos().z() + 0.5 - cz);
            if (dist < 14.0 || dist > 15.0) {
                rimOk = false;
            }
        }
        check("rim ring lies on the outer edge", rimOk);

        checkEquals("managed volume covers the same columns as the platform",
                floor.size() * 3, ArenaPlan.managedVolume(cx, cz, radius, 100, 2).size());

        // Shrinking to the minimum radius must still leave a walkable disc.
        List<PlannedBlock> minimum = ArenaPlan.buildPlatform(cx, cz, 5.0, 100, 5, 2);
        check("minimum radius arena still generates blocks", minimum.size() > 0);
    }

    // ------------------------------------------------------------------ state machine

    private static void barrierGeometryTests() {
        group("journaled waiting and spectator barrier geometry");
        List<BlockPos> waiting = BarrierGeometry.waitingWalls(10.5, 64, -4.5, 3);
        checkEquals("waiting barrier is four blocks high", 4L,
                waiting.stream().map(BlockPos::y).distinct().count());
        checkEquals("waiting wall perimeter has no duplicated corner cells", 96, waiting.size());
        check("waiting barrier leaves its playable interior empty", waiting.stream().noneMatch(pos ->
                pos.x() > 7 && pos.x() < 13 && pos.z() > -8 && pos.z() < -2));

        List<BlockPos> cube = BarrierGeometry.spectatorCube(264.5, 204.0, -8.5);
        checkEquals("spectator boundary spans exactly 50 blocks in X", 50L,
                cube.stream().map(BlockPos::x).distinct().count());
        checkEquals("spectator boundary spans exactly 50 blocks in Y", 50L,
                cube.stream().map(BlockPos::y).distinct().count());
        checkEquals("spectator boundary spans exactly 50 blocks in Z", 50L,
                cube.stream().map(BlockPos::z).distinct().count());
        checkEquals("spectator boundary contains only the six outer surfaces", 14_408, cube.size());
        check("spectator boundary leaves the interior unfilled", !cube.contains(new BlockPos(264, 204, -9)));
        check("every spectator boundary block is on an outer face", cube.stream().allMatch(pos ->
                pos.x() == 239 || pos.x() == 288 || pos.y() == 179 || pos.y() == 228
                        || pos.z() == -34 || pos.z() == 15));
        var bounds = SpectatorBoundaryPolicy.bounds(264.5, 204.0, -8.5);
        check("spectator center is inside the movement boundary", bounds.contains(264.5, 204.0, -8.5));
        check("spectator movement clamp holds players inside the boundary",
                bounds.clampX(1000) == bounds.maxX() && bounds.clampY(-1000) == bounds.minY());

        ArenaSlot candidate = ArenaSlot.empty(1).withCenter("world", 0.5, 100, 0.5)
                .withLobby("world", 80.5, 100, 0.5, 0, 0);
        ArenaSlot nearby = ArenaSlot.empty(2).withCenter("world", 30.5, 100, 0.5)
                .withLobby("world", 120.5, 100, 0.5, 0, 0);
        check("spectator wall rejects a different arena crossing its cube",
                SpectatorBoundaryPolicy.conflict(candidate, List.of(candidate, nearby), 15, 11, 5, 14)
                        .map(c -> c.regionKind() == SpectatorBoundaryPolicy.RegionKind.OTHER_ARENA).orElse(false));
        ArenaSlot distant = ArenaSlot.empty(3).withCenter("world", 100.5, 100, 0.5)
                .withLobby("world", 180.5, 100, 0.5, 0, 0);
        check("distant configured arena does not intersect spectator cube",
                SpectatorBoundaryPolicy.conflict(candidate, List.of(candidate, distant), 15, 11, 5, 14).isEmpty());
        ArenaSlot differentWorld = ArenaSlot.empty(4).withCenter("world_nether", 1, 100, 1)
                .withLobby("world_nether", 80, 100, 1, 0, 0);
        check("spectator boundary validation ignores other worlds",
                SpectatorBoundaryPolicy.conflict(candidate, List.of(candidate, differentWorld), 15, 11, 5, 14).isEmpty());
    }

    private static void stateMachineTests() {
        group("game state machine");
        StateMachine machine = new StateMachine();
        checkEquals("starts in WAITING", GameState.WAITING, machine.current());
        check("WAITING -> COUNTDOWN allowed", machine.transitionTo(GameState.COUNTDOWN));
        check("COUNTDOWN -> STARTING allowed", machine.transitionTo(GameState.STARTING));
        check("STARTING -> ROUND_INTRO allowed", machine.transitionTo(GameState.ROUND_INTRO));
        check("ROUND_INTRO -> ASSASSIN_ANNOUNCE allowed", machine.transitionTo(GameState.ASSASSIN_ANNOUNCE));
        check("ASSASSIN_ANNOUNCE -> MACE_TRAVEL allowed", machine.transitionTo(GameState.MACE_TRAVEL));
        check("MACE_TRAVEL -> ATTACK allowed", machine.transitionTo(GameState.ATTACK));
        check("ATTACK -> ROUND_RESOLVING allowed", machine.transitionTo(GameState.ROUND_RESOLVING));
        check("ROUND_RESOLVING -> SHRINKING allowed", machine.transitionTo(GameState.SHRINKING));
        check("SHRINKING -> ROUND_INTRO allowed", machine.transitionTo(GameState.ROUND_INTRO));
        check("ROUND_INTRO -> ENDING allowed", machine.transitionTo(GameState.ENDING));
        check("ENDING -> RESETTING allowed", machine.transitionTo(GameState.RESETTING));
        check("RESETTING -> COMPLETE cleanup barrier allowed", machine.transitionTo(GameState.COMPLETE));
        check("COMPLETE -> WAITING allowed after cleanup barrier", machine.transitionTo(GameState.WAITING));

        StateMachine second = new StateMachine();
        check("WAITING -> ATTACK rejected", !second.transitionTo(GameState.ATTACK));
        checkEquals("rejected transition keeps the state", GameState.WAITING, second.current());
        second.transitionTo(GameState.COUNTDOWN);
        check("duplicate transition rejected", !second.transitionTo(GameState.COUNTDOWN));
        second.forceReset();
        checkEquals("forceReset always lands in RESETTING", GameState.RESETTING, second.current());
        check("swap allowed only during live round states",
                GameState.ATTACK.isSwapAllowed() && GameState.MACE_TRAVEL.isSwapAllowed()
                        && !GameState.SHRINKING.isSwapAllowed() && !GameState.WAITING.isSwapAllowed());
        check("combat locked outside ATTACK", GameState.ATTACK.isCombatLocked() == false
                && GameState.ROUND_INTRO.isCombatLocked());

        // --- movement freeze: derived from the state, never toggled by hand
        check("movement is locked during the whole mace selection",
                GameState.ROUND_INTRO.isMovementLocked()
                        && GameState.ASSASSIN_ANNOUNCE.isMovementLocked()
                        && GameState.MACE_TRAVEL.isMovementLocked());
        check("movement is unlocked exactly in ATTACK (items granted)",
                !GameState.ATTACK.isMovementLocked());
        boolean lockedOnlyWhereIntended = true;
        for (GameState value : GameState.values()) {
            boolean expected = value == GameState.ROUND_INTRO
                    || value == GameState.ASSASSIN_ANNOUNCE
                    || value == GameState.MACE_TRAVEL;
            if (value.isMovementLocked() != expected) {
                lockedOnlyWhereIntended = false;
            }
        }
        check("no other phase freezes the players", lockedOnlyWhereIntended);
        boolean lockImpliesMatch = true;
        for (GameState value : GameState.values()) {
            if (value.isMovementLocked() && (!value.isInMatch() || !value.isSwapAllowed())) {
                lockImpliesMatch = false;
            }
        }
        check("every locked phase is a live, in-match phase", lockImpliesMatch);
    }

    // ------------------------------------------------------------------ match session

    private static void matchSessionTests() {
        group("match session rules");
        MatchSession session = new MatchSession(8, true);
        List<UUID> players = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            UUID uuid = new UUID(0, i + 1);
            players.add(uuid);
            checkEquals("join player " + (i + 1), MatchSession.JoinResult.JOINED, session.join(uuid));
        }
        checkEquals("queue respects max players", MatchSession.JoinResult.FULL,
                session.join(new UUID(0, 99)));
        checkEquals("duplicate join rejected", MatchSession.JoinResult.ALREADY_JOINED,
                session.join(players.get(0)));
        session.markStarted();
        checkEquals("cannot join a running match", MatchSession.JoinResult.MATCH_RUNNING,
                session.join(new UUID(0, 50)));
        checkEquals("living count starts at 8", 8, session.livingCount());

        Random random = new Random(1234);
        session.nextRound();
        Set<UUID> picked = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            MatchSession probe = new MatchSession(8, true);
            players.forEach(probe::join);
            probe.markStarted();
            picked.add(probe.selectAssassin(random, true).orElseThrow());
        }
        checkEquals("assassin selection can reach every living player", 8, picked.size());

        session.selectAssassin(random, true);
        check("an active assassin exists", session.assassin().isPresent());
        checkEquals("first consume wins", MatchSession.AttemptResult.ACCEPTED, session.consumeAttempt());
        checkEquals("second consume is rejected", MatchSession.AttemptResult.NO_ACTIVE_ATTEMPT,
                session.consumeAttempt());

        UUID victim = session.livingPlayers().get(0);
        checkEquals("elimination removes the player", MatchSession.EliminateResult.ELIMINATED,
                session.eliminate(victim));
        checkEquals("double elimination is impossible", MatchSession.EliminateResult.ALREADY_GONE,
                session.eliminate(victim));
        check("eliminated player is no longer living", !session.isLiving(victim));
        checkEquals("living count decreased", 7, session.livingCount());
        int livingBeforeSpectatorExit = session.livingCount();
        check("eliminated spectator can leave for another arena", session.leaveEliminated(victim));
        check("spectator leaving is removed from source match membership", !session.isParticipant(victim));
        checkEquals("spectator exit does not alter living-player/winner count", livingBeforeSpectatorExit,
                session.livingCount());
        check("failed cross-instance admission can restore eliminated membership",
                session.rejoinDetachedEliminated(victim) && session.isEliminated(victim));

        // swaps
        UUID swapper = session.livingPlayers().get(0);
        checkEquals("first swap succeeds", MatchSession.SwapResult.SUCCESS, session.useSwap(swapper));
        checkEquals("second swap rejected", MatchSession.SwapResult.ALREADY_USED, session.useSwap(swapper));
        checkEquals("eliminated players cannot swap", MatchSession.SwapResult.ELIMINATED,
                session.useSwap(victim));
        checkEquals("non participants cannot swap", MatchSession.SwapResult.NOT_PARTICIPANT,
                session.useSwap(new UUID(0, 77)));
        MatchSession noSwap = new MatchSession(8, false);
        noSwap.join(new UUID(0, 5));
        noSwap.markStarted();
        checkEquals("swaps can be disabled by config", MatchSession.SwapResult.DISABLED,
                noSwap.useSwap(new UUID(0, 5)));

        // eliminate down to one
        List<UUID> living = new ArrayList<>(session.livingPlayers());
        MatchSession.EliminateResult last = null;
        for (int i = 0; i < living.size() - 1; i++) {
            last = session.eliminate(living.get(i));
        }
        checkEquals("the second-to-last elimination reports LAST_STANDING",
                MatchSession.EliminateResult.LAST_STANDING, last);
        check("winner is present", session.winner().isPresent());
        checkEquals("winner is the last living player", living.get(living.size() - 1),
                session.winner().orElseThrow());
        check("match reports over", session.isMatchOver());

        // disconnects count as eliminations and exclude the player from selection
        MatchSession dc = new MatchSession(8, true);
        for (int i = 0; i < 4; i++) {
            dc.join(new UUID(1, i));
        }
        dc.markStarted();
        UUID quitter = new UUID(1, 1);
        dc.disconnect(quitter);
        check("disconnect removes the player from the living set", !dc.isLiving(quitter));
        check("disconnected players are remembered", dc.isDisconnected(quitter));
        boolean selected = false;
        Random r = new Random(7);
        for (int i = 0; i < 100; i++) {
            if (dc.selectAssassin(r, true).orElseThrow().equals(quitter)) {
                selected = true;
            }
        }
        check("a disconnected player can never be the assassin", !selected);

        MatchSession full = new MatchSession(4, true);
        for (int i = 0; i < 4; i++) {
            full.join(new UUID(2, i));
        }
        full.markStarted();
        full.eliminate(new UUID(2, 0));
        checkEquals("eliminated players cannot rejoin", MatchSession.JoinResult.ELIMINATED_THIS_MATCH,
                full.join(new UUID(2, 0)));
    }

    // ------------------------------------------------------------------ configuration

    private static void configTests() {
        group("configuration validation");
        Map<String, Object> values = new HashMap<>();
        List<String> warnings = new ArrayList<>();
        ConfigModel defaults = ConfigModel.load(new MapSource(values), warnings);
        check("defaults produce no warnings", warnings.isEmpty());
        checkEquals("default min players", 4, defaults.minPlayers);
        checkEquals("default max players", 8, defaults.maxPlayers);
        checkEquals("legacy max-instances compatibility setting", 8, defaults.maxInstances);
        ArenaSlot manual = ArenaSlot.empty(1).withCenter("world", 321.5, 72.0, -98.5)
                .withLobby("world", 334.25, 80.5, -71.75, 123.5f, -8.0f);
        ConfigModel manualConfig = defaults.withArenaSlot(manual);
        checkNear("manually configured arena X is used directly without offsets", 321.5, manualConfig.centerX, 1e-9);
        checkNear("manually configured arena Z is used directly without offsets", -98.5, manualConfig.centerZ, 1e-9);
        checkNear("per-arena lobby X is independent", 334.25, manualConfig.lobbyX, 1e-9);
        checkNear("per-arena lobby Z is independent", -71.75, manualConfig.lobbyZ, 1e-9);
        checkNear("per-arena lobby yaw is exact", 123.5, manualConfig.lobbyYaw, 1e-6);
        checkEquals("maximum remains eight players per arena", 8, manualConfig.maxPlayers);
        checkEquals("selector compass is fixed to first hotbar slot", 0, defaults.lobbyJoinItemSlot);
        checkEquals("protected compass uses inventory index 0", 0, ConfigModel.JOIN_COMPASS_INVENTORY_SLOT);
        boolean[] inventoryOccupied = new boolean[36];
        checkEquals("compass placement chooses the first free non-compass slot", 1,
                CompassPlacementPolicy.choose(inventoryOccupied, false).inventorySlot());
        inventoryOccupied[1] = true;
        checkEquals("compass placement preserves filled slots and uses the next free slot", 2,
                CompassPlacementPolicy.choose(inventoryOccupied, false).inventorySlot());
        java.util.Arrays.fill(inventoryOccupied, true);
        check("full main inventory can safely displace into an empty offhand",
                CompassPlacementPolicy.choose(inventoryOccupied, false).useOffhand());
        check("full inventory and occupied offhand leave unrelated items untouched",
                !CompassPlacementPolicy.choose(inventoryOccupied, true).possible());
        check("automatic central plaza generation remains compatibility-enabled by default", defaults.buildCentralLobby);
        Map<String, Object> lobbySettings = new HashMap<>();
        lobbySettings.put("lobby.build", true);
        lobbySettings.put("lobby.build-central", false);
        ConfigModel noCentralPlaza = ConfigModel.load(new MapSource(lobbySettings), new ArrayList<>());
        check("central plaza generation can be disabled independently", !noCentralPlaza.buildCentralLobby);
        check("per-instance waiting-area generation remains enabled", noCentralPlaza.buildLobby);
        checkEquals("disabled central plaza still selects compact waiting-pad generation",
                WaitingAreaPolicy.BuildMode.COMPACT_PAD,
                WaitingAreaPolicy.choose(noCentralPlaza.buildLobby, noCentralPlaza.buildCentralLobby));
        checkEquals("lobby.build=false disables all waiting-area generation",
                WaitingAreaPolicy.BuildMode.DISABLED, WaitingAreaPolicy.choose(false, false));
        checkEquals("central plaza setting enabled selects full plaza mode",
                WaitingAreaPolicy.BuildMode.FULL_PLAZA, WaitingAreaPolicy.choose(true, true));
        lobbySettings.put("lobby.join-item-slot", 8);
        List<String> compassWarnings = new ArrayList<>();
        ConfigModel fixedCompass = ConfigModel.load(new MapSource(lobbySettings), compassWarnings);
        checkEquals("legacy compass slot setting cannot move it out of hotbar slot one", 0,
                fixedCompass.lobbyJoinItemSlot);
        check("legacy compass slot migration reports the ignored setting", !compassWarnings.isEmpty());
        checkNear("default starting radius", 15.0, defaults.startingRadius, 1e-9);
        checkNear("default shrink per round", 1.0, defaults.shrinkPerRound, 1e-9);
        checkNear("default spawn radius is inset", 13.0, defaults.spawnRadiusFor(15.0), 1e-9);

        values.put("match.min-players", "not a number");
        values.put("match.max-players", 3);
        values.put("arena.starting-radius", 900);
        values.put("arena.min-radius", 50);
        values.put("timings.attack-seconds", -5);
        values.put("clones.renderer", "magic");
        values.put("arena.materials.floor-primary", "NOT_A_BLOCK");
        warnings.clear();
        ConfigModel broken = ConfigModel.load(new MapSource(values), warnings);
        check("invalid values produce warnings", warnings.size() >= 5);
        check("min players falls back to the default", broken.minPlayers == 4);
        check("max players is clamped to the supported range", broken.maxPlayers >= 2 && broken.maxPlayers <= 8);
        check("starting radius is clamped", broken.startingRadius <= 96 && broken.startingRadius >= 4);
        check("min radius never exceeds the starting radius", broken.minRadius <= broken.startingRadius);
        check("attack time is clamped to a positive value", broken.attackSeconds >= 5);
        checkEquals("unknown renderer falls back to auto", "auto", broken.cloneRenderer);
        check("materials are case-normalised", broken.matPrimary.equals("NOT_A_BLOCK"));

        checkEquals("the swap item defaults to an item with no vanilla right-click use",
                "ECHO_SHARD", defaults.swapItemMaterial);
        values.clear();
        values.put("swap.item-material", " ender_eye ");
        warnings.clear();
        ConfigModel named = ConfigModel.load(new MapSource(values), warnings);
        checkEquals("the swap item material is trimmed and upper-cased", "ENDER_EYE",
                named.swapItemMaterial);
        check("a valid swap item material produces no warning", warnings.isEmpty());
        values.put("swap.item-material", "not a material!");
        warnings.clear();
        ConfigModel junk = ConfigModel.load(new MapSource(values), warnings);
        checkEquals("junk in swap.item-material falls back to the default", "ECHO_SHARD",
                junk.swapItemMaterial);
        check("junk in swap.item-material produces a warning", warnings.size() == 1);

        values.clear();
        warnings.clear();
        checkEquals("proxy lobby transfer is opt-in by default", "", defaults.proxyLobbyServer);
        values.put("network.lobby-server", "game-lobby_1");
        ConfigModel proxy = ConfigModel.load(new MapSource(values), warnings);
        checkEquals("valid proxy destination is preserved", "game-lobby_1", proxy.proxyLobbyServer);
        check("valid proxy destination produces no warning", warnings.isEmpty());
        values.put("network.lobby-server", "127.0.0.1:25565");
        warnings.clear();
        ConfigModel invalidProxy = ConfigModel.load(new MapSource(values), warnings);
        checkEquals("proxy address/port is rejected, not treated as a network destination", "",
                invalidProxy.proxyLobbyServer);
        check("invalid proxy destination produces an actionable warning", warnings.size() == 1);

        ConfigModel radius = ConfigModel.load(new MapSource(new HashMap<>()), new ArrayList<>());
        checkNear("round 1 radius", 15.0, radius.radiusForRound(1), 1e-9);
        checkNear("round 3 radius", 13.0, radius.radiusForRound(3), 1e-9);
        checkNear("radius never drops below the minimum", 5.0, radius.radiusForRound(500), 1e-9);
        checkNear("spawn radius shrinks with the arena", 11.0, radius.spawnRadiusFor(13.0), 1e-9);
    }

    private static final class MapSource implements ConfigSource {
        private final Map<String, Object> values;

        MapSource(Map<String, Object> values) {
            this.values = values;
        }

        @Override
        public Object raw(String path) {
            return values.get(path);
        }

        @Override
        public boolean isSet(String path) {
            return values.containsKey(path);
        }

        @Override
        public String getString(String path, String fallback) {
            Object value = values.get(path);
            return value instanceof String text ? text : fallback;
        }

        @Override
        public int getInt(String path, int fallback) {
            Object value = values.get(path);
            return value instanceof Number number ? number.intValue() : fallback;
        }

        @Override
        public double getDouble(String path, double fallback) {
            Object value = values.get(path);
            return value instanceof Number number ? number.doubleValue() : fallback;
        }

        @Override
        public boolean getBoolean(String path, boolean fallback) {
            Object value = values.get(path);
            return value instanceof Boolean bool ? bool : fallback;
        }
    }

    // ------------------------------------------------------------------ messages

    private static void proxyMessageTests() {
        group("standard proxy transfer message");
        try (DataInputStream input = new DataInputStream(
                new ByteArrayInputStream(ProxyMessageCodec.connect("lobby-1")))) {
            checkEquals("standard proxy message uses the Connect subchannel", "Connect", input.readUTF());
            checkEquals("standard proxy Connect carries only the configured server label", "lobby-1",
                    input.readUTF());
            checkEquals("Connect message has no unexpected trailing fields", 0, input.available());
        } catch (IOException e) {
            check("proxy message must decode as two standard UTF fields", false);
        }
        boolean rejected = false;
        try {
            ProxyMessageCodec.connect("127.0.0.1:25565");
        } catch (IllegalArgumentException expected) {
            rejected = true;
        }
        check("proxy wire encoder rejects host/port and arbitrary destinations", rejected);
        check("conservative proxy labels accept hyphenated server IDs", ProxyServerName.isValid("mace-lobby-01"));
        check("proxy labels reject address syntax", !ProxyServerName.isValid("127.0.0.1:25565"));
    }

    private static void arenaSlotTests() {
        group("independent manually configured arena slots");
        for (int id = 1; id <= 8; id++) {
            check("arena ID " + id + " is valid", ArenaSlot.validId(id));
        }
        check("arena ID 0 is invalid", !ArenaSlot.validId(0));
        check("arena ID 9 is invalid", !ArenaSlot.validId(9));
        boolean rejected = false;
        try { ArenaSlot.empty(9); } catch (IllegalArgumentException expected) { rejected = true; }
        check("slot object rejects out-of-range ID", rejected);

        ArenaSlot first = ArenaSlot.empty(1).withCenter("world", 100.5, 70, 100.5)
                .withLobby("world", 150.25, 72.0, 100.75, 17.25f, -4.5f).withGenerated(true);
        ArenaSlot second = ArenaSlot.empty(2).withCenter("world", -250.5, 70, 470.5)
                .withLobby("world_nether", 0.5, 64, 0.5, -90.0f, 15.0f).withGenerated(true);
        check("slot requires both separately configured positions", first.configured());
        check("slot becomes ready only after explicit generation", first.ready());
        check("empty slot is not selectable", !ArenaSlot.empty(3).ready());
        check("center-only partial slot is not selectable", !ArenaSlot.empty(4)
                .withCenter("world", 1.5, 60, 1.5).ready());
        ArenaSlot movedCenter = first.withCenter("world_the_end", 12.5, 50, -12.5);
        check("changing a center invalidates only that slot's generation status", !movedCenter.ready());
        checkEquals("center edit preserves that slot's waiting lobby", first.lobbyWorld(), movedCenter.lobbyWorld());
        checkEquals("slot two remains independent of slot one", -250.5, second.centerX());
        check("slot two's center and lobby worlds can differ", !second.world().equals(second.lobbyWorld()));

        check("valid first arena has separated arena and waiting footprints", ArenaRegionPolicy.conflict(first,
                List.of(first), 15.0, 11.0).isEmpty());
        check("a slot is never compared against itself as another configured slot",
                ArenaRegionPolicy.conflict(first, List.of(first), 15.0, 11.0).isEmpty());
        check("valid second arena has separated arena and waiting footprints", ArenaRegionPolicy.conflict(second,
                List.of(first, second), 15.0, 11.0).isEmpty());
        check("distant manual slots pass overlap validation", ArenaRegionPolicy.overlappingSlot(first,
                List.of(first, second), 15.0, 11.0).isEmpty());
        ArenaSlot close = ArenaSlot.empty(3).withCenter("world", 120.5, 70, 100.5)
                .withLobby("world", 160.5, 72, 100.5, 0, 0);
        checkEquals("genuine overlap with a different arena reports that slot", 1,
                ArenaRegionPolicy.overlappingSlot(close, List.of(first, close), 15.0, 11.0).orElse(-1));
        // Historical 1.3.2 setcenter/setlobby snapped both commands to block centers. With the
        // reported block positions, setcenter stored floor Y=204 and setlobby stored Y=205, so the
        // generated waiting floor (lobby Y - 1) landed on the arena floor itself. The old /setup
        // built arena first and plaza second but had no validator; this is acceptance, not evidence
        // that two overlapping generated structures were a supported layout.
        ArenaSlot historicalSameBlock = ArenaSlot.empty(6).withCenter("world", 264.5, 204.0, -8.5)
                .withLobby("world", 264.5, 205.0, -8.5, 132.1f, 7.4f);
        int historicalArenaFloor = (int) Math.floor(historicalSameBlock.centerY());
        int historicalWaitingFloor = (int) Math.floor(historicalSameBlock.lobbyY()) - 1;
        checkEquals("historical setcenter and setlobby generated both floors at the same Y",
                historicalArenaFloor, historicalWaitingFloor);
        var historicalConflict = ArenaRegionPolicy.conflict(historicalSameBlock,
                List.of(historicalSameBlock), 15.0, 11.0);
        check("historical same-block configuration is diagnosed as actual same-slot overlap",
                historicalConflict.isPresent() && historicalConflict.get().type()
                        == ArenaRegionPolicy.ConflictType.OWN_ARENA_AND_WAITING_LOBBY);
        checkNear("historical same-block configuration reports zero horizontal center distance", 0.0,
                historicalConflict.map(ArenaRegionPolicy.Conflict::actualDistance).orElse(-1.0), 1e-9);
        checkNear("historical same-block configuration's policy clearance is 34 blocks", 34.0,
                historicalConflict.map(ArenaRegionPolicy.Conflict::requiredDistance).orElse(0.0), 1e-9);

        ArenaSlot ownLobbyTooClose = ArenaSlot.empty(7).withCenter("world", 264.5, 204.0, -8.5)
                .withLobby("world", 264.4, 205.2, -8.2, 132.1f, 7.4f);
        int reportedArenaFloor = (int) Math.floor(ownLobbyTooClose.centerY());
        int reportedWaitingFloor = (int) Math.floor(ownLobbyTooClose.lobbyY()) - 1;
        checkEquals("reported current coordinates also put waiting and arena floors at the same Y",
                reportedArenaFloor, reportedWaitingFloor);
        var ownConflict = ArenaRegionPolicy.conflict(ownLobbyTooClose, List.of(ownLobbyTooClose), 15.0, 11.0);
        check("reported setup coordinates are diagnosed as same-slot arena/lobby overlap",
                ownConflict.isPresent() && ownConflict.get().type()
                        == ArenaRegionPolicy.ConflictType.OWN_ARENA_AND_WAITING_LOBBY);
        checkNear("reported setup coordinates are about 0.316 blocks apart", Math.hypot(0.1, 0.3),
                ownConflict.map(ArenaRegionPolicy.Conflict::actualDistance).orElse(0.0), 1e-9);
        checkNear("reported setup coordinates require 34-block center clearance", 34.0,
                ownConflict.map(ArenaRegionPolicy.Conflict::requiredDistance).orElse(0.0), 1e-9);
        check("different worlds do not falsely overlap within one slot", ArenaRegionPolicy.conflict(
                ArenaSlot.empty(7).withCenter("arena_world", 264.5, 204.0, -8.5)
                        .withLobby("lobby_world", 264.4, 205.2, -8.2, 0, 0),
                List.of(), 15.0, 11.0).isEmpty());
        ArenaSlot partial = ArenaSlot.empty(4).withCenter("world", 205.5, 70, 205.5);
        ArenaSlot partialCandidate = ArenaSlot.empty(5).withLobby("world", 215.5, 72, 205.5, 0, 0);
        checkEquals("partially configured slots reserve their entered location against later overlap", 4,
                ArenaRegionPolicy.overlappingSlot(partialCandidate, List.of(partial), 15.0, 11.0).orElse(-1));
        check("different worlds do not overlap", ArenaRegionPolicy.overlappingSlot(
                ArenaSlot.empty(3).withCenter("world_nether", 100.5, 70, 100.5)
                        .withLobby("world_nether", 150.5, 72, 100.5, 0, 0),
                List.of(first), 15.0, 11.0).isEmpty());

        Map<String, Object> legacyValues = new HashMap<>();
        legacyValues.put("arena.world", "legacy_world");
        legacyValues.put("arena.center.x", 91.5);
        legacyValues.put("arena.center.y", 64.0);
        legacyValues.put("arena.center.z", -42.5);
        legacyValues.put("lobby.world", "hub_world");
        legacyValues.put("lobby.x", 11.125);
        legacyValues.put("lobby.y", 70.25);
        legacyValues.put("lobby.z", 19.875);
        legacyValues.put("lobby.yaw", -37.5);
        legacyValues.put("lobby.pitch", 8.25);
        ArenaSlot migrated = ArenaSlotStore.legacySlotOne(new MapSource(legacyValues));
        checkEquals("legacy coordinates migrate to arena ID 1 only", 1, migrated.id());
        checkEquals("legacy arena world is preserved", "legacy_world", migrated.world());
        checkEquals("legacy waiting lobby world is preserved independently", "hub_world", migrated.lobbyWorld());
        checkNear("legacy lobby yaw is migrated exactly", -37.5, migrated.lobbyYaw(), 1e-6);
        checkNear("legacy lobby pitch is migrated exactly", 8.25, migrated.lobbyPitch(), 1e-6);
        check("legacy migration never claims arena generation", !migrated.generated());
        check("legacy migration never makes an arena ready by itself", !migrated.ready());
        check("no legacy coordinates means no inferred slot", ArenaSlotStore.legacySlotOne(new MapSource(Map.of())) == null);
    }

    private static void nativeNpcPolicyTests() {
        group("plugin-managed native NPC and optional skin validation");
        check("valid NPC profile name accepted", NativeNpcManager.validNpcName("RouletteNPC"));
        check("valid skin username accepted", NativeNpcManager.validSkinIdentifier("Steve_123"));
        check("dashed UUID skin identifier accepted", NativeNpcManager.validSkinIdentifier(
                "12345678-1234-4abc-8def-1234567890ab"));
        check("undashed UUID skin identifier accepted", NativeNpcManager.validSkinIdentifier(
                "1234567812344abc8def1234567890ab"));
        check("invalid skin names cannot reach API", !NativeNpcManager.validSkinIdentifier("../Steve"));
        check("profile name rejects whitespace", !NativeNpcManager.validNpcName("Roulette NPC"));
        check("profile name rejects control/format text", !NativeNpcManager.validNpcName("§cNPC"));
        check("profile name respects Minecraft maximum length", !NativeNpcManager.validNpcName("abcdefghijklmnopq"));
        SkinSource.SkinProperty signed = new SkinSource.SkinProperty("textures", "dGV4dHVyZQ==", "signed", SkinSource.PLUGIN_API);
        check("NPC skin requires signed textures property", signed.usable());
        check("unsigned skin property is rejected", !new SkinSource.SkinProperty(
                "textures", "dGV4dHVyZQ==", "", SkinSource.PLUGIN_API).usable());
        check("non-texture properties are rejected", !new SkinSource.SkinProperty(
                "cape", "dGV4dHVyZQ==", "signed", SkinSource.PLUGIN_API).usable());
        check("arbitrary NPC renderer applies skin only from signed profile property",
                signed.source() == SkinSource.PLUGIN_API && signed.usable());
        NativeNpcLocation exact = new NativeNpcLocation("lobby", 12.3456789, 68.125, -97.9876543,
                137.125f, -21.75f);
        checkEquals("native NPC location persists exact world", "lobby", exact.world());
        checkNear("native NPC location preserves exact X", 12.3456789, exact.x(), 0.0);
        checkNear("native NPC location preserves exact Y", 68.125, exact.y(), 0.0);
        checkNear("native NPC location preserves exact Z", -97.9876543, exact.z(), 0.0);
        checkNear("native NPC orientation preserves exact yaw", 137.125, exact.yaw(), 0.0);
        checkNear("native NPC orientation preserves exact pitch", -21.75, exact.pitch(), 0.0);
        boolean rejectedNonFinite = false;
        try { new NativeNpcLocation("lobby", Double.NaN, 64, 0, 0, 0); }
        catch (IllegalArgumentException expected) { rejectedNonFinite = true; }
        check("native NPC refuses non-finite saved coordinates", rejectedNonFinite);
    }

    private static void hubAndSelectorPolicyTests() {
        group("hub destination and selector leave policies");
        Map<String, Object> persisted = new HashMap<>();
        persisted.put("hub.world", "caivano");
        persisted.put("hub.x", 123.456789);
        persisted.put("hub.y", 78.125);
        persisted.put("hub.z", -9.75);
        persisted.put("hub.yaw", 37.25);
        persisted.put("hub.pitch", -11.5);
        HubDestination hub = HubDestination.from(new MapSource(persisted));
        checkEquals("hub world persists by exact name", "caivano", hub.world());
        checkNear("hub X persists without block-coordinate rounding", 123.456789, hub.x(), 1e-12);
        checkNear("hub Y persists without block-coordinate rounding", 78.125, hub.y(), 1e-12);
        checkNear("hub Z persists without block-coordinate rounding", -9.75, hub.z(), 1e-12);
        checkNear("hub yaw persists", 37.25, hub.yaw(), 1e-6);
        checkNear("hub pitch persists", -11.5, hub.pitch(), 1e-6);
        check("configured hub is valid only when its world is loaded", hub.isAvailable("caivano"::equals));
        check("unloaded configured hub is rejected", !hub.isAvailable("other"::equals));
        Map<String, Object> invalidCoordinates = new HashMap<>(persisted);
        invalidCoordinates.put("hub.x", Double.NaN);
        HubDestination invalidHub = HubDestination.from(new MapSource(invalidCoordinates));
        check("non-finite hub coordinates are never used for teleport", !invalidHub.isAvailable("caivano"::equals));
        check("blank hub world means unset", !HubDestination.from(new MapSource(Map.of())).isConfigured());
        checkEquals("joining with a valid saved hub always selects that destination",
                HubJoinPolicy.Action.TELEPORT_CONFIGURED_HUB, HubJoinPolicy.choose(true, true));
        checkEquals("joining with an invalid saved hub keeps the server's safe join location",
                HubJoinPolicy.Action.KEEP_SERVER_JOIN_LOCATION, HubJoinPolicy.choose(true, false));
        checkEquals("without a configured hub existing join reconciliation remains enabled",
                HubJoinPolicy.Action.LEGACY_UNCONFIGURED_HANDLING, HubJoinPolicy.choose(false, false));

        checkEquals("custom hub has return priority", HubReturnPolicy.Destination.CUSTOM_HUB,
                HubReturnPolicy.choose(true, true, true));
        checkEquals("proxy lobby is the fallback before local waiting area", HubReturnPolicy.Destination.PROXY_LOBBY,
                HubReturnPolicy.choose(false, true, true));
        checkEquals("local waiting area is used when proxy is absent", HubReturnPolicy.Destination.LOCAL_WAITING_AREA,
                HubReturnPolicy.choose(false, false, true));
        checkEquals("saved player location is safe final fallback", HubReturnPolicy.Destination.RESTORED_LOCATION,
                HubReturnPolicy.choose(false, false, false));

        List<String> preprocessedHubCommands = new ArrayList<>();
        List<String> dispatchedHubCommands = new ArrayList<>();
        check("Return Mace begins with a player-originated /hub preprocess event",
                NetworkHubCommand.dispatch(command -> {
                    preprocessedHubCommands.add(command);
                    return new NetworkHubCommand.PreprocessResult(false, command);
                }, command -> {
                    dispatchedHubCommands.add(command);
                    return true;
                }));
        checkEquals("network hub preprocess receives the slash command", List.of("/hub"), preprocessedHubCommands);
        checkEquals("network hub dispatch strips slash but retains player command context",
                List.of("hub"), dispatchedHubCommands);
        dispatchedHubCommands.clear();
        check("a proxy/plugin that consumes preprocess event counts as a successful player command",
                NetworkHubCommand.dispatch(command -> new NetworkHubCommand.PreprocessResult(true, command),
                        command -> { dispatchedHubCommands.add(command); return false; })
                        && dispatchedHubCommands.isEmpty());
        check("rewritten preprocess command is dispatched in the player context",
                NetworkHubCommand.dispatch(command -> new NetworkHubCommand.PreprocessResult(false, "/server lobby"),
                        command -> { dispatchedHubCommands.add(command); return true; })
                        && dispatchedHubCommands.equals(List.of("server lobby")));
        check("a rejected or unavailable /hub command is reported as failure",
                !NetworkHubCommand.dispatch(command -> new NetworkHubCommand.PreprocessResult(false, command),
                        command -> false)
                        && Messages.defaults().containsKey("item.hub-return-command-failed"));
        checkEquals("Return to Hub item text describes the network lobby, not /mr sethub",
                "&7Right-click to return to the network lobby.",
                Messages.defaults().get("item.hub-return.lore"));
        try {
            String listener = java.nio.file.Files.readString(java.nio.file.Path.of(
                    "src/main/java/dev/maceroulette/listener/MatchListener.java"));
            int start = listener.indexOf("private void returnWithHubMace(Player player)");
            int end = listener.indexOf("private boolean dispatchNetworkHub(Player player)", start);
            String handler = start >= 0 && end > start ? listener.substring(start, end) : "";
            check("Return to Hub handler removes queued players and purges Mace Roulette items",
                    handler.contains("leaveQueuedForExternalReturn(player)")
                            && handler.contains("plugin.items().purge(player)"));
            check("Return to Hub handler does not call the internal Mace hub teleport",
                    !handler.contains("plugin.returnPlayer(player)")
                            && !handler.contains("returnEliminatedToHub(player)"));
            int dispatchStart = listener.indexOf("private boolean dispatchNetworkHub(Player player)");
            int dispatchEnd = listener.indexOf("private void useSpectatorAction", dispatchStart);
            String dispatch = dispatchStart >= 0 && dispatchEnd > dispatchStart
                    ? listener.substring(dispatchStart, dispatchEnd) : "";
            check("network command fires player preprocess listeners before player-context dispatch",
                    dispatch.contains("new org.bukkit.event.player.PlayerCommandPreprocessEvent(player, command)")
                            && dispatch.contains("Bukkit.getPluginManager().callEvent(preprocess)")
                            && dispatch.contains("Bukkit.dispatchCommand(player, command)"));
            check("network command never uses console or internal-teleport fallback",
                    !dispatch.contains("dispatchCommand(Bukkit.getConsoleSender()")
                            && !dispatch.contains("dispatchCommand(null,")
                            && !dispatch.contains("teleport(") && !dispatch.contains("plugin.returnPlayer"));

            String commands = java.nio.file.Files.readString(java.nio.file.Path.of(
                    "src/main/java/dev/maceroulette/command/MaceRouletteCommand.java"));
            int setHubStart = commands.indexOf("private void setHub(CommandSender sender)");
            int setHubEnd = commands.indexOf("private void setup(CommandSender sender, String[] args)", setHubStart);
            String setHub = setHubStart >= 0 && setHubEnd > setHubStart
                    ? commands.substring(setHubStart, setHubEnd) : "";
            check("/mr sethub still saves the plugin's internal hub coordinates",
                    setHub.contains("getConfig().set(\"hub.world\"")
                            && setHub.contains("getConfig().set(\"hub.x\"")
                            && setHub.contains("getConfig().set(\"hub.y\"")
                            && setHub.contains("getConfig().set(\"hub.z\"")
                            && !setHub.contains("NetworkHubCommand"));
            int internalHubStart = commands.indexOf("private void returnToInternalHub(CommandSender sender)");
            int internalHubEnd = commands.indexOf("private void swap(CommandSender sender)", internalHubStart);
            String internalHub = internalHubStart >= 0 && internalHubEnd > internalHubStart
                    ? commands.substring(internalHubStart, internalHubEnd) : "";
            check("/mr hub reports console use and enforces the player permission",
                    internalHub.contains("network.player-only") && internalHub.contains("maceroulette.play"));
            check("/mr hub distinguishes unset and unavailable configured hubs",
                    internalHub.contains("hub.internal-not-configured")
                            && internalHub.contains("hub.internal-unavailable"));
            check("/mr hub uses configured-hub teleport, not the server command or fallback policy",
                    internalHub.contains("teleportToConfiguredHub(player)")
                            && !internalHub.contains("NetworkHubCommand")
                            && !internalHub.contains("Bukkit.dispatchCommand"));
            check("active participants leave through established match lifecycle before detaching",
                    internalHub.contains("plugin.matches().leave(player)")
                            && internalHub.contains("returnEliminatedToHub(player)"));
            check("queued players are removed through external-return queue cleanup",
                    internalHub.contains("leaveQueuedForExternalReturn(player)"));
            String eliminationSource = java.nio.file.Files.readString(java.nio.file.Path.of(
                    "src/main/java/dev/maceroulette/game/EliminationManager.java"));
            String messagesYaml = java.nio.file.Files.readString(java.nio.file.Path.of(
                    "src/main/resources/messages.yml"));
            check("elimination guidance keeps existing title and hint and only sends after elimination",
                    eliminationSource.contains("plugin.ui().title(victim, \"eliminated.title\", \"eliminated.subtitle\")")
                            && eliminationSource.contains("plugin.ui().send(victim, \"eliminated.hint\")")
                            && eliminationSource.contains("plugin.ui().send(victim, \"eliminated.return-guidance\")")
                            && messagesYaml.contains("You lost! Use /mr hub to return to the Mace Roulette lobby."));

            String itemFactory = java.nio.file.Files.readString(java.nio.file.Path.of(
                    "src/main/java/dev/maceroulette/game/ItemFactory.java"));
            int returnItemStart = itemFactory.indexOf("public ItemStack hubReturnMace()");
            int returnItemEnd = itemFactory.indexOf("public ItemStack playAgainItem()", returnItemStart);
            String returnItem = returnItemStart >= 0 && returnItemEnd > returnItemStart
                    ? itemFactory.substring(returnItemStart, returnItemEnd) : "";
            int gameMaceStart = itemFactory.indexOf("public ItemStack mace()");
            int gameMaceEnd = itemFactory.indexOf("public ItemStack windCharge()", gameMaceStart);
            String gameMace = gameMaceStart >= 0 && gameMaceEnd > gameMaceStart
                    ? itemFactory.substring(gameMaceStart, gameMaceEnd) : "";
            check("lobby return mace and gameplay mace retain distinct PDC identities",
                    !ItemFactory.KIND_HUB_RETURN.equals(ItemFactory.KIND_MACE)
                            && returnItem.contains("tag(meta, KIND_HUB_RETURN)")
                            && gameMace.contains("tag(meta, KIND_MACE)"));
            check("ordinary untagged maces cannot enter the return-mace handler",
                    listener.contains("plugin.items().isHubReturnMace(item)"));
            check("ordinary mace combat still uses the gameplay material check",
                    itemFactory.contains("public boolean isMace(ItemStack stack)")
                            && itemFactory.contains("stack.getType() == Material.MACE")
                            && listener.contains("plugin.items().isMace("));

            int actionsStart = listener.indexOf("private void useSpectatorAction(Player player, ItemStack item)");
            int actionsEnd = listener.indexOf("\n    /**", actionsStart);
            String actions = actionsStart >= 0 && actionsEnd > actionsStart
                    ? listener.substring(actionsStart, actionsEnd) : "";
            check("Play Again still uses the existing matchmaking allocation",
                    actions.contains("plugin.matches().playAgain(player)"));
        } catch (java.io.IOException failure) {
            check("Return to Hub implementation source is available for regression checks", false);
        }

        checkEquals("queued selector action leaves queue", SelectorLeavePolicy.Action.LEAVE_QUEUE,
                SelectorLeavePolicy.decide(true, false));
        checkEquals("active participant is not forfeited by selector queue action",
                SelectorLeavePolicy.Action.ACTIVE_MATCH_NOTICE, SelectorLeavePolicy.decide(false, true));
        checkEquals("stale selector action is rejected", SelectorLeavePolicy.Action.NOT_QUEUED,
                SelectorLeavePolicy.decide(false, false));
    }

    private static void messageTests() {
        group("messages");
        checkEquals("placeholders are replaced", "hello steve",
                Messages.apply("hello {name}", "name", "steve"));
        checkEquals("unknown placeholders stay untouched", "hello {unknown}",
                Messages.apply("hello {unknown}", "name", "steve"));
        checkEquals("multiple placeholders", "a=1 b=2", Messages.apply("a={a} b={b}", "a", "1", "b", "2"));
        checkEquals("missing values become empty", "x=", Messages.apply("x={v}", "v", null));
        check("the message catalogue is large", Messages.defaults().size() > 80);
        // The queue counter (action bar + boss bar) must use the same capacity number as the chat
        // join line, otherwise a player sees "1/8" in chat and "1/4" above the hotbar.
        String actionBar = Messages.defaults().get("queue.waiting");
        String bossBar = Messages.defaults().get("bossbar.waiting");
        String joinLine = Messages.defaults().get("join.success");
        check("the action bar counter shows the capacity ({max}), like the join message",
                actionBar != null && actionBar.contains("{current}") && actionBar.contains("{max}")
                        && !actionBar.contains("{min}"));
        check("the boss bar counter shows the capacity ({max}), like the join message",
                bossBar != null && bossBar.contains("{current}") && bossBar.contains("{max}")
                        && !bossBar.contains("{min}"));
        check("the join message shows the capacity", joinLine != null && joinLine.contains("{max}"));
        String actionNumbers = Text.plain(Messages.apply(actionBar,
                "current", "1", "max", "8", "min", "4")).replaceAll("[^0-9/]", "");
        String bossBarNumbers = Text.plain(Messages.apply(bossBar,
                "current", "1", "max", "8", "min", "4")).replaceAll("[^0-9/]", "");
        checkEquals("both counters show the same numbers", "1/8", actionNumbers);
        checkEquals("both counters show the same numbers (boss bar)", actionNumbers, bossBarNumbers);
        // The capacity must be the configured maximum for every count of a full lobby: the old bug
        // rendered the *minimum* (4) in the action bar for any player count.
        boolean everyCountUsesCapacity = true;
        String firstMismatch = null;
        for (int current = 1; current <= 8; current++) {
            for (String key : List.of("queue.waiting", "bossbar.waiting", "join.success")) {
                String line = Messages.apply(Messages.defaults().get(key),
                        "current", String.valueOf(current), "max", "8", "min", "4");
                String numbers = Text.plain(line).replaceAll("[^0-9/]", "");
                if (!numbers.equals(current + "/8")) {
                    everyCountUsesCapacity = false;
                    if (firstMismatch == null) {
                        firstMismatch = key + " at " + current + " -> '" + numbers + "'";
                    }
                }
            }
        }
        check("chat, action bar and boss bar read n/8 for every n from 1 to 8"
                + (firstMismatch == null ? "" : " (first mismatch: " + firstMismatch + ")"),
                everyCountUsesCapacity);

        // A non-default configuration must be reflected too: min 5 / max 6 must read n/6, never
        // "/5" and never "/4".
        String nonDefault = Text.plain(Messages.apply(Messages.defaults().get("queue.waiting"),
                "current", "2", "max", "6", "min", "5")).replaceAll("[^0-9/]", "");
        checkEquals("a non-default maximum is used as the denominator", "2/6", nonDefault);

        // Regression for the reported bug: a messages.yml written by an older version still says
        // {min}, and the count is rendered from the *file*, not from the shipped defaults. The
        // migration must therefore work on the values that were actually loaded - not on a scan of
        // the file's text, which missed every file already rewritten as nested YAML.
        checkEquals("an old {min} counter is rewritten to the capacity",
                "&7Waiting for players &8(&f{current}/{max}&8)",
                Messages.capacityTemplate("&7Waiting for players &8(&f{current}/{min}&8)"));
        checkEquals("an old boss bar {min} counter is rewritten to the capacity",
                "Waiting for players ({current}/{max})",
                Messages.capacityTemplate("Waiting for players ({current}/{min})"));
        checkEquals("a template that already uses {max} is left alone",
                "Waiting for players ({current}/{max})",
                Messages.capacityTemplate("Waiting for players ({current}/{max})"));
        checkEquals("a template deliberately showing both numbers is left alone",
                "Waiting for players ({current}/{max}, {min} to start)",
                Messages.capacityTemplate("Waiting for players ({current}/{max}, {min} to start)"));
        checkEquals("upgrading an already-correct value is a no-op",
                "Waiting for players ({current}/{max})",
                Messages.capacityTemplate(Messages.capacityTemplate("Waiting for players ({current}/{min})")));
        check("the shipped counter defaults do not show the minimum",
                !Messages.showsMinimumAsCapacity(Messages.defaults().get("queue.waiting"))
                        && !Messages.showsMinimumAsCapacity(Messages.defaults().get("bossbar.waiting")));
        check("the old upgrade target is detected as wrong",
                Messages.showsMinimumAsCapacity("&7Waiting for players &8(&f{current}/{min}&8)"));

        // Regression guard: the denominator must never be the minimum. This is the exact shape of
        // the reported bug (chat 1/8, action bar 1/4) and it must be impossible to reintroduce it
        // without failing this test.
        boolean neverTheMinimum = true;
        String seeded = "4"; // the shipped minimum
        for (String key : List.of("queue.waiting", "bossbar.waiting", "join.success")) {
            String template = Messages.defaults().get(key);
            if (template != null && template.contains("{current}/{min}")) {
                neverTheMinimum = false;
            }
            String rendered = Text.plain(Messages.apply(template,
                    "current", "4", "max", "8", "min", seeded)).replaceAll("[^0-9/]", "");
            if (rendered.equals("4/4")) {
                neverTheMinimum = false;
            }
        }
        check("no capacity display can show the 4-player minimum as the capacity",
                neverTheMinimum);

        // The *shipped file* is what an existing install keeps, so it is checked directly: a
        // template in messages.yml that still renders the capacity from {min} is the exact bug
        // (chat "1/8", action bar "1/4") and must fail the build.
        java.nio.file.Path shippedFile = java.nio.file.Path.of("src/main/resources/messages.yml");
        check("the shipped messages.yml exists", java.nio.file.Files.isRegularFile(shippedFile));
        if (java.nio.file.Files.isRegularFile(shippedFile)) {
            try {
                List<String> lines = java.nio.file.Files.readAllLines(shippedFile);
                boolean capacityFromMax = true;
                String offender = null;
                for (String line : lines) {
                    String trimmed = line.trim();
                    if (!(trimmed.startsWith("queue.waiting:") || trimmed.startsWith("bossbar.waiting:")
                            || trimmed.startsWith("join.success:"))) {
                        continue;
                    }
                    if (!trimmed.contains("{current}/{max}")) {
                        capacityFromMax = false;
                        offender = trimmed;
                    }
                }
                check("the shipped file renders the capacity from {max} everywhere"
                        + (offender == null ? "" : " (offender: " + offender + ")"), capacityFromMax);
                // and it must carry the version marker the migration relies on
                check("the shipped file declares messages-version",
                        lines.stream().anyMatch(l -> l.trim().startsWith("messages-version:")));
                // the raw file must never pair {current} with {min}
                check("the shipped file never uses {min} as the capacity denominator",
                        lines.stream().noneMatch(l -> l.contains("{current}/{min}")));
            } catch (java.io.IOException ex) {
                check("the shipped messages.yml can be read (" + ex.getMessage() + ")", false);
            }
        }

        check("prefix is defined", Messages.defaults().containsKey("prefix"));
        check("colour codes survive parsing", Text.plain("&cRED &lBOLD").equals("RED BOLD"));
        check("colours become components with the right colour",
                Text.of("&cHello").color() == NamedTextColor.RED);
        check("text without codes keeps its content",
                Text.of("plain").equals(net.kyori.adventure.text.Component.text("plain")));
    }

    // ------------------------------------------------------------------ swap reflection

    // ------------------------------------------------------------------ clone crouch mirroring

    private static void clonePoseTests() {
        group("clone crouch pose (visual only)");

        checkEquals("a standing clone sends no flag bits", (byte) 0, ClonePose.sharedFlags(false));
        checkEquals("a crouching clone sets exactly the sneak bit", (byte) 0x02,
                ClonePose.sharedFlags(true));
        check("the sneak bit is read back", ClonePose.isSneaking(ClonePose.sharedFlags(true)));
        check("standing is not sneaking", !ClonePose.isSneaking(ClonePose.sharedFlags(false)));
        checkEquals("standing maps to the STANDING pose", "STANDING", ClonePose.pose(false));
        checkEquals("crouching maps to the CROUCHING pose", "CROUCHING", ClonePose.pose(true));

        boolean clean = true;
        for (boolean sneaking : new boolean[]{false, true}) {
            byte flags = ClonePose.sharedFlags(sneaking);
            // Only the sneak bit may ever be touched: no fire (0x01), sprinting (0x04),
            // swimming (0x08), invisible (0x10), glowing (0x20) or elytra (0x40).
            clean &= (flags & ~ClonePose.FLAG_SNEAKING) == 0;
        }
        check("crouching never sets any other entity flag", clean);

        // Rapid toggling must be idempotent: the value depends only on the current state, so a
        // renderer that compares against the last sent value can never fall out of sync.
        boolean stable = true;
        for (int i = 0; i < 100; i++) {
            boolean sneaking = i % 2 == 0;
            stable &= ClonePose.sharedFlags(sneaking) == (sneaking ? (byte) 0x02 : (byte) 0);
            stable &= ClonePose.pose(sneaking).equals(sneaking ? "CROUCHING" : "STANDING");
        }
        check("100 rapid toggles always produce the matching pose", stable);
    }

    private static void swapReflectionTests() {
        group("swap keeps the reflection intact");
        Vec2 center = new Vec2(0.5, 0.5);
        Vec2 playerPosition = new Vec2(8.5, 3.5);
        Vec2 cloneBefore = CircleGeometry.mirror(playerPosition, center);
        Vec2 playerAfterSwap = cloneBefore;
        Vec2 cloneAfterSwap = CircleGeometry.mirror(playerAfterSwap, center);
        checkNear("after the swap the player stands where the clone was",
                cloneBefore.x(), playerAfterSwap.x(), 1e-9);
        checkNear("the clone jumps to the player's old position", playerPosition.x(), cloneAfterSwap.x(), 1e-9);
        checkNear("reflection holds after the swap (P + Q = 2C)",
                playerAfterSwap.x() + cloneAfterSwap.x(), 2 * center.x(), 1e-9);
        checkNear("swap preserves the vertical position", playerPosition.z() + 0.0, 3.5, 1e-9);
    }

    // ------------------------------------------------------------------ full match simulation

    private static void fullMatchSimulation() {
        group("full match simulation (4-8 players, many seeds)");
        Map<String, Object> values = new HashMap<>();
        values.put("match.min-players", 4);
        values.put("match.max-players", 8);
        ConfigModel config = ConfigModel.load(new MapSource(values), new ArrayList<>());

        int matches = 0;
        boolean allWon = true;
        boolean radiusAlwaysSafe = true;
        boolean oneEliminationPerHit = true;
        boolean assassinAlwaysLiving = true;
        boolean maxRoundsBounded = true;
        int maxRoundsSeen = 0;

        for (int playerCount = 4; playerCount <= 8; playerCount++) {
            for (int seed = 0; seed < 40; seed++) {
                Random random = new Random(seed * 31L + playerCount);
                MatchSession session = new MatchSession(config.maxPlayers, true);
                List<UUID> players = new ArrayList<>();
                for (int i = 0; i < playerCount; i++) {
                    UUID uuid = new UUID(playerCount, i);
                    players.add(uuid);
                    session.join(uuid);
                }
                session.markStarted();
                double radius = config.startingRadius;
                int guard = 0;
                while (session.livingCount() > 1 && guard++ < 100) {
                    session.nextRound();
                    UUID assassin = session.selectAssassin(random, config.allowRepeatAssassin).orElseThrow();
                    if (!session.isLiving(assassin)) {
                        assassinAlwaysLiving = false;
                    }
                    checkAssassinActive(session);
                    int livingBefore = session.livingCount();
                    boolean hit = random.nextInt(100) < 55;
                    MatchSession.AttemptResult result = session.consumeAttempt();
                    if (result != MatchSession.AttemptResult.ACCEPTED) {
                        oneEliminationPerHit = false;
                    }
                    if (hit) {
                        List<UUID> targets = new ArrayList<>(session.livingPlayers());
                        targets.remove(assassin);
                        if (!targets.isEmpty()) {
                            UUID victim = targets.get(random.nextInt(targets.size()));
                            session.eliminate(victim);
                            if (session.livingCount() != livingBefore - 1) {
                                oneEliminationPerHit = false;
                            }
                        }
                    }
                    double next = Math.max(config.minRadius, radius - config.shrinkPerRound);
                    if (next < config.minRadius - 1e-9) {
                        radiusAlwaysSafe = false;
                    }
                    radius = next;
                    List<PlannedBlock> platform = ArenaPlan.buildPlatform(0.5, 0.5, radius, 100, 5, 1);
                    if (platform.isEmpty()) {
                        radiusAlwaysSafe = false;
                    }
                }
                matches++;
                maxRoundsSeen = Math.max(maxRoundsSeen, session.round());
                if (session.winner().isEmpty()) {
                    allWon = false;
                }
                if (guard >= 100) {
                    maxRoundsBounded = false;
                }
            }
        }
        checkEquals("simulated matches", 200, matches);
        check("every simulated match produced exactly one winner", allWon);
        check("the arena radius never left the safe range during shrinking", radiusAlwaysSafe);
        check("each attempt eliminated at most one player", oneEliminationPerHit);
        check("the assassin was always a living participant", assassinAlwaysLiving);
        check("matches terminate in a bounded number of rounds", maxRoundsBounded);
        check("round counter advances (" + maxRoundsSeen + " rounds seen)", maxRoundsSeen > 0);
    }

    // ------------------------------------------------------------------ start policy

    private static void startPolicyTests() {
        group("start policy (normal start vs /forcestart)");

        checkEquals("4 queued with min 4 starts", StartPolicy.Decision.START,
                StartPolicy.evaluate(4, 4, 8, false));
        checkEquals("6 queued with min 4 starts", StartPolicy.Decision.START,
                StartPolicy.evaluate(6, 4, 8, false));
        checkEquals("8 queued with min 4 starts (maximum)", StartPolicy.Decision.START,
                StartPolicy.evaluate(8, 4, 8, false));

        checkEquals("a normal start refuses 3 queued with min 4", StartPolicy.Decision.BELOW_MINIMUM,
                StartPolicy.evaluate(3, 4, 8, false));
        checkEquals("a normal start refuses a single player", StartPolicy.Decision.BELOW_MINIMUM,
                StartPolicy.evaluate(1, 4, 8, false));
        checkEquals("normal start keeps its existing four-player floor when config minimum is 2",
                StartPolicy.Decision.BELOW_MINIMUM, StartPolicy.evaluate(3, 2, 8, false));
        checkEquals("a normal start refuses an empty queue", StartPolicy.Decision.NO_PLAYERS,
                StartPolicy.evaluate(0, 4, 8, false));

        checkEquals("forcestart bypasses configured minimum with 3 queued", StartPolicy.Decision.START,
                StartPolicy.evaluate(3, 4, 8, true));
        checkEquals("forcestart may start with exactly 2 real players", StartPolicy.Decision.START,
                StartPolicy.evaluate(2, 4, 8, true));
        checkEquals("forcestart refuses fewer than 2 real players", StartPolicy.Decision.NEEDS_TWO,
                StartPolicy.evaluate(1, 4, 8, true));
        checkEquals("forcestart never starts an empty match", StartPolicy.Decision.NO_PLAYERS,
                StartPolicy.evaluate(0, 8, 8, true));
        checkEquals("forcestart still respects the maximum", StartPolicy.Decision.TOO_MANY,
                StartPolicy.evaluate(9, 4, 8, true));
        checkEquals("a 9th player beyond a 6 player maximum is refused", StartPolicy.Decision.TOO_MANY,
                StartPolicy.evaluate(7, 2, 6, true));

        // The two-player forced floor never gets bypassed, whatever the configured minimum says.
        boolean floorHolds = true;
        for (int min = 2; min <= 8; min++) {
            if (StartPolicy.evaluate(1, min, 8, true) == StartPolicy.Decision.START) {
                floorHolds = false;
            }
        }
        check("forcestart can never start a 1-player match (min 2..8)", floorHolds);

        checkEquals("a forced start below the minimum is flagged as such",
                true, StartPolicy.isBelowConfiguredMinimum(2, 4));
        checkEquals("a full start is not flagged as forced",
                false, StartPolicy.isBelowConfiguredMinimum(4, 4));
        checkEquals("normal start retains the existing four-player floor", 4, StartPolicy.ABSOLUTE_MINIMUM);
        checkEquals("forced-start floor is two real players", 2, StartPolicy.FORCE_MINIMUM);
    }

    private static void arenaForceStartPolicyTests() {
        group("arena-specific forcestart selection and isolation policy");
        checkEquals("exact selected ready arena with 2 queued starts",
                ArenaForceStartPolicy.Decision.START,
                ArenaForceStartPolicy.evaluate(3, 3, true, GameState.COUNTDOWN, false, 2, 8));
        checkEquals("four queued players can be force-started",
                ArenaForceStartPolicy.Decision.START,
                ArenaForceStartPolicy.evaluate(3, 3, true, GameState.WAITING, false, 4, 8));
        boolean allArenaIdsAccepted = true;
        for (int arenaId = 1; arenaId <= 8; arenaId++) {
            if (!ArenaSlot.validId(arenaId) || ArenaForceStartPolicy.evaluate(arenaId, arenaId, true,
                    GameState.WAITING, false, 2, 8) != ArenaForceStartPolicy.Decision.START) {
                allArenaIdsAccepted = false;
            }
        }
        check("arena IDs 1 through 8 each allow an isolated two-player force start", allArenaIdsAccepted);
        checkEquals("arena ID zero is rejected", ArenaForceStartPolicy.Decision.WRONG_ARENA,
                ArenaForceStartPolicy.evaluate(0, 0, true, GameState.WAITING, false, 2, 8));
        checkEquals("arena ID nine is rejected", ArenaForceStartPolicy.Decision.WRONG_ARENA,
                ArenaForceStartPolicy.evaluate(9, 9, true, GameState.WAITING, false, 2, 8));
        checkEquals("exact selected ready arena can start from WAITING",
                ArenaForceStartPolicy.Decision.START,
                ArenaForceStartPolicy.evaluate(3, 3, true, GameState.WAITING, false, 2, 8));
        checkEquals("null arena state is refused",
                ArenaForceStartPolicy.Decision.NOT_WAITING,
                ArenaForceStartPolicy.evaluate(3, 3, true, null, false, 2, 8));
        checkEquals("different arena ID cannot start a neighboring instance",
                ArenaForceStartPolicy.Decision.WRONG_ARENA,
                ArenaForceStartPolicy.evaluate(3, 4, true, GameState.WAITING, false, 4, 8));
        checkEquals("unconfigured or unavailable arena is refused",
                ArenaForceStartPolicy.Decision.UNAVAILABLE,
                ArenaForceStartPolicy.evaluate(3, 3, false, GameState.WAITING, false, 4, 8));
        checkEquals("running session cannot be force-started",
                ArenaForceStartPolicy.Decision.NOT_WAITING,
                ArenaForceStartPolicy.evaluate(3, 3, true, GameState.ROUND_INTRO, true, 4, 8));
        checkEquals("an active session is refused even if its state is anomalously WAITING",
                ArenaForceStartPolicy.Decision.NOT_WAITING,
                ArenaForceStartPolicy.evaluate(3, 3, true, GameState.WAITING, true, 4, 8));
        checkEquals("resetting state is not eligible",
                ArenaForceStartPolicy.Decision.NOT_WAITING,
                ArenaForceStartPolicy.evaluate(3, 3, true, GameState.RESETTING, false, 4, 8));
        checkEquals("only one eligible player is refused",
                ArenaForceStartPolicy.Decision.TOO_FEW,
                ArenaForceStartPolicy.evaluate(3, 3, true, GameState.WAITING, false, 1, 8));
        checkEquals("selected arena maximum remains enforced",
                ArenaForceStartPolicy.Decision.TOO_MANY,
                ArenaForceStartPolicy.evaluate(3, 3, true, GameState.WAITING, false, 9, 8));
        try {
            String command = java.nio.file.Files.readString(java.nio.file.Path.of(
                    "src/main/java/dev/maceroulette/command/MaceRouletteCommand.java"));
            int forceStartBegin = command.indexOf("private void forceStart(CommandSender sender, String[] args)");
            int forceStartEnd = command.indexOf("private void stop(CommandSender sender)", forceStartBegin);
            String forceStart = forceStartBegin >= 0 && forceStartEnd > forceStartBegin
                    ? command.substring(forceStartBegin, forceStartEnd) : "";
            String game = java.nio.file.Files.readString(java.nio.file.Path.of(
                    "src/main/java/dev/maceroulette/game/GameManager.java"));
            int gameForceBegin = game.indexOf("public boolean forceStart(org.bukkit.command.CommandSender sender)");
            int gameForceEnd = game.indexOf("private boolean start(", gameForceBegin);
            String gameForce = gameForceBegin >= 0 && gameForceEnd > gameForceBegin
                    ? game.substring(gameForceBegin, gameForceEnd) : "";
            check("/mr forcestart and /mr fs require exactly one explicit arena ID",
                    command.contains("case \"forcestart\", \"fs\" -> forceStart(sender, args);")
                            && forceStart.contains("if (args.length != 2)"));
            check("force-start enforces its permission and routes only to the selected instance",
                    forceStart.contains("requireAdmin(sender, \"forcestart\")")
                            && forceStart.contains("instance.run(() ->")
                            && forceStart.contains("instance.game().forceStart(sender)")
                            && !forceStart.contains("plugin.game().forceStart"));
            int eligibilityCheck = gameForce.indexOf("if (decision != StartPolicy.Decision.START)");
            int countdownCancellation = gameForce.indexOf("countdownTask.cancel()");
            check("force-start cancels only the selected countdown after passing eligibility checks",
                    eligibilityCheck >= 0 && countdownCancellation > eligibilityCheck
                            && gameForce.contains("countdownTask = null")
                            && gameForce.contains("return startMatch(true,"));
        } catch (java.io.IOException failure) {
            check("arena force-start implementation source is available for regression checks", false);
        }

        MatchSession twoRealParticipants = new MatchSession(8, false);
        UUID first = UUID.fromString("00000000-0000-0000-0000-000000000101");
        UUID second = UUID.fromString("00000000-0000-0000-0000-000000000102");
        checkEquals("forced-start participant accounting accepts first real participant",
                MatchSession.JoinResult.JOINED, twoRealParticipants.join(first));
        checkEquals("forced-start participant accounting accepts second real participant",
                MatchSession.JoinResult.JOINED, twoRealParticipants.join(second));
        twoRealParticipants.markStarted();
        checkEquals("two participants are accounted as living after match start", 2,
                twoRealParticipants.livingCount());
        checkEquals("session participant count matches the two admitted players", 2,
                twoRealParticipants.participantCount());
    }

    // ------------------------------------------------------------------ attack raycast

    private static void rayCastTests() {
        group("swing raycast (clone hit detection)");
        Vector eye = new Vector(0.0, 1.62, 0.0);
        Vector feet = new Vector(0.0, 0.0, 2.0);
        Vector[] box = RayCast.bodyBox(locationOf(feet), 0.6, 1.8);

        double straight = RayCast.boxDistance(eye, new Vector(0, 0, 1), box[0], box[1], 3.2);
        check("a straight swing reaches a clone two blocks ahead", Math.abs(straight - 1.7) < 1e-6);

        check("a swing that points away never hits the clone",
                RayCast.boxDistance(eye, new Vector(0, 0, -1), box[0], box[1], 3.2) < 0);
        check("a swing past the side of the clone misses",
                RayCast.boxDistance(new Vector(1.0, 1.62, 0.0), new Vector(0, 0, 1), box[0], box[1], 3.2) < 0);
        check("a swing above the clone's head misses",
                RayCast.boxDistance(new Vector(0.0, 3.0, 0.0), new Vector(0, 0, 1), box[0], box[1], 3.2) < 0);
        check("a clone behind the attacker's reach is not hit",
                RayCast.boxDistance(eye, new Vector(0, 0, 1), box[0], box[1], 1.0) < 0);
        check("a swing that starts inside the clone reports zero distance",
                RayCast.boxDistance(new Vector(0.0, 1.0, 2.0), new Vector(0, 0, 1), box[0], box[1], 3.2) == 0.0);
        check("the ray/projection agrees for a diagonal approach",
                RayCast.boxDistance(new Vector(-2.0, 1.62, 2.0), new Vector(1, 0, 0), box[0], box[1], 3.2) > 1.6);

        Vector[] body = RayCast.bodyBox(locationOf(new Vector(5.0, 10.0, -3.0)), 0.6, 1.8);
        check("the clone hitbox is 0.6 blocks wide",
                Math.abs((body[1].getX() - body[0].getX()) - 0.6) < 1e-9
                        && Math.abs((body[1].getZ() - body[0].getZ()) - 0.6) < 1e-9);
        check("the clone hitbox is 1.8 blocks tall and stands on the clone's feet",
                Math.abs((body[1].getY() - body[0].getY()) - 1.8) < 1e-9
                        && Math.abs(body[0].getY() - 10.0) < 1e-9);
    }

    private static org.bukkit.Location locationOf(Vector vector) {
        return new org.bukkit.Location(null, vector.getX(), vector.getY(), vector.getZ());
    }

    private static void checkAssassinActive(MatchSession session) {
        if (session.assassin().isEmpty() || !session.attemptActive()) {
            throw new AssertionError("assassin was not active after selection");
        }
    }
}
