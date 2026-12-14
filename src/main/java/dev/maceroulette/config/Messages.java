package dev.maceroulette.config;

import dev.maceroulette.util.Text;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Every player facing string is configurable through {@code messages.yml}.
 * Missing keys fall back to the bundled defaults instead of showing "null".
 */
public final class Messages {

    /**
     * Version of the message *templates* shipped in the jar.
     *
     * <p>Increased whenever a bundled default changes its meaning, so an existing
     * {@code plugins/MaceRoulette/messages.yml} that was written by an older release can be migrated
     * instead of silently keeping the old text forever. This is not cosmetic: 1.2.1 shipped
     * {@code queue.waiting = "... ({current}/{min})"}, which made the action bar read
     * {@code Waiting for players (1/4)} while the chat line (which always used {@code {max}}) read
     * {@code (1/8)}. Upgrading the jar never rewrote that file, so the contradiction survived the
     * 1.2.2 fix on every server that had already been started once.</p>
     */
    private static final int TEMPLATE_VERSION = 1;

    /** Key that stores {@link #TEMPLATE_VERSION} inside messages.yml. */
    private static final String VERSION_KEY = "messages-version";

    private static final Map<String, String> DEFAULTS = new LinkedHashMap<>();

    static {
        DEFAULTS.put("prefix", "&8[&b&lMACE&f&lROULETTE&8] &7");
        DEFAULTS.put("join.success", "&aYou joined the queue &7({current}/{max})&a.");
        DEFAULTS.put("join.queue-item-inventory-full", "&cFree an inventory slot so the queue leave rod can be placed without replacing your items.");
        DEFAULTS.put("join.full", "&cThe queue is full.");
        DEFAULTS.put("join.no-ready-arenas", "&cNo configured arena is ready. An operator must set its center and waiting lobby, then run /mr setup <id>.");
        DEFAULTS.put("join.running", "&cA match is already running - wait for the next one.");
        DEFAULTS.put("join.eliminated", "&cYou were eliminated in the current match.");
        DEFAULTS.put("join.already", "&eYou are already in the queue.");
        DEFAULTS.put("leave.success", "&eYou left the queue.");
        DEFAULTS.put("leave.not-in", "&cYou are not in the queue.");
        DEFAULTS.put("leave.running", "&cYou cannot leave while the match is running. Use the match rules; queue-leave does not forfeit.");
        DEFAULTS.put("npc.invalid-name", "&cUse a non-empty NPC name of at most 16 characters.");
        DEFAULTS.put("npc.invalid-skin-id", "&cSkin must be a Minecraft username or UUID.");
        DEFAULTS.put("npc.already-exists", "&cA Mace Roulette NPC already exists or is being created. Remove/cancel it before creating another.");
        DEFAULTS.put("npc.creation-cancelled", "&eCancelled the pending native NPC skin lookup.");
        DEFAULTS.put("npc.packet-unavailable", "&cThis server build does not expose the player-NPC packet API; nothing was changed.");
        DEFAULTS.put("npc.invalid-location", "&cThe NPC spawn world is unavailable.");
        DEFAULTS.put("npc.skin-loading", "&7Looking up optional SkinRestorer skin &f{skin}&7...");
        DEFAULTS.put("npc.skin-lookup-failed", "&eSkinRestorer lookup failed for &f{skin}&e; creating the NPC without a custom skin.");
        DEFAULTS.put("npc.skin-not-found", "&eSkinRestorer could not resolve &f{skin}&e; creating the NPC without a custom skin.");
        DEFAULTS.put("npc.created-default-skin", "&aCreated selector NPC &f{name}&a. Custom skin unavailable; using the default player skin.");
        DEFAULTS.put("npc.created", "&aCreated selector NPC &f{name}&a with SkinRestorer skin &f{skin}&a.");
        DEFAULTS.put("npc.spawn-failed", "&cNPC creation failed; saved configuration was rolled back.");
        DEFAULTS.put("npc.not-present", "&eNo Mace Roulette NPC is configured.");
        DEFAULTS.put("npc.removed", "&aRemoved the Mace Roulette NPC and its stored configuration.");
        DEFAULTS.put("hub.fallback-used", "&eThe custom hub is unset or unavailable; returned you to {destination} instead.");
        DEFAULTS.put("hub.fallback-unavailable", "&cNo usable hub, proxy lobby, or generated local waiting area is available. You were left at your restored location.");
        DEFAULTS.put("hub.internal-not-configured", "&cThe Mace Roulette hub is not configured. Ask an admin to run /mr sethub.");
        DEFAULTS.put("hub.internal-unavailable", "&cThe configured Mace Roulette hub is unavailable. Make sure its world is loaded.");
        DEFAULTS.put("hub.internal-return-failed", "&cCould not teleport you to the configured Mace Roulette hub. Your match state was not detached unsafely.");
        DEFAULTS.put("hub.internal-returned", "&aReturned you to the Mace Roulette hub.");
        DEFAULTS.put("hub.internal-return-pending", "&eYour match leave is being processed. You will be returned after the match lifecycle is safe.");
        DEFAULTS.put("queue.waiting", "&7Waiting for players &8(&f{current}/{max}&8)");
        DEFAULTS.put("network.player-only", "&cThis command can only be used by a player.");
        DEFAULTS.put("network.returning", "&aSending you to lobby server &f{server}&a...");
        DEFAULTS.put("network.local-return", "&aReturned to the local lobby.");
        DEFAULTS.put("network.not-configured", "&cNo proxy lobby is configured and no local lobby is available.");
        DEFAULTS.put("countdown.start",  "&bMatch starting in &f{seconds}s &7- &f{current}&7 players ready.");
        DEFAULTS.put("countdown.tick", "&7Starting in &f{seconds}&7...");
        DEFAULTS.put("countdown.cancelled", "&cNot enough players - countdown cancelled.");
        DEFAULTS.put("match.start", "&b&lMACE ROULETTE &8- &f{players} players&7. One mace. One chance.");
        DEFAULTS.put("round.title", "&b&lROUND {round}");
        DEFAULTS.put("round.subtitle", "&7Arena radius &f{radius}");
        DEFAULTS.put("round.choosing", "&e&lTHE MACE IS CHOOSING...");
        DEFAULTS.put("round.chosen", "&eTHE MACE HAS CHOSEN &f&l{player}&e!");
        DEFAULTS.put("round.chosen-self-title", "&e&lTHE MACE HAS CHOSEN YOU");
        DEFAULTS.put("round.chosen-self-subtitle", "&7One strike. Make it count.");
        DEFAULTS.put("round.delivered", "&a&lYOU HAVE THE MACE");
        DEFAULTS.put("round.delivered-others", "&7The mace is in &f{player}&7's hands.");
        DEFAULTS.put("round.attack-begins", "&cStrike now! &7One attempt only.");
        DEFAULTS.put("round.timeout", "&7The attempt expired - &cTHE ATTACK FAILED");
        DEFAULTS.put("round.hit-clone", "&7That was a mirror image - &cTHE ATTACK FAILED");
        DEFAULTS.put("round.failed", "&cTHE ATTACK FAILED");
        DEFAULTS.put("round.failed-generic", "&7The mace returned to the center of the arena.");
        DEFAULTS.put("round.success", "&f{victim} &7was eliminated by the &cMace&7!");
        DEFAULTS.put("round.interference", "&cOnly the chosen player may fight this round.");
        DEFAULTS.put("round.wrong-item", "&cThe Mace is your only weapon this round.");
        DEFAULTS.put("round.drop-denied", "&cYou cannot drop the mace - the attempt is spent.");
        DEFAULTS.put("item.swap.drop-denied", "&cYou cannot drop the swap - it belongs to the match.");
        DEFAULTS.put("round.wind-charge", "&bWind charge spent. &7The mace is still yours.");
        DEFAULTS.put("round.needs-smash", "&7A flat hit does nothing - &ejump and &f&lSMASH &eonto them.");
        DEFAULTS.put("round.revived", "&7You were put back on your feet - &conly a mace smash eliminates&7.");
        DEFAULTS.put("swap.used", "&d&lSWAP! &7You exchanged places with your mirror image.");
        DEFAULTS.put("swap.already", "&cYou already used your swap this match.");
        DEFAULTS.put("swap.denied-state", "&cYou cannot swap right now.");
        DEFAULTS.put("swap.eliminated", "&cEliminated players cannot swap.");
        DEFAULTS.put("swap.not-participant", "&cYou are not in the active match.");
        DEFAULTS.put("swap.disabled", "&cSwaps are disabled on this server.");
        DEFAULTS.put("swap.too-close", "&eYou are standing at the arena center - there is no mirror to swap with.");
        DEFAULTS.put("swap.ready", "&5SWAP: &aREADY");
        DEFAULTS.put("swap.used-bar", "&5SWAP: &cUSED");
        DEFAULTS.put("eliminated.broadcast", "&c{player} &7was eliminated. &f{remaining} &7remain.");
        DEFAULTS.put("eliminated.title", "&c&lELIMINATED");
        DEFAULTS.put("eliminated.subtitle", "&7You are now spectating.");
        DEFAULTS.put("eliminated.hint", "&7Stay in spectator mode - you return to the lobby when the match ends.");
        DEFAULTS.put("eliminated.return-guidance", "&eYou lost! Use /mr hub to return to the Mace Roulette lobby.");
        DEFAULTS.put("spectator.hint", "&7You are spectating. Use &aPlay Again &7to join a different waiting arena or &cBack to Lobby&7.");
        DEFAULTS.put("spectator.play-again-unavailable", "&eNo other eligible waiting arena is available right now. You remain safely spectating.");
        DEFAULTS.put("spectator.back-unavailable", "&cThe configured hub is unavailable. You remain safely spectating; ask an administrator to check /mr sethub.");
        DEFAULTS.put("arena.shrinking", "&bThe arena is shrinking...");
        DEFAULTS.put("arena.shrunk", "&bArena radius: &f{radius}");
        DEFAULTS.put("arena.min-radius", "&bThe arena reached its minimum size.");
        DEFAULTS.put("win.title", "&6&lVICTORY");
        DEFAULTS.put("win.subtitle", "&f{player} &7wins!");
        DEFAULTS.put("win.broadcast", "&6&l{player} WINS MACE ROULETTE!");
        DEFAULTS.put("win.you", "&6You won Mace Roulette!");
        DEFAULTS.put("match.end", "&7Returning to the lobby...");
        DEFAULTS.put("match.cancelled", "&cThe match was cancelled.");
        DEFAULTS.put("match.aborted", "&cThe match ended unexpectedly and was cleaned up.");
        DEFAULTS.put("match.forced-start", "&eForced start: &f{current} &eplayer(s) &7(the usual minimum is {min})&e.");
        DEFAULTS.put("error.generic", "&cSomething went wrong - see the server console.");
        DEFAULTS.put("error.no-world", "&cWorld &f{world} &cis not loaded.");
        DEFAULTS.put("admin.no-permission", "&cYou do not have permission to do that.");
        DEFAULTS.put("admin.players-not-enough", "&cAt least &f{min} &cplayers are required to start (now: &f{current}&c).");
        DEFAULTS.put("admin.started", "&aMatch started.");
        DEFAULTS.put("admin.force-started", "&aMatch force-started with &f{current}&a player(s) &7(match.min-players is {min})&a.");
        DEFAULTS.put("admin.force-started-arena", "&aArena &f#{arena} &astarted with &f{current}&a eligible player(s) &7(configured minimum: {min})&a.");
        DEFAULTS.put("admin.force-arena-usage", "&eUsage: /mr forcestart <arena-id>.");
        DEFAULTS.put("admin.force-arena-invalid", "&cInvalid arena ID '&f{id}&c'. Use an integer from 1 through 8.");
        DEFAULTS.put("admin.force-arena-unavailable", "&cArena &f#{id} &cis not configured, generated, and ready.");
        DEFAULTS.put("admin.force-arena-empty", "&cArena &f#{arena} &chas no eligible queued players.");
        DEFAULTS.put("admin.force-arena-needs-two", "&cArena &f#{arena} &crequires at least &f{min} &celigible real players (now: &f{current}&c).");
        DEFAULTS.put("admin.force-arena-too-many", "&cArena &f#{arena} &chas &f{current} &celigible players, exceeding its maximum of &f{max}&c.");
        DEFAULTS.put("admin.force-arena-not-waiting", "&cArena &f#{arena} &cis not waiting for a match.");
        DEFAULTS.put("admin.force-needs-two", "&cA match needs at least &f{min} &cplayers - there is nobody to eliminate otherwise.");
        DEFAULTS.put("admin.no-players", "&cNobody is queued. Players must &f/maceroulette join&c first.");
        DEFAULTS.put("admin.too-many-players", "&cToo many players queued (&f{current}&c, maximum &f{max}&c).");
        DEFAULTS.put("admin.stopped", "&cMatch stopped and cleaned up.");
        DEFAULTS.put("admin.reload-ok", "&aConfiguration and messages reloaded.");
        DEFAULTS.put("admin.setlobby", "&aLobby location set to your position.");
        DEFAULTS.put("admin.sethub", "&aCentral return hub set in &f{world}&a at &f{x}, {y}, {z}&a (your exact position and facing). Queue/match exits use it; if unset, the proxy lobby or generated local waiting area is used, otherwise players remain at their restored location.");
        DEFAULTS.put("admin.sethub-player-only", "&cRun this command in-game while standing at the desired hub.");
        DEFAULTS.put("admin.sethub-invalid-world", "&cCannot set hub: your current world is unavailable. No hub setting was changed.");
        DEFAULTS.put("admin.setcenter", "&aArena &f#{id} &acenter set to &f{x}, {y}, {z} &ain &f{world}&a (floor convention preserved).");
        DEFAULTS.put("admin.setlobby-slot", "&aArena &f#{id} &awaiting lobby set in &f{world}&a at &f{x}, {y}, {z} &a(exact position and facing).");
        DEFAULTS.put("admin.arena-id-usage", "&eUsage: /mr {command} <arena-id 1-8>.");
        DEFAULTS.put("admin.arena-id-invalid", "&cInvalid arena ID '{id}'. Choose an integer from 1 through 8.");
        DEFAULTS.put("admin.arena-incomplete", "&cArena &f#{id} &cis incomplete. Set both its center and waiting lobby before setup.");
        DEFAULTS.put("admin.arena-world-invalid", "&cArena &f#{id} &chas a world that is not currently loaded. No blocks were changed.");
        DEFAULTS.put("admin.arena-overlap", "&cArena &f#{id} &coverlaps slot &f#{other}&c. Move the configured slots farther apart before generating; no blocks were changed.");
        DEFAULTS.put("admin.arena-lobby-too-close", "&cArena &f#{id}&c's waiting lobby is inside its own arena clearance. The center and lobby are {actual} blocks apart; move the lobby at least {distance} blocks from the arena center. No blocks were changed.");
        DEFAULTS.put("admin.boundary-overlap", "&cConfigured {region} in slot &f#{other} &cintersects the 50-block spectator boundary for slot &f#{id}&c. Move the arena or waiting area outside that boundary. No blocks were changed.");
        DEFAULTS.put("admin.boundary-unavailable", "&cCannot safely place arena &f#{id}&c's 50-block spectator boundary: a wall crosses a protected block, the world is unavailable, or the boundary is outside world height. No blocks were changed.");
        DEFAULTS.put("match.boundary-conflict", "&cThis arena's spectator boundary conflicts with slot &f#{other}&c. The match was not started; ask an administrator to move one configured region.");
        DEFAULTS.put("match.boundary-unavailable", "&cThe spectator boundary cannot be safely placed. The match was not started and no arena/player blocks were changed.");
        DEFAULTS.put("admin.arena-setup-failed", "&cSetup for arena &f#{id} &cfailed. Its cleanup journal was retained for recovery.");
        DEFAULTS.put("admin.arena-setup-complete", "&aArena &f#{id} &aand its waiting lobby are ready at &f{world} {x}, {y}, {z}&a. It is now selectable.");
        DEFAULTS.put("admin.arena-built", "&aArena generated with radius &f{radius}&a.");
        DEFAULTS.put("admin.arena-reset", "&aArena restored to its original state.");
        DEFAULTS.put("admin.lobby-built", "&aLobby generated at the configured location.");
        DEFAULTS.put("admin.lobby-disabled", "&eLobby generation is disabled (lobby.build: false in config.yml).");
        DEFAULTS.put("admin.setup", "&aSetup complete: arena and lobby generated.");
        DEFAULTS.put("admin.setup-busy", "&cCannot do that while a match is running.");
        DEFAULTS.put("admin.no-arena", "&cArena is not built yet - run &f/maceroulette setup&c.");
        DEFAULTS.put("info.header", "&8&m-----&r &b&lMACE ROULETTE &8&m-----");
        DEFAULTS.put("info.lines", "&7State: &f{state}|&7Queue: &f{queue}|&7Alive: &f{alive}|&7Round: &f{round}|&7Arena radius: &f{radius}|&7Clones: &f{clones}|&7Center: &f{x}, {y}, {z} ({world})|&7Lobby: &f{lx}, {ly}, {lz} ({lworld})");
        DEFAULTS.put("info.footer", "&8&m---------------------------");
        DEFAULTS.put("bossbar.generic", "&b&lMACE ROULETTE &8- &7Round &f{round} &8- &7Alive &f{alive} &8- &7{phase}");
        DEFAULTS.put("bossbar.waiting", "Waiting for players ({current}/{max})");
        DEFAULTS.put("bossbar.countdown", "Starting in {seconds}s");
        DEFAULTS.put("bossbar.attack", "{player} holds the Mace");
        DEFAULTS.put("bossbar.transition", "Next round...");
        DEFAULTS.put("item.mace.name", "&c&lMACE OF FATE");
        DEFAULTS.put("item.mace.lore", "&7One strike.|&7One elimination.|&8The mace chose you.");
        DEFAULTS.put("item.wind.name", "&b&lWIND CHARGE");
        DEFAULTS.put("item.wind.lore", "&7Leap into the air.|&8One use only.");
        DEFAULTS.put("item.swap.name", "&d&lCLONE SWAP");
        DEFAULTS.put("item.swap.lore", "&7Right-click to trade places with your mirror.|&7Your clone takes your old spot.|&8One use per match.");
        DEFAULTS.put("item.compass.name", "&a&lJOIN MACE ROULETTE");
        DEFAULTS.put("item.compass.lore", "&7Right-click to open the match selector.");
        DEFAULTS.put("item.compass-inventory-full", "&eMake one inventory slot available so the selector compass can stay in hotbar slot 1 without replacing your items.");
        DEFAULTS.put("item.queue-leave.name", "&c&lLeave Queue");
        DEFAULTS.put("item.queue-leave.lore", "&7Click to leave the queue");
        DEFAULTS.put("item.hub-return.name", "&c&lReturn to Hub");
        DEFAULTS.put("item.hub-return.lore", "&7Right-click to return to the network lobby.");
        DEFAULTS.put("item.hub-return-inventory-full", "&eMake one inventory slot available so the Return to Hub Mace can be placed without replacing your items.");
        DEFAULTS.put("item.hub-return-match-denied", "&cThe Return to Hub item is only available in the lobby or as a spectator control.");
        DEFAULTS.put("item.hub-return-command-failed", "&cCould not run /hub. Check that the network lobby command is available and that you can use it.");
        DEFAULTS.put("item.spectator-play-again.name", "&a&lPlay Again");
        DEFAULTS.put("item.spectator-play-again.lore", "&7Right-click to join another eligible arena.");
        DEFAULTS.put("item.spectator-back-to-lobby.name", "&c&lBack to Lobby");
        DEFAULTS.put("item.spectator-back-to-lobby.lore", "&7Right-click to return to the configured hub.");
        DEFAULTS.put("lobby.joined-via-compass", "&aJoining the queue...");
        DEFAULTS.put("sign.lobby-1", "&b&lMACE ROULETTE");
        DEFAULTS.put("sign.lobby-2", "&7/maceroulette join");
        DEFAULTS.put("sign.rules-1", "&eONE MACE");
        DEFAULTS.put("sign.rules-2", "&7Only the chosen");
        DEFAULTS.put("sign.rules-3", "&7player may strike.");
        DEFAULTS.put("sign.swap-1", "&dONE SWAP");
        DEFAULTS.put("sign.swap-2", "&7/swap once");
        DEFAULTS.put("sign.swap-3", "&7per match.");
        DEFAULTS.put("sign.clone-1", "&7Mirrors follow");
        DEFAULTS.put("sign.clone-2", "&7their player.");
        DEFAULTS.put("admin.usage", "&7Use &f/mr help &7for player commands. Arena setup: &f/mr setcenter <id>&7, &f/mr setlobby <id>&7, &f/mr setup <id>&7; force start: &f/mr forcestart <id>&7; central hub: &f/mr sethub.");
        DEFAULTS.put("admin.unknown-subcommand", "&cUnknown subcommand &f{arg}&c.");
    }

