package dev.maceroulette.game.clone;

import java.util.UUID;

/**
 * Where the clone's skin can come from, and in which order.
 *
 * <p>A clone is a fake player: the client paints it from the {@code textures} property that was in
 * the profile announced for it. The property has to be the one the player is <em>actually wearing
 * on this server</em>, which is not necessarily the one in the login profile:</p>
 *
 * <ul>
 *   <li>an <strong>offline-mode</strong> server has no Mojang profile at all, so every player's
 *       login profile carries no textures - unless a skin plugin put one there;</li>
 *   <li><strong>SkinsRestorer</strong> (and similar plugins) resolve a skin per player and apply it
 *       after login, so the live profile can be replaced at any moment;</li>
 *   <li>on <strong>online-mode</strong> servers behind a proxy, the login profile may already be
 *       the correct, signed property.</li>
 * </ul>
 *
 * <p>The sources are therefore consulted in this order and the first one with a usable
 * (value <em>and</em> signature) property wins:</p>
 *
 * <ol>
 *   <li>{@link #PLUGIN_API} - a skin plugin's public API (SkinsRestorer), invoked reflectively so
 *       the plugin stays optional and is never a compile-time dependency;</li>
 *   <li>{@link #LIVE_PROFILE} - the textures property currently on the player's server-side
 *       {@code GameProfile} (this also reflects an applied SkinsRestorer skin);</li>
 *   <li>{@link #BUKKIT_PROFILE} - {@code Player#getPlayerProfile()} (Paper's API copy);</li>
 *   <li>{@link #NONE} - fall back to the default skin.</li>
 * </ol>
 */
public enum SkinSource {

    /** A skin plugin's API returned a signed property for the player. */
    PLUGIN_API("plugin API"),

    /** The textures property that is on the player's live server-side GameProfile. */
    LIVE_PROFILE("live profile"),

    /** The textures property from {@code Player#getPlayerProfile()}. */
    BUKKIT_PROFILE("player profile"),

    /** No signed textures property is available: the clone uses the default skin. */
    NONE("none");

    private final String label;

    SkinSource(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /**
     * A skin property as it is needed to build a profile: name, Base64 value and signature.
     *
     * <p>Both the value and the signature are kept exactly as the source produced them. Re-encoding
     * the value or dropping the signature makes the client refuse the texture (the signature is
     * what authenticates the JSON), so nothing here is ever normalised.</p>
     */
    public record SkinProperty(String name, String value, String signature, SkinSource source) {

        /** A property is only usable if it is a named, non-empty, signed {@code textures} entry. */
        public boolean usable() {
            return "textures".equals(name)
                    && value != null && !value.isBlank()
                    && signature != null && !signature.isBlank();
        }

        /** Short, log-safe description (never the payload itself). */
        public String describe() {
            return source.label() + ", value=" + (value == null ? 0 : value.length())
                    + " chars, signed=" + (signature != null && !signature.isBlank())
                    + ", model=" + model();
        }

        /**
         * The skin model encoded in the payload ({@code classic} or {@code slim}), or
         * {@code "unknown"} when the payload cannot be decoded. Diagnostic only.
         */
        public String model() {
            try {
                byte[] decoded = java.util.Base64.getDecoder().decode(value);
                String json = new String(decoded, java.nio.charset.StandardCharsets.UTF_8);
                int model = json.indexOf("\"model\"");
                if (model < 0) {
                    return "classic"; // Mojang omits the field for the classic model
                }
                int start = json.indexOf('"', json.indexOf(':', model) + 1);
                int end = start < 0 ? -1 : json.indexOf('"', start + 1);
                return start < 0 || end < 0 ? "unknown" : json.substring(start + 1, end);
            } catch (RuntimeException ex) {
                return "unknown";
            }
        }
    }

    /** Placeholder owner used when describing a property that is not tied to a player. */
    static UUID noOwner() {
        return new UUID(0L, 0L);
    }
}
