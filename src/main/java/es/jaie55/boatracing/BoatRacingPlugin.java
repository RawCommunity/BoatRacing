package es.jaie55.boatracing;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
// No TabExecutor needed: JavaPlugin already handles CommandExecutor and TabCompleter when overriding methods
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import es.jaie55.boatracing.team.TeamManager;
import es.jaie55.boatracing.ui.TeamGUI;
import es.jaie55.boatracing.util.Text;
import es.jaie55.boatracing.util.SchedulerCompat;
import es.jaie55.boatracing.update.UpdateChecker;
import es.jaie55.boatracing.update.UpdateNotifier;
import es.jaie55.boatracing.track.TrackConfig;
import es.jaie55.boatracing.track.TrackLibrary;
import es.jaie55.boatracing.track.Region;
import es.jaie55.boatracing.track.SelectionUtils;
import es.jaie55.boatracing.race.RaceManager;
import es.jaie55.boatracing.reward.RewardManager;
import es.jaie55.boatracing.setup.SetupWizard;
import es.jaie55.boatracing.util.MessageManager;
import es.jaie55.boatracing.util.DocumentStore;
import es.jaie55.boatracing.util.DocumentStoreFactory;
import es.jaie55.boatracing.util.PracticeGhostManager;
import es.jaie55.boatracing.util.PracticeStatsManager;
import es.jaie55.boatracing.util.StatsManager;
import es.jaie55.boatracing.placeholder.BoatRacingPlaceholderExpansion;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

public class BoatRacingPlugin extends JavaPlugin {
    private static BoatRacingPlugin instance;
    private TeamManager teamManager;
    private TeamGUI teamGUI;
    private es.jaie55.boatracing.ui.AdminGUI adminGUI;
    private es.jaie55.boatracing.ui.AdminRaceGUI adminRaceGUI;
    private String prefix;
    private UpdateChecker updateChecker;
    private TrackConfig trackConfig;
    private TrackLibrary trackLibrary;
    private RaceManager raceManager;
    private final java.util.Map<String, RaceManager> raceSessions = new java.util.LinkedHashMap<>();
    private boolean mapVoteOpen = false;
    private final java.util.Map<String, Integer> mapVoteCounts = new java.util.LinkedHashMap<>();
    private final java.util.Map<java.util.UUID, String> mapVotesByPlayer = new java.util.HashMap<>();
    private SchedulerCompat.TaskHandle mapVoteTask;
    private String mapVoteCommandLabel = "boatracing";
    private RewardManager rewardManager;
    private SetupWizard setupWizard;
    private es.jaie55.boatracing.setup.AutoTraceManager autoTraceManager;
    private es.jaie55.boatracing.setup.GateToolManager gateToolManager;
    private es.jaie55.boatracing.util.DiscordWebhook discordWebhook;
    private es.jaie55.boatracing.util.PlayerPrefsManager playerPrefsManager;
    private es.jaie55.boatracing.cosmetics.CosmeticsCatalog cosmeticsCatalog;
    private es.jaie55.boatracing.cosmetics.CosmeticPurchaseManager purchaseManager;
    private es.jaie55.boatracing.integrations.VaultEconomy vaultEconomy;
    private es.jaie55.boatracing.api.internal.BoatRacingAPIImpl apiImpl;
    private final java.util.List<es.jaie55.boatracing.api.HudProvider> hudProviders =
            new java.util.concurrent.CopyOnWriteArrayList<>();
    private boolean apiEnabled = true;
    private boolean apiLogExtensions = false;
    private es.jaie55.boatracing.util.PerformanceProfile performanceProfile =
            es.jaie55.boatracing.util.PerformanceProfile.BALANCED;
    private es.jaie55.boatracing.extension.ExtensionManager extensionManager;

    // Setup undo/redo history and checkpoint clipboard
    private record SetupSnapshot(java.util.List<java.util.Map<String, Object>> checkpoints,
                                 es.jaie55.boatracing.track.Region finish) {
    }

    private static final int SETUP_HISTORY_LIMIT = 20;
    private final java.util.Deque<SetupSnapshot> setupUndo = new java.util.ArrayDeque<>();
    private final java.util.Deque<SetupSnapshot> setupRedo = new java.util.ArrayDeque<>();
    private final java.util.List<es.jaie55.boatracing.track.CheckpointShape> setupClipboard =
            new java.util.ArrayList<>();
    private es.jaie55.boatracing.cosmetics.TitleManager titleManager;
    private es.jaie55.boatracing.cosmetics.TrailManager trailManager;
    private es.jaie55.boatracing.ui.CosmeticsGUI cosmeticsGUI;
    private es.jaie55.boatracing.ui.StatsGUI statsGUI;
    private MessageManager messageManager;
    private DocumentStore documentStore;
    private es.jaie55.boatracing.util.CrashRecoveryStore crashRecoveryStore;
    private long raceBoatCleanupUntil;
    private StatsManager statsManager;
    private PracticeStatsManager practiceStatsManager;
    private PracticeGhostManager practiceGhostManager;
    private BoatRacingPlaceholderExpansion placeholderExpansion;
    private es.jaie55.boatracing.track.SelectionVisualizer selectionVisualizer;
    private es.jaie55.boatracing.ui.AdminTracksGUI tracksGUI;
    private es.jaie55.boatracing.ui.VoteGUI voteGUI;
    // Last latest-version announced in console due to 5-minute silent checks (to avoid duplicate prints)
    private volatile String lastConsoleAnnouncedVersion = null;
    // Track pending disband confirmations per player
    private final java.util.Set<java.util.UUID> pendingDisband = new java.util.HashSet<>();
    private final java.util.Map<java.util.UUID, java.util.UUID> pendingTransfer = new java.util.HashMap<>();
    private final java.util.Map<java.util.UUID, java.util.UUID> pendingKick = new java.util.HashMap<>();
        /** Fixed GitHub Issues URL shown to admins by /boatracing debug. */
    private static final String BUG_REPORT_URL = "https://github.com/Jaie55/BoatRacing/issues";

    private static final java.util.List<String> BUNDLED_LANGUAGE_CODES = java.util.Arrays.asList(            "en", "es", "es_419", "fr", "pt_BR", "pt_PT", "de", "it", "pl", "tr", "ja", "ko", "sv", "zh_TW", "zh_CN", "ru",
            "uk", "id", "ar", "nl", "cs", "vi", "th", "tl", "da", "no", "fi"
        );

    public static BoatRacingPlugin getInstance() { return instance; }
    public TeamManager getTeamManager() { return teamManager; }
    public String pref() { return prefix; }
    public es.jaie55.boatracing.ui.AdminGUI getAdminGUI() { return adminGUI; }
    public es.jaie55.boatracing.ui.AdminRaceGUI getAdminRaceGUI() { return adminRaceGUI; }
    public es.jaie55.boatracing.ui.TeamGUI getTeamGUI() { return teamGUI; }
    public RaceManager getRaceManager() { return raceManager; }
    public RewardManager getRewardManager() { return rewardManager; }
    public TrackConfig getTrackConfig() { return trackConfig; }
    public TrackLibrary getTrackLibrary() { return trackLibrary; }
    public SetupWizard getSetupWizard() { return setupWizard; }
    public es.jaie55.boatracing.setup.AutoTraceManager getAutoTraceManager() { return autoTraceManager; }
    public es.jaie55.boatracing.util.DiscordWebhook getDiscordWebhook() { return discordWebhook; }
    public es.jaie55.boatracing.util.PlayerPrefsManager getPlayerPrefsManager() { return playerPrefsManager; }
    public es.jaie55.boatracing.cosmetics.CosmeticsCatalog getCosmeticsCatalog() { return cosmeticsCatalog; }
    public es.jaie55.boatracing.cosmetics.CosmeticPurchaseManager getPurchaseManager() { return purchaseManager; }
    public es.jaie55.boatracing.integrations.VaultEconomy getVaultEconomy() { return vaultEconomy; }
    public boolean isApiEnabled() { return apiEnabled; }
    public java.util.List<es.jaie55.boatracing.api.HudProvider> getHudProviders() { return hudProviders; }
    public es.jaie55.boatracing.util.PerformanceProfile getPerformanceProfile() { return performanceProfile; }
    public es.jaie55.boatracing.extension.ExtensionManager getExtensionManager() { return extensionManager; }
    public es.jaie55.boatracing.setup.GateToolManager getGateToolManager() { return gateToolManager; }

    /** Extension API instance, created on demand even when the Bukkit service is disabled. */
    public es.jaie55.boatracing.api.BoatRacingAPI getExtensionApi() {
        if (apiImpl == null) apiImpl = new es.jaie55.boatracing.api.internal.BoatRacingAPIImpl(this);
        return apiImpl;
    }
    public es.jaie55.boatracing.cosmetics.TitleManager getTitleManager() { return titleManager; }
    public es.jaie55.boatracing.cosmetics.TrailManager getTrailManager() { return trailManager; }
    public es.jaie55.boatracing.ui.CosmeticsGUI getCosmeticsGUI() { return cosmeticsGUI; }
    public es.jaie55.boatracing.ui.StatsGUI getStatsGUI() { return statsGUI; }
    public es.jaie55.boatracing.ui.AdminTracksGUI getTracksGUI() { return tracksGUI; }
    public es.jaie55.boatracing.ui.VoteGUI getVoteGUI() { return voteGUI; }
    public MessageManager msg() { return messageManager; }
    public StatsManager getStatsManager() { return statsManager; }
    public PracticeStatsManager getPracticeStatsManager() { return practiceStatsManager; }
    public PracticeGhostManager getPracticeGhostManager() { return practiceGhostManager; }
    public DocumentStore getDocumentStore() { return documentStore; }

    public es.jaie55.boatracing.util.CrashRecoveryStore getCrashRecoveryStore() { return crashRecoveryStore; }
    public java.util.Collection<RaceManager> getAllRaceManagers() {
        java.util.List<RaceManager> out = new java.util.ArrayList<>();
        out.addAll(raceSessions.values());
        if (raceManager != null && !out.contains(raceManager)) out.add(raceManager);
        return out;
    }

    private RaceManager findRaceSessionByKey(String trackKey) {
        for (java.util.Map.Entry<String, RaceManager> e : raceSessions.entrySet()) {
            if (e.getKey().equalsIgnoreCase(trackKey)) return e.getValue();
        }
        return null;
    }

    public RaceManager getRaceManagerByTrack(String trackName) {
        if (trackName == null || trackName.isBlank()) return null;
        String key = resolveTrackSessionKey(trackName);
        if (key.equalsIgnoreCase("unsaved")) return raceManager;
        RaceManager session = findRaceSessionByKey(key);
        if (session != null) return session;
        return key.equalsIgnoreCase("unsaved") ? raceManager : null;
    }

    public RaceManager getOrCreateRaceManagerByTrack(String trackName) {
        if (trackName == null || trackName.isBlank()) return raceManager;
        return getOrCreateRaceSession(trackName);
    }

    public boolean isTrackSessionBusy(String trackName) {
        RaceManager rm = getRaceManagerByTrack(trackName);
        return rm != null && (rm.isRunning() || rm.isRegistering() || rm.isCountdownActive());
    }

    /** Whether the shared selected/unsaved TrackConfig is currently owned by an active session. */
    public boolean isSharedTrackConfigBusy() {
        if (trackConfig == null) return false;
        if (raceManager != null && raceManager.getTrack() == trackConfig
                && (raceManager.isRunning() || raceManager.isRegistering() || raceManager.isCountdownActive())) {
            return true;
        }
        for (RaceManager rm : getAllRaceManagers()) {
            if (rm == null || rm.getTrack() != trackConfig) continue;
            if (rm.isRunning() || rm.isRegistering() || rm.isCountdownActive()) return true;
        }
        return false;
    }

    public void discardInactiveRaceSession(String trackName) {
        if (trackName == null || trackName.isBlank()) return;
        String key = normalizeTrackKey(trackName);
        if (key.equalsIgnoreCase("unsaved")) return;

        java.util.Iterator<java.util.Map.Entry<String, RaceManager>> it = raceSessions.entrySet().iterator();
        while (it.hasNext()) {
            java.util.Map.Entry<String, RaceManager> e = it.next();
            if (!e.getKey().equalsIgnoreCase(key)) continue;
            RaceManager rm = e.getValue();
            if (rm == null || (!rm.isRunning() && !rm.isRegistering() && !rm.isCountdownActive())) {
                // Keep inactive sessions that still serve /race back windows (their expiry
                // tasks and saved pre-race locations live in the RaceManager).
                if (rm == null || !rm.hasPendingBackWindows()) it.remove();
            }
            break;
        }
    }

    public RaceManager getRaceManagerForPlayer(java.util.UUID playerId) {
        if (playerId == null) return null;
        for (RaceManager rm : getAllRaceManagers()) {
            if (rm == null) continue;
            if ((rm.isRunning() || rm.isCountdownActive()) && rm.isParticipant(playerId)) return rm;
            if (rm.isCountdownActive() && rm.isCountdownLocked(playerId)) return rm;
            if (rm.isRegistering() && rm.getRegistered().contains(playerId)) return rm;
        }
        return null;
    }

    /** Whether the player can manage races on the currently loaded track (admin perms OR player-start flag). */
    public boolean canManageRace(Player p) {
        return canManageRace(p, trackConfig);
    }

    public boolean canManageRace(Player p, TrackConfig raceTrack) {
        return p != null && canManageRace((CommandSender) p, raceTrack);
    }

    /** Whether the command sender can manage races on the given track (console needs admin/setup). */
    public boolean canManageRace(CommandSender sender, TrackConfig raceTrack) {
        if (sender == null) return false;
        if (sender.hasPermission("boatracing.race.admin") || sender.hasPermission("boatracing.setup")) return true;
        if (!(sender instanceof Player)) return false;
        boolean global = getConfig().getBoolean("player-actions.allow-player-race-start", false);
        return raceTrack != null && raceTrack.getRacingBoolean("allow-player-start", global);
    }

    private boolean canOpenMapVote(Player p) {
        return p != null && canOpenMapVote((CommandSender) p);
    }

    private boolean canOpenMapVote(CommandSender sender) {
        return sender != null && (sender.hasPermission("boatracing.race.voteopen")
                || sender.hasPermission("boatracing.race.admin")
                || sender.hasPermission("boatracing.setup"));
    }

    private static void playCommandSound(Player p, org.bukkit.Sound sound, float volume, float pitch) {
        if (p == null || !p.isOnline()) return;
        try {
            p.playSound(p.getLocation(), sound, volume, pitch);
        } catch (Throwable ignored) {
        }
    }

    /** Rejects a player-only subcommand from console without a targeted player. */
    private boolean requireCommandPlayer(CommandSender sender, Player p) {
        if (p != null) return true;
        sender.sendMessage(Text.colorize(prefix + msg().get("general.players-only")));
        return false;
    }

    private String localizeTrackRequirement(String requirementKey) {
        if (requirementKey == null || requirementKey.isBlank()) return "";
        String fullKey = "race.requirements." + requirementKey;
        String translated = msg().get(fullKey);
        return fullKey.equals(translated) ? requirementKey : translated;
    }

    public String formatTrackRequirements(java.util.List<String> requirementKeys) {
        if (requirementKeys == null || requirementKeys.isEmpty()) return msg().get("general.none");
        java.util.List<String> localized = new java.util.ArrayList<>();
        for (String requirementKey : requirementKeys) {
            String value = localizeTrackRequirement(requirementKey);
            if (!value.isBlank()) localized.add(value);
        }
        if (localized.isEmpty()) return msg().get("general.none");
        return String.join(", ", localized);
    }

    private static String normalizePracticeTrackToken(String token) {
        if (token == null || token.isBlank()) return "unsaved";
        return token.trim().replace(' ', '_').toLowerCase(java.util.Locale.ROOT);
    }

    private String statsUnsavedTrackLabel() {
        String key = "stats.track-unsaved-label";
        String localized = msg().get(key);
        return key.equals(localized) ? msg().get("general.unsaved") : localized;
    }

    private String resolvePracticeTrackDisplayName(String token) {
        if (token == null || token.isBlank()) return msg().get("general.none");
        if ("unsaved".equalsIgnoreCase(token)) return statsUnsavedTrackLabel();
        if (trackLibrary != null) {
            for (String trackName : trackLibrary.list()) {
                if (normalizePracticeTrackToken(trackName).equalsIgnoreCase(token)) return trackName;
            }
        }
        return token.replace('_', ' ');
    }

    private static String formatMillis(long millis) {
        long sec = millis / 1000L;
        long ms = millis % 1000L;
        long m = sec / 60L;
        long s = sec % 60L;
        return String.format(java.util.Locale.ROOT, "%d:%02d.%03d", m, s, ms);
    }

    private String formatOptionalMillis(Long millis) {
        if (millis == null || millis < 0L) return msg().get("general.none");
        return formatMillis(millis);
    }

    private java.util.Map<Integer, Long> sanitizePracticeSectors(java.util.Map<Integer, Long> sectors) {
        java.util.Map<Integer, Long> out = new java.util.TreeMap<>();
        if (sectors == null || sectors.isEmpty()) return out;

        for (java.util.Map.Entry<Integer, Long> entry : sectors.entrySet()) {
            Integer section = entry.getKey();
            Long millis = entry.getValue();
            if (section == null || section <= 0 || millis == null || millis <= 0L) continue;
            out.put(section, millis);
        }
        return out;
    }

    private boolean hasDisplayablePracticeSectors(java.util.Map<Integer, Long> sectors) {
        return !sanitizePracticeSectors(sectors).isEmpty();
    }

    private String formatPracticeSectors(java.util.Map<Integer, Long> sectors) {
        java.util.Map<Integer, Long> cleaned = sanitizePracticeSectors(sectors);
        if (cleaned.isEmpty()) return msg().get("stats.sectors-none");

        java.util.List<String> parts = new java.util.ArrayList<>();
        for (java.util.Map.Entry<Integer, Long> entry : cleaned.entrySet()) {
            parts.add("S" + entry.getKey() + "=" + formatMillis(entry.getValue()));
        }
        return String.join(", ", parts);
    }

    private String formatPositionLabel(int position) {
        return switch (position) {
            case 1 -> msg().get("stats.position.first");
            case 2 -> msg().get("stats.position.second");
            case 3 -> msg().get("stats.position.third");
            default -> msg().get("stats.position.nth", "n", String.valueOf(position));
        };
    }

    // Avoid OfflinePlayer#getName in tab/lookup paths because it may force playerdata
    // conversion on newer Paper versions and log errors for malformed legacy data.
    private String safeOfflineName(org.bukkit.OfflinePlayer target) {
        return es.jaie55.boatracing.util.PlayerNames.safeName(target);
    }

    private String displayName(org.bukkit.OfflinePlayer target) {
        if (target == null) return msg().get("general.none");
        String name = safeOfflineName(target);
        if (name != null && !name.isBlank()) return name;
        java.util.UUID id = target.getUniqueId();
        return id != null ? id.toString() : msg().get("general.none");
    }

    private void sendStatsReport(CommandSender viewer, org.bukkit.OfflinePlayer target) {
        if (viewer == null || target == null) return;
        java.util.UUID targetId = target.getUniqueId();
        if (targetId == null) return;

        if (statsManager == null) statsManager = new StatsManager(this);
        if (practiceStatsManager == null) practiceStatsManager = new PracticeStatsManager(this);

        String targetName = displayName(target);
        boolean self = viewer instanceof org.bukkit.entity.Player viewerPlayer
                && viewerPlayer.getUniqueId().equals(targetId);
        viewer.sendMessage(Text.colorize(prefix + msg().get(self ? "stats.header-self" : "stats.header-other", "player", targetName)));
        viewer.sendMessage(Text.colorize(msg().get("stats.line-player", "player", targetName)));
        if (titleManager != null) {
            String titleId = titleManager.resolvedTitle(targetId);
            if (titleId != null) {
                viewer.sendMessage(Text.colorize(msg().get("stats.line-title", "title", titleManager.displayName(titleId))));
            }
        }
        if (playerPrefsManager != null) {
            String trailId = playerPrefsManager.getTrail(targetId);
            if (trailId != null) {
                String name = trailId;
                if (cosmeticsCatalog != null) {
                    var trail = cosmeticsCatalog.trailById(trailId);
                    if (trail != null) name = msg().get(trail.messageKey());
                }
                viewer.sendMessage(Text.colorize(msg().get("stats.line-trail", "trail", name)));
            }
            String checkpointId = playerPrefsManager.getCheckpointEffect(targetId);
            if (checkpointId != null) {
                var checkpoint = es.jaie55.boatracing.cosmetics.CheckpointEffectType.byId(checkpointId);
                if (checkpoint != null) {
                    viewer.sendMessage(Text.colorize(msg().get("stats.line-checkpoint", "effect", msg().get(checkpoint.messageKey()))));
                }
            }
        }

        java.util.Optional<es.jaie55.boatracing.team.Team> teamOpt = teamManager.getTeamByMember(targetId);
        String teamName = teamOpt.map(es.jaie55.boatracing.team.Team::getName).orElse(msg().get("general.none"));

        viewer.sendMessage(Text.colorize(msg().get("stats.line-team", "team", teamName)));
        viewer.sendMessage(Text.colorize(msg().get("stats.line-best-race", "time", formatOptionalMillis(statsManager.getPlayerBestRace(targetId)))));
        viewer.sendMessage(Text.colorize(msg().get("stats.line-best-lap", "time", formatOptionalMillis(statsManager.getPlayerBestLap(targetId)))));

        viewer.sendMessage(Text.colorize(msg().get("stats.positions-header")));
        java.util.Map<Integer, Integer> positions = statsManager.getPlayerPositions(targetId);
        if (positions.isEmpty()) {
            viewer.sendMessage(Text.colorize(msg().get("stats.positions-none")));
        } else {
            for (java.util.Map.Entry<Integer, Integer> entry : positions.entrySet()) {
                viewer.sendMessage(Text.colorize(msg().get(
                        "stats.position-line",
                        "position", formatPositionLabel(entry.getKey()),
                        "count", String.valueOf(entry.getValue())
                )));
            }
        }

        viewer.sendMessage(Text.colorize(msg().get("stats.practice-header")));
        java.util.Map<String, PracticeStatsManager.PlayerTrackStatsView> practiceByTrack = practiceStatsManager.getAllTrackStats(targetId);
        if (practiceByTrack.isEmpty()) {
            viewer.sendMessage(Text.colorize(msg().get("stats.practice-none")));
            return;
        }

        for (java.util.Map.Entry<String, PracticeStatsManager.PlayerTrackStatsView> entry : practiceByTrack.entrySet()) {
            String trackName = resolvePracticeTrackDisplayName(entry.getKey());
            PracticeStatsManager.PlayerTrackStatsView stats = entry.getValue();
            viewer.sendMessage(Text.colorize(msg().get(
                    "stats.practice-track",
                    "track", trackName,
                    "best_run", formatOptionalMillis(stats.getBestRunMillis()),
                    "last_run", formatOptionalMillis(stats.getLastRunMillis()),
                    "best_lap", formatOptionalMillis(stats.getBestLapMillis()),
                    "last_lap", formatOptionalMillis(stats.getLastLapMillis())
            )));

            if (hasDisplayablePracticeSectors(stats.getBestSectorMillis())) {
                viewer.sendMessage(Text.colorize(msg().get("stats.practice-sectors-best", "sectors", formatPracticeSectors(stats.getBestSectorMillis()))));
            }
        }
    }

    private boolean isActiveTrackRequest(String name) {
        if (name == null) return false;
        String current = trackLibrary != null ? trackLibrary.getCurrent() : null;
        if (current == null) return name.equalsIgnoreCase("unsaved");
        return current.equalsIgnoreCase(name);
    }

    private boolean ensureRaceTrackLoaded(String name) {
        if (isActiveTrackRequest(name)) return true;
        return trackLibrary != null && trackLibrary.exists(name) && trackLibrary.select(name);
    }

    private String normalizeTrackKey(String name) {
        if (name == null || name.isBlank()) return "unsaved";
        String trimmed = name.trim();
        if (trimmed.equalsIgnoreCase("unsaved")) return "unsaved";
        if (trackLibrary != null) {
            String sanitized = trackLibrary.normalizeName(trimmed);
            if (sanitized != null && !sanitized.isBlank()) return sanitized;
        }
        return trimmed;
    }

    private static String normalizeLanguageCode(String code) {
        if (code == null) return "en";
        String normalized = code.trim();
        return normalized.isEmpty() ? "en" : normalized;
    }

    private static boolean isValidLanguageCode(String code) {
        return code != null && code.matches("[A-Za-z0-9_-]+");
    }

    private java.util.Set<String> getAvailableLanguageCodes() {
        java.util.LinkedHashSet<String> codes = new java.util.LinkedHashSet<>(BUNDLED_LANGUAGE_CODES);
        java.io.File langFolder = es.jaie55.boatracing.util.MessageManager.languageFolder(this);
        java.io.File[] localBundles = langFolder.listFiles((dir, name) -> name != null && name.startsWith("messages_") && name.endsWith(".yml"));
        if (localBundles != null) {
            for (java.io.File file : localBundles) {
                String name = file.getName();
                String code = name.substring("messages_".length(), name.length() - ".yml".length());
                if (isValidLanguageCode(code)) codes.add(code);
            }
        }
        return codes;
    }

    private boolean hasLanguageBundle(String code) {
        if (!isValidLanguageCode(code)) return false;
        String filename = "messages_" + code + ".yml";
        java.io.File customBundle = new java.io.File(es.jaie55.boatracing.util.MessageManager.languageFolder(this), filename);
        if (customBundle.exists() && customBundle.isFile()) return true;
        try (InputStream bundled = getResource("lang/" + filename)) {
            return bundled != null;
        } catch (Exception ignored) {
            return false;
        }
    }

    private String resolveCanonicalLanguageCode(String code) {
        String normalized = normalizeLanguageCode(code);
        for (String available : getAvailableLanguageCodes()) {
            if (available.equalsIgnoreCase(normalized)) return available;
        }
        return normalized;
    }

    private boolean trackExistsForRace(String name) {
        String key = normalizeTrackKey(name);
        if (key.equalsIgnoreCase("unsaved")) return true;
        return trackLibrary != null && trackLibrary.exists(key);
    }

    private java.io.File trackFileForName(String trackName) {
        String key = normalizeTrackKey(trackName);
        return new java.io.File(new java.io.File(getDataFolder(), "tracks"), key + ".yml");
    }

    /** @return the track currently selected in setup (TrackLibrary current), or null. */
    public String getSelectedTrackName() {
        return trackLibrary != null ? trackLibrary.getCurrent() : null;
    }

