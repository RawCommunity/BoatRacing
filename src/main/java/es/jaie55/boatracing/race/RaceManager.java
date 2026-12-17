package es.jaie55.boatracing.race;

import es.jaie55.boatracing.BoatRacingPlugin;
import es.jaie55.boatracing.team.Team;
import es.jaie55.boatracing.track.CheckpointGroup;
import es.jaie55.boatracing.track.CheckpointShape;
import es.jaie55.boatracing.track.Geometry;
import es.jaie55.boatracing.track.PlaneCheckpoint;
import es.jaie55.boatracing.track.Region;
import es.jaie55.boatracing.track.TrackConfig;
import es.jaie55.boatracing.util.PracticeGhostManager;
import es.jaie55.boatracing.util.PracticeStatsManager;
import es.jaie55.boatracing.util.SchedulerCompat;
import es.jaie55.boatracing.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Vehicle;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.ScoreboardManager;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;

import java.lang.reflect.Method;
import java.util.*;

public class RaceManager {
    public static class RaceState {
        public int lap = 0;
        public int nextCheckpoint = 0;
        public long progressOrder = Long.MAX_VALUE;
        public boolean finished = false;
        public long finishTime = -1L; // millis
        public long penaltyMillis = 0L;
        public long lastLapSplitMillis = 0L;
        public long lastCheckpointSplitMillis = 0L;
        public boolean wasInFinish = false;
        public boolean wasInPit = false;
        public boolean forfeited = false;
    }

    public enum BackResult {
        SUCCESS,
        NO_LOCATION,
        EXPIRED
    }

    private final BoatRacingPlugin plugin;
    private final TrackConfig track;
    private final String trackName;
    private String broadcastMode;
    private boolean running = false;
    /** Keeps crash-recovery entries while the plugin is being disabled/restarted. */
    private boolean preserveRecoveryOnShutdown;
    private boolean registering = false;
    private boolean practiceMode = false;
    private boolean partyMode = false;
    private UUID practicePlayerId;
    private int totalLaps;
    private final Map<UUID, RaceState> states = new HashMap<>();
    private long startTime;
    private double pitPenaltySeconds;
    private double falseStartPenaltySeconds;
    private boolean enablePitPenalty;
    private boolean enableFalseStartPenalty;
    private long registrationSeconds;
    private int minPlayersToStart;
    // Lights "all out" delay after all 5 are lit
    private double lightsOutDelaySeconds;
    // Additional random jitter [0..jitter] seconds added to lights out
    private double lightsOutJitterSeconds;
    private final LinkedHashSet<UUID> registered = new LinkedHashSet<>();
    private SchedulerCompat.TaskHandle registrationTask;
    private long registrationSessionId = 0L;
    private final Map<UUID, Long> preStartPenalties = new HashMap<>();
    // Mandatory pitstops per racer
    private int mandatoryPitstops;
    // Cached union of every crossing region, used as a cheap broad phase for movement checks
    private BoundingBox movementBounds;
    private long movementBoundsSignature = Long.MIN_VALUE;
    private static final double MOVEMENT_BOUNDS_MARGIN = 32.0;
    // UI toggles
    private boolean sbShowPos;
    private boolean sbShowLap;
    private boolean sbShowCP;
    private boolean sbShowPit;
    private boolean sbShowName;
    private boolean abShowLap;
    private boolean abShowCP;
    private boolean abShowTime;
    private boolean abShowPit;
    // Optional registration lobby
    private boolean lobbyEnabled;
    private boolean lobbyReturnOnLeave;
    private boolean lobbyReturnAfterEnd;
    private long backWindowMillis;
    private String lobbyWorld;
    private double lobbyX;
    private double lobbyY;
    private double lobbyZ;
    private float lobbyYaw;
    private float lobbyPitch;
    private final Map<UUID, Location> preLobbyLocations = new HashMap<>();
    private final Map<UUID, Long> preLobbyBackExpiresAt = new HashMap<>();
    private final Map<UUID, SchedulerCompat.TaskHandle> backExpiryTasks = new HashMap<>();
    // Race-spawned boats/rafts to ensure deterministic cleanup on finish/cancel.
    private final Set<UUID> raceVehicleIds = new HashSet<>();
    private final Map<UUID, UUID> raceVehicleByPlayer = new HashMap<>();
    /** Race-world respawn targets captured when a racer dies mid-race. */
    private final Map<UUID, Location> pendingDeathRespawns = new HashMap<>();
    // Participants locked in vehicle during pre-race lights countdown.
    private final Set<UUID> countdownLockedParticipants = new HashSet<>();
    // Players who died during the countdown and must be excluded from the GO roster.
    private final Set<UUID> countdownWithdrawnParticipants = new HashSet<>();
    // Internal dismounts (void rescue, death rescue, cleanup) must bypass the racer exit lock.
    private final Set<UUID> forcedVehicleExits = new HashSet<>();
    private SchedulerCompat.TaskHandle countdownLightTask;
    private SchedulerCompat.TaskHandle countdownCheckTask;
    private SchedulerCompat.TaskHandle countdownGoTask;
    private long countdownGeneration;

    // Scoreboard handling
    private SchedulerCompat.TaskHandle scoreboardTask;
    private final Map<UUID, Scoreboard> scoreboards = new HashMap<>();
    // Cached sidebar lines per viewer, rebuilt only when the race state changes (see sidebarSignature)
    private final Map<UUID, java.util.List<Component>> cachedSidebarLines = new HashMap<>();
    private final Map<UUID, String> cachedSidebarSignatures = new HashMap<>();
    private final Map<UUID, Scoreboard> previousScoreboards = new HashMap<>();
    private final Map<UUID, Long> scoreboardRestoreTokens = new HashMap<>();
    private final Set<UUID> sidebarDisabledPlayers = new HashSet<>();
    private final Set<UUID> overlayPlayers = new HashSet<>();
    private final Map<UUID, Objective> previousSidebarObjectives = new HashMap<>();
    private final Set<UUID> simpleScoreHiddenByBoatRacing = new HashSet<>();
    private static final String SCOREBOARD_OBJECTIVE_NAME = "boatracing";
    private static final int SCOREBOARD_MAX_LINES = 12;
    private static final String[] SCOREBOARD_ENTRIES = new String[]{
            "\u00A70", "\u00A71", "\u00A72", "\u00A73", "\u00A74", "\u00A75",
            "\u00A76", "\u00A77", "\u00A78", "\u00A79", "\u00A7a", "\u00A7b"
    };
    // Per-player pitstop count for current lap
    private final Map<UUID, Integer> pitCount = new HashMap<>();
    // Race economy (Vault): entry fees paid per race and payout settings.
    private final Map<UUID, Double> raceEntryPaid = new HashMap<>();
    private final Map<UUID, Long> voidRescueCooldowns = new HashMap<>();
    private boolean raceEconomyEnabled;
    private double raceEntryFee;
    private boolean raceRefundOnCancel = true;
    // Sector leader times per lap: lap -> (checkpointIndex -> first time/ms)
    private final Map<Integer, Map<Integer, Long>> sectorLeaderTimes = new HashMap<>();
    // Spectators (players watching an active race, manually or after finishing)
    private final Map<UUID, SpectatorState> spectators = new HashMap<>();

    private static final class SpectatorState {
        Location previousLocation;
        org.bukkit.GameMode previousMode;
        SchedulerCompat.TaskHandle followTask;
        boolean recoveryLocationCreated;
        boolean recoveryModeStored;
    }
    // Leader finish time per lap
    private final Map<Integer, Long> lapLeaderFinishTimes = new HashMap<>();
    private long progressOrderCounter = 0L;

    // Practice ghost (advanced vanilla MVP) state
    private SchedulerCompat.TaskHandle practiceGhostCaptureTask;
    private List<PracticeGhostManager.GhostSample> practiceGhostCapturedSamples = new ArrayList<>();
    private int practiceGhostMaxSamples = 6000;
    private double practiceGhostMinSampleDistanceSq = 0.04D;
    private String practiceGhostCapturedBoatType = Material.OAK_BOAT.name();
    private String practiceGhostCapturedWorld = "";
    private SchedulerCompat.TaskHandle practiceGhostReplayTask;
    private Vehicle practiceGhostBoat;
    private ArmorStand practiceGhostRider;
    private List<PracticeGhostManager.GhostSample> practiceGhostReplaySamples = Collections.emptyList();
    private int practiceGhostReplayIndex = 0;
    private String practiceGhostCollisionTeamName;
    private int practiceGhostHideTickCounter = 0;
    // Race replay capture (v1: store the winner's run as the track ghost)
    private SchedulerCompat.TaskHandle raceReplayCaptureTask;
    private final Map<UUID, List<PracticeGhostManager.GhostSample>> raceReplaySamples = new HashMap<>();
    private final Map<UUID, Location> raceReplayLastSample = new HashMap<>();
    private double raceReplayMinSampleDistanceSq = 0.04D;

    public RaceManager(BoatRacingPlugin plugin, TrackConfig track) {
        this(plugin, track, null);
    }

    public RaceManager(BoatRacingPlugin plugin, TrackConfig track, String trackName) {
        this.plugin = plugin;
        this.track = track;
        String normalized = (trackName == null || trackName.isBlank()) ? null : trackName.trim();
        this.trackName = normalized;
        loadSettings();
    }

    public String getTrackName() {
        if (trackName != null && !trackName.isBlank()) return trackName;
        return Optional.ofNullable(plugin.getTrackLibrary())
                .map(es.jaie55.boatracing.track.TrackLibrary::getCurrent)
                .orElse("unsaved");
    }

    /**
     * Reload all racing settings from global config, applying per-track overrides if present.
     * Called on construction and whenever a track is loaded before a race.
     */
    public void loadSettings() {
        // Race sessions keep their own TrackConfig instance; reload from disk so setup edits
        // made through another TrackConfig instance are visible immediately.
        track.load();
        org.bukkit.configuration.file.FileConfiguration cfg = plugin.getConfig();
        this.broadcastMode = track.getRacingString("broadcast-mode", cfg.getString("racing.broadcast-mode", "global")).toLowerCase();
        this.totalLaps = track.getRacingInt("laps", cfg.getInt("racing.laps", 3));
        this.pitPenaltySeconds = track.getRacingDouble("pit-penalty-seconds", cfg.getDouble("racing.pit-penalty-seconds", 5.0));
        this.falseStartPenaltySeconds = track.getRacingDouble("false-start-penalty-seconds", cfg.getDouble("racing.false-start-penalty-seconds", 3.0));
        this.enablePitPenalty = track.getRacingBoolean("enable-pit-penalty", cfg.getBoolean("racing.enable-pit-penalty", true));
        this.enableFalseStartPenalty = track.getRacingBoolean("enable-false-start-penalty", cfg.getBoolean("racing.enable-false-start-penalty", true));
        this.registrationSeconds = track.getRacingLong("registration-seconds", cfg.getLong("racing.registration-seconds", 300L));
        this.minPlayersToStart = Math.max(1, track.getRacingInt("min-players-to-start", cfg.getInt("racing.min-players-to-start", 1)));
        this.lightsOutDelaySeconds = Math.max(0.0, track.getRacingDouble("lights-out-delay-seconds", cfg.getDouble("racing.lights-out-delay-seconds", 1.0)));
        this.lightsOutJitterSeconds = Math.max(0.0, track.getRacingDouble("lights-out-jitter-seconds", cfg.getDouble("racing.lights-out-jitter-seconds", 0.0)));
        this.mandatoryPitstops = Math.max(0, track.getRacingInt("mandatory-pitstops", cfg.getInt("racing.mandatory-pitstops", 0)));
        // UI toggles (defaults true)
        this.sbShowPos = cfg.getBoolean("racing.ui.scoreboard.show-position", true);
        this.sbShowLap = cfg.getBoolean("racing.ui.scoreboard.show-lap", true);
        this.sbShowCP = cfg.getBoolean("racing.ui.scoreboard.show-checkpoints", true);
        this.sbShowPit = cfg.getBoolean("racing.ui.scoreboard.show-pitstops", true);
        this.sbShowName = cfg.getBoolean("racing.ui.scoreboard.show-name", true);
        this.abShowLap = cfg.getBoolean("racing.ui.actionbar.show-lap", true);
        this.abShowCP = cfg.getBoolean("racing.ui.actionbar.show-checkpoints", true);
        this.abShowTime = cfg.getBoolean("racing.ui.actionbar.show-time", true);
        this.abShowPit = cfg.getBoolean("racing.ui.actionbar.show-pitstops", true);
        // Lobby configuration
        ConfigurationSection trackLobby = track.getRacingConfigurationSection("lobby", cfg.getConfigurationSection("racing.lobby"));
        if (trackLobby == null) trackLobby = new org.bukkit.configuration.MemoryConfiguration();
        this.lobbyEnabled = trackLobby.getBoolean("enabled", false);
        this.lobbyReturnOnLeave = trackLobby.getBoolean("return-on-leave", true);
        this.lobbyReturnAfterEnd = trackLobby.getBoolean("return-after-end", false);
        long configuredBackWindowSeconds = Math.max(1L, trackLobby.getLong("back-window-seconds", 180L));
        this.backWindowMillis = configuredBackWindowSeconds * 1000L;
        this.lobbyWorld = trackLobby.getString("world", "world");
        this.lobbyX = trackLobby.getDouble("x", 0.0);
        this.lobbyY = trackLobby.getDouble("y", 80.0);
        this.lobbyZ = trackLobby.getDouble("z", 0.0);
        this.lobbyYaw = (float) trackLobby.getDouble("yaw", 0.0);
        this.lobbyPitch = (float) trackLobby.getDouble("pitch", 0.0);
    }

    // Allow updating mandatory pitstops at runtime from Setup
    public void setMandatoryPitstops(int n) { this.mandatoryPitstops = Math.max(0, n); }

    public boolean isRunning() { return running; }
    public boolean isRegistering() { return registering; }
    public boolean isCountdownActive() { return !countdownLockedParticipants.isEmpty(); }
    /** @return true while this session still owns saved pre-race/back-window locations. */
    public boolean hasPendingBackWindows() {
        return !preLobbyLocations.isEmpty() || !preLobbyBackExpiresAt.isEmpty();
    }
    public boolean isCountdownLocked(UUID playerId) {
        return playerId != null && countdownLockedParticipants.contains(playerId);
    }
    public java.util.Set<UUID> getCountdownLockedParticipants() {
        return new java.util.HashSet<>(countdownLockedParticipants);
    }
    public boolean isPracticeMode() { return practiceMode; }
    public boolean isPracticeActive() { return practiceMode && (running || isCountdownActive()); }

    /** @return true when this session was opened in party mode (party add-on gameplay enabled). */
    public boolean isPartyMode() { return partyMode; }

    public void setPartyMode(boolean partyMode) { this.partyMode = partyMode; }
    public int getTotalLaps() { return totalLaps; }
    public void setTotalLaps(int laps) { this.totalLaps = Math.max(1, laps); }
    public long getRegistrationSeconds() { return registrationSeconds; }
    public TrackConfig getTrack() { return track; }
    public Set<UUID> getRegistered() { return Collections.unmodifiableSet(registered); }
    public Collection<UUID> getParticipants() { return states.keySet(); }
    public boolean isParticipant(UUID playerId) { return playerId != null && states.containsKey(playerId); }
    /** @return true when the entity is a boat spawned and tracked by this race session. */
    public boolean isRaceVehicle(org.bukkit.entity.Entity entity) {
        return entity != null && raceVehicleIds.contains(entity.getUniqueId());
    }

    /** @return true when the entity is the race boat currently assigned to this player. */
    public boolean isOwnRaceVehicle(java.util.UUID playerId, org.bukkit.entity.Entity entity) {
        if (playerId == null || entity == null) return false;
        java.util.UUID vehicleId = raceVehicleByPlayer.get(playerId);
        return vehicleId != null && vehicleId.equals(entity.getUniqueId());
    }

    /** @return true when the entity is tracked or tagged by BoatRacing as a race-spawned boat. */
    private boolean isPluginRaceBoat(org.bukkit.entity.Entity entity) {
        if (entity == null) return false;
        if (raceVehicleIds.contains(entity.getUniqueId())) return true;
        try {
            return entity.getPersistentDataContainer().has(
                    new org.bukkit.NamespacedKey(plugin, "race_boat"),
                    org.bukkit.persistence.PersistentDataType.BYTE);
        } catch (Throwable ignored) {
            return false;
        }
    }
    public boolean shouldPreventVehicleExit(UUID playerId) {
        if (playerId == null) return false;
        if (forcedVehicleExits.contains(playerId)) return false;
        Player online = Bukkit.getPlayer(playerId);
        if (online != null && (online.isDead() || !online.isOnline())) return false;
        RaceState st = states.get(playerId);
        if (running && st != null && !st.finished && !st.forfeited) return true;
        return countdownLockedParticipants.contains(playerId);
    }
    public int getMandatoryPitstops() { return mandatoryPitstops; }
    public int getMinPlayersToStart() { return minPlayersToStart; }

    // --- Live read-only stats for placeholders ---
    public long getLiveTimeMillis(UUID playerId) {
        RaceState st = states.get(playerId);
        if (st == null) return -1L;
        return timeFor(st);
    }

    public int getLiveLap(UUID playerId) {
        RaceState st = states.get(playerId);
        return st == null ? 0 : st.lap;
    }

    public int getLiveCheckpoint(UUID playerId) {
        RaceState st = states.get(playerId);
        return st == null ? 0 : st.nextCheckpoint;
    }

    public int getLivePitstops(UUID playerId) {
        return pitCount.getOrDefault(playerId, 0);
    }

    public boolean isLiveFinished(UUID playerId) {
        RaceState st = states.get(playerId);
        return st != null && st.finished;
    }

