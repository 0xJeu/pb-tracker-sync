package com.pbtracker;

import com.google.inject.Provides;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.MessageNode;
import net.runelite.api.Player;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;
import net.runelite.api.Skill;
import net.runelite.api.WorldType;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.MenuEntryAdded;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.chat.ChatCommandManager;
import net.runelite.client.chat.ChatMessageBuilder;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.util.LinkBrowser;
import net.runelite.client.util.Text;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Response;

import javax.inject.Inject;
import java.awt.Color;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads boss personal best times that RuneLite's built-in Chat Commands
 * plugin already tracks (RSProfile config group "personalbest") and syncs
 * them to a custom backend so they can be shown on a public leaderboard
 * website, looked up by player name.
 * <p>
 * Sync paths:
 *  - Live: on every ConfigChanged event in the "personalbest" group (i.e.
 *    the moment you get a new PB), we push just that one value.
 *  - Bulk: on login (and via the "Sync all PBs now" checkbox in the plugin's
 *    own Configuration panel) we ask ConfigManager for every key that
 *    actually exists under the "personalbest" group for this account and
 *    push all of them, rather than matching against a hardcoded boss name
 *    list. This is what fixes bosses silently going missing due to a name
 *    not matching RuneLite's internal key exactly.
 *  - Adventure Log: RuneLite's core Chat Commands plugin captures data from
 *    your Adventure Log's Counters page too, but it collapses "fastest room
 *    time" records into the same key as full-completion times, which is
 *    ambiguous. We separately read that same in-game page ourselves so we
 *    can label "fastest room" times distinctly (e.g. "Theatre of Blood -
 *    Fastest Room") instead of losing that distinction.
 *  - Scoreboards: when an in-game boss scoreboard is opened we read it
 *    directly - Doom of Mokhaiotl's per-delve times (which RuneLite doesn't
 *    track at all) and the four Desert Treasure II bosses' normal and
 *    Awakened PBs (see syncDoomScoreboard / syncDt2Scoreboard).
 *  - Doom chat: the game reports each delve's time and PB in chat when a delve
 *    ends, so Doom PBs sync without opening the scoreboard. Same boss keys as
 *    the Doom scoreboard; see DelveChatCapture and parseDelveChatPb.
 */
@Slf4j
@PluginDescriptor(
	name = "PB Tracker Sync",
	description = "Reads your boss personal best times and syncs them to a custom PB leaderboard website",
	tags = {"pb", "personal best", "boss", "records", "leaderboard"}
)
public class PbTrackerPlugin extends Plugin
{
	private static final String CONFIG_GROUP = "personalbest";

	// Our own plugin's config group (matches @ConfigGroup on PbTrackerConfig) -
	// used to persist a per-install secret that isn't exposed as a visible
	// setting.
	private static final String SETTINGS_GROUP = "pbtracker";
	private static final String INSTALL_SECRET_KEY = "installSecret";
	private static final String SYNC_NOW_KEY = "syncNow";
	private static final String SYNC_STATUS_KEY = "syncStatus";
	private static final String DUMP_RAW_KEY = "dumpRawPbs";
	private static final String OPEN_PROFILE_KEY = "openProfile";
	private static final String SHOW_OVERALL_VARIANTS_KEY = "showOverallVariants";
	private static final String SHOW_ROOM_VARIANTS_KEY = "showRoomVariants";
	private static final String PROFILE_SITE_URL = "https://osrs-pb-tracker-frontend.vercel.app";
	private static final DateTimeFormatter TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
	private static final long LOGIN_SYNC_DELAY_SECONDS = 5;
	private static final long AUTOMATIC_DUPLICATE_WINDOW_MILLIS = TimeUnit.SECONDS.toMillis(30);
	private static final long RECOVERY_PROBE_FAILURE_RETRY_MILLIS = TimeUnit.MINUTES.toMillis(5);

	// Matches any "Fastest <descriptor>: <value>" line on the Adventure Log
	// Counters page, e.g. "Fastest kill: 3:34", "Fastest run: -",
	// "Fastest Room time - (Team size: 3 player): 18:34". The descriptor is
	// classified afterwards rather than baked into the regex, since the exact
	// wording (kill/run/Room time/Overall time/Wave time, plus inconsistent
	// parenthesis usage) varies more than expected.
	private static final Pattern RECORD_PATTERN = Pattern.compile(
		"^Fastest (?<descriptor>.+):(?: (?<value>.*))?$"
	);

	static Matcher matchCounterRecord(String line)
	{
		Matcher matcher = RECORD_PATTERN.matcher(line);
		return matcher.matches() ? matcher : null;
	}

	// Doom of Mokhaiotl reports a fastest-time PB per delve level in chat -
	// levels 1-8 individually and a combined "8+" past that. Unlike every other
	// boss here, RuneLite's Chat Commands plugin does NOT store these under the
	// "personalbest" config group (confirmed: no doom/delve key is ever written
	// there), so the config-based sync path never sees them. We parse the chat
	// lines directly instead. Two shapes, both carrying the level and a time:
	//   "Delve level: 6 duration: 2:40.80 (new personal best)"          <- new PB
	//   "Delve level: 4 duration: 1:50. Personal best: 1:35"            <- shows current PB
	//   "Delve level: 8+ (16) duration: 1:48.6. Personal best: 0:52.6"  <- 8+, (16) is depth
	private static final Pattern DOM_DELVE_NEW_PB_PATTERN = Pattern.compile(
		"delve level:\\s*(?<level>\\d+\\+?)(?:\\s*\\(\\d+\\))?\\s*duration:\\s*(?<time>[0-9:.]+)\\s*\\(new personal best\\)",
		Pattern.CASE_INSENSITIVE
	);
	private static final Pattern DOM_DELVE_CURRENT_PB_PATTERN = Pattern.compile(
		"delve level:\\s*(?<level>\\d+\\+?)(?:\\s*\\(\\d+\\))?\\s*duration:\\s*[0-9:.]+\\.?\\s*personal best:\\s*(?<time>[0-9:.]+)",
		Pattern.CASE_INSENSITIVE
	);
	// Loose mirror of RuneLite Chat Commands' NEW_PB_PATTERN/KILL_DURATION_PATTERN,
	// which match anywhere in a line, phase lines included. "pb" is the
	// existing PB on a non-PB line; otherwise "shown" is the new PB.
	private static final Pattern CHAT_PB_PATTERN = Pattern.compile(
		"(?:duration:|subdued in|completion time:)\\s*(?<shown>[0-9:.]+?)\\.?\\s*(?:\\(new personal best\\)|personal best:\\s*(?<pb>[0-9:.]+))",
		Pattern.CASE_INSENSITIVE
	);
	private static final int PAIRED_TICK_WINDOW = 5;
	private static final Pattern DELVE_TIME_PATTERN =Pattern.compile("^(\\d+):([0-5]?\\d(?:\\.\\d+)?)$");

	// Matches the Journalscroll TITLE widget's text (distinct from the
	// TEXTLAYER widget the Counters records themselves live in). Confirmed
	// live: on the Counters sub-page specifically it's a bare account name
	// ("Blitzen", or a friend's "Dad" when reading their POH copy) - the
	// "The Exploits of <name>" form is what the Adventure Log's main MENU
	// page shows instead, kept here defensively in case that page is ever
	// reached through this same code path.
	private static final Pattern JOURNAL_TITLE_PATTERN = Pattern.compile("^(?:The Exploits of )?(?<name>.+)$");

	// Generic page labels the Adventure Log itself uses (its own menu entries
	// plus the Counters page's own un-personalized heading) - if the TITLE
	// widget ever reads one of these instead of an actual account name, that
	// is NOT evidence the log belongs to someone else, so this must not
	// block syncing over it. Addresses the concern that any unrecognized
	// nonempty title would otherwise be treated as a mismatched owner.
	private static final Set<String> GENERIC_JOURNAL_TITLES = new HashSet<>(Arrays.asList(
		"counters", "adventure log", "slayer log", "boss log", "champions log", "collection log"
	));

	// A few activities are stored under a different internal name in
	// RuneLite's raw "personalbest" config than the heading the Adventure Log
	// actually displays for them, so they'd otherwise show up as duplicate
	// rows under two different labels for the same record. Live/bulk sync
	// skips the raw key and waits for the Adventure Log parser to supply the
	// properly-labelled version instead - mapped here to the heading text so
	// we can tell whether that's actually happened yet, and nudge the user to
	// open the Adventure Log if not (see syncedAdventureLogHeadings below).
	private static final Map<String, String> KNOWN_DUPLICATE_RAW_KEYS = new HashMap<>();
	static
	{
		KNOWN_DUPLICATE_RAW_KEYS.put("tztok-jad", "TzHaar Fight Cave");
		KNOWN_DUPLICATE_RAW_KEYS.put("tzkal-zuk", "Inferno");
		KNOWN_DUPLICATE_RAW_KEYS.put("sol heredit", "Fortis Colosseum");
		KNOWN_DUPLICATE_RAW_KEYS.put("hueycoatl", "The Hueycoatl");
		KNOWN_DUPLICATE_RAW_KEYS.put("gauntlet", "The Gauntlet");
		KNOWN_DUPLICATE_RAW_KEYS.put("corrupted gauntlet", "The Corrupted Gauntlet");
		KNOWN_DUPLICATE_RAW_KEYS.put("nightmare", "The Nightmare");
	}

	private static final String PBR_COMMAND_STRING = "!pbr";

	// Explicit colors for !pbr's chat output rather than ChatColorType.NORMAL/
	// HIGHLIGHT - those defer to the player's own configured chat colors,
	// which on some setups render nearly identically, making the response
	// hard to read at a glance. An earlier version of this used white for
	// labels and green for rank, but both were nearly invisible against the
	// game chatbox's default light/tan background - live screenshots showed
	// the response was barely legible. Plain black matches every other line
	// of chat text there, with only the rank number picking up a gold/
	// silver/bronze medal color for the top 3 (same convention as
	// BossesTab's leaderboard rank color), tuned dark enough to still read
	// clearly on that light background.
	private static final Color PBR_TEXT_COLOR = Color.BLACK;
	private static final Color PBR_RANK_GOLD = new Color(184, 134, 11);
	private static final Color PBR_RANK_SILVER = new Color(105, 105, 105);
	private static final Color PBR_RANK_BRONZE = new Color(140, 83, 46);

	private static Color pbrRankColor(int rank)
	{
		switch (rank)
		{
			case 1:
				return PBR_RANK_GOLD;
			case 2:
				return PBR_RANK_SILVER;
			case 3:
				return PBR_RANK_BRONZE;
			default:
				return PBR_TEXT_COLOR;
		}
	}

	// Matches the part of a synced boss key after the raid's bare prefix has
	// been stripped, e.g. for "theatre of blood - hard - fastest overall (4
	// player hard mode)" this matches against " - hard - fastest overall (4
	// player hard mode)", capturing mode="hard" and paren="4 player hard
	// mode". The mode group is optional since Normal-mode entries skip
	// straight to " - fastest overall (...)" with no mode segment at all.
	// Deliberately only matches "fastest overall" (not "room"/"wave") -
	// that's the single completion time a player means by "record" when
	// they ask for a specific team size.
	private static final Pattern OVERALL_LABEL_PATTERN = Pattern.compile(
		"^ - (?:(?<mode>.+?) - )?fastest overall \\((?<paren>.+)\\)$"
	);

	// Common shorthand -> the exact lowercase boss key the backend stores
	// (i.e. what buildKey()/canonicalBossKey() above actually produce, once
	// lowercased server-side). Anything not listed here just falls through
	// to the raw, lowercased argument as typed, so "!pbr zulrah" or "!pbr
	// vorkath" work without needing an entry - this map only exists for
	// content whose stored key doesn't match what a player would naturally
	// type (raid abbreviations, "the X" bosses, etc).
	static final Map<String, String> BOSS_ALIASES = new HashMap<>();
	static
	{
		BOSS_ALIASES.put("tob", "theatre of blood");
		BOSS_ALIASES.put("tfa", "fractured archive");
		BOSS_ALIASES.put("the fractured archive", "fractured archive");
		BOSS_ALIASES.put("cox", "chambers of xeric");
		BOSS_ALIASES.put("toa", "tombs of amascut");
		BOSS_ALIASES.put("jad", "tzhaar fight cave");
		BOSS_ALIASES.put("fc", "tzhaar fight cave");
		BOSS_ALIASES.put("fightcave", "tzhaar fight cave");
		BOSS_ALIASES.put("fightcaves", "tzhaar fight cave");
		BOSS_ALIASES.put("fight caves", "tzhaar fight cave");
		BOSS_ALIASES.put("zuk", "inferno");
		BOSS_ALIASES.put("colo", "fortis colosseum");
		BOSS_ALIASES.put("colosseum", "fortis colosseum");
		BOSS_ALIASES.put("sol", "fortis colosseum");
		BOSS_ALIASES.put("gaunt", "the gauntlet");
		BOSS_ALIASES.put("gauntlet", "the gauntlet");
		BOSS_ALIASES.put("cgaunt", "the corrupted gauntlet");
		BOSS_ALIASES.put("cg", "the corrupted gauntlet");
		BOSS_ALIASES.put("corrupted gauntlet", "the corrupted gauntlet");
		BOSS_ALIASES.put("nm", "the nightmare");
		BOSS_ALIASES.put("nightmare", "the nightmare");
		BOSS_ALIASES.put("pnm", "phosani's nightmare");
		BOSS_ALIASES.put("phosani", "phosani's nightmare");
		BOSS_ALIASES.put("phosanis", "phosani's nightmare");
		BOSS_ALIASES.put("huey", "the hueycoatl");
		BOSS_ALIASES.put("hueycoatl", "the hueycoatl");
		BOSS_ALIASES.put("levi", "leviathan");
		BOSS_ALIASES.put("whisp", "whisperer");
		BOSS_ALIASES.put("wisp", "whisperer");
		BOSS_ALIASES.put("duke", "duke sucellus");
		BOSS_ALIASES.put("vard", "vardorvis");
	}

	// Shorthand that names a specific raid *mode*, not just the raid itself
	// (e.g. "hmt" = Hard Mode Theatre of Blood). Each entry is {raid prefix,
	// required mode} - unlike BOSS_ALIASES, resolving one of these means the
	// match must come from that exact mode, not just prefer it when
	// ambiguous. Add more here as needed (e.g. a Challenge Mode CoX or
	// Entry Mode ToB shorthand) - same shape.
	private static final Map<String, String[]> MODE_SPECIFIC_ALIASES = new HashMap<>();
	static
	{
		MODE_SPECIFIC_ALIASES.put("hmt", new String[] { "theatre of blood", "hard" });
		MODE_SPECIFIC_ALIASES.put("cm", new String[] { "chambers of xeric", "challenge mode" });
	}

	@Inject
	private Client client;

	@Inject
	private net.runelite.client.callback.ClientThread clientThread;

	@Inject
	private net.runelite.client.ui.overlay.OverlayManager overlayManager;

	@Inject
	private PbTrackerConfig config;

	@Inject
	private ConfigManager configManager;

	@Inject
	private SyncClient syncClient;

	@Inject
	private ChatCommandManager chatCommandManager;

	@Inject
	private ScheduledExecutorService executor;

	@Inject
	private net.runelite.client.ui.ClientToolbar clientToolbar;

	@Inject
	private net.runelite.client.game.SpriteManager spriteManager;

	private PbTrackerSidePanel sidePanel;
	private net.runelite.client.ui.NavigationButton navButton;

