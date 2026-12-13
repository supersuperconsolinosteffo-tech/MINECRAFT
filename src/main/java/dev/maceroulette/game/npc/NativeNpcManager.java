package dev.maceroulette.game.npc;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.game.clone.NativeNpcRenderer;
import dev.maceroulette.game.clone.PlayerSkinResolver;
import dev.maceroulette.game.clone.SkinSource;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.regex.Pattern;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.NamespacedKey;
import org.bukkit.scheduler.BukkitTask;

/** One persistent native player-look NPC, rendered by packets with a real server Interaction hit target. */
public final class NativeNpcManager implements Listener {
    private static final String ROOT = "native-npc";
    private static final Pattern SKIN_NAME = Pattern.compile("[A-Za-z0-9_]{3,16}");
    private static final Pattern UUID_TEXT = Pattern.compile(
            "(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}|[0-9a-f]{32}");

    private final MaceRoulettePlugin plugin;
    private final NativeNpcRenderer renderer;
    private final PlayerSkinResolver skinResolver;
    private final NamespacedKey markerKey;
    private final Set<UUID> renderedViewers = new HashSet<>();
    private Interaction hitbox;
    private BukkitTask refreshTask;
    private BukkitTask skinLookupTask;
    private long creationToken;
    private boolean creationPending;
    private volatile boolean shuttingDown;

    public NativeNpcManager(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
        renderer = new NativeNpcRenderer(plugin);
        skinResolver = new PlayerSkinResolver(plugin);
        markerKey = new NamespacedKey(plugin, "native_selector_npc");
    }

    public void start() {
        skinResolver.skinRestorerAvailable(); // log/validate the optional API before an admin requests a skin
        loadConfiguredNpc();
        refreshTask = Bukkit.getScheduler().runTaskTimer(plugin, this::refreshViewers, 20L, 20L);
    }

    public static boolean validSkinIdentifier(String input) {
        return input != null && (SKIN_NAME.matcher(input).matches() || UUID_TEXT.matcher(input).matches());
    }

    public static boolean validNpcName(String input) {
        return input != null && SKIN_NAME.matcher(input).matches();
    }

