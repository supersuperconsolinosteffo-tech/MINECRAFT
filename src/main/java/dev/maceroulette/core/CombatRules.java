package dev.maceroulette.core;

/**
 * Decides whether a mace attack on a real player is a legitimate game elimination.
 *
 * <p><b>Game rule:</b> a living opponent may only be eliminated by a genuine Minecraft
 * <em>mace smash</em>. A normal mace hit, a wind charge, an explosion, fall damage or any other
 * damage source must never eliminate anybody.</p>
 *
 * <p><b>How a smash is recognised server-side.</b> Paper 1.21.1 - the target runtime - does not
 * expose a dedicated damage type for the smash: {@code minecraft:player_attack} is used for both a
 * normal hit and a smash, so the damage cause and the client are useless as evidence. The smash is
 * therefore decided from the same server-side state vanilla itself uses: the mace smash requires the
 * attacker to be <em>falling further than 1.5 blocks</em> at the moment the hit lands
 * ({@code MaceItem.canSmashAttack} in 1.21.1, {@code fallDistance > 1.5 && !isFallFlying()}). The
 * fall distance is tracked by the server from movement packets and cannot be set by the client, and
 * a smash always arrives while that distance is still non-zero (vanilla resets it only after the
 * hit is applied).
 *
 * <p>Newer server builds (1.21.2+) tag the smash with its own {@code minecraft:mace_smash} damage
 * type. When the running server reports that tag, it is used as conclusive evidence in addition to
 * the fall distance, so the rule gets stricter, never looser.</p>
 *
 * <p>Damage <em>magnitude</em> is deliberately not used as proof: it depends on enchantments,
 * effects and fall height, and a client could not be trusted with it anyway.</p>
 */
public final class CombatRules {

    /** Vanilla threshold: a mace smash needs a fall of more than 1.5 blocks. */
    public static final float SMASH_MIN_FALL_DISTANCE = 1.5f;

    /** The damage cause as far as this rule cares. */
    public enum Cause {
        /** A direct melee hit ({@code ENTITY_ATTACK}). */
        MELEE,
        /** A sweep ({@code ENTITY_SWEEP_ATTACK}) - a mace never sweeps, so it is never a smash. */
        SWEEP,
        /** Arrow, trident, wind charge, ... */
        PROJECTILE,
        /** Entity or block explosion. */
        EXPLOSION,
        /** Anything else: fall, fire, void, magic, starvation, ... */
        ENVIRONMENTAL
    }

    /** Outcome of evaluating one attack. */
    public enum Verdict {
        /** A genuine mace smash on a living opponent: eliminate the target. */
        VALID_SMASH,
        /** The assassin hit a living opponent without smashing: no elimination, round continues. */
        NORMAL_HIT,
        /** The attacker is not the assassin of this round. */
        NOT_ASSASSIN,
        /** The round is not in its attack phase (or its single attempt is already spent). */
        WRONG_PHASE,
        /** The attacker is not holding a mace. */
        WRONG_ITEM,
        /** The victim is not another living participant (self, spectator, entity, ...). */
        WRONG_TARGET,
        /** The damage did not come from a melee swing (projectile, explosion, environment). */
        NOT_MELEE
    }

    /**
     * Everything the rule needs, as plain values so it can be tested without a server.
     *
     * @param assassin               attacker is the active assassin of the current round
     * @param attackPhase            the match is in its attack phase
     * @param attemptActive          the round's single attempt is still available
     * @param holdsMace              the attacker's main hand holds a mace
     * @param targetIsLivingOpponent victim is a living participant other than the attacker
     * @param cause                  damage cause group
     * @param fallDistance           server-tracked fall distance of the attacker
     * @param gliding                attacker is elytra-flying (vanilla: no smash)
     * @param smashDamageType        the server tagged the hit {@code minecraft:mace_smash}
     */
    public record Attack(
            boolean assassin,
            boolean attackPhase,
            boolean attemptActive,
            boolean holdsMace,
            boolean targetIsLivingOpponent,
            Cause cause,
            float fallDistance,
            boolean gliding,
            boolean smashDamageType) {
    }

    private CombatRules() {
    }

    /** Evaluates one attack; the first failing condition decides the verdict. */
    public static Verdict evaluate(Attack attack) {
        if (attack == null) {
            return Verdict.NOT_MELEE;
        }
        if (attack.cause() != Cause.MELEE) {
            return Verdict.NOT_MELEE;
        }
        if (!attack.targetIsLivingOpponent()) {
            return Verdict.WRONG_TARGET;
        }
        if (!attack.attackPhase() || !attack.attemptActive()) {
            return Verdict.WRONG_PHASE;
        }
        if (!attack.assassin()) {
            return Verdict.NOT_ASSASSIN;
        }
        if (!attack.holdsMace()) {
            return Verdict.WRONG_ITEM;
        }
        return isSmash(attack.fallDistance(), attack.gliding(), attack.smashDamageType())
                ? Verdict.VALID_SMASH : Verdict.NORMAL_HIT;
    }

    /**
     * The smash predicate: the server's own {@code mace_smash} tag when available, otherwise
     * vanilla's fall-distance rule.
     */
    public static boolean isSmash(float fallDistance, boolean gliding, boolean smashDamageType) {
        if (smashDamageType) {
            return true;
        }
        return !gliding && fallDistance > SMASH_MIN_FALL_DISTANCE;
    }

    /** True when the verdict is a legitimate elimination. */
    public static boolean eliminates(Verdict verdict) {
        return verdict == Verdict.VALID_SMASH;
    }
}
