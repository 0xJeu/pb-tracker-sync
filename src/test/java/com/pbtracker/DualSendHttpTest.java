package com.pbtracker;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpServer;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Player;
import net.runelite.client.config.ConfigManager;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.EventListener;
import okhttp3.OkHttpClient;
import okhttp3.Response;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class DualSendHttpTest
{
	private static final Gson GSON = new Gson();

	private static class Fake
	{
		final HttpServer server;
		final List<String> requests = new CopyOnWriteArrayList<>();
		final List<JsonObject> bodies = new CopyOnWriteArrayList<>();
		volatile int status = 200;

		Fake() throws IOException
		{
			server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			server.createContext("/", exchange -> {
				requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
				String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
				if (!body.isEmpty()) bodies.add(GSON.fromJson(body, JsonObject.class));
				byte[] reply = "{\"ok\":true,\"clan\":{\"status\":\"member\",\"code\":\"K7QM-2XRA\"}}".getBytes(StandardCharsets.UTF_8);
				exchange.sendResponseHeaders(status, reply.length);
				exchange.getResponseBody().write(reply);
				exchange.close();
			});
			server.start();
		}

		String base()
		{
			return "http://127.0.0.1:" + server.getAddress().getPort();
		}
	}

	private Fake ours;
	private Fake clan;
	private String previous;
	private String url;
	private String code = "";
	private final PbTrackerConfig config = new PbTrackerConfig()
	{
		public String clanServerUrl() { return url; }
		public String clanCode() { return code; }
	};
	private final List<String> started = new CopyOnWriteArrayList<>();
	private final OkHttpClient http = new OkHttpClient.Builder().eventListener(new EventListener()
	{
		@Override public void callStart(Call call) { started.add(call.request().url().toString()); }
	}).build();
	private final SyncClient client = new SyncClient(http, GSON, config);

	@Before
	public void start() throws IOException
	{
		ours = new Fake();
		clan = new Fake();
		url = clan.base() + "/api/webhook/pb";
		previous = System.setProperty("pbtracker.apiBaseUrl", ours.base());
	}

	@After
	public void stop()
	{
		try
		{
			ours.server.stop(0);
			clan.server.stop(0);
			http.dispatcher().executorService().shutdown();
			http.connectionPool().evictAll();
		}
		finally
		{
			if (previous == null) System.clearProperty("pbtracker.apiBaseUrl");
			else System.setProperty("pbtracker.apiBaseUrl", previous);
		}
	}

	private void awaitIdle() throws InterruptedException
	{
		CountDownLatch idle = new CountDownLatch(1);
		http.dispatcher().setIdleCallback(idle::countDown);
		if (http.dispatcher().runningCallsCount() > 0) assertTrue(idle.await(5, TimeUnit.SECONDS));
	}

	private void sync(List<SyncClient.SkippedPb> skipped) throws Exception
	{
		List<Integer> callbacks = new CopyOnWriteArrayList<>();
		client.syncAt(client.apiBaseUrl(), "123", "Maple", Map.of("Vorkath", 61.2), skipped,
			"test-key", client.clanChoice(), Map.of("tztok-jad", 123d), false, new Callback()
			{
				public void onFailure(Call call, IOException error) { callbacks.add(-1); }
				public void onResponse(Call call, Response response)
				{
					callbacks.add(response.code());
					response.close();
				}
			});
		awaitIdle();
		assertEquals(List.of(ours.status), callbacks);
	}

	private void checkCopies(int index, boolean skipped)
	{
		assertEquals("POST /api/sync", ours.requests.get(index));
		assertEquals("POST /api/webhook/pb/api/sync", clan.requests.get(index));
		JsonObject primary = ours.bodies.get(index);
		JsonObject copy = clan.bodies.get(index);
		List<String> keys = new ArrayList<>(List.of("accountHash", "displayName", "pbs", "installSecret"));
		if (skipped) keys.add("skipped");
		assertEquals(keys, new ArrayList<>(copy.keySet()));
		for (String key : keys) assertEquals(primary.get(key), copy.get(key));
		assertEquals("test-key", copy.get("installSecret").getAsString());
		String field = code.isEmpty() ? "legacyClanUrl" : "clanCode";
		keys.addAll(List.of("rawPbs", "preciseTiming", field));
		assertEquals(new HashSet<>(keys), primary.keySet());
		assertEquals(code.isEmpty() ? url : code, primary.get(field).getAsString());
		assertEquals(GSON.toJsonTree(Map.of("tztok-jad", 123d)), primary.get("rawPbs"));
		assertFalse(primary.get("preciseTiming").getAsBoolean());
	}

	@Test
	public void memberResponseDoesNotChangeNextSync() throws Exception
	{
		sync(List.of());
		assertEquals(1, ours.requests.size());
		assertEquals(1, clan.requests.size());
		checkCopies(0, false);
		sync(List.of(new SyncClient.SkippedPb("Yama", 5d, "phase_leak")));
		checkCopies(1, true);
		assertEquals("", config.clanCode());
	}

	@Test
	public void clanConflictIsIsolated() throws Exception
	{
		code = "K7QM-2XRA";
		clan.status = 409;
		sync(List.of());
		checkCopies(0, false);
	}

	@Test
	public void primaryConflictReachesCaller() throws Exception
	{
		ours.status = 409;
		sync(List.of());
		checkCopies(0, false);
	}

	@Test
	public void closedClanPortIsIsolated() throws Exception
	{
		clan.server.stop(0);
		sync(List.of());
		assertEquals(2, started.size());
		assertTrue(started.contains(url + "/api/sync"));
	}

	@Test
	public void blankServerOnlyCallsPrimary() throws Exception
	{
		url = "";
		sync(List.of());
		assertEquals(List.of(ours.base() + "/api/sync"), started);
		assertTrue(clan.requests.isEmpty());
	}

	@Test
	public void lookupsOnlyCallPrimary()
	{
		client.lookupPlayer("Maple");
		client.lookupPlayerById(7);
		client.getBosses();
		client.getLeaderboard("Vorkath", 10, null);
		assertEquals(List.of("GET /api/players/Maple", "GET /api/players/by-id/7", "GET /api/bosses",
			"GET /api/leaderboard/Vorkath"), ours.requests);
		assertTrue(clan.requests.isEmpty());
	}

	private static Field field(String name) throws Exception
	{
		Field field = PbTrackerPlugin.class.getDeclaredField(name);
		field.setAccessible(true);
		return field;
	}

	private PbTrackerPlugin loggedInPlugin() throws Exception
	{
		PbTrackerPlugin plugin = new PbTrackerPlugin();
		ClassLoader loader = getClass().getClassLoader();
		Player player = (Player) Proxy.newProxyInstance(loader, new Class<?>[]{Player.class},
			(proxy, method, args) -> "Maple");
		field("client").set(plugin, Proxy.newProxyInstance(loader, new Class<?>[]{Client.class},
			(proxy, method, args) -> {
				switch (method.getName())
				{
					case "getLocalPlayer": return player;
					case "getAccountHash": return 123L;
					case "getGameState": return GameState.LOGGED_IN;
					default: throw new AssertionError(method);
				}
			}));
		field("syncClient").set(plugin, client);
		field("installSecret").set(plugin, "test-key");
		field("recoveryRetryCoordinator").set(plugin, new InstallRecoveryRetryCoordinator(
			System::currentTimeMillis, (task, delay) -> () -> {},
			new PersistedRecoveryRetryStore(new ClanSettingsTest.Store()), hash -> {}, (hash, delay) -> delay));
		return plugin;
	}

	private void syncAutomatically(PbTrackerPlugin plugin) throws Exception
	{
		Method sync = PbTrackerPlugin.class.getDeclaredMethod("syncPbs", Map.class);
		sync.setAccessible(true);
		sync.invoke(plugin, Map.of("Vorkath", 61.2));
		awaitIdle();
	}

	private void syncNewSession(ClanSettingsTest.Store store) throws Exception
	{
		// Only the persisted fingerprint survives a restart, bypassing the in-memory cooldown.
		PbTrackerPlugin plugin = loggedInPlugin();
		field("persistentSyncCoordinator").set(plugin, new PersistentSyncCoordinator(
			new PersistedFingerprintStore(store), new LocalProfileLoadCoordinator()));

		// No RS profile. Suppress ConfigManager's scheduled background work.
		Constructor<?> constructor = ConfigManager.class.getDeclaredConstructors()[0];
		constructor.setAccessible(true);
		ScheduledExecutorService executor = (ScheduledExecutorService) Proxy.newProxyInstance(
			getClass().getClassLoader(), new Class<?>[]{ScheduledExecutorService.class},
			(proxy, method, args) -> null);
		field("configManager").set(plugin, constructor.newInstance(null, executor, null, null, GSON, null, null, null));
		syncAutomatically(plugin);
	}

	@Test
	public void changingClanCodeResendsUnchangedPbsAcrossSessions() throws Exception
	{
		ClanSettingsTest.Store store = new ClanSettingsTest.Store();
		String key = PersistedFingerprintStore.configKeyFor("123");
		code = "K7QM-2XRA";
		syncNewSession(store);
		String first = store.get(key);
		assertNotNull(first);
		syncNewSession(store);
		assertEquals(1, ours.requests.size());

		code = "ABCD-2345";
		syncNewSession(store);
		assertEquals(List.of("POST /api/sync", "POST /api/sync"), ours.requests);
		assertEquals(code, ours.bodies.get(1).get("clanCode").getAsString());
		assertNotNull(store.get(key));
		assertNotEquals(first, store.get(key));
	}

	@Test
	public void recoveryHoldSendsOnlyClanAndKeepsDiagnostics() throws Exception
	{
		PbTrackerPlugin plugin = loggedInPlugin();
		InstallRecoveryCircuitBreaker breaker = (InstallRecoveryCircuitBreaker) field("installRecoveryCircuitBreaker").get(plugin);
		breaker.recordMismatch("123", SyncClient.parseSyncErrorBody(GSON,
			"{\"code\":\"INSTALL_SECRET_MISMATCH\"}"), System.currentTimeMillis());
		SkippedPbQueue queue = (SkippedPbQueue) field("skippedPbs").get(plugin);
		queue.add("Yama", 5d, "phase_leak");
		syncAutomatically(plugin);
		assertEquals(List.of(url + "/api/sync"), started);
		assertTrue(ours.requests.isEmpty());
		assertEquals(List.of("POST /api/webhook/pb/api/sync"), clan.requests);
		assertFalse(clan.bodies.get(0).has("skipped"));
		assertEquals(1, queue.drain().size());
	}
}