    /**
     * Resolves the TrackConfig instance that owns the given track, so extension data writes never
     * clobber an active session snapshot: the shared selected instance, the session's own track
     * config, or a temporary instance loaded from the track file.
     */
    public TrackConfig getTrackConfigForWrite(String trackName) {
        String key = normalizeTrackKey(trackName);
        if (key.equalsIgnoreCase("unsaved")) return trackConfig;
        RaceManager session = findRaceSessionByKey(key);
        if (session != null && session.getTrack() != null) return session.getTrack();
        if (trackLibrary != null && trackLibrary.getCurrent() != null
                && trackLibrary.getCurrent().equalsIgnoreCase(key)) {
            return trackConfig;
        }
        if (trackLibrary != null && trackLibrary.exists(key)) {
            TrackConfig holder = new TrackConfig(getDataFolder());
            holder.setBackingFile(trackFileForName(key));
            return holder;
        }
        return null;
    }

    public Object getExtensionTrackValue(String trackName, String extension, String key) {
        TrackConfig track = getTrackConfigForWrite(trackName);
        return track == null ? null : track.getExtensionValue(extension, key);
    }

    public boolean setExtensionTrackValue(String trackName, String extension, String key, Object value) {
        TrackConfig track = getTrackConfigForWrite(trackName);
        if (track == null) return false;
        track.setExtensionValue(extension, key, value);
        return true;
    }

    public boolean removeExtensionTrackValue(String trackName, String extension, String key) {
        TrackConfig track = getTrackConfigForWrite(trackName);
        if (track == null) return false;
        track.removeExtensionValue(extension, key);
        return true;
    }

    private String resolveTrackSessionKey(String trackName) {
        String key = normalizeTrackKey(trackName);
        if (key.equalsIgnoreCase("unsaved") && trackLibrary != null
                && trackLibrary.getCurrent() != null && !trackLibrary.getCurrent().isBlank()) {
            return normalizeTrackKey(trackLibrary.getCurrent());
        }
        return key;
    }

    private RaceManager getOrCreateRaceSession(String trackName) {
        String key = resolveTrackSessionKey(trackName);
        if (key.equalsIgnoreCase("unsaved")) return raceManager;

        RaceManager existing = findRaceSessionByKey(key);
        if (existing != null) return existing;

        if (!trackExistsForRace(key)) return null;
        TrackConfig cfg;
        if (trackLibrary != null && trackLibrary.getCurrent() != null
                && trackLibrary.getCurrent().equalsIgnoreCase(key)) {
            // Share the selected track's instance so setup and the race session cannot keep
            // stale snapshots over the same .yml file. TrackLibrary discards inactive sessions
            // and blocks switching while this session is busy.
            cfg = trackConfig;
        } else {
            cfg = new TrackConfig(getDataFolder());
            cfg.setBackingFile(trackFileForName(key));
        }
        RaceManager created = new RaceManager(this, cfg, key);
        raceSessions.put(key, created);
        return created;
    }

    private boolean isPlayerBusyInAnyOtherRace(java.util.UUID playerId, RaceManager target) {
        if (playerId == null) return false;
        for (RaceManager rm : getAllRaceManagers()) {
            if (rm == null || rm == target) continue;
            if (rm.isCountdownActive() && rm.isCountdownLocked(playerId)) return true;
            if ((rm.isRegistering() && rm.getRegistered().contains(playerId)) || (rm.isRunning() && rm.getParticipants().contains(playerId))) {
                return true;
            }
        }
        return false;
    }

    private boolean isInRunningRace(java.util.UUID playerId) {
        if (playerId == null) return false;
        for (RaceManager rm : getAllRaceManagers()) {
            if (rm != null && rm.isRunning() && rm.isParticipant(playerId)) return true;
        }
        return false;
    }

    private void tickPlayerAcrossRaceSessions(Player player, org.bukkit.Location from, org.bukkit.Location to) {
        if (player == null || to == null) return;
        java.util.UUID playerId = player.getUniqueId();
        for (RaceManager rm : getAllRaceManagers()) {
            if (rm == null || !rm.isRunning()) continue;
            if (!rm.isParticipant(playerId)) continue;
            rm.tickPlayer(player, from, to);
            return;
        }
    }

    private boolean shouldPreventVehicleExitAcrossRaceSessions(java.util.UUID playerId) {
        if (playerId == null) return false;
        for (RaceManager rm : getAllRaceManagers()) {
            if (rm != null && rm.shouldPreventVehicleExit(playerId)) return true;
        }
        return false;
    }

    /** Exits spectator mode cleanly before a player joins a race or starts practice. */
    private void stopSpectatingIfNeeded(org.bukkit.entity.Player player) {
        if (player == null) return;
        for (RaceManager rm : getAllRaceManagers()) {
            if (rm != null && rm.isSpectating(player)) {
                rm.stopSpectating(player, true);
                return;
            }
        }
    }

    /** True while the entity is a race-spawned boat tracked by any active race session. */
    private boolean isActiveRaceVehicle(org.bukkit.entity.Entity entity) {
        if (entity == null) return false;
        for (RaceManager rm : getAllRaceManagers()) {
            if (rm != null && rm.isRaceVehicle(entity)) return true;
        }
        return false;
    }

    /** Teleports a reconnecting player back to their saved pre-race location, retrying if needed. */
    private void scheduleCrashRecoveryReturn(org.bukkit.entity.Player player,
                                             org.bukkit.Location back,
                                             int retriesLeft) {
        if (player == null || back == null || back.getWorld() == null) return;
        long delay = retriesLeft == 2 ? 10L : 20L;
        SchedulerCompat.runLater(this, () -> {
            if (!player.isOnline()) return;
            org.bukkit.GameMode savedMode = crashRecoveryStore.peekMode(player.getUniqueId());
            if (savedMode != null) {
                try {
                    if (player.getGameMode() != savedMode) player.setGameMode(savedMode);
                } catch (Throwable ignored) {
                }
            }
            try {
                if (player.isInsideVehicle()) player.leaveVehicle();
            } catch (Throwable ignored) {
            }
            boolean teleported;
            try {
                teleported = player.teleport(back);
            } catch (Throwable throwable) {
                teleported = false;
            }
            boolean arrived = teleported
                    && player.getWorld() != null
                    && player.getWorld().equals(back.getWorld())
                    && player.getLocation().distanceSquared(back) <= 4.0;
            if (arrived) {
                crashRecoveryStore.remove(player.getUniqueId());
                player.sendMessage(Text.colorize(prefix + msg().get("race.recovery.returned")));
                return;
            }
            if (retriesLeft > 0) scheduleCrashRecoveryReturn(player, back, retriesLeft - 1);
        }, delay);
    }

    private org.bukkit.entity.Player findOnlinePlayerIgnoreCase(String name) {
        if (name == null || name.isBlank()) return null;
        org.bukkit.entity.Player exact = Bukkit.getPlayerExact(name);
        if (exact != null) return exact;
        for (org.bukkit.entity.Player online : Bukkit.getOnlinePlayers()) {
            if (online.getName() != null && online.getName().equalsIgnoreCase(name)) return online;
        }
        return null;
    }

    /** True when this player must not mount the target boat/raft (another user's boat). */
    private boolean shouldBlockBoatMount(org.bukkit.entity.Player player, org.bukkit.entity.Entity target) {
        if (player == null || target == null) return false;
        String type = target.getType().name();
        if (!type.endsWith("BOAT") && !type.endsWith("RAFT")) return false;
        org.bukkit.entity.Entity current = player.getVehicle();
        if (current != null && current.getUniqueId().equals(target.getUniqueId())) return false;
        // Never enter a race-spawned boat assigned to another racer.
        for (RaceManager rm : getAllRaceManagers()) {
            if (rm == null) continue;
            if (rm.isRaceVehicle(target) && !rm.isOwnRaceVehicle(player.getUniqueId(), target)) return true;
        }
        // Never enter a boat that already carries another player.
        for (org.bukkit.entity.Entity passenger : target.getPassengers()) {
            if (passenger instanceof Player other && !other.getUniqueId().equals(player.getUniqueId())) return true;
        }
        // A player already riding a boat must not switch directly into another boat.
        return current != null;
    }

    private boolean openVotedTrackRegistration(String trackName) {
        if (!trackExistsForRace(trackName)) return false;
        RaceManager rm = getOrCreateRaceSession(trackName);
        if (rm == null || rm.getTrack() == null || !rm.getTrack().isReady()) return false;
        if (rm.isRunning() || rm.isRegistering() || rm.isCountdownActive()) return false;

        rm.loadSettings();
        if (!rm.getTrack().isReady()) return false;
        int laps = rm.getTotalLaps();
        return rm.openRegistration(laps, null);
    }