    public int getLivePosition(UUID playerId) {
        RaceState target = states.get(playerId);
        if (target == null) return 0;
        List<Map.Entry<UUID, RaceState>> list = getOrderedRaceEntries();
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).getKey().equals(playerId)) return i + 1;
        }
        return 0;
    }

    public boolean isLiveForfeited(UUID playerId) {
        RaceState st = playerId == null ? null : states.get(playerId);
        return st != null && st.forfeited;
    }

    /** @return final race time in millis, or -1 when the racer has not finished. */
    public long getLiveFinishTimeMillis(UUID playerId) {
        RaceState st = playerId == null ? null : states.get(playerId);
        return st == null ? -1L : st.finishTime;
    }

    // --- Extension API helpers ---

    /** @return online recipients for extension messages (participants + admins). */
    public Collection<Player> apiAudience() {
        return new ArrayList<>(raceAudience(statesToPlayers()));
    }

    /** @return results snapshot: finishers in time order, then forfeited entries. */
    public java.util.List<es.jaie55.boatracing.api.RaceResult> apiResults() {
        List<Map.Entry<UUID, RaceState>> list = new ArrayList<>(states.entrySet());
        list.sort(Comparator.comparingLong(e -> timeFor(e.getValue())));
        java.util.List<es.jaie55.boatracing.api.RaceResult> out = new ArrayList<>();
        for (Map.Entry<UUID, RaceState> entry : list) {
            RaceState st = entry.getValue();
            if (st.forfeited) continue;
            out.add(new es.jaie55.boatracing.api.RaceResult(
                    entry.getKey(), resolveResultName(entry.getKey()), timeFor(st), false));
        }
        for (Map.Entry<UUID, RaceState> entry : list) {
            RaceState st = entry.getValue();
            if (!st.forfeited) continue;
            out.add(new es.jaie55.boatracing.api.RaceResult(
                    entry.getKey(), resolveResultName(entry.getKey()), timeFor(st), true));
        }
        return out;
    }

    /** Live session view for extension events. */
    public es.jaie55.boatracing.api.RaceSessionView apiView() {
        return new es.jaie55.boatracing.api.internal.RaceSessionViewImpl(plugin, this);
    }

    /** Dispatches an extension event, swallowing listener errors so races are never broken. */
    private void fireApiEvent(org.bukkit.event.Event event) {
        if (plugin == null || !plugin.isApiEnabled() || event == null) return;
        try {
            Bukkit.getPluginManager().callEvent(event);
        } catch (Throwable throwable) {
            plugin.getLogger().log(java.util.logging.Level.FINE,
                    "An extension listener failed while handling " + event.getClass().getSimpleName()
                            + ": " + throwable.getMessage(), throwable);
        }
    }

    // --- Race lifecycle ---
    public void startRace(Collection<Player> participants) {
        startRace(participants, false);
    }

    private void startRace(Collection<Player> participants, boolean practice) {
        if (track.getFinish() == null) throw new IllegalStateException("Finish region is not set");
        // Starting a race must always close any registration window/timer first.
        closeRegistrationWindow();
        clearCountdownLock();
        List<Player> online = new ArrayList<>();
        for (Player participant : participants) {
            if (participant == null) continue;
            if (participant.isOnline()) online.add(participant);
            else {
                preStartPenalties.remove(participant.getUniqueId());
                refundEntryFee(participant.getUniqueId());
            }
        }
        participants = online;
        if (participants.isEmpty()) {
            partyMode = false;
            cleanupRaceVehicles();
            clearPracticeSessionState();
            return;
        }
        List<Player> denied = chargeEntryFees(participants, practice);
        if (!denied.isEmpty()) {
            List<Player> allowed = new ArrayList<>();
            for (Player participant : participants) {
                if (participant != null && !denied.contains(participant)) allowed.add(participant);
            }
            for (Player participant : denied) sendRejectedParticipantBack(participant);
            participants = allowed;
        }
        if (participants.isEmpty()) {
            partyMode = false;
            cleanupRaceVehicles();
            clearPracticeSessionState();
            return;
        }
        persistRecoveryLocations(participants);
        practiceMode = practice;
        practicePlayerId = (practice && participants != null && !participants.isEmpty())
                ? participants.iterator().next().getUniqueId()
                : null;
        running = true;
        startTime = System.currentTimeMillis();
        states.clear();
        voidRescueCooldowns.clear();
        sectorLeaderTimes.clear();
        lapLeaderFinishTimes.clear();
        progressOrderCounter = 0L;
        for (Player p : participants) {
            if (trySimpleScoreHide(p)) {
                simpleScoreHiddenByBoatRacing.add(p.getUniqueId());
            }
            RaceState st = new RaceState();
            Long pre = enableFalseStartPenalty ? preStartPenalties.remove(p.getUniqueId()) : null;
            if (pre != null && pre > 0) st.penaltyMillis += pre;
            st.lastLapSplitMillis = 0L;
            st.lastCheckpointSplitMillis = 0L;
            st.progressOrder = nextProgressOrder();
            states.put(p.getUniqueId(), st);
            setupPlayerBoard(p);
            pitCount.put(p.getUniqueId(), 0);
        }
        if (practiceMode) {
            startPracticeGhostSystems(participants);
        } else {
            stopPracticeGhostSystems();
            startRaceReplayCapture(participants);
        }
        for (Player p : raceAudience(participants)) {
            p.sendMessage(color(plugin.pref() + plugin.msg().get("race.started", "laps", String.valueOf(totalLaps))));
        }
        if (!practiceMode && plugin.getDiscordWebhook() != null) {
            java.util.List<String> names = new ArrayList<>();
            for (Player p : participants) if (p != null) names.add(p.getName());
            plugin.getDiscordWebhook().sendRaceStart(getTrackName(), totalLaps, names);
        }
        startScoreboard();
        if (practiceMode) {
            Player runner = practicePlayer();
            if (runner != null) {
                fireApiEvent(new es.jaie55.boatracing.api.event.PracticeStartEvent(apiView(), runner));
            }
        } else {
            java.util.List<java.util.UUID> ids = new ArrayList<>();
            for (Player p : participants) if (p != null) ids.add(p.getUniqueId());
            fireApiEvent(new es.jaie55.boatracing.api.event.RaceStartEvent(apiView(), ids));
        }
    }

    public void stopRace(boolean announce) {
        if (!running) return;
        running = false;
        voidRescueCooldowns.clear();
        preparePendingDeathRespawnsForRaceExit();
        preStartPenalties.clear();
        clearCountdownLock();
        try {
            if (announce) {
                try {
                    announceResults();
                } catch (Throwable throwable) {
                    plugin.getLogger().warning("Failed to announce race results on " + getTrackName()
                            + ": " + throwable.getMessage());
                }
                raceEntryPaid.clear();
            } else if (raceRefundOnCancel) {
                refundEntryFees();
            } else {
                raceEntryPaid.clear();
            }
            fireApiEvent(new es.jaie55.boatracing.api.event.RaceStopEvent(apiView(), apiResults(), announce));
            partyMode = false;
            try {
                stopRaceReplayCapture(true);
            } catch (Throwable throwable) {
                plugin.getLogger().finer("Failed to stop race replay capture: " + throwable.getMessage());
            }
            try {
                cleanupRaceVehicles();
            } catch (Throwable throwable) {
                plugin.getLogger().finer("Failed to clean up race vehicles: " + throwable.getMessage());
            }
            try {
                clearSpectators(true);
            } catch (Throwable throwable) {
                plugin.getLogger().finer("Failed to clear race spectators: " + throwable.getMessage());
            }
            try {
                sendParticipantsBackAfterRace();
            } catch (Throwable throwable) {
                plugin.getLogger().warning("Failed to return race participants on " + getTrackName()
                        + ": " + throwable.getMessage());
            }
            if (!preserveRecoveryOnShutdown && plugin.getCrashRecoveryStore() != null) {
                java.util.Set<UUID> onlineIds = new java.util.HashSet<>();
                for (UUID id : states.keySet()) {
                    Player online = Bukkit.getPlayer(id);
                    if (online != null && online.isOnline() && !pendingDeathRespawns.containsKey(id)) onlineIds.add(id);
                }
                if (!onlineIds.isEmpty()) plugin.getCrashRecoveryStore().clear(onlineIds);
            }
        } finally {
            stopScoreboard();
            clearPracticeSessionState();
            states.clear();
            registered.clear();
        }
    }

    public void reset() {
        running = false;
        partyMode = false;
        closeRegistrationWindow();
        clearCountdownLock();
        pendingDeathRespawns.clear();
        cleanupRaceVehicles();
        stopRaceReplayCapture(true);
        clearSpectators(true);
        states.clear();
        startTime = 0L;
        registered.clear();
        preStartPenalties.clear();
        cancelAllBackExpiryTasks();
        preLobbyLocations.clear();
        preLobbyBackExpiresAt.clear();
        stopScoreboard();
        clearPracticeSessionState();
    }

    /** Graceful teardown used when the plugin is disabled. */
    public void shutdown() {
        preserveRecoveryOnShutdown = true;
        try {
            if (isRegistering()) cancelRegistration(false);
            if (running) {
                stopRace(false);
            } else if (isCountdownActive()) {
                cancelRace();
            }
        } finally {
            preserveRecoveryOnShutdown = false;
        }
        pendingDeathRespawns.clear();
        clearSpectators(true);
        stopScoreboard();
        partyMode = false;
        states.clear();
        registered.clear();
        clearPracticeSessionState();
    }

    // Called on player movement to update crossing events
    public void tickPlayer(Player p, Location from, Location to) {
        if (!running) return;
        RaceState st = states.get(p.getUniqueId());
        if (st == null || st.finished) return;
        if (checkVoidRescue(p, st)) return;
        // Ignore the first movement event(s) while the racer/boat settles after the start placement.
        if (System.currentTimeMillis() - startTime < 250L) return;

        // Only process in the same world as track
        Region finish = track.getFinish();
        if (finish == null || finish.world() == null) return;
        if (from != null && (from.getWorld() == null || !from.getWorld().equals(to.getWorld()))) {
            from = to;
        }
        if (from != null && from.distanceSquared(to) > 64.0) return;
        if (!to.getWorld().getName().equals(finish.getWorldName())) return;

        // Broad phase: skip all crossing math when the racer is far away from the track bounds.
        refreshMovementBounds();
        if (movementBounds != null && !movementBounds.contains(to.toVector())) return;

        // Checkpoint progression. Process every gate crossed along the same movement segment:
        // fast boats (or dense AutoTrace grids) can cross more than one gate per tick, and the
        // old single-check/latch logic permanently skipped the next gate.
        int checkpointCount = track.getCheckpoints().size();
        boolean denseCheckpoints = checkpointCount >=
                plugin.getConfig().getInt("racing.checkpoint-chat-threshold", 50);
        while (st.nextCheckpoint < checkpointCount) {
            CheckpointShape next = track.getCheckpoints().get(st.nextCheckpoint);
            if (!next.crossed(from, to)) break;
            st.nextCheckpoint++;
            st.progressOrder = nextProgressOrder();
            // AutoTrace routes can have hundreds of gates; announcing every one floods chat
            // and audio. Dense tracks keep the progress in the action bar instead.
            if (!denseCheckpoints) {
                p.sendMessage(color(plugin.pref() + plugin.msg().get("race.checkpoint-reached", "num", String.valueOf(st.nextCheckpoint), "total", String.valueOf(checkpointCount))));
                p.playSound(p.getLocation(), org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 1.4f);
                es.jaie55.boatracing.cosmetics.CosmeticFx.playCheckpoint(p, track);
            }
            int lapNumber = st.lap + 1; // current lap number (1-based)
            fireApiEvent(new es.jaie55.boatracing.api.event.CheckpointReachedEvent(
                    apiView(), p, st.nextCheckpoint, checkpointCount, lapNumber));
            int cpIndex = st.nextCheckpoint; // already incremented above
            long nowMs = timeFor(st);
            if (practiceMode) {
                long sectorMillis = Math.max(0L, nowMs - st.lastCheckpointSplitMillis);
                st.lastCheckpointSplitMillis = nowMs;
                PracticeStatsManager stats = plugin.getPracticeStatsManager();
                if (stats != null) {
                    PracticeStatsManager.PracticeUpdate update = stats.recordSector(p.getUniqueId(), getTrackName(), cpIndex, sectorMillis);
                    if (!denseCheckpoints) sendPracticeSectorFeedback(p, lapNumber, cpIndex, update);
                }
            } else if (!denseCheckpoints) {
                Map<Integer, Long> lapMap = sectorLeaderTimes.computeIfAbsent(lapNumber, k -> new HashMap<>());
                if (!lapMap.containsKey(cpIndex)) {
                    lapMap.put(cpIndex, nowMs);
                } else {
                    long gap = Math.max(0L, nowMs - lapMap.get(cpIndex));
                    String msg = plugin.msg().get("race.sector-gap", "cp", String.valueOf(cpIndex), "lap", String.valueOf(lapNumber), "player", p.getName(), "gap", formatSeconds(gap));
                    for (Player r : raceAudience(statesToPlayers())) r.sendMessage(color(msg));
                }
            }
        }

        // Pit area(s): default and per-team. Count pitstops and apply optional penalty.
        boolean insidePit = false;
        Region defaultPit = track.getPitlane();
        if (defaultPit != null && defaultPit.world() != null) {
            insidePit |= defaultPit.getBox().contains(to.toVector()) && to.getWorld().getName().equals(defaultPit.getWorldName());
        }
        // Team-specific pit
        java.util.UUID teamId = plugin.getTeamManager().getTeamByMember(p.getUniqueId()).map(es.jaie55.boatracing.team.Team::getId).orElse(null);
        Region teamPit = teamId != null ? track.getTeamPit(teamId) : null;
        if (teamPit != null && teamPit.world() != null) {
            insidePit |= teamPit.getBox().contains(to.toVector()) && to.getWorld().getName().equals(teamPit.getWorldName());
        }
        if (defaultPit != null || teamPit != null) {
            boolean wasInPit = st.wasInPit;
            boolean entering = insidePit && !wasInPit;
            boolean exiting = !insidePit && wasInPit;
            if (enablePitPenalty && entering) {
                long add = (long) Math.round(pitPenaltySeconds * 1000.0);
                st.penaltyMillis += add;
                p.sendMessage(color(plugin.pref() + plugin.msg().get("race.pit-penalty", "time", formatSeconds(add))));
                p.playSound(p.getLocation(), org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, 0.8f);
            }
            // Update state
            st.wasInPit = insidePit;
            // Count on exit edge
            if (exiting) {
                pitCount.merge(p.getUniqueId(), 1, Integer::sum);
                p.sendMessage(color(plugin.pref() + plugin.msg().get("race.pit-completed", "count", String.valueOf(pitCount.getOrDefault(p.getUniqueId(), 0)))));
                fireApiEvent(new es.jaie55.boatracing.api.event.PitStopEvent(
                        apiView(), p, pitCount.getOrDefault(p.getUniqueId(), 0), st.lap + 1));
            }
        }

        // Finish (or pit as finish) crossing only if all checkpoints collected this lap
        boolean insideFinish = finish.getBox().contains(to.toVector());
        if (from != null && !insideFinish) {
            insideFinish = Geometry.segmentIntersectsBox(from, to, finish.getBox());
        }
        boolean insideFinishOrPit = insideFinish || insidePit;
        if (insideFinishOrPit && !st.wasInFinish) {
            st.wasInFinish = true;
            boolean pitRequirementMet = true;
            if (mandatoryPitstops > 0) {
                int done = pitCount.getOrDefault(p.getUniqueId(), 0);
                pitRequirementMet = done >= mandatoryPitstops;
                if (!pitRequirementMet && insideFinish) {
                    p.sendMessage(color(plugin.pref() + plugin.msg().get("race.pit-requirement-not-met", "required", String.valueOf(mandatoryPitstops), "done", String.valueOf(done))));
                    p.playSound(p.getLocation(), org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, 0.7f);
                }
            }
            if (st.nextCheckpoint >= track.getCheckpoints().size() && pitRequirementMet) {
                // Lap finish time before mutating state
                int lapCompleted = st.lap + 1;
                long lapFinishMs = (System.currentTimeMillis() - startTime) + st.penaltyMillis;
                long lapDurationMs = Math.max(0L, lapFinishMs - st.lastLapSplitMillis);
                st.lastLapSplitMillis = lapFinishMs;
                st.lastCheckpointSplitMillis = lapFinishMs;
                st.lap++;
                st.nextCheckpoint = 0;
                st.progressOrder = nextProgressOrder();
                if (!practiceMode && plugin.getStatsManager() != null && lapDurationMs > 0) {
                    plugin.getStatsManager().updatePlayerBestLap(p.getUniqueId(), lapDurationMs, getTrackName(), totalLaps);
                }
                PracticeStatsManager.PracticeUpdate lapPracticeUpdate = null;
                if (practiceMode) {
                    PracticeStatsManager practiceStats = plugin.getPracticeStatsManager();
                    if (practiceStats != null && lapDurationMs > 0L) {
                        lapPracticeUpdate = practiceStats.recordLap(p.getUniqueId(), getTrackName(), lapDurationMs);
                    }
                }
                // Do not reset pit counter; mandatory pitstops apply for the whole race
                if (st.lap >= totalLaps) {
                    st.finished = true;
                    long now = System.currentTimeMillis();
                    st.finishTime = (now - startTime) + st.penaltyMillis;
                    Long previousBest = track.getBestTime(p.getUniqueId(), totalLaps);
                    if (!practiceMode) {
                        try { track.updateBestTime(p.getUniqueId(), st.finishTime, totalLaps); } catch (Exception ignored) { var inst = BoatRacingPlugin.getInstance(); if (inst != null) inst.getLogger().finer("updateBestTime failed: " + ignored.getMessage()); }
                    }
                    if (!practiceMode && plugin.getDiscordWebhook() != null
                            && (previousBest == null || st.finishTime < previousBest)) {
                        plugin.getDiscordWebhook().sendRecord(getTrackName(), p.getName(), st.finishTime, totalLaps);
                    }
                    if (!practiceMode && plugin.getStatsManager() != null) {
                        plugin.getStatsManager().updatePlayerBestRace(p.getUniqueId(), st.finishTime, getTrackName(), totalLaps);
                    }
                    if (practiceMode) {
                        PracticeStatsManager practiceStats = plugin.getPracticeStatsManager();
                        PracticeStatsManager.PracticeUpdate runUpdate = null;
                        if (practiceStats != null) {
                            runUpdate = practiceStats.recordRun(p.getUniqueId(), getTrackName(), st.finishTime);
                            sendPracticeRunFeedback(p, runUpdate);
                        } else {
                            p.sendMessage(color(plugin.pref() + plugin.msg().get("race.practice.run-completed", "time", formatSeconds(st.finishTime))));
                        }
                        maybeStorePracticeGhost(p, st.finishTime, runUpdate);
                        p.playSound(p.getLocation(), org.bukkit.Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.3f);
                        fireApiEvent(new es.jaie55.boatracing.api.event.PracticeFinishEvent(
                                apiView(), p, st.finishTime));
                    } else {
                        // Winner reference and gap to winner (same line)
                        Long winnerMs = lapLeaderFinishTimes.get(lapCompleted);
                        if (winnerMs == null) {
                            lapLeaderFinishTimes.put(lapCompleted, lapFinishMs);
                        }
                        String gapSuffix = "";
                        if (winnerMs != null) {
                            long gapF = Math.max(0L, lapFinishMs - winnerMs);
                            gapSuffix = plugin.msg().get("race.gap-to-winner", "gap", formatSeconds(gapF));
                        }
                        // Announce the finisher's total time to all race participants and admins (English)
                        String finMsg = plugin.msg().get("race.player-finished", "player", p.getName(), "time", formatSeconds(st.finishTime), "gap", gapSuffix);
                        for (Player r : raceAudience(statesToPlayers())) r.sendMessage(color(finMsg));
                        p.playSound(p.getLocation(), org.bukkit.Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.3f);

                        // Victory effects for the first finishers (fireworks + screen title).
                        int finishPosition = 0;
                        for (RaceState other : states.values()) if (other.finished && !other.forfeited) finishPosition++;
                        try {
                            VictoryEffects.play(plugin, p, finishPosition, getTrackName(), track);
                        } catch (Throwable ignored) {
                            plugin.getLogger().finer("Victory effects failed: " + ignored.getMessage());
                        }
                        fireApiEvent(new es.jaie55.boatracing.api.event.RaceFinishEvent(
                                apiView(), p, finishPosition, st.finishTime, st.penaltyMillis));
                    }

                    cleanupRaceVehicleForPlayer(p.getUniqueId());
                    if (!practiceMode && shouldSpectateOnFinish()) {
                        startSpectatingAfterFinish(p);
                    } else {
                        simpleScoreHiddenByBoatRacing.remove(p.getUniqueId());
                        trySimpleScoreShow(p);
                        sendParticipantBackAfterRace(p.getUniqueId(), p);
                    }

                    checkAllFinished();
                } else {
                    fireApiEvent(new es.jaie55.boatracing.api.event.LapCompleteEvent(
                            apiView(), p, lapCompleted, lapDurationMs));
                    if (practiceMode) {
                        if (lapPracticeUpdate != null) {
                            sendPracticeLapFeedback(p, lapCompleted, lapPracticeUpdate);
                        } else {
                            p.sendMessage(color(plugin.pref() + plugin.msg().get("race.lap-completed", "lap", String.valueOf(st.lap), "total", String.valueOf(totalLaps))));
                        }
                        p.playSound(p.getLocation(), org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 1.2f);
                    } else {
                        // Lap finish broadcast (always). First finisher sets baseline; others show +gap to leader
                        Long leaderLapMs = lapLeaderFinishTimes.get(lapCompleted);
                        if (leaderLapMs == null) {
                            lapLeaderFinishTimes.put(lapCompleted, lapFinishMs);
                        }
                        String gapLapSuffix = "";
                        if (leaderLapMs != null) {
                            long gap = Math.max(0L, lapFinishMs - leaderLapMs);
                            gapLapSuffix = plugin.msg().get("race.gap-to-leader", "gap", formatSeconds(gap));
                        }
                        String lapMsg = plugin.msg().get("race.lap-finished", "num", String.valueOf(lapCompleted), "player", p.getName(), "gap", gapLapSuffix);
                        for (Player r : raceAudience(statesToPlayers())) r.sendMessage(color(lapMsg));
                        p.sendMessage(color(plugin.pref() + plugin.msg().get("race.lap-completed", "lap", String.valueOf(st.lap), "total", String.valueOf(totalLaps))));
                        p.playSound(p.getLocation(), org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 1.2f);
                    }
                }
            } else {
                // Tried to finish without checkpoints or missing mandatory pitstops
                if (st.nextCheckpoint < track.getCheckpoints().size()) {
                    int remain = track.getCheckpoints().size() - st.nextCheckpoint;
                    p.sendMessage(color(plugin.pref() + plugin.msg().get("race.checkpoints-incomplete", "remain", String.valueOf(remain))));
                } else if (!pitRequirementMet && !insideFinish) {
                    // If failing pit requirement while using pit lane as finish, show a hint only when not already shown above
                    int done = pitCount.getOrDefault(p.getUniqueId(), 0);
                    p.sendMessage(color(plugin.pref() + plugin.msg().get("race.pit-requirement-not-met", "required", String.valueOf(mandatoryPitstops), "done", String.valueOf(done))));
                }
                p.playSound(p.getLocation(), org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.6f, 0.6f);
            }
        } else if (!insideFinishOrPit && st.wasInFinish) {
            st.wasInFinish = false;
        }
    }

    /**
     * Recomputes the broad-phase bounds (union of finish, pits and every checkpoint, expanded by a
     * margin) only when the track content changed, so movement checks stay cheap.
     */
    private void refreshMovementBounds() {
        Region finish = track.getFinish();
        Region pitlane = track.getPitlane();
        java.util.List<CheckpointShape> checkpoints = track.getCheckpoints();
        java.util.Map<String, Region> teamPits = track.getTeamPits();

        long signature = 1L;
        signature = 31L * signature + (finish != null ? finish.getBox().hashCode() : 7);
        signature = 31L * signature + (pitlane != null ? pitlane.getBox().hashCode() : 11);
        for (Region teamPit : teamPits.values()) {
            signature = 31L * signature + (teamPit != null ? teamPit.getBox().hashCode() : 13);
        }
        signature = 31L * signature + checkpoints.hashCode();
        if (movementBounds != null && signature == movementBoundsSignature) return;
        movementBoundsSignature = signature;

        // BoundingBox#union mutates the receiver: always work on clones so neither the finish
        // region nor a checkpoint/region box is ever expanded in memory.
        BoundingBox union = null;
        if (finish != null) union = finish.getBox().clone();
        if (pitlane != null) union = union == null ? pitlane.getBox().clone() : union.union(pitlane.getBox());
        for (Region teamPit : teamPits.values()) {
            if (teamPit == null) continue;
            union = union == null ? teamPit.getBox().clone() : union.union(teamPit.getBox());
        }
        for (CheckpointShape shape : checkpoints) {
            BoundingBox box = shapeBounds(shape);
            if (box == null) continue;
            union = union == null ? box.clone() : union.union(box);
        }
        movementBounds = union == null ? null : new BoundingBox(
                union.getMinX() - MOVEMENT_BOUNDS_MARGIN,
                union.getMinY() - MOVEMENT_BOUNDS_MARGIN,
                union.getMinZ() - MOVEMENT_BOUNDS_MARGIN,
                union.getMaxX() + MOVEMENT_BOUNDS_MARGIN,
                union.getMaxY() + MOVEMENT_BOUNDS_MARGIN,
                union.getMaxZ() + MOVEMENT_BOUNDS_MARGIN);
    }

    /** Approximate bounds of a checkpoint shape, used only for the movement broad phase. */
    private static BoundingBox shapeBounds(CheckpointShape shape) {
        if (shape instanceof Region region) return region.getBox();
        if (shape instanceof PlaneCheckpoint plane) {
            Vector center = plane.getCenter();
            double radius = plane.getHalfWidth() + plane.getHalfHeight();
            return BoundingBox.of(center, radius, radius, radius);
        }
        if (shape instanceof CheckpointGroup group) {
            BoundingBox primary = shapeBounds(group.getPrimary());
            BoundingBox union = primary == null ? null : primary.clone();
            for (CheckpointShape alternate : group.getAlternates()) {
                BoundingBox box = shapeBounds(alternate);
                if (box == null) continue;
                union = union == null ? box.clone() : union.union(box);
            }
            return union;
        }
        return null;
    }

    private void checkAllFinished() {
        for (RaceState s : states.values()) if (!s.finished) return;
        stopRace(true);
    }

    /** Returns racers who fall into the void to their last checkpoint. */
    private boolean checkVoidRescue(Player player, RaceState state) {
        if (player == null || state == null || player.isDead()) return false;
        if (!plugin.getConfig().getBoolean("racing.void-safety.enabled", true)) return false;
        double threshold = plugin.getConfig().getDouble("racing.void-safety.y", -30.0);
        double trackMinY = trackReferenceMinY();
        boolean deepTrack = Double.isFinite(trackMinY) && trackMinY <= threshold + 1.0;
        double rescueFloorY = deepTrack ? trackMinY - 16.0 : threshold;
        if (player.getLocation().getY() > rescueFloorY) return false;
        long now = System.currentTimeMillis();
        UUID playerId = player.getUniqueId();
        Long cooldown = voidRescueCooldowns.get(playerId);
        if (cooldown != null && now < cooldown) return false;

        Location target = lastCheckpointLocation(state);
        if (target == null || !isSafeRaceRespawn(target)) {
            Location start = firstStartLocation();
            target = start != null && isSafeRaceRespawn(start) ? start : null;
        }
        if (target == null || target.getWorld() == null) return false;

        voidRescueCooldowns.put(playerId, now + 3000L);
        cleanupRaceVehicleForPlayer(playerId);
        if (!teleportRacer(player, target)) {
            // A protection plugin cancelled the teleport; don't spawn an unreachable boat or spam
            // every movement event. Retry shortly if the player keeps falling.
            voidRescueCooldowns.put(playerId, now + 1000L);
            return false;
        }
        player.setFallDistance(0f);
        player.setVelocity(new Vector(0, 0, 0));
        player.setNoDamageTicks(20);
        spawnRescueVehicle(player, target);
        player.sendMessage(color(plugin.pref() + plugin.msg().get("race.void-rescue")));
        return true;
    }

    /** Teleports and verifies the player actually arrived in the target world. */
    private boolean teleportRacer(Player player, Location target) {
        if (player == null || target == null || target.getWorld() == null) return false;
        try {
            if (!player.teleport(target)) return false;
            World world = player.getWorld();
            if (world == null || !world.equals(target.getWorld())) return false;
            return player.getLocation().distanceSquared(target) <= 16.0;
        } catch (Throwable throwable) {
            plugin.getLogger().finer("Failed to teleport racer " + player.getName() + ": " + throwable.getMessage());
            return false;
        }
    }

    private Location lastCheckpointLocation(RaceState state) {
        java.util.List<CheckpointShape> checkpoints = track.getCheckpoints();
        if (checkpoints.isEmpty()) return null;
        int index = state.nextCheckpoint - 1;
        if (index < 0) {
            if (state.lap <= 0) return null;
            index = checkpoints.size() - 1;
        }
        if (index >= checkpoints.size()) index = checkpoints.size() - 1;
        return checkpointCenter(checkpoints.get(index));
    }

    private Location checkpointCenter(CheckpointShape shape) {
        if (shape instanceof CheckpointGroup group) return checkpointCenter(group.getPrimary());
        if (shape instanceof PlaneCheckpoint plane) {
            org.bukkit.World world = Bukkit.getWorld(plane.worldName());
            if (world == null) return null;
            org.bukkit.util.Vector center = plane.getCenter();
            return new Location(world, center.getX(), center.getY() + 0.5, center.getZ());
        }
        if (shape instanceof Region region) {
            org.bukkit.World world = Bukkit.getWorld(region.worldName());
            if (world == null) return null;
            org.bukkit.util.BoundingBox box = region.getBox();
            return new Location(world,
                    (box.getMinX() + box.getMaxX()) / 2.0,
                    box.getMinY() + 0.5,
                    (box.getMinZ() + box.getMaxZ()) / 2.0);
        }
        return null;
    }

    private Location firstStartLocation() {
        java.util.List<TrackConfig.StartSlot> starts = track.getStarts();
        if (starts.isEmpty()) return null;
        TrackConfig.StartSlot start = starts.get(0);
        org.bukkit.World world = Bukkit.getWorld(start.world);
        return world == null ? null : new Location(world, start.x, start.y, start.z, (float) start.yaw, 0f);
    }

    private void spawnRescueVehicle(Player player, Location location) {
        if (location.getWorld() == null) return;
        String selectedBoat = plugin.getTeamManager()
                .getTeamByMember(player.getUniqueId())
                .map(team -> team.getBoatType(player.getUniqueId()))
                .orElse(Material.OAK_BOAT.name());
        String normalizedBoat = normalizeBoatMaterialName(selectedBoat);
        boolean chest = normalizedBoat.contains("_CHEST_");
        org.bukkit.entity.Vehicle spawned = spawnRaceVehicle(location.getWorld(), location, normalizedBoat, chest);
        if (spawned == null) return;
        applyBoatVariantReliably(spawned, normalizedBoat);
        registerRaceVehicle(player.getUniqueId(), spawned);
        if (!spawned.addPassenger(player)) {
            SchedulerCompat.runNow(plugin, () -> {
                if (spawned.isValid() && player.isOnline() && !player.isInsideVehicle()) spawned.addPassenger(player);
            });
        }
    }

    private World trackWorld() {
        if (track == null) return null;
        Region finish = track.getFinish();
        if (finish != null && finish.getWorldName() != null) {
            World world = Bukkit.getWorld(finish.getWorldName());
            if (world != null) return world;
        }
        for (TrackConfig.StartSlot start : track.getStarts()) {
            if (start == null || start.world == null) continue;
            World world = Bukkit.getWorld(start.world);
            if (world != null) return world;
        }
        for (CheckpointShape shape : track.getCheckpoints()) {
            if (shape == null || shape.worldName() == null) continue;
            World world = Bukkit.getWorld(shape.worldName());
            if (world != null) return world;
        }
        return null;
    }

    private boolean isBoatEntity(Entity entity) {
        if (entity == null) return false;
        String type = entity.getType().name();
        return type.endsWith("BOAT") || type.endsWith("RAFT");
    }

    private Entity trackedRaceVehicle(UUID playerId) {
        if (playerId == null) return null;
        UUID vehicleId = raceVehicleByPlayer.get(playerId);
        return vehicleId == null ? null : Bukkit.getEntity(vehicleId);
    }

    private Location raceVehicleLocation(UUID playerId) {
        Entity vehicle = trackedRaceVehicle(playerId);
        if (vehicle == null || !vehicle.isValid() || vehicle.getWorld() == null || !isBoatEntity(vehicle)) {
            return null;
        }
        return vehicle.getLocation().clone();
    }

    /**
     * Lowest configured Y of the track (starts, finish and checkpoints). Tracks can legitimately
     * be built below the normal void-safety threshold (for example y=-60 with threshold -30),
     * in which case the base void rescue ignores the threshold for that track.
     */
    private double trackReferenceMinY() {
        if (track == null) return Double.NaN;
        double minY = Double.MAX_VALUE;
        for (TrackConfig.StartSlot start : track.getStarts()) {
            if (start != null) minY = Math.min(minY, start.y);
        }
        Region finish = track.getFinish();
        if (finish != null) minY = Math.min(minY, finish.getBox().getMinY());
        for (CheckpointShape shape : track.getCheckpoints()) {
            BoundingBox box = shapeBounds(shape);
            if (box != null) minY = Math.min(minY, box.getMinY());
        }
        return minY == Double.MAX_VALUE ? Double.NaN : minY;
    }

    private boolean isSafeRaceRespawn(Location location) {
        if (location == null || location.getWorld() == null) return false;
        if (!Double.isFinite(location.getX()) || !Double.isFinite(location.getY())
                || !Double.isFinite(location.getZ())) return false;
        if (plugin.getConfig().getBoolean("racing.void-safety.enabled", true)) {
            double threshold = plugin.getConfig().getDouble("racing.void-safety.y", -30.0);
            double trackMinY = trackReferenceMinY();
            if (Double.isFinite(trackMinY) && trackMinY <= threshold + 1.0) {
                // Track is built below the normal void threshold: mirror checkVoidRescue and
                // only reject locations that fell far below the track itself.
                if (location.getY() < trackMinY - 16.0) return false;
            } else if (location.getY() <= threshold + 1.0) {
                return false;
            }
        }
        return true;
    }

    private Location raceRespawnLocation(Player player, RaceState state) {
        World raceWorld = trackWorld();
        UUID playerId = player == null ? null : player.getUniqueId();
        Location vehicleLoc = raceVehicleLocation(playerId);
        if (vehicleLoc != null && vehicleLoc.getWorld() != null
                && (raceWorld == null || raceWorld.equals(vehicleLoc.getWorld()))
                && isSafeRaceRespawn(vehicleLoc)) {
            return vehicleLoc;
        }
        if (player != null && player.getWorld() != null
                && (raceWorld == null || raceWorld.equals(player.getWorld()))
                && isSafeRaceRespawn(player.getLocation())) {
            return player.getLocation().clone();
        }
        Location checkpoint = lastCheckpointLocation(state);
        if (checkpoint != null && checkpoint.getWorld() != null
                && (raceWorld == null || raceWorld.equals(checkpoint.getWorld()))
                && isSafeRaceRespawn(checkpoint)) {
            return checkpoint.clone();
        }
        Location start = firstStartLocation();
        if (start != null && start.getWorld() != null) return start;
        return null;
    }

    private void applyRacerDeathProtection(org.bukkit.event.entity.PlayerDeathEvent event) {
        if (event == null) return;
        try {
            event.setKeepInventory(true);
            event.setKeepLevel(true);
            event.setShouldDropExperience(false);
            event.setDroppedExp(0);
            if (event.getDrops() != null) event.getDrops().clear();
        } catch (Throwable ignored) {
        }
    }

    /**
     * Handles a racer dying mid-race: keeps their inventory/level and remembers the race boat
     * location so they respawn in the race world instead of the bed/world spawn (which used to
     * leave racers in the wrong world when the track is in another world). Deaths during the
     * pre-race countdown are also protected: the player is withdrawn from the countdown and
     * respawns at the location they would have been returned to.
     */
    public boolean onRacerDeath(Player player, org.bukkit.event.entity.PlayerDeathEvent event) {
        if (player == null) return false;
        UUID id = player.getUniqueId();
        boolean countdownDeath = !running && isCountdownLocked(id);
        RaceState state = running ? states.get(id) : null;
        if (running && (state == null || state.finished || state.forfeited)) return false;
        if (!running && !countdownDeath) return false;
        applyRacerDeathProtection(event);
        if (countdownDeath) {
            Location current = player.getLocation().clone();
            Location target = resolveExitRespawnTarget(id, current, true);
            if (target == null || target.getWorld() == null) target = current;
            pendingDeathRespawns.put(id, target);
            countdownLockedParticipants.remove(id);
            countdownWithdrawnParticipants.add(id);
            cleanupRaceVehicleDeferred(id);
            if (countdownLockedParticipants.isEmpty()) abortEmptyCountdown();
            return true;
        }
        Location target = raceRespawnLocation(player, state);
        if (target == null || target.getWorld() == null) return false;
        pendingDeathRespawns.put(id, target);
        return true;
    }

    /** Overrides the respawn location to the race world/boat and re-mounts the racer afterwards. */
    public boolean onRacerRespawn(org.bukkit.event.player.PlayerRespawnEvent event) {
        if (event == null || event.getPlayer() == null) return false;
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        Location target = pendingDeathRespawns.get(id);
        if (target == null) return false;
        target = target.clone();
        RaceState state = states.get(id);
        boolean activeRace = running && state != null && !state.finished && !state.forfeited;
        if (!activeRace) {
            // Race stopped/forfeited while the player was on the death screen: respawn where
            // they were returned to, not at the bed/world spawn in a possibly wrong world.
            pendingDeathRespawns.remove(id);
            if (target.getWorld() == null) return false;
            event.setRespawnLocation(target);
            clearRecoveryFor(id);
            return true;
        }
        World raceWorld = trackWorld();
        if (target.getWorld() == null && raceWorld != null) target.setWorld(raceWorld);
        if (target.getWorld() == null) {
            pendingDeathRespawns.remove(id);
            return false;
        }
        if (raceWorld != null && !raceWorld.equals(target.getWorld())) {
            target.setWorld(raceWorld);
        }
        event.setRespawnLocation(target);
        SchedulerCompat.runLater(plugin, () -> restoreRacerAfterDeath(player), 1L);
        return true;
    }

    private boolean isActiveRacer(UUID playerId) {
        if (playerId == null || !running) return false;
        RaceState state = states.get(playerId);
        return state != null && !state.finished && !state.forfeited;
    }

    private void restoreRacerAfterDeath(Player player) {
        if (player == null || !player.isOnline()) return;
        UUID id = player.getUniqueId();
        Location fallback = pendingDeathRespawns.remove(id);
        if (fallback == null) return;
        RaceState state = states.get(id);
        if (!running || state == null || state.finished || state.forfeited) return;
        World raceWorld = trackWorld();
        Location target = raceRespawnLocation(player, state);
        if (target == null) target = fallback;
        target = target.clone();
        if (target.getWorld() == null && raceWorld != null) {
            target.setWorld(raceWorld);
        }
        if (target.getWorld() == null) return;
        if (raceWorld != null && !raceWorld.equals(target.getWorld())) {
            target.setWorld(raceWorld);
        }
        Entity vehicle = trackedRaceVehicle(id);
        boolean existingBoat = vehicle != null && vehicle.isValid() && isBoatEntity(vehicle)
                && vehicle.getWorld() != null
                && (raceWorld == null || raceWorld.equals(vehicle.getWorld()))
                && isSafeRaceRespawn(vehicle.getLocation());
        if (!existingBoat) {
            cleanupRaceVehicleForPlayer(id);
            if (!teleportRacer(player, target)) {
                retryRestoreAfterDeath(player, id, 2);
                return;
            }
            resetRacerAfterRespawn(player);
            spawnRescueVehicle(player, target);
            return;
        }
        if (player.isInsideVehicle() && !vehicle.equals(player.getVehicle())) {
            Entity oldVehicle = player.getVehicle();
            if (oldVehicle != null) {
                try { oldVehicle.removePassenger(player); } catch (Throwable ignored) { }
            }
        }
        Location boatLocation = vehicle.getLocation().clone();
        if (!teleportRacer(player, boatLocation)) {
            retryRestoreAfterDeath(player, id, 2);
            return;
        }
        resetRacerAfterRespawn(player);
        if (!vehicle.addPassenger(player)) {
            SchedulerCompat.runLater(plugin, () -> {
                if (!isActiveRacer(id) || !player.isOnline() || !vehicle.isValid() || player.isInsideVehicle()) return;
                if (teleportRacer(player, vehicle.getLocation().clone())) {
                    resetRacerAfterRespawn(player);
                    vehicle.addPassenger(player);
                }
            }, 1L);
        }
    }

    /** Retries a cancelled death-respawn teleport before falling back to a fresh rescue boat. */
    private void retryRestoreAfterDeath(Player player, UUID id, int retriesLeft) {
        if (retriesLeft <= 0 || !isActiveRacer(id)) return;
        SchedulerCompat.runLater(plugin, () -> {
            if (!isActiveRacer(id) || player == null || !player.isOnline()) return;
            RaceState state = states.get(id);
            if (state == null) return;
            World raceWorld = trackWorld();
            Entity vehicle = trackedRaceVehicle(id);
            boolean existingBoat = vehicle != null && vehicle.isValid() && isBoatEntity(vehicle)
                    && vehicle.getWorld() != null
                    && (raceWorld == null || raceWorld.equals(vehicle.getWorld()))
                    && isSafeRaceRespawn(vehicle.getLocation());
            if (existingBoat) {
                if (player.isInsideVehicle() && vehicle.equals(player.getVehicle())) return;
                if (teleportRacer(player, vehicle.getLocation().clone())) {
                    resetRacerAfterRespawn(player);
                    if (!vehicle.equals(player.getVehicle())) {
                        if (player.isInsideVehicle()) {
                            Entity oldVehicle = player.getVehicle();
                            if (oldVehicle != null) {
                                try { oldVehicle.removePassenger(player); } catch (Throwable ignored) { }
                            }
                        }
                        vehicle.addPassenger(player);
                    }
                    return;
                }
                retryRestoreAfterDeath(player, id, retriesLeft - 1);
                return;
            }
            Location target = raceRespawnLocation(player, state);
            if (target == null) {
                retryRestoreAfterDeath(player, id, retriesLeft - 1);
                return;
            }
            if (teleportRacer(player, target)) {
                resetRacerAfterRespawn(player);
                spawnRescueVehicle(player, target);
            } else {
                retryRestoreAfterDeath(player, id, retriesLeft - 1);
            }
        }, 1L);
    }

    /** Resolves where a dead racer should respawn once the race/countdown teardown returns players. */
    private Location resolveExitRespawnTarget(UUID playerId, Location fallback, boolean rejectedPath) {
        if (playerId == null) return fallback;
        Location prev = preLobbyLocations.get(playerId);
        Location lobby = getLobbyLocation();
        if (rejectedPath) {
            if (lobbyReturnAfterEnd || lobby == null) {
                return prev != null && prev.getWorld() != null ? prev.clone() : fallback;
            }
            if (lobby.getWorld() == null) return fallback;
            Long existingExpiresAt = preLobbyBackExpiresAt.get(playerId);
            if (existingExpiresAt != null && existingExpiresAt > System.currentTimeMillis()) return fallback;
            return lobby.clone();
        }
        if (lobbyReturnAfterEnd) {
            return prev != null && prev.getWorld() != null ? prev.clone() : fallback;
        }
        if (lobby != null && lobby.getWorld() != null) {
            Long existingExpiresAt = preLobbyBackExpiresAt.get(playerId);
            if (existingExpiresAt != null && existingExpiresAt > System.currentTimeMillis()) return fallback;
            return lobby.clone();
        }
        return fallback;
    }

    private void preparePendingDeathRespawnsForRaceExit() {
        if (pendingDeathRespawns.isEmpty()) return;
        for (Map.Entry<UUID, Location> entry : new ArrayList<>(pendingDeathRespawns.entrySet())) {
            Location fallback = entry.getValue();
            Location target = resolveExitRespawnTarget(entry.getKey(), fallback, false);
            if (target != null && target.getWorld() != null) entry.setValue(target);
        }
    }

    private void preparePendingDeathRespawnForExit(UUID playerId) {
        if (playerId == null) return;
        Location fallback = pendingDeathRespawns.get(playerId);
        if (fallback == null) return;
        Location target = resolveExitRespawnTarget(playerId, fallback, false);
        if (target != null && target.getWorld() != null) pendingDeathRespawns.put(playerId, target);
    }

    private void resetRacerAfterRespawn(Player player) {
        if (player == null) return;
        try {
            player.setFallDistance(0f);
            player.setVelocity(new Vector(0, 0, 0));
            player.setFireTicks(0);
            player.setNoDamageTicks(40);
            player.setRemainingAir(player.getMaximumAir());
        } catch (Throwable ignored) {
        }
    }

    /** Ends the race when it exceeds the configured maximum duration. */
    private void enforceTimeLimit(int minutes) {
        if (!running) return;
        for (RaceState state : states.values()) {
            if (state.finished) continue;
            state.forfeited = true;
            state.finished = true;
        }
        broadcast(color(plugin.msg().get("race.time-limit", "minutes", String.valueOf(minutes))));
        stopRace(true);
    }

    // --- Spectators ---

    public boolean isSpectating(Player player) {
        return player != null && spectators.containsKey(player.getUniqueId());
    }

    private void registerSpectatorRecovery(Player player, SpectatorState state) {
        if (player == null || state == null || plugin.getCrashRecoveryStore() == null) return;
        UUID playerId = player.getUniqueId();
        try {
            if (!plugin.getCrashRecoveryStore().hasPending(playerId)
                    && state.previousLocation != null && state.previousLocation.getWorld() != null) {
                java.util.Map<UUID, Location> homes = new java.util.HashMap<>();
                homes.put(playerId, state.previousLocation.clone());
                plugin.getCrashRecoveryStore().persist(homes, getTrackName());
                state.recoveryLocationCreated = true;
            }
            if (state.previousMode != null) {
                plugin.getCrashRecoveryStore().persistMode(playerId, state.previousMode);
                state.recoveryModeStored = true;
            }
        } catch (Throwable throwable) {
            plugin.getLogger().finer("Failed to persist spectator recovery for " + player.getName() + ": " + throwable.getMessage());
        }
    }

    private void clearSpectatorRecovery(UUID playerId, SpectatorState state) {
        if (playerId == null || state == null || plugin.getCrashRecoveryStore() == null) return;
        try {
            if (state.recoveryLocationCreated) {
                plugin.getCrashRecoveryStore().remove(playerId);
            } else if (state.recoveryModeStored) {
                plugin.getCrashRecoveryStore().clearMode(playerId);
            }
        } catch (Throwable ignored) {
        }
    }

    /** Puts the player in spectator mode to watch this race. */
    public boolean spectate(Player player) {
        if (player == null || !running) return false;
        if (isSpectating(player)) return false;
        UUID playerId = player.getUniqueId();
        if (isCountdownLocked(playerId)) return false;
        if (isRegistering() && registered.contains(playerId)) return false;
        if (isParticipant(playerId) && !isLiveFinished(playerId)) return false;
        for (RaceManager other : plugin.getAllRaceManagers()) {
            if (other == null || other == this) continue;
            if (other.isSpectating(player)) return false;
            if (other.isCountdownActive() && other.isCountdownLocked(playerId)) return false;
            if (other.isRegistering() && other.getRegistered().contains(playerId)) return false;
            if (other.isRunning() && other.isParticipant(playerId) && !other.isLiveFinished(playerId)) return false;
        }

        SpectatorState s = new SpectatorState();
        s.previousLocation = player.getLocation().clone();
        s.previousMode = player.getGameMode();
        spectators.put(playerId, s);
        registerSpectatorRecovery(player, s);

        player.setGameMode(org.bukkit.GameMode.SPECTATOR);
        Player target = pickSpectatorTarget();
        if (target != null && !target.getUniqueId().equals(player.getUniqueId())) {
            player.teleport(target.getLocation());
        }
        player.sendMessage(color(plugin.pref() + plugin.msg().get("race.spectate.joined", "track", getTrackName(), "label", "boatracing")));
        player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_ENDERMAN_TELEPORT, 0.7f, 1.0f);
        plugin.getLogger().fine("Player " + player.getName() + " started spectating track " + getTrackName() + ".");
        return true;
    }

    /** Removes spectator mode and optionally returns the player to their previous location. */
    public boolean stopSpectating(Player player, boolean teleportBack) {
        if (player == null) return false;
        UUID playerId = player.getUniqueId();
        SpectatorState s = spectators.remove(playerId);
        if (s == null) return false;
        if (s.followTask != null) s.followTask.cancel();
        plugin.getLogger().fine("Player " + player.getName() + " stopped spectating track " + getTrackName() + ".");
        if (player.isOnline()) {
            if (s.previousMode != null) player.setGameMode(s.previousMode);
            if (teleportBack && s.previousLocation != null && s.previousLocation.getWorld() != null) {
                try {
                    player.teleport(s.previousLocation);
                } catch (Throwable throwable) {
                    plugin.getLogger().finer("Failed to teleport spectator " + player.getName() + " back: " + throwable.getMessage());
                }
            }
            player.sendMessage(color(plugin.pref() + plugin.msg().get("race.spectate.left")));
        }
        clearSpectatorRecovery(playerId, s);
        return true;
    }

    /** Cleans up player/session state when a player disconnects mid-race or during registration. */
    public void onPlayerQuit(UUID playerId) {
        if (playerId == null) return;

        // Keep a pending respawn target alive through a quit on the death screen when the race
        // has already been torn down (the normal recovery entry may have been consumed then).
        Location pendingDeath = pendingDeathRespawns.remove(playerId);
        if (pendingDeath != null && pendingDeath.getWorld() != null
                && plugin.getCrashRecoveryStore() != null
                && !plugin.getCrashRecoveryStore().hasPending(playerId)) {
            java.util.Map<UUID, Location> homes = new java.util.HashMap<>();
            homes.put(playerId, pendingDeath.clone());
            plugin.getCrashRecoveryStore().persist(homes, getTrackName());
        }

        // Registered lobby disconnect: remove from the roster and persist the original location
        // so a later cancel/restart cannot strand the player at the lobby with no way back.
        if (registering && registered.remove(playerId)) {
            persistAndDiscardPreLobby(playerId);
        }

        // Countdown disconnect: unlock the quitting UUID (otherwise VehicleExitEvent would cancel
        // the server's quit dismount) and remove its grid boat after the disconnect completes.
        if (isCountdownLocked(playerId)) {
            countdownLockedParticipants.remove(playerId);
            countdownWithdrawnParticipants.add(playerId);
            persistAndDiscardPreLobby(playerId);
            cleanupRaceVehicleDeferred(playerId);
            if (countdownLockedParticipants.isEmpty()) abortEmptyCountdown();
        }

        SpectatorState s = spectators.remove(playerId);
        if (s != null && s.followTask != null) s.followTask.cancel();
        if (s != null) {
            Player quitting = Bukkit.getPlayer(playerId);
            if (quitting != null && s.previousMode != null && quitting.getGameMode() == org.bukkit.GameMode.SPECTATOR) {
                quitting.setGameMode(s.previousMode);
            }
            if (s.previousLocation != null && s.previousLocation.getWorld() != null
                    && plugin.getCrashRecoveryStore() != null
                    && !plugin.getCrashRecoveryStore().hasPending(playerId)) {
                java.util.Map<UUID, Location> homes = new java.util.HashMap<>();
                homes.put(playerId, s.previousLocation);
                plugin.getCrashRecoveryStore().persist(homes, getTrackName());
            }
            if (s.previousMode != null && plugin.getCrashRecoveryStore() != null) {
                try {
                    plugin.getCrashRecoveryStore().persistMode(playerId, s.previousMode);
                } catch (Throwable ignored) {
                }
            }
        }

        // Disconnecting racers count as DNF so the race can keep going and results stay accurate.
        if (running) {
            RaceState state = states.get(playerId);
            if (state != null && !state.finished) {
                state.forfeited = true;
                state.finished = true;
                persistAndDiscardPreLobby(playerId);
                cleanupRaceVehicleDeferred(playerId);
                if (!practiceMode) {
                    broadcast(color(plugin.msg().get("race.dnf", "player", resolveResultName(playerId))));
                }
                // Defer finalization: if this was the last racer, stopRace/sendParticipantsBack
                // must not teleport the quitting player or touch recovery during PlayerQuitEvent.
                try {
                    SchedulerCompat.runNow(plugin, () -> {
                        if (plugin.isEnabled() && running) checkAllFinished();
                    });
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** Keeps a quitting player's original location in crash recovery, then drops lobby mappings. */
    private void persistAndDiscardPreLobby(UUID playerId) {
        if (playerId == null) return;
        Location prev = preLobbyLocations.remove(playerId);
        preLobbyBackExpiresAt.remove(playerId);
        cancelBackExpiryTask(playerId);
        if (prev != null && prev.getWorld() != null && plugin.getCrashRecoveryStore() != null) {
            java.util.Map<UUID, Location> homes = new java.util.HashMap<>();
            homes.put(playerId, prev.clone());
            plugin.getCrashRecoveryStore().persist(homes, getTrackName());
        }
    }

    private void clearSpectators(boolean teleportBack) {
        for (UUID id : new ArrayList<>(spectators.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                stopSpectating(p, teleportBack);
            } else {
                SpectatorState s = spectators.remove(id);
                if (s != null && s.followTask != null) s.followTask.cancel();
            }
        }
    }

    private boolean shouldSpectateOnFinish() {
        String mode = plugin.getConfig().getString("racing.spectate-on-finish.mode", "off");
        return mode != null && !"off".equalsIgnoreCase(mode);
    }

    private void startSpectatingAfterFinish(Player player) {
        SpectatorState s = new SpectatorState();
        s.previousLocation = player.getLocation().clone();
        s.previousMode = player.getGameMode();
        spectators.put(player.getUniqueId(), s);
        registerSpectatorRecovery(player, s);

        player.setGameMode(org.bukkit.GameMode.SPECTATOR);
        Player target = pickSpectatorTarget();
        if (target != null && !target.getUniqueId().equals(player.getUniqueId())) {
            player.teleport(target.getLocation());
        }
        if ("follow".equalsIgnoreCase(plugin.getConfig().getString("racing.spectate-on-finish.mode", "off"))) {
            startFollowTask(player);
        }
        player.sendMessage(color(plugin.pref() + plugin.msg().get("race.spectate.auto")));
    }

    private void startFollowTask(Player player) {
        SpectatorState s = spectators.get(player.getUniqueId());
        if (s == null) return;
        int period = Math.max(2, plugin.getConfig().getInt("racing.spectate-on-finish.follow-interval-ticks", 10));
        s.followTask = SchedulerCompat.runTimer(plugin, () -> {
            if (!running || !player.isOnline() || !isSpectating(player)) {
                stopSpectating(player, true);
                return;
            }
            Player target = pickSpectatorTarget();
            if (target != null && target.isOnline() && player.getWorld().equals(target.getWorld())) {
                player.teleport(target.getLocation());
            }
        }, period, period);
    }

    private Player pickSpectatorTarget() {
        Player best = null;
        int bestPosition = Integer.MAX_VALUE;
        for (Map.Entry<UUID, RaceState> e : states.entrySet()) {
            if (e.getValue().finished) continue;
            Player candidate = Bukkit.getPlayer(e.getKey());
            if (candidate == null || !candidate.isOnline()) continue;
            int position = getLivePosition(e.getKey());
            if (position < bestPosition) {
                bestPosition = position;
                best = candidate;
            }
        }
        if (best != null) return best;
        for (UUID id : states.keySet()) {
            Player candidate = Bukkit.getPlayer(id);
            if (candidate != null && candidate.isOnline()) return candidate;
        }
        return null;
    }

    /** Stores pre-race locations so a crash mid-race can return players on their next join. */
    private void persistRecoveryLocations(Collection<Player> participants) {
        if (plugin.getCrashRecoveryStore() == null) return;
        Map<UUID, Location> homes = new HashMap<>();
        for (Player participant : participants) {
            if (participant == null) continue;
            Location home = preLobbyLocations.get(participant.getUniqueId());
            if (home == null) home = plugin.getCrashRecoveryStore().peek(participant.getUniqueId());
            if (home != null && home.getWorld() != null) homes.put(participant.getUniqueId(), home);
        }
        if (homes.isEmpty()) return;
        plugin.getCrashRecoveryStore().persist(homes, getTrackName());
    }

    /** Reloads the race economy settings from config. */
    private void refreshRaceEconomySettings() {
        es.jaie55.boatracing.integrations.VaultEconomy economy = plugin.getVaultEconomy();
        raceEconomyEnabled = plugin.getConfig().getBoolean("race.economy.enabled", false)
                && economy != null && economy.isEnabled();
        raceEntryFee = Math.max(0.0, plugin.getConfig().getDouble("race.economy.entry-fee", 0.0));
        raceRefundOnCancel = plugin.getConfig().getBoolean("race.economy.refund-on-cancel", true);
    }

    /** Charges the entry fee once per race; returns the participants that could not pay. */
    private List<Player> chargeEntryFees(Collection<Player> participants, boolean practice) {
        refreshRaceEconomySettings();
        List<Player> denied = new ArrayList<>();
        if (practice || participants == null || !raceEconomyEnabled || raceEntryFee <= 0) return denied;
        es.jaie55.boatracing.integrations.VaultEconomy economy = plugin.getVaultEconomy();
        for (Player participant : participants) {
            if (participant == null) continue;
            UUID id = participant.getUniqueId();
            if (raceEntryPaid.containsKey(id)) continue;
            if (economy.withdraw(participant, raceEntryFee)) {
                raceEntryPaid.put(id, raceEntryFee);
                participant.sendMessage(color(plugin.msg().get("race.economy.entry-charged", "fee", economy.format(raceEntryFee))));
            } else {
                denied.add(participant);
                participant.sendMessage(color(plugin.msg().get("race.economy.entry-denied", "fee", economy.format(raceEntryFee))));
            }
        }
        return denied;
    }

    /** Pays the configured prize for each finishing position. */
    private void awardRacePrizes(List<Map.Entry<UUID, RaceState>> finishers) {
        if (practiceMode || finishers == null || finishers.isEmpty() || !raceEconomyEnabled) return;
        es.jaie55.boatracing.integrations.VaultEconomy economy = plugin.getVaultEconomy();
        if (economy == null || !economy.isEnabled()) return;
        int pos = 1;
        for (Map.Entry<UUID, RaceState> entry : finishers) {
            double prize = plugin.getConfig().getDouble("race.economy.prizes." + pos, 0.0);
            if (prize > 0 && economy.deposit(Bukkit.getOfflinePlayer(entry.getKey()), prize)) {
                Player online = Bukkit.getPlayer(entry.getKey());
                if (online != null) {
                    online.sendMessage(color(plugin.msg().get("race.economy.prize",
                            "amount", economy.format(prize), "pos", String.valueOf(pos))));
                }
            }
            pos++;
        }
    }

    /** Refunds and forgets the entry fee for one player, if any. */
    private void refundEntryFee(UUID playerId) {
        if (playerId == null) return;
        Double amount = raceEntryPaid.get(playerId);
        if (amount == null) return;
        if (amount <= 0) {
            raceEntryPaid.remove(playerId);
            return;
        }
        es.jaie55.boatracing.integrations.VaultEconomy economy = plugin.getVaultEconomy();
        if (economy == null || !economy.isEnabled()) return;
        if (!economy.deposit(Bukkit.getOfflinePlayer(playerId), amount)) return;
        raceEntryPaid.remove(playerId);
        Player online = Bukkit.getPlayer(playerId);
        if (online != null) {
            online.sendMessage(color(plugin.msg().get("race.economy.refund", "amount", economy.format(amount))));
        }
    }

    /** Refunds all entry fees paid for the cancelled race. */
    private void refundEntryFees() {
        if (raceEntryPaid.isEmpty()) return;
        for (UUID id : new ArrayList<>(raceEntryPaid.keySet())) refundEntryFee(id);
    }

    private boolean startRaceSafely(List<Player> participants, boolean practice) {
        try {
            startRace(participants, practice);
            return true;
        } catch (Throwable throwable) {
            plugin.getLogger().warning("Failed to start race on " + getTrackName() + ": " + throwable.getMessage());
            running = false;
            partyMode = false;
            preStartPenalties.clear();
            refundEntryFees();
            stopRaceReplayCapture(true);
            cleanupRaceVehicles();
            clearSpectators(true);
            for (Player participant : participants) {
                if (participant != null) sendRejectedParticipantBack(participant);
            }
            stopScoreboard();
            clearPracticeSessionState();
            states.clear();
            registered.clear();
            return false;
        }
    }

    public void announceResults() {
        if (states.isEmpty()) return;
        List<Map.Entry<UUID, RaceState>> list = new ArrayList<>(states.entrySet());
        list.sort(Comparator.comparingLong(e -> timeFor(e.getValue())));

        List<Map.Entry<UUID, RaceState>> finishers = new ArrayList<>();
        List<Map.Entry<UUID, RaceState>> forfeitedEntries = new ArrayList<>();
        for (Map.Entry<UUID, RaceState> e : list) {
            if (e.getValue().forfeited) forfeitedEntries.add(e);
            else finishers.add(e);
        }

        Collection<Player> recipients;
        if (practiceMode) {
            Player runner = practicePlayer();
            if (runner == null || !runner.isOnline()) {
                recipients = statesToPlayers();
            } else {
                recipients = Collections.singletonList(runner);
            }
        } else {
            recipients = new ArrayList<>(Bukkit.getOnlinePlayers());
        }

        // Persist winner stats for placeholders/holograms (only for finishers, not forfeited)
        if (!practiceMode && !finishers.isEmpty() && plugin.getStatsManager() != null) {
            java.util.List<UUID> finishOrder = new java.util.ArrayList<>();
            for (Map.Entry<UUID, RaceState> e : finishers) finishOrder.add(e.getKey());
            plugin.getStatsManager().recordPlayerPositions(finishOrder);

            UUID winner = finishers.get(0).getKey();
            plugin.getStatsManager().addPlayerWin(winner);
            plugin.getTeamManager().getTeamByMember(winner).ifPresent(t -> plugin.getStatsManager().addTeamWin(t.getId()));
            storeRaceReplayWinner(finishers.get(0).getValue(), winner);
        }
        awardRacePrizes(finishers);

        for (Player p : recipients) p.sendMessage(color(plugin.msg().get("race.results.header")));

        int pos = 1;
        for (Map.Entry<UUID, RaceState> e : finishers) {
            UUID id = e.getKey();
            String name = resolveResultName(id);
            RaceState s = e.getValue();
            long t = timeFor(s);

            String penaltyStr = s.penaltyMillis > 0 ? " &7(+" + formatSeconds(s.penaltyMillis) + " penalty)" : "";
            String msgKey = switch (pos) {
                case 1 -> "race.results.first";
                case 2 -> "race.results.second";
                case 3 -> "race.results.third";
                default -> "race.results.other";
            };
            String line = plugin.msg().get(msgKey, "pos", String.valueOf(pos), "player", name, "time", formatSeconds(t), "penalty", penaltyStr);

            pos++;
            for (Player p : recipients) p.sendMessage(color(line));
        }

        for (Map.Entry<UUID, RaceState> e : forfeitedEntries) {
            String name = resolveResultName(e.getKey());
            String line = plugin.msg().get("race.results.forfeited", "player", name);
            for (Player p : recipients) p.sendMessage(color(line));
        }

        // Distribute rewards (only for finishers, not forfeited)
        if (!practiceMode) {
            try {
                es.jaie55.boatracing.reward.RewardManager rm = plugin.getRewardManager();
                if (rm != null && rm.isEnabled(track)) {
                    String trackName = getTrackName();
                    List<Map.Entry<UUID, Long>> results = new ArrayList<>();
                    for (Map.Entry<UUID, RaceState> e : finishers) {
                        results.add(new AbstractMap.SimpleEntry<>(e.getKey(), timeFor(e.getValue())));
                    }
                    rm.giveRewards(results, trackName, totalLaps, track);
                }
            } catch (Exception ex) {
                plugin.getLogger().warning("Failed to distribute rewards: " + ex.getMessage());
            }
        }

        // Discord webhook summary (races only).
        if (!practiceMode && plugin.getDiscordWebhook() != null) {
            java.util.List<String> lines = new ArrayList<>();
            int rank = 1;
            for (Map.Entry<UUID, RaceState> e : finishers) {
                lines.add(rank + ". " + resolveResultName(e.getKey()) + " - " + formatSeconds(timeFor(e.getValue())));
                rank++;
            }
            for (Map.Entry<UUID, RaceState> e : forfeitedEntries) {
                lines.add("DNF " + resolveResultName(e.getKey()));
            }
            plugin.getDiscordWebhook().sendRaceResults(getTrackName(), totalLaps, lines);
        }
    }

    private String resolveResultName(UUID id) {
        Player online = Bukkit.getPlayer(id);
        if (online != null) {
            return safeRenderName(online);
        }
        String name = safeOfflineName(Bukkit.getOfflinePlayer(id));
        return (name != null && !name.isEmpty()) ? name : id.toString().substring(0, 8);
    }

    private String safeOfflineName(org.bukkit.OfflinePlayer target) {
        if (target == null) return null;
        Player online = target.getPlayer();
        if (online != null && online.getName() != null && !online.getName().isBlank()) {
            return online.getName();
        }
        try {
            java.lang.reflect.Method getPlayerProfile = target.getClass().getMethod("getPlayerProfile");
            Object profile = getPlayerProfile.invoke(target);
            if (profile != null) {
                java.lang.reflect.Method getName = profile.getClass().getMethod("getName");
                Object rawName = getName.invoke(profile);
                if (rawName instanceof String profileName && !profileName.isBlank()) {
                    return profileName;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private long timeFor(RaceState s) {
        if (s.finishTime >= 0) return s.finishTime;
        return (System.currentTimeMillis() - startTime) + s.penaltyMillis;
    }

    private long nextProgressOrder() {
        return ++progressOrderCounter;
    }

    private int compareRaceEntries(Map.Entry<UUID, RaceState> a, Map.Entry<UUID, RaceState> b) {
        RaceState sa = a.getValue();
        RaceState sb = b.getValue();

        if (sa.forfeited != sb.forfeited) return sa.forfeited ? 1 : -1;
        if (!sa.forfeited && sa.finished && sb.finished) {
            int byFinish = Long.compare(sa.finishTime, sb.finishTime);
            if (byFinish != 0) return byFinish;
        }
        if (sa.finished != sb.finished) return sa.finished ? -1 : 1;

        if (sa.lap != sb.lap) return Integer.compare(sb.lap, sa.lap);
        if (sa.nextCheckpoint != sb.nextCheckpoint) return Integer.compare(sb.nextCheckpoint, sa.nextCheckpoint);

        int byProgress = Long.compare(sa.progressOrder, sb.progressOrder);
        if (byProgress != 0) return byProgress;

        int byTime = Long.compare(timeFor(sa), timeFor(sb));
        if (byTime != 0) return byTime;

        return a.getKey().compareTo(b.getKey());
    }

    private List<Map.Entry<UUID, RaceState>> getOrderedRaceEntries() {
        List<Map.Entry<UUID, RaceState>> ordered = new ArrayList<>(states.entrySet());
        ordered.sort(this::compareRaceEntries);
        return ordered;
    }

    private static String formatSeconds(long millis) {
        long sec = millis / 1000;
        long ms = millis % 1000;
        long m = sec / 60; long s = sec % 60;
        return String.format("%d:%02d.%03d", m, s, ms);
    }

    private static String formatOptionalPracticeTime(Long millis) {
        return millis != null && millis >= 0L ? formatSeconds(millis) : "--:--.---";
    }

    private String scoreboardText(String key, String fallback) {
        String localized = plugin.msg().get(key);
        if (localized == null || localized.isBlank() || key.equals(localized)) return fallback;
        return localized;
    }

    /** Config override for a HUD label; empty/missing values use the language bundle. */
    private String uiLabel(String configPath, String languageKey, String fallback) {
        String custom = plugin.getConfig().getString(configPath, "");
        if (custom != null && !custom.isBlank()) return custom;
        return scoreboardText(languageKey, fallback);
    }

    private String resolvePracticeStatusLine() {
        return scoreboardText("race.scoreboard.practice-label", "PRACTICE");
    }

    private void appendPracticeSidebarTimes(List<Component> lines, UUID viewerId, RaceState viewerState) {
        if (lines == null || viewerId == null || viewerState == null) return;

        long currentRun = (viewerState.finished && viewerState.finishTime >= 0L)
                ? viewerState.finishTime
                : timeFor(viewerState);

        PracticeStatsManager stats = plugin.getPracticeStatsManager();
        String currentTrack = getTrackName();

        Long bestRun = stats != null ? stats.getBestRun(viewerId, currentTrack) : null;
        Long lastRun = stats != null ? stats.getLastRun(viewerId, currentTrack) : null;
        Long bestLap = stats != null ? stats.getBestLap(viewerId, currentTrack) : null;
        Long lastLap = stats != null ? stats.getLastLap(viewerId, currentTrack) : null;

        String currentLabel = scoreboardText("race.scoreboard.practice-current", "Current run");
        String bestRunLabel = scoreboardText("race.scoreboard.practice-best-run", "Best run");
        String lastRunLabel = scoreboardText("race.scoreboard.practice-last-run", "Last run");
        String bestLapLabel = scoreboardText("race.scoreboard.practice-best-lap", "Best lap");
        String lastLapLabel = scoreboardText("race.scoreboard.practice-last-lap", "Last lap");

        lines.add(Component.text(currentLabel + " ", NamedTextColor.YELLOW)
                .append(Component.text(formatSeconds(currentRun), NamedTextColor.WHITE)));

        lines.add(Component.text(" "));

        lines.add(Component.text(bestRunLabel + " ", NamedTextColor.AQUA)
                .append(Component.text(formatOptionalPracticeTime(bestRun), NamedTextColor.WHITE)));
        lines.add(Component.text(lastRunLabel + " ", NamedTextColor.GRAY)
                .append(Component.text(formatOptionalPracticeTime(lastRun), NamedTextColor.WHITE)));

        lines.add(Component.text(" "));

        lines.add(Component.text(bestLapLabel + " ", NamedTextColor.AQUA)
                .append(Component.text(formatOptionalPracticeTime(bestLap), NamedTextColor.WHITE)));
        lines.add(Component.text(lastLapLabel + " ", NamedTextColor.GRAY)
                .append(Component.text(formatOptionalPracticeTime(lastLap), NamedTextColor.WHITE)));

        lines.add(Component.text(" "));
    }

    private void clearPracticeSessionState() {
        stopPracticeGhostSystems();
        practiceMode = false;
        practicePlayerId = null;
    }

    private Player practicePlayer() {
        return practicePlayerId != null ? Bukkit.getPlayer(practicePlayerId) : null;
    }

    private boolean isPracticeGhostEnabled() {
        return plugin.getConfig().getBoolean("practice.ghost.enabled", true);
    }

    private void startPracticeGhostSystems(Collection<Player> participants) {
        stopPracticeGhostSystems();
        if (!isPracticeGhostEnabled()) return;

        boolean onlyPractice = plugin.getConfig().getBoolean("practice.ghost.only-in-practice", true);
        if (onlyPractice && !practiceMode) return;

        Player runner = practicePlayer();
        if (runner == null || !runner.isOnline()) return;

        practiceGhostCapturedSamples = new ArrayList<>();
        practiceGhostMaxSamples = Math.max(200, plugin.getConfig().getInt("practice.ghost.max-samples", 6000));
        double minDistance = Math.max(0.01D, plugin.getConfig().getDouble("practice.ghost.min-distance", 0.20D));
        practiceGhostMinSampleDistanceSq = minDistance * minDistance;
        practiceGhostCapturedWorld = runner.getWorld().getName();
        practiceGhostCapturedBoatType = resolveBoatTypeForPlayer(runner);

        capturePracticeGhostSample(runner, 0L, true);

        int sampleTicks = Math.max(1, plugin.getConfig().getInt("practice.ghost.sample-ticks", 2));
        practiceGhostCaptureTask = SchedulerCompat.runTimer(plugin, () -> capturePracticeGhostTick(runner.getUniqueId()), sampleTicks, sampleTicks);

        startPracticeGhostReplay(runner);
    }

    private void stopPracticeGhostSystems() {
        stopPracticeGhostCapture();
        stopPracticeGhostReplay();
        practiceGhostCapturedSamples = new ArrayList<>();
        practiceGhostCapturedWorld = "";
        practiceGhostCapturedBoatType = Material.OAK_BOAT.name();
    }

    // --- Race replay capture (v1: store the winner's run as the track ghost) ---

    private boolean isRaceReplayCaptureEnabled() {
        return plugin.getConfig().getBoolean("replay.capture-race", true) && plugin.getPracticeGhostManager() != null;
    }

    private void startRaceReplayCapture(Collection<Player> participants) {
        stopRaceReplayCapture(true);
        if (!isRaceReplayCaptureEnabled() || participants == null || participants.isEmpty()) return;

        double minDistance = Math.max(0.01D, plugin.getConfig().getDouble("practice.ghost.min-distance", 0.20D));
        raceReplayMinSampleDistanceSq = minDistance * minDistance;
        for (Player player : participants) {
            if (player == null) continue;
            raceReplaySamples.put(player.getUniqueId(), new ArrayList<>());
            raceReplayLastSample.put(player.getUniqueId(), player.getLocation().clone());
        }

        int sampleTicks = Math.max(1, plugin.getConfig().getInt("practice.ghost.sample-ticks", 2));
        raceReplayCaptureTask = SchedulerCompat.runTimer(plugin, this::captureRaceReplaySamples, sampleTicks, sampleTicks);
        plugin.getLogger().fine("Race replay capture started (" + raceReplaySamples.size()
                + " racer(s), every " + sampleTicks + " ticks).");
    }

    private void captureRaceReplaySamples() {
        if (!running || practiceMode || raceReplaySamples.isEmpty()) return;
        int maxSamples = Math.max(200, plugin.getConfig().getInt("practice.ghost.max-samples", 6000));
        long elapsed = Math.max(0L, System.currentTimeMillis() - startTime);

        for (Map.Entry<UUID, List<PracticeGhostManager.GhostSample>> entry : raceReplaySamples.entrySet()) {
            List<PracticeGhostManager.GhostSample> samples = entry.getValue();
            if (samples.size() >= maxSamples) continue;

            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null || !player.isOnline()) continue;
            RaceState state = states.get(entry.getKey());
            if (state == null || state.finished) continue;

            Location loc = player.getLocation();
            Location last = raceReplayLastSample.get(entry.getKey());
            if (last == null || !loc.getWorld().equals(last.getWorld())
                    || loc.distanceSquared(last) >= raceReplayMinSampleDistanceSq) {
                samples.add(new PracticeGhostManager.GhostSample(
                        elapsed, loc.getX(), loc.getY(), loc.getZ(), loc.getYaw(), loc.getPitch()));
                raceReplayLastSample.put(entry.getKey(), loc.clone());
            }
        }
    }

    private void stopRaceReplayCapture(boolean clearSamples) {
        if (raceReplayCaptureTask != null) {
            try { raceReplayCaptureTask.cancel(); } catch (Exception ignored) { }
            raceReplayCaptureTask = null;
            plugin.getLogger().finer("Race replay capture task stopped.");
        }
        raceReplayLastSample.clear();
        if (clearSamples) raceReplaySamples.clear();
    }

    private void storeRaceReplayWinner(RaceState winnerState, UUID winnerId) {
        if (winnerState == null || winnerId == null || !isRaceReplayCaptureEnabled()) return;

        List<PracticeGhostManager.GhostSample> samples = raceReplaySamples.get(winnerId);
        if (samples == null || samples.size() < 2) {
            plugin.getLogger().finer("Race replay ghost skipped: not enough samples for the winner.");
            return;
        }

        Player winner = Bukkit.getPlayer(winnerId);
        String ownerName = winner != null ? winner.getName() : "Winner";
        String worldName = winner != null
                ? winner.getWorld().getName()
                : (track.getFinish() != null ? track.getFinish().getWorldName() : "");
        String boatType = winner != null ? resolveBoatTypeForPlayer(winner) : Material.OAK_BOAT.name();

        boolean stored = plugin.getPracticeGhostManager().updateBestGhost(
                getTrackName(), totalLaps, winnerId, ownerName, worldName, boatType,
                winnerState.finishTime, samples, "race");
        if (stored) {
            plugin.getLogger().fine("Race replay ghost stored for track '" + getTrackName() + "' (" + ownerName + ").");
            String msg = plugin.msg().get("race.replay.stored", "player", ownerName, "track", getTrackName());
            for (Player recipient : raceAudience(statesToPlayers())) {
                recipient.sendMessage(color(msg));
            }
        } else {
            plugin.getLogger().finer("Race replay ghost not stored (existing ghost is faster).");
        }
    }

    private void stopPracticeGhostCapture() {
        if (practiceGhostCaptureTask != null) {
            try {
                practiceGhostCaptureTask.cancel();
            } catch (Exception ignored) {
            }
            practiceGhostCaptureTask = null;
        }
    }

    private void stopPracticeGhostReplay() {
        if (practiceGhostReplayTask != null) {
            try {
                practiceGhostReplayTask.cancel();
            } catch (Exception ignored) {
            }
            practiceGhostReplayTask = null;
        }

        removeGhostNoCollisionRules();

        if (practiceGhostBoat != null && practiceGhostBoat.isValid()) {
            try {
                practiceGhostBoat.remove();
            } catch (Exception ignored) {
            }
        }
        if (practiceGhostRider != null && practiceGhostRider.isValid()) {
            try {
                practiceGhostRider.remove();
            } catch (Exception ignored) {
            }
        }

        practiceGhostBoat = null;
        practiceGhostRider = null;
        practiceGhostReplaySamples = Collections.emptyList();
        practiceGhostReplayIndex = 0;
        practiceGhostHideTickCounter = 0;
    }

    private void capturePracticeGhostTick(UUID runnerId) {
        if (!running || !practiceMode) return;
        Player runner = Bukkit.getPlayer(runnerId);
        if (runner == null || !runner.isOnline()) return;
        if (!runner.getWorld().getName().equalsIgnoreCase(practiceGhostCapturedWorld)) return;

        long elapsed = Math.max(0L, System.currentTimeMillis() - startTime);
        capturePracticeGhostSample(runner, elapsed, false);
    }

    private void capturePracticeGhostSample(Player runner, long elapsedMs, boolean force) {
        if (runner == null || !runner.isOnline()) return;
        if (practiceGhostCapturedSamples.size() >= practiceGhostMaxSamples) return;

        Location loc = runner.getLocation();
        PracticeGhostManager.GhostSample sample = new PracticeGhostManager.GhostSample(
                Math.max(0L, elapsedMs),
                loc.getX(),
                loc.getY(),
                loc.getZ(),
                loc.getYaw(),
                loc.getPitch()
        );

        if (!force && !practiceGhostCapturedSamples.isEmpty()) {
            PracticeGhostManager.GhostSample last = practiceGhostCapturedSamples.get(practiceGhostCapturedSamples.size() - 1);
            double dx = sample.getX() - last.getX();
            double dy = sample.getY() - last.getY();
            double dz = sample.getZ() - last.getZ();
            double distSq = dx * dx + dy * dy + dz * dz;
            if (distSq < practiceGhostMinSampleDistanceSq && (sample.getTimeMs() - last.getTimeMs()) < 100L) {
                return;
            }
        }

        practiceGhostCapturedSamples.add(sample);
    }

    private void maybeStorePracticeGhost(Player runner, long runMillis, PracticeStatsManager.PracticeUpdate runUpdate) {
        if (runner == null || !runner.isOnline()) return;

        capturePracticeGhostSample(runner, Math.max(0L, System.currentTimeMillis() - startTime), true);
        stopPracticeGhostCapture();

        if (!isPracticeGhostEnabled()) return;
        if (runUpdate != null && !runUpdate.isImproved()) return;
        if (practiceGhostCapturedSamples.size() < 2) return;

        PracticeGhostManager ghostManager = plugin.getPracticeGhostManager();
        if (ghostManager == null) return;

        ghostManager.updateBestGhost(
                getTrackName(),
                totalLaps,
                runner.getUniqueId(),
                runner.getName(),
                practiceGhostCapturedWorld,
                practiceGhostCapturedBoatType,
                runMillis,
                new ArrayList<>(practiceGhostCapturedSamples)
        );
    }

    private void startPracticeGhostReplay(Player runner) {
        if (runner == null || !runner.isOnline()) return;

        PracticeGhostManager ghostManager = plugin.getPracticeGhostManager();
        if (ghostManager == null) return;

        PracticeGhostManager.GhostPath path = ghostManager.getBestGhost(getTrackName(), totalLaps);
        if (path == null || path.getSamples().size() < 2) return;

        if (path.getWorldName() != null && !path.getWorldName().isBlank()) {
            if (!runner.getWorld().getName().equalsIgnoreCase(path.getWorldName())) return;
        }

        PracticeGhostManager.GhostSample first = path.getSamples().get(0);
        Location spawn = new Location(
                runner.getWorld(),
                first.getX(),
                first.getY(),
                first.getZ(),
                first.getYaw(),
                first.getPitch()
        );

        String normalizedGhostBoat = normalizeBoatMaterialName(path.getBoatType());
        boolean ghostChestFallback = normalizedGhostBoat.contains("_CHEST_");
        Vehicle ghostBoat;
        ArmorStand ghostRider;
        try {
            ghostBoat = spawnRaceVehicle(runner.getWorld(), spawn, normalizedGhostBoat, ghostChestFallback);
            if (ghostBoat == null) {
                plugin.getLogger().warning("Could not spawn practice ghost vehicle for type " + normalizedGhostBoat + " on track " + getTrackName());
                return;
            }
            ghostRider = runner.getWorld().spawn(spawn, ArmorStand.class);
        } catch (Exception ex) {
            plugin.getLogger().finer("Could not spawn practice ghost entities: " + ex.getMessage());
            return;
        }

        ghostBoat.setGravity(false);
        ghostBoat.setInvulnerable(true);
        ghostBoat.setSilent(true);
        ghostBoat.setPersistent(false);
        setEntityCollidable(ghostBoat, false);

        applyBoatVariantReliably(ghostBoat, normalizedGhostBoat);

        ghostRider.setInvisible(true);
        ghostRider.setMarker(true);
        ghostRider.setGravity(false);
        ghostRider.setInvulnerable(true);
        ghostRider.setSilent(true);
        ghostRider.setPersistent(false);
        setEntityCollidable(ghostRider, false);

        boolean showName = plugin.getConfig().getBoolean("practice.ghost.show-name", true);
        if (showName) {
            String ghostName = path.getOwnerName() == null || path.getOwnerName().isBlank()
                    ? Text.plain(Text.c(plugin.msg().get("race.practice.ghost-fallback-name")))
                    : path.getOwnerName();
            if ("race".equalsIgnoreCase(path.getSource())) {
                ghostName = ghostName + " " + Text.plain(Text.c(plugin.msg().get("race.practice.ghost-suffix-race")));
            }
            ghostRider.setCustomName(ghostName);
            ghostRider.setCustomNameVisible(true);
        }

        ItemStack head = buildGhostHead(path.getOwnerUuid());
        if (head != null && ghostRider.getEquipment() != null) {
            ghostRider.getEquipment().setHelmet(head);
        }

        try {
            ghostBoat.addPassenger(ghostRider);
        } catch (Exception ignored) {
        }

        practiceGhostBoat = ghostBoat;
        practiceGhostRider = ghostRider;
        practiceGhostReplaySamples = path.getSamples();
        practiceGhostReplayIndex = 0;
        practiceGhostHideTickCounter = 0;

        applyGhostNoCollisionRules(ghostBoat, ghostRider);
        ensureGhostHiddenFromOthers(runner, ghostBoat, ghostRider);

        int playbackTicks = Math.max(1, plugin.getConfig().getInt("practice.ghost.playback-ticks", 1));
        practiceGhostReplayTask = SchedulerCompat.runTimer(plugin, () -> tickPracticeGhostReplay(runner.getUniqueId()), playbackTicks, playbackTicks);
    }

    private void tickPracticeGhostReplay(UUID runnerId) {
        if (!running || !practiceMode) {
            stopPracticeGhostReplay();
            return;
        }

        Player runner = Bukkit.getPlayer(runnerId);
        if (runner == null || !runner.isOnline()) {
            stopPracticeGhostReplay();
            return;
        }

        if (practiceGhostBoat == null || !practiceGhostBoat.isValid() || practiceGhostReplaySamples.isEmpty()) {
            stopPracticeGhostReplay();
            return;
        }

        if (!runner.getWorld().equals(practiceGhostBoat.getWorld())) {
            stopPracticeGhostReplay();
            return;
        }

        long elapsed = Math.max(0L, System.currentTimeMillis() - startTime);
        long lastTime = practiceGhostReplaySamples.get(practiceGhostReplaySamples.size() - 1).getTimeMs();
        if (elapsed > lastTime) {
            stopPracticeGhostReplay();
            return;
        }

        while (practiceGhostReplayIndex + 1 < practiceGhostReplaySamples.size()
                && practiceGhostReplaySamples.get(practiceGhostReplayIndex + 1).getTimeMs() <= elapsed) {
            practiceGhostReplayIndex++;
        }

        PracticeGhostManager.GhostSample a = practiceGhostReplaySamples.get(practiceGhostReplayIndex);
        PracticeGhostManager.GhostSample b = (practiceGhostReplayIndex + 1 < practiceGhostReplaySamples.size())
                ? practiceGhostReplaySamples.get(practiceGhostReplayIndex + 1)
                : a;

        long dt = Math.max(1L, b.getTimeMs() - a.getTimeMs());
        double t = Math.max(0.0D, Math.min(1.0D, (double) (elapsed - a.getTimeMs()) / (double) dt));

        double x = lerp(a.getX(), b.getX(), t);
        double y = lerp(a.getY(), b.getY(), t);
        double z = lerp(a.getZ(), b.getZ(), t);
        float yaw = lerpAngle(a.getYaw(), b.getYaw(), t);
        float pitch = lerpAngle(a.getPitch(), b.getPitch(), t);

        Location target = new Location(runner.getWorld(), x, y, z, yaw, pitch);
        practiceGhostBoat.teleport(target);

        if (practiceGhostRider != null && practiceGhostRider.isValid()) {
            if (!practiceGhostBoat.getPassengers().contains(practiceGhostRider)) {
                try {
                    practiceGhostBoat.addPassenger(practiceGhostRider);
                } catch (Exception ignored) {
                }
            }
        }

        practiceGhostHideTickCounter++;
        if (practiceGhostHideTickCounter >= 20) {
            practiceGhostHideTickCounter = 0;
            ensureGhostHiddenFromOthers(runner, practiceGhostBoat, practiceGhostRider);
        }
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    private static float lerpAngle(float a, float b, double t) {
        float delta = b - a;
        while (delta > 180.0F) delta -= 360.0F;
        while (delta < -180.0F) delta += 360.0F;
        return (float) (a + delta * t);
    }

    private void ensureGhostHiddenFromOthers(Player runner, Entity ghostBoat, Entity ghostRider) {
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (online == null || !online.isOnline()) continue;
            if (online.getUniqueId().equals(runner.getUniqueId())) continue;
            try {
                online.hideEntity(plugin, ghostBoat);
                if (ghostRider != null) online.hideEntity(plugin, ghostRider);
            } catch (Exception ignored) {
            }
        }
    }

    private String resolveBoatTypeForPlayer(Player player) {
        if (player == null) return Material.OAK_BOAT.name();
        String selectedBoat = plugin.getTeamManager()
                .getTeamByMember(player.getUniqueId())
            .map((es.jaie55.boatracing.team.Team t) -> t.getBoatType(player.getUniqueId()))
                .orElse(Material.OAK_BOAT.name());
        return normalizeBoatMaterialName(selectedBoat);
    }

    private ItemStack buildGhostHead(UUID ownerUuid) {
        if (ownerUuid == null) return null;

        ItemStack head = new ItemStack(Material.PLAYER_HEAD, 1);
        if (!(head.getItemMeta() instanceof SkullMeta meta)) return null;

        try {
            meta.setOwningPlayer(Bukkit.getOfflinePlayer(ownerUuid));
            head.setItemMeta(meta);
            return head;
        } catch (Exception ignored) {
            return null;
        }
    }

    private void applyGhostNoCollisionRules(Entity ghostBoat, Entity ghostRider) {
        if (ghostBoat == null) return;
        if (Bukkit.getScoreboardManager() == null) return;

        String uuidStr = ghostBoat.getUniqueId().toString().replace("-", "");
        String teamName = "brghost" + uuidStr.substring(0, Math.min(9, uuidStr.length()));
        org.bukkit.scoreboard.Team team = Bukkit.getScoreboardManager().getMainScoreboard().getTeam(teamName);
        if (team == null) {
            try {
                team = Bukkit.getScoreboardManager().getMainScoreboard().registerNewTeam(teamName);
            } catch (IllegalArgumentException ex) {
                team = Bukkit.getScoreboardManager().getMainScoreboard().getTeam(teamName);
            }
        }
        if (team == null) return;

        try {
            team.setOption(org.bukkit.scoreboard.Team.Option.COLLISION_RULE, org.bukkit.scoreboard.Team.OptionStatus.NEVER);
        } catch (Exception ignored) {
        }
        try {
            team.setCanSeeFriendlyInvisibles(true);
        } catch (Exception ignored) {
        }

        addEntityToTeam(team, ghostBoat);
        if (ghostRider != null) addEntityToTeam(team, ghostRider);
        practiceGhostCollisionTeamName = teamName;
    }

    private void removeGhostNoCollisionRules() {
        if (practiceGhostCollisionTeamName == null || practiceGhostCollisionTeamName.isBlank()) return;
        if (Bukkit.getScoreboardManager() == null) {
            practiceGhostCollisionTeamName = null;
            return;
        }

        org.bukkit.scoreboard.Team team = Bukkit.getScoreboardManager().getMainScoreboard().getTeam(practiceGhostCollisionTeamName);
        if (team == null) {
            practiceGhostCollisionTeamName = null;
            return;
        }

        if (practiceGhostBoat != null) removeEntityFromTeam(team, practiceGhostBoat);
        if (practiceGhostRider != null) removeEntityFromTeam(team, practiceGhostRider);

        try {
            if (team.getEntries().isEmpty()) team.unregister();
        } catch (Exception ignored) {
        }

        practiceGhostCollisionTeamName = null;
    }

    private static void addEntityToTeam(org.bukkit.scoreboard.Team team, Entity entity) {
        if (team == null || entity == null) return;
        try {
            Method addEntity = team.getClass().getMethod("addEntity", Entity.class);
            addEntity.invoke(team, entity);
            return;
        } catch (Exception ignored) {
        }
        team.addEntry(entity.getUniqueId().toString());
    }

    private static void removeEntityFromTeam(org.bukkit.scoreboard.Team team, Entity entity) {
        if (team == null || entity == null) return;
        try {
            Method removeEntity = team.getClass().getMethod("removeEntity", Entity.class);
            removeEntity.invoke(team, entity);
            return;
        } catch (Exception ignored) {
        }
        team.removeEntry(entity.getUniqueId().toString());
    }

    private static void setEntityCollidable(Entity entity, boolean collidable) {
        if (entity == null) return;
        try {
            Method method = entity.getClass().getMethod("setCollidable", boolean.class);
            method.invoke(entity, collidable);
        } catch (Exception ignored) {
        }
    }

    private Collection<Player> raceAudience(Collection<Player> participants) {
        if (!practiceMode) return participantsAndAdmins(participants);

        LinkedHashSet<Player> set = new LinkedHashSet<>();
        if (participants != null) {
            for (Player p : participants) {
                if (p != null && p.isOnline()) set.add(p);
            }
        }
        if (set.isEmpty()) {
            Player owner = practicePlayer();
            if (owner != null && owner.isOnline()) set.add(owner);
        }
        return set;
    }

    private void sendPracticeSectorFeedback(Player player, int lapNumber, int sectionIndex, PracticeStatsManager.PracticeUpdate update) {
        if (player == null || update == null) return;
        if (update.isFirstRecord()) {
            player.sendMessage(color(plugin.pref() + plugin.msg().get(
                    "race.practice.sector.first",
                    "lap", String.valueOf(lapNumber),
                    "section", String.valueOf(sectionIndex),
                    "time", formatSeconds(update.getValueMillis())
            )));
            return;
        }
        if (update.isImproved()) {
            player.sendMessage(color(plugin.pref() + plugin.msg().get(
                    "race.practice.sector.new-best",
                    "lap", String.valueOf(lapNumber),
                    "section", String.valueOf(sectionIndex),
                    "time", formatSeconds(update.getValueMillis()),
                    "improve", formatSeconds(update.getImprovementMillis())
            )));
            return;
        }
        player.sendMessage(color(plugin.pref() + plugin.msg().get(
                "race.practice.sector.split",
                "lap", String.valueOf(lapNumber),
                "section", String.valueOf(sectionIndex),
                "time", formatSeconds(update.getValueMillis()),
                "delta", formatSeconds(update.getGapToBestMillis()),
                "best", formatSeconds(update.getBestMillis())
        )));
    }

    private void sendPracticeLapFeedback(Player player, int lapNumber, PracticeStatsManager.PracticeUpdate update) {
        if (player == null || update == null) return;
        if (update.isFirstRecord()) {
            player.sendMessage(color(plugin.pref() + plugin.msg().get(
                    "race.practice.lap.first",
                    "lap", String.valueOf(lapNumber),
                    "time", formatSeconds(update.getValueMillis())
            )));
            return;
        }
        if (update.isImproved()) {
            player.sendMessage(color(plugin.pref() + plugin.msg().get(
                    "race.practice.lap.new-best",
                    "lap", String.valueOf(lapNumber),
                    "time", formatSeconds(update.getValueMillis()),
                    "improve", formatSeconds(update.getImprovementMillis())
            )));
            return;
        }
        player.sendMessage(color(plugin.pref() + plugin.msg().get(
                "race.practice.lap.completed",
                "lap", String.valueOf(lapNumber),
                "time", formatSeconds(update.getValueMillis()),
                "delta", formatSeconds(update.getGapToBestMillis()),
                "best", formatSeconds(update.getBestMillis())
        )));
    }

    private void sendPracticeRunFeedback(Player player, PracticeStatsManager.PracticeUpdate update) {
        if (player == null || update == null) return;
        if (update.isFirstRecord()) {
            player.sendMessage(color(plugin.pref() + plugin.msg().get(
                    "race.practice.run.first",
                    "time", formatSeconds(update.getValueMillis())
            )));
            return;
        }
        if (update.isImproved()) {
            player.sendMessage(color(plugin.pref() + plugin.msg().get(
                    "race.practice.run.new-best",
                    "time", formatSeconds(update.getValueMillis()),
                    "improve", formatSeconds(update.getImprovementMillis())
            )));
            return;
        }
        player.sendMessage(color(plugin.pref() + plugin.msg().get(
                "race.practice.run.completed",
                "time", formatSeconds(update.getValueMillis()),
                "delta", formatSeconds(update.getGapToBestMillis()),
                "best", formatSeconds(update.getBestMillis())
        )));
    }

    private static String color(String s) { return es.jaie55.boatracing.util.Text.colorize(s); }

    // --- Registration ---
    public boolean openRegistration(int laps, Long secondsOverride) {
        return openRegistration(laps, secondsOverride, false);
    }

    public boolean openRegistration(int laps, Long secondsOverride, boolean party) {
        if (running || registering || isCountdownActive()) return false;
        stopRegistrationTimer();
        setTotalLaps(laps);
        registered.clear();
        partyMode = party;
        registering = true;
        final long sessionId = ++registrationSessionId;
        long seconds = secondsOverride != null ? secondsOverride : registrationSeconds;
        long endAt = System.currentTimeMillis() + (seconds * 1000L);

        String trackName = getTrackName();
        String cmd = "/boatracing race join " + trackName;

        String line = plugin.msg().get("race.registration.announce",
            "track", trackName,
            "laps", String.valueOf(totalLaps),
            "cmd", cmd,
            "label", "boatracing");

        broadcastClickableLine(line, cmd, cmd);
        broadcast(color(plugin.msg().get("race.registration.closes-in", "seconds", String.valueOf(seconds))));

        registrationTask = SchedulerCompat.runTimer(plugin, new Runnable() {
            long lastAnnounced = seconds;
            @Override public void run() {
                if (!registering || sessionId != registrationSessionId) {
                    return;
                }
                long remain = Math.max(0, (endAt - System.currentTimeMillis()) / 1000L);
                if (remain <= 0) {
                    closeRegistrationWindow();
                    startFromRegistered();
                    return;
                }
                if (shouldAnnounce(remain, lastAnnounced)) {
                    lastAnnounced = remain;
                    broadcast(color(plugin.msg().get("race.registration.countdown", "remain", String.valueOf(remain), "count", String.valueOf(registered.size()))));
                }
            }
        }, 20L, 20L);
        fireApiEvent(new es.jaie55.boatracing.api.event.RaceOpenEvent(apiView()));
        return true;
    }

    private boolean shouldAnnounce(long remain, long last) {
        if (remain >= 60) return (remain % 60) == 0; // every minute
        if (remain == 30 || remain == 20 || remain == 10) return true;
        return remain <= 5; // 5,4,3,2,1
    }

    public boolean join(Player p) {
        return join(p, null);
    }

    /** @param preservedPreLobby original pre-race location to keep when re-joining after a restart */
    public boolean join(Player p, Location preservedPreLobby) {
        if (!registering || running) return false;
        if (!registered.add(p.getUniqueId())) {
            p.sendMessage(color(plugin.pref() + plugin.msg().get("race.registration.already-joined")));
            p.playSound(p.getLocation(), org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.8f);
            return false;
        }
        if (preservedPreLobby != null && preservedPreLobby.getWorld() != null) {
            preLobbyLocations.put(p.getUniqueId(), preservedPreLobby.clone());
            preLobbyBackExpiresAt.remove(p.getUniqueId());
            cancelBackExpiryTask(p.getUniqueId());
        } else {
            capturePreLobbyLocation(p);
        }
        if (teleportToLobbyIfEnabled(p)) {
            // Persist immediately so a server crash while waiting in the lobby still returns the
            // player to their pre-race location on the next join.
            persistRecoveryLocations(java.util.Collections.singletonList(p));
        }
        p.sendMessage(color(plugin.pref() + plugin.msg().get("race.registration.joined", "laps", String.valueOf(totalLaps))));
        p.playSound(p.getLocation(), org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.3f);
        broadcast(color(plugin.msg().get("race.registration.player-joined", "player", p.getName(), "count", String.valueOf(registered.size()))));
        fireApiEvent(new es.jaie55.boatracing.api.event.RaceJoinEvent(apiView(), p));
        return true;
    }

    public boolean leave(Player p) {
        if (!registering || running) return false;
        boolean removed = registered.remove(p.getUniqueId());
        if (removed) {
            restoreFromLobbyIfNeeded(p, true);
            p.sendMessage(color(plugin.pref() + plugin.msg().get("race.registration.left")));
            p.playSound(p.getLocation(), org.bukkit.Sound.UI_BUTTON_CLICK, 0.8f, 1.1f);
            broadcast(color(plugin.msg().get("race.registration.player-left", "player", p.getName(), "count", String.valueOf(registered.size()))));
            fireApiEvent(new es.jaie55.boatracing.api.event.RaceLeaveEvent(apiView(), p));
        }
        return removed;
    }

    public void forfeit(Player p) {
        if (!running) return;

        UUID id = p.getUniqueId();
        RaceState st = states.get(id);
        if (st == null) return;
        if (st.finished) {
            // A finished racer can still be auto-spectating while others race. Never rewrite a
            // completed result to DNF; only let them leave spectator mode and go back.
            if (isSpectating(p)) stopSpectating(p, true);
            simpleScoreHiddenByBoatRacing.remove(id);
            trySimpleScoreShow(p);
            sendParticipantBackAfterRace(id, p);
            return;
        }
        st.forfeited = true;
        st.finished = true;
        preparePendingDeathRespawnForExit(id);
        fireApiEvent(new es.jaie55.boatracing.api.event.RaceForfeitEvent(apiView(), p, st.lap, st.nextCheckpoint));

        Scoreboard our = scoreboards.get(id);
        Scoreboard prev = previousScoreboards.get(id);
        try {
            if (overlayPlayers.contains(id)) {
                restoreOverlaySidebar(p, our, previousSidebarObjectives.get(id));
            } else {
                Scoreboard current = p.getScoreboard();
                boolean usingOurBoard = (our != null && current == our) || isBoatRacingBoard(current);
                if (usingOurBoard) {
                    restorePreviousScoreboard(p, prev);
                }
            }
            p.sendActionBar(net.kyori.adventure.text.Component.empty());
        } catch (Exception ignored) {
            plugin.getLogger().finer("Failed to restore previous scoreboard for " + p.getName() + ": " + ignored.getMessage());
        }

        scoreboards.remove(id);
        previousScoreboards.remove(id);
        sidebarDisabledPlayers.remove(id);
        overlayPlayers.remove(id);
        previousSidebarObjectives.remove(id);
        cachedSidebarLines.remove(id);
        cachedSidebarSignatures.remove(id);
        simpleScoreHiddenByBoatRacing.remove(id);
        trySimpleScoreShow(p);

        if (practiceMode) {
            p.sendMessage(color(plugin.pref() + plugin.msg().get("race.practice.left")));
        } else {
            p.sendMessage(color(plugin.pref() + plugin.msg().get("race.forfeit")));
            for (Player r : raceAudience(statesToPlayers())) {
                if (!r.getUniqueId().equals(id)) {
                    r.sendMessage(color(plugin.msg().get("race.forfeit-other", "player", p.getName())));
                }
            }
        }

        cleanupRaceVehicleForPlayer(id);
        sendParticipantBackAfterRace(id, p);
        if (practiceMode) {
            stopRace(false);
        } else {
            checkAllFinished();
        }
    }

    public boolean leavePractice(Player player) {
        return leavePractice(player, true, true);
    }

    public boolean leavePractice(Player player, boolean returnToLobby, boolean sendMessage) {
        if (player == null) return false;
        UUID playerId = player.getUniqueId();
        boolean participant = isParticipant(playerId);
        boolean countdownOnly = !participant && practiceMode && isCountdownLocked(playerId);
        if (!practiceMode || (!participant && !countdownOnly)) return false;

        if (countdownOnly) {
            fireApiEvent(new es.jaie55.boatracing.api.event.RaceStopEvent(apiView(), apiResults(), false));
            running = false;
            closeRegistrationWindow();
            clearCountdownLock();
            cleanupRaceVehicles();
            preStartPenalties.clear();
            partyMode = false;
            if (returnToLobby && player.isOnline()) {
                sendRejectedParticipantBack(player);
            }
            clearSpectators(true);
            stopScoreboard();
            clearPracticeSessionState();
            registered.clear();
            if (sendMessage && player.isOnline()) {
                player.sendMessage(color(plugin.pref() + plugin.msg().get("race.practice.left")));
            }
            return true;
        }

        fireApiEvent(new es.jaie55.boatracing.api.event.RaceStopEvent(apiView(), apiResults(), false));
        running = false;
        closeRegistrationWindow();
        clearCountdownLock();
        cleanupRaceVehicles();
        states.remove(playerId);
        partyMode = false;

        if (returnToLobby && player.isOnline()) {
            sendRejectedParticipantBack(player);
        }

        clearSpectators(true);
        stopScoreboard();
        clearPracticeSessionState();
        registered.clear();

        if (sendMessage && player.isOnline()) {
            player.sendMessage(color(plugin.pref() + plugin.msg().get("race.practice.left")));
        }
        return true;
    }

    /**
     * Quit-safe practice teardown: never calls Player#leaveVehicle (which can fire a dangling
     * PlayerTeleportEvent during PlayerQuitEvent) and removes tracked boats on the next tick.
     */
    public boolean leavePracticeOnQuit(Player player) {
        if (player == null) return false;
        UUID playerId = player.getUniqueId();
        boolean participant = isParticipant(playerId);
        boolean countdownOnly = !participant && practiceMode && isCountdownLocked(playerId);
        if (!practiceMode || (!participant && !countdownOnly)) return false;

        if (countdownOnly) {
            fireApiEvent(new es.jaie55.boatracing.api.event.RaceStopEvent(apiView(), apiResults(), false));
            running = false;
            closeRegistrationWindow();
            clearCountdownLock();
            cleanupRaceVehiclesOnDisconnect();
            preStartPenalties.clear();
            partyMode = false;
            persistAndDiscardPreLobby(playerId);
            clearSpectators(true);
            stopScoreboard();
            clearPracticeSessionState();
            registered.clear();
            return true;
        }

        fireApiEvent(new es.jaie55.boatracing.api.event.RaceStopEvent(apiView(), apiResults(), false));
        running = false;
        closeRegistrationWindow();
        clearCountdownLock();
        cleanupRaceVehiclesOnDisconnect();
        states.remove(playerId);
        partyMode = false;
        persistAndDiscardPreLobby(playerId);
        clearSpectators(true);
        stopScoreboard();
        clearPracticeSessionState();
        registered.clear();
        return true;
    }

    public boolean forceStart() {
        if (running || isCountdownActive()) return false;
        closeRegistrationWindow();
        return startFromRegistered();
    }

    public boolean startPractice(Player player) {
        if (player == null || !player.isOnline()) return false;
        if (running || registering || isCountdownActive()) return false;
        partyMode = false;

        UUID playerId = player.getUniqueId();
        // Practice skips registration, so we must capture the pre-race location here.
        capturePreLobbyLocation(player);

        List<Player> participants = new ArrayList<>();
        participants.add(player);

        List<Player> placed = placeAtStartsWithBoats(participants);
        if (placed.isEmpty()) {
            preLobbyLocations.remove(playerId);
            preLobbyBackExpiresAt.remove(playerId);
            cancelBackExpiryTask(playerId);
            return false;
        }

        return startRaceWithCountdown(placed, true);
    }

    public void closeRegistrationWindow() {
        registering = false;
        stopRegistrationTimer();
    }

    private boolean startFromRegistered() {
        if (running || isCountdownActive()) return false;
        List<Player> participants = new ArrayList<>();
        for (UUID id : registered) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) participants.add(p);
        }
        if (participants.isEmpty()) {
            restoreLobbyForRegistered(false);
            cancelAllBackExpiryTasks();
            preLobbyLocations.clear();
            preLobbyBackExpiresAt.clear();
            registered.clear();
            partyMode = false;
            broadcast(color(plugin.msg().get("race.cancelled-no-participants")));
            return false;
        }
        int required = Math.max(1, minPlayersToStart);
        if (participants.size() < required) {
            restoreLobbyForRegistered(false);
            cancelAllBackExpiryTasks();
            preLobbyLocations.clear();
            preLobbyBackExpiresAt.clear();
            registered.clear();
            partyMode = false;
            broadcast(color(plugin.msg().get(
                    "race.not-enough-players",
                    "min", String.valueOf(required),
                    "current", String.valueOf(participants.size())
            )));
            return false;
        }
        List<Player> placed = placeAtStartsWithBoats(participants);
        if (placed.isEmpty()) {
            restoreLobbyForRegistered(false);
            cancelAllBackExpiryTasks();
            preLobbyLocations.clear();
            preLobbyBackExpiresAt.clear();
            registered.clear();
            partyMode = false;
            broadcast(color(plugin.msg().get("race.cancelled-no-slots")));
            return false;
        }
        if (placed.size() < participants.size()) broadcast(color(plugin.msg().get("race.some-not-placed")));
        if (placed.size() < required) {
            cleanupRaceVehicles();
            restoreLobbyForRegistered(false);
            cancelAllBackExpiryTasks();
            preLobbyLocations.clear();
            preLobbyBackExpiresAt.clear();
            registered.clear();
            partyMode = false;
            broadcast(color(plugin.msg().get(
                    "race.not-enough-players",
                    "min", String.valueOf(required),
                    "current", String.valueOf(placed.size())
            )));
            return false;
        }
        // Keep pre-lobby locations so players can use /boatracing race back after the race.
        boolean started = startRaceWithCountdown(placed, false);
        registered.clear();
        return started;
    }

    public boolean cancelRace() {
        if (running) {
            Collection<Player> recips = raceAudience(statesToPlayers());
            // stopRace(false) now performs the full teardown: refunds/clears fees, recovery,
            // listeners/party cleanup, spectators, replay capture, vehicles and scoreboards.
            stopRace(false);
            for (Player p : recips) {
                p.sendMessage(color(plugin.msg().get("race.cancelled-general")));
            }
            return true;
        }
        if (isCountdownActive()) {
            java.util.Set<UUID> lockedIds = new java.util.HashSet<>(countdownLockedParticipants);
            Collection<Player> recips = new ArrayList<>();
            for (UUID id : lockedIds) {
                Player online = Bukkit.getPlayer(id);
                if (online != null) recips.add(online);
            }
            running = false;
            closeRegistrationWindow();
            clearCountdownLock();
            cleanupRaceVehicles();
            if (raceRefundOnCancel) {
                refundEntryFees();
            } else {
                raceEntryPaid.clear();
            }
            preStartPenalties.clear();
            // Do not drop pendingDeathRespawns: a racer who died during the countdown still
            // needs the override when they click respawn (the target was already resolved then).
            practiceMode = false;
            for (Player p : recips) {
                sendRejectedParticipantBack(p);
                p.sendMessage(color(plugin.msg().get("race.cancelled-general")));
            }
            fireApiEvent(new es.jaie55.boatracing.api.event.RaceStopEvent(apiView(), apiResults(), false));
            partyMode = false;
            stopRaceReplayCapture(true);
            clearSpectators(true);
            states.clear();
            registered.clear();
            stopScoreboard();
            clearPracticeSessionState();
            return true;
        }
        return false;
    }

    /** Aborts a countdown whose entire roster has disconnected or died; keeps pending respawns. */
    private void abortEmptyCountdown() {
        clearCountdownLock();
        cleanupRaceVehicles();
        if (raceRefundOnCancel) {
            refundEntryFees();
        } else {
            raceEntryPaid.clear();
        }
        preStartPenalties.clear();
        running = false;
        closeRegistrationWindow();
        partyMode = false;
        fireApiEvent(new es.jaie55.boatracing.api.event.RaceStopEvent(apiView(), apiResults(), false));
        stopRaceReplayCapture(true);
        try {
            clearSpectators(true);
        } catch (Throwable ignored) {
        }
        states.clear();
        registered.clear();
        stopScoreboard();
        clearPracticeSessionState();
    }

    public BackResult returnToSavedLocation(Player p) {
        if (p == null || !p.isOnline()) return BackResult.NO_LOCATION;
        UUID playerId = p.getUniqueId();
        Location prev = preLobbyLocations.get(playerId);
        if (prev == null || prev.getWorld() == null) {
            preLobbyBackExpiresAt.remove(playerId);
            cancelBackExpiryTask(playerId);
            return BackResult.NO_LOCATION;
        }
        Long expiresAt = preLobbyBackExpiresAt.get(playerId);
        if (expiresAt != null && System.currentTimeMillis() > expiresAt) {
            preLobbyLocations.remove(playerId);
            preLobbyBackExpiresAt.remove(playerId);
            cancelBackExpiryTask(playerId);
            return BackResult.EXPIRED;
        }
        preLobbyLocations.remove(playerId);
        preLobbyBackExpiresAt.remove(playerId);
        cancelBackExpiryTask(playerId);
        dismountVehicle(p, true);
        boolean teleported;
        try {
            teleported = p.teleport(prev);
        } catch (Throwable throwable) {
            plugin.getLogger().finer("Failed to return " + p.getName() + " to saved location: " + throwable.getMessage());
            teleported = false;
        }
        if (!teleported) {
            preLobbyLocations.putIfAbsent(playerId, prev);
            return BackResult.NO_LOCATION;
        }
        clearRecoveryFor(playerId);
        p.sendMessage(color(plugin.pref() + plugin.msg().get("race.registration.lobby-returned")));
        return BackResult.SUCCESS;
    }

    /** Dismounts the player and removes the vehicle only when it is a race-spawned boat. */
    private void dismountVehicle(Player p, boolean removeRaceBoat) {
        if (p == null || !p.isInsideVehicle()) return;
        org.bukkit.entity.Entity vehicle = p.getVehicle();
        boolean wasForced = forcedVehicleExits.add(p.getUniqueId());
        try {
            p.leaveVehicle();
            if (p.isInsideVehicle() && vehicle != null && vehicle.equals(p.getVehicle())) {
                vehicle.removePassenger(p);
            }
        } catch (Throwable throwable) {
            plugin.getLogger().finer("Failed to dismount " + p.getName() + ": " + throwable.getMessage());
        } finally {
            if (wasForced) forcedVehicleExits.remove(p.getUniqueId());
        }
        if (vehicle == null || !removeRaceBoat) return;
        boolean raceBoat = raceVehicleIds.contains(vehicle.getUniqueId());
        if (!raceBoat) {
            try {
                raceBoat = vehicle.getPersistentDataContainer().has(
                        new org.bukkit.NamespacedKey(plugin, "race_boat"),
                        org.bukkit.persistence.PersistentDataType.BYTE);
            } catch (Throwable ignored) {
            }
        }
        if (raceBoat && isBoatEntity(vehicle)) {
            raceVehicleIds.remove(vehicle.getUniqueId());
            raceVehicleByPlayer.remove(p.getUniqueId(), vehicle.getUniqueId());
            try {
                vehicle.remove();
            } catch (Throwable throwable) {
                plugin.getLogger().finer("Failed to remove race boat: " + throwable.getMessage());
            }
        }
    }

    public boolean cancelRegistration(boolean announce) {
        if (!registering) return false;
        closeRegistrationWindow();
        clearCountdownLock();
        partyMode = false;
        int count = registered.size();
        restoreLobbyForRegistered(false);
        registered.clear();
        cancelAllBackExpiryTasks();
        preLobbyLocations.clear();
        preLobbyBackExpiresAt.clear();
        if (announce) broadcast(color(plugin.msg().get("race.registration.cancelled", "count", String.valueOf(count))));
        return true;
    }

    private void stopRegistrationTimer() {
        registrationSessionId++;
        if (registrationTask != null) {
            try { registrationTask.cancel(); } catch (Exception ignored) { plugin.getLogger().finer("Failed to cancel registration timer: " + ignored.getMessage()); }
            registrationTask = null;
        }
    }

    private Location getLobbyLocation() {
        if (!lobbyEnabled) return null;
        if (lobbyWorld == null || lobbyWorld.isEmpty()) return null;
        org.bukkit.World world = Bukkit.getWorld(lobbyWorld);
        if (world == null) return null;
        return new Location(world, lobbyX, lobbyY, lobbyZ, lobbyYaw, lobbyPitch);
    }

    private void capturePreLobbyLocation(Player p) {
        if (p == null || !p.isOnline()) return;
        preLobbyLocations.put(p.getUniqueId(), p.getLocation().clone());
        preLobbyBackExpiresAt.remove(p.getUniqueId());
        cancelBackExpiryTask(p.getUniqueId());
    }

    /** Snapshot of original pre-race locations, used to keep them across /race restart. */
    public Map<UUID, Location> snapshotPreLobbyLocations() {
        Map<UUID, Location> snapshot = new HashMap<>();
        for (Map.Entry<UUID, Location> entry : preLobbyLocations.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                snapshot.put(entry.getKey(), entry.getValue().clone());
            }
        }
        return snapshot;
    }

    private boolean teleportToLobbyIfEnabled(Player p) {
        if (p == null || !p.isOnline()) return false;
        Location lobby = getLobbyLocation();
        if (lobby == null) return false;
        dismountVehicle(p, true);
        boolean teleported;
        try {
            teleported = p.teleport(lobby);
        } catch (Throwable throwable) {
            plugin.getLogger().finer("Failed to teleport " + p.getName() + " to lobby: " + throwable.getMessage());
            teleported = false;
        }
        if (!teleported) return false;
        p.sendMessage(color(plugin.pref() + plugin.msg().get("race.registration.lobby-teleported")));
        return true;
    }

    private void sendParticipantsBackAfterRace() {
        for (UUID id : new ArrayList<>(states.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !p.isOnline()) continue;
            try {
                sendParticipantBackAfterRace(id, p);
            } catch (Throwable throwable) {
                plugin.getLogger().warning("Failed to return racer " + p.getName() + " after race: "
                        + throwable.getMessage());
            }
        }
    }

    private void sendParticipantBackAfterRace(UUID playerId, Player p) {
        if (playerId == null || p == null || !p.isOnline()) return;

        // Automatic return to the saved pre-race location: works even when no lobby is configured.
        if (this.lobbyReturnAfterEnd) {
            cleanupRaceVehicleForPlayer(playerId);
            returnToSavedLocation(p);
            return;
        }

        Location lobby = getLobbyLocation();
        if (lobby == null) return;

        Long existingExpiresAt = preLobbyBackExpiresAt.get(playerId);
        if (existingExpiresAt != null && existingExpiresAt > System.currentTimeMillis()) {
            clearRecoveryFor(playerId);
            return;
        }

        cleanupRaceVehicleForPlayer(playerId);
        teleportToLobbyIfEnabled(p);
        clearRecoveryFor(playerId);

        Location saved = preLobbyLocations.get(playerId);
        if (saved == null || saved.getWorld() == null) return;

        long expiresAt = System.currentTimeMillis() + backWindowMillis;
        preLobbyBackExpiresAt.put(playerId, expiresAt);
        scheduleBackExpiryNotice(playerId, expiresAt);

        final String backCommand = "/boatracing race back";
        long backWindowSeconds = Math.max(1L, backWindowMillis / 1000L);
        long backWindowMinutes = Math.max(1L, (backWindowSeconds + 59L) / 60L);
        p.sendMessage(color(plugin.pref() + plugin.msg().get("race.registration.lobby-waiting-returned")));
        p.sendMessage(color(plugin.pref() + plugin.msg().get(
                "race.registration.lobby-back-window",
                "minutes", String.valueOf(backWindowMinutes),
                "seconds", String.valueOf(backWindowSeconds))));
        p.sendMessage(Text.cmd(plugin.msg().get("race.registration.lobby-back-click"), backCommand));
    }

    /** Clears one player's crash-recovery entry after a confirmed return, unless shutting down. */
    private void clearRecoveryFor(UUID playerId) {
        if (preserveRecoveryOnShutdown || playerId == null || plugin.getCrashRecoveryStore() == null) return;
        plugin.getCrashRecoveryStore().clear(java.util.Set.of(playerId));
    }

    /** Returns a rejected participant (fee denied / lights missing) to their saved location. */
    private void sendRejectedParticipantBack(Player p) {
        if (p == null || !p.isOnline()) return;
        if (lobbyReturnAfterEnd || getLobbyLocation() == null) {
            cleanupRaceVehicleForPlayer(p.getUniqueId());
            returnToSavedLocation(p);
            return;
        }
        sendParticipantBackAfterRace(p.getUniqueId(), p);
    }

    private void scheduleBackExpiryNotice(UUID playerId, long expiresAt) {
        cancelBackExpiryTask(playerId);
        long remainingMillis = Math.max(1L, expiresAt - System.currentTimeMillis());
        long delayTicks = Math.max(1L, (remainingMillis + 49L) / 50L);
        SchedulerCompat.TaskHandle handle = SchedulerCompat.runLater(plugin, () -> {
            Long currentExpiresAt = preLobbyBackExpiresAt.get(playerId);
            if (!Objects.equals(currentExpiresAt, expiresAt)) return;
            long now = System.currentTimeMillis();
            if (now < expiresAt) {
                scheduleBackExpiryNotice(playerId, expiresAt);
                return;
            }

            preLobbyBackExpiresAt.remove(playerId);
            preLobbyLocations.remove(playerId);
            backExpiryTasks.remove(playerId);

            Player p = Bukkit.getPlayer(playerId);
            if (p != null && p.isOnline()) {
                p.sendMessage(color(plugin.pref() + plugin.msg().get("race.registration.lobby-back-expired")));
                p.playSound(p.getLocation(), org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
            }
        }, delayTicks);
        backExpiryTasks.put(playerId, handle);
    }

    private void cancelBackExpiryTask(UUID playerId) {
        SchedulerCompat.TaskHandle handle = backExpiryTasks.remove(playerId);
        if (handle != null) {
            try { handle.cancel(); } catch (Exception ignored) { plugin.getLogger().finer("Failed to cancel back expiry task: " + ignored.getMessage()); }
        }
    }

    private void cancelAllBackExpiryTasks() {
        for (UUID playerId : new ArrayList<>(backExpiryTasks.keySet())) {
            cancelBackExpiryTask(playerId);
        }
    }

    private void restoreFromLobbyIfNeeded(Player p, boolean onlyWhenLeaving) {
        if (p == null || !p.isOnline()) return;
        if (onlyWhenLeaving && !lobbyReturnOnLeave) return;
        UUID playerId = p.getUniqueId();
        Location prev = preLobbyLocations.remove(playerId);
        preLobbyBackExpiresAt.remove(playerId);
        cancelBackExpiryTask(playerId);
        if (prev != null && prev.getWorld() != null) {
            boolean teleported;
            try {
                teleported = p.teleport(prev);
            } catch (Throwable throwable) {
                plugin.getLogger().finer("Failed to return " + p.getName() + " from lobby: " + throwable.getMessage());
                teleported = false;
            }
            if (!teleported) {
                preLobbyLocations.putIfAbsent(playerId, prev);
                return;
            }
            p.sendMessage(color(plugin.pref() + plugin.msg().get("race.registration.lobby-returned")));
            clearRecoveryFor(playerId);
        }
    }

    private void restoreLobbyForRegistered(boolean onlyWhenLeaving) {
        if (onlyWhenLeaving && !lobbyReturnOnLeave) return;
        for (UUID id : new ArrayList<>(registered)) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                Location prev = preLobbyLocations.remove(id);
                preLobbyBackExpiresAt.remove(id);
                cancelBackExpiryTask(id);
                if (prev != null && prev.getWorld() != null) {
                    boolean teleported;
                    try {
                        teleported = p.teleport(prev);
                    } catch (Throwable throwable) {
                        plugin.getLogger().finer("Failed to return " + p.getName() + " from lobby: " + throwable.getMessage());
                        teleported = false;
                    }
                    if (!teleported) {
                        preLobbyLocations.putIfAbsent(id, prev);
                        continue;
                    }
                    p.sendMessage(color(plugin.pref() + plugin.msg().get("race.registration.lobby-returned")));
                    clearRecoveryFor(id);
                }
            }
        }
    }

    public List<Player> placeAtStartsWithBoats(List<Player> participants) {
        List<Player> placed = new ArrayList<>();
        List<TrackConfig.StartSlot> starts = track.getStarts();
        if (starts.isEmpty()) return placed;
        // Defensive: remove any stale race boats before spawning a new grid.
        cleanupRaceVehicles();

        // 1) Build slot assignment map (slotIndex -> player)
        java.util.Map<Integer, Player> slotToPlayer = new java.util.HashMap<>();
        java.util.Set<UUID> unassigned = new java.util.LinkedHashSet<>();
        for (Player p : participants) {
            Integer custom = track.getCustomStartSlot(p.getUniqueId());
            if (custom != null && custom >= 0 && custom < starts.size() && !slotToPlayer.containsKey(custom)) {
                slotToPlayer.put(custom, p);
            } else {
                unassigned.add(p.getUniqueId());
            }
        }
        // 2) Order unassigned by best known time (ascending), players without time go last preserving registration order
        java.util.List<Player> unassignedPlayers = new java.util.ArrayList<>();
        for (UUID id : unassigned) { Player p = Bukkit.getPlayer(id); if (p != null) unassignedPlayers.add(p); }
        unassignedPlayers.sort((a,b) -> {
            Long ta = track.getBestTime(a.getUniqueId(), totalLaps);
            Long tb = track.getBestTime(b.getUniqueId(), totalLaps);
            if (ta == null) ta = track.getBestTime(a.getUniqueId());
            if (tb == null) tb = track.getBestTime(b.getUniqueId());
            if (ta == null && tb == null) return 0;
            if (ta == null) return 1; // a after b
            if (tb == null) return -1; // a before b
            return Long.compare(ta, tb);
        });
        // 3) Fill remaining free slots in natural order
        java.util.List<Integer> freeSlots = new java.util.ArrayList<>();
        for (int i = 0; i < starts.size(); i++) if (!slotToPlayer.containsKey(i)) freeSlots.add(i);
        java.util.Iterator<Player> it = unassignedPlayers.iterator();
        for (int idx : freeSlots) {
            if (!it.hasNext()) break;
            slotToPlayer.put(idx, it.next());
        }

        // 4) Place players into their assigned slots sequentially by slot index
        java.util.List<Integer> finalSlots = new java.util.ArrayList<>(slotToPlayer.keySet());
        java.util.Collections.sort(finalSlots);
        for (int i : finalSlots) {
            if (i < 0 || i >= starts.size()) continue;
            Player p = slotToPlayer.get(i);
            if (p == null) continue;
            var s = starts.get(i);
            org.bukkit.World w = Bukkit.getWorld(s.world);
            if (w == null) continue;
            Location loc = new Location(w, s.x, s.y, s.z, (float) s.yaw, 0.0f);
            if (p.isInsideVehicle()) {
                try { p.leaveVehicle(); } catch (Throwable ignored) { }
            }
            for (org.bukkit.entity.Entity nearby : w.getNearbyEntities(loc, 1.2, 1.2, 1.2)) {
                // Only clean up boats spawned by this plugin. Never destroy arbitrary player-owned
                // boats parked near a start slot; and never delete boats already assigned to
                // another racer on this grid (close start slots).
                if (!isBoatEntity(nearby)) continue;
                if (raceVehicleIds.contains(nearby.getUniqueId())) continue;
                if (!isPluginRaceBoat(nearby)) continue;
                try { nearby.remove(); } catch (Throwable ignored) { }
            }
            String selectedBoat = plugin.getTeamManager()
                    .getTeamByMember(p.getUniqueId())
                    .map((Team t) -> t.getBoatType(p.getUniqueId()))
                    .orElse(Material.OAK_BOAT.name());
            String normalizedBoat = normalizeBoatMaterialName(selectedBoat);
            boolean chest = normalizedBoat.contains("_CHEST_");
            org.bukkit.entity.Vehicle spawned = spawnRaceVehicle(w, loc, normalizedBoat, chest);
            if (spawned == null) {
                plugin.getLogger().warning("Could not spawn race boat for " + p.getName() + "; skipping start slot #" + (i + 1) + ".");
                continue;
            }
            // Apply selected boat/raft model immediately and with delayed retries.
            // This complements material-specific entity spawn on mixed API versions.
            applyBoatVariantReliably(spawned, normalizedBoat);
            registerRaceVehicle(p.getUniqueId(), spawned);
            // Spawn before teleporting: if the boat cannot be created (or the teleport is
            // blocked), the player stays at their previous location instead of being stranded
            // on the start grid without a boat.
            if (!teleportRacer(p, loc)) {
                plugin.getLogger().warning("Could not teleport " + p.getName() + " to start slot #" + (i + 1) + "; removing spawned boat.");
                raceVehicleIds.remove(spawned.getUniqueId());
                raceVehicleByPlayer.remove(p.getUniqueId(), spawned.getUniqueId());
                try { spawned.remove(); } catch (Throwable ignored) { }
                continue;
            }
            if (!spawned.addPassenger(p)) {
                try {
                    SchedulerCompat.runNow(plugin, () -> {
                        if (spawned.isValid() && p.isOnline() && !p.isInsideVehicle()) spawned.addPassenger(p);
                    });
                } catch (Throwable ignored) {
                }
            }
            placed.add(p);
        }
        return placed;
    }

    private org.bukkit.entity.Vehicle spawnRaceVehicle(org.bukkit.World world, Location location, String preferredTypeName, boolean chestFallback) {
        java.util.LinkedHashSet<String> candidates = new java.util.LinkedHashSet<>();
        if (preferredTypeName != null && !preferredTypeName.isBlank()) {
            candidates.add(preferredTypeName.trim().toUpperCase(Locale.ROOT));
        }
        if (chestFallback) {
            candidates.add("OAK_CHEST_BOAT");
            candidates.add("OAK_BOAT");
        } else {
            candidates.add("OAK_BOAT");
        }

        for (String candidate : candidates) {
            try {
                org.bukkit.entity.EntityType type = org.bukkit.entity.EntityType.valueOf(candidate);
                org.bukkit.entity.Entity entity = world.spawnEntity(location, type);
                if (entity instanceof org.bukkit.entity.Vehicle vehicle) {
                    return vehicle;
                }
                plugin.getLogger().finer("Spawned non-vehicle entity for boat candidate " + candidate + ": " + entity.getType().name());
            } catch (IllegalArgumentException ignored) {
                // Candidate not available on this server/API version.
            } catch (Exception ex) {
                plugin.getLogger().finer("Failed to spawn race vehicle candidate " + candidate + ": " + ex.getMessage());
            }
        }
        return null;
    }

    private static String normalizeBoatMaterialName(String raw) {
        if (raw == null || raw.isBlank()) return Material.OAK_BOAT.name();
        String upper = raw.trim().toUpperCase(Locale.ROOT);

        if (upper.equals("BOAT")) return "OAK_BOAT";
        if (upper.equals("CHEST_BOAT")) return "OAK_CHEST_BOAT";
        if (upper.equals("RAFT") || upper.equals("BAMBOO_BOAT")) return "BAMBOO_RAFT";
        if (upper.equals("CHEST_RAFT") || upper.equals("BAMBOO_CHEST_BOAT")) return "BAMBOO_CHEST_RAFT";

        if (upper.endsWith("_BOAT") || upper.endsWith("_CHEST_BOAT") || upper.endsWith("_RAFT") || upper.endsWith("_CHEST_RAFT")) {
            return upper;
        }

        if (upper.startsWith("BAMBOO")) {
            return upper.contains("CHEST") ? "BAMBOO_CHEST_RAFT" : "BAMBOO_RAFT";
        }

        return upper + "_BOAT";
    }

    private void applyBoatVariantReliably(org.bukkit.entity.Vehicle vehicle, String materialName) {
        if (vehicle == null || materialName == null || materialName.isBlank()) return;
        applyBoatVariantUniversal(vehicle, materialName);
        SchedulerCompat.runLater(plugin, () -> {
            if (vehicle.isValid()) applyBoatVariantUniversal(vehicle, materialName);
        }, 1L);
        SchedulerCompat.runLater(plugin, () -> {
            if (vehicle.isValid()) applyBoatVariantUniversal(vehicle, materialName);
        }, 10L);
    }

    private void registerRaceVehicle(UUID playerId, org.bukkit.entity.Vehicle vehicle) {
        if (vehicle == null) return;
        UUID vehicleId = vehicle.getUniqueId();
        try {
            vehicle.getPersistentDataContainer().set(
                    new org.bukkit.NamespacedKey(plugin, "race_boat"),
                    org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
        } catch (Throwable ignored) {
        }
        raceVehicleIds.add(vehicleId);
        if (playerId != null) raceVehicleByPlayer.put(playerId, vehicleId);
    }

    private void removeRaceVehicleEntity(UUID vehicleId) {
        if (vehicleId == null) return;
        org.bukkit.entity.Entity trackedVehicle = Bukkit.getEntity(vehicleId);
        if (trackedVehicle == null || !trackedVehicle.isValid()) return;
        if (!isBoatEntity(trackedVehicle)) return;
        try {
            trackedVehicle.remove();
        } catch (Throwable ignored) {
        }
    }

    private void removeRaceVehicleEntityLater(UUID vehicleId) {
        if (vehicleId == null) return;
        try {
            SchedulerCompat.runNow(plugin, () -> removeRaceVehicleEntity(vehicleId));
        } catch (Throwable ignored) {
            // Plugin disabled/shutting down: the orphan boat cleanup on next start handles it.
        }
    }

    /**
     * Defers race-boat removal to the next tick when the owner is disconnecting or dying in a
     * countdown. Calling Player#leaveVehicle or Entity#remove while the quitting player is still
     * a passenger during PlayerQuitEvent/PlayerDeathEvent can fire a PlayerTeleportEvent with a
     * null destination and make WorldGuard throw a NullPointerException on Paper 26.x.
     */
    private void cleanupRaceVehicleDeferred(UUID playerId) {
        if (playerId == null) return;
        UUID vehicleId = raceVehicleByPlayer.remove(playerId);
        if (vehicleId == null) return;
        raceVehicleIds.remove(vehicleId);
        removeRaceVehicleEntityLater(vehicleId);
    }

    /** Deferred cleanup of every tracked race vehicle for a disconnect/teardown path. */
    private void cleanupRaceVehiclesOnDisconnect() {
        if (raceVehicleIds.isEmpty() && raceVehicleByPlayer.isEmpty()) return;
        java.util.List<UUID> ids = new ArrayList<>(raceVehicleIds);
        raceVehicleIds.clear();
        raceVehicleByPlayer.clear();
        for (UUID vehicleId : ids) removeRaceVehicleEntityLater(vehicleId);
    }

    private void cleanupRaceVehicleForPlayer(UUID playerId) {
        if (playerId == null) return;

        Player p = Bukkit.getPlayer(playerId);
        if (p != null && p.isOnline() && p.isInsideVehicle()) {
            dismountVehicle(p, true);
        }

        UUID vehicleId = raceVehicleByPlayer.remove(playerId);
        if (vehicleId == null) return;

        raceVehicleIds.remove(vehicleId);
        removeRaceVehicleEntity(vehicleId);
    }

    private void cleanupRaceVehicles() {
        if (raceVehicleIds.isEmpty() && raceVehicleByPlayer.isEmpty()) return;

        // First dismount participants still riding tracked race vehicles.
        for (UUID playerId : new ArrayList<>(raceVehicleByPlayer.keySet())) {
            Player p = Bukkit.getPlayer(playerId);
            if (p != null && p.isOnline() && p.isInsideVehicle()) {
                try {
                    dismountVehicle(p, true);
                } catch (Throwable throwable) {
                    plugin.getLogger().finer("Failed to dismount racer " + p.getName() + ": " + throwable.getMessage());
                }
            }
        }

        // Then remove any remaining tracked race vehicles by entity id.
        for (UUID vehicleId : new ArrayList<>(raceVehicleIds)) {
            removeRaceVehicleEntity(vehicleId);
        }

        raceVehicleIds.clear();
        raceVehicleByPlayer.clear();
    }

    // Try to set wood/raft variant on Boat or ChestBoat by reflecting setVariant or setBoatType
    @SuppressWarnings({"unchecked","rawtypes"})
    private static void applyBoatVariantUniversal(Object boatEntity, String materialName) {
        if (boatEntity == null || materialName == null) return;
        String upper = materialName.toUpperCase(Locale.ROOT);
        String base = upper
                .replace("_CHEST_BOAT", "")
                .replace("_BOAT", "")
                .replace("_CHEST_RAFT", "")
                .replace("_RAFT", "");
        // Normalize raft tokens to BAMBOO
        if (base.isEmpty() || base.equals("RAFT") || upper.contains("BAMBOO")) {
            base = "BAMBOO";
        }
        Class<?> cls = boatEntity.getClass();
        // 1) setVariant(Enum)
    try {
            java.lang.reflect.Method m = null;
            for (java.lang.reflect.Method mm : cls.getMethods()) {
                if (mm.getName().equals("setVariant") && mm.getParameterCount() == 1 && mm.getParameterTypes()[0].isEnum()) { m = mm; break; }
            }
            if (m != null) {
                Class<?> enumType = m.getParameterTypes()[0];
                Enum variant = Enum.valueOf((Class) enumType.asSubclass(Enum.class), base);
                m.invoke(boatEntity, variant);
                return;
            }
    } catch (Exception ignored) { var inst = BoatRacingPlugin.getInstance(); if (inst != null) inst.getLogger().finer("setVariant invocation failed: " + ignored.getMessage()); }
        // 2) setBoatType(Enum)
    try {
            java.lang.reflect.Method m = null;
            for (java.lang.reflect.Method mm : cls.getMethods()) {
                if (mm.getName().equals("setBoatType") && mm.getParameterCount() == 1 && mm.getParameterTypes()[0].isEnum()) { m = mm; break; }
            }
            if (m != null) {
                Class<?> enumType = m.getParameterTypes()[0];
                Enum type = null;
                try { type = Enum.valueOf((Class) enumType.asSubclass(Enum.class), base); } catch (IllegalArgumentException ex) { /* map unknown to OAK */ }
                if (type == null) {
                    try { type = Enum.valueOf((Class) enumType.asSubclass(Enum.class), "OAK"); } catch (Exception ignored2) { var inst = BoatRacingPlugin.getInstance(); if (inst != null) inst.getLogger().finer("Failed to map boat enum to OAK: " + ignored2.getMessage()); }
                }
                if (type != null) m.invoke(boatEntity, type);
            }
    } catch (Exception ignored) { var inst = BoatRacingPlugin.getInstance(); if (inst != null) inst.getLogger().finer("setBoatType invocation failed: " + ignored.getMessage()); }
    }

    // --- Countdown with 5 start lights and false-start check ---
    public boolean startRaceWithCountdown(List<Player> participants) {
        return startRaceWithCountdown(participants, false);
    }

    public boolean startRaceWithCountdown(List<Player> participants, boolean practice) {
        clearCountdownLock();
        preStartPenalties.clear();
        practiceMode = practice;
        List<Player> roster = participants == null ? new ArrayList<>() : new ArrayList<>(participants);
        practicePlayerId = (practice && !roster.isEmpty()) ? roster.get(0).getUniqueId() : null;
        persistRecoveryLocations(roster);
        List<TrackConfig.LightPos> ls = track.getLights();
        if (ls.size() != 5 && !practice && plugin.getConfig().getBoolean("racing.require-lights", false)) {
            clearCountdownLock();
            for (Player participant : roster) {
                participant.sendMessage(color(plugin.pref() + plugin.msg().get("race.lights-required")));
                sendRejectedParticipantBack(participant);
            }
            cleanupRaceVehicles();
            partyMode = false;
            clearPracticeSessionState();
            plugin.getLogger().warning("Race on " + getTrackName()
                    + " was not started: racing.require-lights is true and the track has "
                    + ls.size() + "/5 start lights.");
            return false;
        }
        if (!practice && !roster.isEmpty()) {
            List<Player> denied = chargeEntryFees(roster, false);
            if (!denied.isEmpty()) {
                for (Player participant : denied) sendRejectedParticipantBack(participant);
                roster.removeAll(denied);
            }
        }
        if (roster.isEmpty()) {
            clearCountdownLock();
            cleanupRaceVehicles();
            partyMode = false;
            clearPracticeSessionState();
            return false;
        }
        if (ls.size() != 5) {
            clearCountdownLock();
            return startRaceSafely(roster, practice);
        }
        setCountdownLock(roster);
        long generation = ++countdownGeneration;

        // Prepare per-player origin and forward vectors
        Map<UUID, Location> origins = new HashMap<>();
        Map<UUID, org.bukkit.util.Vector> forwards = new HashMap<>();
        Set<UUID> penalized = new HashSet<>();
        for (Player p : roster) {
            Location loc = p.getLocation().clone();
            origins.put(p.getUniqueId(), loc);
            double rad = Math.toRadians(loc.getYaw());
            org.bukkit.util.Vector fwd = new org.bukkit.util.Vector(-Math.sin(rad), 0, Math.cos(rad));
            if (fwd.lengthSquared() > 0) fwd.normalize();
            forwards.put(p.getUniqueId(), fwd);
        }

        // Ensure all lamps start unlit
        for (var lp : ls) {
            org.bukkit.block.Block b = lp.getBlock();
            if (b != null && b.getType() == org.bukkit.Material.REDSTONE_LAMP) {
                org.bukkit.block.data.BlockData bd = b.getBlockData();
                if (bd instanceof org.bukkit.block.data.Lightable lightable) {
                    if (lightable.isLit()) { lightable.setLit(false); b.setBlockData(lightable, false); }
                }
            }
        }

        final int[] idx = {0};
        final boolean[] goScheduled = {false};
        final boolean[] goDone = {false};
        final SchedulerCompat.TaskHandle[] taskRef = new SchedulerCompat.TaskHandle[1];
    final SchedulerCompat.TaskHandle[] checkTaskRef = new SchedulerCompat.TaskHandle[1];

        // False start checker (every 2 ticks) until GO
     if (enableFalseStartPenalty) {
            this.countdownCheckTask = checkTaskRef[0] = SchedulerCompat.runTimer(plugin, () -> {
                if (goDone[0] || generation != countdownGeneration || running) return;
                for (Player p : roster) {
                    if (penalized.contains(p.getUniqueId()) || !p.isOnline()) continue;
                    Location origin = origins.get(p.getUniqueId());
                    org.bukkit.util.Vector fwd = forwards.get(p.getUniqueId());
                    if (origin == null || fwd == null) continue;
                    Location now = p.getLocation();
                    if (!now.getWorld().equals(origin.getWorld())) continue;
                    org.bukkit.util.Vector delta = now.toVector().subtract(origin.toVector());
                    double forwardDist = delta.dot(fwd);
                    if (forwardDist > 0.25) {
                        penalized.add(p.getUniqueId());
                        long add = (long) Math.round(falseStartPenaltySeconds * 1000.0);
                        preStartPenalties.merge(p.getUniqueId(), add, Long::sum);
                        p.sendMessage(color(plugin.pref() + plugin.msg().get("race.false-start", "time", formatSeconds(add))));
                        if (!practiceMode) {
                            broadcast(color(plugin.msg().get("race.false-start-broadcast", "player", p.getName(), "time", formatSeconds(add))));
                        }
                        p.playSound(p.getLocation(), org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.8f);
                    }
                }
            }, 1L, 2L);
        }

        // Lights countdown (1 per second)
        this.countdownLightTask = taskRef[0] = SchedulerCompat.runTimer(plugin, () -> {
            if (idx[0] >= ls.size()) {
                if (goScheduled[0]) return;
                goScheduled[0] = true;
                if (taskRef[0] != null) taskRef[0].cancel();
                // Keep false-start checker running until actual GO
                double jitter = lightsOutJitterSeconds > 0.0 ? Math.random() * lightsOutJitterSeconds : 0.0;
                long delayTicks = Math.max(0L, Math.round((lightsOutDelaySeconds + jitter) * 20.0));
                if (countdownGoTask != null) countdownGoTask.cancel();
                countdownGoTask = SchedulerCompat.runLater(plugin, () -> {
                    if (generation != countdownGeneration) return;
                    countdownGoTask = null;
                    goDone[0] = true;
                    // Now turn all lights off and GO
                    for (var lp2 : ls) {
                        org.bukkit.block.Block b2 = lp2.getBlock();
                        if (b2 != null && b2.getType() == org.bukkit.Material.REDSTONE_LAMP) {
                            org.bukkit.block.data.BlockData bd2 = b2.getBlockData();
                            if (bd2 instanceof org.bukkit.block.data.Lightable lightable2) {
                                if (lightable2.isLit()) { lightable2.setLit(false); b2.setBlockData(lightable2, false); }
                            }
                        }
                    }
                    if (checkTaskRef[0] != null) checkTaskRef[0].cancel();
                    java.util.Set<UUID> withdrawn = new java.util.HashSet<>(countdownWithdrawnParticipants);
                    clearCountdownLock();
                    List<Player> active = new ArrayList<>();
                    for (Player p : roster) {
                        if (p != null && p.isOnline() && !p.isDead()
                                && !withdrawn.contains(p.getUniqueId())) active.add(p);
                        else if (p != null) {
                            preStartPenalties.remove(p.getUniqueId());
                            refundEntryFee(p.getUniqueId());
                        }
                    }
                    if (active.isEmpty()) {
                        cleanupRaceVehicles();
                        preStartPenalties.clear();
                        partyMode = false;
                        clearPracticeSessionState();
                        return;
                    }
                    Collection<Player> recipsGo = raceAudience(active);
                    for (Player p : recipsGo) p.sendMessage(color(plugin.msg().get("race.go")));
                    for (Player p : recipsGo) p.playSound(p.getLocation(), org.bukkit.Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.2f);
                    startRaceSafely(active, practice);
                }, delayTicks);
                return;
            }
            var lp = ls.get(idx[0]);
            org.bukkit.block.Block b = lp.getBlock();
            if (b != null && b.getType() == org.bukkit.Material.REDSTONE_LAMP) {
                org.bukkit.block.data.BlockData bd = b.getBlockData();
                if (bd instanceof org.bukkit.block.data.Lightable lightable) {
                    lightable.setLit(true);
                    b.setBlockData(lightable, false);
                }
            }
            int remaining = ls.size() - idx[0];
            Collection<Player> recips = raceAudience(roster);
            for (Player p : recips) p.sendMessage(color(plugin.msg().get("race.starting-countdown", "count", String.valueOf(remaining))));
            for (Player p : recips) p.playSound(p.getLocation(), org.bukkit.Sound.BLOCK_NOTE_BLOCK_HAT, 0.9f, 1.6f);
            idx[0]++;
        }, 0L, 20L);
        return true;
    }

    private void setCountdownLock(Collection<Player> participants) {
        countdownLockedParticipants.clear();
        for (Player p : participants) {
            if (p != null) countdownLockedParticipants.add(p.getUniqueId());
        }
    }

    private void clearCountdownLock() {
        countdownGeneration++;
        if (countdownLightTask != null) { try { countdownLightTask.cancel(); } catch (Exception ignored) {} countdownLightTask = null; }
        if (countdownCheckTask != null) { try { countdownCheckTask.cancel(); } catch (Exception ignored) {} countdownCheckTask = null; }
        if (countdownGoTask != null) { try { countdownGoTask.cancel(); } catch (Exception ignored) {} countdownGoTask = null; }
        countdownLockedParticipants.clear();
        countdownWithdrawnParticipants.clear();
        resetCountdownLamps();
    }

    private void resetCountdownLamps() {
        if (track == null) return;
        for (TrackConfig.LightPos lp : track.getLights()) {
            if (lp == null) continue;
            org.bukkit.block.Block block = lp.getBlock();
            if (block == null || block.getType() != Material.REDSTONE_LAMP) continue;
            org.bukkit.block.data.BlockData data = block.getBlockData();
            if (data instanceof org.bukkit.block.data.Lightable lightable && lightable.isLit()) {
                lightable.setLit(false);
                block.setBlockData(lightable, false);
            }
        }
    }

    // --- Scoreboard (sidebar) showing Lap, Checkpoints, and Time ---
    private void setupPlayerBoard(Player p) {
        try {
            scoreboardRestoreTokens.merge(p.getUniqueId(), 1L, Long::sum);
            ScoreboardManager sm = Bukkit.getScoreboardManager();
            if (sm == null) return;
            UUID pid = p.getUniqueId();
            Scoreboard current = p.getScoreboard();
            Scoreboard main = sm.getMainScoreboard();

            // Hard compatibility mode: if player is already on an external/custom board,
            // do not touch sidebar at all (ActionBar-only during race).
            boolean externalBoard = current != null && current != main && !isBoatRacingBoard(current);
            if (externalBoard) {
                previousScoreboards.putIfAbsent(pid, current);
                sidebarDisabledPlayers.add(pid);
                scoreboards.remove(pid);
                overlayPlayers.remove(pid);
                previousSidebarObjectives.remove(pid);
                return;
            }

            sidebarDisabledPlayers.remove(pid);
            // Preserve the player's active board so external plugins (e.g. SimpleScore) can be restored.
            // Never overwrite with our own board if setup gets called again during the race.
            if (current != null && !isBoatRacingBoard(current)) {
                previousScoreboards.put(pid, current);
            }
            Scoreboard sb = null;
            boolean canOverlay = current != null && current != main && !isBoatRacingBoard(current);
            if (canOverlay && current != null) {
                sb = current;
                overlayPlayers.add(pid);
                previousSidebarObjectives.putIfAbsent(pid, current.getObjective(DisplaySlot.SIDEBAR));
            } else {
                sb = sm.getNewScoreboard();
                if (sb == null) return;
                overlayPlayers.remove(pid);
                previousSidebarObjectives.remove(pid);
            }
            Objective obj = sb.getObjective(SCOREBOARD_OBJECTIVE_NAME); // constant name to play nice with external plugins (e.g., TAB)
            if (obj == null) {
                obj = sb.registerNewObjective(
                    SCOREBOARD_OBJECTIVE_NAME,
                    Criteria.DUMMY,
                    Text.c(plugin.getConfig().getString("racing.ui.scoreboard.title", "&6BoatRacing"))
                );
            }
            obj.setDisplaySlot(DisplaySlot.SIDEBAR);
            for (int i = 0; i < SCOREBOARD_ENTRIES.length; i++) {
                String teamName = "br_ln_" + (i+1);
                org.bukkit.scoreboard.Team t = sb.getTeam(teamName); if (t == null) t = sb.registerNewTeam(teamName);
                t.addEntry(SCOREBOARD_ENTRIES[i]);
            }
            if (!canOverlay) {
                p.setScoreboard(sb);
            }
            scoreboards.put(pid, sb);
    } catch (Exception ignored) { BoatRacingPlugin.getInstance().getLogger().finer("setupPlayerBoard failed: " + ignored.getMessage()); }
    }

    private int simpleScoreRefixTickCounter = 39;

    /** Cheap signature of everything that changes the sidebar lines for one viewer. */
    private String sidebarSignature(UUID viewerId,
                                    java.util.List<java.util.Map.Entry<UUID, RaceState>> ordered,
                                    RaceState viewerState) {
        StringBuilder builder = new StringBuilder(Math.max(16, ordered.size() * 24));
        builder.append(viewerId).append(':');
        for (java.util.Map.Entry<UUID, RaceState> entry : ordered) {
            RaceState state = entry.getValue();
            builder.append(entry.getKey()).append(',').append(state.lap).append(',')
                    .append(state.nextCheckpoint).append(',').append(state.finished).append(',')
                    .append(state.forfeited).append(',')
                    .append(pitCount.getOrDefault(entry.getKey(), 0)).append(';');
        }
        if (viewerState != null) {
            builder.append('|').append(viewerState.lap).append(',').append(viewerState.nextCheckpoint);
        }
        builder.append('|').append(totalLaps).append(',').append(mandatoryPitstops);
        builder.append('|').append(sbShowPos).append(sbShowLap).append(sbShowCP)
                .append(sbShowPit).append(sbShowName);
        builder.append('|').append(plugin.getConfig().getString("racing.ui.scoreboard.player-line", ""))
                .append('|').append(plugin.getConfig().getString("racing.ui.scoreboard.finished-line", ""));
        return builder.toString();
    }

    private void startScoreboard() {
        if (scoreboardTask != null) return;
        scoreboardTask = SchedulerCompat.runTimer(plugin, () -> {
            // Periodically re-hide SimpleScore to prevent it from reclaiming the sidebar
            simpleScoreRefixTickCounter++;
            if (simpleScoreRefixTickCounter >= 40) {
                simpleScoreRefixTickCounter = 0;
                for (UUID id : new ArrayList<>(simpleScoreHiddenByBoatRacing)) {
                    Player p = Bukkit.getPlayer(id);
                    if (p != null && p.isOnline()) {
                        trySimpleScoreHide(p);
                    }
                }
            }

            // Build global ordering once per tick
            List<Map.Entry<UUID, RaceState>> ordered = getOrderedRaceEntries();

            int totalCPs = track.getCheckpoints().size();

            // End the race when the configured maximum duration is reached.
            if (!practiceMode) {
                int maxMinutes = plugin.getConfig().getInt("racing.max-race-minutes", 0);
                if (maxMinutes > 0 && System.currentTimeMillis() - startTime >= maxMinutes * 60_000L) {
                    enforceTimeLimit(maxMinutes);
                    return;
                }
            }

            // HUD labels: config overrides win, empty values fall back to the language bundle.
            String sbLapLabel = uiLabel("racing.ui.scoreboard.labels.lap", "race.scoreboard.lap", "L");
            String sbCheckpointLabel = uiLabel("racing.ui.scoreboard.labels.checkpoint", "race.scoreboard.checkpoint", "CP");
            String sbPitLabel = uiLabel("racing.ui.scoreboard.labels.pit", "race.scoreboard.pit", "PIT");
            String sbFinishedLabel = uiLabel("racing.ui.scoreboard.labels.finished", "race.scoreboard.finished", "FIN");
            String abLapFormat = uiLabel("racing.ui.actionbar.lap-format", "race.actionbar.lap", "&eL &f{lap}/{total}");
            String abCheckpointFormat = uiLabel("racing.ui.actionbar.checkpoint-format", "race.actionbar.checkpoint", "&eCP &f{done}/{total}");
            String abPitFormat = uiLabel("racing.ui.actionbar.pitstop-format", "race.actionbar.pitstop", "&ePit &f{done}/{total}");
            String abTimeFormat = uiLabel("racing.ui.actionbar.time-format", "race.actionbar.time", "&eTime &f{time}");
            String abSeparator = plugin.getConfig().getString("racing.ui.actionbar.separator", "  ");
            if (abSeparator == null) abSeparator = "  ";
            String sbPlayerLine = plugin.getConfig().getString("racing.ui.scoreboard.player-line", "");
            String sbFinishedLine = plugin.getConfig().getString("racing.ui.scoreboard.finished-line", "");
            if (sbPlayerLine == null) sbPlayerLine = "";
            if (sbFinishedLine == null) sbFinishedLine = "";

            // Update each viewer independently (to highlight own name)
            for (UUID viewerId : new ArrayList<>(states.keySet())) {
                Player viewer = Bukkit.getPlayer(viewerId);
                RaceState viewerState = states.get(viewerId);
                // Forfeited racers keep their scoreboard/action bar restored; never recreate them.
                if (viewer == null || viewerState == null || viewerState.forfeited) continue;
                Scoreboard sb = scoreboards.get(viewerId);
                if (sb == null && !sidebarDisabledPlayers.contains(viewerId)) {
                    setupPlayerBoard(viewer);
                    sb = scoreboards.get(viewerId);
                }

                if (sb != null) {
                    // Build lines for this viewer
                    // Reuse the built sidebar lines unless the race state changed for this viewer.
                    // Practice sidebars show live times, so they always rebuild.
                    java.util.List<Component> baseLines;
                    String sidebarSignature = practiceMode ? null
                            : sidebarSignature(viewerId, ordered, viewerState);
                    if (sidebarSignature != null
                            && sidebarSignature.equals(cachedSidebarSignatures.get(viewerId))
                            && cachedSidebarLines.containsKey(viewerId)) {
                        baseLines = cachedSidebarLines.get(viewerId);
                    } else {
                        baseLines = new java.util.ArrayList<>();
                    if (!practiceMode) {
                        // Spacer line to create space between title and first row
                        baseLines.add(Component.text(" "));
                    } else {
                        baseLines.add(Component.text(resolvePracticeStatusLine(), NamedTextColor.AQUA, TextDecoration.BOLD));
                        appendPracticeSidebarTimes(baseLines, viewerId, viewerState);
                    }

                    int maxRows = 10;
                    int rowCount = Math.min(maxRows, ordered.size());

                    // Build content segments without centering/padding (1.0.8 requirement)
                    String[] nameShown = new String[rowCount];
                    boolean[] isViewerRow = new boolean[rowCount];
                    for (int i = 0; i < rowCount; i++) {
                        Map.Entry<UUID, RaceState> e = ordered.get(i);
                        UUID pid = e.getKey();
                        // Name
                        String baseName;
                        Player online = Bukkit.getPlayer(pid);
                        if (online != null) {
                            baseName = safeRenderName(online);
                        } else {
                            baseName = safeOfflineName(Bukkit.getOfflinePlayer(pid));
                            if (baseName == null) baseName = pid.toString().substring(0, 8);
                        }
                        if (baseName == null) baseName = pid.toString().substring(0, 8);
                        String shown = baseName.length() > 12 ? baseName.substring(0, 12) + "..." : baseName;
                        nameShown[i] = shown;
                        boolean isViewer = pid.equals(viewerId);
                        isViewerRow[i] = isViewer;
                    }

                    for (int i = 0; i < rowCount; i++) {
                        Map.Entry<UUID, RaceState> e = ordered.get(i);
                        RaceState st = e.getValue();
                        String shown = nameShown[i];
                        boolean isViewer = isViewerRow[i];

                        String customLine = st.forfeited ? "" : st.finished ? sbFinishedLine : sbPlayerLine;
                        if (!customLine.isBlank()) {
                            String rendered = customLine
                                    .replace("{pos}", String.valueOf(i + 1))
                                    .replace("{player}", shown)
                                    .replace("{lap}", String.valueOf(Math.min(totalLaps, st.lap + 1)))
                                    .replace("{total_laps}", String.valueOf(totalLaps))
                                    .replace("{cp}", String.valueOf(st.nextCheckpoint))
                                    .replace("{total_cp}", String.valueOf(totalCPs))
                                    .replace("{pit}", String.valueOf(pitCount.getOrDefault(e.getKey(), 0)))
                                    .replace("{total_pit}", String.valueOf(mandatoryPitstops))
                                    .replace("{time}", st.finished ? formatSeconds(st.finishTime) : "");
                            baseLines.add(Text.c(rendered));
                            continue;
                        }

                        String rankStr = (i + 1) + ". ";
                        NamedTextColor rankColor = switch (i) {
                            case 0 -> NamedTextColor.GOLD;
                            case 1 -> NamedTextColor.GRAY; // silver-ish
                            case 2 -> NamedTextColor.DARK_RED; // bronze-ish alternative
                            default -> NamedTextColor.DARK_GRAY;
                        };
                        // No centering/padding
                        Component leftPad = Component.empty();
                        Component line;
                        if (st.forfeited) {
                            line = leftPad;
                            if (sbShowPos) line = line.append(Component.text(rankStr, rankColor));
                            line = line.append(Component.text("DNF", NamedTextColor.RED));
                            if (sbShowName) {
                                line = line.append(Component.text(" - ", NamedTextColor.DARK_GRAY))
                                        .append(Component.text(shown, isViewer ? NamedTextColor.GREEN : NamedTextColor.WHITE));
                            }
                        } else if (st.finished) {
                            line = leftPad;
                            if (sbShowPos) line = line.append(Component.text(rankStr, rankColor));
                            // finished: show FIN + time as lap/time segment if desired
                            Component finSeg = Component.text(sbFinishedLabel + " ", NamedTextColor.GREEN)
                                    .append(Component.text(formatSeconds(st.finishTime), NamedTextColor.WHITE));
                            // If neither lap nor CP are shown, we still show FIN/time always
                            line = line.append(finSeg);
                            if (sbShowName) {
                                line = line.append(Component.text(" - ", NamedTextColor.DARK_GRAY))
                                           .append(Component.text(shown, isViewer ? NamedTextColor.GREEN : NamedTextColor.WHITE));
                            }
                        } else {
                            Component lapC = Component.text(sbLapLabel + " ", NamedTextColor.YELLOW)
                                    .append(Component.text(st.lap + 1, NamedTextColor.WHITE))
                                    .append(Component.text("/", NamedTextColor.DARK_GRAY))
                                    .append(Component.text(totalLaps, NamedTextColor.WHITE));
                            Component cpC = Component.empty();
                            if (totalCPs > 0) {
                                cpC = Component.text(" " + sbCheckpointLabel + " ", NamedTextColor.YELLOW)
                                        .append(Component.text(st.nextCheckpoint, NamedTextColor.WHITE))
                                        .append(Component.text("/", NamedTextColor.DARK_GRAY))
                                        .append(Component.text(totalCPs, NamedTextColor.WHITE));
                            }
                            // Pitstops done/required, shown only if requirement > 0
                            Component pitC = Component.empty();
                            if (mandatoryPitstops > 0) {
                                int done = pitCount.getOrDefault(e.getKey(), 0);
                                pitC = Component.text(" " + sbPitLabel + " ", NamedTextColor.YELLOW)
                                        .append(Component.text(done, NamedTextColor.WHITE))
                                        .append(Component.text("/", NamedTextColor.DARK_GRAY))
                                        .append(Component.text(mandatoryPitstops, NamedTextColor.WHITE));
                            }
                            line = leftPad;
                            if (sbShowPos) line = line.append(Component.text(rankStr, rankColor));
                            if (sbShowLap) line = line.append(lapC);
                            if (sbShowCP && totalCPs > 0) line = line.append(cpC);
                            if (sbShowPit && mandatoryPitstops > 0) line = line.append(pitC);
                            if (sbShowName) line = line.append(Component.text(" - ", NamedTextColor.DARK_GRAY))
                                                    .append(Component.text(shown, isViewer ? NamedTextColor.GREEN : NamedTextColor.WHITE));
                        }
                        baseLines.add(line);
                    }

                        if (sidebarSignature != null) {
                            cachedSidebarLines.put(viewerId, baseLines);
                            cachedSidebarSignatures.put(viewerId, sidebarSignature);
                        }
                    }

                    // Extension HUD lines are rebuilt every tick: they can change without any
                    // race-state change (party points, carried item...), so they are never cached.
                    java.util.List<Component> lines = baseLines;
                    if (!plugin.getHudProviders().isEmpty()) {
                        lines = new java.util.ArrayList<>(baseLines);
                        for (es.jaie55.boatracing.api.HudProvider provider : plugin.getHudProviders()) {
                            try {
                                java.util.List<String> extra = provider.sidebarLines(viewer);
                                if (extra == null || extra.isEmpty()) continue;
                                for (String extraLine : extra) {
                                    if (extraLine == null || extraLine.isEmpty()) continue;
                                    lines.add(Text.c(extraLine));
                                }
                            } catch (Throwable throwable) {
                                plugin.getLogger().log(java.util.logging.Level.FINE,
                                        "Extension HUD provider failed: " + throwable.getMessage(), throwable);
                            }
                        }
                    }

                    Objective obj = sb.getObjective(SCOREBOARD_OBJECTIVE_NAME);
                    if (obj == null) continue;
                    int visibleLines = Math.min(lines.size(), SCOREBOARD_MAX_LINES);

                    // Push lines into scoreboard teams and show only used score entries.
                    for (int i = 0; i < SCOREBOARD_MAX_LINES; i++) {
                        String teamName = "br_ln_" + (i+1);
                        org.bukkit.scoreboard.Team t = sb.getTeam(teamName);
                        if (t == null) continue;
                        Component content = i < visibleLines ? lines.get(i) : Component.empty();
                        try { t.prefix(content); } catch (Exception ignored) { plugin.getLogger().finer("Failed to set scoreboard team prefix: " + ignored.getMessage()); }

                        String entry = SCOREBOARD_ENTRIES[i];
                        try {
                            if (i < visibleLines) obj.getScore(entry).setScore(visibleLines - i);
                            else sb.resetScores(entry);
                        } catch (Exception ignored) {
                            plugin.getLogger().finer("Failed to set/reset scoreboard score entry: " + ignored.getMessage());
                        }
                    }
                }

                // Send ActionBar with personal stats (omit CP when none). Update frequently for smooth ms
                int doneCP = Math.min(viewerState.nextCheckpoint, totalCPs);
                int displayLap = Math.min(totalLaps, viewerState.lap + 1);
                Component ab = Component.text("");
                boolean firstSeg = true;
                if (abShowLap) {
                    ab = ab.append(Text.c(abLapFormat
                            .replace("{lap}", String.valueOf(displayLap))
                            .replace("{total}", String.valueOf(totalLaps))));
                    firstSeg = false;
                }
                if (abShowCP && totalCPs > 0) {
                    if (!firstSeg) ab = ab.append(Component.text(abSeparator, NamedTextColor.DARK_GRAY));
                    ab = ab.append(Text.c(abCheckpointFormat
                            .replace("{done}", String.valueOf(doneCP))
                            .replace("{total}", String.valueOf(totalCPs))));
                    firstSeg = false;
                }
                if (abShowPit && mandatoryPitstops > 0) {
                    if (!firstSeg) ab = ab.append(Component.text(abSeparator, NamedTextColor.DARK_GRAY));
                    int done = pitCount.getOrDefault(viewerId, 0);
                    ab = ab.append(Text.c(abPitFormat
                            .replace("{done}", String.valueOf(done))
                            .replace("{total}", String.valueOf(mandatoryPitstops))));
                    firstSeg = false;
                }
                if (abShowTime) {
                    if (!firstSeg) ab = ab.append(Component.text(abSeparator, NamedTextColor.DARK_GRAY));
                    ab = ab.append(Text.c(abTimeFormat.replace("{time}", formatSeconds(timeFor(viewerState)))));
                }
                if (!plugin.getHudProviders().isEmpty()) {
                    for (es.jaie55.boatracing.api.HudProvider provider : plugin.getHudProviders()) {
                        try {
                            String suffix = provider.actionBarSuffix(viewer);
                            if (suffix == null || suffix.isEmpty()) continue;
                            ab = ab.append(Component.text(abSeparator, NamedTextColor.DARK_GRAY)).append(Text.c(suffix));
                        } catch (Throwable throwable) {
                            plugin.getLogger().log(java.util.logging.Level.FINE,
                                    "Extension action bar provider failed: " + throwable.getMessage(), throwable);
                        }
                    }
                }
                try { viewer.sendActionBar(ab); } catch (Exception ignored) { plugin.getLogger().finer("sendActionBar failed for " + viewer.getName() + ": " + ignored.getMessage()); }
            }
        }, 0L, plugin.getPerformanceProfile().scaleTicks(2));
    }

    // Produce a readable player name. Prefer displayName but strip rank prefixes
    // and fall back to the account username. Preserve leading '.' for Bedrock.
    private String safeRenderName(Player online) {
        String account = online.getName();
        String raw;
        try {
            raw = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(online.displayName());
        } catch (Exception t) {
            // If displayName serialization fails, fall back to the account username.
            raw = account;
        }
        if (raw == null || raw.isEmpty()) raw = account;

        // Try to find the account name inside the raw display name (case-insensitive) and use from there
        String rawLower = raw.toLowerCase(java.util.Locale.ROOT);
        String accLower = account != null ? account.toLowerCase(java.util.Locale.ROOT) : "";
        String base;
        int idx = !accLower.isEmpty() ? rawLower.indexOf(accLower) : -1;
        if (idx >= 0) {
            base = raw.substring(idx).trim();
        } else {
            base = stripLeadingWrappers(raw).trim();
        }
    if (base == null || base.isEmpty()) base = account != null ? account : "";
    // Ensure leading '.' is visible for Bedrock (account name starts with '.')
    if (account != null && account.startsWith(".") && (base.isEmpty() || !base.startsWith("."))) {
            base = "." + base;
        }
    return base != null ? base : "";
    }

    // Remove leading bracketed wrappers like [Rank], (Rank), {Rank}, <Rank>, repeated
    private static String stripLeadingWrappers(String s) {
        String out = s;
        boolean changed = true;
        while (changed) {
            changed = false;
            String trimmed = out.trim();
            String next = trimmed.replaceFirst("^(?:\\[[^\\]]*\\]|\\([^)]*\\)|\\{[^}]*\\}|<[^>]*>)+\\s*", "");
            if (!next.equals(trimmed)) { out = next; changed = true; }
        }
        return out;
    }

    private void stopScoreboard() {
        simpleScoreRefixTickCounter = 0;
        cachedSidebarLines.clear();
        cachedSidebarSignatures.clear();
        if (scoreboardTask != null) {
            try { scoreboardTask.cancel(); } catch (Exception ignored) { plugin.getLogger().finer("Failed to cancel scoreboard task: " + ignored.getMessage()); }
            scoreboardTask = null;
        }
        java.util.Set<UUID> ids = new java.util.LinkedHashSet<>(scoreboards.keySet());
        ids.addAll(previousScoreboards.keySet());
        ids.addAll(sidebarDisabledPlayers);
        ids.addAll(overlayPlayers);
        ids.addAll(previousSidebarObjectives.keySet());
        for (UUID id : ids) {
            Player pl = Bukkit.getPlayer(id);
            if (pl != null) {
                Scoreboard our = scoreboards.get(id);
                Scoreboard prev = previousScoreboards.get(id);
                try {
                    if (overlayPlayers.contains(id)) {
                        restoreOverlaySidebar(pl, our, previousSidebarObjectives.get(id));
                        continue;
                    }
                    Scoreboard current = pl.getScoreboard();
                    boolean usingOurBoard = (our != null && current == our) || isBoatRacingBoard(current);
                    if (usingOurBoard) {
                        restorePreviousScoreboard(pl, prev);
                    }
                } catch (Exception ignored) {
                    plugin.getLogger().finer("Failed to restore previous scoreboard for " + pl.getName() + ": " + ignored.getMessage());
                }
            }
        }
        scoreboards.clear();
        previousScoreboards.clear();
        sidebarDisabledPlayers.clear();
        overlayPlayers.clear();
        previousSidebarObjectives.clear();
        restoreSimpleScoreForAll();
    }

    private void restoreSimpleScoreForAll() {
        if (simpleScoreHiddenByBoatRacing.isEmpty()) return;
        for (UUID id : new ArrayList<>(simpleScoreHiddenByBoatRacing)) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                trySimpleScoreShow(p);
            }
        }
        simpleScoreHiddenByBoatRacing.clear();
    }

    private boolean trySimpleScoreHide(Player player) {
        return trySimpleScoreToggle(player, true);
    }

    private boolean trySimpleScoreShow(Player player) {
        return trySimpleScoreToggle(player, false);
    }

    private boolean trySimpleScoreToggle(Player player, boolean hide) {
        if (player == null || !player.isOnline()) return false;
        if (Bukkit.getPluginManager().getPlugin("SimpleScore") == null) return false;
        try {
            Class<?> managerClass = Class.forName("com.r4g3baby.simplescore.api.Manager");
            Method getInstance = managerClass.getMethod("getInstance");
            Object manager = getInstance.invoke(null);
            if (manager == null) return false;

            Method getViewer = managerClass.getMethod("getViewer", UUID.class);
            Object viewer = getViewer.invoke(manager, player.getUniqueId());
            if (viewer == null) return false;

            Method getPlatform = managerClass.getMethod("getPlatform");
            Object platform = getPlatform.invoke(manager);
            if (platform == null) return false;

            Method getProvider = platform.getClass().getMethod("getProvider");
            Object provider = getProvider.invoke(platform);
            if (provider == null) return false;

            String methodName = hide ? "hideScoreboard" : "showScoreboard";
            Method toggle = viewer.getClass().getMethod(methodName, provider.getClass());
            Object result = toggle.invoke(viewer, provider);
            if (result instanceof Boolean b) return b;
            return true;
        } catch (Throwable ignored) {
            plugin.getLogger().finer("SimpleScore hook " + (hide ? "hide" : "show") + " failed for " + player.getName() + ": " + ignored.getMessage());
            return false;
        }
    }

    private void restoreOverlaySidebar(Player player, Scoreboard board, Objective previousSidebar) {
        if (player == null || !player.isOnline() || board == null) return;
        try {
            Objective ours = board.getObjective("boatracing");
            if (previousSidebar != null) {
                previousSidebar.setDisplaySlot(DisplaySlot.SIDEBAR);
            } else if (ours != null && ours.getDisplaySlot() == DisplaySlot.SIDEBAR) {
                ours.setDisplaySlot(null);
            }
            if (ours != null) {
                try { ours.unregister(); } catch (Exception ignored) { plugin.getLogger().finer("Failed to unregister temporary objective: " + ignored.getMessage()); }
            }
        } catch (Exception ignored) {
            plugin.getLogger().finer("Failed to restore overlay sidebar for " + player.getName() + ": " + ignored.getMessage());
        }
    }

    private void restorePreviousScoreboard(Player player, Scoreboard previous) {
        ScoreboardManager sm = Bukkit.getScoreboardManager();
        if (sm == null) return;
        Scoreboard fallback = sm.getMainScoreboard();
        Scoreboard target = previous != null ? previous : fallback;
        if (target != null && isBoatRacingBoard(target)) target = fallback;
        if (target == null) return;

        // First break ownership by returning to the main board, then restore target.
        try { player.setScoreboard(fallback); } catch (Exception ignored) { plugin.getLogger().finer("Scoreboard fallback handoff failed for " + player.getName() + ": " + ignored.getMessage()); }

        long token = scoreboardRestoreTokens.merge(player.getUniqueId(), 1L, Long::sum);
        restoreScoreboardAttempt(player, target, 1L, token);
        restoreScoreboardAttempt(player, target, 20L, token);
        restoreScoreboardAttempt(player, target, 60L, token);
        restoreScoreboardAttempt(player, target, 120L, token);
        restoreScoreboardAttempt(player, target, 200L, token);
    }

    private void restoreScoreboardAttempt(Player player, Scoreboard target, long delayTicks, long token) {
        SchedulerCompat.runLater(plugin, () -> {
            if (player == null || !player.isOnline()) return;
            if (scoreboardRestoreTokens.getOrDefault(player.getUniqueId(), 0L) != token) return;
            ScoreboardManager sm = Bukkit.getScoreboardManager();
            if (sm == null) return;
            Scoreboard current = player.getScoreboard();
            // If another plugin already restored a custom board, do not override it.
            boolean safeToApply = isBoatRacingBoard(current) || current == sm.getMainScoreboard() || current == null;
            if (!safeToApply || current == target) return;
            try {
                player.setScoreboard(target);
            } catch (Exception ignored) {
                plugin.getLogger().finer("Delayed scoreboard restore (" + delayTicks + "t) failed for " + player.getName() + ": " + ignored.getMessage());
            }
        }, Math.max(1L, delayTicks));
    }

    private boolean isBoatRacingBoard(Scoreboard sb) {
        if (sb == null) return false;
        try {
            Objective obj = sb.getObjective("boatracing");
            return obj != null && obj.getDisplaySlot() == DisplaySlot.SIDEBAR;
        } catch (Exception ignored) {
            return false;
        }
    }

    // Number hiding helpers removed by request

    private void broadcast(String msg) {
        boolean globalMode = this.registering || "global".equalsIgnoreCase(this.broadcastMode);
        for (Player p : Bukkit.getOnlinePlayers()) {
            // When broadcast is set to racers and the player is not a racer skip.
            UUID playerId = p.getUniqueId();
            if (!globalMode
                    && !states.containsKey(playerId)
                    && !countdownLockedParticipants.contains(playerId)) {
                continue;
            }
            p.sendMessage(msg);
        }
    }

    /** Broadcasts a chat line where the command segment is clickable and runs the command. */
    private void broadcastClickableLine(String legacyLine, String legacyCommand, String command) {
        net.kyori.adventure.text.Component lineComponent;
        int idx = legacyLine.indexOf(legacyCommand);
        if (idx >= 0) {
            lineComponent = net.kyori.adventure.text.Component.empty();
            if (idx > 0) lineComponent = lineComponent.append(es.jaie55.boatracing.util.Text.c(legacyLine.substring(0, idx)));
            lineComponent = lineComponent.append(es.jaie55.boatracing.util.Text.cmd(legacyCommand, command));
            if (idx + legacyCommand.length() < legacyLine.length()) {
                lineComponent = lineComponent.append(es.jaie55.boatracing.util.Text.c(legacyLine.substring(idx + legacyCommand.length())));
            }
        } else {
            lineComponent = es.jaie55.boatracing.util.Text.cmd(legacyLine, command);
        }
        boolean globalMode = this.registering || "global".equalsIgnoreCase(this.broadcastMode);
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID playerId = p.getUniqueId();
            if (!globalMode
                    && !states.containsKey(playerId)
                    && !countdownLockedParticipants.contains(playerId)) {
                continue;
            }
            p.sendMessage(lineComponent);
        }
    }

    // removed unused sendTo helper

    private boolean isAdmin(Player p) {
        return p.hasPermission("boatracing.race.admin") || p.hasPermission("boatracing.setup");
    }

    private Collection<Player> participantsAndAdmins(Collection<Player> participants) {
        LinkedHashSet<Player> set = new LinkedHashSet<>(participants);
        for (Player op : Bukkit.getOnlinePlayers()) {
            if (isAdmin(op)) set.add(op);
        }
        return set;
    }

    // Helper: current participants from states map
    private Collection<Player> statesToPlayers() {
        LinkedHashSet<Player> set = new LinkedHashSet<>();
        for (UUID id : states.keySet()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) set.add(p);
        }
        return set;
    }
}
