package dev.maceroulette.game.clone;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Fallback clone renderer built purely from the public Bukkit API.
 *
 * <p>It is not a "generic armor stand with a head": the mannequin wears the player's own skin on a
 * player head and copies the player's real armour and held item, so it still reads as that player
 * from a distance. It exists so the game stays playable when the packet based fake-player renderer
 * cannot run (for example on an unknown server build).</p>
 */
public final class MannequinCloneRenderer implements CloneRenderer {

    private final JavaPlugin plugin;
    private final Map<UUID, ArmorStand> entities = new HashMap<>();
    private final Map<UUID, String> equipmentSignatures = new HashMap<>();
    private final NamespacedKey hitboxKey;
    private Predicate<Player> audience = player -> true;
    private boolean active;

    public MannequinCloneRenderer(JavaPlugin plugin) {
        this.plugin = plugin;
        this.hitboxKey = new NamespacedKey(plugin, "clone_hitbox");
    }

    @Override
    public boolean providesHitbox() {
        // The mannequin is a normal, damageable armour stand that carries the clone hitbox key,
        // so it is the hitbox: a mace swing on it is reported as "you hit a mirror image".
        return true;
    }

    @Override
    public void setAudience(Predicate<Player> audience) {
        this.audience = audience == null ? player -> false : audience;
    }

    @Override
    public String name() {
        return "mannequin";
    }

    @Override
    public void spawn(Player owner) {
        remove(owner);
        entities.put(owner.getUniqueId(), create(owner, owner.getLocation().clone()));
        active = true;
    }

    private ArmorStand create(Player owner, Location location) {
        ArmorStand stand = owner.getWorld().spawn(location, ArmorStand.class, entity -> {
            entity.setArms(true);
            entity.setBasePlate(false);
            entity.setGravity(false);
            // Damageable on purpose: the server must receive the hit so the round can react to it.
            // MatchListener cancels every damage event aimed at a clone hitbox, so it never dies.
            entity.setInvulnerable(false);
            entity.setSilent(true);
            entity.setPersistent(false);
            entity.setVisibleByDefault(false);
            entity.setCollidable(false);
            entity.setCanPickupItems(false);
            entity.setSmall(false);
            // Must stay a real, hittable armour stand (a marker has no hitbox at all).
            entity.setMarker(false);
            entity.setCustomName(owner.getName());
            entity.setCustomNameVisible(true);
            entity.setRemoveWhenFarAway(false);
            entity.getPersistentDataContainer().set(hitboxKey, PersistentDataType.STRING,
                    owner.getUniqueId().toString());
        });
        if (stand.isMarker()) {
            stand.setMarker(false);
            plugin.getLogger().warning("[clones] Mannequin for " + owner.getName()
                    + " spawned as a marker stand - corrected.");
        }
        equipmentSignatures.remove(owner.getUniqueId());
        applyEquipment(owner, stand);
        for (Player viewer : plugin.getServer().getOnlinePlayers()) {
            if (audience.test(viewer)) viewer.showEntity(plugin, stand);
            else viewer.hideEntity(plugin, stand);
        }
        return stand;
    }

    private void applyEquipment(Player owner, ArmorStand stand) {
        EntityEquipment equipment = stand.getEquipment();
        if (equipment == null) {
            return;
        }
        String signature = signature(owner);
        if (signature.equals(equipmentSignatures.get(owner.getUniqueId()))) {
            return; // nothing visible changed; avoid rebuilding items and re-fetching skins every tick
        }
        equipmentSignatures.put(owner.getUniqueId(), signature);
        ItemStack head = owner.getInventory().getHelmet();
        if (head == null || head.getType().isAir()) {
            head = new ItemStack(Material.PLAYER_HEAD);
            if (head.getItemMeta() instanceof SkullMeta skull) {
                skull.setOwningPlayer(owner);
                head.setItemMeta(skull);
            }
        }
        equipment.setHelmet(head.clone());
        equipment.setChestplate(copyOr(owner.getInventory().getChestplate(), Material.LEATHER_CHESTPLATE));
        equipment.setLeggings(copyOr(owner.getInventory().getLeggings(), Material.LEATHER_LEGGINGS));
        equipment.setBoots(copyOr(owner.getInventory().getBoots(), Material.LEATHER_BOOTS));
        equipment.setItemInMainHand(owner.getInventory().getItemInMainHand().clone());
        equipment.setItemInOffHand(owner.getInventory().getItemInOffHand().clone());
    }

    private String signature(Player owner) {
        StringBuilder sb = new StringBuilder();
        sb.append(owner.getInventory().getItemInMainHand().getType());
        sb.append('|').append(owner.getInventory().getItemInOffHand().getType());
        sb.append('|').append(owner.getInventory().getHelmet() == null ? "none"
                : owner.getInventory().getHelmet().getType());
        sb.append('|').append(owner.getInventory().getChestplate() == null ? "none"
                : owner.getInventory().getChestplate().getType());
        sb.append('|').append(owner.getInventory().getLeggings() == null ? "none"
                : owner.getInventory().getLeggings().getType());
        sb.append('|').append(owner.getInventory().getBoots() == null ? "none"
                : owner.getInventory().getBoots().getType());
        return sb.toString();
    }

    private ItemStack copyOr(ItemStack stack, Material fallback) {
        if (stack != null && !stack.getType().isAir()) {
            return stack.clone();
        }
        return new ItemStack(fallback);
    }

    @Override
    public void update(Player owner, Location mirrored) {
        ArmorStand stand = entities.get(owner.getUniqueId());
        if ((stand == null || !stand.isValid()) && owner.isOnline()) {
            // The stand was removed by the server (chunk unload, world change, /kill, ...):
            // rebuild it instead of leaving a player without a clone.
            stand = create(owner, mirrored.clone());
            entities.put(owner.getUniqueId(), stand);
        }
        if (stand == null || !stand.isValid()) {
            return;
        }
        stand.teleport(mirrored);
        stand.setRotation(mirrored.getYaw(), mirrored.getPitch());
        // Keep the visible equipment in sync with the real player (armour changes, mace in hand).
        applyEquipment(owner, stand);
    }

    @Override
    public void remove(Player owner) {
        ArmorStand stand = entities.remove(owner.getUniqueId());
        if (stand != null && stand.isValid()) {
            stand.remove();
        }
    }

    @Override
    public void removeAll() {
        for (ArmorStand stand : entities.values()) {
            if (stand != null && stand.isValid()) {
                stand.remove();
            }
        }
        entities.clear();
        equipmentSignatures.clear();
    }

    @Override
    public boolean isActive() {
        return active;
    }

    @Override
    public String status() {
        return "mannequin(" + entities.size() + " active)";
    }
}
