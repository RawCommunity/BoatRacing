package es.jaie55.boatracing.util;

import es.jaie55.boatracing.BoatRacingPlugin;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Persists where racers were before a race so that a crash/restart mid-race can send them back.
 */
public final class CrashRecoveryStore {

    private final BoatRacingPlugin plugin;
    private final Map<UUID, Location> pending = new LinkedHashMap<>();
    private final Map<UUID, org.bukkit.GameMode> pendingModes = new LinkedHashMap<>();

    public CrashRecoveryStore(BoatRacingPlugin plugin) {
        this.plugin = plugin;
        load();
    }

    public void persist(Map<UUID, Location> homes, String trackName) {
        // Merge instead of clearing: several track sessions can be active at the same time.
        if (homes != null) {
            for (Map.Entry<UUID, Location> entry : homes.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null && entry.getValue().getWorld() != null) {
                    pending.put(entry.getKey(), entry.getValue().clone());
                }
            }
        }
        save(trackName);
    }

    /** Returns true when the player has a location pending from an interrupted race. */
    public boolean hasPending(UUID playerId) {
        return playerId != null && pending.containsKey(playerId);
    }

    /** Remembers the game mode to restore when the player reconnects (e.g. spectator crash). */
    public void persistMode(UUID playerId, org.bukkit.GameMode mode) {
        if (playerId == null) return;
        if (mode == null) {
            if (pendingModes.remove(playerId) != null) save(null);
            return;
        }
        pendingModes.put(playerId, mode);
        save(null);
    }

    public org.bukkit.GameMode peekMode(UUID playerId) {
        return playerId == null ? null : pendingModes.get(playerId);
    }

    public void clearMode(UUID playerId) {
        if (playerId != null && pendingModes.remove(playerId) != null) save(null);
    }

    /** Removes and returns the saved location for the player, persisting the removal. */
    public Location take(UUID playerId) {
        Location location = pending.remove(playerId);
        org.bukkit.GameMode mode = pendingModes.remove(playerId);
        if (location != null || mode != null) save(null);
        return location;
    }

    public Location peek(UUID playerId) {
        Location location = playerId == null ? null : pending.get(playerId);
        return location == null ? null : location.clone();
    }

    public void remove(UUID playerId) {
        if (playerId == null) return;
        boolean changed = pending.remove(playerId) != null;
        if (pendingModes.remove(playerId) != null) changed = true;
        if (changed) save(null);
    }

    public void clear() {
        if (pending.isEmpty() && pendingModes.isEmpty()) return;
        pending.clear();
        pendingModes.clear();
        save(null);
    }

    /** Removes only the recovery entries belonging to the given racers/session. */
    public void clear(java.util.Collection<UUID> playerIds) {
        if (playerIds == null || playerIds.isEmpty()
                || (pending.isEmpty() && pendingModes.isEmpty())) return;
        boolean changed = false;
        for (UUID id : playerIds) {
            if (pending.remove(id) != null) changed = true;
            if (pendingModes.remove(id) != null) changed = true;
        }
        if (changed) save(null);
    }

    private void save(String trackName) {
        DocumentStore store = plugin.getDocumentStore();
        if (store == null) return;
        YamlConfiguration yaml = new YamlConfiguration();
        if (trackName != null) yaml.set("track", trackName);
        for (Map.Entry<UUID, Location> entry : pending.entrySet()) {
            Location location = entry.getValue();
            String base = "players." + entry.getKey();
            yaml.set(base + ".world", location.getWorld().getName());
            yaml.set(base + ".x", location.getX());
            yaml.set(base + ".y", location.getY());
            yaml.set(base + ".z", location.getZ());
            yaml.set(base + ".yaw", location.getYaw());
            yaml.set(base + ".pitch", location.getPitch());
            org.bukkit.GameMode mode = pendingModes.get(entry.getKey());
            if (mode != null) yaml.set(base + ".gamemode", mode.name());
        }
        try {
            store.write("race-recovery.yml", yaml.saveToString());
        } catch (Exception exception) {
            plugin.getLogger().warning("Failed to persist race recovery data: " + exception.getMessage());
        }
    }

    private void load() {
        DocumentStore store = plugin.getDocumentStore();
        if (store == null) return;
        try {
            String content = store.read("race-recovery.yml");
            if (content == null || content.isBlank()) return;
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString(content);
            ConfigurationSection section = yaml.getConfigurationSection("players");
            if (section == null) return;
            for (String key : section.getKeys(false)) {
                try {
                    UUID id = UUID.fromString(key);
                    World world = Bukkit.getWorld(section.getString(key + ".world", ""));
                    if (world == null) continue;
                    Location location = new Location(world,
                            section.getDouble(key + ".x"),
                            section.getDouble(key + ".y"),
                            section.getDouble(key + ".z"),
                            (float) section.getDouble(key + ".yaw"),
                            (float) section.getDouble(key + ".pitch"));
                    pending.put(id, location);
                    String modeRaw = section.getString(key + ".gamemode", "");
                    if (modeRaw != null && !modeRaw.isBlank()) {
                        try {
                            pendingModes.put(id, org.bukkit.GameMode.valueOf(modeRaw.trim().toUpperCase(java.util.Locale.ROOT)));
                        } catch (IllegalArgumentException ignored) {
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            if (!pending.isEmpty()) {
                plugin.getLogger().warning("Interrupted race detected for " + pending.size()
                        + " player(s); they will be returned to their previous location when they join.");
            }
        } catch (Exception exception) {
            plugin.getLogger().warning("Failed to read race recovery data: " + exception.getMessage());
        }
    }
}