	private volatile String accountHash;
	private String installSecret;
	private boolean journalScrollLoaded;
	private boolean doomScoreboardLoaded;
	private static final String TFA_CACHE_GROUP = "pbtrackerTfa";
	private int tfaReadCountdown;
	private volatile boolean tfaCaptureInvalidated;
	private String tfaLocalDiagnostic;
	private Map<String, Double> lastTfaChecklistCapture = Map.of();
	private volatile String checklistScopeActive;
	private final Map<String, Map<SyncChecklist.Source, Map<String, Double>>> checklistCaptures = new java.util.concurrent.ConcurrentHashMap<>();
	private SyncChecklistTracker checklistTracker;
	private volatile Map<SyncChecklist.Source, SyncRequirements.Status> checklistRequirements = SyncRequirements.unknown();
	private volatile int checklistConstruction;
	private volatile boolean checklistAccountReady;
	private volatile Boolean preciseTimingEnabled;
	private final PreciseTimingReminder preciseTimingReminder = new PreciseTimingReminder();
	private PreciseTimingOverlay preciseTimingOverlay;
	private TfaSyncProgress tfaProgress = new TfaSyncProgress();
	private volatile TfaSyncProgress.Snapshot tfaProgressSnapshot;
	private volatile boolean tfaBoardOpen;
	private TfaProgressOverlay tfaProgressOverlay;
	private int checklistRequirementWarmup;
	private final Map<RaidScoreboard.Board, RaidBoardCaptureGate> raidBoardGates = new java.util.EnumMap<>(RaidScoreboard.Board.class);
	private final Map<RaidScoreboard.Board, Set<Integer>> emptyRaidModes = new java.util.EnumMap<>(RaidScoreboard.Board.class);

	static boolean walkthroughMode()
	{
		return Boolean.getBoolean("pbtracker.localTest") && Boolean.getBoolean("pbtracker.checklistWalkthrough");
	}

	private String checklistScope(String hash)
	{
		return checklistScope(hash, syncClient.apiBaseUrl());
	}

	private String checklistScope(String hash, String backend)
	{
		return hash + "|" + backend + "|" + System.getProperty("pbtracker.checklistSession", "normal");
	}
	private final DelveChatCapture delveChatCapture = new DelveChatCapture();
	private final SkippedPbQueue skippedPbs = new SkippedPbQueue();
	private Dt2Scoreboard pendingDt2Scoreboard;
	private final Object loginSyncLock = new Object();
	private final LoginSyncSession loginSyncSession = new LoginSyncSession();
	private ScheduledFuture<?> pendingLoginSync;
	private InstallRecoveryRetryCoordinator recoveryRetryCoordinator;
	private final AutomaticSyncDeduplicator automaticSyncDeduplicator =
		new AutomaticSyncDeduplicator(AUTOMATIC_DUPLICATE_WINDOW_MILLIS);
	private final InstallRecoveryCircuitBreaker installRecoveryCircuitBreaker =
		new InstallRecoveryCircuitBreaker();

	static String syncStateGroup()
	{
		return Boolean.getBoolean("pbtracker.localTest") ? "pbtrackerLocalTest" : SETTINGS_GROUP;
	}
	// Manual syncs bypass this store's gate. A 409 credential mismatch also
	// clears the current account's value so an install-recovery probe cannot be
	// mistaken for an unchanged successful payload.
	private final PersistedFingerprintStore persistedFingerprintStore =
		new PersistedFingerprintStore(new PersistedFingerprintStore.ConfigStore()
		{
			@Override
			public String get(String key)
			{
				return configManager.getConfiguration(syncStateGroup(), key);
			}

			@Override
			public void set(String key, String value)
			{
				configManager.setConfiguration(syncStateGroup(), key, value);
			}

			@Override
			public void unset(String key)
			{
				configManager.unsetConfiguration(syncStateGroup(), key);
			}
		});
	private final PersistedRecoveryRetryStore persistedRecoveryRetryStore =
		new PersistedRecoveryRetryStore(new PersistedFingerprintStore.ConfigStore()
		{
			@Override
			public String get(String key)
			{
				return configManager.getConfiguration(syncStateGroup(), key);
			}

			@Override
			public void set(String key, String value)
			{
				configManager.setConfiguration(syncStateGroup(), key, value);
			}

			@Override
			public void unset(String key)
			{
				configManager.unsetConfiguration(syncStateGroup(), key);
			}
		});
	private final LocalProfileLoadCoordinator localProfileLoadCoordinator = new LocalProfileLoadCoordinator();
	private final PersistentSyncCoordinator persistentSyncCoordinator =
		new PersistentSyncCoordinator(persistedFingerprintStore, localProfileLoadCoordinator);

	// Adventure Log headings (lowercased) we've successfully parsed a record
	// for this session - lets us tell whether a KNOWN_DUPLICATE_RAW_KEYS boss
	// has actually been synced yet, so we can nudge the user instead of
	// silently dropping it forever.
	private final Set<String> syncedAdventureLogHeadings = new LinkedHashSet<>();

