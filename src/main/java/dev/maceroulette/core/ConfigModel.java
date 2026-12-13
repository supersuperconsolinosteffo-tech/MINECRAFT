package dev.maceroulette.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Validated configuration snapshot.
 *
 * <p>Every value is range checked. Invalid values never crash the plugin: a clear warning is
 * recorded and a safe default is used instead (see {@link #load(ConfigSource, List)}).</p>
 */
public final class ConfigModel {

    public static final int JOIN_COMPASS_INVENTORY_SLOT = 0;
    public static final Set<String> RENDERERS = Set.of("auto", "packets", "mannequin");

    // match
    public final int minPlayers;
    public final int maxPlayers;
    public final int startCountdownSeconds;
    public final boolean autoStart;
    public final boolean allowRepeatAssassin;

    // arena
    public final String arenaWorld;
    public final double centerX;
    public final double centerY;
    public final double centerZ;
    public final double startingRadius;
    public final double shrinkPerRound;
    public final double minRadius;
    public final double spawnInset;
    public final int floorThickness;
    public final int ringEvery;
    public final int clearAboveHeight;
    public final boolean protectArena;
    public final String matPrimary;
    public final String matSecondary;
    public final String matRing;
    public final String matCenter;
    public final String matCore;
    public final String matRim;
    public final String matUnderside;

    // lobby
    public final String lobbyWorld;
    public final double lobbyX;
    public final double lobbyY;
    public final double lobbyZ;
    public final float lobbyYaw;
    public final float lobbyPitch;
    public final boolean buildLobby;
    /** Whether the primary full central plaza is built automatically; instance waiting areas remain. */
    public final boolean buildCentralLobby;
    public final boolean giveLobbyCompass;
    public final int lobbyJoinItemSlot;
    public final String lobbyJoinItemMaterial;

    // network: optional proxy destination; blank keeps the standalone local-lobby behaviour
    public final String proxyLobbyServer;
    public final int maxInstances;

    // timings (seconds)
    public final double roundTransitionSeconds;
    public final double shrinkSeconds;
    public final double announceSeconds;
    public final double maceTravelSeconds;
    public final double attackSeconds;
    public final double endingSeconds;

    // swap
    public final boolean swapEnabled;
    public final boolean swapEffects;
    /** Bukkit material name of the swap item (never a material the game itself uses). */
    public final String swapItemMaterial;

    // clones
    public final boolean clonesEnabled;
    public final int cloneUpdateIntervalTicks;
    public final String cloneRenderer;
    public final boolean cloneHitbox;

    // combat
    public final boolean allowForeignDamage;

    // items / ui
    public final boolean unbreakableMace;
    public final boolean soundsEnabled;
    public final boolean particlesEnabled;
    public final boolean bossBarEnabled;

    private ConfigModel(Builder b) {
        this.minPlayers = b.minPlayers;
        this.maxPlayers = b.maxPlayers;
        this.startCountdownSeconds = b.startCountdownSeconds;
        this.autoStart = b.autoStart;
        this.allowRepeatAssassin = b.allowRepeatAssassin;
        this.arenaWorld = b.arenaWorld;
        this.centerX = b.centerX;
        this.centerY = b.centerY;
        this.centerZ = b.centerZ;
        this.startingRadius = b.startingRadius;
        this.shrinkPerRound = b.shrinkPerRound;
        this.minRadius = b.minRadius;
        this.spawnInset = b.spawnInset;
        this.floorThickness = b.floorThickness;
        this.ringEvery = b.ringEvery;
        this.clearAboveHeight = b.clearAboveHeight;
        this.protectArena = b.protectArena;
        this.matPrimary = b.matPrimary;
        this.matSecondary = b.matSecondary;
        this.matRing = b.matRing;
        this.matCenter = b.matCenter;
        this.matCore = b.matCore;
        this.matRim = b.matRim;
        this.matUnderside = b.matUnderside;
        this.lobbyWorld = b.lobbyWorld;
        this.lobbyX = b.lobbyX;
        this.lobbyY = b.lobbyY;
        this.lobbyZ = b.lobbyZ;
        this.lobbyYaw = b.lobbyYaw;
        this.lobbyPitch = b.lobbyPitch;
        this.buildLobby = b.buildLobby;
        this.buildCentralLobby = b.buildCentralLobby;
        this.giveLobbyCompass = b.giveLobbyCompass;
        this.lobbyJoinItemSlot = b.lobbyJoinItemSlot;
        this.lobbyJoinItemMaterial = b.lobbyJoinItemMaterial;
        this.proxyLobbyServer = b.proxyLobbyServer;
        this.maxInstances = b.maxInstances;
        this.roundTransitionSeconds = b.roundTransitionSeconds;
        this.shrinkSeconds = b.shrinkSeconds;
        this.announceSeconds = b.announceSeconds;
        this.maceTravelSeconds = b.maceTravelSeconds;
        this.attackSeconds = b.attackSeconds;
        this.endingSeconds = b.endingSeconds;
        this.swapEnabled = b.swapEnabled;
        this.swapEffects = b.swapEffects;
        this.swapItemMaterial = b.swapItemMaterial;
        this.clonesEnabled = b.clonesEnabled;
        this.cloneUpdateIntervalTicks = b.cloneUpdateIntervalTicks;
        this.cloneRenderer = b.cloneRenderer;
        this.cloneHitbox = b.cloneHitbox;
        this.allowForeignDamage = b.allowForeignDamage;
        this.unbreakableMace = b.unbreakableMace;
        this.soundsEnabled = b.soundsEnabled;
        this.particlesEnabled = b.particlesEnabled;
        this.bossBarEnabled = b.bossBarEnabled;
    }

    public Vec2 center() {
        return new Vec2(centerX, centerZ);
    }

    /** Radius of the arena for a given (1-based) round. */
    public double radiusForRound(int round) {
        double radius = startingRadius - (Math.max(1, round) - 1) * shrinkPerRound;
        return Math.max(minRadius, radius);
    }

    public double spawnRadiusFor(double arenaRadius) {
        double radius = arenaRadius - spawnInset;
        return Math.max(2.0, radius);
    }

    /** Applies one administrator-configured arena slot without positional offsets. */
    public ConfigModel withArenaSlot(ArenaSlot slot) {
        Builder b = copyBuilder();
        if (slot.centerConfigured()) {
            b.arenaWorld = slot.world();
            b.centerX = slot.centerX();
            b.centerY = slot.centerY();
            b.centerZ = slot.centerZ();
        }
        if (slot.lobbyConfigured()) {
            b.lobbyWorld = slot.lobbyWorld();
            b.lobbyX = slot.lobbyX();
            b.lobbyY = slot.lobbyY();
            b.lobbyZ = slot.lobbyZ();
            b.lobbyYaw = slot.lobbyYaw();
            b.lobbyPitch = slot.lobbyPitch();
        }
        return new ConfigModel(b);
    }

    private Builder copyBuilder() {
        Builder b = new Builder();
        b.minPlayers = minPlayers; b.maxPlayers = maxPlayers;
        b.startCountdownSeconds = startCountdownSeconds; b.autoStart = autoStart;
        b.allowRepeatAssassin = allowRepeatAssassin;
        b.arenaWorld = arenaWorld; b.centerX = centerX; b.centerY = centerY; b.centerZ = centerZ;
        b.startingRadius = startingRadius; b.shrinkPerRound = shrinkPerRound; b.minRadius = minRadius;
        b.spawnInset = spawnInset; b.floorThickness = floorThickness; b.ringEvery = ringEvery;
        b.clearAboveHeight = clearAboveHeight; b.protectArena = protectArena;
        b.matPrimary = matPrimary; b.matSecondary = matSecondary; b.matRing = matRing;
        b.matCenter = matCenter; b.matCore = matCore; b.matRim = matRim; b.matUnderside = matUnderside;
        b.lobbyWorld = lobbyWorld; b.lobbyX = lobbyX; b.lobbyY = lobbyY; b.lobbyZ = lobbyZ;
        b.lobbyYaw = lobbyYaw; b.lobbyPitch = lobbyPitch; b.buildLobby = buildLobby;
        b.buildCentralLobby = buildCentralLobby; b.giveLobbyCompass = giveLobbyCompass; b.lobbyJoinItemSlot = lobbyJoinItemSlot;
        b.lobbyJoinItemMaterial = lobbyJoinItemMaterial; b.proxyLobbyServer = proxyLobbyServer;
        b.maxInstances = maxInstances;
        b.roundTransitionSeconds = roundTransitionSeconds; b.shrinkSeconds = shrinkSeconds;
        b.announceSeconds = announceSeconds; b.maceTravelSeconds = maceTravelSeconds;
        b.attackSeconds = attackSeconds; b.endingSeconds = endingSeconds;
        b.swapEnabled = swapEnabled; b.swapEffects = swapEffects; b.swapItemMaterial = swapItemMaterial;
        b.clonesEnabled = clonesEnabled; b.cloneUpdateIntervalTicks = cloneUpdateIntervalTicks;
        b.cloneRenderer = cloneRenderer; b.cloneHitbox = cloneHitbox;
        b.allowForeignDamage = allowForeignDamage; b.unbreakableMace = unbreakableMace;
        b.soundsEnabled = soundsEnabled; b.particlesEnabled = particlesEnabled; b.bossBarEnabled = bossBarEnabled;
        return b;
    }

    // ------------------------------------------------------------------ loading

    public static ConfigModel load(ConfigSource src, List<String> warnings) {
        Builder b = new Builder();
        b.minPlayers = intIn(src, warnings, "match.min-players", 4, 4, 8);
        b.maxPlayers = intIn(src, warnings, "match.max-players", 8, 4, 8);
        if (b.maxPlayers < b.minPlayers) {
            warnings.add("match.max-players (" + b.maxPlayers + ") is lower than match.min-players ("
                    + b.minPlayers + "); raising max-players to " + b.minPlayers);
            b.maxPlayers = b.minPlayers;
        }
        b.startCountdownSeconds = intIn(src, warnings, "match.start-countdown-seconds", 30, 3, 600);
        b.autoStart = bool(src, warnings, "match.auto-start", true);
        b.allowRepeatAssassin = bool(src, warnings, "match.allow-repeat-assassin", true);

        b.arenaWorld = world(src, warnings, "arena.world", "world");
        b.centerX = doubleIn(src, warnings, "arena.center.x", 0.5, -30_000_000, 30_000_000);
        b.centerY = doubleIn(src, warnings, "arena.center.y", 100.0, -512, 512);
        b.centerZ = doubleIn(src, warnings, "arena.center.z", 0.5, -30_000_000, 30_000_000);
        b.startingRadius = doubleIn(src, warnings, "arena.starting-radius", 15.0, 4.0, 96.0);
        b.shrinkPerRound = doubleIn(src, warnings, "arena.shrink-per-round", 1.0, 0.0, 8.0);
        b.minRadius = doubleIn(src, warnings, "arena.min-radius", 5.0, 2.0, b.startingRadius);
        if (b.minRadius > b.startingRadius) {
            warnings.add("arena.min-radius cannot exceed arena.starting-radius; using " + b.startingRadius);
            b.minRadius = b.startingRadius;
        }
        b.spawnInset = doubleIn(src, warnings, "arena.spawn-inset", 2.0, 0.0, b.startingRadius - 2.0);
        b.floorThickness = intIn(src, warnings, "arena.floor-thickness", 2, 1, 8);
        b.ringEvery = intIn(src, warnings, "arena.ring-every", 5, 0, 32);
        b.clearAboveHeight = intIn(src, warnings, "arena.clear-above-height", 14, 0, 64);
        b.protectArena = bool(src, warnings, "arena.protect", true);
        b.matPrimary = material(src, warnings, "arena.materials.floor-primary", "QUARTZ_BLOCK");
        b.matSecondary = material(src, warnings, "arena.materials.floor-secondary", "SMOOTH_QUARTZ");
        b.matRing = material(src, warnings, "arena.materials.ring-marker", "LIGHT_BLUE_CONCRETE");
        b.matCenter = material(src, warnings, "arena.materials.center-inlay", "AMETHYST_BLOCK");
        b.matCore = material(src, warnings, "arena.materials.center-core", "SEA_LANTERN");
        b.matRim = material(src, warnings, "arena.materials.rim", "POLISHED_BLACKSTONE");
        b.matUnderside = material(src, warnings, "arena.materials.underside", "SMOOTH_STONE");

        b.lobbyWorld = world(src, warnings, "lobby.world", b.arenaWorld);
        b.lobbyX = doubleIn(src, warnings, "lobby.x", 0.5, -30_000_000, 30_000_000);
        b.lobbyY = doubleIn(src, warnings, "lobby.y", 120.0, -512, 512);
        b.lobbyZ = doubleIn(src, warnings, "lobby.z", 40.5, -30_000_000, 30_000_000);
        b.lobbyYaw = (float) doubleIn(src, warnings, "lobby.yaw", 180.0, -3600, 3600);
        b.lobbyPitch = (float) doubleIn(src, warnings, "lobby.pitch", 0.0, -90, 90);
        b.buildLobby = bool(src, warnings, "lobby.build", true);
        b.buildCentralLobby = bool(src, warnings, "lobby.build-central", true);
        b.giveLobbyCompass = bool(src, warnings, "lobby.give-join-compass", true);
        int legacyCompassSlot = intIn(src, warnings, "lobby.join-item-slot", JOIN_COMPASS_INVENTORY_SLOT, 0, 8);
        if (legacyCompassSlot != JOIN_COMPASS_INVENTORY_SLOT) warnings.add("lobby.join-item-slot is now fixed at inventory slot 0; configured value "
                + legacyCompassSlot + " is ignored");
        b.lobbyJoinItemSlot = JOIN_COMPASS_INVENTORY_SLOT;
        b.lobbyJoinItemMaterial = material(src, warnings, "lobby.join-item-material", "COMPASS");
        b.proxyLobbyServer = proxyLobbyServer(src, warnings);
        b.maxInstances = intIn(src, warnings, "network.max-instances", 8, 1, 64);

        b.roundTransitionSeconds = doubleIn(src, warnings, "timings.round-transition-seconds", 6.0, 0.5, 120);
        b.shrinkSeconds = doubleIn(src, warnings, "timings.shrink-seconds", 2.0, 0.1, 30);
        b.announceSeconds = doubleIn(src, warnings, "timings.assassin-announce-seconds", 2.5, 0.2, 20);
        b.maceTravelSeconds = doubleIn(src, warnings, "timings.mace-travel-seconds", 1.6, 0.2, 10);
        b.attackSeconds = doubleIn(src, warnings, "timings.attack-seconds", 30.0, 5.0, 300);
        b.endingSeconds = doubleIn(src, warnings, "timings.ending-seconds", 8.0, 1.0, 120);

        b.swapEnabled = bool(src, warnings, "swap.enabled", true);
        b.swapEffects = bool(src, warnings, "swap.effects", true);
        b.swapItemMaterial = itemMaterial(src, warnings);

        b.clonesEnabled = bool(src, warnings, "clones.enabled", true);
        b.cloneUpdateIntervalTicks = intIn(src, warnings, "clones.update-interval-ticks", 1, 1, 10);
        b.cloneRenderer = renderer(src, warnings);
        b.cloneHitbox = bool(src, warnings, "clones.hitbox", true);

        b.allowForeignDamage = bool(src, warnings, "combat.allow-foreign-damage", false);

        b.unbreakableMace = bool(src, warnings, "items.unbreakable-mace", true);
        b.soundsEnabled = bool(src, warnings, "ui.sounds", true);
        b.particlesEnabled = bool(src, warnings, "ui.particles", true);
        b.bossBarEnabled = bool(src, warnings, "ui.bossbar", true);
        return new ConfigModel(b);
    }

    private static boolean bad(ConfigSource src, List<String> warnings, String path, String expected,
                               Object value, String fallbackDescription) {
        if (value != null && !expected.isEmpty()) {
            warnings.add("Invalid value for '" + path + "' (" + value + "): expected " + expected
                    + ". Using " + fallbackDescription + ".");
        }
        return true;
    }

    private static int intIn(ConfigSource src, List<String> warnings, String path, int fallback,
                             int min, int max) {
        Object raw = src.raw(path);
        int value = src.getInt(path, fallback);
        if (raw == null) {
            if (src.isSet(path)) {
                bad(src, warnings, path, "an integer", raw, String.valueOf(fallback));
            }
            return fallback;
        }
        if (!(raw instanceof Number)) {
            bad(src, warnings, path, "an integer", raw, String.valueOf(fallback));
            return fallback;
        }
        if (value < min || value > max) {
            int clamped = Math.max(min, Math.min(max, value));
            warnings.add("Value '" + path + "'=" + value + " is outside [" + min + ", " + max
                    + "]; using " + clamped + ".");
            return clamped;
        }
        return value;
    }

    private static double doubleIn(ConfigSource src, List<String> warnings, String path, double fallback,
                                   double min, double max) {
        Object raw = src.raw(path);
        double value = src.getDouble(path, fallback);
        if (raw == null) {
            if (src.isSet(path)) {
                bad(src, warnings, path, "a number", raw, String.valueOf(fallback));
            }
            return fallback;
        }
        if (!(raw instanceof Number)) {
            bad(src, warnings, path, "a number", raw, String.valueOf(fallback));
            return fallback;
        }
        if (Double.isNaN(value) || value < min || value > max) {
            double clamped = Math.max(min, Math.min(max, value));
            warnings.add("Value '" + path + "'=" + value + " is outside [" + min + ", " + max
                    + "]; using " + clamped + ".");
            return clamped;
        }
        return value;
    }

    private static boolean bool(ConfigSource src, List<String> warnings, String path, boolean fallback) {
        Object raw = src.raw(path);
        if (raw == null) {
            if (src.isSet(path)) {
                bad(src, warnings, path, "true/false", "null", String.valueOf(fallback));
            }
            return fallback;
        }
        if (raw instanceof Boolean bool) {
            return bool;
        }
        if (raw instanceof String text && (text.equalsIgnoreCase("true") || text.equalsIgnoreCase("false"))) {
            return Boolean.parseBoolean(text);
        }
        bad(src, warnings, path, "true/false", raw, String.valueOf(fallback));
        return fallback;
    }

    private static String world(ConfigSource src, List<String> warnings, String path, String fallback) {
        String value = src.getString(path, fallback);
        if (value == null || value.isBlank()) {
            warnings.add("Value '" + path + "' is empty; using '" + fallback + "'.");
            return fallback;
        }
        return value.trim();
    }

    private static String proxyLobbyServer(ConfigSource src, List<String> warnings) {
        String value = src.getString("network.lobby-server", "");
        if (value == null || value.isBlank()) {
            return "";
        }
        String normalized = value.trim();
        if (!dev.maceroulette.network.ProxyServerName.isValid(normalized)) {
            warnings.add("Invalid value for 'network.lobby-server': expected a proxy server label "
                    + "(letters, digits, '_' or '-'; no address/port). Remote lobby transfer is disabled.");
            return "";
        }
        return normalized;
    }

    private static String material(ConfigSource src, List<String> warnings, String path, String fallback) {
        String value = src.getString(path, fallback);
        if (value == null || value.isBlank()) {
            warnings.add("Value '" + path + "' is empty; using " + fallback + ".");
            return fallback;
        }
        return value.trim().toUpperCase(Locale.ROOT);
    }

    /** Default material of the swap item: visually distinct and with no vanilla right-click use. */
    public static final String DEFAULT_SWAP_ITEM_MATERIAL = "ECHO_SHARD";

    /**
     * Reads {@code swap.item-material}. The value is normalised to upper case and only
     * {@code [A-Z0-9_]} is accepted, so a typo can never turn into an arbitrary string; whether the
     * name is a real item is decided by {@code ItemFactory}, which has access to the Bukkit API.
     */
    private static String itemMaterial(ConfigSource src, List<String> warnings) {
        String value = src.getString("swap.item-material", DEFAULT_SWAP_ITEM_MATERIAL);
        if (value == null) {
            return DEFAULT_SWAP_ITEM_MATERIAL;
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        if (!normalized.matches("[A-Z0-9_]+")) {
            warnings.add("Invalid value for 'swap.item-material' (" + value
                    + "): expected a Bukkit item name such as " + DEFAULT_SWAP_ITEM_MATERIAL
                    + ". Using " + DEFAULT_SWAP_ITEM_MATERIAL + ".");
            return DEFAULT_SWAP_ITEM_MATERIAL;
        }
        return normalized;
    }

    private static String renderer(ConfigSource src, List<String> warnings) {
        String value = src.getString("clones.renderer", "auto");
        if (value == null) {
            return "auto";
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        if (!RENDERERS.contains(normalized)) {
            warnings.add("Unknown clones.renderer '" + value + "'; expected one of " + new ArrayList<>(RENDERERS)
                    + ". Using 'auto'.");
            return "auto";
        }
        return normalized;
    }

    private static final class Builder {
        int minPlayers;
        int maxPlayers;
        int startCountdownSeconds;
        boolean autoStart;
        boolean allowRepeatAssassin;
        String arenaWorld;
        double centerX;
        double centerY;
        double centerZ;
        double startingRadius;
        double shrinkPerRound;
        double minRadius;
        double spawnInset;
        int floorThickness;
        int ringEvery;
        int clearAboveHeight;
        boolean protectArena;
        String matPrimary;
        String matSecondary;
        String matRing;
        String matCenter;
        String matCore;
        String matRim;
        String matUnderside;
        String lobbyWorld;
        double lobbyX;
        double lobbyY;
        double lobbyZ;
        float lobbyYaw;
        float lobbyPitch;
        boolean buildLobby;
        boolean buildCentralLobby;
        boolean giveLobbyCompass;
        int lobbyJoinItemSlot;
        String lobbyJoinItemMaterial;
        String proxyLobbyServer;
        int maxInstances;
        double roundTransitionSeconds;
        double shrinkSeconds;
        double announceSeconds;
        double maceTravelSeconds;
        double attackSeconds;
        double endingSeconds;
        boolean swapEnabled;
        boolean swapEffects;
        String swapItemMaterial;
        boolean clonesEnabled;
        int cloneUpdateIntervalTicks;
        String cloneRenderer;
        boolean cloneHitbox;
        boolean allowForeignDamage;
        boolean unbreakableMace;
        boolean soundsEnabled;
        boolean particlesEnabled;
        boolean bossBarEnabled;
    }
}
