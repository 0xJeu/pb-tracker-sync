package com.pbtracker;

import com.google.gson.Gson;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.Response;
import org.junit.Test;
import static org.junit.Assert.*;

/** Disposable loopback HTTP only. Does not connect to the preview or production API. */
public class SyncChecklistHttpTest
{
	@Test public void savedSourceTurnsSuccessfulOnlyAfterReadBack() throws Exception { roundTrip(true); }
	@Test public void successfulHttpWithDroppedRecordsDoesNotCompleteSource() throws Exception { roundTrip(false); }

	private void roundTrip(boolean storeRecords) throws Exception
	{
		Gson gson = new Gson();
		Map<String, Double> saved = new java.util.concurrent.ConcurrentHashMap<>();
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/api/sync", exchange -> {
			java.io.Reader reader = new java.io.InputStreamReader(exchange.getRequestBody(), StandardCharsets.UTF_8);
			com.google.gson.JsonObject input = gson.fromJson(reader, com.google.gson.JsonObject.class);
			if (storeRecords) input.getAsJsonObject("pbs").entrySet().forEach(e -> saved.put(e.getKey().toLowerCase(java.util.Locale.ROOT), e.getValue().getAsDouble()));
			byte[] body = gson.toJson(Map.of("ok", true, "playerId", 7, "received", input.getAsJsonObject("pbs").size(), "updated", saved.size())).getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(200, body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
		server.createContext("/api/players/by-id/7", exchange -> {
			List<Map<String, Object>> pbs = new ArrayList<>();
			saved.forEach((key, seconds) -> pbs.add(Map.of("boss", key, "timeSeconds", seconds)));
			byte[] body = gson.toJson(Map.of("id", 7, "displayName", "Disposable Test", "pbs", pbs)).getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(200, body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
		server.start();
		String previous = System.getProperty("pbtracker.localTest");
		System.clearProperty("pbtracker.localTest");
		OkHttpClient http = new OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build();
		try
		{
			String base = "http://127.0.0.1:" + server.getAddress().getPort();
			// A settings change must not redirect the captured POST or GET.
			SyncClient client = new SyncClient(http, gson, new PbTrackerConfig() { public String apiBaseUrl() { return "http://127.0.0.1:1"; } });
			Map<String, String> storage = new HashMap<>();
			SyncChecklistTracker tracker = new SyncChecklistTracker(new PersistedFingerprintStore.ConfigStore() {
				public String get(String key) { return storage.get(key); }
				public void set(String key, String value) { storage.put(key, value); }
				public void unset(String key) { storage.remove(key); }
			});
			String key = "Fractured Archive - Ocellus - Fastest Overall (8 players)";
			Map<String, Double> payload = Map.of(key, 300.6);
			TfaSyncProgress progress = new TfaSyncProgress();
			Map<Integer, Double> observation = TfaProgressOverlayTest.emptySizes();
			observation.put(8, 300.6);
			progress.observe("local", Map.of("Ocellus", observation));
			assertEquals(0, progress.snapshot("local").checkedCount);
			SyncChecklistTracker.Ticket ticket = tracker.capture("account|" + base, SyncChecklistTracker.sourcesFor(SyncChecklist.Source.TFA, payload));
			assertNotNull(ticket);
			assertEquals(0, tracker.entries(ticket.scope).stream().filter(e -> e.source == SyncChecklist.Source.TFA).findFirst().get().lastSyncedAt);
			CountDownLatch done = new CountDownLatch(1);
			AtomicReference<SyncClient.SyncResponseDto> ack = new AtomicReference<>();
			client.syncAt(base, "disposable-account", "Disposable Test", payload, "disposable-install-secret", new Callback() {
				public void onFailure(Call call, java.io.IOException error) { done.countDown(); }
				public void onResponse(Call call, Response response) {
					try { ack.set(client.parseSyncResponse(response)); }
					finally { response.close(); done.countDown(); }
				}
			});
			assertTrue(done.await(5, TimeUnit.SECONDS));
			assertNotNull(ack.get());
			assertEquals(Boolean.TRUE, ack.get().ok);
			SyncClient.PlayerLookupResult lookup = client.lookupPlayerById(ack.get().playerId, base);
			assertEquals(SyncClient.LookupKind.FOUND, lookup.kind);
			Map<SyncChecklist.Source, Integer> confirmed = tracker.confirm(ticket, lookup.player.pbs, 123456L);
			progress.confirm("local", lookup.player.pbs);
			assertEquals(storeRecords ? 1 : 0, progress.snapshot("local").checkedCount);
			assertEquals(storeRecords ? Map.of(SyncChecklist.Source.TFA, 1) : Map.of(), confirmed);
			assertEquals(storeRecords, SyncChecklistFeedback.success(confirmed, true) != null);
			SyncChecklist.Entry state = tracker.entries(ticket.scope).stream().filter(e -> e.source == SyncChecklist.Source.TFA).findFirst().get();
			assertEquals(storeRecords ? 123456L : 0, state.lastSyncedAt);
			if (storeRecords) assertNull(state.message); else assertNotNull(state.message);
		}
		finally
		{
			server.stop(0);
			http.dispatcher().executorService().shutdownNow();
			http.connectionPool().evictAll();
			if (previous == null) System.clearProperty("pbtracker.localTest"); else System.setProperty("pbtracker.localTest", previous);
		}
	}

	@Test public void walkthroughCannotDisableUploadsInNormalProductionRun()
	{
		String local = System.getProperty("pbtracker.localTest");
		String mode = System.getProperty("pbtracker.checklistWalkthrough");
		try
		{
			System.clearProperty("pbtracker.localTest");
			System.setProperty("pbtracker.checklistWalkthrough", "true");
			assertFalse(PbTrackerPlugin.walkthroughMode());
			System.setProperty("pbtracker.localTest", "true");
			assertTrue(PbTrackerPlugin.walkthroughMode());
		}
		finally
		{
			if (local == null) System.clearProperty("pbtracker.localTest"); else System.setProperty("pbtracker.localTest", local);
			if (mode == null) System.clearProperty("pbtracker.checklistWalkthrough"); else System.setProperty("pbtracker.checklistWalkthrough", mode);
		}
	}
}
