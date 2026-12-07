package net.skinsrestorer.api;

/**
 * Stand-in with the same class name and entry point as the real provider (API 15).
 * Serves the API object of the fake SkinsRestorer plugin (tests only, never shipped).
 */
public final class SkinsRestorerProvider {

    private static Object api;

    private SkinsRestorerProvider() {
    }

    public static void setApi(Object value) {
        api = value;
    }

    public static Object get() {
        if (api == null) {
            throw new IllegalStateException("SkinsRestorer API is not enabled!");
        }
        return api;
    }
}