    private final JavaPlugin plugin;
    private final Logger logger;
    private final Map<String, String> values = new LinkedHashMap<>(DEFAULTS);

    public Messages(JavaPlugin plugin) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
    }

    /** Loads messages.yml, creating it from resources on first use. */
    public void load() {
        values.clear();
        values.putAll(DEFAULTS);
        File file = new File(plugin.getDataFolder(), "messages.yml");
        if (!file.exists()) {
            plugin.saveResource("messages.yml", false);
        }
        // The migration works on the raw text so the owner keeps every comment and the original
        // ordering of the file (a YAML round-trip would rewrite it as nested sections and drop them).
        migrate(file);
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        int overridden = 0;
        for (String key : yaml.getKeys(true)) {
            if (yaml.isConfigurationSection(key)) {
                continue;
            }
            Object raw = yaml.get(key);
            if (raw == null) {
                continue;
            }
            if (VERSION_KEY.equals(key)) {
                continue; // file metadata, not a message
            }
            if (!DEFAULTS.containsKey(key)) {
                logger.warning("[messages] Unknown key '" + key + "' in messages.yml (ignored).");
                continue;
            }
            values.put(key, String.valueOf(raw));
            overridden++;
        }
        logger.info("[messages] Loaded " + overridden + " custom message(s) of " + DEFAULTS.size() + " known keys.");
        migrateLoadedValues(file);
        writeMissingKeys(file, yaml);
    }

    /**
     * Brings an existing messages.yml up to {@link #TEMPLATE_VERSION} without touching anything else.
     *
     * <p>Only templates that still match a <em>known broken default</em> are rewritten, the edit is
     * made line by line so the owner keeps every comment and the file's ordering, each change is
     * logged with its before/after text, and the previous file is kept as a {@code .bak}. A file the
     * owner already customised away from that shape is left alone (with a warning when it still
     * looks contradictory).</p>
     */
    private void migrate(File file) {
        List<String> lines;
        try {
            lines = java.nio.file.Files.readAllLines(file.toPath(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException ex) {
            logger.warning("[messages] Could not read messages.yml for migration: " + ex.getMessage());
            return;
        }
        int from = readVersion(lines);
        if (from >= TEMPLATE_VERSION) {
            return;
        }
        List<String> changes = new ArrayList<>();
        if (from < 1) {
            // 1.2.2 changed the capacity placeholder from the *minimum* to the *maximum*: with {min}
            // the action bar and the boss bar announced a capacity of match.min-players (4) while the
            // chat line announced match.max-players (8).
            for (String key : List.of("queue.waiting", "bossbar.waiting")) {
                for (int i = 0; i < lines.size(); i++) {
                    String line = lines.get(i);
                    String prefix = key + ":";
                    if (!line.startsWith(prefix)) {
                        continue;
                    }
                    String value = line.substring(prefix.length());
                    if (!value.contains("{min}")) {
                        continue;
                    }
                    if (value.contains("{max}")) {
                        logger.warning("[messages] '" + key + "' uses both {min} and {max}: check that"
                                + " the capacity shown to players is the intended one.");
                        continue;
                    }
                    String migrated = value.replace("{min}", "{max}");
                    lines.set(i, prefix + migrated);
                    changes.add(key + ": " + value.trim() + " -> " + migrated.trim());
                }
            }
        }
        if (!changes.isEmpty()) {
            backup(file, from);
            for (String change : changes) {
                logger.info("[messages] Migrated " + change);
            }
        }
        String versionLine = VERSION_KEY + ": " + TEMPLATE_VERSION;
        boolean replaced = false;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).startsWith(VERSION_KEY + ":")) {
                lines.set(i, versionLine);
                replaced = true;
            }
        }
        if (!replaced) {
            lines.add(versionLine);
        }
        try {
            java.nio.file.Files.write(file.toPath(), lines, java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException ex) {
            logger.warning("[messages] Could not write the migrated messages.yml: " + ex.getMessage());
        }
    }

    /** Reads {@code messages-version} from the raw file (0 when the file predates the marker). */
    private int readVersion(List<String> lines) {
        for (String line : lines) {
            if (line.startsWith(VERSION_KEY + ":")) {
                try {
                    return Integer.parseInt(line.substring(VERSION_KEY.length() + 1).trim());
                } catch (NumberFormatException ex) {
                    return 0;
                }
            }
        }
        return 0;
    }

    /** Copies the pre-migration file next to itself so nothing the owner wrote is lost. */
    private void backup(File file, int fromVersion) {
        File backup = new File(file.getParentFile(), file.getName() + ".v" + fromVersion + ".bak");
        try {
            java.nio.file.Files.copy(file.toPath(), backup.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            logger.info("[messages] Previous messages.yml saved as " + backup.getName());
        } catch (IOException ex) {
            logger.warning("[messages] Could not back up messages.yml: " + ex.getMessage());
        }
    }

    /**
     * Second, shape-independent half of the migration: fixes a loaded value that still shows the
     * <em>minimum</em> player count where the <em>maximum</em> capacity belongs.
     *
     * <p>Why this exists. {@link #migrate(File)} edits the raw file line by line and therefore only
     * recognised the <em>flat</em> form ({@code queue.waiting: ...}). But {@link #writeMissingKeys}
     * saves the file through {@code YamlConfiguration}, which rewrites it as <em>nested</em> YAML
     * ({@code queue:} / {@code   waiting: ...}). On any server that had ever been started once, the
     * flat-line scan matched nothing, the migration silently did nothing, and the boss bar and the
     * action bar kept announcing {@code (1/4)} while chat announced {@code (1/8)} - the same bug the
     * 1.2.2 note was written about, surviving in a different file layout.</p>
     *
     * <p>This pass works on the values actually parsed from the file, so it does not care how the
     * YAML is laid out. It only rewrites a template that genuinely uses {@code {min}} for capacity
     * and does not already use {@code {max}}; anything the owner customised differently is left
     * alone, with a warning when it still looks contradictory.</p>
     */
    private void migrateLoadedValues(File file) {
        boolean changed = false;
        for (String key : CAPACITY_KEYS) {
            String value = values.get(key);
            if (value == null || !value.contains("{min}")) {
                continue;
            }
            if (value.contains("{max}")) {
                logger.warning("[messages] '" + key + "' uses both {min} and {max}: check that the"
                        + " capacity shown to players is the intended one.");
                continue;
            }
            String migrated = capacityTemplate(value);
            values.put(key, migrated);
            logger.info("[messages] Fixed " + key + " (showed the minimum, not the capacity): \""
                    + value.trim() + "\" -> \"" + migrated.trim() + "\"");
            changed = true;
        }
        if (changed) {
            persistKeys(file);
        }
    }

    /**
     * Writes the corrected values of the keys that were changed by {@link #migrateLoadedValues()}
     * back to {@code messages.yml}, preserving everything else in the file. A backup is kept.
     */
    private void persistKeys(File file) {
        try {
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
            for (String key : CAPACITY_KEYS) {
                String value = values.get(key);
                if (value != null && !value.equals(yaml.getString(key))) {
                    yaml.set(key, value);
                }
            }
            backup(file, readVersion(java.nio.file.Files.readAllLines(file.toPath(),
                    java.nio.charset.StandardCharsets.UTF_8)));
            yaml.save(file);
        } catch (IOException | RuntimeException ex) {
            logger.warning("[messages] Could not save the corrected messages.yml: " + ex.getMessage());
        }
    }

    /** Keys whose {@code {max}} placeholder means "lobby capacity" and must never show {min}. */
    private static final List<String> CAPACITY_KEYS = List.of("queue.waiting", "bossbar.waiting");

    /**
     * Rewrites a player-count template that uses {@code {min}} (the minimum to start a match) so it
     * shows {@code {max}} (the lobby capacity) instead. Pure, so the rule is unit-testable without a
     * server: a template that already mentions {@code {max}} is returned unchanged, because the
     * author may legitimately want both numbers.
     */
    public static String capacityTemplate(String template) {
        if (template == null || !template.contains("{min}") || template.contains("{max}")) {
            return template;
        }
        return template.replace("{min}", "{max}");
    }

    /** True when a rendered counter would be showing the start minimum instead of the capacity. */
    public static boolean showsMinimumAsCapacity(String template) {
        return template != null && template.contains("{min}") && !template.contains("{max}");
    }

    /** Adds keys that were introduced in newer versions so the file stays complete. */
    private void writeMissingKeys(File file, YamlConfiguration yaml) {
        boolean changed = false;
        for (Map.Entry<String, String> entry : DEFAULTS.entrySet()) {
            if (!yaml.isSet(entry.getKey())) {
                yaml.set(entry.getKey(), entry.getValue());
                changed = true;
            }
        }
        if (changed) {
            try {
                yaml.save(file);
            } catch (IOException ex) {
                logger.warning("[messages] Could not update messages.yml: " + ex.getMessage());
            }
        }
    }

    public String raw(String key) {
        return values.getOrDefault(key, "&c<missing message: " + key + ">");
    }

    /** Applies {placeholders} to a message and prepends the prefix. */
    public Component prefixed(String key, String... placeholders) {
        return Text.of(raw("prefix") + apply(raw(key), placeholders));
    }

    public Component component(String key, String... placeholders) {
        return Text.of(apply(raw(key), placeholders));
    }

    public String text(String key, String... placeholders) {
        return apply(raw(key), placeholders);
    }

    public List<Component> lines(String key) {
        String value = raw(key);
        if (value == null || value.isEmpty()) {
            return List.of();
        }
        return Text.of(List.of(value.split("\\|")));
    }

    /** Replaces {name} tokens. Pairs are given as name, value, name, value, ... */
    public static String apply(String template, String... pairs) {
        if (template == null) {
            return "";
        }
        String out = template;
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            out = out.replace("{" + pairs[i] + "}", pairs[i + 1] == null ? "" : pairs[i + 1]);
        }
        return out;
    }

    public static Map<String, String> defaults() {
        return DEFAULTS;
    }

    public static String defaultFor(String key) {
        return DEFAULTS.get(key.toLowerCase(Locale.ROOT));
    }
}