    private void sendMapVoteNextStepToPrivileged(String winner) {
        String line = Text.colorize(pref() + msg().get("race.vote.next-step", "winner", winner, "label", mapVoteCommandLabel));
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (canOpenMapVote(online)) {
                online.sendMessage(line);
            }
        }
        Bukkit.getConsoleSender().sendMessage(line);
    }

    private void closeMapVote(boolean announceResult) {
        if (!mapVoteOpen) return;
        mapVoteOpen = false;
        if (mapVoteTask != null) {
            try { mapVoteTask.cancel(); } catch (Exception ignored) { getLogger().finer("Failed to cancel map vote task: " + ignored.getMessage()); }
            mapVoteTask = null;
        }

        if (!announceResult) {
            mapVoteCounts.clear();
            mapVotesByPlayer.clear();
            mapVoteCommandLabel = "boatracing";
            return;
        }

        if (mapVoteCounts.isEmpty()) {
            Bukkit.broadcastMessage(Text.colorize(pref() + msg().get("race.vote.ended-no-options")));
            mapVoteCounts.clear();
            mapVotesByPlayer.clear();
            mapVoteCommandLabel = "boatracing";
            return;
        }

        int max = Integer.MIN_VALUE;
        java.util.List<String> winners = new java.util.ArrayList<>();
        for (java.util.Map.Entry<String, Integer> e : mapVoteCounts.entrySet()) {
            int v = e.getValue();
            if (v > max) {
                max = v;
                winners.clear();
                winners.add(e.getKey());
            } else if (v == max) {
                winners.add(e.getKey());
            }
        }

        String winner = winners.isEmpty() ? null : winners.get(java.util.concurrent.ThreadLocalRandom.current().nextInt(winners.size()));
        if (winner == null) {
            Bukkit.broadcastMessage(Text.colorize(pref() + msg().get("race.vote.ended-no-winner")));
        } else {
            if (trackLibrary != null && trackExistsForRace(winner)) {
                try { trackLibrary.select(winner); } catch (Exception ignored) { getLogger().finer("Could not select voted track: " + ignored.getMessage()); }
            }
            Bukkit.broadcastMessage(Text.colorize(pref() + msg().get("race.vote.ended-winner", "winner", winner, "votes", String.valueOf(max))));
            if (!openVotedTrackRegistration(winner)) {
                sendMapVoteNextStepToPrivileged(winner);
            }
        }

        mapVoteCounts.clear();
        mapVotesByPlayer.clear();
        mapVoteCommandLabel = "boatracing";
    }

    public boolean isMapVoteOpen() {
        return mapVoteOpen;
    }

    public java.util.Map<String, Integer> getMapVoteCountsSnapshot() {
        return new java.util.LinkedHashMap<>(mapVoteCounts);
    }

    public boolean startMapVote(Player initiator, java.util.Collection<String> requestedOptions, long seconds, String label) {
        return startMapVote((CommandSender) initiator, requestedOptions, seconds, label);
    }

    public boolean startMapVote(CommandSender initiator, java.util.Collection<String> requestedOptions, long seconds, String label) {
        if (initiator == null) initiator = Bukkit.getConsoleSender();
        java.util.LinkedHashSet<String> options = new java.util.LinkedHashSet<>();
        for (String raw : requestedOptions) {
            String opt = resolveTrackSessionKey(raw);
            if (trackExistsForRace(opt)) options.add(opt);
        }

        if (options.size() < 2) {
            initiator.sendMessage(Text.colorize(prefix + msg().get("race.vote.need-two-tracks")));
            return false;
        }

        long safeSeconds = es.jaie55.boatracing.util.SafeParse.clampFinite(seconds, 10L, 86_400L, 30L);
        String safeLabel = (label == null || label.isBlank()) ? "boatracing" : label;

        closeMapVote(false);
        mapVoteOpen = true;
        mapVoteCommandLabel = safeLabel;
        mapVoteCounts.clear();
        for (String opt : options) mapVoteCounts.put(opt, 0);
        mapVotesByPlayer.clear();

        Bukkit.broadcastMessage(Text.colorize(prefix + msg().get("race.vote.started", "seconds", String.valueOf(safeSeconds))));
        String voteUiCommand = "/" + safeLabel + " race voteui";
        net.kyori.adventure.text.Component voteUiClickable = Text.cmd(msg().get("race.vote.started-click"), voteUiCommand);
        for (Player online : Bukkit.getOnlinePlayers()) {
            online.sendMessage(voteUiClickable);
        }
        Bukkit.broadcastMessage(Text.colorize(prefix + msg().get("race.vote.started-instructions", "label", safeLabel)));
        Bukkit.broadcastMessage(Text.colorize(prefix + msg().get("race.vote.started-options", "options", String.join("&7, &f", options))));

        mapVoteTask = SchedulerCompat.runLater(this, () -> closeMapVote(true), Math.max(20L, safeSeconds * 20L));
        return true;
    }

    public boolean submitMapVote(Player player, String desiredTrack) {
        if (!mapVoteOpen) {
            player.sendMessage(Text.colorize(prefix + msg().get("race.vote.no-active")));
            return false;
        }

        String desired = normalizeTrackKey(desiredTrack);
        String selected = null;
        for (String opt : mapVoteCounts.keySet()) {
            if (opt.equalsIgnoreCase(desired)) {
                selected = opt;
                break;
            }
        }
        if (selected == null) {
            player.sendMessage(Text.colorize(prefix + msg().get("race.vote.invalid-option")));
            return false;
        }

        String previous = mapVotesByPlayer.put(player.getUniqueId(), selected);
        if (previous != null && mapVoteCounts.containsKey(previous)) {
            mapVoteCounts.put(previous, Math.max(0, mapVoteCounts.getOrDefault(previous, 0) - 1));
        }
        mapVoteCounts.put(selected, mapVoteCounts.getOrDefault(selected, 0) + 1);
        player.sendMessage(Text.colorize(prefix + msg().get("race.vote.registered", "track", selected)));
        return true;
    }

    public boolean closeMapVoteFromAdmin(Player player) {
        return closeMapVoteFromAdmin((CommandSender) player);
    }

    public boolean closeMapVoteFromAdmin(CommandSender player) {
        if (player == null) return false;
        if (!mapVoteOpen) {
            player.sendMessage(Text.colorize(prefix + msg().get("race.vote.no-active")));
            return false;
        }
        closeMapVote(true);
        return true;
    }

    public void sendMapVoteStatus(Player player) {
        sendMapVoteStatus((CommandSender) player);
    }

    public void sendMapVoteStatus(CommandSender player) {
        if (player == null) return;
        if (!mapVoteOpen) {
            player.sendMessage(Text.colorize(prefix + msg().get("race.vote.no-active")));
            return;
        }
        player.sendMessage(Text.colorize(prefix + msg().get("race.vote.status-header")));
        for (java.util.Map.Entry<String, Integer> e : mapVoteCounts.entrySet()) {
            player.sendMessage(Text.colorize(msg().get("race.vote.status-line", "track", e.getKey(), "count", String.valueOf(e.getValue()))));
        }
    }
    

    private boolean canUsePracticeCommand(org.bukkit.command.CommandSender sender) {
        return sender != null && sender.hasPermission("boatracing.race.practice");
    }

    private void handlePracticeExitOnDisconnect(Player player) {
        if (player == null) return;
        RaceManager rm = getRaceManagerForPlayer(player.getUniqueId());
        if (rm == null || !rm.isPracticeMode()) return;
        java.util.UUID playerId = player.getUniqueId();
        if (!rm.isParticipant(playerId) && !rm.isCountdownLocked(playerId)) return;
        rm.leavePracticeOnQuit(player);
    }

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();
        migrateConfigIfNeeded();
        // Ensure new default keys are merged into existing config.yml on updates
        try {
            mergeConfigDefaults();
        } catch (Exception t) {
            // Log the problem but continue startup; specific exception types can be handled
            // if needed in the future.
            getLogger().warning("Failed to merge default config values: " + t.getMessage());
        }
        this.prefix = Text.colorize(getConfig().getString("prefix", "&6[BoatRacing] "));
        this.performanceProfile = es.jaie55.boatracing.util.PerformanceProfile.from(
                getConfig().getString("performance.profile", "balanced"));
        // Configure debug logging
        applyDebugLevel();
        this.messageManager = new MessageManager(this);
        this.documentStore = DocumentStoreFactory.create(this);
        this.crashRecoveryStore = new es.jaie55.boatracing.util.CrashRecoveryStore(this);
        this.teamManager = new TeamManager(this);
        this.statsManager = new StatsManager(this);
        this.practiceStatsManager = new PracticeStatsManager(this);
        this.practiceGhostManager = new PracticeGhostManager(this);
        this.teamGUI = new TeamGUI(this);
    this.adminGUI = new es.jaie55.boatracing.ui.AdminGUI(this);
    this.adminRaceGUI = new es.jaie55.boatracing.ui.AdminRaceGUI(this);
    this.trackConfig = new TrackConfig(getDataFolder());
    this.trackLibrary = new TrackLibrary(this, getDataFolder(), trackConfig);
    this.raceManager = new RaceManager(this, trackConfig);
    this.rewardManager = new RewardManager(this);
    this.setupWizard = new SetupWizard(this);
    this.autoTraceManager = new es.jaie55.boatracing.setup.AutoTraceManager(this);
    this.gateToolManager = new es.jaie55.boatracing.setup.GateToolManager(this);
    Bukkit.getPluginManager().registerEvents(gateToolManager, this);
    gateToolManager.start();
    this.discordWebhook = new es.jaie55.boatracing.util.DiscordWebhook(this);
    this.playerPrefsManager = new es.jaie55.boatracing.util.PlayerPrefsManager(this);
    this.purchaseManager = new es.jaie55.boatracing.cosmetics.CosmeticPurchaseManager(this);
    if (Bukkit.getPluginManager().getPlugin("Vault") != null) {
        try {
            this.vaultEconomy = new es.jaie55.boatracing.integrations.VaultEconomy(this);
        } catch (Throwable vaultError) {
            this.vaultEconomy = null;
            getLogger().warning("Failed to hook into Vault: " + vaultError.getMessage());
        }
    }
    SchedulerCompat.runTimer(this, () -> {
        if (purchaseManager != null) purchaseManager.cleanupExpired();
    }, 6000L, 6000L);
    this.cosmeticsCatalog = new es.jaie55.boatracing.cosmetics.CosmeticsCatalog(this);
    this.titleManager = new es.jaie55.boatracing.cosmetics.TitleManager(this);
    this.trailManager = new es.jaie55.boatracing.cosmetics.TrailManager(this);
    this.trailManager.startOrReload();
    this.cosmeticsGUI = new es.jaie55.boatracing.ui.CosmeticsGUI(this);
    Bukkit.getPluginManager().registerEvents(cosmeticsGUI, this);
    this.statsGUI = new es.jaie55.boatracing.ui.StatsGUI(this);
    Bukkit.getPluginManager().registerEvents(statsGUI, this);
    applyApiSettings();
    this.tracksGUI = new es.jaie55.boatracing.ui.AdminTracksGUI(this, trackLibrary);
    this.voteGUI = new es.jaie55.boatracing.ui.VoteGUI(this);
    Bukkit.getPluginManager().registerEvents(teamGUI, this);
    Bukkit.getPluginManager().registerEvents(adminGUI, this);
    Bukkit.getPluginManager().registerEvents(tracksGUI, this);
    Bukkit.getPluginManager().registerEvents(adminRaceGUI, this);
    Bukkit.getPluginManager().registerEvents(voteGUI, this);
    
    es.jaie55.boatracing.track.SelectionManager.init(this);
    Bukkit.getPluginManager().registerEvents(new es.jaie55.boatracing.track.WandListener(this), this);
    this.selectionVisualizer = new es.jaie55.boatracing.track.SelectionVisualizer(this);
    this.selectionVisualizer.startOrReload();
    // Movement listener for race tracking (skip if player hasn't changed block — massive perf gain)
        Bukkit.getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler(ignoreCancelled = true)
            public void onMove(org.bukkit.event.player.PlayerMoveEvent e) {
                if (e.isCancelled() || e.getTo() == null) return;
                org.bukkit.Location from = e.getFrom();
                org.bukkit.Location to = e.getTo();
                // Do not skip events within one block for active racers: plane checkpoints and
                // thin finish regions can be crossed entirely inside a block.
                if (from.getBlockX() == to.getBlockX()
                        && from.getBlockY() == to.getBlockY()
                        && from.getBlockZ() == to.getBlockZ()
                        && !isInRunningRace(e.getPlayer().getUniqueId())) return;
                tickPlayerAcrossRaceSessions(e.getPlayer(), e.getFrom(), to);
            }

            @org.bukkit.event.EventHandler
            public void onJoin(org.bukkit.event.player.PlayerJoinEvent e) {
                if (crashRecoveryStore == null) return;
                org.bukkit.Location back = crashRecoveryStore.peek(e.getPlayer().getUniqueId());
                if (back == null || back.getWorld() == null) return;
                scheduleCrashRecoveryReturn(e.getPlayer(), back, 2);
            }

            @org.bukkit.event.EventHandler
            public void onChunkLoad(org.bukkit.event.world.ChunkLoadEvent e) {
                if (System.currentTimeMillis() > raceBoatCleanupUntil) return;
                if (getAllRaceManagers().stream().anyMatch(manager -> manager.isRunning()
                        || manager.isRegistering() || manager.isCountdownActive())) return;
                org.bukkit.NamespacedKey key = new org.bukkit.NamespacedKey(BoatRacingPlugin.this, "race_boat");
                for (org.bukkit.entity.Entity entity : e.getChunk().getEntities()) {
                    try {
                        if (entity.getPersistentDataContainer().has(key, org.bukkit.persistence.PersistentDataType.BYTE)) {
                            entity.remove();
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }

            @org.bukkit.event.EventHandler
            public void onQuit(org.bukkit.event.player.PlayerQuitEvent e) {
                handlePracticeExitOnDisconnect(e.getPlayer());
                for (RaceManager rm : getAllRaceManagers()) rm.onPlayerQuit(e.getPlayer().getUniqueId());
            }

            @org.bukkit.event.EventHandler
            public void onKick(org.bukkit.event.player.PlayerKickEvent e) {
                handlePracticeExitOnDisconnect(e.getPlayer());
                for (RaceManager rm : getAllRaceManagers()) rm.onPlayerQuit(e.getPlayer().getUniqueId());
            }

            @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST, ignoreCancelled = true)
            public void onVehicleExit(org.bukkit.event.vehicle.VehicleExitEvent e) {
                if (!(e.getExited() instanceof Player p)) return;
                if (!shouldPreventVehicleExitAcrossRaceSessions(p.getUniqueId())) return;

                String vehicleType = e.getVehicle().getType().name();
                if (!vehicleType.endsWith("BOAT") && !vehicleType.endsWith("RAFT")) return;

                e.setCancelled(true);
                playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, 0.9f);
            }

            // Race boats must never be broken by thrown items, arrows or other projectiles
            // (snowballs, eggs, tridents...): party shells and ordinary throwables would
            // otherwise destroy the victim's boat and leave them unable to finish.
            @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST, ignoreCancelled = true)
            public void onVehicleEnter(org.bukkit.event.vehicle.VehicleEnterEvent e) {
                if (!(e.getEntered() instanceof Player p)) return;
                if (!shouldBlockBoatMount(p, e.getVehicle())) return;
                e.setCancelled(true);
                playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, 0.9f);
            }

            @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST, ignoreCancelled = true)
            public void onBoatInteract(org.bukkit.event.player.PlayerInteractEntityEvent e) {
                if (!shouldBlockBoatMount(e.getPlayer(), e.getRightClicked())) return;
                e.setCancelled(true);
            }

            @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST, ignoreCancelled = true)
            public void onRaceBoatVehicleDamage(org.bukkit.event.vehicle.VehicleDamageEvent e) {
                if (isActiveRaceVehicle(e.getVehicle())) e.setCancelled(true);
            }

            // Safety net for server versions that route boat projectile damage through the
            // generic entity damage event instead of VehicleDamageEvent.
            @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST, ignoreCancelled = true)
            public void onRaceBoatEntityDamage(org.bukkit.event.entity.EntityDamageEvent e) {
                if (isActiveRaceVehicle(e.getEntity())) e.setCancelled(true);
            }

            // Mid-race deaths must respawn the racer in the race world and back into their boat,
            // never at the world/bed spawn (which breaks completely when the track is in another world).
            @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST)
            public void onRacerDeath(org.bukkit.event.entity.PlayerDeathEvent e) {
                for (RaceManager rm : getAllRaceManagers()) {
                    if (rm != null && rm.onRacerDeath(e.getEntity(), e)) return;
                }
            }

            @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST)
            public void onRacerRespawn(org.bukkit.event.player.PlayerRespawnEvent e) {
                for (RaceManager rm : getAllRaceManagers()) {
                    if (rm != null && rm.onRacerRespawn(e)) return;
                }
            }
        }, this);
    
    try {
            boolean metricsEnabled = getConfig().getBoolean("bstats.enabled", true);
            if (metricsEnabled) {
                final int pluginId = 26881; // fixed bStats plugin id
                new org.bstats.bukkit.Metrics(this, pluginId);
                getLogger().info("Starting Metrics. Opt-out using the global bStats config.");
            }
        } catch (Exception t) {
            getLogger().warning("Failed to initialize bStats metrics: " + t.getMessage());
        }

    // Updates
    if (getConfig().getBoolean("updates.enabled", true)) {
            String currentVersion = getDescription().getVersion();
            updateChecker = new UpdateChecker(this, "boatracing", currentVersion);
            updateChecker.checkAsync();
            // Post-result console notice (delayed)
            SchedulerCompat.runLater(this, () -> {
                if (updateChecker.isChecked() && updateChecker.isOutdated()) {
                    int behind = updateChecker.getBehindCount();
                    String current = currentVersion;
                    String latest = updateChecker.getLatestVersion() != null ? updateChecker.getLatestVersion() : "latest";
                    if (getConfig().getBoolean("updates.console-warn", true)) {
                        Bukkit.getLogger().warning("[" + getName() + "] An update is available. You are " + behind + " version(s) out of date.");
                        Bukkit.getLogger().warning("[" + getName() + "] You are running " + current + ", the latest version is " + latest + ".");
                        Bukkit.getLogger().warning("[" + getName() + "] Update at " + updateChecker.getLatestUrl());
                        // Record which latest was announced
                        lastConsoleAnnouncedVersion = updateChecker.getLatestVersion();
                    }
                }
            }, 20L * 5); // ~5s after enable
            // In-game notifications for admins
            if (getConfig().getBoolean("updates.notify-admins", true)) {
                Bukkit.getPluginManager().registerEvents(new UpdateNotifier(this, updateChecker, prefix), this);
            }
            // Periodic silent update checks every 5 minutes. If a NEW update is first detected here,
            // print a console WARN immediately (single time per version); hourly reminders handle repetition.
            long period = 20L * 60L * 5L; // 5 minutes
            SchedulerCompat.runAsyncTimer(this, () -> {
                    try {
                        if (!getConfig().getBoolean("updates.enabled", true)) return;
                        updateChecker.checkAsync();
                        // Evaluate result shortly after on the main thread to avoid race conditions
                        SchedulerCompat.runLater(this, () -> {
                            if (!getConfig().getBoolean("updates.enabled", true)) return;
                            if (!getConfig().getBoolean("updates.console-warn", true)) return;
                            if (updateChecker.isChecked() && updateChecker.isOutdated()) {
                                String latest = updateChecker.getLatestVersion();
                                if (latest != null && (lastConsoleAnnouncedVersion == null || !latest.equals(lastConsoleAnnouncedVersion))) {
                                    int behind = updateChecker.getBehindCount();
                                    String current = getDescription().getVersion();
                                    Bukkit.getLogger().warning("[" + getName() + "] An update is available. You are " + behind + " version(s) out of date.");
                                    Bukkit.getLogger().warning("[" + getName() + "] You are running " + current + ", the latest version is " + latest + ".");
                                    Bukkit.getLogger().warning("[" + getName() + "] Update at " + updateChecker.getLatestUrl());
                                    lastConsoleAnnouncedVersion = latest; // avoid duplicate console prints for the same version here
                                }
                            }
                        }, 20L * 8L);
                    } catch (Exception ignored) { getLogger().finer("Periodic update check failed: " + ignored.getMessage()); }
            }, period, period);
            // Console reminder every hour:
            // - Warn immediately if we already know we're outdated
            // - Trigger a fresh async check and then warn once when the result arrives (with retries to cover latency)
            // Hourly console reminder aligned to the top of each local hour (00:00, 01:00, 02:00, ...)
            java.time.ZonedDateTime now = java.time.ZonedDateTime.now();
            java.time.ZonedDateTime nextHour = now.withMinute(0).withSecond(0).withNano(0).plusHours(1);
            long delayTicks = Math.max(1L, java.time.Duration.between(now, nextHour).toMillis() / 50L);
            long hourly = 20L * 60L * 60L; // 1 hour
            SchedulerCompat.runTimer(this, () -> {
                if (!getConfig().getBoolean("updates.enabled", true)) return;
                if (!getConfig().getBoolean("updates.console-warn", true)) return;
                try { updateChecker.checkAsync(); } catch (Exception ignored) { getLogger().finer("Update check failed: " + ignored.getMessage()); }
                SchedulerCompat.runLater(this, () -> {
                    if (!getConfig().getBoolean("updates.enabled", true)) return;
                    if (!getConfig().getBoolean("updates.console-warn", true)) return;
                    if (updateChecker.isChecked() && updateChecker.isOutdated()) {
                        int behind = updateChecker.getBehindCount();
                        String current = getDescription().getVersion();
                        String latest = updateChecker.getLatestVersion() != null ? updateChecker.getLatestVersion() : "latest";
                        Bukkit.getLogger().warning("[" + getName() + "] An update is available. You are " + behind + " version(s) out of date.");
                        Bukkit.getLogger().warning("[" + getName() + "] You are running " + current + ", the latest version is " + latest + ".");
                        Bukkit.getLogger().warning("[" + getName() + "] Update at " + updateChecker.getLatestUrl());
                    }
                }, 20L * 10L);
            }, delayTicks, hourly);
        }

    if (getCommand("boatracing") != null) {
            getCommand("boatracing").setExecutor(this);
            getCommand("boatracing").setTabCompleter(this);
        }

    // Optional PlaceholderAPI integration for holograms/scoreboards
    if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
            try {
                this.placeholderExpansion = new BoatRacingPlaceholderExpansion(this);
                this.placeholderExpansion.register();
                getLogger().info("PlaceholderAPI detected: BoatRacing placeholders registered.");
            } catch (Exception ex) {
                getLogger().warning("Failed to register PlaceholderAPI expansion: " + ex.getMessage());
            }
        }

    // Base-managed extension system (plugins/BoatRacing/extensions/*.jar)
    this.extensionManager = new es.jaie55.boatracing.extension.ExtensionManager(this);
    try {
        extensionManager.loadAll();
    } catch (Throwable extensionError) {
        getLogger().warning("Failed to initialise the extension manager: " + extensionError.getMessage());
    }

        // Periodic safety flush for data managers written asynchronously
        SchedulerCompat.runTimer(this, () -> {
            if (statsManager != null && statsManager.isDirty()) statsManager.save();
            if (practiceStatsManager != null && practiceStatsManager.isDirty()) practiceStatsManager.save();
            if (practiceGhostManager != null && practiceGhostManager.isDirty()) practiceGhostManager.save();
            if (playerPrefsManager != null && playerPrefsManager.isDirty()) playerPrefsManager.save();
        }, 6000L, 6000L);

    // Race boats are tagged; remove leftovers from a crash/restart and any chunk loaded shortly after.
    raceBoatCleanupUntil = System.currentTimeMillis() + 120_000L;
    SchedulerCompat.runLater(this, this::cleanupOrphanedRaceBoats, 60L);
    SchedulerCompat.runLater(this, this::cleanupOrphanedRaceBoats, 600L);

    getLogger().info("BoatRacing " + getDescription().getVersion() + " enabled. Admins can use /boatracing debug and report bugs at " + BUG_REPORT_URL + " (include logs/latest.log).");
    }

    private void cleanupOrphanedRaceBoats() {
        // Never touch boats while a registration/countdown/race is active; the racers may be in them.
        for (RaceManager manager : getAllRaceManagers()) {
            if (manager.isRunning() || manager.isRegistering() || manager.isCountdownActive()) return;
        }
        org.bukkit.NamespacedKey key = new org.bukkit.NamespacedKey(this, "race_boat");
        int removed = 0;
        for (org.bukkit.World world : Bukkit.getWorlds()) {
            for (org.bukkit.entity.Entity entity : world.getEntitiesByClass(org.bukkit.entity.Vehicle.class)) {
                try {
                    if (!entity.getPersistentDataContainer().has(key, org.bukkit.persistence.PersistentDataType.BYTE)) continue;
                    entity.remove();
                    removed++;
                } catch (Throwable ignored) {
                }
            }
        }
        if (removed > 0) {
            getLogger().info("Removed " + removed + " leftover race boat(s) from a previous session.");
        }
        // Legacy untagged boats are intentionally left alone: they cannot be distinguished from
        // player-owned boats parked near a start, and this cleanup used to load every start chunk
        // synchronously at startup. New race vehicles are tagged with the race_boat PDC key.
    }

    // Prints safe diagnostic information plus where/how to report bugs.
    private void sendDebugReport(CommandSender sender) {
        if (sender == null) return;
        String storage = getConfig().getString("database.mode", "SQLITE");
        if ("MYSQL".equalsIgnoreCase(storage)) {
            storage = storage + " (" + getConfig().getString("database.mysql.database", "boatracing") + ")";
        }
        int tracks = trackLibrary != null ? trackLibrary.list().size() : 0;
        int teams = teamManager != null ? teamManager.getTeams().size() : 0;
        int sessions = 0;
        for (RaceManager rm : getAllRaceManagers()) {
            if (rm.isRunning() || rm.isRegistering() || rm.isCountdownActive()) sessions++;
        }

        sender.sendMessage(Text.colorize(prefix + msg().get("plugin.debug-header")));
        sender.sendMessage(Text.colorize(msg().get("plugin.debug-plugin", "plugin", getName() + " " + getDescription().getVersion())));
        sender.sendMessage(Text.colorize(msg().get("plugin.debug-server", "server", Bukkit.getName() + " " + Bukkit.getVersion())));
        sender.sendMessage(Text.colorize(msg().get("plugin.debug-api", "api", Bukkit.getBukkitVersion())));
        sender.sendMessage(Text.colorize(msg().get("plugin.debug-java", "java", System.getProperty("java.version", "unknown"))));
        sender.sendMessage(Text.colorize(msg().get("plugin.debug-storage", "storage", storage)));
        sender.sendMessage(Text.colorize(msg().get("plugin.debug-language",
                "lang", getConfig().getString("language", "en"),
                "debug", getConfig().getString("debug", "off"))));
        sender.sendMessage(Text.colorize(msg().get("plugin.debug-state",
                "tracks", tracks, "teams", teams, "sessions", sessions)));
        String loadedExtensions = "none";
        if (extensionManager != null && extensionManager.hasExtensions()) {
            java.util.List<String> summary = new java.util.ArrayList<>();
            for (es.jaie55.boatracing.extension.LoadedExtension loaded : extensionManager.loadedExtensions()) {
                summary.add(loaded.descriptor().name() + " v" + loaded.descriptor().version());
            }
            loadedExtensions = String.join(", ", summary);
        }
        sender.sendMessage(Text.colorize(msg().get("plugin.debug-extensions", "extensions", loadedExtensions)));
        sender.sendMessage(Text.colorize(msg().get("plugin.debug-report", "issues", BUG_REPORT_URL)));
        getLogger().fine("Diagnostic report requested by " + sender.getName() + ".");
    }

    private void handleCosmeticDensity(CommandSender sender, Player player, String rawLevel, String label) {
        if (player == null) {
            sender.sendMessage(Text.colorize(prefix + msg().get("general.players-only")));
            return;
        }
        if (!getConfig().getBoolean("cosmetics.density.enabled", true)) {
            player.sendMessage(Text.colorize(prefix + msg().get("cosmetics.density-disabled")));
            return;
        }
        String level = rawLevel == null ? "" : rawLevel.toLowerCase();
        if (!level.equals("low") && !level.equals("normal") && !level.equals("high")) {
            player.sendMessage(Text.colorize(prefix + msg().get("cosmetics.usage", "label", label)));
            return;
        }
        playerPrefsManager.setParticleDensity(player.getUniqueId(), level);
        player.sendMessage(Text.colorize(prefix + msg().get("cosmetics.density-set",
                "level", msg().get("gui.cosmetics.density-" + level))));
        player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
    }

    private void handleCosmeticAdminCommand(CommandSender sender, String sub, String[] args, String label) {
        if (purchaseManager == null) {
            sender.sendMessage(Text.colorize(prefix + msg().get("cosmetics.error.unavailable")));
            return;
        }
        if (args.length < 3) {
            String usageKey = sub.equals("revoke") ? "cosmetics.error.usage-revoke"
                    : sub.equals("unlocks") ? "cosmetics.error.usage-unlocks" : "cosmetics.error.usage-unlock";
            sender.sendMessage(Text.colorize(prefix + msg().get(usageKey, "label", label)));
            return;
        }
        org.bukkit.OfflinePlayer target = resolveOffline(args[2]);
        if (target == null || target.getUniqueId() == null) {
            sender.sendMessage(Text.colorize(prefix + msg().get("stats.player-not-found", "player", args[2])));
            return;
        }
        String targetName = displayName(target);

        if (sub.equals("unlocks")) {
            sender.sendMessage(Text.colorize(prefix + msg().get("cosmetics.unlocks-header", "player", targetName)));
            java.util.List<es.jaie55.boatracing.cosmetics.CosmeticPurchaseManager.GrantEntry> entries =
                    purchaseManager.list(target.getUniqueId());
            if (entries.isEmpty()) {
                sender.sendMessage(Text.colorize(msg().get("cosmetics.unlocks-none")));
                return;
            }
            for (es.jaie55.boatracing.cosmetics.CosmeticPurchaseManager.GrantEntry entry : entries) {
                String categoryName = entry.categoryId().equals("*")
                        ? msg().get("cosmetics.category-all")
                        : msg().get("cosmetics.category." + entry.categoryId());
                String cosmetic = entry.cosmeticId().equals("*")
                        ? msg().get("cosmetics.all-label")
                        : cosmeticNameById(entry.categoryId(), entry.cosmeticId());
                sender.sendMessage(Text.colorize(msg().get("cosmetics.unlocks-line",
                        "category", categoryName,
                        "cosmetic", cosmetic,
                        "expires", es.jaie55.boatracing.util.TimeFormat.formatRemaining(entry.expiresAt()))));
            }
            return;
        }

        if (sub.equals("revoke")) {
            if (args.length < 4) {
                sender.sendMessage(Text.colorize(prefix + msg().get("cosmetics.error.usage-revoke", "label", label)));
                return;
            }
            String categoryArg = args[3].toLowerCase();
            if (categoryArg.equals("all")) {
                int count = purchaseManager.revokeAll(target.getUniqueId());
                sender.sendMessage(Text.colorize(prefix + msg().get("cosmetics.revoke-all",
                        "player", targetName, "count", String.valueOf(count))));
                return;
            }
            es.jaie55.boatracing.cosmetics.CosmeticCategory category =
                    es.jaie55.boatracing.cosmetics.CosmeticCategory.byId(categoryArg);
            if (category == null) {
                sender.sendMessage(Text.colorize(prefix + msg().get("cosmetics.error.unknown-category", "category", args[3])));
                return;
            }
            if (args.length < 5) {
                sender.sendMessage(Text.colorize(prefix + msg().get("cosmetics.error.usage-revoke", "label", label)));
                return;
            }
            String id = args[4];
            if (id.equals("*")) {
                int count = purchaseManager.revokeCategory(target.getUniqueId(), category);
                sender.sendMessage(Text.colorize(prefix + msg().get("cosmetics.revoke-category",
                        "player", targetName,
                        "category", msg().get("cosmetics.category." + category.id()),
                        "count", String.valueOf(count))));
            } else {
                boolean removed = purchaseManager.revoke(target.getUniqueId(), category, id);
                sender.sendMessage(Text.colorize(prefix + msg().get(removed ? "cosmetics.revoke-done" : "cosmetics.revoke-none",
                        "player", targetName,
                        "cosmetic", cosmeticNameById(category.id(), id))));
            }
            return;
        }

        // unlock
        if (args.length < 4) {
            sender.sendMessage(Text.colorize(prefix + msg().get("cosmetics.error.usage-unlock", "label", label)));
            return;
        }
        String categoryArg = args[3].toLowerCase();
        long durationSeconds = args.length >= 6
                ? es.jaie55.boatracing.util.TimeFormat.parseDurationSeconds(args[5]) : 0L;
        if (durationSeconds < 0L) {
            sender.sendMessage(Text.colorize(prefix + msg().get("cosmetics.error.invalid-duration")));
            return;
        }
        long expiresAt = es.jaie55.boatracing.util.TimeFormat.expiresAtFromSeconds(durationSeconds);
        String expiryLabel = expiresAt <= 0L
                ? msg().get("cosmetics.duration-permanent")
                : msg().get("cosmetics.duration-expires",
                        "time", es.jaie55.boatracing.util.TimeFormat.formatRemaining(expiresAt));

        if (categoryArg.equals("all")) {
            purchaseManager.grantAll(target.getUniqueId(), expiresAt);
            sender.sendMessage(Text.colorize(prefix + msg().get("cosmetics.unlock-all",
                    "player", targetName, "duration", expiryLabel)));
            return;
        }
        es.jaie55.boatracing.cosmetics.CosmeticCategory category =
                es.jaie55.boatracing.cosmetics.CosmeticCategory.byId(categoryArg);
        if (category == null) {
            sender.sendMessage(Text.colorize(prefix + msg().get("cosmetics.error.unknown-category", "category", args[3])));
            return;
        }
        if (args.length < 5) {
            sender.sendMessage(Text.colorize(prefix + msg().get("cosmetics.error.usage-unlock", "label", label)));
            return;
        }
        String id = args[4];
        if (id.equals("*")) {
            purchaseManager.grantCategory(target.getUniqueId(), category, expiresAt);
            sender.sendMessage(Text.colorize(prefix + msg().get("cosmetics.unlock-category",
                    "player", targetName,
                    "category", msg().get("cosmetics.category." + category.id()),
                    "duration", expiryLabel)));
            return;
        }
        if (!isKnownCosmetic(category, id)) {
            sender.sendMessage(Text.colorize(prefix + msg().get("cosmetics.error.unknown-cosmetic", "id", id)));
            return;
        }
        purchaseManager.grant(target.getUniqueId(), category, id, expiresAt);
        sender.sendMessage(Text.colorize(prefix + msg().get("cosmetics.unlock-single",
                "player", targetName,
                "cosmetic", cosmeticNameById(category.id(), id),
                "duration", expiryLabel)));
    }

    private boolean isKnownCosmetic(es.jaie55.boatracing.cosmetics.CosmeticCategory category, String id) {
        if (id == null || id.isBlank()) return false;
        return switch (category) {
            case TRAIL -> cosmeticsCatalog != null
                    && cosmeticsCatalog.knownTrailIds().stream().anyMatch(t -> t.equalsIgnoreCase(id));
            case TITLE -> titleManager != null
                    && titleManager.orderedTitleIds().stream().anyMatch(t -> t.equalsIgnoreCase(id));
            case EFFECT -> es.jaie55.boatracing.cosmetics.VictoryEffectType.byId(id) != null;
            case SOUND -> es.jaie55.boatracing.cosmetics.VictorySoundType.byId(id) != null;
            case CHECKPOINT -> es.jaie55.boatracing.cosmetics.CheckpointEffectType.byId(id) != null;
        };
    }

    private String cosmeticNameById(String categoryId, String id) {
        es.jaie55.boatracing.cosmetics.CosmeticCategory category =
                es.jaie55.boatracing.cosmetics.CosmeticCategory.byId(categoryId);
        if (category == null) return id;
        return switch (category) {
            case TRAIL -> {
                var trail = cosmeticsCatalog != null ? cosmeticsCatalog.trailById(id) : null;
                yield trail != null ? msg().get(trail.messageKey()) : id;
            }
            case TITLE -> titleManager != null ? titleManager.displayName(id) : id;
            case EFFECT -> {
                var effect = es.jaie55.boatracing.cosmetics.VictoryEffectType.byId(id);
                yield effect != null ? msg().get(effect.messageKey()) : id;
            }
            case SOUND -> {
                var sound = es.jaie55.boatracing.cosmetics.VictorySoundType.byId(id);
                yield sound != null ? msg().get(sound.messageKey()) : id;
            }
            case CHECKPOINT -> {
                var effect = es.jaie55.boatracing.cosmetics.CheckpointEffectType.byId(id);
                yield effect != null ? msg().get(effect.messageKey()) : id;
            }
        };
    }

    /** Tab completion for /boatracing cosmetics [...]. */
    private List<String> tabCompleteCosmetics(CommandSender sender, String[] args) {
        boolean admin = sender.hasPermission("boatracing.cosmetics.admin");
        String pref = args[args.length - 1] == null ? "" : args[args.length - 1].toLowerCase();
        if (args.length == 2) {
            java.util.List<String> subs = new java.util.ArrayList<>();
            subs.add("density");
            if (admin) {
                subs.add("unlock");
                subs.add("revoke");
                subs.add("unlocks");
            }
            return subs.stream().filter(s -> s.startsWith(pref)).toList();
        }
        String sub = args[1].toLowerCase();
        if (args.length == 3 && sub.equals("density")) {
            return java.util.Arrays.asList("low", "normal", "high")
                    .stream().filter(s -> s.startsWith(pref)).toList();
        }
        if (!admin) return java.util.Collections.emptyList();
        if (args.length == 3 && (sub.equals("unlock") || sub.equals("revoke") || sub.equals("unlocks"))) {
            return es.jaie55.boatracing.util.OfflinePlayerCache.namesStartingWith(pref);
        }
        if (args.length == 4 && sub.equals("unlock")) {
            java.util.List<String> options = new java.util.ArrayList<>(java.util.Arrays.asList(
                    "trail", "title", "effect", "sound", "checkpoint", "all"));
            return options.stream().filter(s -> s.startsWith(pref)).toList();
        }
        if (args.length == 4 && sub.equals("revoke")) {
            java.util.List<String> options = new java.util.ArrayList<>(java.util.Arrays.asList(
                    "trail", "title", "effect", "sound", "checkpoint", "all"));
            return options.stream().filter(s -> s.startsWith(pref)).toList();
        }
        if (args.length == 5 && (sub.equals("unlock") || sub.equals("revoke"))) {
            es.jaie55.boatracing.cosmetics.CosmeticCategory category =
                    es.jaie55.boatracing.cosmetics.CosmeticCategory.byId(args[3]);
            java.util.List<String> options = new java.util.ArrayList<>();
            options.add("*");
            if (category != null) options.addAll(cosmeticIdsFor(category));
            return options.stream().filter(s -> s.toLowerCase().startsWith(pref)).toList();
        }
        if (args.length == 6 && sub.equals("unlock")) {
            return java.util.Arrays.asList("30m", "12h", "7d", "0")
                    .stream().filter(s -> s.startsWith(pref)).toList();
        }
        return java.util.Collections.emptyList();
    }

    private List<String> cosmeticIdsFor(es.jaie55.boatracing.cosmetics.CosmeticCategory category) {
        return switch (category) {
            case TRAIL -> cosmeticsCatalog != null
                    ? new java.util.ArrayList<>(cosmeticsCatalog.knownTrailIds())
                    : java.util.Collections.emptyList();
            case TITLE -> titleManager != null ? titleManager.orderedTitleIds() : java.util.Collections.emptyList();
            case EFFECT -> java.util.Arrays.stream(es.jaie55.boatracing.cosmetics.VictoryEffectType.values())
                    .map(es.jaie55.boatracing.cosmetics.VictoryEffectType::id).toList();
            case SOUND -> java.util.Arrays.stream(es.jaie55.boatracing.cosmetics.VictorySoundType.values())
                    .map(es.jaie55.boatracing.cosmetics.VictorySoundType::id).toList();
            case CHECKPOINT -> java.util.Arrays.stream(es.jaie55.boatracing.cosmetics.CheckpointEffectType.values())
                    .map(es.jaie55.boatracing.cosmetics.CheckpointEffectType::id).toList();
        };
    }

    /** Registers or unregisters the extension API according to config. */
    private void applyApiSettings() {
        boolean newEnabled = getConfig().getBoolean("api.enabled", true);
        this.apiLogExtensions = getConfig().getBoolean("api.log-extensions", false);
        if (newEnabled == apiEnabled && (newEnabled ? apiImpl != null : apiImpl == null)) return;
        this.apiEnabled = newEnabled;
        if (apiEnabled) {
            if (apiImpl == null) apiImpl = new es.jaie55.boatracing.api.internal.BoatRacingAPIImpl(this);
            getServer().getServicesManager().register(
                    es.jaie55.boatracing.api.BoatRacingAPI.class, apiImpl, this,
                    org.bukkit.plugin.ServicePriority.Normal);
            getLogger().fine("BoatRacingAPI registered (v" + es.jaie55.boatracing.api.BoatRacingAPI.API_VERSION + ").");
            if (apiLogExtensions) logExtensionPlugins();
        } else {
            unregisterApiService();
        }
    }

    private void unregisterApiService() {
        if (apiImpl == null) return;
        try {
            getServer().getServicesManager().unregister(es.jaie55.boatracing.api.BoatRacingAPI.class, apiImpl);
        } catch (Throwable ignored) {
            getLogger().finer("Failed to unregister BoatRacingAPI: " + ignored.getMessage());
        }
        apiImpl = null;
    }

    private void logExtensionPlugins() {
        try {
            java.util.List<String> extensions = new java.util.ArrayList<>();
            for (org.bukkit.plugin.Plugin other : getServer().getPluginManager().getPlugins()) {
                if (other == null || other == this) continue;
                org.bukkit.plugin.PluginDescriptionFile description = other.getDescription();
                if (description.getDepend().contains(getName()) || description.getSoftDepend().contains(getName())) {
                    extensions.add(other.getName() + " v" + description.getVersion());
                }
            }
            if (!extensions.isEmpty()) {
                getLogger().info("BoatRacing extension plugins detected: " + String.join(", ", extensions));
            }
        } catch (Throwable ignored) {
            getLogger().finer("Could not scan extension plugins: " + ignored.getMessage());
        }
    }

    /** Clears per-track setup undo/redo snapshots after switching or replacing the selected track. */
    public void clearSetupHistory() {
        setupUndo.clear();
        setupRedo.clear();
    }

    /** Pushes the current checkpoints and finish so setup actions can be undone. */
    public void pushSetupHistory() {
        setupUndo.push(new SetupSnapshot(trackConfig.snapshotCheckpoints(), trackConfig.getFinish()));
        while (setupUndo.size() > SETUP_HISTORY_LIMIT) setupUndo.removeLast();
        setupRedo.clear();
    }

    private void undoSetup(Player player) {
        if (setupUndo.isEmpty()) {
            player.sendMessage(Text.colorize(prefix + msg().get("setup.nothing-undo")));
            return;
        }
        setupRedo.push(new SetupSnapshot(trackConfig.snapshotCheckpoints(), trackConfig.getFinish()));
        SetupSnapshot snapshot = setupUndo.pop();
        trackConfig.restoreCheckpoints(snapshot.checkpoints());
        trackConfig.setFinish(snapshot.finish());
        player.sendMessage(Text.colorize(prefix + msg().get("setup.undo-done")));
        player.playSound(player.getLocation(), org.bukkit.Sound.UI_BUTTON_CLICK, 0.8f, 0.9f);
    }

    private void redoSetup(Player player) {
        if (setupRedo.isEmpty()) {
            player.sendMessage(Text.colorize(prefix + msg().get("setup.nothing-redo")));
            return;
        }
        setupUndo.push(new SetupSnapshot(trackConfig.snapshotCheckpoints(), trackConfig.getFinish()));
        SetupSnapshot snapshot = setupRedo.pop();
        trackConfig.restoreCheckpoints(snapshot.checkpoints());
        trackConfig.setFinish(snapshot.finish());
        player.sendMessage(Text.colorize(prefix + msg().get("setup.redo-done")));
        player.playSound(player.getLocation(), org.bukkit.Sound.UI_BUTTON_CLICK, 0.8f, 1.1f);
    }

    private void copySetup(Player player) {
        setupClipboard.clear();
        setupClipboard.addAll(trackConfig.getCheckpoints());
        if (setupClipboard.isEmpty()) {
            player.sendMessage(Text.colorize(prefix + msg().get("setup.nothing-copied")));
            return;
        }
        player.sendMessage(Text.colorize(prefix + msg().get("setup.copied", "count", setupClipboard.size())));
        player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_ITEM_PICKUP, 0.8f, 1.3f);
    }

    private void pasteSetup(Player player, String[] args) {
        if (setupClipboard.isEmpty()) {
            player.sendMessage(Text.colorize(prefix + msg().get("setup.nothing-copied")));
            return;
        }
        double dx = 0.0;
        double dy = 0.0;
        double dz = 0.0;
        if (args.length >= 5) {
            Double px = es.jaie55.boatracing.util.SafeParse.finiteDoubleInRange(
                    args[2], -es.jaie55.boatracing.util.SafeParse.MAX_COORD, es.jaie55.boatracing.util.SafeParse.MAX_COORD);
            Double py = es.jaie55.boatracing.util.SafeParse.finiteDoubleInRange(
                    args[3], -es.jaie55.boatracing.util.SafeParse.MAX_COORD, es.jaie55.boatracing.util.SafeParse.MAX_COORD);
            Double pz = es.jaie55.boatracing.util.SafeParse.finiteDoubleInRange(
                    args[4], -es.jaie55.boatracing.util.SafeParse.MAX_COORD, es.jaie55.boatracing.util.SafeParse.MAX_COORD);
            if (px == null || py == null || pz == null) {
                player.sendMessage(Text.colorize(prefix + msg().get("setup.error.paste", "label", "boatracing")));
                return;
            }
            dx = px;
            dy = py;
            dz = pz;
        } else if (args.length != 2) {
            player.sendMessage(Text.colorize(prefix + msg().get("setup.error.paste", "label", "boatracing")));
            return;
        }
        pushSetupHistory();
        java.util.List<es.jaie55.boatracing.track.CheckpointShape> combined =
                new java.util.ArrayList<>(trackConfig.getCheckpoints());
        for (es.jaie55.boatracing.track.CheckpointShape shape : setupClipboard) {
            combined.add(shape.translate(dx, dy, dz));
        }
        trackConfig.setCheckpoints(combined);
        player.sendMessage(Text.colorize(prefix + msg().get("setup.pasted", "count", setupClipboard.size())));
        player.playSound(player.getLocation(), org.bukkit.Sound.BLOCK_NOTE_BLOCK_PLING, 0.9f, 1.3f);
    }

    /** Clickable quick-action line shown by {@code /boatracing setup show}. */
    private net.kyori.adventure.text.Component quickActionsLine(String label) {
        java.util.List<net.kyori.adventure.text.Component> buttons = new java.util.ArrayList<>();
        buttons.add(Text.cmd(msg().get("setup.show.btn-undo"), "/" + label + " setup undo"));
        buttons.add(Text.cmd(msg().get("setup.show.btn-redo"), "/" + label + " setup redo"));
        buttons.add(Text.cmd(msg().get("setup.show.btn-copy"), "/" + label + " setup copy"));
        buttons.add(Text.cmd(msg().get("setup.show.btn-paste"), "/" + label + " setup paste"));
        buttons.add(Text.cmd(msg().get("setup.show.btn-gates"), "/" + label + " setup gates"));
        buttons.add(Text.cmd(msg().get("setup.show.btn-validate"), "/" + label + " setup validate"));
        net.kyori.adventure.text.Component line = net.kyori.adventure.text.Component.empty();
        for (int i = 0; i < buttons.size(); i++) {
            if (i > 0) line = line.append(net.kyori.adventure.text.Component.text(" "));
            line = line.append(buttons.get(i));
        }
        return line;
    }

    /** Nearest existing start slot distance to the given location (world-aware). */
    private double nearestStartDistance(org.bukkit.Location location, es.jaie55.boatracing.track.TrackConfig track) {
        double best = Double.MAX_VALUE;
        if (location == null || location.getWorld() == null) return best;
        for (es.jaie55.boatracing.track.TrackConfig.StartSlot start : track.getStarts()) {
            if (!start.world.equals(location.getWorld().getName())) continue;
            double dx = start.x - location.getX();
            double dy = start.y - location.getY();
            double dz = start.z - location.getZ();
            best = Math.min(best, Math.sqrt(dx * dx + dy * dy + dz * dz));
        }
        return best;
    }

    /** Reports the most common track configuration problems. */
    private void validateTrack(Player p) {
        java.util.List<String> problems = new java.util.ArrayList<>();
        if (trackConfig.getStarts().isEmpty()) problems.add(msg().get("setup.validate.no-starts"));
        else if (trackConfig.getStarts().size() == 1) problems.add(msg().get("setup.validate.one-start"));
        if (trackConfig.getFinish() == null) {
            problems.add(msg().get("setup.validate.no-finish"));
        } else if (trackConfig.getFinish().world() == null) {
            problems.add(msg().get("setup.validate.finish-world",
                    "world", trackConfig.getFinish().getWorldName()));
        }
        int lights = trackConfig.getLights().size();
        if (lights != 5) problems.add(msg().get("setup.validate.lights", "count", lights));
        if (trackConfig.getCheckpoints().isEmpty()) {
            problems.add(msg().get("setup.validate.no-checkpoints"));
        }
        int missingWorld = 0;
        int tinyGates = 0;
        for (es.jaie55.boatracing.track.CheckpointShape shape : trackConfig.getCheckpoints()) {
            if (org.bukkit.Bukkit.getWorld(shape.worldName()) == null) missingWorld++;
            if (shape instanceof es.jaie55.boatracing.track.PlaneCheckpoint plane
                    && (plane.getHalfWidth() < 1.0 || plane.getHalfHeight() < 1.0)) tinyGates++;
        }
        if (missingWorld > 0) problems.add(msg().get("setup.validate.cp-world", "count", missingWorld));
        if (tinyGates > 0) problems.add(msg().get("setup.validate.small-gates", "count", tinyGates));
        java.util.Set<String> seenStarts = new java.util.HashSet<>();
        int duplicates = 0;
        for (es.jaie55.boatracing.track.TrackConfig.StartSlot start : trackConfig.getStarts()) {
            String key = start.world + ":" + Math.round(start.x) + ":" + Math.round(start.y) + ":" + Math.round(start.z);
            if (!seenStarts.add(key)) duplicates++;
        }
        if (duplicates > 0) problems.add(msg().get("setup.validate.duplicate-starts", "count", duplicates));
        double minStartSpacing = Math.max(0.5, getConfig().getDouble("setup.min-start-spacing", 3.0));
        int closeStarts = 0;
        java.util.List<es.jaie55.boatracing.track.TrackConfig.StartSlot> starts = trackConfig.getStarts();
        for (int i = 0; i < starts.size(); i++) {
            for (int j = i + 1; j < starts.size(); j++) {
                es.jaie55.boatracing.track.TrackConfig.StartSlot a = starts.get(i);
                es.jaie55.boatracing.track.TrackConfig.StartSlot b = starts.get(j);
                if (!a.world.equals(b.world)) continue;
                double dx = a.x - b.x;
                double dy = a.y - b.y;
                double dz = a.z - b.z;
                if (dx * dx + dy * dy + dz * dz < minStartSpacing * minStartSpacing) closeStarts++;
            }
        }
        if (closeStarts > 0) {
            problems.add(msg().get("setup.validate.close-starts", "count", closeStarts,
                    "distance", String.format(java.util.Locale.ROOT, "%.1f", minStartSpacing)));
        }

        p.sendMessage(Text.colorize(prefix + msg().get("setup.validate.header")));
        if (problems.isEmpty()) {
            p.sendMessage(Text.colorize(msg().get("setup.validate.ok")));
        } else {
            for (String problem : problems) {
                p.sendMessage(Text.colorize(msg().get("setup.validate.line", "problem", problem)));
            }
        }
    }

    private void handleExtensionsCommand(CommandSender sender, String label, String[] args) {
        if (!sender.hasPermission("boatracing.extensions")) {
            sender.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
            return;
        }
        if (args.length >= 2 && args[1].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("boatracing.reload")) {
                sender.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                return;
            }
            if (extensionManager != null) extensionManager.hotReload();
            sender.sendMessage(Text.colorize(prefix + msg().get("plugin.extensions-reloaded",
                    "count", extensionManager == null ? 0 : extensionManager.loadedExtensions().size())));
            return;
        }
        if (args.length > 1) {
            sender.sendMessage(Text.colorize(prefix + msg().get("plugin.extensions-usage", "label", label)));
            return;
        }
        if (extensionManager == null || !extensionManager.hasExtensions()) {
            sender.sendMessage(Text.colorize(prefix + msg().get("plugin.extensions-none", "folder",
                    extensionManager != null ? extensionManager.extensionsDirectory().getPath() : "plugins/BoatRacing/extensions")));
            return;
        }
        sender.sendMessage(Text.colorize(prefix + msg().get("plugin.extensions-header")));
        for (es.jaie55.boatracing.extension.LoadedExtension loaded : extensionManager.loadedExtensions()) {
            StringBuilder commandList = new StringBuilder();
            for (es.jaie55.boatracing.api.extension.ExtensionCommand extensionCommand : loaded.commands()) {
                if (commandList.length() > 0) commandList.append("&7, &f");
                commandList.append('/').append(label).append(' ').append(extensionCommand.name());
            }
            sender.sendMessage(Text.colorize(msg().get("plugin.extensions-line",
                    "name", loaded.descriptor().name(),
                    "version", loaded.descriptor().version(),
                    "api", loaded.descriptor().apiVersion(),
                    "commands", commandList.length() == 0 ? "" : commandList.toString())));
        }
    }

    private void applyDebugLevel() {
        String val = getConfig().getString("debug", "off");
        java.util.logging.Level lvl = switch (val.toLowerCase()) {
            case "severe" -> java.util.logging.Level.SEVERE;
            case "warning" -> java.util.logging.Level.WARNING;
            case "info" -> java.util.logging.Level.INFO;
            case "fine" -> java.util.logging.Level.FINE;
            case "finer" -> java.util.logging.Level.FINER;
            case "finest" -> java.util.logging.Level.FINEST;
            default -> java.util.logging.Level.INFO;
        };
        getLogger().setLevel(lvl);
        if (!"off".equalsIgnoreCase(val) && !"info".equalsIgnoreCase(val)) {
            getLogger().info("Debug logging set to " + lvl.getName());
        }
    }

    /** Bumps when config.yml/track formats change in a way that needs a migration note. */
    private static final int CONFIG_VERSION = 2;

    /** Backs up config.yml (and tracks/) the first time a new config version is loaded. */
    private void migrateConfigIfNeeded() {
        int storedVersion = getConfig().getInt("config-version", 0);
        if (storedVersion >= CONFIG_VERSION) return;
        getLogger().info("Migrating config.yml from version " + storedVersion + " to " + CONFIG_VERSION + "...");
        backupFile(new java.io.File(getDataFolder(), "config.yml"));
        backupTracksFolder();
        getConfig().set("config-version", CONFIG_VERSION);
        saveConfig();
    }

    private void backupFile(java.io.File source) {
        if (source == null || !source.isFile()) return;
        java.io.File backup = new java.io.File(source.getParentFile(), source.getName() + ".bak-" + backupStamp());
        try {
            java.nio.file.Files.copy(source.toPath(), backup.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            getLogger().info("Backed up " + source.getName() + " to " + backup.getName() + " before migration.");
        } catch (Exception exception) {
            getLogger().warning("Could not back up " + source.getName() + ": " + exception.getMessage());
        }
    }

    private void backupTracksFolder() {
        java.io.File tracks = new java.io.File(getDataFolder(), "tracks");
        java.io.File[] files = tracks.listFiles((dir, name) -> name != null && name.endsWith(".yml"));
        if (files == null || files.length == 0) return;
        java.io.File backupDir = new java.io.File(tracks, "backup-" + backupStamp());
        if (!backupDir.exists() && !backupDir.mkdirs()) {
            getLogger().warning("Could not create track backup folder: " + backupDir.getAbsolutePath());
            return;
        }
        int copied = 0;
        for (java.io.File file : files) {
            try {
                java.nio.file.Files.copy(file.toPath(), new java.io.File(backupDir, file.getName()).toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                copied++;
            } catch (Exception exception) {
                getLogger().warning("Could not back up track " + file.getName() + ": " + exception.getMessage());
            }
        }
        getLogger().info("Backed up " + copied + " track file(s) to tracks/" + backupDir.getName() + " before migration.");
    }

    private static String backupStamp() {
        return java.time.LocalDateTime.now()
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
    }

    // Merge default config.yml values into the existing config without overwriting user changes
    private void mergeConfigDefaults() {
        InputStream is = getResource("config.yml");
        if (is == null) return;
        YamlConfiguration def = YamlConfiguration.loadConfiguration(new InputStreamReader(is, StandardCharsets.UTF_8));
        FileConfiguration cfg = getConfig();
        cfg.addDefaults(def);
        cfg.options().copyDefaults(true);
        saveConfig();
    }

    // Resolve an OfflinePlayer without remote lookups: prefer online, then cache, or UUID literal
    private org.bukkit.OfflinePlayer resolveOffline(String token) {
        if (token == null || token.isEmpty()) return null;
        // 1) Exact online match
        org.bukkit.entity.Player online = Bukkit.getPlayerExact(token);
        if (online != null) return online;
        // 2) Try UUID literal
        try {
            java.util.UUID uid = java.util.UUID.fromString(token);
            return Bukkit.getOfflinePlayer(uid);
        } catch (IllegalArgumentException ignored) {}
        // 3) Try offline cache entries by name (case-insensitive)
        org.bukkit.OfflinePlayer known = es.jaie55.boatracing.util.OfflinePlayerCache.byName(token);
        if (known != null) return known;
        // Not found locally
        return null;
    }

    /** Forces synchronous document writes (shutdown/reload) or restores background writes. */
    public void setSyncSaves(boolean sync) {
        if (teamManager != null) teamManager.setSyncSaves(sync);
        if (statsManager != null) statsManager.setSyncSaves(sync);
        if (practiceStatsManager != null) practiceStatsManager.setSyncSaves(sync);
        if (practiceGhostManager != null) practiceGhostManager.setSyncSaves(sync);
        if (playerPrefsManager != null) playerPrefsManager.setSyncSaves(sync);
    }

    @Override
    public void onDisable() {
        for (RaceManager rm : getAllRaceManagers()) {
            try {
                if (rm != null) rm.shutdown();
            } catch (Throwable throwable) {
                getLogger().warning("Failed to shut down race session: " + throwable.getMessage());
            }
        }
        if (extensionManager != null) extensionManager.disableAll();
        unregisterApiService();
        setSyncSaves(true);
        if (teamManager != null) teamManager.save();
        if (statsManager != null) statsManager.save();
        if (practiceStatsManager != null) practiceStatsManager.save();
        if (practiceGhostManager != null) practiceGhostManager.save();
        if (playerPrefsManager != null) playerPrefsManager.save();
        if (purchaseManager != null) purchaseManager.save();
        // Wait for background writes before closing the store (no-op when there are none).
        if (teamManager != null) teamManager.closeSaver();
        if (statsManager != null) statsManager.closeSaver();
        if (practiceStatsManager != null) practiceStatsManager.closeSaver();
        if (practiceGhostManager != null) practiceGhostManager.closeSaver();
        if (playerPrefsManager != null) playerPrefsManager.closeSaver();
        if (trailManager != null) trailManager.stop();
        if (selectionVisualizer != null) selectionVisualizer.stop();
        if (autoTraceManager != null) autoTraceManager.shutdown();
        if (gateToolManager != null) gateToolManager.stop();
        if (placeholderExpansion != null) placeholderExpansion.unregister();
        if (documentStore != null) { try { documentStore.close(); } catch (Exception ignored) { getLogger().finer("Failed to close persistent storage: " + ignored.getMessage()); } }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        // Check for a targeted player (last argument: -p:<player> or -p <player>).
        Player other = null;
        if (args.length != 0) {
            String targetName = null;
            int removeCount = 0;
            String last = args[args.length - 1];
            if (last != null && last.startsWith("-p:")) {
                targetName = last.substring(3);
                removeCount = 1;
            } else if (args.length >= 2 && args[args.length - 2] != null
                    && args[args.length - 2].equalsIgnoreCase("-p")) {
                targetName = last;
                removeCount = 2;
            }
            if (targetName != null) {
                if (!sender.hasPermission("boatracing.admin")) {
                    sender.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                    return true;
                }
                other = findOnlinePlayerIgnoreCase(targetName);
                if (other == null) {
                    sender.sendMessage(Text.colorize(prefix + msg().get("stats.player-not-found", "player", targetName)));
                    return true;
                }
                args = java.util.Arrays.copyOf(args, args.length - removeCount);
            }
        }

        // Allow console for the admin cosmetics commands even without a targeted player.
        boolean consoleCosmeticsAdmin = !(sender instanceof Player) && args.length >= 2
                && args[0].equalsIgnoreCase("cosmetics")
                && (args[1].equalsIgnoreCase("unlock") || args[1].equalsIgnoreCase("revoke")
                    || args[1].equalsIgnoreCase("unlocks"));

        // Allow console for base-managed extension subcommands that opt in.
        boolean consoleExtensionCommand = !(sender instanceof Player) && args.length >= 1
                && extensionManager != null && extensionManager.isConsoleAllowed(args[0]);

        // Allow console for diagnostic, stats and track/team admin commands that answer to the
        // sender directly. Player-only subcommands still require a player or -p:<player>.
        boolean consoleFriendly = !(sender instanceof Player) && args.length >= 1
                && (args[0].equalsIgnoreCase("debug") || args[0].equalsIgnoreCase("extensions")
                    || args[0].equalsIgnoreCase("version") || args[0].equalsIgnoreCase("reload")
                    || args[0].equalsIgnoreCase("race") || args[0].equalsIgnoreCase("admin")
                    || args[0].equalsIgnoreCase("stats"));

        // Allow other senders if there's a targeted player.
        if (other==null && !(sender instanceof Player) && !consoleCosmeticsAdmin && !consoleExtensionCommand
                && !consoleFriendly) {
            sender.sendMessage(Text.colorize(prefix + msg().get("general.players-only")));
            return true;
        }

        // Set the player to either the sender or target.
        Player p = (other==null) ? (sender instanceof Player ? (Player) sender : null) : other;
        // Console-friendly commands answer to the sender directly when there is no targeted player.
        CommandSender reply = p != null ? p : sender;

        if (command.getName().equalsIgnoreCase("boatracing")) {
            if (args.length == 0) {
                reply.sendMessage(Text.colorize(prefix + msg().get("race.usage.main", "label", label)));
                return true;
            }
            // /boatracing extensions
            if (args[0].equalsIgnoreCase("extensions")) {
                handleExtensionsCommand(sender, label, args);
                return true;
            }
            // Base-managed extension subcommands (e.g. /boatracing party ...)
            if (extensionManager != null && extensionManager.isCommandName(args[0])) {
                extensionManager.handleCommand(sender, label, args);
                return true;
            }
            // /boatracing version
            if (args[0].equalsIgnoreCase("version")) {
                if (!sender.hasPermission("boatracing.version")) {
                    sender.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                    if (sender == p) playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                    return true;
                }
                String current = getDescription().getVersion();
                java.util.List<String> authors = getDescription().getAuthors();
                reply.sendMessage(Text.colorize(prefix + msg().get("plugin.version", "name", getName(), "version", current)));
                if (!authors.isEmpty()) {
                    reply.sendMessage(Text.colorize(prefix + msg().get("plugin.authors", "authors", String.join(", ", authors))));
                }
                

                boolean updatesEnabled = getConfig().getBoolean("updates.enabled", true);
                if (!updatesEnabled) {
                    reply.sendMessage(Text.colorize(prefix + msg().get("update.disabled")));
                    return true;
                }

                // Ensure we have a checker and run one if needed
                if (updateChecker == null) {
                    updateChecker = new UpdateChecker(this, "boatracing", current);
                }
                if (!updateChecker.isChecked()) {
                    reply.sendMessage(Text.colorize(prefix + msg().get("update.checking")));
                    updateChecker.checkAsync();
                    // Poll a couple of times to deliver result to the user shortly after
                    final CommandSender updateTarget = reply;
                    SchedulerCompat.runLater(this, () -> sendUpdateStatus(updateTarget), 40L);
                    SchedulerCompat.runLater(this, () -> sendUpdateStatus(updateTarget), 100L);
                    return true;
                }
                // Already have a result
                sendUpdateStatus(reply);
                return true;
            }
            if (args[0].equalsIgnoreCase("reload")) {
                if (!sender.hasPermission("boatracing.reload")) {
                    sender.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                    if (sender == p) playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                    return true;
                }
                TeamManager replacementTeamManager = null;
                boolean teamManagerSwapped = false;
                setSyncSaves(true);
                try {
                    // Persist current state, reload config and data
                    if (teamManager != null) teamManager.save();
                    if (statsManager != null) statsManager.save();
                    if (practiceStatsManager != null) practiceStatsManager.save();
                    if (practiceGhostManager != null) practiceGhostManager.save();
                    if (playerPrefsManager != null) playerPrefsManager.save();
                    reloadConfig();
                    // After reload, also merge any new defaults into config.yml
                    try { mergeConfigDefaults(); } catch (Exception ignored) { getLogger().finer("mergeConfigDefaults() during reload failed: " + ignored.getMessage()); }
                    this.prefix = Text.colorize(getConfig().getString("prefix", "&6[BoatRacing] "));
                    this.performanceProfile = es.jaie55.boatracing.util.PerformanceProfile.from(
                            getConfig().getString("performance.profile", "balanced"));
                    // Reconfigure debug logging on reload
                    applyDebugLevel();
                    applyApiSettings();
                    this.messageManager.reload();
                    if (extensionManager != null) extensionManager.reloadConfigs();
                    // Build the replacement before closing the old saver so a failed load never
                    // leaves the plugin pointing at an already-closed manager.
                    replacementTeamManager = new TeamManager(this);
                    if (replacementTeamManager.isLoadFailed()) {
                        throw new IllegalStateException("team data could not be loaded; keeping previous team manager");
                    }
                    replacementTeamManager.setSyncSaves(true);
                    if (this.teamManager != null) {
                        try { this.teamManager.closeSaver(); } catch (Throwable closeError) {
                            getLogger().finer("Failed to close old team saver: " + closeError.getMessage());
                        }
                    }
                    this.teamManager = replacementTeamManager;
                    teamManagerSwapped = true;
                    if (this.statsManager == null) this.statsManager = new StatsManager(this);
                    else this.statsManager.reload();
                    if (this.practiceStatsManager == null) this.practiceStatsManager = new PracticeStatsManager(this);
                    else this.practiceStatsManager.reload();
                    if (this.practiceGhostManager == null) this.practiceGhostManager = new PracticeGhostManager(this);
                    else this.practiceGhostManager.reload();
                    if (this.playerPrefsManager == null) this.playerPrefsManager = new es.jaie55.boatracing.util.PlayerPrefsManager(this);
                    else this.playerPrefsManager.reload();
                    if (this.purchaseManager == null) this.purchaseManager = new es.jaie55.boatracing.cosmetics.CosmeticPurchaseManager(this);
                    else this.purchaseManager.reload();
                    this.vaultEconomy = null;
                    if (Bukkit.getPluginManager().getPlugin("Vault") != null) {
                        try {
                            this.vaultEconomy = new es.jaie55.boatracing.integrations.VaultEconomy(this);
                        } catch (Throwable vaultError) {
                            getLogger().warning("Failed to hook into Vault: " + vaultError.getMessage());
                        }
                    }
                    this.cosmeticsCatalog = new es.jaie55.boatracing.cosmetics.CosmeticsCatalog(this);
                    if (this.titleManager == null) this.titleManager = new es.jaie55.boatracing.cosmetics.TitleManager(this);
                    if (this.trailManager == null) this.trailManager = new es.jaie55.boatracing.cosmetics.TrailManager(this);
                    this.trailManager.startOrReload();
                    if (this.selectionVisualizer == null) this.selectionVisualizer = new es.jaie55.boatracing.track.SelectionVisualizer(this);
                    this.selectionVisualizer.startOrReload();
                    reply.sendMessage(Text.colorize(prefix + msg().get("plugin.reloaded")));
                    if (p != null && p.isOnline()) {
                        playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.1f);
                    }
                } catch (Throwable reloadError) {
                    if (!teamManagerSwapped && replacementTeamManager != null) {
                        try { replacementTeamManager.closeSaver(); } catch (Throwable ignored) { }
                    }
                    getLogger().warning("Failed to reload BoatRacing: " + reloadError.getMessage());
                    reply.sendMessage(Text.colorize(prefix + "Reload failed: " + reloadError.getMessage()));
                } finally {
                    setSyncSaves(false);
                }
                return true;
            }
            // /boatracing stats [player]
            if (args[0].equalsIgnoreCase("stats")) {
                if (!sender.hasPermission("boatracing.stats")) {
                    sender.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                    if (sender == p) playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                    return true;
                }
                if (p == null && args.length < 2) {
                    reply.sendMessage(Text.colorize(prefix + msg().get("stats.usage", "label", label)));
                    return true;
                }
                if (args.length > 2 || (p == null && args.length < 2)) {
                    reply.sendMessage(Text.colorize(prefix + msg().get("stats.usage", "label", label)));
                    return true;
                }

                if (args.length == 2 && !sender.hasPermission("boatracing.stats.others")) {
                    boolean selfAlias = p != null && ((p.getName() != null && args[1].equalsIgnoreCase(p.getName()))
                            || args[1].equalsIgnoreCase(p.getUniqueId().toString()));
                    if (!selfAlias) {
                        sender.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                        if (sender == p) playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                        return true;
                    }
                }

                org.bukkit.OfflinePlayer target = p;
                if (args.length == 2 && sender.hasPermission("boatracing.stats.others")) {
                    target = resolveOffline(args[1]);
                    if (target == null || target.getUniqueId() == null) {
                        sender.sendMessage(Text.colorize(prefix + msg().get("stats.player-not-found", "player", args[1])));
                        if (sender == p) playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                        return true;
                    }
                }
                if (target == null) {
                    reply.sendMessage(Text.colorize(prefix + msg().get("stats.usage", "label", label)));
                    return true;
                }

                if (sender instanceof org.bukkit.entity.Player statsViewer) {
                    if (statsGUI != null) statsGUI.open(statsViewer, target);
                    else sendStatsReport(sender, target);
                } else {
                    sendStatsReport(sender, target);
                }
                playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.6f, 1.2f);
                return true;
            }
            // /boatracing cosmetics [density|unlock|revoke|unlocks]
            if (args[0].equalsIgnoreCase("cosmetics")) {
                boolean basePermission = sender.hasPermission("boatracing.cosmetics")
                        || sender.hasPermission(es.jaie55.boatracing.cosmetics.CosmeticsCatalog.UNLOCK_ALL_PERMISSION);
                if (args.length >= 2 && args[1].equalsIgnoreCase("density")) {
                    if (!basePermission) {
                        sender.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                        return true;
                    }
                    handleCosmeticDensity(sender, p, args.length >= 3 ? args[2] : null, label);
                    return true;
                }
                if (args.length >= 2 && (args[1].equalsIgnoreCase("unlock")
                        || args[1].equalsIgnoreCase("revoke") || args[1].equalsIgnoreCase("unlocks"))) {
                    if (!sender.hasPermission("boatracing.cosmetics.admin")) {
                        sender.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                        return true;
                    }
                    handleCosmeticAdminCommand(sender, args[1].toLowerCase(), args, label);
                    return true;
                }
                if (!basePermission) {
                    sender.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                    if (sender == p) playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                    return true;
                }
                if (args.length >= 2) {
                    sender.sendMessage(Text.colorize(prefix + msg().get("cosmetics.usage", "label", label)));
                    return true;
                }
                cosmeticsGUI.open(p);
                return true;
            }
            // /boatracing debug
            if (args[0].equalsIgnoreCase("debug")) {
                if (!sender.hasPermission("boatracing.debug")) {
                    sender.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                    return true;
                }
                sendDebugReport(sender);
                return true;
            }
            // /boatracing race
            if (args[0].equalsIgnoreCase("race")) {
                if (args.length == 1 || args[1].equalsIgnoreCase("help")) {
                    reply.sendMessage(Text.colorize(prefix + msg().get("race.help.header")));
                    reply.sendMessage(Text.colorize(msg().get("race.help.join", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("race.help.leave", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("race.help.status", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("race.help.vote", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("race.help.voteui", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("race.help.votestatus", "label", label)));
                    if (sender.hasPermission("boatracing.race.spectate")) {
                        sender.sendMessage(Text.colorize(msg().get("race.help.spectate", "label", label)));
                    }
                    if (sender.hasPermission("boatracing.race.back")) {
                        sender.sendMessage(Text.colorize(msg().get("race.help.back", "label", label)));
                    }
                    if (sender.hasPermission("boatracing.race.practice")) {
                        sender.sendMessage(Text.colorize(msg().get("race.help.practice", "label", label)));
                    }
                    if (sender.hasPermission("boatracing.race.admin") || sender.hasPermission("boatracing.setup")
                            || getConfig().getBoolean("player-actions.allow-player-race-start", false)) {
                        sender.sendMessage(Text.colorize(msg().get("race.help.admin", "label", label)));
                    }
                    if (canOpenMapVote(sender)) {
                        sender.sendMessage(Text.colorize(msg().get("race.help.voteopen", "label", label)));
                    }
                    if (sender.hasPermission("boatracing.race.admin") || sender.hasPermission("boatracing.setup")) {
                        sender.sendMessage(Text.colorize(msg().get("race.help.voteclose", "label", label)));
                    }
                    return true;
                }
                switch (args[1].toLowerCase()) {
                    case "open" -> {
                        if (args.length < 3) { reply.sendMessage(Text.colorize(prefix + msg().get("race.usage.open", "label", label))); return true; }
                        String tname = args[2];
                        boolean party = false;
                        if (args.length >= 4) {
                            if (args[3].equalsIgnoreCase("party")) party = true;
                            else if (!args[3].equalsIgnoreCase("normal")) {
                                reply.sendMessage(Text.colorize(prefix + msg().get("race.usage.open", "label", label)));
                                return true;
                            }
                        }
                        if (!trackExistsForRace(tname)) { reply.sendMessage(Text.colorize(prefix + msg().get("race.track-not-found", "track", tname))); return true; }
                        RaceManager rm = getOrCreateRaceSession(tname);
                        if (rm == null) { reply.sendMessage(Text.colorize(prefix + msg().get("race.track-load-failed", "track", tname))); return true; }
                        if (!canManageRace(sender, rm.getTrack())) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        if (!rm.getTrack().isReady()) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.track-not-ready", "requirements", formatTrackRequirements(rm.getTrack().missingRequirements()))));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        if (rm.isRunning() || rm.isRegistering() || rm.isCountdownActive()) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.cannot-open-registration")));
                            return true;
                        }
                        rm.loadSettings();
                        if (!rm.getTrack().isReady()) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.track-not-ready", "requirements", formatTrackRequirements(rm.getTrack().missingRequirements()))));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        int laps = rm.getTotalLaps();
                        boolean ok = rm.openRegistration(laps, null, party);
                        if (!ok) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.cannot-open-registration")));
                        } else {
                            if (party) {
                                java.util.Set<Player> notify = new java.util.LinkedHashSet<>(rm.apiAudience());
                                for (java.util.UUID id : rm.getRegistered()) {
                                    Player registered = org.bukkit.Bukkit.getPlayer(id);
                                    if (registered != null) notify.add(registered);
                                }
                                for (Player member : notify) {
                                    member.sendMessage(Text.colorize(prefix + msg().get("race.party-open", "track", rm.getTrackName())));
                                }
                            }
                        }
                        return true;
                    }
                    case "join" -> {
                        if (!requireCommandPlayer(sender, p)) return true;
                        if (!sender.hasPermission("boatracing.race.join")) {
                            sender.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                            if (sender == p) playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        if (args.length < 3) { reply.sendMessage(Text.colorize(prefix + msg().get("race.usage.join", "label", label))); return true; }
                        String tname = args[2];
                        if (!trackExistsForRace(tname)) { reply.sendMessage(Text.colorize(prefix + msg().get("race.track-not-found", "track", tname))); return true; }
                        RaceManager rm = getOrCreateRaceSession(tname);
                        if (rm == null) { reply.sendMessage(Text.colorize(prefix + msg().get("race.track-load-failed", "track", tname))); return true; }
                        if (!rm.getTrack().isReady()) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.track-not-ready", "requirements", formatTrackRequirements(rm.getTrack().missingRequirements()))));
                            return true;
                        }
                        // Must be in a team
                        if (teamManager.getTeamByMember(p.getUniqueId()).isEmpty()) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.must-be-in-team")));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        if (isPlayerBusyInAnyOtherRace(p.getUniqueId(), rm)) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.already-in-other-race")));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        if (!rm.isRegistering() || rm.isRunning()) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.registration.not-open")));
                        } else {
                            stopSpectatingIfNeeded(p);
                            rm.join(p);
                        }
                        return true;
                    }
                    case "leave" -> {
                        if (!requireCommandPlayer(sender, p)) return true;
                        if (!sender.hasPermission("boatracing.race.leave")) {
                            sender.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                            if (sender == p) playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        if (args.length < 3) { reply.sendMessage(Text.colorize(prefix + msg().get("race.usage.leave", "label", label))); return true; }
                        String tname = args[2];
                        if (!trackExistsForRace(tname)) { reply.sendMessage(Text.colorize(prefix + msg().get("race.track-not-found", "track", tname))); return true; }
                        RaceManager rm = getOrCreateRaceSession(tname);
                        if (rm == null) { reply.sendMessage(Text.colorize(prefix + msg().get("race.track-load-failed", "track", tname))); return true; }
                        boolean removed = rm.leave(p);
                        if (!removed) {
                            if (!rm.isRegistering()) {
                                reply.sendMessage(Text.colorize(prefix + msg().get("race.registration.not-open")));
                            } else {
                                reply.sendMessage(Text.colorize(prefix + msg().get("race.registration.not-registered")));
                            }
                        }
                        return true;
                    }
                    case "forfeit" -> {
                        if (!requireCommandPlayer(sender, p)) return true;
                        if (!sender.hasPermission("boatracing.race.forfeit")) {
                            sender.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                            if (sender == p) playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        RaceManager rm = getRaceManagerForPlayer(p.getUniqueId());
                        
                        if (rm != null && rm.isRunning()) {
                            rm.forfeit(p);
                        } else {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.registration.not-registered")));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                        }
                        return true;
                    }
                    case "back" -> {
                        if (!requireCommandPlayer(sender, p)) return true;
                        if (!sender.hasPermission("boatracing.race.back")) {
                            sender.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                            if (sender == p) playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        for (RaceManager rm : getAllRaceManagers()) {
                            if (rm.isRegistering() && rm.getRegistered().contains(p.getUniqueId())) {
                                reply.sendMessage(Text.colorize(prefix + msg().get("race.registration.back-while-registered", "label", label)));
                                playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                                return true;
                            }
                            if (rm.isRunning() && rm.getParticipants().contains(p.getUniqueId())) {
                                reply.sendMessage(Text.colorize(prefix + msg().get("race.registration.back-while-racing")));
                                playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                                return true;
                            }
                            if (rm.isCountdownActive() && rm.isCountdownLocked(p.getUniqueId())) {
                                reply.sendMessage(Text.colorize(prefix + msg().get("race.registration.back-while-racing")));
                                playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                                return true;
                            }
                        }

                        RaceManager.BackResult bestResult = RaceManager.BackResult.NO_LOCATION;
                        for (RaceManager rm : getAllRaceManagers()) {
                            RaceManager.BackResult result = rm.returnToSavedLocation(p);
                            if (result == RaceManager.BackResult.SUCCESS) {
                                playCommandSound(p, org.bukkit.Sound.ENTITY_ENDERMAN_TELEPORT, 0.8f, 1.1f);
                                return true;
                            }
                            if (result == RaceManager.BackResult.EXPIRED) bestResult = RaceManager.BackResult.EXPIRED;
                        }

                        String key = bestResult == RaceManager.BackResult.EXPIRED
                                ? "race.registration.lobby-back-expired"
                                : "race.registration.lobby-no-previous";
                        reply.sendMessage(Text.colorize(prefix + msg().get(key)));
                        playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                        return true;
                    }
                    case "spectate" -> {
                        if (!requireCommandPlayer(sender, p)) return true;
                        if (!sender.hasPermission("boatracing.race.spectate")) {
                            sender.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                            if (sender == p) playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        String spectateArg = args.length >= 3 ? args[2].toLowerCase() : null;
                        if ("leave".equals(spectateArg) || "exit".equals(spectateArg) || "stop".equals(spectateArg)) {
                            boolean stopped = false;
                            for (RaceManager rm : getAllRaceManagers()) {
                                if (rm.isSpectating(p)) { rm.stopSpectating(p, true); stopped = true; break; }
                            }
                            if (!stopped) reply.sendMessage(Text.colorize(prefix + msg().get("race.spectate.not-spectating")));
                            return true;
                        }
                        for (RaceManager rm : getAllRaceManagers()) {
                            if (rm.isParticipant(p.getUniqueId()) && rm.isRunning() && !rm.isLiveFinished(p.getUniqueId())) {
                                reply.sendMessage(Text.colorize(prefix + msg().get("race.spectate.while-racing")));
                                playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                                return true;
                            }
                        }
                        RaceManager spectateTarget = null;
                        if (args.length >= 3) {
                            spectateTarget = getRaceManagerByTrack(args[2]);
                            if (spectateTarget == null) {
                                reply.sendMessage(Text.colorize(prefix + msg().get("race.track-not-found", "track", args[2])));
                                playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                                return true;
                            }
                        } else {
                            RaceManager own = getRaceManagerForPlayer(p.getUniqueId());
                            if (own != null && own.isRunning()) spectateTarget = own;
                            if (spectateTarget == null) {
                                for (RaceManager rm : getAllRaceManagers()) {
                                    if (rm.isRunning()) { spectateTarget = rm; break; }
                                }
                            }
                        }
                        if (spectateTarget == null || !spectateTarget.isRunning() || !spectateTarget.spectate(p)) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.spectate.unavailable")));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                        }
                        return true;
                    }
                    case "force" -> {
                        if (args.length < 3) { reply.sendMessage(Text.colorize(prefix + msg().get("race.usage.force", "label", label))); return true; }
                        String tname = args[2];
                        if (!trackExistsForRace(tname)) { reply.sendMessage(Text.colorize(prefix + msg().get("race.track-not-found", "track", tname))); return true; }
                        RaceManager rm = getOrCreateRaceSession(tname);
                        if (rm == null) { reply.sendMessage(Text.colorize(prefix + msg().get("race.track-load-failed", "track", tname))); return true; }
                        if (!canManageRace(sender, rm.getTrack())) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        if (rm.isRunning() || rm.isCountdownActive()) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.already-running")));
                            return true;
                        }
                        rm.loadSettings();
                        if (!rm.getTrack().isReady()) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.track-not-ready", "requirements", formatTrackRequirements(rm.getTrack().missingRequirements()))));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        java.util.List<org.bukkit.entity.Player> forceParticipants = new java.util.ArrayList<>();
                        java.util.Set<java.util.UUID> forceRegs = new java.util.LinkedHashSet<>(rm.getRegistered());
                        for (java.util.UUID id : forceRegs) {
                            org.bukkit.entity.Player rp = Bukkit.getPlayer(id);
                            if (rp != null && rp.isOnline()) forceParticipants.add(rp);
                        }
                        if (forceParticipants.isEmpty()) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.no-participants", "label", label)));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        int forceMinPlayers = rm.getMinPlayersToStart();
                        if (forceParticipants.size() < forceMinPlayers) {
                            reply.sendMessage(Text.colorize(prefix + msg().get(
                                    "race.not-enough-players",
                                    "min", String.valueOf(forceMinPlayers),
                                    "current", String.valueOf(forceParticipants.size())
                            )));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        if (!rm.forceStart()) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.already-running")));
                        }
                        return true;
                    }
                    case "start" -> {
                        if (args.length < 3) { reply.sendMessage(Text.colorize(prefix + msg().get("race.usage.start", "label", label))); return true; }
                        String tname = args[2];
                        if (!trackExistsForRace(tname)) { reply.sendMessage(Text.colorize(prefix + msg().get("race.track-not-found", "track", tname))); return true; }
                        RaceManager rm = getOrCreateRaceSession(tname);
                        if (rm == null) { reply.sendMessage(Text.colorize(prefix + msg().get("race.track-load-failed", "track", tname))); return true; }
                        if (!canManageRace(sender, rm.getTrack())) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        if (!rm.getTrack().isReady()) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.track-not-ready", "requirements", formatTrackRequirements(rm.getTrack().missingRequirements()))));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        if (rm.isRunning() || rm.isCountdownActive()) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.already-running")));
                            return true;
                        }
                        rm.loadSettings();
                        if (!rm.getTrack().isReady()) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.track-not-ready", "requirements", formatTrackRequirements(rm.getTrack().missingRequirements()))));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        // Build participants: strictly registered participants only
                        java.util.List<org.bukkit.entity.Player> participants = new java.util.ArrayList<>();
                        java.util.Set<java.util.UUID> regs = new java.util.LinkedHashSet<>(rm.getRegistered());
                        for (java.util.UUID id : regs) {
                            org.bukkit.entity.Player rp = Bukkit.getPlayer(id);
                            if (rp != null && rp.isOnline()) participants.add(rp);
                        }
                        if (participants.isEmpty()) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.no-participants", "label", label)));
                            return true;
                        }
                        int minPlayers = rm.getMinPlayersToStart();
                        if (participants.size() < minPlayers) {
                            reply.sendMessage(Text.colorize(prefix + msg().get(
                                    "race.not-enough-players",
                                    "min", String.valueOf(minPlayers),
                                    "current", String.valueOf(participants.size())
                            )));
                            return true;
                        }
                        if (!rm.forceStart()) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.already-running")));
                        }
                        return true;
                    }
                    case "practice" -> {
                        if (!requireCommandPlayer(sender, p)) return true;
                        // One permission gates both starting and leaving practice.
                        if (!canUsePracticeCommand(p)) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        if (args.length < 3) { reply.sendMessage(Text.colorize(prefix + msg().get("race.usage.practice", "label", label))); return true; }

                        boolean leavePractice = args[2].equalsIgnoreCase("leave") || args[2].equalsIgnoreCase("exit");
                        String tname = leavePractice
                                ? (args.length >= 4 ? args[3] : "")
                                : args[2];
                        if (tname.isBlank()) {
                            reply.sendMessage(Text.colorize(prefix + msg().get(
                                    leavePractice ? "race.usage.practice-leave" : "race.usage.practice",
                                    "label", label)));
                            return true;
                        }
                        if (!trackExistsForRace(tname)) { reply.sendMessage(Text.colorize(prefix + msg().get("race.track-not-found", "track", tname))); return true; }
                        RaceManager rm = getOrCreateRaceSession(tname);
                        if (rm == null) { reply.sendMessage(Text.colorize(prefix + msg().get("race.track-load-failed", "track", tname))); return true; }
                        if (leavePractice) {
                            if (!rm.leavePractice(p)) {
                                reply.sendMessage(Text.colorize(prefix + msg().get("race.practice.not-found", "track", tname)));
                            }
                            return true;
                        }
                        if (!rm.getTrack().isReady()) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.track-not-ready", "requirements", formatTrackRequirements(rm.getTrack().missingRequirements()))));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        if (rm.isRunning() || rm.isCountdownActive()) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.already-running")));
                            return true;
                        }
                        if (rm.isRegistering()) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.cannot-open-registration")));
                            return true;
                        }
                        if (isPlayerBusyInAnyOtherRace(p.getUniqueId(), rm)) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.already-in-other-race")));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        rm.loadSettings();
                        stopSpectatingIfNeeded(p);
                        if (!rm.startPractice(p)) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.no-start-slots")));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                        }
                        return true;
                    }
                    case "stop" -> {
                        if (args.length < 3) { reply.sendMessage(Text.colorize(prefix + msg().get("race.usage.stop", "label", label))); return true; }
                        String tname = args[2];
                        if (!trackExistsForRace(tname)) { reply.sendMessage(Text.colorize(prefix + msg().get("race.track-not-found", "track", tname))); return true; }
                        RaceManager rm = getOrCreateRaceSession(tname);
                        if (rm == null) { reply.sendMessage(Text.colorize(prefix + msg().get("race.track-load-failed", "track", tname))); return true; }
                        if (!canManageRace(sender, rm.getTrack())) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        boolean any = false;
                        if (rm.isRegistering()) {
                            any |= rm.cancelRegistration(true);
                        }
                        if (rm.isRunning() || rm.isCountdownActive()) {
                            any |= rm.cancelRace();
                        }
                        if (!any) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.nothing-to-stop")));
                        }
                        return true;
                    }
                    case "restart" -> {
                        // Auto-detect track if player is in an active race
                        String tname;
                        if (args.length < 3) {
                            if (p == null) {
                                reply.sendMessage(Text.colorize(prefix + msg().get("race.usage.restart", "label", label)));
                                return true;
                            }
                            RaceManager activeRm = getRaceManagerForPlayer(p.getUniqueId());
                            if (activeRm != null && (activeRm.isRunning() || activeRm.isRegistering()
                                    || activeRm.isCountdownActive())) {
                                tname = activeRm.getTrackName();
                            } else {
                                reply.sendMessage(Text.colorize(prefix + msg().get("race.usage.restart", "label", label)));
                                return true;
                            }
                        } else {
                            tname = args[2];
                        }
                        if (!trackExistsForRace(tname)) { reply.sendMessage(Text.colorize(prefix + msg().get("race.track-not-found", "track", tname))); return true; }
                        RaceManager rm = getOrCreateRaceSession(tname);
                        if (rm == null) { reply.sendMessage(Text.colorize(prefix + msg().get("race.track-load-failed", "track", tname))); return true; }
                        if (!canManageRace(sender, rm.getTrack())) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        // Save current participants and mode before stopping
                        boolean wasParty = rm.isPartyMode();
                        java.util.Map<java.util.UUID, org.bukkit.Location> savedPreLobby = rm.snapshotPreLobbyLocations();
                        java.util.Set<java.util.UUID> previousRegs = new java.util.LinkedHashSet<>(rm.getRegistered());
                        java.util.Set<java.util.UUID> previousParts = new java.util.LinkedHashSet<>(rm.getParticipants());
                        java.util.Set<java.util.UUID> allPrevious = new java.util.LinkedHashSet<>();
                        allPrevious.addAll(previousRegs);
                        allPrevious.addAll(previousParts);
                        allPrevious.addAll(rm.getCountdownLockedParticipants());
                        // Stop everything
                        if (rm.isRegistering()) rm.cancelRegistration(false);
                        if (rm.isRunning() || rm.isCountdownActive()) rm.cancelRace();
                        // Reload track config and re-open registration
                        rm.loadSettings();
                        if (!rm.getTrack().isReady()) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.track-not-ready", "requirements", formatTrackRequirements(rm.getTrack().missingRequirements()))));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        int laps = rm.getTotalLaps();
                        if (!rm.openRegistration(laps, null, wasParty)) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.cannot-open-registration")));
                            return true;
                        }
                        // Re-register all previous participants
                        int rejoined = 0;
                        for (java.util.UUID id : allPrevious) {
                            org.bukkit.entity.Player rp = org.bukkit.Bukkit.getPlayer(id);
                            if (rp != null && rp.isOnline()) {
                                if (rm.join(rp, savedPreLobby.get(id))) rejoined++;
                            }
                        }
                        // Force-start the race
                        if (!rm.forceStart()) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.already-running")));
                            return true;
                        }
                        reply.sendMessage(Text.colorize(prefix + msg().get("race.restarted", "track", tname, "count", String.valueOf(rejoined))));
                        return true;
                    }
                    case "status" -> {
                        if (!sender.hasPermission("boatracing.race.status")) {
                            sender.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                            if (sender == p) playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        if (args.length < 3) { reply.sendMessage(Text.colorize(prefix + msg().get("race.usage.status", "label", label))); return true; }
                        String tname = args[2];
                        if (!trackExistsForRace(tname)) { reply.sendMessage(Text.colorize(prefix + msg().get("race.track-not-found", "track", tname))); return true; }
                        RaceManager rm = getOrCreateRaceSession(tname);
                        if (rm == null) { reply.sendMessage(Text.colorize(prefix + msg().get("race.track-load-failed", "track", tname))); return true; }
                        TrackConfig raceTrack = rm.getTrack();
                        String cur = rm.getTrackName();
                        boolean running = rm.isRunning();
                        boolean registering = rm.isRegistering();
                        int regs = rm.getRegistered().size();
                        int laps = rm.getTotalLaps();
                        int participants = running ? rm.getParticipants().size() : 0;
                        int starts = raceTrack.getStarts().size();
                        int lights = raceTrack.getLights().size();
                        int cps = raceTrack.getCheckpoints().size();
                        boolean hasFinish = raceTrack.getFinish() != null;
                        boolean hasPit = raceTrack.getPitlane() != null;
                        boolean ready = raceTrack.isReady();
                        java.util.List<String> missing = ready ? java.util.Collections.emptyList() : raceTrack.missingRequirements();

                        reply.sendMessage(Text.colorize(prefix + msg().get("race.status.header")));
                        reply.sendMessage(Text.colorize(msg().get("race.status.track", "track", cur)));
                        reply.sendMessage(Text.colorize(running ? msg().get("race.status.running", "count", participants) : msg().get("race.status.not-running")));
                        reply.sendMessage(Text.colorize(registering ? msg().get("race.status.registration-open", "count", regs) : msg().get("race.status.registration-closed")));
                        reply.sendMessage(Text.colorize(msg().get("race.status.laps", "count", laps)));
                        reply.sendMessage(Text.colorize(msg().get("race.status.party", "state", msg().get(rm.isPartyMode() ? "setup.status-yes" : "setup.status-no"))));
                        reply.sendMessage(Text.colorize(msg().get("race.status.starts-lights", "starts", starts, "lights", lights, "finish", msg().get(hasFinish ? "general.yes" : "general.no"), "pit", msg().get(hasPit ? "general.yes" : "general.no"))));
                        reply.sendMessage(Text.colorize(msg().get("race.status.checkpoints", "count", cps)));
                        reply.sendMessage(Text.colorize(msg().get("race.status.mandatory-pitstops", "count", rm.getMandatoryPitstops())));
                        if (ready) {
                            reply.sendMessage(Text.colorize(msg().get("race.status.track-ready")));
                        } else {
                            reply.sendMessage(Text.colorize(msg().get("race.track-not-ready", "requirements", formatTrackRequirements(missing))));
                        }
                        return true;
                    }
                    case "voteopen" -> {
                        if (!canOpenMapVote(sender)) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        int endIndex = args.length;
                        long seconds = 30L;
                        if (args.length >= 3) {
                            String maybeSeconds = args[args.length - 1];
                            if (maybeSeconds.matches("\\d+")) {
                                Long parsed = es.jaie55.boatracing.util.SafeParse.longInRange(maybeSeconds, 10L, 86_400L);
                                if (parsed == null) {
                                    reply.sendMessage(Text.colorize(prefix + msg().get("race.usage.voteopen", "label", label)));
                                    return true;
                                }
                                seconds = parsed;
                                endIndex = args.length - 1;
                            }
                        }

                        java.util.LinkedHashSet<String> options = new java.util.LinkedHashSet<>();
                        boolean useAllTracks = (args.length == 2) || (endIndex <= 2);
                        for (int i = 2; i < endIndex; i++) {
                            String raw = args[i];
                            if (raw.equalsIgnoreCase("all") || raw.equals("*")) {
                                useAllTracks = true;
                                continue;
                            }
                            String opt = resolveTrackSessionKey(raw);
                            if (trackExistsForRace(opt)) options.add(opt);
                        }

                        if (useAllTracks && trackLibrary != null) {
                            for (String trackName : trackLibrary.list()) {
                                String opt = normalizeTrackKey(trackName);
                                if (trackExistsForRace(opt)) options.add(opt);
                            }
                        }

                        startMapVote(sender, options, seconds, label);
                        return true;
                    }
                    case "vote" -> {
                        if (!requireCommandPlayer(sender, p)) return true;
                        if (args.length < 3) {
                            if (!isMapVoteOpen()) {
                                reply.sendMessage(Text.colorize(prefix + msg().get("race.vote.no-active")));
                                return true;
                            }
                            if (voteGUI != null) {
                                voteGUI.openPlayerVote(p);
                            } else {
                                reply.sendMessage(Text.colorize(prefix + msg().get("race.usage.vote", "label", label)));
                            }
                            return true;
                        }
                        submitMapVote(p, args[2]);
                        return true;
                    }
                    case "votestatus" -> {
                        sendMapVoteStatus(sender);
                        return true;
                    }
                    case "voteclose" -> {
                        if (!(sender.hasPermission("boatracing.race.admin") || sender.hasPermission("boatracing.setup"))) {
                            sender.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                            return true;
                        }
                        closeMapVoteFromAdmin(sender);
                        return true;
                    }
                    case "voteui" -> {
                        if (!requireCommandPlayer(sender, p)) return true;
                        if (!isMapVoteOpen()) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.vote.no-active")));
                            return true;
                        }
                        if (voteGUI != null) voteGUI.openPlayerVote(p);
                        return true;
                    }
                    default -> { reply.sendMessage(Text.colorize(prefix + msg().get("race.unknown-subcommand", "label", label))); return true; }
                }
            }
            // /boatracing setup
            if (args[0].equalsIgnoreCase("setup")) {
                if (!sender.hasPermission("boatracing.setup")) {
                    sender.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                    if (sender == p) playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                    return true;
                }
                if (args.length == 1 || args[1].equalsIgnoreCase("help")) {
                    reply.sendMessage(Text.colorize(prefix + msg().get("setup.usage.main")));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-select", "label", label)));
        reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-saveas", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-addstart", "label", label)));
        reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-addstarts", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-clearstarts", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-removestart", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-setfinish", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-clearfinish", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-setpit", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-clearpit", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-addcheckpoint", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-addalt", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-clearalt", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-addlight", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-removelight", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-clearlights", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-setlaps", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-setpitstops", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-setcosmetics", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-setlobby", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-setpos", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-clearpos", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-clearcheckpoints", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-show", "label", label)));
        reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-undo", "label", label)));
        reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-redo", "label", label)));
        reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-copy", "label", label)));
        reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-paste", "label", label)));
        reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-validate", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-selinfo", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-wand", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-gates", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-undo", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-redo", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-copy", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-paste", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-autotrace", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("setup.usage.cmd-wizard", "label", label)));
                    if (extensionManager != null) {
                        for (String line : extensionManager.setupCommandHelp(sender, label)) {
                            reply.sendMessage(Text.colorize(line));
                        }
                    }
                    return true;
                }
                String sub = args[1].toLowerCase();
                boolean readOnlySetup = sub.equals("show") || sub.equals("selinfo") || sub.equals("validate")
                        || sub.equals("copy") || sub.equals("select") || sub.equals("saveas");
                if (!readOnlySetup && isSharedTrackConfigBusy()) {
                    reply.sendMessage(Text.colorize(prefix + msg().get("race.already-running")));
                    playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                    return true;
                }
                if (extensionManager != null && extensionManager.isSetupCommandName(sub)) {
                    extensionManager.handleSetupCommand(sender, label, args);
                    return true;
                }
                switch (sub) {
                    case "saveas" -> {
                        if (args.length < 3) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.usage.cmd-saveas", "label", label)));
                            return true;
                        }
                        String requestedName = String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length));
                        String cleanName = trackLibrary == null ? "" : trackLibrary.normalizeName(requestedName);
                        if (cleanName == null || cleanName.isBlank()) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.usage.cmd-saveas", "label", label)));
                            return true;
                        }
                        if (trackLibrary.exists(cleanName)) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.error.saveas-exists", "track", cleanName)));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        if (!trackLibrary.saveAs(cleanName)) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("race.already-running")));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        reply.sendMessage(Text.colorize(prefix + msg().get("setup.saved-as", "track", trackLibrary.getCurrent())));
                        playCommandSound(p, org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.9f, 1.2f);
                        if (setupWizard != null) setupWizard.afterAction(p);
                        return true;
                    }
                    case "select" -> {
                        if (args.length < 3) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.usage.cmd-select", "label", label)));
                            return true;
                        }
                        String requestedTrack = String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length));
                        if (trackLibrary == null || !trackLibrary.exists(requestedTrack)) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.error.select", "track", requestedTrack)));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        if (!trackLibrary.select(requestedTrack)) {
                            String key = trackLibrary.getCurrent();
                            boolean busy = (key != null && isTrackSessionBusy(key)) || isTrackSessionBusy(requestedTrack);
                            reply.sendMessage(Text.colorize(prefix + msg().get(busy ? "race.already-running" : "setup.error.select",
                                    "track", requestedTrack)));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        reply.sendMessage(Text.colorize(prefix + msg().get("setup.track-selected", "track", trackLibrary.getCurrent())));
                        playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.2f);
                        if (setupWizard != null) setupWizard.afterAction(p);
                        return true;
                    }
                    case "wand" -> {
                        es.jaie55.boatracing.track.SelectionManager.giveWand(p);
                        reply.sendMessage(Text.colorize(prefix + msg().get("setup.wand-ready")));
                        playCommandSound(p, org.bukkit.Sound.ENTITY_ITEM_PICKUP, 0.9f, 1.2f);
                        return true;
                    }
                    case "gates" -> {
                        if (args.length >= 3 && args[2].equalsIgnoreCase("off")) {
                            gateToolManager.removeTools(p);
                        } else {
                            gateToolManager.giveTools(p);
                        }
                        if (setupWizard != null) setupWizard.afterAction(p);
                        return true;
                    }
                    case "undo" -> {
                        undoSetup(p);
                        if (setupWizard != null) setupWizard.afterAction(p);
                        return true;
                    }
                    case "redo" -> {
                        redoSetup(p);
                        if (setupWizard != null) setupWizard.afterAction(p);
                        return true;
                    }
                    case "copy" -> {
                        copySetup(p);
                        return true;
                    }
                    case "paste" -> {
                        pasteSetup(p, args);
                        if (setupWizard != null) setupWizard.afterAction(p);
                        return true;
                    }
                    case "wizard" -> {
                        // Guided setup assistant with simple sub-actions
                        if (args.length >= 3) {
                            String action = args[2].toLowerCase();
                            switch (action) {
                                case "finish" -> setupWizard.finish(p);
                                case "back" -> setupWizard.back(p);
                                case "status" -> setupWizard.status(p);
                                case "cancel" -> setupWizard.cancel(p);
                                case "skip" -> setupWizard.skip(p); // only works on optional steps
                                case "next" -> setupWizard.next(p);
                                default -> setupWizard.start(p);
                            }
                        } else if (setupWizard.isActive(p)) {
                            setupWizard.status(p);
                        } else {
                            setupWizard.start(p);
                        }
                        return true;
                    }
                    case "addstart" -> {
                        org.bukkit.Location loc = p.getLocation();
                        double minSpacing = Math.max(0.5, getConfig().getDouble("setup.min-start-spacing", 3.0));
                        double nearest = nearestStartDistance(loc, trackConfig);
                        trackConfig.addStart(loc);
                        reply.sendMessage(Text.colorize(prefix + msg().get("setup.start-added", "x", loc.getBlockX(), "y", loc.getBlockY(), "z", loc.getBlockZ(), "world", loc.getWorld().getName())));
                        if (nearest < minSpacing) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.start-too-close",
                                    "distance", String.format(java.util.Locale.ROOT, "%.1f", nearest),
                                    "min", String.format(java.util.Locale.ROOT, "%.1f", minSpacing))));
                        }
                        reply.sendMessage(Text.colorize(msg().get("setup.start-added-tip")));
                        playCommandSound(p, org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                        if (setupWizard != null) setupWizard.afterAction(p);
                    }
                    case "addstarts" -> {
                        int count = 5;
                        if (args.length >= 3) {
                            Integer parsedCount = es.jaie55.boatracing.util.SafeParse.intInRange(args[2], 1, 50);
                            if (parsedCount == null) {
                                reply.sendMessage(Text.colorize(prefix + msg().get("setup.usage.cmd-addstarts", "label", label)));
                                return true;
                            }
                            count = parsedCount;
                        }
                        double spacing;
                        if (args.length >= 4) {
                            Double parsedSpacing = es.jaie55.boatracing.util.SafeParse.finiteDoubleInRange(args[3], 0.5, 16.0);
                            if (parsedSpacing == null) {
                                reply.sendMessage(Text.colorize(prefix + msg().get("setup.usage.cmd-addstarts", "label", label)));
                                return true;
                            }
                            spacing = parsedSpacing;
                        } else {
                            spacing = es.jaie55.boatracing.util.SafeParse.clampFinite(
                                    getConfig().getDouble("setup.min-start-spacing", 3.0), 0.5, 16.0, 3.0);
                        }
                        org.bukkit.Location base = p.getLocation().clone();
                        org.bukkit.util.Vector forward = base.getDirection().setY(0);
                        if (forward.lengthSquared() < 0.0001) forward = new org.bukkit.util.Vector(0, 0, 1);
                        forward.normalize();
                        org.bukkit.util.Vector right = new org.bukkit.util.Vector(-forward.getZ(), 0, forward.getX());
                        double offset = -((count - 1) * spacing) / 2.0;
                        for (int i = 0; i < count; i++) {
                            org.bukkit.Location slot = base.clone().add(right.clone().multiply(offset + i * spacing));
                            slot.setYaw(base.getYaw());
                            slot.setPitch(0f);
                            trackConfig.addStart(slot);
                        }
                        reply.sendMessage(Text.colorize(prefix + msg().get("setup.starts-grid-added",
                                "count", count, "spacing", String.format(java.util.Locale.ROOT, "%.1f", spacing))));
                        playCommandSound(p, org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                        if (setupWizard != null) setupWizard.afterAction(p);
                    }
                    case "clearstarts" -> {
                        trackConfig.clearStarts();
                        reply.sendMessage(Text.colorize(prefix + msg().get("setup.starts-cleared")));
                        playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.1f);
                        if (setupWizard != null) setupWizard.afterAction(p);
                    }
                    case "removestart" -> {
                        Integer parsedStart = args.length >= 3
                                ? es.jaie55.boatracing.util.SafeParse.intInRange(args[2], 1, Integer.MAX_VALUE) : null;
                        if (parsedStart == null) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.error.removestart", "label", label)));
                            return true;
                        }
                        int oneBased = parsedStart;
                        int maxStarts = trackConfig.getStarts().size();
                        if (oneBased < 1 || oneBased > maxStarts) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.removestart-invalid", "max", maxStarts)));
                            return true;
                        }
                        TrackConfig.StartSlot removed = trackConfig.getStarts().get(oneBased - 1);
                        if (!trackConfig.removeStartAt(oneBased - 1)) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.removestart-invalid", "max", maxStarts)));
                            return true;
                        }
                        reply.sendMessage(Text.colorize(prefix + msg().get(
                                "setup.start-removed",
                                "slot", oneBased,
                                "x", (int) Math.floor(removed.x),
                                "y", (int) Math.floor(removed.y),
                                "z", (int) Math.floor(removed.z),
                                "world", removed.world
                        )));
                        playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.1f);
                        if (setupWizard != null) setupWizard.afterAction(p);
                        return true;
                    }
                    case "setfinish" -> {
                        var sel = SelectionUtils.getSelectionDetailed(p);
                        if (sel == null) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.no-selection")));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                            Region r = new Region(sel.worldName, sel.box);
                            pushSetupHistory();
                            trackConfig.setFinish(r);
                        reply.sendMessage(Text.colorize(prefix + msg().get("setup.finish-set", "box", fmtBox(sel.box))));
                        playCommandSound(p, org.bukkit.Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.3f);
                        if (setupWizard != null) setupWizard.afterAction(p);
                    }
                        case "clearfinish" -> {
                            pushSetupHistory();
                            trackConfig.setFinish(null);
                        reply.sendMessage(Text.colorize(prefix + msg().get("setup.finish-cleared")));
                        playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.1f);
                        if (setupWizard != null) setupWizard.afterAction(p);
                        return true;
                    }
                    case "setpit" -> {
                        var sel = SelectionUtils.getSelectionDetailed(p);
                        if (sel == null) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.no-selection")));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        Region r = new Region(sel.worldName, sel.box);
                        if (args.length >= 3) {
                            // Join the rest of tokens to support names with spaces; allow quoted names
                            String raw = String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)).trim();
                            String teamName = raw;
                            if ((teamName.startsWith("\"") && teamName.endsWith("\"")) || (teamName.startsWith("'") && teamName.endsWith("'"))) {
                                teamName = teamName.substring(1, teamName.length()-1);
                            }
                            var ot = teamManager.findByName(teamName);
                            if (ot.isEmpty()) { reply.sendMessage(Text.colorize(prefix + msg().get("setup.team-not-found"))); return true; }
                            trackConfig.setTeamPit(ot.get().getId(), r);
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.pit-set-team", "team", ot.get().getName(), "box", fmtBox(sel.box))));
                        } else {
                            trackConfig.setPitlane(r);
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.pit-set-default", "box", fmtBox(sel.box))));
                        }
                        playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.2f);
                        if (setupWizard != null) setupWizard.afterAction(p);
                        return true;
                    }
                    case "clearpit" -> {
                        trackConfig.setPitlane(null);
                        reply.sendMessage(Text.colorize(prefix + msg().get("setup.pit-cleared")));
                        playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.1f);
                        if (setupWizard != null) setupWizard.afterAction(p);
                        return true;
                    }
                    case "addcheckpoint" -> {
                        var sel = SelectionUtils.getSelectionDetailed(p);
                        if (sel == null) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.no-selection")));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                            Region r = new Region(sel.worldName, sel.box);
                            pushSetupHistory();
                            trackConfig.addCheckpoint(r);
                        reply.sendMessage(Text.colorize(prefix + msg().get("setup.checkpoint-added", "num", trackConfig.getCheckpoints().size(), "box", fmtBox(sel.box))));
                        reply.sendMessage(Text.colorize(msg().get("setup.checkpoint-added-tip")));
                        playCommandSound(p, org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                        if (setupWizard != null) setupWizard.afterAction(p);
                    }
                    case "autotrace" -> {
                        if (args.length < 3) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.autotrace.usage", "label", label)));
                            return true;
                        }
                        String atAction = args[2].toLowerCase();
                        switch (atAction) {
                            case "help" -> autoTraceManager.sendHelp(p);
                            case "start" -> autoTraceManager.start(p);
                            case "stop" -> autoTraceManager.stop(p);
                            case "preview" -> autoTraceManager.togglePreview(p);
                            case "accept" -> autoTraceManager.accept(p);
                            case "cancel" -> autoTraceManager.cancel(p, true);
                            case "status" -> autoTraceManager.status(p);
                            case "delete" -> {
                                if (args.length >= 4 && args[3].equalsIgnoreCase("selected")) {
                                    autoTraceManager.deleteSelected(p);
                                    return true;
                                }
                                Integer gateIndex = args.length >= 4
                                        ? es.jaie55.boatracing.util.SafeParse.intInRange(args[3], 1, Integer.MAX_VALUE) : null;
                                if (gateIndex == null) {
                                    reply.sendMessage(Text.colorize(prefix + msg().get("setup.autotrace.delete-usage", "label", label)));
                                    return true;
                                }
                                autoTraceManager.deleteGate(p, gateIndex);
                            }
                            case "resize" -> {
                                if (args.length >= 4 && args[3].equalsIgnoreCase("selected")) {
                                    if (args.length < 6) {
                                        reply.sendMessage(Text.colorize(prefix + msg().get("setup.autotrace.resize-usage", "label", label)));
                                        return true;
                                    }
                                    Double width = es.jaie55.boatracing.util.SafeParse.finiteDoubleInRange(args[4], 0.2, 64.0);
                                    Double height = es.jaie55.boatracing.util.SafeParse.finiteDoubleInRange(args[5], 0.2, 64.0);
                                    if (width == null || height == null) {
                                        reply.sendMessage(Text.colorize(prefix + msg().get("setup.autotrace.resize-usage", "label", label)));
                                        return true;
                                    }
                                    autoTraceManager.resizeSelected(p, width / 2.0, height / 2.0);
                                    return true;
                                }
                                Integer gateIndex = args.length >= 6
                                        ? es.jaie55.boatracing.util.SafeParse.intInRange(args[3], 1, Integer.MAX_VALUE) : null;
                                Double width = args.length >= 6
                                        ? es.jaie55.boatracing.util.SafeParse.finiteDoubleInRange(args[4], 0.2, 64.0) : null;
                                Double height = args.length >= 6
                                        ? es.jaie55.boatracing.util.SafeParse.finiteDoubleInRange(args[5], 0.2, 64.0) : null;
                                if (gateIndex == null || width == null || height == null) {
                                    reply.sendMessage(Text.colorize(prefix + msg().get("setup.autotrace.resize-usage", "label", label)));
                                    return true;
                                }
                                autoTraceManager.resizeGate(p, gateIndex, width / 2.0, height / 2.0);
                            }
                            default -> reply.sendMessage(Text.colorize(prefix + msg().get("setup.autotrace.usage", "label", label)));
                        }
                        return true;
                    }
                    case "addalt" -> {
                        Integer altNumber = args.length >= 3
                                ? es.jaie55.boatracing.util.SafeParse.intInRange(args[2], 1, Integer.MAX_VALUE) : null;
                        if (altNumber == null) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.error.addalt", "label", label)));
                            return true;
                        }
                        var altSel = SelectionUtils.getSelectionDetailed(p);
                        if (altSel == null) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.no-selection")));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        int altIndex = altNumber - 1;
                            Region altRegion = new Region(altSel.worldName, altSel.box);
                            pushSetupHistory();
                            if (!trackConfig.addAlternate(altIndex, altRegion)) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.alternate-invalid", "max", trackConfig.getCheckpoints().size())));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        reply.sendMessage(Text.colorize(prefix + msg().get("setup.alternate-added", "num", args[2], "box", fmtBox(altSel.box))));
                        playCommandSound(p, org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                        if (setupWizard != null) setupWizard.afterAction(p);
                    }
                    case "clearalt" -> {
                        Integer altNumber = args.length >= 3
                                ? es.jaie55.boatracing.util.SafeParse.intInRange(args[2], 1, Integer.MAX_VALUE) : null;
                        if (altNumber == null) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.error.clearalt", "label", label)));
                            return true;
                        }
                            int altIndex = altNumber - 1;
                            pushSetupHistory();
                            if (!trackConfig.clearAlternates(altIndex)) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.alternate-none")));
                        } else {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.alternate-cleared", "num", args[2])));
                            playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.1f);
                        }
                    }
                    case "addlight" -> {
                        org.bukkit.block.Block target = p.getTargetBlockExact(6);
                        if (target == null) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.light-look-cmd")));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        boolean ok = trackConfig.addLight(target);
                        if (!ok) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.light-fail")));
                            playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            return true;
                        }
                        reply.sendMessage(Text.colorize(prefix + msg().get("setup.light-added", "x", target.getX(), "y", target.getY(), "z", target.getZ())));
                        playCommandSound(p, org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                        if (setupWizard != null) setupWizard.afterAction(p);
                    }
                    case "removelight" -> {
                        Integer lightNumber = args.length >= 3
                                ? es.jaie55.boatracing.util.SafeParse.intInRange(args[2], 1, Integer.MAX_VALUE) : null;
                        if (lightNumber == null) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.error.removelight", "label", label)));
                            return true;
                        }
                        int oneBased = lightNumber;
                        int maxLights = trackConfig.getLights().size();
                        if (oneBased < 1 || oneBased > maxLights) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.removelight-invalid", "max", maxLights)));
                            return true;
                        }
                        TrackConfig.LightPos removed = trackConfig.getLights().get(oneBased - 1);
                        if (!trackConfig.removeLightAt(oneBased - 1)) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.removelight-invalid", "max", maxLights)));
                            return true;
                        }
                        reply.sendMessage(Text.colorize(prefix + msg().get(
                                "setup.light-removed",
                                "slot", oneBased,
                                "x", removed.x,
                                "y", removed.y,
                                "z", removed.z,
                                "world", removed.world
                        )));
                        playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.1f);
                        if (setupWizard != null) setupWizard.afterAction(p);
                        return true;
                    }
                    case "clearlights" -> {
                        trackConfig.clearLights();
                        reply.sendMessage(Text.colorize(prefix + msg().get("setup.lights-cleared")));
                        playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.1f);
                        if (setupWizard != null) setupWizard.afterAction(p);
                    }
                    case "setlaps" -> {
                        Integer parsedLaps = args.length >= 3
                                ? es.jaie55.boatracing.util.SafeParse.intInRange(args[2], 1, 1000) : null;
                        if (parsedLaps == null) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.error.setlaps", "label", label)));
                            return true;
                        }
                        int laps = parsedLaps;
                        String tlName = trackLibrary != null ? trackLibrary.getCurrent() : null;
                        raceManager.setTotalLaps(laps);
                        trackConfig.setRacingOverride("laps", laps);
                        if (tlName != null && !tlName.isBlank()) {
                            RaceManager activeSession = findRaceSessionByKey(normalizeTrackKey(tlName));
                            if (activeSession != null) {
                                activeSession.loadSettings();
                                activeSession.setTotalLaps(laps);
                            }
                        }
                        reply.sendMessage(Text.colorize(prefix + msg().get("setup.laps-set", "laps", laps, "track_info", (tlName != null ? msg().get("setup.track-info", "track", tlName) : ""))));
                        playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.2f);
                        if (setupWizard != null) setupWizard.afterAction(p);
                        return true;
                    }
                    case "setpitstops" -> {
                        Integer parsedPitstops = args.length >= 3
                                ? es.jaie55.boatracing.util.SafeParse.intInRange(args[2], 0, 100) : null;
                        if (parsedPitstops == null) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.error.setpitstops", "label", label)));
                            return true;
                        }
                        int req = parsedPitstops;
                        String tlNamePit = trackLibrary != null ? trackLibrary.getCurrent() : null;
                        if (tlNamePit == null || tlNamePit.isBlank()) {
                            raceManager.setMandatoryPitstops(req);
                        } else {
                            RaceManager activeSession = findRaceSessionByKey(normalizeTrackKey(tlNamePit));
                            if (activeSession != null) activeSession.setMandatoryPitstops(req);
                        }
                        trackConfig.setRacingOverride("mandatory-pitstops", req);
                        reply.sendMessage(Text.colorize(prefix + msg().get("setup.pitstops-set", "count", req, "track_info", (tlNamePit != null ? msg().get("setup.track-info", "track", tlNamePit) : ""))));
                        playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.2f);
                        if (setupWizard != null) setupWizard.afterAction(p);
                        return true;
                    }
                    case "setregtime" -> {
                        Long parsedSecs = args.length >= 3
                                ? es.jaie55.boatracing.util.SafeParse.longInRange(args[2], 1L, 86_400L) : null;
                        if (parsedSecs == null) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.error.setregtime", "label", label)));
                            return true;
                        }
                        long secs = parsedSecs;
                        trackConfig.setRacingOverride("registration-seconds", secs);
                        raceManager.loadSettings();
                        String tlNameRt = trackLibrary != null ? trackLibrary.getCurrent() : null;
                        if (tlNameRt != null && !tlNameRt.isBlank()) {
                            RaceManager activeSession = findRaceSessionByKey(normalizeTrackKey(tlNameRt));
                            if (activeSession != null) activeSession.loadSettings();
                        }
                        reply.sendMessage(Text.colorize(prefix + msg().get("setup.regtime-set", "seconds", secs, "track_info", (tlNameRt != null ? msg().get("setup.track-info", "track", tlNameRt) : ""))));
                        playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.2f);
                        if (setupWizard != null) setupWizard.afterAction(p);
                        return true;
                    }
                    case "setcosmetics" -> {
                        if (args.length < 3 || !(args[2].equalsIgnoreCase("true") || args[2].equalsIgnoreCase("false"))) {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.error.setcosmetics", "label", label)));
                            return true;
                        }
                        boolean enabled = Boolean.parseBoolean(args[2]);
                        trackConfig.setRacingOverride("cosmetics-enabled", enabled);
                        raceManager.loadSettings();
                        String tlNameCos = trackLibrary != null ? trackLibrary.getCurrent() : null;
                        if (tlNameCos != null && !tlNameCos.isBlank()) {
                            RaceManager activeSession = findRaceSessionByKey(normalizeTrackKey(tlNameCos));
                            if (activeSession != null) activeSession.loadSettings();
                        }
                        reply.sendMessage(Text.colorize(prefix + msg().get("setup.cosmetics-set",
                                "state", msg().get(enabled ? "setup.status-yes" : "setup.status-no"),
                                "track_info", (tlNameCos != null ? msg().get("setup.track-info", "track", tlNameCos) : ""))));
                        playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.2f);
                        if (setupWizard != null) setupWizard.afterAction(p);
                        return true;
                    }
                    case "setlobby" -> {
                        org.bukkit.Location loc = p.getLocation();
                        String worldName = (loc.getWorld() != null ? loc.getWorld().getName() : "world");
                        FileConfiguration cfg = getConfig();
                        cfg.set("racing.lobby.enabled", true);
                        cfg.set("racing.lobby.world", worldName);
                        cfg.set("racing.lobby.x", loc.getX());
                        cfg.set("racing.lobby.y", loc.getY());
                        cfg.set("racing.lobby.z", loc.getZ());
                        cfg.set("racing.lobby.yaw", loc.getYaw());
                        cfg.set("racing.lobby.pitch", loc.getPitch());
                        saveConfig();
                        raceManager.loadSettings();
                        reply.sendMessage(Text.colorize(prefix + msg().get(
                                "setup.lobby-set",
                                "x", loc.getBlockX(),
                                "y", loc.getBlockY(),
                                "z", loc.getBlockZ(),
                                "world", worldName
                        )));
                        playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.2f);
                        if (setupWizard != null) setupWizard.afterAction(p);
                        return true;
                    }
                    case "clearlobby" -> {
                        FileConfiguration cfg = getConfig();
                        cfg.set("racing.lobby.enabled", false);
                        saveConfig();
                        raceManager.loadSettings();
                        reply.sendMessage(Text.colorize(prefix + msg().get("setup.lobby-cleared")));
                        playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.1f);
                        if (setupWizard != null) setupWizard.afterAction(p);
                        return true;
                    }
                    case "setpos" -> {
                        if (args.length < 4) { reply.sendMessage(Text.colorize(prefix + msg().get("setup.error.setpos", "label", label))); return true; }
                        org.bukkit.OfflinePlayer off = resolveOffline(args[2]);
                        if (off == null || off.getUniqueId() == null) { reply.sendMessage(Text.colorize(prefix + msg().get("setup.player-not-found"))); return true; }
                        String slotArg = args[3];
                        if (slotArg.equalsIgnoreCase("auto")) {
                            trackConfig.clearCustomStartSlot(off.getUniqueId());
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.setpos-removed", "player", displayName(off))));
                        } else if (slotArg.matches("\\d+")) {
                            Integer parsedSlot = es.jaie55.boatracing.util.SafeParse.intInRange(slotArg, 1, Integer.MAX_VALUE);
                            if (parsedSlot == null || parsedSlot > trackConfig.getStarts().size()) {
                                reply.sendMessage(Text.colorize(prefix + msg().get("setup.setpos-invalid", "max", trackConfig.getStarts().size())));
                                return true;
                            }
                            int oneBased = parsedSlot;
                            trackConfig.setCustomStartSlot(off.getUniqueId(), oneBased - 1);
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.setpos-set", "player", displayName(off), "slot", oneBased)));
                        } else {
                            reply.sendMessage(Text.colorize(prefix + msg().get("setup.error.setpos", "label", label)));
                        }
                        return true;
                    }
                    case "clearpos" -> {
                        if (args.length < 3) { reply.sendMessage(Text.colorize(prefix + msg().get("setup.error.clearpos", "label", label))); return true; }
                        org.bukkit.OfflinePlayer off = resolveOffline(args[2]);
                        if (off == null || off.getUniqueId() == null) { reply.sendMessage(Text.colorize(prefix + msg().get("setup.player-not-found"))); return true; }
                        trackConfig.clearCustomStartSlot(off.getUniqueId());
                        reply.sendMessage(Text.colorize(prefix + msg().get("setup.setpos-removed", "player", displayName(off))));
                        return true;
                    }
                        case "clearcheckpoints" -> {
                            pushSetupHistory();
                            trackConfig.clearCheckpoints();
                        reply.sendMessage(Text.colorize(prefix + msg().get("setup.checkpoints-cleared")));
                        playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.1f);
                        if (setupWizard != null) setupWizard.afterAction(p);
                    }
                    case "show" -> {
                        int starts = trackConfig.getStarts().size();
                        int lights = trackConfig.getLights().size();
                        int cps = trackConfig.getCheckpoints().size();
                        boolean hasFinish = trackConfig.getFinish() != null;
                        boolean hasPit = trackConfig.getPitlane() != null;
                        int teamPitCount = trackConfig.getTeamPits().size();
                        int customStarts = trackConfig.getCustomStartSlots().size();
                        reply.sendMessage(Text.colorize(prefix + msg().get("setup.show.header")));
                        String tname = (getTrackLibrary() != null && getTrackLibrary().getCurrent() != null) ? getTrackLibrary().getCurrent() : msg().get("general.unsaved");
                        reply.sendMessage(Text.colorize(msg().get("setup.show.track", "track", tname)));
                        String currentTrack = getSelectedTrackName();
                        if (currentTrack == null || currentTrack.isBlank() || "unsaved".equalsIgnoreCase(currentTrack)) {
                            reply.sendMessage(Text.colorize(msg().get("setup.show.unsaved-hint")));
                        }
                        reply.sendMessage(Text.colorize(msg().get("setup.show.starts", "count", starts)));
                        reply.sendMessage(Text.colorize(msg().get("setup.show.lights", "count", lights)));
                        reply.sendMessage(Text.colorize(msg().get("setup.show.finish", "status", msg().get(hasFinish ? "setup.status-yes" : "setup.status-no"))));
                        reply.sendMessage(Text.colorize(msg().get("setup.show.pit-default", "status", msg().get(hasPit ? "setup.status-yes" : "setup.status-no"))));
                        reply.sendMessage(Text.colorize(msg().get("setup.show.pit-teams", "info", (teamPitCount > 0 ? msg().get("setup.show.info-configured", "count", teamPitCount) : msg().get("general.none")))));
                        reply.sendMessage(Text.colorize(msg().get("setup.show.custom-starts", "info", (customStarts > 0 ? msg().get("setup.show.info-players", "count", customStarts) : msg().get("general.none")))));
                        reply.sendMessage(Text.colorize(msg().get("setup.show.checkpoints", "count", cps)));
                        reply.sendMessage(Text.colorize(msg().get("setup.show.pitstops", "count", raceManager.getMandatoryPitstops())));
                        reply.sendMessage(Text.colorize(msg().get("setup.show.laps", "count", raceManager.getTotalLaps())));
                        reply.sendMessage(Text.colorize(msg().get("setup.show.regtime", "seconds", raceManager.getRegistrationSeconds())));
                        // Show per-track racing overrides if any. These keys are already shown above
                        // with their localized labels, so do not repeat them as raw config keys.
                        java.util.Map<String, Object> overrides = trackConfig.getRacingOverrides();
                        java.util.List<java.util.Map.Entry<String, Object>> shownOverrides = new java.util.ArrayList<>();
                        for (java.util.Map.Entry<String, Object> oe : overrides.entrySet()) {
                            String key = oe.getKey();
                            if ("laps".equals(key) || "registration-seconds".equals(key) || "mandatory-pitstops".equals(key)) continue;
                            shownOverrides.add(oe);
                        }
                        if (!shownOverrides.isEmpty()) {
                            reply.sendMessage(Text.colorize(msg().get("setup.show.overrides-header")));
                            for (java.util.Map.Entry<String, Object> oe : shownOverrides) {
                                reply.sendMessage(Text.colorize(msg().get("setup.show.override-entry", "key", oe.getKey(), "value", oe.getValue())));
                            }
                        }
                        reply.sendMessage(quickActionsLine(label));
                    }
                    case "validate" -> validateTrack(p);
                    case "selinfo" -> {
                        java.util.List<String> dump = SelectionUtils.debugSelection(p);
                        reply.sendMessage(Text.colorize(prefix + msg().get("setup.selection-info")));
                        for (String line : dump) reply.sendMessage(Text.colorize(msg().get("setup.show.selection-entry", "line", line)));
                    }
                    default -> reply.sendMessage(Text.colorize(prefix + msg().get("setup.error.unknown-subcommand", "label", label)));
                }
                return true;
            }
            // /boatracing admin
            if (args[0].equalsIgnoreCase("admin")) {
                boolean isLanguageSubcommand = args.length >= 2 && args[1].equalsIgnoreCase("language");
                boolean canUseAdmin = sender.hasPermission("boatracing.admin");
                boolean canManageLanguage = sender.hasPermission("boatracing.admin.language");
                if (!canUseAdmin && !(isLanguageSubcommand && canManageLanguage)) {
                    sender.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                    return true;
                }
                if (args.length == 1) {
                    if (!canUseAdmin) {
                        sender.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                        return true;
                    }
                    if (p == null) {
                        reply.sendMessage(Text.colorize(prefix + msg().get("admin.usage.admin-help", "label", label)));
                        return true;
                    }
                    // Open Admin GUI by default
                    adminGUI.openMain(p);
                    return true;
                }
                if (args[1].equalsIgnoreCase("language")) {
                    if (!(canUseAdmin || canManageLanguage)) {
                        sender.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                        return true;
                    }

                    String currentLang = resolveCanonicalLanguageCode(getConfig().getString("language", "en"));
                    java.util.Set<String> availableLanguages = getAvailableLanguageCodes();

                    if (args.length < 3) {
                        reply.sendMessage(Text.colorize(prefix + msg().get("admin.usage.language", "label", label)));
                        reply.sendMessage(Text.colorize(prefix + msg().get("admin.language-current", "lang", currentLang)));
                        reply.sendMessage(Text.colorize(prefix + msg().get("admin.language-available", "langs", String.join(", ", availableLanguages))));
                        return true;
                    }

                    String requestedRaw = normalizeLanguageCode(args[2]);
                    if (!isValidLanguageCode(requestedRaw)) {
                        reply.sendMessage(Text.colorize(prefix + msg().get("admin.language-invalid-code", "code", requestedRaw)));
                        reply.sendMessage(Text.colorize(prefix + msg().get("admin.usage.language", "label", label)));
                        return true;
                    }

                    String requestedLang = resolveCanonicalLanguageCode(requestedRaw);
                    if (!hasLanguageBundle(requestedLang)) {
                        reply.sendMessage(Text.colorize(prefix + msg().get("admin.language-not-found", "code", requestedRaw)));
                        reply.sendMessage(Text.colorize(prefix + msg().get("admin.language-available", "langs", String.join(", ", availableLanguages))));
                        return true;
                    }

                    if (requestedLang.equalsIgnoreCase(currentLang)) {
                        reply.sendMessage(Text.colorize(prefix + msg().get("admin.language-already-set", "lang", requestedLang)));
                        return true;
                    }

                    getConfig().set("language", requestedLang);
                    saveConfig();
                    this.messageManager.reload();
                    if (extensionManager != null) extensionManager.reloadMessages();
                    reply.sendMessage(Text.colorize(prefix + msg().get("admin.language-updated", "old", currentLang, "new", requestedLang)));
                    playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.1f);
                    return true;
                }
                if (args[1].equalsIgnoreCase("help")) {
                    if (!canUseAdmin) {
                        reply.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                        return true;
                    }
                    reply.sendMessage(Text.colorize(prefix + msg().get("admin.help.header")));
                    reply.sendMessage(Text.colorize(msg().get("admin.help.team-create", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("admin.help.team-delete", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("admin.help.team-rename", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("admin.help.team-color", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("admin.help.team-add", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("admin.help.team-remove", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("admin.help.player-setteam", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("admin.help.player-setnumber", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("admin.help.player-setboat", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("admin.help.language", "label", label)));
                    reply.sendMessage(Text.colorize(msg().get("admin.help.tracks", "label", label)));
                    return true;
                }
                if (args[1].equalsIgnoreCase("tracks")) {
                    if (!canUseAdmin) {
                        reply.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                        return true;
                    }
                    if (!sender.hasPermission("boatracing.setup")) { sender.sendMessage(Text.colorize(prefix + msg().get("general.no-permission"))); return true; }
                    if (!requireCommandPlayer(sender, p)) return true;
                    tracksGUI.open(p);
                    return true;
                }
                // admin team ...
                if (args[1].equalsIgnoreCase("team")) {
                    if (!canUseAdmin) {
                        reply.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                        return true;
                    }
                    if (args.length < 3) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.usage.team-main", "label", label))); return true; }
                    String op = args[2].toLowerCase();
                    switch (op) {
                        case "create" -> {
                            if (args.length < 4) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.usage.team-create", "label", label))); return true; }
                            String name = args[3];
                            org.bukkit.DyeColor color = org.bukkit.DyeColor.WHITE;
                            if (args.length >= 5) {
                                try { color = org.bukkit.DyeColor.valueOf(args[4].toUpperCase()); } catch (Exception ex) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.invalid-color"))); return true; }
                            }
                            java.util.UUID firstMemberId;
                            if (args.length >= 6) {
                                org.bukkit.OfflinePlayer off = resolveOffline(args[5]);
                                if (off == null || off.getUniqueId() == null) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.player-not-found"))); return true; }
                                firstMemberId = off.getUniqueId();
                            } else if (p != null) {
                                firstMemberId = p.getUniqueId();
                            } else {
                                reply.sendMessage(Text.colorize(prefix + msg().get("admin.usage.team-create", "label", label)));
                                return true;
                            }
                            if (teamManager.findByName(name).isPresent()) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.team-name-exists"))); return true; }
                            teamManager.createTeam(firstMemberId, name, color);
                            reply.sendMessage(Text.colorize(prefix + msg().get("admin.team-created-colored", "name", name, "color", color.name())));
                            return true;
                        }
                        case "delete" -> {
                            if (args.length < 4) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.usage.team-delete", "label", label))); return true; }
                            String name = args[3];
                            var ot = teamManager.findByName(name);
                            if (ot.isEmpty()) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.team-not-found"))); return true; }
                            // Notify members before deletion
                            java.util.List<java.util.UUID> members = new java.util.ArrayList<>(ot.get().getMembers());
                            teamManager.removeTeam(ot.get());
                            reply.sendMessage(Text.colorize(prefix + msg().get("admin.team-deleted")));
                            for (java.util.UUID m : members) {
                                org.bukkit.OfflinePlayer memOp = Bukkit.getOfflinePlayer(m);
                                if (memOp.isOnline() && memOp.getPlayer() != null) {
                                    memOp.getPlayer().sendMessage(Text.colorize(prefix + msg().get("admin.team-deleted-notify")));
                                    memOp.getPlayer().playSound(memOp.getPlayer().getLocation(), org.bukkit.Sound.BLOCK_ANVIL_LAND, 0.6f, 0.9f);
                                }
                            }
                            playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.1f);
                            return true;
                        }
                        case "rename" -> {
                            if (args.length < 5) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.usage.team-rename", "label", label))); return true; }
                            var ot = teamManager.findByName(args[3]);
                            if (ot.isEmpty()) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.team-not-found"))); return true; }
                            String newName = args[4];
                            if (teamManager.findByName(newName).isPresent()) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.team-name-exists"))); return true; }
                            ot.get().setName(newName);
                            teamManager.save();
                            reply.sendMessage(Text.colorize(prefix + msg().get("admin.team-renamed", "name", newName)));
                            for (java.util.UUID m : ot.get().getMembers()) {
                                org.bukkit.OfflinePlayer memOp = Bukkit.getOfflinePlayer(m);
                                if (memOp.isOnline() && memOp.getPlayer() != null) {
                                    memOp.getPlayer().sendMessage(Text.colorize(prefix + msg().get("admin.team-renamed-notify", "name", newName)));
                                    memOp.getPlayer().playSound(memOp.getPlayer().getLocation(), org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                                }
                            }
                            playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.1f);
                            return true;
                        }
                        case "color" -> {
                            if (args.length < 5) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.usage.team-color", "label", label))); return true; }
                            var ot = teamManager.findByName(args[3]);
                            if (ot.isEmpty()) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.team-not-found"))); return true; }
                            org.bukkit.DyeColor color;
                            try { color = org.bukkit.DyeColor.valueOf(args[4].toUpperCase()); } catch (Exception ex) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.invalid-color"))); return true; }
                            ot.get().setColor(color);
                            teamManager.save();
                            reply.sendMessage(Text.colorize(prefix + msg().get("admin.team-color-set", "color", color.name())));
                            for (java.util.UUID m : ot.get().getMembers()) {
                                org.bukkit.OfflinePlayer memOp = Bukkit.getOfflinePlayer(m);
                                if (memOp.isOnline() && memOp.getPlayer() != null) {
                                    memOp.getPlayer().sendMessage(Text.colorize(prefix + msg().get("admin.team-color-changed-notify", "color", color.name())));
                                    memOp.getPlayer().playSound(memOp.getPlayer().getLocation(), org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                                }
                            }
                            playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.1f);
                            return true;
                        }
                        case "add" -> {
                            if (args.length < 5) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.usage.team-add", "label", label))); return true; }
                            var ot = teamManager.findByName(args[3]);
                            if (ot.isEmpty()) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.team-not-found"))); return true; }
                            org.bukkit.OfflinePlayer off = Bukkit.getOfflinePlayer(args[4]);
                            if (off == null || off.getUniqueId() == null) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.player-not-found"))); return true; }
                            // remove from previous team if any
                            teamManager.getTeamByMember(off.getUniqueId()).ifPresent(prev -> { prev.removeMember(off.getUniqueId()); });
                            boolean ok = teamManager.addMember(ot.get(), off.getUniqueId());
                            if (!ok) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.team-full", "max", teamManager.getMaxMembers()))); return true; }
                            teamManager.save();
                            reply.sendMessage(Text.colorize(prefix + msg().get("admin.member-added", "player", off.getName())));
                            if (off.isOnline() && off.getPlayer() != null) {
                                off.getPlayer().sendMessage(Text.colorize(prefix + msg().get("admin.member-added-notify", "team", ot.get().getName())));
                                off.getPlayer().playSound(off.getPlayer().getLocation(), org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                            }
                            playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.1f);
                            return true;
                        }
                        case "remove" -> {
                            if (args.length < 5) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.usage.team-remove", "label", label))); return true; }
                            var ot = teamManager.findByName(args[3]);
                            if (ot.isEmpty()) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.team-not-found"))); return true; }
                            org.bukkit.OfflinePlayer off = Bukkit.getOfflinePlayer(args[4]);
                            if (off == null || off.getUniqueId() == null) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.player-not-found"))); return true; }
                            boolean ok = teamManager.removeMember(ot.get(), off.getUniqueId());
                            if (!ok) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.player-not-member"))); return true; }
                            reply.sendMessage(Text.colorize(prefix + msg().get("admin.player-removed")));
                            teamManager.save();
                            if (off.isOnline() && off.getPlayer() != null) {
                                off.getPlayer().sendMessage(Text.colorize(prefix + msg().get("admin.player-removed-notify", "team", ot.get().getName())));
                                off.getPlayer().playSound(off.getPlayer().getLocation(), org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                            }
                            playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.1f);
                            return true;
                        }
                        default -> { reply.sendMessage(Text.colorize(prefix + msg().get("admin.unknown-team-op"))); return true; }
                    }
                }
                // admin player ...
                if (args[1].equalsIgnoreCase("player")) {
                    if (!canUseAdmin) {
                        reply.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                        return true;
                    }
                    if (args.length < 3) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.usage.player-main", "label", label))); return true; }
                    String op = args[2].toLowerCase();
                    switch (op) {
                        case "setteam" -> {
                            if (args.length < 5) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.usage.player-setteam", "label", label))); return true; }
                            org.bukkit.OfflinePlayer off = resolveOffline(args[3]);
                            if (off == null || off.getUniqueId() == null) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.player-not-found"))); return true; }
                            String teamName = args[4];
                            teamManager.getTeamByMember(off.getUniqueId()).ifPresent(prev -> prev.removeMember(off.getUniqueId()));
                            if (!teamName.equalsIgnoreCase("none")) {
                                var ot = teamManager.findByName(teamName);
                                if (ot.isEmpty()) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.team-not-found"))); return true; }
                                if (!teamManager.addMember(ot.get(), off.getUniqueId())) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.team-full", "max", teamManager.getMaxMembers()))); return true; }
                            }
                            teamManager.save();
                            if (teamName.equalsIgnoreCase("none")) {
                                reply.sendMessage(Text.colorize(prefix + msg().get("admin.player-unset-team")));
                            } else {
                                reply.sendMessage(Text.colorize(prefix + msg().get("admin.player-assigned", "team", teamName)));
                            }
                            if (off.isOnline() && off.getPlayer() != null) {
                                if (teamName.equalsIgnoreCase("none")) {
                                    off.getPlayer().sendMessage(Text.colorize(prefix + msg().get("admin.player-unset-team-notify")));
                                    off.getPlayer().playSound(off.getPlayer().getLocation(), org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                                } else {
                                    off.getPlayer().sendMessage(Text.colorize(prefix + msg().get("admin.player-assigned-notify", "team", teamName)));
                                    off.getPlayer().playSound(off.getPlayer().getLocation(), org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                                }
                            }
                            playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.1f);
                            return true;
                        }
                        case "setnumber" -> {
                            if (args.length < 5) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.usage.player-setnumber", "label", label))); return true; }
                            org.bukkit.OfflinePlayer off = resolveOffline(args[3]);
                            if (off == null || off.getUniqueId() == null) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.player-not-found"))); return true; }
                            Integer parsedNum = es.jaie55.boatracing.util.SafeParse.intInRange(args[4], 1, 99);
                            if (parsedNum == null) {
                                reply.sendMessage(Text.colorize(prefix + msg().get(args[4].matches("[+-]?\\d+")
                                        ? "admin.number-out-of-range" : "admin.invalid-number")));
                                return true;
                            }
                            int num = parsedNum;
                            var ot = teamManager.getTeamByMember(off.getUniqueId());
                            if (ot.isEmpty()) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.player-no-team"))); return true; }
                            // Optional: global uniqueness check could go here
                            ot.get().setRacerNumber(off.getUniqueId(), num);
                            teamManager.save();
                            reply.sendMessage(Text.colorize(prefix + msg().get("admin.racer-number-set", "player", off.getName(), "num", num)));
                            if (off.isOnline() && off.getPlayer() != null) {
                                off.getPlayer().sendMessage(Text.colorize(prefix + msg().get("admin.racer-number-changed-notify", "num", num)));
                                off.getPlayer().playSound(off.getPlayer().getLocation(), org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                            }
                            playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.1f);
                            return true;
                        }
                        case "setboat" -> {
                            if (args.length < 5) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.usage.player-setboat", "label", label))); return true; }
                            org.bukkit.OfflinePlayer off = resolveOffline(args[3]);
                            if (off == null || off.getUniqueId() == null) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.player-not-found"))); return true; }
                            String type = args[4].toUpperCase();
                            // Validate against allowed boats: boats, chest boats, and raft names
                            java.util.Set<String> allowed = new java.util.LinkedHashSet<>();
                            for (org.bukkit.Material m : org.bukkit.Material.values()) {
                                String n = m.name();
                                if (n.endsWith("_BOAT") || n.endsWith("_CHEST_BOAT")) allowed.add(n);
                            }
                            // Also accept RAFT/CHEST_RAFT tokens even if not present as Materials
                            allowed.add("RAFT");
                            allowed.add("CHEST_RAFT");
                            if (!allowed.contains(type)) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.invalid-boat"))); return true; }
                            var ot = teamManager.getTeamByMember(off.getUniqueId());
                            if (ot.isEmpty()) { reply.sendMessage(Text.colorize(prefix + msg().get("admin.player-no-team"))); return true; }
                            ot.get().setBoatType(off.getUniqueId(), type);
                            teamManager.save();
                            reply.sendMessage(Text.colorize(prefix + msg().get("admin.boat-changed", "boat", type)));
                            if (off.isOnline() && off.getPlayer() != null) {
                                off.getPlayer().sendMessage(Text.colorize(prefix + msg().get("admin.boat-changed-notify", "boat", type)));
                                off.getPlayer().playSound(off.getPlayer().getLocation(), org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                            }
                            playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.9f, 1.1f);
                            return true;
                        }
                        default -> { reply.sendMessage(Text.colorize(prefix + msg().get("admin.unknown-player-op"))); return true; }
                    }
                }
                reply.sendMessage(Text.colorize(prefix + msg().get("admin.usage.admin-help", "label", label)));
                return true;
            }
            if (!args[0].equalsIgnoreCase("teams")) {
                reply.sendMessage(Text.colorize(prefix + msg().get("race.usage.main", "label", label)));
                return true;
            }
            // /boatracing teams
            if (args.length == 1) {
                if (!sender.hasPermission("boatracing.teams")) {
                    sender.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                    if (sender == p) playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                    return true;
                }
                teamGUI.openMain(p);
                return true;
            }
            // /boatracing teams create <name>
            if (!sender.hasPermission("boatracing.teams")) {
                sender.sendMessage(Text.colorize(prefix + msg().get("general.no-permission")));
                if (sender == p) playCommandSound(p, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                return true;
            }
            if (args.length >= 2 && args[1].equalsIgnoreCase("create")) {
                boolean allowCreate = getConfig().getBoolean("player-actions.allow-team-create", true);
                if (!allowCreate) { reply.sendMessage(Text.colorize(prefix + msg().get("team.create-restricted"))); return true; }
                if (teamManager.getTeamByMember(p.getUniqueId()).isPresent()) {
                    reply.sendMessage(Text.colorize(prefix + msg().get("team.already-in-team")));
                    return true;
                }
                if (args.length < 3) {
                    reply.sendMessage(Text.colorize(prefix + msg().get("team.create-usage")));
                    return true;
                }
                String name = String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length));
                String err = es.jaie55.boatracing.ui.TeamGUI.validateNameMessage(name);
                if (err != null) {
                    reply.sendMessage(Text.colorize(prefix + msg().get(err)));
                    return true;
                }
                boolean exists = teamManager.getTeams().stream().anyMatch(t -> t.getName().equalsIgnoreCase(name));
                if (exists) {
                    reply.sendMessage(Text.colorize(prefix + msg().get("team.name-exists")));
                    return true;
                }
                teamManager.createTeam(p, name, org.bukkit.DyeColor.WHITE);
                return true;
            }
            // /boatracing teams rename <new name>
            if (args.length >= 2 && args[1].equalsIgnoreCase("rename")) {
                java.util.Optional<es.jaie55.boatracing.team.Team> ot = teamManager.getTeamByMember(p.getUniqueId());
                if (ot.isEmpty()) { reply.sendMessage(Text.colorize(prefix + msg().get("team.not-in-team"))); return true; }
                es.jaie55.boatracing.team.Team t = ot.get();
                boolean allowRename = getConfig().getBoolean("player-actions.allow-team-rename", false);
                if (!allowRename && !sender.hasPermission("boatracing.admin")) { sender.sendMessage(Text.colorize(prefix + msg().get("team.rename-restricted"))); return true; }
                if (args.length < 3) { reply.sendMessage(Text.colorize(prefix + msg().get("team.rename-usage"))); return true; }
                String name = String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length));
                String err = es.jaie55.boatracing.ui.TeamGUI.validateNameMessage(name);
                if (err != null) { reply.sendMessage(Text.colorize(prefix + msg().get(err))); return true; }
                boolean exists = teamManager.getTeams().stream().anyMatch(tt -> tt != t && tt.getName().equalsIgnoreCase(name));
                if (exists) { reply.sendMessage(Text.colorize(prefix + msg().get("team.name-exists"))); return true; }
                t.setName(name); teamManager.save();
                reply.sendMessage(Text.colorize(prefix + msg().get("team.renamed", "name", name)));
                return true;
            }
            // /boatracing teams color <dyeColor>
            if (args.length >= 2 && args[1].equalsIgnoreCase("color")) {
                java.util.Optional<es.jaie55.boatracing.team.Team> ot = teamManager.getTeamByMember(p.getUniqueId());
                if (ot.isEmpty()) { reply.sendMessage(Text.colorize(prefix + msg().get("team.not-in-team"))); return true; }
                es.jaie55.boatracing.team.Team t = ot.get();
                boolean allowColor = getConfig().getBoolean("player-actions.allow-team-color", false);
                if (!allowColor && !sender.hasPermission("boatracing.admin")) { sender.sendMessage(Text.colorize(prefix + msg().get("team.color-restricted"))); return true; }
                if (args.length < 3) { reply.sendMessage(Text.colorize(prefix + msg().get("team.color-usage"))); return true; }
                try {
                    org.bukkit.DyeColor dc = org.bukkit.DyeColor.valueOf(args[2].toUpperCase());
                    t.setColor(dc); teamManager.save();
                    reply.sendMessage(Text.colorize(prefix + msg().get("team.color-set", "color", dc.name())));
                } catch (IllegalArgumentException ex) {
                    reply.sendMessage(Text.colorize(prefix + msg().get("team.invalid-color")));
                }
                return true;
            }
            // /boatracing teams join <team name>
            if (args.length >= 2 && args[1].equalsIgnoreCase("join")) {
                if (teamManager.getTeamByMember(p.getUniqueId()).isPresent()) {
                    reply.sendMessage(Text.colorize(prefix + msg().get("team.already-in-team")));
                    return true;
                }
                if (args.length < 3) { reply.sendMessage(Text.colorize(prefix + msg().get("team.join-usage"))); return true; }
                String name = String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length));
                es.jaie55.boatracing.team.Team target = teamManager.getTeams().stream()
                    .filter(t -> t.getName().equalsIgnoreCase(name)).findFirst().orElse(null);
                if (target == null) { reply.sendMessage(Text.colorize(prefix + msg().get("team.not-found"))); return true; }
                if (target.getMembers().size() >= teamManager.getMaxMembers()) { reply.sendMessage(Text.colorize(prefix + msg().get("team.full"))); return true; }
                target.addMember(p.getUniqueId()); teamManager.save();
                reply.sendMessage(Text.colorize(prefix + msg().get("team.joined", "team", target.getName())));
                for (java.util.UUID m : target.getMembers()) {
                    if (m.equals(p.getUniqueId())) continue;
                    org.bukkit.OfflinePlayer op = Bukkit.getOfflinePlayer(m);
                    if (op.isOnline() && op.getPlayer() != null) {
                        op.getPlayer().sendMessage(Text.colorize(prefix + msg().get("team.member-joined", "player", p.getName())));
                    }
                }
                return true;
            }
            // /boatracing teams leave (with confirm if team would be empty)
            if (args.length >= 2 && args[1].equalsIgnoreCase("leave")) {
                java.util.Optional<es.jaie55.boatracing.team.Team> ot = teamManager.getTeamByMember(p.getUniqueId());
                if (ot.isEmpty()) { reply.sendMessage(Text.colorize(prefix + msg().get("team.not-in-team"))); return true; }
                es.jaie55.boatracing.team.Team t = ot.get();
                if (t.getMembers().size() <= 1) {
                    pendingDisband.add(p.getUniqueId());
                    reply.sendMessage(Text.colorize(prefix + msg().get("team.last-member-warning")));
                    reply.sendMessage(Text.colorize(prefix + msg().get("team.confirm-prompt", "label", label)));
                    return true;
                }
                t.removeMember(p.getUniqueId());
                teamManager.save();
                reply.sendMessage(Text.colorize(prefix + msg().get("team.left")));
                for (java.util.UUID m : t.getMembers()) {
                    org.bukkit.OfflinePlayer op = Bukkit.getOfflinePlayer(m);
                    if (op.isOnline() && op.getPlayer() != null) {
                        op.getPlayer().sendMessage(Text.colorize(prefix + msg().get("team.member-left", "player", p.getName())));
                    }
                }
                return true;
            }
            // /boatracing teams kick <playerName> (with confirm)
            if (args.length >= 2 && args[1].equalsIgnoreCase("kick")) {
                java.util.Optional<es.jaie55.boatracing.team.Team> ot = teamManager.getTeamByMember(p.getUniqueId());
                if (ot.isEmpty()) { reply.sendMessage(Text.colorize(prefix + msg().get("team.not-in-team"))); return true; }
                reply.sendMessage(Text.colorize(prefix + msg().get("team.kick-admin-only", "label", label)));
                return true;
            }
            // /boatracing teams transfer <playerName>
            if (args.length >= 2 && args[1].equalsIgnoreCase("transfer")) {
                java.util.Optional<es.jaie55.boatracing.team.Team> ot = teamManager.getTeamByMember(p.getUniqueId());
                if (ot.isEmpty()) { reply.sendMessage(Text.colorize(prefix + msg().get("team.not-in-team"))); return true; }
                reply.sendMessage(Text.colorize(prefix + msg().get("team.transfer-removed")));
                return true;
            }
            // /boatracing teams boat <type>
            if (args.length >= 2 && args[1].equalsIgnoreCase("boat")) {
                java.util.Optional<es.jaie55.boatracing.team.Team> ot = teamManager.getTeamByMember(p.getUniqueId());
                if (ot.isEmpty()) { reply.sendMessage(Text.colorize(prefix + msg().get("team.not-in-team"))); return true; }
                if (args.length < 3) { reply.sendMessage(Text.colorize(prefix + msg().get("team.boat-usage"))); return true; }
                boolean allowBoat = getConfig().getBoolean("player-actions.allow-set-boat", true);
                if (!allowBoat) { reply.sendMessage(Text.colorize(prefix + msg().get("team.boat-restricted"))); return true; }
                String type = args[2].toUpperCase();
                // Accept RAFT tokens directly, otherwise require a valid BOAT material
                if (type.equals("RAFT") || type.equals("CHEST_RAFT")) {
                    ot.get().setBoatType(p.getUniqueId(), type);
                    teamManager.save();
                    reply.sendMessage(Text.colorize(prefix + msg().get("team.boat-set", "boat", type.toLowerCase())));
                } else {
                    try {
                        org.bukkit.Material m = org.bukkit.Material.valueOf(type);
                        if (!m.name().endsWith("BOAT")) throw new IllegalArgumentException();
                        ot.get().setBoatType(p.getUniqueId(), m.name());
                        teamManager.save();
                        reply.sendMessage(Text.colorize(prefix + msg().get("team.boat-set", "boat", type.toLowerCase())));
                    } catch (IllegalArgumentException ex) {
                        reply.sendMessage(Text.colorize(prefix + msg().get("team.invalid-boat")));
                    }
                }
                return true;
            }
            // /boatracing teams number <1-99>
            if (args.length >= 2 && args[1].equalsIgnoreCase("number")) {
                java.util.Optional<es.jaie55.boatracing.team.Team> ot = teamManager.getTeamByMember(p.getUniqueId());
                if (ot.isEmpty()) { reply.sendMessage(Text.colorize(prefix + msg().get("team.not-in-team"))); return true; }
                if (args.length < 3) { reply.sendMessage(Text.colorize(prefix + msg().get("team.number-usage"))); return true; }
                boolean allowNumber = getConfig().getBoolean("player-actions.allow-set-number", true);
                if (!allowNumber) { reply.sendMessage(Text.colorize(prefix + msg().get("team.number-restricted"))); return true; }
                String s = args[2];
                Integer parsedNumber = es.jaie55.boatracing.util.SafeParse.intInRange(s, 1, 99);
                if (parsedNumber == null) {
                    reply.sendMessage(Text.colorize(prefix + msg().get(s.matches("[+-]?\\d+")
                            ? "admin.number-out-of-range" : "admin.invalid-number")));
                    return true;
                }
                int n = parsedNumber;
                ot.get().setRacerNumber(p.getUniqueId(), n); teamManager.save();
                reply.sendMessage(Text.colorize(prefix + msg().get("team.number-set", "number", String.valueOf(n))));
                return true;
            }
            // /boatracing teams disband y /boatracing teams confirm
            if (args.length >= 2 && args[1].equalsIgnoreCase("disband")) {
                java.util.Optional<es.jaie55.boatracing.team.Team> ot = teamManager.getTeamByMember(p.getUniqueId());
                if (ot.isEmpty()) { reply.sendMessage(Text.colorize(prefix + msg().get("team.not-in-team"))); return true; }
                reply.sendMessage(Text.colorize(prefix + msg().get("team.disband-admin-only", "label", label)));
                return true;
            }
            if (args.length >= 2 && args[1].equalsIgnoreCase("confirm")) {
                // Confirm pending dangerous actions (last-member leave -> disband)
                if (pendingDisband.remove(p.getUniqueId())) {
                    java.util.Optional<es.jaie55.boatracing.team.Team> ot = teamManager.getTeamByMember(p.getUniqueId());
                    if (ot.isEmpty()) { reply.sendMessage(Text.colorize(prefix + msg().get("team.not-in-team"))); return true; }
                    es.jaie55.boatracing.team.Team t = ot.get();
                    // Proceed: remove member (self) and delete team since no members left
                    t.removeMember(p.getUniqueId());
                    teamManager.deleteTeam(t);
                    reply.sendMessage(Text.colorize(prefix + msg().get("team.left-and-deleted")));
                    return true;
                }
                reply.sendMessage(Text.colorize(prefix + msg().get("team.nothing-to-confirm")));
                return true;
            }
            if (args.length >= 2 && args[1].equalsIgnoreCase("cancel")) {
                boolean any = false;
                if (pendingDisband.remove(p.getUniqueId())) { any = true; }
                if (pendingTransfer.remove(p.getUniqueId()) != null) { any = true; }
                if (pendingKick.remove(p.getUniqueId()) != null) { any = true; }
                if (!any) {
                    reply.sendMessage(Text.colorize(prefix + msg().get("team.nothing-to-cancel")));
                    return true;
                }
                        reply.sendMessage(Text.colorize(prefix + msg().get("team.cancelled")));
                        playCommandSound(p, org.bukkit.Sound.UI_BUTTON_CLICK, 0.8f, 1.1f);
                return true;
            }
            // default fallback
            reply.sendMessage(Text.colorize(prefix + msg().get("team.unknown-subcommand")));
            return true;
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (command.getName().equalsIgnoreCase("boatracing")) {
            // Extension subcommands own everything after their name.
            if (args.length >= 2 && extensionManager != null && extensionManager.isCommandName(args[0])) {
                return extensionManager.tabComplete(sender, args);
            }
            if (args.length >= 2 && args[0].equalsIgnoreCase("extensions")) {
                if (!sender.hasPermission("boatracing.extensions")) return java.util.Collections.emptyList();
                if (sender.hasPermission("boatracing.reload")) {
                    String pref = args[1] == null ? "" : args[1].toLowerCase();
                    return java.util.List.of("reload").stream().filter(s -> s.startsWith(pref)).toList();
                }
                return java.util.Collections.emptyList();
            }
            // Root suggestions (handle no-arg and first arg prefix)
            if (args.length == 0 || (args.length == 1 && (args[0] == null || args[0].isEmpty()))) {
                java.util.List<String> root = new java.util.ArrayList<>();
                if (sender.hasPermission("boatracing.teams")) root.add("teams");
                // Expose 'race' root to all users for join/leave/status discoverability
                root.add("race");
                if (sender.hasPermission("boatracing.stats")) root.add("stats");
                if (sender.hasPermission("boatracing.setup")) root.add("setup");
                    if (sender.hasPermission("boatracing.admin") || sender.hasPermission("boatracing.admin.language")) root.add("admin");
                if (sender.hasPermission("boatracing.reload")) root.add("reload");
                if (sender.hasPermission("boatracing.version")) root.add("version");
                if (sender.hasPermission("boatracing.cosmetics")) root.add("cosmetics");
                if (sender.hasPermission("boatracing.debug")) root.add("debug");
                if (sender.hasPermission("boatracing.extensions")) root.add("extensions");
                if (extensionManager != null) root.addAll(extensionManager.commandNames(sender));
                return root;
            }
            if (args.length == 1) {
                String pref = args[0].toLowerCase();
                java.util.List<String> root = new java.util.ArrayList<>();
                if (sender.hasPermission("boatracing.teams")) root.add("teams");
                root.add("race");
                if (sender.hasPermission("boatracing.stats")) root.add("stats");
                if (sender.hasPermission("boatracing.setup")) root.add("setup");
                    if (sender.hasPermission("boatracing.admin") || sender.hasPermission("boatracing.admin.language")) root.add("admin");
                if (sender.hasPermission("boatracing.reload")) root.add("reload");
                if (sender.hasPermission("boatracing.version")) root.add("version");
                if (sender.hasPermission("boatracing.cosmetics")) root.add("cosmetics");
                if (sender.hasPermission("boatracing.debug")) root.add("debug");
                if (sender.hasPermission("boatracing.extensions")) root.add("extensions");
                if (extensionManager != null) root.addAll(extensionManager.commandNames(sender));
                return root.stream().filter(s -> s.startsWith(pref)).toList();
            }
            if (args.length >= 2 && args[0].equalsIgnoreCase("cosmetics")) {
                return tabCompleteCosmetics(sender, args);
            }
            if (args.length >= 2 && args[0].equalsIgnoreCase("stats")) {
                if (!sender.hasPermission("boatracing.stats")) return java.util.Collections.emptyList();
                if (args.length == 2) {
                    if (!sender.hasPermission("boatracing.stats.others")) return java.util.Collections.emptyList();
                    String pref = args[1] == null ? "" : args[1];
                    return es.jaie55.boatracing.util.OfflinePlayerCache.namesStartingWith(pref);
                }
                return java.util.Collections.emptyList();
            }
            if (args.length >= 2 && args[0].equalsIgnoreCase("admin")) {
                boolean canUseAdmin = sender.hasPermission("boatracing.admin");
                boolean canManageLanguage = sender.hasPermission("boatracing.admin.language");
                if (!canUseAdmin && !canManageLanguage) return java.util.Collections.emptyList();
                if (args.length == 2) {
                    String pref = args[1] == null ? "" : args[1].toLowerCase();
                    java.util.List<String> subs = new java.util.ArrayList<>();
                    if (canUseAdmin) {
                        subs.add("help");
                        subs.add("team");
                        subs.add("player");
                        subs.add("tracks");
                    }
                    subs.add("language");
                    return subs.stream().filter(s -> s.startsWith(pref)).toList();
                }
                if (args[1].equalsIgnoreCase("language")) {
                    if (!(canUseAdmin || canManageLanguage)) return java.util.Collections.emptyList();
                    if (args.length == 3) {
                        String pref = args[2] == null ? "" : args[2].toLowerCase();
                        java.util.List<String> codes = new java.util.ArrayList<>(getAvailableLanguageCodes());
                        return codes.stream().filter(code -> code.toLowerCase().startsWith(pref)).toList();
                    }
                    return java.util.Collections.emptyList();
                }
                if (!canUseAdmin) return java.util.Collections.emptyList();
                if (args.length == 3 && args[1].equalsIgnoreCase("team")) return java.util.Arrays.asList("create","delete","rename","color","add","remove");
                if (args.length == 3 && args[1].equalsIgnoreCase("player")) return java.util.Arrays.asList("setteam","setnumber","setboat");
                if (args.length == 5 && args[2].equalsIgnoreCase("setboat")) {
                    return es.jaie55.boatracing.util.BoatTypes.names();
                }
                return java.util.Collections.emptyList();
            }
            if (args.length >= 2 && args[0].equalsIgnoreCase("race")) {
                // Admin subcommands guarded; expose join/leave/status to everyone
                if (args.length == 2) {
                    java.util.List<String> subs = new java.util.ArrayList<>();
                    subs.add("help");
                    subs.add("join"); subs.add("leave"); subs.add("forfeit"); subs.add("status");
                    subs.add("vote"); subs.add("voteui"); subs.add("votestatus");
                    if (sender.hasPermission("boatracing.race.spectate")) subs.add("spectate");
                    if (sender.hasPermission("boatracing.race.back")) subs.add("back");
                    if (sender.hasPermission("boatracing.race.practice")) subs.add("practice");
                    if (sender.hasPermission("boatracing.race.admin") || sender.hasPermission("boatracing.setup")
                            || getConfig().getBoolean("player-actions.allow-player-race-start", false)) {
                        subs.add("open"); subs.add("start"); subs.add("force"); subs.add("stop"); subs.add("restart");
                    }
                    if (sender.hasPermission("boatracing.race.voteopen") || sender.hasPermission("boatracing.race.admin") || sender.hasPermission("boatracing.setup")) {
                        subs.add("voteopen");
                    }
                    if (sender.hasPermission("boatracing.race.admin") || sender.hasPermission("boatracing.setup")) {
                        subs.add("voteclose");
                    }
                    String pref = args[1] == null ? "" : args[1].toLowerCase();
                    return subs.stream().filter(s -> s.startsWith(pref)).toList();
                }
                // For subcommands that take <track>, suggest track names from library
                String raceSub = args[1].toLowerCase();
                if (raceSub.equals("practice") && !canUsePracticeCommand(sender)) {
                    return java.util.Collections.emptyList();
                }
                if (args.length == 3 && raceSub.equals("practice")) {
                    java.util.List<String> options = new java.util.ArrayList<>();
                    options.add("leave");
                    if (trackLibrary != null) {
                        for (String n : trackLibrary.list()) if (n.toLowerCase().startsWith(args[2].toLowerCase())) options.add(n);
                    }
                    if ("unsaved".startsWith(args[2].toLowerCase())) options.add("unsaved");
                    return options;
                }
                if (args.length == 4 && raceSub.equals("practice") && (args[2].equalsIgnoreCase("leave") || args[2].equalsIgnoreCase("exit"))) {
                    String prefix = args[3] == null ? "" : args[3].toLowerCase();
                    java.util.List<String> names = new java.util.ArrayList<>();
                    if (trackLibrary != null) {
                        for (String n : trackLibrary.list()) if (n.toLowerCase().startsWith(prefix)) names.add(n);
                    }
                    if ("unsaved".startsWith(prefix)) names.add("unsaved");
                    return names;
                }
                if (args.length == 3 && raceSub.equals("spectate")) {
                    java.util.List<String> options = new java.util.ArrayList<>();
                    options.add("leave");
                    if (trackLibrary != null) {
                        for (String n : trackLibrary.list()) if (n.toLowerCase().startsWith(args[2].toLowerCase())) options.add(n);
                    }
                    if ("unsaved".startsWith(args[2].toLowerCase())) options.add("unsaved");
                    return options;
                }
                if (args.length == 4 && raceSub.equals("open")) {
                    String pref = args[3] == null ? "" : args[3].toLowerCase();
                    return java.util.Arrays.asList("party", "normal").stream().filter(s -> s.startsWith(pref)).toList();
                }
                if (args.length == 3 && java.util.Arrays.asList("open","join","leave","force","start","stop","status","vote").contains(raceSub)) {
                    String prefix = args[2] == null ? "" : args[2].toLowerCase();
                    java.util.List<String> names = new java.util.ArrayList<>();
                    if (trackLibrary != null) {
                        for (String n : trackLibrary.list()) if (n.toLowerCase().startsWith(prefix)) names.add(n);
                    }
                    if ("unsaved".startsWith(prefix)) names.add("unsaved");
                    return names;
                }
                if (args.length >= 3 && args[1].equalsIgnoreCase("voteopen")) {
                    if (!(sender.hasPermission("boatracing.race.voteopen") || sender.hasPermission("boatracing.race.admin") || sender.hasPermission("boatracing.setup"))) {
                        return java.util.Collections.emptyList();
                    }
                    // voteopen [all|<track1> <track2> ...] [seconds]
                    if (args.length >= 4 && args[args.length - 1].matches("\\d+")) {
                        return java.util.Collections.emptyList();
                    }
                    String prefix = args[args.length - 1] == null ? "" : args[args.length - 1].toLowerCase();
                    java.util.List<String> names = new java.util.ArrayList<>();
                    if ("all".startsWith(prefix)) names.add("all");
                    if ("*".startsWith(prefix)) names.add("*");
                    if (trackLibrary != null) {
                        for (String n : trackLibrary.list()) if (n.toLowerCase().startsWith(prefix)) names.add(n);
                    }
                    if ("unsaved".startsWith(prefix)) names.add("unsaved");
                    if ("30".startsWith(prefix)) names.add("30");
                    return names;
                }
                return java.util.Collections.emptyList();
            }
            if (args.length >= 2 && args[0].equalsIgnoreCase("setup")) {
                if (!sender.hasPermission("boatracing.setup")) return Collections.emptyList();
                if (args.length == 2) {
                    java.util.List<String> opts = new java.util.ArrayList<>(Arrays.asList("help","select","saveas","addstart","addstarts","clearstarts","removestart","setfinish","clearfinish","setpit","clearpit","addcheckpoint","addalt","clearalt","clearcheckpoints","addlight","removelight","clearlights","setlaps","setpitstops","setregtime","setcosmetics","setlobby","clearlobby","setpos","clearpos","show","selinfo","wand","gates","undo","redo","copy","paste","validate","autotrace","wizard"));
                    if (extensionManager != null) opts.addAll(extensionManager.setupCommandNames(sender));
                    return opts;
                }
                if (extensionManager != null && extensionManager.isSetupCommandName(args[1])) {
                    return extensionManager.tabCompleteSetup(sender, args);
                }
                if (args.length == 3 && args[1].equalsIgnoreCase("select")) {
                    String prefTrack = args[2] == null ? "" : args[2].toLowerCase();
                    java.util.List<String> names = new java.util.ArrayList<>();
                    if (trackLibrary != null) {
                        for (String n : trackLibrary.list()) {
                            if (n.toLowerCase().startsWith(prefTrack)) names.add(n);
                        }
                    }
                    return names;
                }
                if (args.length == 3 && args[1].equalsIgnoreCase("gates")) {
                    String pref = args[2] == null ? "" : args[2].toLowerCase();
                    return java.util.List.of("off").stream().filter(s -> s.startsWith(pref)).toList();
                }
                if (args.length == 3 && args[1].equalsIgnoreCase("autotrace")) {
                    String pref = args[2] == null ? "" : args[2].toLowerCase();
                    return java.util.Arrays.asList("help", "start", "stop", "preview", "accept", "cancel", "status", "delete", "resize")
                            .stream().filter(s -> s.startsWith(pref)).toList();
                }
                if (args.length == 4 && args[1].equalsIgnoreCase("autotrace")
                        && (args[2].equalsIgnoreCase("delete") || args[2].equalsIgnoreCase("resize"))) {
                    String pref = args[3] == null ? "" : args[3].toLowerCase();
                    java.util.List<String> opts = new java.util.ArrayList<>();
                    opts.add("selected");
                    if (sender instanceof Player tabPlayer && autoTraceManager != null) {
                        int count = autoTraceManager.gateCount(tabPlayer);
                        for (int i = 1; i <= Math.min(count, 30); i++) opts.add(String.valueOf(i));
                    }
                    return opts.stream().filter(s -> s.startsWith(pref)).toList();
                }
                if (args.length >= 3 && args[1].equalsIgnoreCase("setpit")) {
                    // Build current partial input (join tokens from index 2)
                    String partial = String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)).toLowerCase();
                    boolean startedQuote = args[2] != null && (args[2].startsWith("\"") || args[2].startsWith("'"));
                    java.util.List<String> names = new java.util.ArrayList<>();
                    for (es.jaie55.boatracing.team.Team t : teamManager.getTeams()) {
                        String name = t.getName();
                        if (name == null) continue;
                        String quoted = '"' + name + '"';
                        String cand = startedQuote ? quoted : name;
                        if (cand.toLowerCase().startsWith(partial)) names.add(cand);
                    }
                    return names;
                }
                if (args.length == 3 && args[1].equalsIgnoreCase("setcosmetics")) {
                    String pref = args[2] == null ? "" : args[2].toLowerCase();
                    return java.util.Arrays.asList("true", "false").stream().filter(s -> s.startsWith(pref)).toList();
                }
                if (args.length == 3 && args[1].equalsIgnoreCase("removestart")) {
                    String pref = args[2] == null ? "" : args[2].toLowerCase();
                    java.util.List<String> opts = new java.util.ArrayList<>();
                    int max = trackConfig.getStarts().size();
                    for (int i = 1; i <= Math.min(max, 30); i++) opts.add(String.valueOf(i));
                    return opts.stream().filter(s -> s.startsWith(pref)).toList();
                }
                if (args.length == 3 && (args[1].equalsIgnoreCase("addalt") || args[1].equalsIgnoreCase("clearalt"))) {
                    String pref = args[2] == null ? "" : args[2].toLowerCase();
                    java.util.List<String> opts = new java.util.ArrayList<>();
                    int max = trackConfig.getCheckpoints().size();
                    for (int i = 1; i <= Math.min(max, 30); i++) opts.add(String.valueOf(i));
                    return opts.stream().filter(s -> s.startsWith(pref)).toList();
                }
                if (args.length == 3 && args[1].equalsIgnoreCase("removelight")) {
                    String pref = args[2] == null ? "" : args[2].toLowerCase();
                    java.util.List<String> opts = new java.util.ArrayList<>();
                    int max = trackConfig.getLights().size();
                    for (int i = 1; i <= Math.min(max, 5); i++) opts.add(String.valueOf(i));
                    return opts.stream().filter(s -> s.startsWith(pref)).toList();
                }
                if (args.length >= 3 && (args[1].equalsIgnoreCase("setpos") || args[1].equalsIgnoreCase("clearpos"))) {
                    // Suggest player names (online + known offline)
                    String prefName = args[2] == null ? "" : args[2];
                    if (args.length == 3) {
                        return es.jaie55.boatracing.util.OfflinePlayerCache.namesStartingWith(prefName);
                    }
                    if (args.length == 4 && args[1].equalsIgnoreCase("setpos")) {
                        // Suggest slot numbers and keyword 'auto'
                        java.util.List<String> opts = new java.util.ArrayList<>();
                        opts.add("auto");
                        int max = trackConfig.getStarts().size();
                        for (int i = 1; i <= Math.min(max, 20); i++) opts.add(String.valueOf(i));
                        String pref = args[3] == null ? "" : args[3].toLowerCase();
                        return opts.stream().filter(s -> s.startsWith(pref)).toList();
                    }
                    return java.util.Collections.emptyList();
                }
                // Do not expose wizard subcommands in tab-completion; single entrypoint UX
                return Collections.emptyList();
            }
            if (args.length >= 2 && args[0].equalsIgnoreCase("teams")) {
                if (!sender.hasPermission("boatracing.teams")) return Collections.emptyList();
                if (args.length == 2) return Arrays.asList("create", "rename", "color", "join", "leave", "boat", "number", "confirm", "cancel");
                // Autocomplete team names for 'join'
                if (args.length >= 3 && args[1].equalsIgnoreCase("join")) {
                    String prefix = args[2].toLowerCase();
                    java.util.List<String> names = new java.util.ArrayList<>();
                    for (es.jaie55.boatracing.team.Team t : teamManager.getTeams()) {
                        String name = t.getName();
                        if (name != null && name.toLowerCase().startsWith(prefix)) names.add(name);
                    }
                    return names;
                }
                if (args.length >= 3 && args[1].equalsIgnoreCase("create")) return Collections.emptyList();
                if (args.length >= 3 && args[1].equalsIgnoreCase("color")) return java.util.Arrays.stream(org.bukkit.DyeColor.values()).map(Enum::name).map(String::toLowerCase).toList();
                if (args.length >= 3 && args[1].equalsIgnoreCase("boat")) return es.jaie55.boatracing.util.BoatTypes.names();
            }
            return Collections.emptyList();
        }
        return Collections.emptyList();
    }

    private void sendUpdateStatus(CommandSender p) {
        if (updateChecker == null) return;
                        String current = getDescription().getVersion();
        if (!updateChecker.isChecked()) return;
        if (updateChecker.hasError()) {
            p.sendMessage(Text.colorize(prefix + msg().get("update.failed")));
            p.sendMessage(Text.colorize(prefix + msg().get("update.releases", "url", updateChecker.getLatestUrl())));
            return;
        }
        if (updateChecker.isOutdated()) {
            int behind = updateChecker.getBehindCount();
            String latest = updateChecker.getLatestVersion() != null ? updateChecker.getLatestVersion() : "latest";
            p.sendMessage(Text.colorize(prefix + msg().get("update.available", "name", getName(), "behind", String.valueOf(behind))));
            p.sendMessage(Text.colorize(prefix + msg().get("update.current-vs-latest", "current", current, "latest", latest)));
            p.sendMessage(Text.colorize(prefix + msg().get("update.link", "url", updateChecker.getLatestUrl())));
        } else {
            String latest = updateChecker.getLatestVersion() != null ? updateChecker.getLatestVersion() : current;
            p.sendMessage(Text.colorize(prefix + msg().get("update.up-to-date", "version", current)));
            p.sendMessage(Text.colorize(prefix + msg().get("update.info", "latest", latest, "url", updateChecker.getLatestUrl())));
        }
    }

    private static String fmtBox(org.bukkit.util.BoundingBox b) {
        return String.format("min(%d,%d,%d) max(%d,%d,%d)",
                (int) Math.floor(b.getMinX()), (int) Math.floor(b.getMinY()), (int) Math.floor(b.getMinZ()),
                (int) Math.floor(b.getMaxX()), (int) Math.floor(b.getMaxY()), (int) Math.floor(b.getMaxZ()));
    }
}
