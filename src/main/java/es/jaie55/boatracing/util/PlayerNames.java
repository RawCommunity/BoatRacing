package es.jaie55.boatracing.util;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.lang.reflect.Method;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Profile-safe player-name resolver. Avoids calling {@link OfflinePlayer#getName()} on newer
 * Paper versions when it could force legacy playerdata conversion on the main/placeholder thread.
 * Resolved names are cached briefly and the cache is bounded.
 */
public final class PlayerNames {
    private static final long CACHE_MILLIS = 300_000L;
    private static final int MAX_CACHE_ENTRIES = 4096;

    private record CachedName(String name, long at) {
    }

    private static final ConcurrentHashMap<UUID, CachedName> CACHE = new ConcurrentHashMap<>();

    private PlayerNames() {
    }

    private static boolean valid(String name) {
        return name != null && !name.isBlank();
    }

    public static String safeName(UUID id) {
        if (id == null) return null;
        Player online = Bukkit.getPlayer(id);
        if (online != null) {
            String name = online.getName();
            if (valid(name)) return name;
        }
        CachedName cached = freshCached(id, System.currentTimeMillis());
        if (cached != null) return cached.name();
        OfflinePlayer offline = Bukkit.getOfflinePlayer(id);
        return offline == null ? null : safeName(offline);
    }

    public static String safeName(OfflinePlayer target) {
        if (target == null) return null;
        Player online = target.getPlayer();
        if (online != null) {
            String name = online.getName();
            if (valid(name)) return name;
        }
        UUID id = target.getUniqueId();
        if (id == null) return null;
        long now = System.currentTimeMillis();
        CachedName cached = freshCached(id, now);
        if (cached != null) return cached.name();

        String resolved = null;
        boolean profileApiAvailable = false;
        try {
            Method getPlayerProfile = target.getClass().getMethod("getPlayerProfile");
            profileApiAvailable = true;
            Object profile = getPlayerProfile.invoke(target);
            if (profile != null) {
                try {
                    Method getName = profile.getClass().getMethod("getName");
                    Object rawName = getName.invoke(profile);
                    if (rawName instanceof String s && valid(s)) resolved = s;
                } catch (Throwable ignored) {
                }
            }
        } catch (NoSuchMethodException ignored) {
            // Older API without profile access: fall back to getName below.
        } catch (Throwable ignored) {
            profileApiAvailable = true;
        }
        if (!valid(resolved) && !profileApiAvailable) {
            try {
                String fallback = target.getName();
                if (valid(fallback)) resolved = fallback;
            } catch (Throwable ignored) {
            }
        }
        if (!valid(resolved)) return null;
        if (CACHE.size() >= MAX_CACHE_ENTRIES && !CACHE.containsKey(id)) {
            CACHE.entrySet().removeIf(e -> now - e.getValue().at() >= CACHE_MILLIS);
            if (CACHE.size() >= MAX_CACHE_ENTRIES) CACHE.clear();
        }
        CACHE.put(id, new CachedName(resolved, now));
        return resolved;
    }

    private static CachedName freshCached(UUID id, long now) {
        CachedName cached = CACHE.get(id);
        if (cached == null) return null;
        if (now - cached.at() < CACHE_MILLIS && valid(cached.name())) return cached;
        if (now - cached.at() >= CACHE_MILLIS) CACHE.remove(id, cached);
        return null;
    }
}