	@Provides
	PbTrackerConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(PbTrackerConfig.class);
	}

	@Subscribe
	public void onBeforeRender(net.runelite.api.events.BeforeRender event)
	{
		if (preciseTimingOverlay == null || tfaProgressOverlay == null) return;
		java.awt.Font interfaceFont = configManager.getConfig(net.runelite.client.config.RuneLiteConfig.class).interfaceFont().getFont();
		preciseTimingOverlay.guideFont = interfaceFont;
		tfaProgressOverlay.guideFont = interfaceFont;
		java.util.List<java.awt.Rectangle> blocked = new java.util.ArrayList<>();
		// Actual modal frames, not their full-canvas root containers.
		for (int id : new int[] {(979 << 16) | 3, (979 << 16) | 4, (134 << 16) | 14})
		{
			Widget widget = client.getWidget(id);
			if (widget != null && !widget.isHidden())
			{
				java.awt.Rectangle bounds = widget.getBounds();
				if (bounds != null && bounds.width > 0 && bounds.height > 0) blocked.add(bounds);
			}
		}
		preciseTimingOverlay.placementVisible = positionGuide(preciseTimingOverlay, 235, 160, blocked);
		// Timing instructions take priority while precise timing is disabled.
		tfaProgressOverlay.placementVisible = !Boolean.FALSE.equals(preciseTimingEnabled)
			&& positionGuide(tfaProgressOverlay, 235, 300, blocked);
	}

	private boolean isTfaBoardVisible()
	{
		Widget table = client.getWidget(TfaScoreboard.TABLES);
		return client.getGameState() == GameState.LOGGED_IN && table != null && !table.isHidden();
	}

	private boolean positionGuide(net.runelite.client.ui.overlay.Overlay overlay, int width, int height,
		java.util.List<java.awt.Rectangle> blocked)
	{
		// RuneLite's saved Alt-drag choice overrides our adaptive default.
		if (overlay.getPreferredLocation() != null || overlay.getPreferredPosition() != null) return true;
		java.awt.Dimension size = overlay.getBounds().getSize();
		if (size.width <= 0 || size.height <= 0) size = new java.awt.Dimension(width, height);
		java.awt.Point location = GuidePlacement.locate(
			new java.awt.Dimension(client.getCanvasWidth(), client.getCanvasHeight()), size, blocked);
		if (location == null) return false;
		overlay.getBounds().setLocation(location);
		return true;
	}

	@Override
	protected void startUp()
	{
		tfaProgress = new TfaSyncProgress(new PersistedFingerprintStore.ConfigStore()
		{
			public String get(String key) { return configManager.getConfiguration("pbtrackerChecklist", key); }
			public void set(String key, String value) { configManager.setConfiguration("pbtrackerChecklist", key, value); }
			public void unset(String key) { configManager.unsetConfiguration("pbtrackerChecklist", key); }
		});
		preciseTimingEnabled = null;
		preciseTimingReminder.reset();
		preciseTimingOverlay = new PreciseTimingOverlay(() -> checklistScopeActive != null
			&& Boolean.FALSE.equals(preciseTimingEnabled) && client.getGameState() == GameState.LOGGED_IN);
		overlayManager.add(preciseTimingOverlay);
		tfaProgressOverlay = new TfaProgressOverlay(() -> isTfaBoardVisible() && checklistScopeActive != null,
			() -> tfaProgress.snapshot(checklistScopeActive));
		overlayManager.add(tfaProgressOverlay);
		if (Boolean.getBoolean("pbtracker.localTest") && Boolean.getBoolean("pbtracker.resetGuidePositions"))
		{
			overlayManager.resetOverlay(preciseTimingOverlay);
			overlayManager.resetOverlay(tfaProgressOverlay);
		}
		checklistTracker = new SyncChecklistTracker(new PersistedFingerprintStore.ConfigStore()
		{
			public String get(String key) { return configManager.getConfiguration("pbtrackerChecklist", key); }
			public void set(String key, String value) { configManager.setConfiguration("pbtrackerChecklist", key, value); }
			public void unset(String key) { configManager.unsetConfiguration("pbtrackerChecklist", key); }
		});
		installSecret = getOrCreateInstallSecret();
		recoveryRetryCoordinator = new InstallRecoveryRetryCoordinator(
			System::currentTimeMillis,
			(task, delayMillis) ->
			{
				ScheduledFuture<?> future = executor.schedule(task, delayMillis, TimeUnit.MILLISECONDS);
				return () -> future.cancel(false);
			},
			persistedRecoveryRetryStore,
			this::runScheduledRecoveryRetry,
			InstallRecoveryRetryCoordinator::boundedDeterministicJitter);
		chatCommandManager.registerCommandAsync(PBR_COMMAND_STRING, this::pbrLookup);

		sidePanel = new PbTrackerSidePanel(syncClient, spriteManager, config, localProfileLoadCoordinator, () -> accountHash);
		if (walkthroughMode()) javax.swing.SwingUtilities.invokeLater(() -> sidePanel.showSetupTab());
		navButton = net.runelite.client.ui.NavigationButton.builder()
			.tooltip("PB Tracker")
			.icon(buildNavIcon())
			.priority(5)
			.panel(sidePanel)
			.build();
		clientToolbar.addNavigation(navButton);

		refreshBossList();
		if (client.getGameState() == GameState.LOGGED_IN)
		{
			onLoggedIn();
		}
	}

	/**
	 * The nav button needs some icon; drawn at runtime (a gold "PB" on a dark
	 * square, matching the website's own accent color) rather than shipping
	 * a separate image asset for something this small.
	 */
	private static java.awt.image.BufferedImage buildNavIcon()
	{
		java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(24, 24, java.awt.image.BufferedImage.TYPE_INT_ARGB);
		java.awt.Graphics2D g = image.createGraphics();
		g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
		g.setColor(new Color(0x1f, 0x19, 0x12));
		g.fillRoundRect(0, 0, 24, 24, 6, 6);
		g.setColor(new Color(0xFF, 0x98, 0x1F));
		g.setFont(new java.awt.Font("SansSerif", java.awt.Font.BOLD, 10));
		java.awt.FontMetrics metrics = g.getFontMetrics();
		String text = "PB";
		int x = (24 - metrics.stringWidth(text)) / 2;
		int y = (24 - metrics.getHeight()) / 2 + metrics.getAscent();
		g.drawString(text, x, y);
		g.dispose();
		return image;
	}

	/** Fetched once on startup - the side panel's Bosses tab needs the full boss key list to build its picker. */
	private void refreshBossList()
	{
		executor.execute(() ->
		{
			List<String> bosses = syncClient.getBosses();
			javax.swing.SwingUtilities.invokeLater(() -> sidePanel.setBosses(bosses));
		});
	}

	/**
	 * RuneLite gives plugins no way to prove account identity to a
	 * third-party server, so this doesn't authenticate the player - it's a
	 * per-install credential the backend uses to bind (on first sync) and
	 * verify (on every sync after) that updates for a given account are
	 * coming from the same install, rather than accepting anyone who guesses
	 * or observes that account's hash.
	 */
	private String getOrCreateInstallSecret()
	{
		String existing = configManager.getConfiguration(SETTINGS_GROUP, INSTALL_SECRET_KEY);
		if (existing != null && !existing.isEmpty())
		{
			return existing;
		}

		byte[] randomBytes = new byte[32];
		new SecureRandom().nextBytes(randomBytes);
		String generated = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
		configManager.setConfiguration(SETTINGS_GROUP, INSTALL_SECRET_KEY, generated);
		return generated;
	}

	@Override
	protected void shutDown()
	{
		if (checklistTracker != null) checklistTracker.invalidatePending(checklistScopeActive);
		checklistScopeActive = null;
		if (preciseTimingOverlay != null) overlayManager.remove(preciseTimingOverlay);
		if (tfaProgressOverlay != null) overlayManager.remove(tfaProgressOverlay);
		tfaBoardOpen = false;
		tfaProgressSnapshot = null;
		preciseTimingEnabled = null;
		preciseTimingReminder.reset();
		resetLoginSyncSession();
		installRecoveryCircuitBreaker.clear();
		chatCommandManager.unregisterCommand(PBR_COMMAND_STRING);
		clientToolbar.removeNavigation(navButton);
	}

	/**
	 * Everything the plugin has to say lives in its Configuration panel
	 * rather than a separate sidebar panel - this just persists the given
	 * text as the read-only-ish "Last sync status" field.
	 */
	private void setStatus(String text)
	{
		configManager.setConfiguration(SETTINGS_GROUP, SYNC_STATUS_KEY, text);
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		if (event.getGameState() == GameState.LOGGED_IN)
		{
			onLoggedIn();
		}
		else if (event.getGameState() == GameState.LOGIN_SCREEN
			|| event.getGameState() == GameState.LOGIN_SCREEN_AUTHENTICATOR)
		{
			resetLoginSyncSession();
			localProfileLoadCoordinator.reset();
			if (checklistTracker != null) checklistTracker.invalidatePending(checklistScopeActive);
			checklistScopeActive = null;
			tfaBoardOpen = false;
			tfaProgressSnapshot = null;
			preciseTimingEnabled = null;
			preciseTimingReminder.reset();
			if (sidePanel != null)
			{
				javax.swing.SwingUtilities.invokeLater(() -> sidePanel.onLocalPlayerChanged(null));
				javax.swing.SwingUtilities.invokeLater(() -> sidePanel.setSyncChecklist(SyncChecklist.empty(), false));
			}
		}
	}

	private void onLoggedIn()
	{
		String currentAccountHash = String.valueOf(client.getAccountHash());
		accountHash = currentAccountHash;
		String scope = checklistScope(currentAccountHash);
		if (!scope.equals(checklistScopeActive))
		{
			lastTfaChecklistCapture = Map.of();
			preciseTimingEnabled = null;
			checklistRequirements = SyncRequirements.unknown();
			checklistConstruction = 0;
			checklistAccountReady = false;
			emptyRaidModes.clear();
			raidBoardGates.values().forEach(RaidBoardCaptureGate::reset);
		}
		checklistScopeActive = scope;
		tfaProgressSnapshot = tfaProgress.snapshot(scope);
		checklistRequirementWarmup = 3;
		refreshChecklist(checklistScopeActive);
		recoveryRetryCoordinator.activateAccount(currentAccountHash);
		if (config.syncOnLogin() && !walkthroughMode())
		{
			scheduleLoginSync(currentAccountHash);
		}
		if (sidePanel != null)
		{
			loadLocalPlayerPanelWhenReady(0, currentAccountHash);
		}
	}

	/**
	 * RuneLite can publish LOGGED_IN more than once during a single account
	 * session (plugin startup, world hops, reconnects, and ordinary loading
	 * transitions all lead back to it). Mark the account as soon as its login
	 * sync is scheduled so those repeated states cannot queue another full
	 * payload. A different account replaces and cancels any still-pending job.
	 */
	private void scheduleLoginSync(String currentAccountHash)
	{
		synchronized (loginSyncLock)
		{
			long sessionId = loginSyncSession.markLoggedIn(currentAccountHash);
			if (sessionId == LoginSyncSession.ALREADY_SCHEDULED)
			{
				return;
			}

			cancelPendingLoginSyncLocked();
			pendingLoginSync = executor.schedule(
				() -> runScheduledLoginSync(currentAccountHash, sessionId),
				LOGIN_SYNC_DELAY_SECONDS,
				TimeUnit.SECONDS);
		}
	}

	private void runScheduledLoginSync(String scheduledAccountHash, long sessionId)
	{
		synchronized (loginSyncLock)
		{
			if (!loginSyncSession.isCurrent(scheduledAccountHash, sessionId))
			{
				return;
			}
			pendingLoginSync = null;
		}

		// Re-read the client hash before sending so a task that started racing
		// with an account change can never upload under the previous account.
		if (!scheduledAccountHash.equals(String.valueOf(client.getAccountHash())))
		{
			return;
		}
		syncAll(false);
	}

	private void resetLoginSyncSession()
	{
		synchronized (loginSyncLock)
		{
			loginSyncSession.reset();
			cancelPendingLoginSyncLocked();
		}
		if (recoveryRetryCoordinator != null)
		{
			recoveryRetryCoordinator.deactivate();
		}
	}

	private void scheduleRecoveryRetry(String forAccountHash)
	{
		Long delayMillis = installRecoveryCircuitBreaker.millisUntilAutomaticRetry(
			forAccountHash, System.currentTimeMillis());
		if (delayMillis == null)
		{
			// After a client restart the durable deadline remains but the
			// in-memory breaker intentionally starts empty. If that reconstructed
			// probe fails before receiving another 409, re-arm only when the
			// durable marker proves this was already a recovery attempt.
			recoveryRetryCoordinator.scheduleFallbackIfTracked(
				forAccountHash, RECOVERY_PROBE_FAILURE_RETRY_MILLIS);
			return;
		}
		recoveryRetryCoordinator.schedule(forAccountHash, delayMillis);
	}

	private void runScheduledRecoveryRetry(String scheduledAccountHash)
	{
		if (client.getGameState() != GameState.LOGGED_IN
			|| !scheduledAccountHash.equals(String.valueOf(client.getAccountHash())))
		{
			return;
		}

		Long remainingMillis = installRecoveryCircuitBreaker.millisUntilAutomaticRetry(
			scheduledAccountHash, System.currentTimeMillis());
		if (remainingMillis == null)
		{
			// Restored after a plugin/client restart: the in-memory breaker is
			// intentionally empty, so this one safe probe reconstructs it from
			// the backend response if recovery is still pending.
			runRecoveryProbeWithFallback(scheduledAccountHash);
			return;
		}
		if (remainingMillis > 0)
		{
			scheduleRecoveryRetry(scheduledAccountHash);
			return;
		}
		runRecoveryProbeWithFallback(scheduledAccountHash);
	}

	private void runRecoveryProbeWithFallback(String accountHashForProbe)
	{
		// Arm the safety net before collecting PBs or starting the request.
		// Success clears it and a new 409 replaces it. This also covers an
		// early return while RuneLite is still loading the local PB cache.
		recoveryRetryCoordinator.scheduleFallbackIfTracked(
			accountHashForProbe, RECOVERY_PROBE_FAILURE_RETRY_MILLIS);
		syncAll(false);
	}

	private void cancelPendingLoginSyncLocked()
	{
		if (pendingLoginSync != null)
		{
			pendingLoginSync.cancel(false);
			pendingLoginSync = null;
		}
	}

	private void loadLocalPlayerPanelWhenReady(int attempt, String forAccountHash)
	{
		if (client.getGameState() != GameState.LOGGED_IN)
		{
			return;
		}
		// Re-read the client hash before acting so a retry that started racing
		// with an account change can never load or dedup under the previous account.
		if (!forAccountHash.equals(String.valueOf(client.getAccountHash())))
		{
			return;
		}
		Player localPlayer = client.getLocalPlayer();
		if (localPlayer != null && localPlayer.getName() != null)
		{
			String displayName = Text.sanitize(localPlayer.getName());
			LocalProfileLoadCoordinator.Decision decision =
				localProfileLoadCoordinator.onLoginState(forAccountHash, displayName, System.currentTimeMillis());
			if (decision != LocalProfileLoadCoordinator.Decision.LOAD)
			{
				log.debug("Skipping My PBs sidebar load for {}: {}", displayName, decision);
				return;
			}
			log.debug("Loading My PBs sidebar for {} on attempt {}", displayName, attempt + 1);
			javax.swing.SwingUtilities.invokeLater(() -> sidePanel.onLocalPlayerChanged(displayName));
			return;
		}
		if (attempt < 4)
		{
			executor.schedule(() -> loadLocalPlayerPanelWhenReady(attempt + 1, forAccountHash), 1, TimeUnit.SECONDS);
		}
	}

	/**
	 * Adds a "Search PB" right-click option on other players,
	 * matching RuneLite's own built-in hiscore lookup plugin (see
	 * HiscorePlugin.onMenuEntryAdded, which this mirrors) - covers players
	 * in the world/nearby list (anchored on "Follow", present on every
	 * player's menu there) as well as names in Friends, Friends Chat, the
	 * chatbox, the ignore list, and private messages (anchored on whichever
	 * option those widgets already show, since they're text entries with no
	 * attached Player object to check).
	 */
	@Subscribe
	public void onMenuEntryAdded(MenuEntryAdded event)
	{
		if (!config.rightClickLookup() || sidePanel == null)
		{
			return;
		}

		String option = event.getOption();
		MenuEntry entry = event.getMenuEntry();

		if ("Follow".equals(option))
		{
			Player player = entry.getPlayer();
			if (player != null && player.getName() != null)
			{
				addLookupMenuEntry(entry, Text.sanitize(player.getName()));
			}
			return;
		}

		if (event.getType() != MenuAction.CC_OP.getId() && event.getType() != MenuAction.CC_OP_LOW_PRIORITY.getId())
		{
			return;
		}

		int componentId = event.getActionParam1();
		int groupId = net.runelite.api.widgets.WidgetUtil.componentToInterface(componentId);

		boolean isPlayerNameMenu =
			groupId == InterfaceID.FRIENDS && option.equals("Delete")
				|| groupId == InterfaceID.CHATCHANNEL_CURRENT && (option.equals("Add ignore") || option.equals("Remove friend"))
				|| groupId == InterfaceID.CHATBOX && (option.equals("Add ignore") || option.equals("Message"))
				|| groupId == InterfaceID.IGNORE && option.equals("Delete")
				|| groupId == InterfaceID.PM_CHAT && (option.equals("Add ignore") || option.equals("Message"));

		if (!isPlayerNameMenu)
		{
			return;
		}

		addLookupMenuEntry(entry, Text.removeTags(entry.getTarget()));
	}

	private void addLookupMenuEntry(MenuEntry entry, String playerName)
	{
		client.getMenu().createMenuEntry(-1)
			.setOption("Search PB")
			.setTarget(entry.getTarget())
			.setType(MenuAction.RUNELITE)
			.onClick(e -> javax.swing.SwingUtilities.invokeLater(() ->
			{
				clientToolbar.openPanel(navButton);
				sidePanel.lookupPlayer(playerName);
			}));
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (SETTINGS_GROUP.equals(event.getGroup()))
		{
			if ("autoSync".equals(event.getKey()) && "true".equals(event.getNewValue()))
			{
				tfaCaptureInvalidated = true;
			}
			if ("apiBaseUrl".equals(event.getKey()) && accountHash != null && checklistScopeActive != null)
			{
				checklistScopeActive = checklistScope(accountHash);
				tfaCaptureInvalidated = true;
				tfaProgressSnapshot = tfaProgress.snapshot(checklistScopeActive);
				refreshChecklist(checklistScopeActive);
			}
			// The config panel has no notion of a "button" - toggling a
			// checkbox to trigger an action is the usual RuneLite idiom for
			// this. We deliberately don't reset it back programmatically:
			// the config panel doesn't repaint from a programmatic change
			// until the panel is closed and reopened, which made the box
			// look "stuck" checked. Triggering on either direction of the
			// toggle avoids that entirely - whatever you clicked is what's
			// actually stored, so there's nothing for the UI to get stale on.
			if (SYNC_NOW_KEY.equals(event.getKey()) && shouldTriggerSyncNow(event.getNewValue()))
			{
				executor.execute(() -> syncAll(true));
			}
			else if (DUMP_RAW_KEY.equals(event.getKey()) && shouldTriggerSyncNow(event.getNewValue()))
			{
				executor.execute(this::dumpRawPersonalBests);
			}
			else if (OPEN_PROFILE_KEY.equals(event.getKey()) && shouldTriggerSyncNow(event.getNewValue()))
			{
				executor.execute(this::openProfile);
			}
			else if ((SHOW_OVERALL_VARIANTS_KEY.equals(event.getKey()) || SHOW_ROOM_VARIANTS_KEY.equals(event.getKey()))
				&& sidePanel != null)
			{
				sidePanel.onSettingsChanged();
			}
			return;
		}

		if (walkthroughMode() || !config.autoSync() || !CONFIG_GROUP.equals(event.getGroup()))
		{
			return;
		}

		String boss = event.getKey();
		String rawValue = event.getNewValue();

		if (rawValue == null)
		{
			return;
		}

		if (!shouldSyncRawPersonalBest(boss))
		{
			// Raid/team-size records (e.g. "chambers of xeric 2 players") get
			// synced with proper Room/Overall labels from the Adventure Log
			// parser instead - skip the raw, differently-named version here
			// so the two don't show up as duplicate entries on the site.
			String heading = KNOWN_DUPLICATE_RAW_KEYS.get(boss.toLowerCase());
			if (heading != null && !syncedAdventureLogHeadings.contains(heading.toLowerCase()))
			{
				setStatus("New " + heading + " PB detected but not synced yet - open Adventure Log > Counters once to sync it.");
			}
			return;
		}

		try
		{
			double seconds = Double.parseDouble(rawValue);
			if (delveChatCapture.isLikelyDelveLeak(client.getAccountHash(), boss, seconds))
			{
				log.debug("Skipping {} PB {}s: equals a Doom delve time seen this session", boss, seconds);
				setStatus("Skipped a " + titleCase(boss) + " PB that matches a Doom delve time (a RuneLite chat-tracking mix-up).");
				skippedPbs.add(canonicalBossKey(boss), seconds, "delve_leak");
				syncPbs(new HashMap<>());
				return;
			}
			if (delveChatCapture.isUnpairedPbLeak(client.getAccountHash(), seconds, client.getTickCount()))
			{
				log.debug("Skipping {} PB {}s: matches a mid-fight chat time, not a kill", boss, seconds);
				setStatus("Skipped a " + titleCase(boss) + " PB that matches a mid-fight phase time (a RuneLite chat-tracking mix-up).");
				skippedPbs.add(canonicalBossKey(boss), seconds, "phase_leak");
				syncPbs(new HashMap<>());
				return;
			}
			Map<String, Double> single = new HashMap<>();
			single.put(canonicalBossKey(boss), seconds);
			syncPbs(single);
		}
		catch (NumberFormatException ex)
		{
			log.debug("Ignoring non-numeric personalbest value for {}: {}", boss, rawValue);
		}
	}

	/**
	 * True for any raw personalbest key that's better sourced from the
	 * Adventure Log parser instead - either because it's a raid/team-size
	 * variant (e.g. "chambers of xeric 2 players", "theatre of blood entry
	 * mode solo"), which gets proper Room/Overall labels there, or because
	 * it's one of the few activities stored under a different internal name
	 * than the Adventure Log's own heading for it.
	 */
	static boolean shouldSyncRawPersonalBest(String key)
	{
		// The bare chat PB is the existing full-raid record; other TFA chat keys carry no
		// reliable encounter/team size, so those come from the Personal scoreboard instead.
		String tfa = key.trim().toLowerCase(java.util.Locale.ROOT).replaceFirst("^the ", "");
		if (tfa.startsWith("fractured archive")) return tfa.equals("fractured archive");
		return !looksLikeRaidVariant(key);
	}

	private static boolean looksLikeRaidVariant(String key)
	{
		String lower = key.toLowerCase();
		if (KNOWN_DUPLICATE_RAW_KEYS.containsKey(lower))
		{
			return true;
		}

		// "\\d+\\+ players" (not "\\d\\+ players") - Chambers of Xeric's
		// largest team-size bucket is "24+ players", a two-digit count, which
		// a single-digit "\\d\\+" silently failed to match (and so did the
		// no-plus/range alternatives), letting both Normal and Challenge Mode
		// 24+ records slip through as unrecognized raw keys that synced
		// under their raw name instead of being grouped under Chambers Of
		// Xeric like every other team size.
		return lower.matches("^(chambers of xeric|theatre of blood|tombs of amascut)(?: .*)? (solo|\\d+ players|\\d+\\+ players|\\d+-\\d+ players)$")
			|| lower.matches("^chambers of xeric challenge mode (solo|\\d+ players|\\d+\\+ players|\\d+-\\d+ players)$")
			|| lower.matches("^theatre of blood (entry mode|hard mode) (solo|\\d+ players)$")
			|| lower.matches("^tombs of amascut (entry mode|expert mode) (solo|\\d+ players)$")
			|| lower.matches("^nightmare (solo|\\d+ players|\\d+\\+ players|\\d+-\\d+ players)$");
	}

	static boolean shouldTriggerSyncNow(String newValue)
	{
		return newValue != null;
	}

	static String canonicalBossKey(String key)
	{
		String lower = key.toLowerCase();
		switch (lower)
		{
			case "the leviathan":
			case "levi":
				return "Leviathan";
			case "duke":
				return "Duke Sucellus";
			case "the whisperer":
			case "whisp":
			case "wisp":
				return "Whisperer";
			case "vard":
				return "Vardorvis";
			case "leviathan awakened":
			case "the leviathan awakened":
			case "levi awakened":
				return "Leviathan (awakened)";
			case "duke sucellus awakened":
			case "duke awakened":
				return "Duke Sucellus (awakened)";
			case "whisperer awakened":
			case "the whisperer awakened":
			case "whisp awakened":
			case "wisp awakened":
				return "Whisperer (awakened)";
			case "vardorvis awakened":
			case "vard awakened":
				return "Vardorvis (awakened)";
			default:
				return key;
		}
	}

	/**
	 * Resolves what a player types after "!pbr" (e.g. "tob", "ToB", "Zulrah")
	 * to the exact lowercase boss key the backend stores it under. Falls
	 * back to the trimmed, lowercased input unchanged when there's no
	 * shorthand entry for it, so any boss's real name always works even if
	 * it's not in BOSS_ALIASES.
	 */
	static String resolveBossAlias(String input)
	{
		String normalized = input.trim().toLowerCase();
		return BOSS_ALIASES.getOrDefault(normalized, normalized);
	}

	/**
	 * Same formatting as the website's formatTime() (frontend/src/lib/format.ts)
	 * so a time read out in chat matches what's shown on the leaderboard.
	 */
	static String formatTime(double totalSeconds)
	{
		long h = (long) (totalSeconds / 3600);
		long m = (long) ((totalSeconds % 3600) / 60);
		double s = totalSeconds % 60;
		boolean hasFraction = Math.abs(s - Math.round(s)) > 0.001;
		String secStr = hasFraction
			? String.format("%05.2f", s)
			: String.format("%02d", Math.round(s));

		if (h > 0)
		{
			return h + ":" + String.format("%02d", m) + ":" + secStr;
		}
		return m + ":" + secStr;
	}

	/**
	 * Same as the website's titleCase() (frontend/src/lib/format.ts) - used
	 * so !pbr's response names the exact record it's showing (e.g. "Theatre
	 * Of Blood - Hard - Fastest Overall (4 Player Hard Mode)") instead of a
	 * generic "Personal best" with no label.
	 */
	static String titleCase(String str)
	{
		StringBuilder result = new StringBuilder(str.length());
		boolean capitalizeNext = true;
		for (int i = 0; i < str.length(); i++)
		{
			char c = str.charAt(i);
			if (Character.isWhitespace(c))
			{
				capitalizeNext = true;
				result.append(c);
			}
			else if (Character.isLetterOrDigit(c))
			{
				result.append(capitalizeNext ? Character.toUpperCase(c) : c);
				capitalizeNext = false;
			}
			else
			{
				// Punctuation like "(" or "'" - matches the website's
				// titleCase() (a regex that finds each "word start"): it
				// doesn't consume a pending capitalization, so "(former)"
				// correctly becomes "(Former)" instead of "(former)" with
				// the capitalization wasted on "(" itself.
				result.append(c);
			}
		}
		return result.toString();
	}

	/**
	 * JTextArea's word-wrap only breaks at whitespace, not at hyphens - a
	 * long hyphenated compound like "Tzhaar-Ket-Rak's" has no spaces at all
	 * in its first 16 characters, so on the sidebar's narrow width it
	 * doesn't fit on one line and gets forced into an ugly mid-syllable
	 * character break ("Tzhaar-ke" / "t-rak's") instead. Inserting a space
	 * after each hyphen gives the wrapper a natural place to break instead.
	 */
	static String wrapFriendly(String text)
	{
		return text.replace("-", "- ");
	}

	/**
	 * Swing delivers a mouse click to whichever component is directly under
	 * the cursor, not to its ancestors - there's no automatic bubbling like
	 * in a browser DOM. A listener attached only to a row's outer container
	 * therefore only fires when a click lands on a sliver of uncovered
	 * background; since icon/text/label children typically fill nearly the
	 * whole row, most clicks on a "clickable row" were silently doing
	 * nothing. Attaching the same listener to every descendant fixes that.
	 */
	static void addRowClickListener(java.awt.Component component, Runnable onClick)
	{
		component.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
		component.addMouseListener(new java.awt.event.MouseAdapter()
		{
			@Override
			public void mousePressed(java.awt.event.MouseEvent e)
			{
				onClick.run();
			}
		});
		if (component instanceof java.awt.Container)
		{
			for (java.awt.Component child : ((java.awt.Container) component).getComponents())
			{
				addRowClickListener(child, onClick);
			}
		}
	}

	// Explicit mode keyword -> the exact mode text OVERALL_LABEL_PATTERN
	// captures for it, for the "<boss> <mode> [size]" form (e.g. "tob entry
	// 2", "cox challenge 3"). Separate from MODE_SPECIFIC_ALIASES, which is
	// for single-word shortcuts naming both the raid and mode at once
	// ("hmt", "cm") - this is for spelling the mode out after the boss.
	private static final Map<String, String> MODE_KEYWORDS = new HashMap<>();
	static
	{
		MODE_KEYWORDS.put("entry", "entry");
		MODE_KEYWORDS.put("hard", "hard");
		MODE_KEYWORDS.put("expert", "expert");
		MODE_KEYWORDS.put("challenge", "challenge mode");
	}

	/**
	 * Splits a !pbr argument into the boss part, an optional trailing
	 * team-size token (a plain number, or "solo"), and an optional mode
	 * keyword (entry/hard/expert/challenge) that comes right before the
	 * size, if any - e.g. "tob entry 2" -> ("tob", "2", "entry"), "tob 4" ->
	 * ("tob", "4", null), "fight caves" -> ("fight caves", null, null). Only
	 * the trailing tokens are ever consumed this way, so multi-word boss
	 * names/aliases aren't mistaken for a size or mode.
	 */
	static String[] splitBossSizeAndMode(String rawArgument)
	{
		String trimmedArgument = rawArgument.trim();
		if (TrackedBosses.isDoomTimedDelve(trimmedArgument))
		{
			return new String[] { trimmedArgument, null, null };
		}

		String[] tokens = trimmedArgument.split("\\s+");
		int end = tokens.length;
		String sizeArg = null;
		String modeArg = null;

		if (end > 1)
		{
			String last = tokens[end - 1].toLowerCase();
			if (last.matches("\\d+") || last.equals("solo"))
			{
				sizeArg = last;
				end--;
			}
		}

		if (end > 1)
		{
			String mapped = MODE_KEYWORDS.get(tokens[end - 1].toLowerCase());
			if (mapped != null)
			{
				modeArg = mapped;
				end--;
			}
		}

		String bossPart = String.join(" ", Arrays.copyOfRange(tokens, 0, end));
		return new String[] { bossPart, sizeArg, modeArg };
	}

	private static boolean parenMatchesSize(String paren, String sizeArg)
	{
		if ("solo".equals(sizeArg))
		{
			return paren.equals("solo") || paren.startsWith("solo ") || paren.equals("1 player");
		}
		return paren.equals(sizeArg + " player") || paren.startsWith(sizeArg + " player");
	}

	/**
	 * Picks which synced PB entry !pbr should report for a resolved boss key,
	 * optional team size, and optional mode.
	 * <p>
	 * requiredMode is null unless the player asked for a specific mode
	 * (either via a MODE_SPECIFIC_ALIASES shorthand like "hmt"/"cm", or the
	 * explicit "<boss> <mode> [size]" form like "tob entry 2"). Whichever it
	 * is - null or a specific mode - only entries with THAT EXACT mode
	 * segment are considered; there's no falling back to a different mode
	 * than what was asked for. null specifically means "no mode segment at
	 * all", i.e. true Normal mode - not "any mode", so "!pbr tob 1" (Normal
	 * ToB has no solo/duo size) returns null rather than silently
	 * substituting Entry mode's "1 player" record.
	 * <p>
	 * Only when NEITHER a size NOR a mode was given at all (a bare "!pbr
	 * <boss>") does this fall back further: first to the single fastest
	 * Normal-mode "Fastest Overall" entry across every team size, and only
	 * if there's none of those either, to an exact match on the bare boss
	 * key (non-raid bosses, or a raid the player only has a legacy/
	 * unlabeled record for).
	 */
	static SyncClient.PbEntryDto findPbrMatch(List<SyncClient.PbEntryDto> pbs, String boss, String sizeArg, String requiredMode)
	{
		List<SyncClient.PbEntryDto> candidates = new ArrayList<>();

		for (SyncClient.PbEntryDto pb : pbs)
		{
			if (pb.boss == null || !pb.boss.startsWith(boss))
			{
				continue;
			}

			Matcher matcher = OVERALL_LABEL_PATTERN.matcher(pb.boss.substring(boss.length()));
			if (!matcher.matches())
			{
				continue;
			}

			if (sizeArg != null && !parenMatchesSize(matcher.group("paren"), sizeArg))
			{
				continue;
			}

			String mode = matcher.group("mode");
			boolean modeMatches = requiredMode == null ? mode == null : mode != null && mode.equalsIgnoreCase(requiredMode);
			if (!modeMatches)
			{
				continue;
			}

			candidates.add(pb);
		}

		SyncClient.PbEntryDto best = fastest(candidates);
		if (best != null)
		{
			return best;
		}

		if (sizeArg != null || requiredMode != null)
		{
			return null;
		}

		for (SyncClient.PbEntryDto pb : pbs)
		{
			if (pb.boss != null && pb.boss.equalsIgnoreCase(boss))
			{
				return pb;
			}
		}
		return null;
	}

	private static SyncClient.PbEntryDto fastest(List<SyncClient.PbEntryDto> candidates)
	{
		if (candidates.isEmpty())
		{
			return null;
		}
		SyncClient.PbEntryDto fastest = candidates.get(0);
		for (SyncClient.PbEntryDto pb : candidates)
		{
			if (pb.timeSeconds < fastest.timeSeconds)
			{
				fastest = pb;
			}
		}
		return fastest;
	}

	/**
	 * Chat command handler for "!pbr <boss>[ <size>]" - looks up the command
	 * sender's synced personal best and leaderboard rank for that boss (and,
	 * for raids, optionally a specific team size) from the PB tracker
	 * backend and prints it in chat. Registered via registerCommandAsync,
	 * which RuneLite already runs off the client thread, so the blocking
	 * SyncClient.lookupPlayer() call below is safe here the same way
	 * RuneLite's own built-in "!lvl" hiscore lookup does a blocking network
	 * call directly in its handler.
	 */
	private void pbrLookup(ChatMessage chatMessage, String message)
	{
		if (!config.pbrCommand())
		{
			return;
		}

		if (message.length() <= PBR_COMMAND_STRING.length())
		{
			respondPbr(chatMessage, "Usage: !pbr <boss> [mode] [team size], e.g. !pbr tob, !pbr tob 4, !pbr tob entry 2, or !pbr hmt");
			return;
		}

		String rawArgument = message.substring(PBR_COMMAND_STRING.length() + 1).trim();
		if (rawArgument.isEmpty())
		{
			respondPbr(chatMessage, "Usage: !pbr <boss> [mode] [team size], e.g. !pbr tob, !pbr tob 4, !pbr tob entry 2, or !pbr hmt");
			return;
		}

		String localPlayerName = client.getLocalPlayer() == null || client.getLocalPlayer().getName() == null ? null : Text.sanitize(client.getLocalPlayer().getName());
		String playerName = resolvePbrPlayerName(
			chatMessage.getName(),
			chatMessage.getType() == ChatMessageType.PRIVATECHATOUT,
			localPlayerName
		);
		if (playerName == null)
		{
			respondPbr(chatMessage, "Could not determine who requested this PB lookup.");
			return;
		}

		String[] parsed = splitBossSizeAndMode(rawArgument);
		String bossArg = parsed[0];
		String sizeArg = parsed[1];
		String parsedMode = parsed[2];

		String[] modeAlias = MODE_SPECIFIC_ALIASES.get(bossArg.trim().toLowerCase());
		String boss = modeAlias != null ? modeAlias[0] : resolveBossAlias(bossArg);
		String requiredMode = modeAlias != null ? modeAlias[1] : parsedMode;

		SyncClient.PlayerLookupResult result = syncClient.lookupPlayer(playerName);
		switch (result.kind)
		{
			case NOT_FOUND:
				respondPbr(chatMessage, "No synced PB data found for " + playerName + " yet.");
				return;
			case AMBIGUOUS:
				respondPbr(chatMessage, "Multiple synced accounts share this name - check the website directly.");
				return;
			case ERROR:
				respondPbr(chatMessage, "PB Tracker lookup failed - try again later.");
				return;
			case FOUND:
				break;
		}

		SyncClient.PbEntryDto match = findPbrMatch(result.player.pbs, boss, sizeArg, requiredMode);
		if (match == null)
		{
			String label = sizeArg != null ? (titleCase(bossArg) + " (" + sizeArg + ")") : titleCase(bossArg);
			respondPbr(chatMessage, "No personal best recorded for " + label + ".");
			return;
		}

		String response = new ChatMessageBuilder()
			.append(PBR_TEXT_COLOR, titleCase(match.boss) + " personal best: ")
			.append(PBR_TEXT_COLOR, formatTime(match.timeSeconds))
			.append(PBR_TEXT_COLOR, "  Rank: ")
			.append(pbrRankColor(match.rank), "#" + match.rank)
			.build();

		MessageNode messageNode = chatMessage.getMessageNode();
		messageNode.setRuneLiteFormatMessage(response);
		client.refreshChat();
	}

	private void respondPbr(ChatMessage chatMessage, String text)
	{
		String formatted = new ChatMessageBuilder()
			.append(PBR_TEXT_COLOR, text)
			.build();
		MessageNode messageNode = chatMessage.getMessageNode();
		messageNode.setRuneLiteFormatMessage(formatted);
		client.refreshChat();
	}

	@Subscribe
	public void onWidgetLoaded(WidgetLoaded event)
	{
		for (RaidScoreboard.Board board : RaidScoreboard.Board.values())
		{
			if (event.getGroupId() == board.group) raidBoardGates.computeIfAbsent(board, key -> new RaidBoardCaptureGate()).reset();
		}
		if (event.getGroupId() == TfaScoreboard.GROUP)
		{
			tfaReadCountdown = 0;
			lastTfaChecklistCapture = Map.of();
		}
		if (event.getGroupId() == InterfaceID.JOURNALSCROLL)
		{
			// Adventure Log "Counters" page just opened - the actual widget text
			// isn't populated until the following game tick.
			journalScrollLoaded = true;
		}
		else if (event.getGroupId() == InterfaceID.DOM_SCOREBOARD)
		{
			// Doom's personal delve times populate after WidgetLoaded, so read
			// the dedicated personal-time components on the next game tick.
			doomScoreboardLoaded = true;
		}

		Dt2Scoreboard scoreboard = dt2ScoreboardForGroup(event.getGroupId());
		if (scoreboard != null)
		{
			// The title and PB widgets populate after WidgetLoaded, so read them
			// on the following game tick just like the Adventure Log parser.
			pendingDt2Scoreboard = scoreboard;
		}
	}

	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		if (walkthroughMode()) return;
		delveChatCapture.noteDelveTime(event.getType(), event.getMessage(), client.getAccountHash());
		delveChatCapture.noteChatPbTime(event.getType(), event.getMessage(), client.getAccountHash(), client.getTickCount());
		Map<String, Double> pb = delveChatCapture.pbToSync(
			config.autoSync(), event.getType(), event.getMessage(), client.getAccountHash());
		if (pb != null)
		{
			syncPbs(pb);
		}
	}

	/**
	 * Decides which Doom delve PB chat lines turn into a sync. Kept separate
	 * from the event handler so the gating and per-session de-duplication are
	 * unit-testable without a live client.
	 */
	static final class DelveChatCapture
	{
		// "<account hash>|<boss key>" -> the PB last handed off for syncing.
		private final Map<String, Double> sent = new HashMap<>();
		// account hash -> every delve PB time chat reported this session, in
		// any precision (RuneLite leaks whole-second ones too).
		private final Map<Long, Set<Double>> delveTimesSeen = new HashMap<>();
		// account hash -> times isUnpairedPbLeak flagged, so bulk syncs skip them too.
		private final Map<Long, Set<Double>> phaseLeakTimes = new HashMap<>();
		// account hash -> time from any game "duration ... personal best" line -> last tick it appeared.
		private final Map<Long, Map<Double, Integer>> chatPbTicks = new HashMap<>();

		/** Remembers when a game line reported a PB-shaped time, for isUnpairedPbLeak. */
		synchronized void noteChatPbTime(ChatMessageType type, String message, long accountHash, int tick)
		{
			if (message == null || (type != ChatMessageType.GAMEMESSAGE && type != ChatMessageType.SPAM))
			{
				return;
			}
			Matcher matcher = CHAT_PB_PATTERN.matcher(Text.removeTags(message));
			if (!matcher.find())
			{
				return;
			}
			String time = matcher.group("pb") != null ? matcher.group("pb") : matcher.group("shown");
			Double seconds = parseChatTime(time.replaceAll("\\.+$", ""));
			if (seconds != null)
			{
				chatPbTicks.computeIfAbsent(accountHash, k -> new HashMap<>()).put(seconds, tick);
			}
		}

		/**
		 * True when a RuneLite PB equals a chat PB time last seen several ticks
		 * before the PB was saved. RuneLite's Chat Commands matches "duration:
		 * ... (new personal best)" anywhere in a line, so a mid-fight phase
		 * line (Yama phase 1, Phosani's first shield) is held unpaired and saved
		 * as the boss PB when the kill-count line arrives at the end. A real PB
		 * line arrives in the same tick as the save.
		 * shortcut: assumes a real PB line and its kill-count line land within
		 * PAIRED_TICK_WINDOW ticks; widen it if a boss turns out to space them.
		 */
		synchronized boolean isUnpairedPbLeak(long accountHash, double seconds, int tick)
		{
			for (Map.Entry<Double, Integer> seen : chatPbTicks.getOrDefault(accountHash, Map.of()).entrySet())
			{
				if (Math.abs(seen.getKey() - seconds) < 0.005 && tick - seen.getValue() > PAIRED_TICK_WINDOW)
				{
					phaseLeakTimes.computeIfAbsent(accountHash, k -> new HashSet<>()).add(seconds);
					return true;
				}
			}
			return false;
		}

		/** Remembers the PB time a game delve line reports, for isLikelyDelveLeak. */
		synchronized void noteDelveTime(ChatMessageType type, String message, long accountHash)
		{
			if (type != ChatMessageType.GAMEMESSAGE && type != ChatMessageType.SPAM)
			{
				return;
			}
			Matcher matcher = matchDelveLine(message);
			Double seconds = matcher == null ? null : parseDelveTime(matcher.group("time").replaceAll("\\.+$", ""));
			if (seconds != null)
			{
				delveTimesSeen.computeIfAbsent(accountHash, k -> new HashSet<>()).add(seconds);
			}
		}

		/**
		 * True when a non-Doom boss PB from RuneLite equals a delve time chat
		 * reported this session. RuneLite's Chat Commands keeps a delve's
		 * "personal best" time unpaired (Doom sends no kill-count chat line)
		 * and assigns it to the next boss killed, so that boss's "new PB" is
		 * really the delve time.
		 * shortcut: in-memory only, so a leak saved before a client restart can
		 * still go out in a later bulk sync; persist the skipped pairs if that
		 * shows up in practice.
		 */
		/** True when isUnpairedPbLeak already flagged this time for the account this session. */
		synchronized boolean isKnownPhaseLeak(long accountHash, double seconds)
		{
			for (double seen : phaseLeakTimes.getOrDefault(accountHash, Set.of()))
			{
				if (Math.abs(seen - seconds) < 0.005)
				{
					return true;
				}
			}
			return false;
		}

		synchronized boolean isLikelyDelveLeak(long accountHash, String bossKey, double seconds)
		{
			if (bossKey.trim().toLowerCase().startsWith("doom of mokhaiotl"))
			{
				return false;
			}
			for (double seen : delveTimesSeen.getOrDefault(accountHash, Set.of()))
			{
				if (Math.abs(seen - seconds) < 0.005)
				{
					return true;
				}
			}
			return false;
		}

		/**
		 * The {boss key: seconds} entry to sync for this chat line, or null.
		 * Only the game's own messages count (players can type the same text),
		 * and only while auto-sync is on. Every delve completion repeats the
		 * tier's current PB, so a value already handed off this session for
		 * the same account and tier is skipped rather than re-sent each delve.
		 */
		synchronized Map<String, Double> pbToSync(boolean autoSync, ChatMessageType type, String message, long accountHash)
		{
			if (!autoSync || (type != ChatMessageType.GAMEMESSAGE && type != ChatMessageType.SPAM))
			{
				return null;
			}
			Map<String, Double> pb = parseDelveChatPb(message);
			if (pb == null)
			{
				return null;
			}

			Map.Entry<String, Double> entry = pb.entrySet().iterator().next();
			String sentKey = accountHash + "|" + entry.getKey();
			if (entry.getValue().equals(sent.get(sentKey)))
			{
				return null;
			}
			sent.put(sentKey, entry.getValue());
			return pb;
		}
	}

	/**
	 * The timed-delve PB a Doom of Mokhaiotl chat line reports, as a single
	 * {boss key: seconds} entry, or null when the line isn't one or can't be
	 * trusted. Whole-second times are ignored: without the game's precise
	 * timing setting chat rounds, and since the backend keeps whichever time
	 * is lowest, a rounded "1:50" could overwrite a real 1:50.40.
	 */
	static Map<String, Double> parseDelveChatPb(String rawMessage)
	{
		Matcher matcher = matchDelveLine(rawMessage);
		if (matcher == null)
		{
			return null;
		}

		String key = delveBossKey(matcher.group("level"));
		String time = matcher.group("time").replaceAll("\\.+$", "");
		Double seconds = time.contains(".") ? parseDelveTime(time) : null;
		if (seconds == null || !TrackedBosses.isDoomTimedDelve(key))
		{
			return null;
		}
		return Map.of(key, seconds);
	}

	/**
	 * A matcher positioned on a Doom delve PB line, with "level" and "time"
	 * groups (time is the new PB, or the existing PB on a non-PB run - the
	 * same value RuneLite's Chat Commands keeps), or null for any other line.
	 */
	private static Matcher matchDelveLine(String rawMessage)
	{
		if (rawMessage == null)
		{
			return null;
		}
		String message = Text.removeTags(rawMessage);
		if (!message.toLowerCase().contains("delve level:"))
		{
			return null;
		}

		Matcher matcher = DOM_DELVE_NEW_PB_PATTERN.matcher(message);
		if (matcher.find())
		{
			return matcher;
		}
		matcher = DOM_DELVE_CURRENT_PB_PATTERN.matcher(message);
		return matcher.find() ? matcher : null;
	}

	/**
	 * The synced boss key for a Doom of Mokhaiotl delve level. Levels 1-8 are
	 * their own key; everything past 8 is grouped as "8+". Prefixed with the
	 * boss name so the backend groups it under Doom of Mokhaiotl.
	 */
	static String delveBossKey(String level)
	{
		return "Doom of Mokhaiotl - Delve " + level;
	}

	/** "1:02:03.6" -> 3723.6, "0:28.80" -> 28.8. Null if unparseable. */
	static Double parseChatTime(String text)
	{
		String[] parts = text.trim().split(":");
		if (parts.length < 2 || parts.length > 3)
		{
			return null;
		}
		try
		{
			double seconds = 0;
			for (String part : parts)
			{
				seconds = seconds * 60 + Double.parseDouble(part);
			}
			return seconds;
		}
		catch (NumberFormatException ex)
		{
			return null;
		}
	}

	/** "2:40.80" -> 160.80, "0:57.60" -> 57.60, "1:50" -> 110.0. Null if unparseable. */
	static Double parseDelveTime(String text)
	{
		Matcher m = DELVE_TIME_PATTERN.matcher(text.trim());
		if (!m.matches())
		{
			return null;
		}
		try
		{
			return Integer.parseInt(m.group(1)) * 60.0 + Double.parseDouble(m.group(2));
		}
		catch (NumberFormatException ex)
		{
			return null;
		}
	}

	@Subscribe
	public void onGameTick(GameTick event)
	{
		Widget tfaTable = client.getWidget(TfaScoreboard.TABLES);
		tfaBoardOpen = client.getGameState() == GameState.LOGGED_IN && tfaTable != null && !tfaTable.isHidden();
		if (tfaCaptureInvalidated)
		{
			tfaCaptureInvalidated = false;
			lastTfaChecklistCapture = Map.of();
		}
		captureRaidScoreboards();
		if (checklistRequirementWarmup > 0) checklistRequirementWarmup--;
		// Dynamic cells change after loading and when the user changes tabs/scrolls.
		if (tfaReadCountdown-- <= 0)
		{
			tfaReadCountdown = 4;
			captureTfaScoreboard();
			checkAccountRequirements();
			checkPreciseTiming();
		}
		if (doomScoreboardLoaded)
		{
			doomScoreboardLoaded = false;
			syncDoomScoreboard();
		}

		if (pendingDt2Scoreboard != null)
		{
			Dt2Scoreboard scoreboard = pendingDt2Scoreboard;
			pendingDt2Scoreboard = null;
			syncDt2Scoreboard(scoreboard);
		}

		if (!journalScrollLoaded)
		{
			return;
		}
		journalScrollLoaded = false;

		Widget titleWidget = client.getWidget(InterfaceID.Journalscroll.TITLE);
		String ownerName = titleWidget == null ? null : extractAdventureLogOwnerName(Text.removeTags(titleWidget.getText()));
		String localPlayerName = client.getLocalPlayer() == null || client.getLocalPlayer().getName() == null ? null : Text.sanitize(client.getLocalPlayer().getName());

		if (ownerName == null || localPlayerName == null || isAnotherPlayersAdventureLog(ownerName, localPlayerName))
		{
			// Guests can right-click and read another player's Adventure Log
			// in their POH - the widget then shows the HOUSE OWNER's data,
			// not the guest's. Confirmed live: the local player's own
			// Counters page TITLE widget reads the bare account name (e.g.
			// "Blitzen"), and a friend's POH Counters page reads THEIR bare
			// name instead (e.g. "Dad") - with the parser below still
			// happily producing PBs for it. Without this check those would
			// get synced under the local player's account instead.
			log.debug("Adventure Log belongs to {}, not the local player {} - skipping sync", ownerName, localPlayerName);
			return;
		}

		Widget parent = client.getWidget(InterfaceID.Journalscroll.TEXTLAYER);
		if (parent == null)
		{
			return;
		}

		Widget[] children = parent.getStaticChildren();
		if (children == null || children.length == 0)
		{
			return;
		}

		// Raw widget text, one entry per line as OSRS renders it.
		List<String> rawLines = new ArrayList<>(children.length);
		for (Widget child : children)
		{
			rawLines.add(Text.removeTags(child.getText()));
		}

		// Long lines wrap: a label ending in ":" with nothing after it means
		// the actual value is sitting by itself on the next line. Merge those
		// back into a single "label: value" line before parsing.
		List<String> lines = new ArrayList<>();
		for (int i = 0; i < rawLines.size(); i++)
		{
			String line = rawLines.get(i);
			if (line.endsWith(":") && i + 1 < rawLines.size() && isBareValue(rawLines.get(i + 1)))
			{
				lines.add(line + " " + rawLines.get(i + 1));
				i++;
			}
			else
			{
				lines.add(line);
			}
		}

		Map<String, Double> pbs = new HashMap<>();
		String currentHeading = null;
		boolean recognizedCountersPage = false;
		Map<String, String> counterReadings = new LinkedHashMap<>();

		for (String line : lines)
		{
			if (line.isEmpty())
			{
				currentHeading = null;
				continue;
			}

			Matcher matcher = matchCounterRecord(line);
			if (matcher == null)
			{
				// Not a record line - treat it as the heading (activity/boss
				// name) that the following record lines belong to.
				currentHeading = line;
				continue;
			}

			if (currentHeading == null)
			{
				continue;
			}

			String descriptor = matcher.group("descriptor");
			String valueStr = matcher.group("value");
			String key = buildKey(currentHeading, descriptor);
			if (!TrackedBosses.isTracked(key)) continue;
			recognizedCountersPage = true;
			counterReadings.put(key, valueStr);
			if ("-".equals(valueStr))
			{
				// No time recorded for this stat yet.
				continue;
			}

			Double seconds = valueStr == null ? null : parseTimeString(valueStr);
			if (seconds == null || seconds <= 0 || !Double.isFinite(seconds))
			{
				continue;
			}

			pbs.put(key, seconds);
			syncedAdventureLogHeadings.add(currentHeading.toLowerCase());
		}

		if (!pbs.isEmpty())
		{
			log.debug("Parsed {} PB(s) from Adventure Log Counters page", pbs.size());
			syncCapturedSource(SyncChecklist.Source.ADVENTURE_LOG, pbs);
		}
		else if (recognizedCountersPage && counterReadings.values().stream().allMatch("-"::equals)) noteEmptyChecklistSource(SyncChecklist.Source.ADVENTURE_LOG);
		else setStatus("Choose your own Adventure Log > Counters page to read personal times.");
		for (SyncChecklist.Source emptyRaid : verifiedEmptyRaids(counterReadings)) noteEmptyChecklistSource(emptyRaid);
	}

	static Set<SyncChecklist.Source> verifiedEmptyRaids(Map<String, String> readings)
	{
		Set<SyncChecklist.Source> observed = java.util.EnumSet.noneOf(SyncChecklist.Source.class);
		Set<SyncChecklist.Source> nonEmpty = java.util.EnumSet.noneOf(SyncChecklist.Source.class);
		for (Map.Entry<String, String> row : readings.entrySet())
		{
			if (!TrackedBosses.isTracked(row.getKey())) continue;
			String key = row.getKey().toLowerCase(java.util.Locale.ROOT);
			SyncChecklist.Source source = key.startsWith("chambers of xeric - ") ? SyncChecklist.Source.COX
				: key.startsWith("theatre of blood - ") ? SyncChecklist.Source.TOB
				: key.startsWith("tombs of amascut - ") ? SyncChecklist.Source.TOA
				: key.startsWith("fractured archive - ") ? SyncChecklist.Source.TFA : null;
			if (source == null) continue;
			observed.add(source);
			if (!"-".equals(row.getValue())) nonEmpty.add(source);
		}
		observed.removeAll(nonEmpty);
		return observed;
	}

	static String resolvePbrPlayerName(String messageName, boolean outgoingPrivateMessage, String localPlayerName)
	{
		String candidate = outgoingPrivateMessage || messageName == null ? localPlayerName : Text.sanitize(messageName);
		if (candidate == null || candidate.trim().isEmpty())
		{
			candidate = localPlayerName;
		}
		return candidate == null || candidate.trim().isEmpty() ? null : candidate.trim();
	}

	private void captureTfaScoreboard()
	{
		if (client.getGameState() != GameState.LOGGED_IN || client.getLocalPlayer() == null
			|| configManager.getRSProfileKey() == null) return;
		Widget table = client.getWidget(TfaScoreboard.TABLES);
		// Local-test-only diagnostics let us verify the real populated widget
		// layout without guessing indices or sending any values to production.
		if (Boolean.getBoolean("pbtracker.localTest"))
		{
			Widget allStats = client.getWidget((TfaScoreboard.GROUP << 16) | 24);
			if (allStats != null && !allStats.isHidden())
			{
				String snapshot = TfaScoreboard.cells(allStats).stream()
					.map(c -> c.text + " @ " + c.bounds.x + "," + c.bounds.y + "," + c.bounds.width + "," + c.bounds.height)
					.collect(java.util.stream.Collectors.joining(" | "));
				if (!snapshot.equals(tfaLocalDiagnostic))
				{
					tfaLocalDiagnostic = snapshot;
					log.info("TFA local widget layout: {}", snapshot);
				}
			}
		}
		if (table == null || table.isHidden())
		{
			lastTfaChecklistCapture = Map.of();
			return;
		}
		// Never interpret temporary loading placeholders as an empty encounter.
		Widget spinner = client.getWidget((TfaScoreboard.GROUP << 16) | 33);
		if (spinner != null && !spinner.isHidden()) return;
		String scope = checklistScopeActive;
		if (scope == null) return;
		TfaScoreboard.Scan scan = TfaScoreboard.scanTables(table);
		tfaProgress.observe(scope, scan.rows);
		updateTfaProgress(scope);
		Map<String, Double> pbs = scan.pbs;
		if (Boolean.getBoolean("pbtracker.localTest") && !pbs.isEmpty()) log.debug("TFA Personal records parsed: {}", pbs);
		if (pbs.isEmpty())
		{
			if (tfaProgress.snapshot(scope).noRecords()) noteEmptyChecklistSource(SyncChecklist.Source.TFA);
			return;
		}
		if (pbs.equals(lastTfaChecklistCapture)) return;
		lastTfaChecklistCapture = new LinkedHashMap<>(pbs);
		Map<String, Double> best = new LinkedHashMap<>();
		for (Map.Entry<String, Double> entry : pbs.entrySet())
		{
			if (!TrackedBosses.isTracked(entry.getKey())) continue;
			Double cached = configManager.getRSProfileConfiguration(TFA_CACHE_GROUP, entry.getKey(), double.class);
			double seconds = !walkthroughMode() && cached != null && cached > 0 && Double.isFinite(cached)
				? Math.min(cached, entry.getValue()) : entry.getValue();
			if (!walkthroughMode() && (cached == null || Double.compare(cached, seconds) != 0))
				configManager.setRSProfileConfiguration(TFA_CACHE_GROUP, entry.getKey(), seconds);
			best.put(entry.getKey(), seconds);
		}
		syncCapturedSource(SyncChecklist.Source.TFA, best);
	}

	private void captureRaidScoreboards()
	{
		if (client.getGameState() != GameState.LOGGED_IN || checklistScopeActive == null) return;
		for (RaidScoreboard.Board board : RaidScoreboard.Board.values())
		{
			RaidBoardCaptureGate gate = raidBoardGates.computeIfAbsent(board, key -> new RaidBoardCaptureGate());
			Widget root = client.getWidget(board.group << 16);
			if (root == null || root.isHidden()) { gate.reset(); continue; }
			List<String> overall = new ArrayList<>();
			List<String> room = new ArrayList<>();
			for (int size = 1; size <= board.maxSize; size++)
			{
				overall.add(visibleWidgetText(RaidScoreboard.personalOverallComponent(board, size)));
				room.add(visibleWidgetText(RaidScoreboard.personalRoomComponent(board, size)));
			}
			int mode = client.getVarbitValue(board.varbit);
			// Official scoreboard-init scripts listen to these transmit varps.
			// Also require refreshed cell data: a local tab varbit alone is not
			// proof that the server has supplied the new mode's records.
			int transmit = client.getVarpValue(board == RaidScoreboard.Board.TOB ? 1746 : 3585);
			List<String> snapshot = new ArrayList<>(overall);
			snapshot.addAll(room);
			List<String> metadata = new ArrayList<>();
			for (int size = 1; size <= board.maxSize; size++)
			{
				// Public cells are freshness metadata ONLY, never parser inputs
				// or PB payloads. They distinguish tabs when Personal is all '-'.
				metadata.add(visibleWidgetText(RaidScoreboard.personalOverallComponent(board, size) + 2));
				metadata.add(visibleWidgetText(RaidScoreboard.personalOverallComponent(board, size) + 3));
			}
			if (!gate.ready(mode, transmit, snapshot, metadata)) continue;
			RaidScoreboard.Result result = RaidScoreboard.parse(board, mode, overall, room);
			SyncChecklist.Source source = board == RaidScoreboard.Board.TOB ? SyncChecklist.Source.TOB : SyncChecklist.Source.TOA;
			if (Boolean.getBoolean("pbtracker.localTest"))
				log.info("Raid board Personal snapshot: {} mode={} transmit={} overall={} room={}", board, mode, transmit, overall, room);
			Set<Integer> empty = emptyRaidModes.computeIfAbsent(board, key -> new HashSet<>());
			if (!result.pbs.isEmpty())
			{
				empty.remove(mode);
				syncCapturedSource(source, result.pbs);
			}
			else if (result.confirmedEmpty)
			{
				empty.add(mode);
				boolean knownRecords = checklistCaptures.getOrDefault(checklistScopeActive, Map.of()).containsKey(source)
					|| checklistTracker.entries(checklistScopeActive).stream().anyMatch(entry -> entry.source == source && entry.lastSyncedAt > 0);
				// An empty Normal tab does not prove Entry/Hard/Expert are empty.
				if (empty.size() == 3 && !knownRecords) noteEmptyChecklistSource(source);
				else setStatus("No personal times on this " + source.label + " tab. Check the other difficulty tabs.");
			}
			else noteUnreadChecklistSource(source, "Personal times could not be read precisely. Enable precise timing and reopen this board.");
		}
	}

	private String visibleWidgetText(int component)
	{
		Widget widget = client.getWidget(component);
		return widget == null || widget.isHidden() || widget.getText() == null ? null : Text.removeTags(widget.getText()).trim();
	}

	private void syncDoomScoreboard()
	{
		int[] personalTimeComponents = {
			InterfaceID.DomScoreboard.P_TOTAL_LEVEL_1_TIME_VAL,
			InterfaceID.DomScoreboard.P_TOTAL_LEVEL_2_TIME_VAL,
			InterfaceID.DomScoreboard.P_TOTAL_LEVEL_3_TIME_VAL,
			InterfaceID.DomScoreboard.P_TOTAL_LEVEL_4_TIME_VAL,
			InterfaceID.DomScoreboard.P_TOTAL_LEVEL_5_TIME_VAL,
			InterfaceID.DomScoreboard.P_TOTAL_LEVEL_6_TIME_VAL,
			InterfaceID.DomScoreboard.P_TOTAL_LEVEL_7_TIME_VAL,
			InterfaceID.DomScoreboard.P_TOTAL_LEVEL_8_TIME_VAL,
			InterfaceID.DomScoreboard.P_TOTAL_LEVEL_8__TIME_VAL
		};
		List<String> rawTimes = new ArrayList<>(personalTimeComponents.length);
		for (int componentId : personalTimeComponents)
		{
			Widget widget = client.getWidget(componentId);
			rawTimes.add(widget == null || widget.getText() == null
				? null
				: Text.removeTags(widget.getText()).trim());
		}

		Map<String, Double> pbs = parseDoomTimedRecords(rawTimes);
		if (!pbs.isEmpty())
		{
			log.debug("Recovered {} timed Doom of Mokhaiotl PB(s) from its in-game scoreboard", pbs.size());
			syncCapturedSource(SyncChecklist.Source.DOOM, pbs);
		}
		else if (rawTimes.stream().allMatch("-"::equals)) noteEmptyChecklistSource(SyncChecklist.Source.DOOM);
		else noteUnreadChecklistSource(SyncChecklist.Source.DOOM, "No precise personal times could be read. Enable precise timing and reopen the board.");
	}

	static Map<String, Double> parseDoomTimedRecords(List<String> rawTimes)
	{
		Map<String, Double> pbs = new LinkedHashMap<>();
		if (rawTimes == null)
		{
			return pbs;
		}

		int supportedTiers = Math.min(rawTimes.size(), 9);
		for (int i = 0; i < supportedTiers; i++)
		{
			// Whole-second fields are skipped for the same reason as in
			// parseDelveChatPb: without precise timing the scoreboard rounds,
			// and the backend keeps whichever time is lowest.
			String rawTime = rawTimes.get(i);
			Double seconds = rawTime == null || !rawTime.contains(".")
				? null
				: parseTimeString(rawTime.trim());
			if (seconds == null || seconds <= 0)
			{
				continue;
			}

			String tier = i == 8 ? "8+" : Integer.toString(i + 1);
			pbs.put("Doom of Mokhaiotl - Delve " + tier, seconds);
		}
		return pbs;
	}

	private void syncDt2Scoreboard(Dt2Scoreboard scoreboard)
	{
		SyncChecklist.Source source = scoreboard.bossName.toLowerCase(java.util.Locale.ROOT).contains("duke") ? SyncChecklist.Source.DUKE
			: scoreboard.bossName.toLowerCase(java.util.Locale.ROOT).contains("leviathan") ? SyncChecklist.Source.LEVIATHAN
			: scoreboard.bossName.toLowerCase(java.util.Locale.ROOT).contains("vardorvis") ? SyncChecklist.Source.VARDORVIS
			: SyncChecklist.Source.WHISPERER;
		Widget titleWidget = client.getWidget(scoreboard.titleComponentId);
		Widget pbWidget = client.getWidget(scoreboard.pbComponentId);
		String title = titleWidget == null || titleWidget.getText() == null
			? null
			: Text.removeTags(titleWidget.getText());
		String bossKey = dt2ScoreboardBossKey(scoreboard.bossName, title);
		String rawTime = pbWidget == null || pbWidget.getText() == null
			? null
			: Text.removeTags(pbWidget.getText()).trim();
		Double seconds = rawTime == null ? null : parseTimeString(rawTime);
		if (bossKey != null && "-".equals(rawTime))
		{
			noteEmptyChecklistSource(source);
			return;
		}

		if (bossKey == null || seconds == null || seconds <= 0 || !Double.isFinite(seconds))
		{
			log.debug("DT2 scoreboard was missing a recognizable title or PB value: title={}, value={}", title, rawTime);
			noteUnreadChecklistSource(source, "Personal time could not be read - reopen the correct scoreboard.");
			return;
		}

		Map<String, Double> pb = new HashMap<>();
		pb.put(bossKey, seconds);
		log.debug("Recovered {} PB {} from its in-game scoreboard", bossKey, rawTime);
		syncCapturedSource(source, pb);
	}

	static String dt2ScoreboardBossKey(String bossName, String title)
	{
		if (bossName == null || title == null || !title.toLowerCase().contains(bossName.toLowerCase()))
		{
			return null;
		}
		return bossName + (title.toLowerCase().contains("awakened") ? " (awakened)" : "");
	}

	private static Dt2Scoreboard dt2ScoreboardForGroup(int groupId)
	{
		switch (groupId)
		{
			case InterfaceID.DUKE_SUCELLUS_SCOREBOARD:
				return new Dt2Scoreboard("Duke Sucellus", InterfaceID.DukeSucellusScoreboard.TITLE_TEXT, InterfaceID.DukeSucellusScoreboard.PBT_CONTENT);
			case InterfaceID.LEVIATHAN_SCOREBOARD:
				return new Dt2Scoreboard("Leviathan", InterfaceID.LeviathanScoreboard.TITLE_TEXT, InterfaceID.LeviathanScoreboard.PBT_CONTENT);
			case InterfaceID.WHISPERER_SCOREBOARD:
				return new Dt2Scoreboard("Whisperer", InterfaceID.WhispererScoreboard.TITLE_TEXT, InterfaceID.WhispererScoreboard.PBT_CONTENT);
			case InterfaceID.VARDORVIS_SCOREBOARD:
				return new Dt2Scoreboard("Vardorvis", InterfaceID.VardorvisScoreboard.TITLE_TEXT, InterfaceID.VardorvisScoreboard.PBT_CONTENT);
			default:
				return null;
		}
	}

	private static final class Dt2Scoreboard
	{
		private final String bossName;
		private final int titleComponentId;
		private final int pbComponentId;

		private Dt2Scoreboard(String bossName, int titleComponentId, int pbComponentId)
		{
			this.bossName = bossName;
			this.titleComponentId = titleComponentId;
			this.pbComponentId = pbComponentId;
		}
	}

	private static boolean isBareValue(String line)
	{
		return line.equals("-") || line.matches("[0-9:]+(?:\\.[0-9]+)?");
	}

	/**
	 * Extracts the account name from the Journalscroll TITLE widget's text -
	 * "The Exploits of Blitzen" or a bare "Blitzen" both yield "Blitzen".
	 * Returns null for blank/empty input, or for a known generic Adventure
	 * Log page label (GENERIC_JOURNAL_TITLES) that isn't actually an account
	 * name - both cases mean "couldn't determine an owner", which callers
	 * treat as "don't block the sync" rather than a mismatch.
	 */
	static String extractAdventureLogOwnerName(String titleText)
	{
		if (titleText == null)
		{
			return null;
		}
		String trimmed = titleText.trim();
		if (trimmed.isEmpty())
		{
			return null;
		}
		Matcher matcher = JOURNAL_TITLE_PATTERN.matcher(trimmed);
		if (!matcher.matches())
		{
			return null;
		}
		String name = matcher.group("name").trim();
		if (GENERIC_JOURNAL_TITLES.contains(name.toLowerCase()))
		{
			return null;
		}
		return name;
	}

	/**
	 * Turns a heading ("Theatre of Blood") and a raw descriptor ("Room time -
	 * (Team size: 3 player)") into a clean, unambiguous sync key like
	 * "Theatre of Blood - Fastest Room (3 player)". Bare "kill"/"run" (no
	 * team size, single-stat bosses) just use the heading as-is.
	 */
	static String buildKey(String heading, String descriptor)
	{
		String normalizedHeading = canonicalBossKey(heading).replaceFirst("(?i)^the fractured archive", "Fractured Archive");
		if (descriptor.equals("kill") || descriptor.equals("run"))
		{
			return normalizedHeading;
		}

		String label;
		String remainder;
		if (descriptor.startsWith("Room time"))
		{
			label = "Fastest Room";
			remainder = descriptor.substring("Room time".length());
		}
		else if (descriptor.startsWith("Wave time"))
		{
			label = "Fastest Wave";
			remainder = descriptor.substring("Wave time".length());
		}
		else if (descriptor.startsWith("Overall time"))
		{
			label = "Fastest Overall";
			remainder = descriptor.substring("Overall time".length());
		}
		else if (descriptor.startsWith("kill"))
		{
			label = "Fastest Overall";
			remainder = descriptor.substring("kill".length());
		}
		else if (descriptor.startsWith("run"))
		{
			label = "Fastest Overall";
			remainder = descriptor.substring("run".length());
		}
		else
		{
			// Unrecognized shape - keep the raw descriptor rather than
			// silently dropping the record.
			label = descriptor;
			remainder = "";
		}

		String detail = remainder
			.replace("- (Team size:", "")
			.replaceAll("[()]", "")
			.trim();

		return normalizedHeading + " - " + label + (detail.isEmpty() ? "" : " (" + detail + ")");
	}

	private static Double parseTimeString(String timeString)
	{
		try
		{
			String[] parts = timeString.split(":");
			if (parts.length == 2)
			{
				return Integer.parseInt(parts[0]) * 60 + Double.parseDouble(parts[1]);
			}
			else if (parts.length == 3)
			{
				return Integer.parseInt(parts[0]) * 3600 + Integer.parseInt(parts[1]) * 60 + Double.parseDouble(parts[2]);
			}
			return Double.parseDouble(timeString);
		}
		catch (NumberFormatException ex)
		{
			return null;
		}
	}

	private void syncAll(boolean force)
	{
		if (walkthroughMode())
		{
			// A clean walkthrough must never repopulate from RuneLite's caches.
			if (force) syncChecklistCaptures();
			return;
		}
		String profileKey = configManager.getRSProfileKey();
		if (profileKey == null)
		{
			setStatus("Not logged in yet - log in, then try again.");
			return;
		}

		List<String> bossKeys = configManager.getRSProfileConfigurationKeys(CONFIG_GROUP, profileKey, "");

		Map<String, Double> raw = new HashMap<>();
		for (String boss : bossKeys)
		{
			Double seconds = configManager.getRSProfileConfiguration(CONFIG_GROUP, boss, double.class);
			if (seconds != null)
			{
				raw.put(boss, seconds);
			}
		}

		// Skip raid/team-size variants (e.g. "chambers of xeric 2 players") -
		// those are synced with proper Room/Overall labels by the Adventure
		// Log parser instead, so sending the raw version here would just
		// create a duplicate, differently-named row for the same record.
		Map<String, Double> pbs = new HashMap<>();
		long hash = client.getAccountHash();
		for (Map.Entry<String, Double> entry : raw.entrySet())
		{
			String key = entry.getKey();
			// A leaked Doom delve time stays in RuneLite's config until the next
			// real kill of that boss, so filter it here as well as live.
			if (!shouldSyncRawPersonalBest(key))
			{
				continue;
			}
			if (delveChatCapture.isLikelyDelveLeak(hash, key, entry.getValue()))
			{
				skippedPbs.add(canonicalBossKey(key), entry.getValue(), "delve_leak");
			}
			else if (delveChatCapture.isKnownPhaseLeak(hash, entry.getValue()))
			{
				skippedPbs.add(canonicalBossKey(key), entry.getValue(), "phase_leak");
			}
			else
			{
				pbs.put(canonicalBossKey(key), entry.getValue());
			}
		}

		String unsyncedNote = buildUnsyncedDuplicatesNote(raw);
		// Persisted scoreboard captures are per-RS-profile, included in manual/login bulk sync.
		for (String key : configManager.getRSProfileConfigurationKeys(TFA_CACHE_GROUP, profileKey, ""))
		{
			Double seconds = configManager.getRSProfileConfiguration(TFA_CACHE_GROUP, key, double.class);
			if (TrackedBosses.isTracked(key) && seconds != null && seconds > 0 && Double.isFinite(seconds)) pbs.put(key, seconds);
		}

		Map<SyncChecklist.Source, Map<String, Double>> captured = checklistScopeActive == null ? Map.of()
			: new LinkedHashMap<>(checklistCaptures.getOrDefault(checklistScopeActive, Map.of()));
		for (Map<String, Double> values : captured.values()) pbs.putAll(values);
		if (pbs.isEmpty())
		{
			setStatus(unsyncedNote != null ? "No personal bests found yet. " + unsyncedNote : "No personal bests found yet - open your Adventure Log or a scoreboard.");
			return;
		}
		SyncChecklistTracker.Ticket ticket = captured.isEmpty() ? null : checklistTracker.capture(checklistScopeActive, captured);
		if (ticket != null) refreshChecklist(ticket.scope);
		syncPbs(pbs, unsyncedNote, force, "Syncing " + pbs.size() + " PB(s)...", ticket);
	}

	/**
	 * Jad/Zuk/Colosseum/Hueycoatl are deliberately excluded from live and bulk
	 * sync (see looksLikeRaidVariant) so the Adventure Log parser can supply
	 * them with a properly-labelled name instead. But that parser only runs
	 * when the player manually opens the in-game Adventure Log Counters page
	 * - if they never do, those records would otherwise just never sync.
	 * Returns a status note listing any such records that are sitting unsynced
	 * right now, or null if there's nothing to flag.
	 */
	private String buildUnsyncedDuplicatesNote(Map<String, Double> raw)
	{
		List<String> unsynced = new ArrayList<>();
		for (Map.Entry<String, String> entry : KNOWN_DUPLICATE_RAW_KEYS.entrySet())
		{
			String heading = entry.getValue();
			if (raw.containsKey(entry.getKey()) && !syncedAdventureLogHeadings.contains(heading.toLowerCase()))
			{
				unsynced.add(heading);
			}
		}

		if (unsynced.isEmpty())
		{
			return null;
		}

		return "Not synced yet: " + String.join(", ", unsynced) + " - open Adventure Log > Counters once to sync.";
	}

	/**
	 * Diagnostic dump of every raw personalbest.* value RuneLite has cached,
	 * independent of whether our own sync logic would forward it - lets a
	 * player prove what RuneLite actually has locally without relying on
	 * per-boss !pb chat commands. Copies the report to the clipboard rather
	 * than syncing anything.
	 */
	private void dumpRawPersonalBests()
	{
		String profileKey = configManager.getRSProfileKey();
		if (profileKey == null)
		{
			setStatus("Not logged in yet - log in, then try again.");
			return;
		}

		List<String> bossKeys = configManager.getRSProfileConfigurationKeys(CONFIG_GROUP, profileKey, "");

		Map<String, Double> raw = new HashMap<>();
		for (String boss : bossKeys)
		{
			Double seconds = configManager.getRSProfileConfiguration(CONFIG_GROUP, boss, double.class);
			if (seconds != null)
			{
				raw.put(boss, seconds);
			}
		}

		String report = buildRawPbReport(raw);
		Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(report), null);
		setStatus("Copied " + raw.size() + " raw PB value(s) to clipboard.");
	}

	/**
	 * Opens the current account's PB tracker profile page in the system
	 * browser - mirrors Wise Old Man's "open my profile" feature.
	 */
	static boolean isAnotherPlayersAdventureLog(String ownerName, String localPlayerName)
	{
		return ownerName != null && localPlayerName != null && !ownerName.equalsIgnoreCase(Text.sanitize(localPlayerName));
	}

	private void openProfile()
	{
		if (client.getLocalPlayer() == null || client.getLocalPlayer().getName() == null)
		{
			setStatus("Not logged in yet - log in, then try again.");
			return;
		}

		String url = buildProfileUrl(Text.sanitize(client.getLocalPlayer().getName()));
		LinkBrowser.browse(url);
	}

	/**
	 * Pure formatting of a raw personalbest.* map into a diagnostic report,
	 * annotating each entry with whether shouldSyncRawPersonalBest() would
	 * forward it as-is or is gating it (and why) - kept static and free of
	 * ConfigManager/AWT so it's directly unit-testable.
	 */
	static String buildRawPbReport(Map<String, Double> raw)
	{
		Map<String, Double> sorted = new TreeMap<>(raw);
		StringBuilder report = new StringBuilder();
		for (Map.Entry<String, Double> entry : sorted.entrySet())
		{
			String key = entry.getKey();
			report.append("personalbest.").append(key).append(" = ").append(entry.getValue()).append(" -> ");

			if (shouldSyncRawPersonalBest(key))
			{
				report.append("synced as \"").append(canonicalBossKey(key)).append('"');
			}
			else
			{
				String heading = KNOWN_DUPLICATE_RAW_KEYS.get(key.toLowerCase());
				if (heading != null)
				{
					report.append("SKIPPED (gated, waiting on Adventure Log Counters -> \"").append(heading).append("\")");
				}
				else
				{
					report.append("SKIPPED (raid/team-size variant, waiting on Adventure Log Counters)");
				}
			}

			report.append('\n');
		}

		return report.toString();
	}

	/**
	 * Pure URL-building for the "open my profile" action - kept static and
	 * side-effect-free (no Client, no LinkBrowser) so it's directly
	 * unit-testable, same pattern as buildRawPbReport.
	 */
	static String buildProfileUrl(String playerName)
	{
		// URLEncoder implements HTML form encoding (encodes a space as "+"),
		// but the frontend decodes the path segment with JavaScript's
		// decodeURIComponent, which does NOT treat "+" as a space - only
		// %-escapes are decoded. Replacing "+" with "%20" after encoding
		// matches what JavaScript's encodeURIComponent produces for a space,
		// so the two sides agree.
		String encoded = URLEncoder.encode(playerName, StandardCharsets.UTF_8).replace("+", "%20");
		return PROFILE_SITE_URL + "/player/" + encoded;
	}

	private void syncPbs(Map<String, Double> pbs)
	{
		syncPbs(pbs, null, false, null);
	}

	private void refreshChecklist(String scope)
	{
		if (scope == null || checklistTracker == null || sidePanel == null) return;
		javax.swing.SwingUtilities.invokeLater(() ->
		{
			if (scope.equals(checklistScopeActive) && sidePanel != null)
			{
				sidePanel.setRequirements(checklistRequirements, checklistConstruction, checklistAccountReady);
				sidePanel.setPreciseTiming(preciseTimingEnabled);
				sidePanel.setTfaProgress(tfaProgress.snapshot(scope));
				// Read the newest state on the EDT so an older queued update
				// cannot replace a newer green confirmation with stale pending UI.
				sidePanel.setSyncChecklist(checklistTracker.entries(scope), true);
			}
		});
	}

	private void updateTfaProgress(String scope)
	{
		if (!scope.equals(checklistScopeActive)) return;
		TfaSyncProgress.Snapshot next = tfaProgress.snapshot(scope);
		TfaSyncProgress.Snapshot old = tfaProgressSnapshot;
		boolean changed = old == null;
		if (old != null) for (int index = 0; index < next.sections.size(); index++)
		{
			TfaSyncProgress.Section a = old.sections.get(index), b = next.sections.get(index);
			if (a.readSizes != b.readSizes || a.verifiedSizes != b.verifiedSizes || a.noRecords() != b.noRecords()) changed = true;
		}
		if (changed)
		{
			tfaProgressSnapshot = next;
			refreshChecklist(scope);
		}
	}

	private void checkPreciseTiming()
	{
		if (checklistRequirementWarmup > 0 || client.getGameState() != GameState.LOGGED_IN
			|| checklistScopeActive == null || configManager.getRSProfileKey() == null) return;
		// Observe only. The player, not the plugin, enables their game setting.
		int setting = client.getVarbitValue(PreciseTimingReminder.VARBIT);
		Boolean enabled = setting == 0 ? Boolean.FALSE : setting == 1 ? Boolean.TRUE : null;
		if (!java.util.Objects.equals(preciseTimingEnabled, enabled))
		{
			preciseTimingEnabled = enabled;
			refreshChecklist(checklistScopeActive);
		}
		if (preciseTimingReminder.shouldWarn(checklistScopeActive, enabled))
		{
			String message = new ChatMessageBuilder().append(PbTrackerTheme.GOLD_LIGHT, PreciseTimingReminder.CHAT).build();
			client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", message, "");
		}
	}

	private void checkAccountRequirements()
	{
		if (checklistRequirementWarmup > 0 || client.getGameState() != GameState.LOGGED_IN || checklistScopeActive == null) return;
		int construction = client.getRealSkillLevel(Skill.CONSTRUCTION);
		if (construction <= 0) return;
		boolean specialWorld = client.getWorldType().stream().anyMatch(type -> type == WorldType.SEASONAL
			|| type == WorldType.DEADMAN || type == WorldType.BETA_WORLD || type == WorldType.TOURNAMENT_WORLD);
		Map<Quest, QuestState> quests = new java.util.EnumMap<>(Quest.class);
		if (!specialWorld)
		{
			for (Quest quest : List.of(Quest.PRIEST_IN_PERIL, Quest.BENEATH_CURSED_SANDS,
				Quest.WHILE_GUTHIX_SLEEPS, Quest.THE_FINAL_DAWN, Quest.DESERT_TREASURE_II__THE_FALLEN_EMPIRE))
			{
				try { quests.put(quest, quest.getState(client)); }
				catch (RuntimeException ex) { log.debug("Quest requirement not available yet: {}", quest); }
			}
		}
		Map<SyncChecklist.Source, SyncRequirements.Status> requirements = SyncRequirements.evaluate(construction, quests, specialWorld);
		if (!requirements.equals(checklistRequirements) || construction != checklistConstruction || !checklistAccountReady)
		{
			checklistRequirements = requirements;
			checklistConstruction = construction;
			checklistAccountReady = true;
			refreshChecklist(checklistScopeActive);
		}
	}

	private void noteEmptyChecklistSource(SyncChecklist.Source source)
	{
		String scope = checklistScopeActive;
		if (scope == null || checklistTracker == null) return;
		checklistTracker.noRecords(scope, source);
		Map<SyncChecklist.Source, Map<String, Double>> captures = checklistCaptures.get(scope);
		if (captures != null) captures.remove(source);
		refreshChecklist(scope);
	}

	private void noteUnreadChecklistSource(SyncChecklist.Source source, String message)
	{
		String scope = checklistScopeActive;
		if (scope == null || checklistTracker == null) return;
		checklistTracker.unread(scope, source, message);
		Map<SyncChecklist.Source, Map<String, Double>> captures = checklistCaptures.get(scope);
		if (captures != null) captures.remove(source);
		refreshChecklist(scope);
	}

	private void syncCapturedSource(SyncChecklist.Source source, Map<String, Double> pbs)
	{
		String scope = checklistScopeActive;
		if (scope == null || checklistTracker == null || client.getGameState() != GameState.LOGGED_IN) return;
		Map<SyncChecklist.Source, Map<String, Double>> records = SyncChecklistTracker.sourcesFor(source, pbs);
		if (records.isEmpty() || records.values().stream().allMatch(Map::isEmpty)) { noteEmptyChecklistSource(source); return; }
		Map<SyncChecklist.Source, Map<String, Double>> captures = checklistCaptures.computeIfAbsent(scope, key -> new java.util.concurrent.ConcurrentHashMap<>());
		if (source == SyncChecklist.Source.ADVENTURE_LOG)
		{
			for (SyncChecklist.Source raid : List.of(SyncChecklist.Source.COX, SyncChecklist.Source.TOB, SyncChecklist.Source.TOA))
			{
				captures.remove(raid);
			}
		}
		Map<String, Double> priorTfa = source == SyncChecklist.Source.TFA
			? new LinkedHashMap<>(captures.getOrDefault(SyncChecklist.Source.TFA, Map.of())) : Map.of();
		captures.putAll(records);
		if (source == SyncChecklist.Source.TFA)
		{
			// Retain prior manually visited sections for an auto-off/manual bulk sync.
			Map<String, Double> cumulative = new LinkedHashMap<>();
			// Earlier sections are in the progress observation, not inferred from chat.
			cumulative.putAll(priorTfa);
			cumulative.putAll(pbs);
			captures.put(SyncChecklist.Source.TFA, cumulative);
		}
		SyncChecklistTracker.Ticket ticket = checklistTracker.capture(scope, records);
		if (ticket == null) return;
		refreshChecklist(scope);
		if (!config.autoSync())
		{
			checklistFailed(ticket, "Records read - use Sync all PBs now.");
			return;
		}
		submitChecklistTicket(ticket);
	}

	private void syncChecklistCaptures()
	{
		String scope = checklistScopeActive;
		Map<SyncChecklist.Source, Map<String, Double>> captured = scope == null ? Map.of()
			: new LinkedHashMap<>(checklistCaptures.getOrDefault(scope, Map.of()));
		if (captured.isEmpty()) { setStatus("Open your Adventure Log or a scoreboard first. Cached login uploads are off in this local walkthrough."); return; }
		SyncChecklistTracker.Ticket ticket = checklistTracker.capture(scope, captured);
		if (ticket != null) { refreshChecklist(scope); submitChecklistTicket(ticket); }
	}

	private void submitChecklistTicket(SyncChecklistTracker.Ticket ticket)
	{
		Map<String, Double> payload = new LinkedHashMap<>();
		for (Map<String, Double> values : ticket.records.values()) payload.putAll(values);
		// Opening a source is an explicit refresh, even if its PB is unchanged.
		syncPbs(payload, null, true, "Syncing records read from the open source...", ticket);
	}

	private void checklistFailed(SyncChecklistTracker.Ticket ticket, String message)
	{
		if (ticket == null) return;
		checklistTracker.fail(ticket, message);
		refreshChecklist(ticket.scope);
	}

	private void verifyChecklistSync(SyncChecklistTracker.Ticket ticket, SyncClient.SyncResponseDto outcome, String capturedBackend)
	{
		if (ticket == null) return;
		final SyncChecklistTracker tracker = checklistTracker;
		final long generation = tracker.generation();
		if (!Boolean.TRUE.equals(outcome.ok) || outcome.playerId == null || outcome.playerId <= 0
			|| outcome.received == null || outcome.received <= 0)
		{
			checklistFailed(ticket, "Server confirmation missing - reopen the source to retry.");
			return;
		}
		executor.execute(() ->
		{
			SyncClient.PlayerLookupResult lookup = syncClient.lookupPlayerById(outcome.playerId, capturedBackend);
			if (lookup.kind != SyncClient.LookupKind.FOUND || lookup.player == null
				|| !outcome.playerId.equals(lookup.player.id) || lookup.player.pbs == null)
			{
				checklistFailed(ticket, "Could not verify saved records - reopen the source to retry.");
				return;
			}
			Map<SyncChecklist.Source, Integer> confirmed;
			synchronized (tracker)
			{
				if (tracker != checklistTracker || generation != tracker.generation()
					|| !ticket.scope.equals(checklistScopeActive)) return;
				confirmed = tracker.confirm(ticket, lookup.player.pbs, System.currentTimeMillis());
				if (ticket.records.containsKey(SyncChecklist.Source.TFA)) tfaProgress.confirm(ticket.scope, lookup.player.pbs);
			}
			updateTfaProgress(ticket.scope);
			refreshChecklist(ticket.scope);
			if (ticket.scope.equals(checklistScopeActive)) refreshBossList();
			String message = SyncChecklistFeedback.success(confirmed, Boolean.getBoolean("pbtracker.localTest"), tfaProgress.snapshot(ticket.scope));
			if (message != null) clientThread.invokeLater(() ->
			{
				synchronized (tracker)
				{
				// Drop late feedback after logout, account switch or endpoint change.
				if (tracker == checklistTracker && generation == tracker.generation()
					&& client.getGameState() == GameState.LOGGED_IN && ticket.scope.equals(checklistScopeActive)
					&& ticket.scope.equals(checklistScope(String.valueOf(client.getAccountHash()))))
				{
					String text = new ChatMessageBuilder().append(new Color(100, 220, 130), message).build();
					client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", text, "");
				}
				}
			});
		});
	}

	private void syncPbs(Map<String, Double> pbs, String statusNote, boolean force, String startedStatus)
	{
		syncPbs(pbs, statusNote, force, startedStatus, null);
	}

	private void syncPbs(Map<String, Double> pbs, String statusNote, boolean force, String startedStatus, SyncChecklistTracker.Ticket checklistTicket)
	{
		Map<String, Double> reasonable = new HashMap<>();
		for (Map.Entry<String, Double> entry : pbs.entrySet())
		{
			if (TrackedBosses.isReasonableTime(entry.getKey(), entry.getValue()))
			{
				reasonable.put(entry.getKey(), entry.getValue());
			}
			else
			{
				log.debug("Skipping impossible {} PB {}s", entry.getKey(), entry.getValue());
				skippedPbs.add(entry.getKey(), entry.getValue(), "below_floor");
			}
		}
		pbs = reasonable;
		if (client.getLocalPlayer() == null || client.getLocalPlayer().getName() == null)
		{
			checklistFailed(checklistTicket, "Not logged in - reopen the source after login.");
			return;
		}

		// Player.getName() keeps chat icon tags (e.g. <img=2>); the site stores the plain RSN.
		String name = Text.sanitize(client.getLocalPlayer().getName());
		String hash = accountHash != null ? accountHash : String.valueOf(client.getAccountHash());
		String capturedBackend = syncClient.apiBaseUrl();
		if (checklistTicket != null && (!hash.equals(String.valueOf(client.getAccountHash()))
			|| !checklistTicket.scope.equals(checklistScope(hash, capturedBackend))
			|| !checklistTicket.scope.equals(checklistScopeActive)))
		{
			checklistFailed(checklistTicket, "Account or server changed - reopen this source to sync it.");
			return;
		}
		if (pbs.isEmpty())
		{
			sendSkippedOnly(hash, name);
			checklistFailed(checklistTicket, "No valid PBs after sync guards - reopen the source.");
			return;
		}
		String suffix = statusNote != null ? " " + statusNote : "";
		String fingerprint = usesAutomaticSyncGuards(force) ? buildSyncFingerprint(hash, pbs) : null;
		// Always computed (even when force=true) so the successful-response
		// callback below has a single, unconditional value to record - no
		// ternary needed there, and the extra SHA-256 over a short string is
		// negligible on the manual-sync path.
		String persistedFingerprint = SyncFingerprint.compute(hash, name, pbs);

		if (fingerprint != null && !automaticSyncDeduplicator.tryStart(fingerprint, System.currentTimeMillis()))
		{
			checklistFailed(checklistTicket, "Sync already pending - reopen this source to retry.");
			log.debug("Suppressing duplicate automatic PB sync for {} PB(s)", pbs.size());
			return;
		}
		if (fingerprint != null)
		{
			InstallRecoveryCircuitBreaker.AttemptDecision decision =
				installRecoveryCircuitBreaker.beginAutomaticAttempt(hash, System.currentTimeMillis());
			if (!decision.allowed)
			{
				checklistFailed(checklistTicket, "Sync delayed by install recovery - reopen this source later.");
				// The deduplicator claimed this payload before the recovery gate
				// was checked. Release it as unsuccessful so a later permitted
				// recovery probe is never mistaken for an in-flight/successful send.
				automaticSyncDeduplicator.finish(fingerprint, false, System.currentTimeMillis());
				setStatusIfCurrent(hash, formatInstallRecoveryStatus(decision.response));
				Long retryDelayMillis = installRecoveryCircuitBreaker.millisUntilAutomaticRetry(
					hash, System.currentTimeMillis());
				if (retryDelayMillis != null)
				{
					recoveryRetryCoordinator.ensureScheduled(hash, retryDelayMillis);
				}
				return;
			}
		}
		if (persistentSyncCoordinator.shouldSkip(force, hash, persistedFingerprint))
		{
			checklistFailed(checklistTicket, "Unchanged cached sync - reopen the source for a fresh confirmation.");
			log.debug("Skipping automatic PB sync for {} PB(s): unchanged since last successful sync", pbs.size());
			if (fingerprint != null)
			{
				automaticSyncDeduplicator.finish(fingerprint, false, System.currentTimeMillis());
				installRecoveryCircuitBreaker.completeUnsuccessfulAutomaticAttempt(hash, System.currentTimeMillis());
				scheduleRecoveryRetry(hash);
			}
			setStatusIfCurrent(hash, "No PB changes since last successful sync" + suffix);
			sendSkippedOnly(hash, name);
			return;
		}
		if (startedStatus != null)
		{
			setStatusIfCurrent(hash, startedStatus);
		}

		try
		{
			syncClient.syncAt(capturedBackend, hash, name, pbs, skippedPbs.drain(), installSecret, new Callback()
			{
				@Override
				public void onFailure(Call call, IOException e)
				{
					checklistFailed(checklistTicket, "Sync failed - reopen the source to retry.");
					persistentSyncCoordinator.complete(
						false, hash, accountHash, persistedFingerprint, null);
					if (fingerprint != null)
					{
						automaticSyncDeduplicator.finish(fingerprint, false, System.currentTimeMillis());
						installRecoveryCircuitBreaker.completeUnsuccessfulAutomaticAttempt(hash, System.currentTimeMillis());
						scheduleRecoveryRetry(hash);
					}
					log.warn("PB sync failed", e);
					setStatusIfCurrent(hash, "Sync failed: " + e.getMessage());
				}

				@Override
				public void onResponse(Call call, Response response)
				{
					boolean successful = response.isSuccessful();
					try
					{
						if (successful)
						{
							installRecoveryCircuitBreaker.recordSuccess(hash);
							recoveryRetryCoordinator.clear(hash);
							setStatusIfCurrent(hash, "Last updated: " + TIMESTAMP_FORMAT.format(LocalDateTime.now()) + suffix);
							SyncClient.SyncResponseDto outcome = syncClient.parseSyncResponse(response);
							verifyChecklistSync(checklistTicket, outcome, capturedBackend);
							if (persistentSyncCoordinator.complete(
								true, hash, accountHash, persistedFingerprint, outcome))
							{
								if (sidePanel != null)
								{
									loadLocalPlayerPanelWhenReady(0, hash);
								}
							}
						}
						else if (response.code() == 409)
						{
							checklistFailed(checklistTicket, "Install recovery required - check plugin sync status.");
							persistentSyncCoordinator.complete(
								false, hash, accountHash, persistedFingerprint, null);
							// A credential mismatch starts or advances install recovery.
							// Discard the previously successful payload marker so the one
							// automatic probe permitted after the server backoff cannot be
							// suppressed by the persisted unchanged-payload gate.
							persistentSyncCoordinator.invalidateFingerprint(hash);
							SyncClient.SyncErrorResponse syncError = syncClient.parseSyncErrorResponse(response);
							installRecoveryCircuitBreaker.recordMismatch(hash, syncError, System.currentTimeMillis());
							setStatusIfCurrent(hash, formatInstallRecoveryStatus(syncError));
							scheduleRecoveryRetry(hash);
						}
						else
						{
							checklistFailed(checklistTicket, "Server error " + response.code() + " - reopen the source to retry.");
							persistentSyncCoordinator.complete(
								false, hash, accountHash, persistedFingerprint, null);
							if (fingerprint != null)
							{
								installRecoveryCircuitBreaker.completeUnsuccessfulAutomaticAttempt(hash, System.currentTimeMillis());
								scheduleRecoveryRetry(hash);
							}
							setStatusIfCurrent(hash, "Server responded with error " + response.code());
						}
					}
					finally
					{
						if (fingerprint != null)
						{
							automaticSyncDeduplicator.finish(fingerprint, successful, System.currentTimeMillis());
						}
						response.close();
					}
				}
			});
		}
		catch (RuntimeException ex)
		{
			checklistFailed(checklistTicket, "Sync could not start - reopen the source to retry.");
			persistentSyncCoordinator.complete(
				false, hash, accountHash, persistedFingerprint, null);
			if (fingerprint != null)
			{
				automaticSyncDeduplicator.finish(fingerprint, false, System.currentTimeMillis());
				installRecoveryCircuitBreaker.completeUnsuccessfulAutomaticAttempt(hash, System.currentTimeMillis());
				scheduleRecoveryRetry(hash);
			}
			throw ex;
		}
	}

	/**
	 * Reports pending skipped PBs on their own when no PB sync is going out.
	 * Best-effort diagnostics: never while install recovery is blocking syncs,
	 * no status text, and failures are dropped.
	 */
	private void sendSkippedOnly(String hash, String name)
	{
		if (skippedPbs.isEmpty() || !config.autoSync() || !installRecoveryCircuitBreaker.isClear(hash))
		{
			return;
		}
		syncClient.sync(hash, name, Map.of(), skippedPbs.drain(), installSecret, new Callback()
		{
			@Override
			public void onFailure(Call call, IOException e)
			{
				log.debug("Skipped-PB report failed", e);
			}

			@Override
			public void onResponse(Call call, Response response)
			{
				response.close();
			}
		});
	}

	static boolean usesAutomaticSyncGuards(boolean force)
	{
		return !force;
	}

	private void setStatusIfCurrent(String capturedAccountHash, String text)
	{
		if (shouldApplyAccountScopedUpdate(
			capturedAccountHash,
			accountHash,
			String.valueOf(client.getAccountHash()),
			client.getGameState() == GameState.LOGGED_IN))
		{
			setStatus(text);
		}
	}

	static boolean shouldApplyAccountScopedUpdate(
		String capturedAccountHash,
		String trackedAccountHash,
		String clientAccountHash,
		boolean loggedIn)
	{
		return loggedIn
			&& capturedAccountHash != null
			&& capturedAccountHash.equals(trackedAccountHash)
			&& capturedAccountHash.equals(clientAccountHash);
	}

	static String formatInstallRecoveryStatus(SyncClient.SyncErrorResponse response)
	{
		if ("RECOVERY_REJECTED".equals(response.code))
		{
			return "This RuneLite installation was not approved. Sync will check again periodically.";
		}

		switch (response.code)
		{
			case "RECOVERY_CONTESTED":
			case "RECOVERY_INVALIDATION_FAILED":
				return "This RuneLite installation is awaiting review. Sync will resume automatically when resolved.";
			default:
				return "Verifying this RuneLite installation. Sync will resume automatically.";
		}
	}

	/**
	 * Replayed syncs and malformed responses cannot establish a new profile
	 * state. A valid non-replayed zero-update response is still passed to the
	 * coordinator, which only refreshes it when the prior lookup showed that
	 * profile metadata may have been stale.
	 */
	static boolean isNonDeduplicatedSuccessfulSyncOutcome(SyncClient.SyncResponseDto outcome)
	{
		return outcome != null
			&& (outcome.updated != null || outcome.metadataChanged != null)
			&& !Boolean.TRUE.equals(outcome.deduplicated);
	}

	/** Returns true only when the response itself reports a profile-affecting change. */
	static boolean shouldRefreshLocalProfileAfterSync(SyncClient.SyncResponseDto outcome)
	{
		return isNonDeduplicatedSuccessfulSyncOutcome(outcome)
			&& (outcome.updated != null && outcome.updated > 0
				|| Boolean.TRUE.equals(outcome.metadataChanged));
	}

	/**
	 * Builds an order-independent identity for an exact account/PB payload.
	 * Key lengths and the raw IEEE-754 value bits make each component
	 * unambiguous without putting a secret or display name into the key.
	 */
	static String buildSyncFingerprint(String accountHash, Map<String, Double> pbs)
	{
		StringBuilder fingerprint = new StringBuilder(accountHash == null ? "" : accountHash).append('|');
		for (Map.Entry<String, Double> entry : new TreeMap<>(pbs).entrySet())
		{
			String key = entry.getKey();
			fingerprint.append(key.length())
				.append(':')
				.append(key)
				.append('=')
				.append(Long.toHexString(Double.doubleToLongBits(entry.getValue())))
				.append(';');
		}
		return fingerprint.toString();
	}

	static final class LoginSyncSession
	{
		static final long ALREADY_SCHEDULED = -1;
		private String accountHash;
		private long sessionId;

		long markLoggedIn(String currentAccountHash)
		{
			if (currentAccountHash.equals(accountHash))
			{
				return ALREADY_SCHEDULED;
			}
			accountHash = currentAccountHash;
			return ++sessionId;
		}

		boolean isCurrent(String expectedAccountHash, long expectedSessionId)
		{
			return expectedSessionId == sessionId && expectedAccountHash.equals(accountHash);
		}

		void reset()
		{
			accountHash = null;
			sessionId++;
		}
	}

	static final class AutomaticSyncDeduplicator
	{
		private final long duplicateWindowMillis;
		private final Set<String> inFlight = new HashSet<>();
		private final Map<String, Long> recentlySuccessful = new HashMap<>();

		AutomaticSyncDeduplicator(long duplicateWindowMillis)
		{
			this.duplicateWindowMillis = duplicateWindowMillis;
		}

		synchronized boolean tryStart(String fingerprint, long nowMillis)
		{
			recentlySuccessful.entrySet().removeIf(
				entry -> nowMillis - entry.getValue() >= duplicateWindowMillis);
			if (inFlight.contains(fingerprint) || recentlySuccessful.containsKey(fingerprint))
			{
				return false;
			}
			inFlight.add(fingerprint);
			return true;
		}

		synchronized void finish(String fingerprint, boolean successful, long nowMillis)
		{
			inFlight.remove(fingerprint);
			if (successful)
			{
				recentlySuccessful.put(fingerprint, nowMillis);
			}
		}
	}
}
