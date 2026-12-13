package dev.maceroulette.game.clone;

import dev.maceroulette.game.clone.SkinSource.SkinProperty;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Level;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Finds out which skin a player is really wearing, and remembers what is known about it.
 *
 * <p>Three things happen here:</p>
 *
 * <ol>
 *   <li><strong>Discovery</strong> - the first time a clone needs a skin, the resolver looks for a
 *       skin plugin (SkinsRestorer) and caches whether its API is reachable. The plugin is
 *       <em>optional</em>: nothing is compiled against it, it is loaded with
 *       {@code softdepend: [SkinsRestorer]}, and every call goes through reflection so its absence
 *       cannot break anything.</li>
 *   <li><strong>Resolution</strong> - a player's skin is read from the API if present, otherwise
 *       from the live {@code GameProfile}, otherwise from {@code Player#getPlayerProfile()}. The
 *       first usable (signed) property wins, and the source is recorded for the logs.</li>
 *   <li><strong>Caching</strong> - resolution is cheap but not free, and a clone is (re)created
 *       once per round and once per match. The result is cached per player + skin generation; the
 *       cache is dropped when the player's profile changes (a join, a skin-plugin event) or when
 *       the configured lifetime expires.</li>
 * </ol>
 *
 * <p><strong>Threading.</strong> The SkinsRestorer API distinguishes storage reads (local, cheap)
 * from account lookups ({@code DataRequestException}, may perform a network request). Only
 * {@code PlayerStorage#getSkinOfPlayer(UUID)} - the storage read - is ever called, and it is only
 * called for players whose integration reported a skin. Everything runs on the server thread, in
 * the same tick that builds the clone profile; nothing here can block on the network.</p>
 */
public final class PlayerSkinResolver {

    /**
     * How long a resolved skin is trusted before it is read again.
     *
     * <p>Short on purpose: a player can change skin at any moment (the skin plugin's command, an
     * admin, another plugin). The cache exists to avoid re-reading the profile several times in the
     * same tick, not to remember a decision - and it is additionally keyed on the profile, see
     * {@link #fingerprint(Object)}.</p>
     */
    private static final long CACHE_MILLIS = 1_000L;

    private final JavaPlugin plugin;

    /** Cached result per player. */
    private final java.util.Map<UUID, Cached> cache = new java.util.HashMap<>();

    private boolean discoveryDone;
    private boolean skinsRestorerEnabled;
    private Object skinsRestorer;      // net.skinsrestorer.api.SkinsRestorer
    private Object playerStorage;      // net.skinsrestorer.api.storage.PlayerStorage
    private String integrationStatus = "not checked yet";
    private int apiHits;
    private int apiMisses;
    private int apiErrors;

    public PlayerSkinResolver(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ discovery

    /**
     * Looks for a skin plugin once and remembers the outcome.
     *
     * <p>Called lazily from the first resolution and eagerly at startup so the log states whether
     * the integration is active before the first match, not in the middle of one.</p>
     */
    public synchronized void discover() {
        if (discoveryDone) {
            return;
        }
        discoveryDone = true;
        org.bukkit.plugin.Plugin installed = plugin.getServer().getPluginManager()
                .getPlugin("SkinsRestorer");
        if (installed == null) {
            integrationStatus = "not installed (native profile fallback)";
            return;
        }
        if (!installed.isEnabled()) {
            integrationStatus = "installed but disabled (native profile fallback)";
            return;
        }
        try {
            // SkinsRestorerProvider.get() throws IllegalStateException when the API is unavailable
            // (for example a backend with proxy API mode but no shared storage). That is a normal,
            // recoverable condition: fall back to the native profile.
            Class<?> provider = Class.forName("net.skinsrestorer.api.SkinsRestorerProvider");
            Object api = provider.getMethod("get").invoke(null);
            if (api == null) {
                integrationStatus = "installed but its API is not available (native profile fallback)";
                return;
            }
            Object storage = api.getClass().getMethod("getPlayerStorage").invoke(api);
            if (storage == null) {
                integrationStatus = "installed but PlayerStorage is unavailable (native profile fallback)";
                return;
            }
            // API 15 exposes version checks as static helpers on VersionProvider; it is not
            // an instance returned from SkinsRestorer. Keep this reflective so the API stays optional.
            Class<?> versionProvider = Class.forName("net.skinsrestorer.api.VersionProvider", true,
                    provider.getClassLoader());
            String versionText = String.valueOf(versionProvider.getMethod("getVersion").invoke(null));
            Object compatible = versionProvider.getMethod("isCompatibleWith", String.class)
                    .invoke(null, "15");
            if (Boolean.FALSE.equals(compatible)) {
                integrationStatus = "installed but API " + versionText
                        + " is not compatible with API 15 (native profile fallback)";
                return;
            }
            skinsRestorer = api;
            playerStorage = storage;
            skinsRestorerEnabled = true;
            integrationStatus = "active (API " + versionText + ")";
            plugin.getLogger().info("[clones] SkinsRestorer integration: " + integrationStatus
                    + " - clone skins come from its player skins.");
        } catch (ClassNotFoundException ex) {
            integrationStatus = "installed but the API classes are missing (native profile fallback)";
            plugin.getLogger().warning("[clones] SkinsRestorer discovery: " + ex);
        } catch (IllegalStateException ex) {
            integrationStatus = "installed but the API is not initialised (native profile fallback): "
                    + ex.getMessage();
        } catch (Throwable t) {
            Throwable cause = t instanceof java.lang.reflect.InvocationTargetException inv
                    && inv.getCause() != null ? inv.getCause() : t;
            integrationStatus = "installed but the API could not be reached: "
                    + cause.getClass().getSimpleName() + ": " + cause.getMessage()
                    + " (native profile fallback)";
            plugin.getLogger().log(Level.WARNING, "[clones] SkinsRestorer discovery failed", cause);
        }
        if (!skinsRestorerEnabled) {
            plugin.getLogger().info("[clones] SkinsRestorer: " + integrationStatus);
        }
    }

    /** Whether the optional, version-checked SkinRestorer API is available. */
    public boolean skinRestorerAvailable() {
        discover();
        return skinsRestorerEnabled;
    }

    /**
     * Resolve a premium Minecraft username or UUID through SkinRestorer API 15's supported
     * {@code MojangAPI#getSkin(String)} method. This method may perform network I/O and must be
     * called off the server thread. Its signed property can then be persisted for NPC rendering.
     */
    public synchronized Optional<SkinProperty> lookupNamedSkin(String usernameOrUuid) throws Exception {
        discover();
        if (!skinsRestorerEnabled || skinsRestorer == null) return Optional.empty();
        try {
            ClassLoader loader = skinsRestorer.getClass().getClassLoader();
            Class<?> apiType = Class.forName("net.skinsrestorer.api.SkinsRestorer", true, loader);
            Object mojang = apiType.getMethod("getMojangAPI").invoke(skinsRestorer);
            if (mojang == null) return Optional.empty();
            Class<?> mojangType = Class.forName("net.skinsrestorer.api.connections.MojangAPI", true, loader);
            Object result = mojangType.getMethod("getSkin", String.class).invoke(mojang, usernameOrUuid);
            if (!(result instanceof Optional<?> optional) || optional.isEmpty()) return Optional.empty();
            Object data = optional.get();
            Object property = data.getClass().getMethod("getSkinProperty").invoke(data);
            if (property == null) return Optional.empty();
            Class<?> propertyType = Class.forName("net.skinsrestorer.api.property.SkinProperty", true, loader);
            String value = String.valueOf(propertyType.getMethod("getValue").invoke(property));
            String signature = String.valueOf(propertyType.getMethod("getSignature").invoke(property));
            SkinProperty resolved = new SkinProperty("textures", value, signature, SkinSource.PLUGIN_API);
            return resolved.usable() ? Optional.of(resolved) : Optional.empty();
        } catch (java.lang.reflect.InvocationTargetException invocation) {
            Throwable cause = invocation.getCause();
            if (cause instanceof Exception exception) throw exception;
            throw invocation;
        }
    }

    // ------------------------------------------------------------------ resolution

    /** What is known about a player's current skin. */
    public record Result(SkinProperty property, String detail) {

        public boolean hasSkin() {
            return property != null && property.usable();
        }

        public SkinSource source() {
            return property == null ? SkinSource.NONE : property.source();
        }
    }

    /**
     * Resolves the skin of {@code player} and records the outcome for the clone diagnostics.
     *
     * @param liveProfile the player's server-side {@code GameProfile} (may be {@code null})
     * @param bukkitProfile {@code Player#getPlayerProfile()} (may be {@code null})
     */
    public synchronized Result resolve(Player player, Object liveProfile, Object bukkitProfile) {
        discover();
        UUID uuid = player.getUniqueId();
        Cached cached = cache.get(uuid);
        long now = System.currentTimeMillis();
        // Three things invalidate an entry: an explicit invalidation (join, skin event), the age
        // limit, and - most importantly - a change of the profile the entry was derived from. The
        // last one is why a skin applied a second after the clone was created is picked up on the
        // next tick instead of being ignored for the rest of the cache lifetime.
        String fingerprint = fingerprint(player, liveProfile, bukkitProfile);
        if (cached != null && cached.generation == generation(uuid)
                && cached.fingerprint.equals(fingerprint)
                && now - cached.at <= CACHE_MILLIS) {
            return cached.result;
        }
        Result result = read(player, liveProfile, bukkitProfile);
        cache.put(uuid, new Cached(result, now, generation(uuid), fingerprint));
        // The lookup runs every couple of seconds for every clone, so the line is only written when
        // the answer actually changed - otherwise a quiet match fills the log with the same line.
        String described = result.source().label() + " -> " + (result.hasSkin()
                ? "signed textures, " + result.property().describe()
                : result.detail());
        if (!described.equals(lastLookupLog.get(uuid))) {
            lastLookupLog.put(uuid, described);
            plugin.getLogger().info("[clones] skin lookup for " + player.getName() + ": " + described);
        }
        return result;
    }

    private Result read(Player player, Object liveProfile, Object bukkitProfile) {
        List<String> notes = new ArrayList<>();
        for (SkinProperty property : candidates(player, liveProfile, bukkitProfile, notes)) {
            if (property.usable()) {
                return new Result(property, property.describe());
            }
            notes.add(property.source().label() + "=" + unusableReason(property));
        }
        String why = plugin.getServer().getOnlineMode()
                ? "the player has no Mojang skin"
                : "the server is offline-mode and no skin plugin supplied one";
        String detail = "default (no signed textures property - " + why + ")";
        if (!notes.isEmpty()) {
            detail += " [" + String.join(", ", notes) + "]";
        }
        return new Result(null, detail);
    }

    private static String unusableReason(SkinProperty property) {
        if (property.value() == null || property.value().isBlank()) {
            return "no value";
        }
        if (property.signature() == null || property.signature().isBlank()) {
            return "unsigned";
        }
        return "not a " + property.name() + " property";
    }

    /** Every place a skin could come from, in priority order, including unusable ones. */
    private List<SkinProperty> candidates(Player player, Object liveProfile, Object bukkitProfile,
                                          List<String> notes) {
        List<SkinProperty> out = new ArrayList<>(4);
        out.addAll(fromPluginApi(player, notes));
        SkinProperty live = fromGameProfile(liveProfile, SkinSource.LIVE_PROFILE);
        if (live != null) {
            out.add(live);
        }
        SkinProperty bukkit = fromGameProfile(bukkitProfile, SkinSource.BUKKIT_PROFILE);
        if (bukkit != null) {
            out.add(bukkit);
        }
        return out;
    }

    /**
     * Reads the player's skin from the skin plugin's storage.
     *
     * <p>Only {@code PlayerStorage#getSkinOfPlayer(UUID)} is used: it reads the skin the plugin has
     * already resolved and stored for the player. {@code getSkinForPlayer(...)} is deliberately not
     * used because it can perform a Mojang request and is documented to throw for that reason.</p>
     */
    private List<SkinProperty> fromPluginApi(Player player, List<String> notes) {
        if (!skinsRestorerEnabled || playerStorage == null) {
            return List.of();
        }
        try {
            Object value = playerStorage.getClass()
                    .getMethod("getSkinOfPlayer", UUID.class)
                    .invoke(playerStorage, player.getUniqueId());
            if (!(value instanceof Optional<?> optional)) {
                notes.add("plugin API=unexpected result");
                apiMisses++;
                return List.of();
            }
            if (optional.isEmpty()) {
                apiMisses++;
                notes.add("plugin API=no stored skin");
                return List.of();
            }
            Object skinProperty = optional.get();
            Object propertyValue = skinProperty.getClass().getMethod("getValue").invoke(skinProperty);
            Object propertySignature = skinProperty.getClass().getMethod("getSignature")
                    .invoke(skinProperty);
            apiHits++;
            return List.of(new SkinProperty("textures",
                    propertyValue == null ? null : String.valueOf(propertyValue),
                    propertySignature == null ? null : String.valueOf(propertySignature),
                    SkinSource.PLUGIN_API));
        } catch (java.lang.reflect.InvocationTargetException ex) {
            apiErrors++;
            notes.add("plugin API=" + ex.getCause().getClass().getSimpleName());
            plugin.getLogger().log(Level.FINE, "[clones] SkinsRestorer getSkinOfPlayer failed", ex);
            return List.of();
        } catch (Throwable t) {
            apiErrors++;
            notes.add("plugin API=" + t.getClass().getSimpleName());
            plugin.getLogger().log(Level.FINE, "[clones] SkinsRestorer lookup failed", t);
            return List.of();
        }
    }

    /**
     * Reads the {@code textures} property out of a {@code GameProfile} (or Paper's
     * {@code PlayerProfile}, which exposes the same {@code getProperties()} contract).
     */
    private SkinProperty fromGameProfile(Object profile, SkinSource source) {
        if (profile == null) {
            return null;
        }
        try {
            Object properties = profile.getClass().getMethod("getProperties").invoke(profile);
            if (properties == null) {
                return null;
            }
            // authlib 6: PropertyMap (a Multimap) - entries(); older shapes: Iterable<Property>.
            Iterable<?> iterable;
            try {
                Object entries = properties.getClass().getMethod("get", Object.class)
                        .invoke(properties, "textures");
                if (entries instanceof Iterable<?> values) {
                    iterable = values.iterator().hasNext()
                            ? values
                            : null;
                } else {
                    iterable = null;
                }
            } catch (NoSuchMethodException ex) {
                iterable = properties instanceof Iterable<?> values ? values : null;
            }
            if (iterable == null) {
                return null;
            }
            for (Object property : iterable) {
                Object value = property;
                if (property instanceof java.util.Map.Entry<?, ?> entry) {
                    value = entry.getValue();
                }
                String name = propertyAccessor(value, "name");
                if (!"textures".equals(name)) {
                    continue;
                }
                String textureValue = propertyAccessor(value, "value");
                String signature = propertyAccessor(value, "signature");
                if (textureValue == null || textureValue.isBlank()) {
                    return null;
                }
                return new SkinProperty(name, textureValue, signature, source);
            }
        } catch (Throwable t) {
            plugin.getLogger().log(Level.FINE, "[clones] could not read a profile texture", t);
        }
        return null;
    }

    /**
     * Reads a field of an authlib {@code Property}.
     *
     * <p>authlib 6 turned {@code Property} into a record with {@code name()}/{@code value()}/
     * {@code signature()}, while every older version used {@code getName()}/{@code getValue()}/
     * {@code getSignature()}. Asking for the wrong one silently returns {@code null}, which is how
     * an earlier version of this code produced nameless properties, so both shapes are tried.</p>
     */
    private static String propertyAccessor(Object property, String name) {
        if (property == null) {
            return null;
        }
        String capitalised = Character.toUpperCase(name.charAt(0)) + name.substring(1);
        for (String method : List.of(name, "get" + capitalised, "has" + capitalised)) {
            try {
                Object value = property.getClass().getMethod(method).invoke(property);
                if (value instanceof String text) {
                    return text;
                }
            } catch (NoSuchMethodException ex) {
                // try the next shape
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ cache control

    private final java.util.Map<UUID, Integer> generations = new java.util.HashMap<>();
    /** Last lookup line per player, so a periodic re-check does not repeat an unchanged result. */
    private final java.util.Map<UUID, String> lastLookupLog = new java.util.HashMap<>();

    private int generation(UUID uuid) {
        return generations.getOrDefault(uuid, 0);
    }

    /** Forgets a player's cached skin (join, skin change, match start). */
    public synchronized void invalidate(UUID uuid) {
        cache.remove(uuid);
        generations.merge(uuid, 1, Integer::sum);
    }

    public synchronized void invalidateAll() {
        cache.clear();
        generations.replaceAll((uuid, value) -> value + 1);
    }

    // ------------------------------------------------------------------ diagnostics

    public synchronized String status() {
        discover();
        return integrationStatus + (skinsRestorerEnabled
                ? " [hits=" + apiHits + ", misses=" + apiMisses + ", errors=" + apiErrors + "]"
                : "");
    }

    public synchronized boolean skinsRestorerActive() {
        discover();
        return skinsRestorerEnabled;
    }

    private record Cached(Result result, long at, int generation, String fingerprint) {
    }

    /**
     * A cheap, exact fingerprint of everything a skin decision depends on: the {@code textures}
     * value and signature on both profiles.
     *
     * <p>Only the texture is included, never the whole profile: a profile changes on every join
     * (timestamps, unrelated properties) and that would defeat the cache entirely.</p>
     */
    private String fingerprint(Player player, Object liveProfile, Object bukkitProfile) {
        return textureOf(liveProfile) + "|" + textureOf(bukkitProfile) + "|" + pluginTexture(player);
    }

    /**
     * The skin plugin's current value for a player, or {@code "-"}.
     *
     * <p>Read through the same cheap {@code getSkinOfPlayer} call the resolution itself uses (a
     * memory read, not a Mojang request); the call is repeated rather than cached because the point
     * here is to notice that the stored skin changed.</p>
     */
    private String pluginTexture(Player player) {
        List<String> ignored = new ArrayList<>();
        List<SkinProperty> fromApi = fromPluginApi(player, ignored);
        if (fromApi.isEmpty()) {
            return "-";
        }
        SkinProperty property = fromApi.get(0);
        return property.value() + "+" + (property.signature() == null ? "" : property.signature().length());
    }

    /** {@code value + signature} of the {@code textures} entry of a profile, or {@code "-"}. */
    private String textureOf(Object profile) {
        SkinProperty property = fromGameProfile(profile, SkinSource.LIVE_PROFILE);
        return property == null ? "-" : property.value() + "+" + (property.signature() == null ? ""
                : property.signature().length());
    }
}