    public void create(Player owner, String name, String skinId) {
        if (!owner.hasPermission("maceroulette.admin.setup")) {
            plugin.ui().send(owner, "admin.no-permission");
            return;
        }
        if (!validNpcName(name)) {
            owner.sendMessage(plugin.messages().prefixed("npc.invalid-name"));
            return;
        }
        if (!validSkinIdentifier(skinId)) {
            owner.sendMessage(plugin.messages().prefixed("npc.invalid-skin-id"));
            return;
        }
        if (plugin.getConfig().getBoolean(ROOT + ".enabled", false) || hitbox != null || creationPending) {
            owner.sendMessage(plugin.messages().prefixed("npc.already-exists"));
            return;
        }
        if (!renderer.available()) {
            owner.sendMessage(plugin.messages().prefixed("npc.packet-unavailable"));
            return;
        }
        Location exact = owner.getLocation().clone();
        if (exact.getWorld() == null) {
            owner.sendMessage(plugin.messages().prefixed("npc.invalid-location"));
            return;
        }
        if (!skinResolver.skinRestorerAvailable()) {
            persistAndSpawn(owner, name, skinId, exact, null, "npc.created-default-skin");
            return;
        }
        owner.sendMessage(plugin.messages().prefixed("npc.skin-loading", "skin", skinId));
        creationPending = true;
        long token = ++creationToken;
        skinLookupTask = Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            SkinSource.SkinProperty property;
            try {
                property = skinResolver.lookupNamedSkin(skinId).orElse(null);
            } catch (Throwable failure) {
                plugin.getLogger().log(Level.WARNING, "[native-npc] SkinRestorer API skin lookup failed.", failure);
                scheduleCreationResult(token, () -> {
                    owner.sendMessage(plugin.messages().prefixed("npc.skin-lookup-failed", "skin", skinId));
                    persistAndSpawn(owner, name, skinId, exact, null, "npc.created-default-skin");
                });
                return;
            }
            if (property == null || !property.usable()) {
                scheduleCreationResult(token, () -> {
                    owner.sendMessage(plugin.messages().prefixed("npc.skin-not-found", "skin", skinId));
                    persistAndSpawn(owner, name, skinId, exact, null, "npc.created-default-skin");
                });
                return;
            }
            scheduleCreationResult(token, () -> persistAndSpawn(owner, name, skinId, exact,
                    property, "npc.created"));
        });
    }

    private void scheduleCreationResult(long token, Runnable action) {
        scheduleMain(() -> {
            if (shuttingDown || token != creationToken) return;
            creationPending = false;
            skinLookupTask = null;
            action.run();
        });
    }

    private void scheduleMain(Runnable action) {
        if (shuttingDown || !plugin.isEnabled()) return;
        try {
            Bukkit.getScheduler().runTask(plugin, action);
        } catch (RuntimeException disabledDuringLookup) {
            plugin.getLogger().fine("[native-npc] Ignored a skin lookup callback after plugin shutdown.");
        }
    }

    private void persistAndSpawn(Player owner, String name, String skinId, Location exact,
                                 SkinSource.SkinProperty property, String messageKey) {
        if (!owner.isOnline()) return;
        if (plugin.getConfig().getBoolean(ROOT + ".enabled", false) || hitbox != null) {
            owner.sendMessage(plugin.messages().prefixed("npc.already-exists"));
            return;
        }
        World world = exact.getWorld();
        if (world == null || Bukkit.getWorld(world.getUID()) == null) {
            owner.sendMessage(plugin.messages().prefixed("npc.invalid-location"));
            return;
        }
        NativeNpcLocation npcLocation;
        try { npcLocation = NativeNpcLocation.capture(exact); }
        catch (IllegalArgumentException invalid) {
            owner.sendMessage(plugin.messages().prefixed("npc.invalid-location"));
            return;
        }
        UUID profileId = UUID.randomUUID();
        var config = plugin.getConfig();
        config.set(ROOT + ".enabled", true);
        config.set(ROOT + ".name", name);
        config.set(ROOT + ".skin-id", skinId);
        config.set(ROOT + ".profile-uuid", profileId.toString());
        config.set(ROOT + ".world", npcLocation.world());
        config.set(ROOT + ".x", npcLocation.x());
        config.set(ROOT + ".y", npcLocation.y());
        config.set(ROOT + ".z", npcLocation.z());
        config.set(ROOT + ".yaw", (double) npcLocation.yaw());
        config.set(ROOT + ".pitch", (double) npcLocation.pitch());
        config.set(ROOT + ".skin.value", property == null ? "" : property.value());
        config.set(ROOT + ".skin.signature", property == null ? "" : property.signature());
        try {
            plugin.saveConfig();
            if (!spawnHitbox(exact, name, skinId, profileId, property)) {
                despawn();
                config.set(ROOT, null);
                plugin.saveConfig();
                owner.sendMessage(plugin.messages().prefixed("npc.spawn-failed"));
                return;
            }
            owner.sendMessage(plugin.messages().prefixed(messageKey, "name", name, "skin", skinId));
        } catch (Throwable failure) {
            plugin.getLogger().log(Level.SEVERE, "[native-npc] NPC spawn failed; configuration rolled back.", failure);
            despawn();
            config.set(ROOT, null);
            plugin.saveConfig();
            owner.sendMessage(plugin.messages().prefixed("npc.spawn-failed"));
        }
    }

    public void remove(Player sender) {
        if (!sender.hasPermission("maceroulette.admin.setup")) {
            plugin.ui().send(sender, "admin.no-permission");
            return;
        }
        if (creationPending) {
            creationToken++;
            creationPending = false;
            if (skinLookupTask != null) skinLookupTask.cancel();
            skinLookupTask = null;
            sender.sendMessage(plugin.messages().prefixed("npc.creation-cancelled"));
            return;
        }
        if (!plugin.getConfig().getBoolean(ROOT + ".enabled", false) && hitbox == null) {
            sender.sendMessage(plugin.messages().prefixed("npc.not-present"));
            return;
        }
        despawn();
        plugin.getConfig().set(ROOT, null);
        plugin.saveConfig();
        sender.sendMessage(plugin.messages().prefixed("npc.removed"));
    }

    private void loadConfiguredNpc() {
        if (!plugin.getConfig().getBoolean(ROOT + ".enabled", false)) return;
        String worldName = plugin.getConfig().getString(ROOT + ".world", "");
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            plugin.getLogger().severe("[native-npc] Saved NPC world '" + worldName
                    + "' is not loaded. Its config is retained; load the world and restart to restore the NPC.");
            return;
        }
        try {
            String uuidText = plugin.getConfig().getString(ROOT + ".profile-uuid", "");
            UUID profileId = UUID.fromString(uuidText);
            String name = plugin.getConfig().getString(ROOT + ".name", "MaceRoulette");
            String skinId = plugin.getConfig().getString(ROOT + ".skin-id", "Steve");
            String value = plugin.getConfig().getString(ROOT + ".skin.value", "");
            String signature = plugin.getConfig().getString(ROOT + ".skin.signature", "");
            SkinSource.SkinProperty property = value.isBlank() || signature.isBlank() ? null
                    : new SkinSource.SkinProperty("textures", value, signature, SkinSource.PLUGIN_API);
            NativeNpcLocation savedSpec = new NativeNpcLocation(worldName,
                    plugin.getConfig().getDouble(ROOT + ".x"), plugin.getConfig().getDouble(ROOT + ".y"),
                    plugin.getConfig().getDouble(ROOT + ".z"),
                    (float) plugin.getConfig().getDouble(ROOT + ".yaw"),
                    (float) plugin.getConfig().getDouble(ROOT + ".pitch"));
            Location saved = savedSpec.toLocation(world);
            if (saved == null) throw new IllegalArgumentException("Saved NPC world did not match loaded world");
            if (!renderer.available()) {
                plugin.getLogger().severe("[native-npc] Native player packet classes are unavailable; saved NPC retained.");
                return;
            }
            if (!spawnHitbox(saved, name, skinId, profileId, property)) {
                plugin.getLogger().severe("[native-npc] Could not restore saved NPC hitbox; config retained.");
            }
        } catch (Throwable failure) {
            plugin.getLogger().log(Level.SEVERE, "[native-npc] Saved NPC config is invalid; it was not deleted.", failure);
        }
    }

    private boolean spawnHitbox(Location location, String name, String skinId, UUID profileId,
                                SkinSource.SkinProperty skin) {
        World world = location.getWorld();
        if (world == null) return false;
        Interaction entity = world.spawn(location, Interaction.class);
        // Publish the entity reference before any configuration or packet work so every failure
        // path can remove the real server-side target as well as client-side profile state.
        hitbox = entity;
        try {
            entity.setPersistent(false);
            entity.setInvulnerable(true);
            entity.setGravity(false);
            entity.setSilent(true);
            entity.setResponsive(true);
            entity.setInteractionWidth(0.9f);
            entity.setInteractionHeight(1.8f);
            entity.setRotation(location.getYaw(), location.getPitch());
            entity.getPersistentDataContainer().set(markerKey, PersistentDataType.BYTE, (byte) 1);
            renderedViewers.clear();
            var viewers = world.getPlayers();
            for (Player viewer : viewers) renderFor(viewer, profileId, name, skin);
            if (!viewers.isEmpty() && renderedViewers.isEmpty()) {
                despawn();
                return false;
            }
            plugin.getLogger().info("[native-npc] Spawned native selector NPC '" + name + "' in "
                    + world.getName() + " at exact stored position and facing; custom skin "
                    + (skin == null ? "unavailable/fallback" : "loaded") + " (" + skinId + ").");
            return true;
        } catch (RuntimeException | Error failure) {
            despawn();
            throw failure;
        }
    }

    private void renderFor(Player viewer, UUID profileId, String name, SkinSource.SkinProperty skin) {
        if (hitbox == null || !viewer.isOnline() || !viewer.getWorld().equals(hitbox.getWorld())) return;
        viewer.hideEntity(plugin, hitbox);
        if (renderedViewers.add(viewer.getUniqueId())) {
            if (!renderer.render(viewer, hitbox, profileId, name, skin)) {
                renderedViewers.remove(viewer.getUniqueId());
            }
        }
    }

    private void refreshViewers() {
        if (shuttingDown || hitbox == null || !hitbox.isValid()) return;
        String uuidText = plugin.getConfig().getString(ROOT + ".profile-uuid", "");
        UUID profileId;
        try { profileId = UUID.fromString(uuidText); }
        catch (IllegalArgumentException invalid) { return; }
        String name = plugin.getConfig().getString(ROOT + ".name", "MaceRoulette");
        String value = plugin.getConfig().getString(ROOT + ".skin.value", "");
        String signature = plugin.getConfig().getString(ROOT + ".skin.signature", "");
        SkinSource.SkinProperty skin = value.isBlank() || signature.isBlank() ? null
                : new SkinSource.SkinProperty("textures", value, signature, SkinSource.PLUGIN_API);
        for (UUID viewerId : Set.copyOf(renderedViewers)) {
            Player viewer = Bukkit.getPlayer(viewerId);
            if (viewer == null || !viewer.getWorld().equals(hitbox.getWorld())) renderedViewers.remove(viewerId);
        }
        for (Player viewer : hitbox.getWorld().getPlayers()) renderFor(viewer, profileId, name, skin);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onNpcInteract(PlayerInteractEntityEvent event) {
        if (!(event.getRightClicked() instanceof Interaction interaction)
                || !interaction.getPersistentDataContainer().has(markerKey, PersistentDataType.BYTE)) return;
        event.setCancelled(true);
        Player player = event.getPlayer();
        if (!player.hasPermission("maceroulette.play")) {
            plugin.ui().send(player, "admin.no-permission");
            return;
        }
        plugin.selectorMenu().open(player);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onNpcDamage(EntityDamageByEntityEvent event) {
        if (event.getEntity() instanceof Interaction interaction
                && interaction.getPersistentDataContainer().has(markerKey, PersistentDataType.BYTE)) {
            event.setCancelled(true);
        }
    }

    public void shutdown() {
        shuttingDown = true;
        creationToken++;
        creationPending = false;
        if (skinLookupTask != null) skinLookupTask.cancel();
        skinLookupTask = null;
        if (refreshTask != null) refreshTask.cancel();
        despawn();
    }

    private void despawn() {
        if (hitbox != null) {
            String uuidText = plugin.getConfig().getString(ROOT + ".profile-uuid", "");
            UUID profileId;
            try { profileId = UUID.fromString(uuidText); }
            catch (IllegalArgumentException invalid) { profileId = null; }
            for (UUID viewerId : Set.copyOf(renderedViewers)) {
                Player viewer = Bukkit.getPlayer(viewerId);
                if (viewer != null && profileId != null) renderer.remove(viewer, hitbox.getEntityId(), profileId);
            }
            hitbox.remove();
            hitbox = null;
        }
        renderedViewers.clear();
    }
}
