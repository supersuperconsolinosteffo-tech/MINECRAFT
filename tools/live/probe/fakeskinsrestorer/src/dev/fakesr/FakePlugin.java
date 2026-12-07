package dev.fakesr;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * A throw-away stand-in for the SkinsRestorer *plugin* (never shipped).
 *
 * <p>It exists so the optional integration can be exercised on a host that cannot download the real
 * plugin: it registers itself under the name {@code SkinsRestorer}, exposes
 * {@code SkinsRestorerProvider.get()} with the API-15 shapes the real plugin has, and lets a test
 * give a player a signed skin that exists <em>only</em> in the skin storage - not on the player's
 * GameProfile. If a clone wears that skin, the integration supplied it.</p>
 *
 * <p>Commands (op only): {@code /ssskin <player> <base64> [signature]},
 * {@code /clearsskin <player>}, {@code /ssskininfo <player>}.</p>
 */
public final class FakePlugin extends JavaPlugin {

    private static final Map<UUID, String[]> SKINS = new HashMap<>();
    private static FakePlugin instance;

    public static FakePlugin get() {
        return instance;
    }

    public static void setSkin(UUID uuid, String value, String signature) {
        SKINS.put(uuid, new String[]{value, signature});
    }

    public static void clear(UUID uuid) {
        SKINS.remove(uuid);
    }

    public static Optional<Object> skinOf(UUID uuid) {
        String[] skin = SKINS.get(uuid);
        return skin == null ? Optional.empty() : Optional.of(new SkinProperty(skin[0], skin[1]));
    }

    /** Mirrors net.skinsrestorer.api.property.SkinProperty (Lombok getters, as in API 15). */
    public static final class SkinProperty {
        private final String value;
        private final String signature;

        SkinProperty(String value, String signature) {
            this.value = value;
            this.signature = signature;
        }

        public String getValue() {
            return value;
        }

        public String getSignature() {
            return signature;
        }
    }

    /** Mirrors net.skinsrestorer.api.VersionProvider. */
    public static final class VersionProvider {
        private final String version = "15.12.6-fake";

        public boolean isCompatibleWith(String major) {
            return version.startsWith(major + ".");
        }

        @Override
        public String toString() {
            return version;
        }
    }

    /** Mirrors net.skinsrestorer.api.storage.PlayerStorage#getSkinOfPlayer(UUID). */
    public static final class PlayerStorage {
        public Optional<Object> getSkinOfPlayer(UUID uuid) {
            return skinOf(uuid);
        }
    }

    @Override
    public void onEnable() {
        instance = this;
        net.skinsrestorer.api.SkinsRestorerProvider.setApi(new FakeApi());
        getLogger().info("fake SkinsRestorer API ready (stand-in for tests only)");
    }

    @Override
    public void onDisable() {
        instance = null;
    }

    /** Mirrors net.skinsrestorer.api.SkinsRestorer (only the parts the integration uses). */
    public static final class FakeApi {
        private final PlayerStorage storage = new PlayerStorage();
        private final VersionProvider version = new VersionProvider();

        public PlayerStorage getPlayerStorage() {
            return storage;
        }

        public VersionProvider getVersionProvider() {
            return version;
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.isOp() && !(sender instanceof org.bukkit.command.ConsoleCommandSender)) {
            sender.sendMessage("op only");
            return true;
        }
        if (args.length < 1) {
            sender.sendMessage("usage: /" + label + " <player> [base64] [signature]");
            return true;
        }
        Player player = Bukkit.getPlayerExact(args[0]);
        if (player == null) {
            sender.sendMessage("no such player");
            return true;
        }
        switch (command.getName().toLowerCase(java.util.Locale.ROOT)) {
            case "ssskin" -> {
                if (args.length < 2) {
                    sender.sendMessage("usage: /ssskin <player> <base64> [signature]");
                    return true;
                }
                setSkin(player.getUniqueId(), args[1], args.length > 2 ? args[2] : "fake-signature");
                getLogger().info("[fakesr] stored a " + args[1].length() + "-char signed skin for "
                        + player.getName());
                sender.sendMessage("stored a skin for " + player.getName());
            }
            case "clearsskin" -> {
                clear(player.getUniqueId());
                getLogger().info("[fakesr] cleared the stored skin of " + player.getName());
                sender.sendMessage("cleared the skin of " + player.getName());
            }
            case "ssskininfo" -> sender.sendMessage("stored skin: "
                    + skinOf(player.getUniqueId()).map(s -> "yes").orElse("no"));
            default -> sender.sendMessage("unknown command");
        }
        return true;
    }
}
