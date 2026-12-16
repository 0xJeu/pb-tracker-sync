package com.pbtracker;

import com.google.gson.Gson;
import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.Test;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

/**
 * Pure unit tests for SyncClient.parseSyncResponse - only the Gson field is
 * exercised, so httpClient/config can be left null in the constructor.
 */
public class SyncClientTest
{
	@Test
	public void localHarnessCannotUseSavedProductionEndpoint()
	{
		String previous = System.getProperty("pbtracker.localTest");
		try
		{
			System.setProperty("pbtracker.localTest", "true");
			org.junit.Assert.assertEquals("http://localhost:3001", newClient().apiBaseUrl());
			org.junit.Assert.assertEquals("pbtrackerLocalTest", PbTrackerPlugin.syncStateGroup());
			System.clearProperty("pbtracker.localTest");
			org.junit.Assert.assertNotEquals("pbtrackerLocalTest", PbTrackerPlugin.syncStateGroup());
		}
		finally
		{
			if (previous == null) System.clearProperty("pbtracker.localTest");
			else System.setProperty("pbtracker.localTest", previous);
		}
	}

	private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");

	@Test public void capturedBackendPreservesSkippedDiagnosticsIncludingSkippedOnly() throws Exception
	{
		for (boolean skippedOnly : new boolean[]{false, true})
		{
			java.util.concurrent.atomic.AtomicReference<Request> sent = new java.util.concurrent.atomic.AtomicReference<>();
			java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
			okhttp3.OkHttpClient http = new okhttp3.OkHttpClient.Builder().addInterceptor(chain -> {
				sent.set(chain.request());
				return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
					.code(200).message("OK").body(ResponseBody.create(JSON, "{}" )).build();
			}).build();
			try
			{
				SyncClient client = new SyncClient(http, new Gson(), new PbTrackerConfig() {
					public String apiBaseUrl() { return "http://unused.invalid"; }
				});
				client.syncAt("http://captured.invalid", "test-account", "Test", skippedOnly ? java.util.Map.of() : java.util.Map.of("Vorkath", 60d),
					java.util.List.of(new SyncClient.SkippedPb("Yama", 5d, "phase_leak")), "test-secret", new okhttp3.Callback() {
						public void onFailure(okhttp3.Call call, java.io.IOException error) { done.countDown(); }
						public void onResponse(okhttp3.Call call, Response response) { response.close(); done.countDown(); }
					});
				org.junit.Assert.assertTrue(done.await(5, java.util.concurrent.TimeUnit.SECONDS));
				assertNotNull(sent.get());
				org.junit.Assert.assertEquals("http://captured.invalid/api/sync", sent.get().url().toString());
				okio.Buffer body = new okio.Buffer();
				sent.get().body().writeTo(body);
				com.google.gson.JsonObject payload = new Gson().fromJson(body.readUtf8(), com.google.gson.JsonObject.class);
				org.junit.Assert.assertEquals(skippedOnly ? 0 : 1, payload.getAsJsonObject("pbs").size());
				org.junit.Assert.assertEquals("phase_leak", payload.getAsJsonArray("skipped").get(0).getAsJsonObject().get("reason").getAsString());
			}
			finally { http.dispatcher().executorService().shutdownNow(); http.connectionPool().evictAll(); }
		}
	}

	private static SyncClient newClient()
	{
		return new SyncClient(null, new Gson(), null);
	}

	private static Response responseWithBody(String body)
	{
		Request request = new Request.Builder().url("https://api.example/api/sync").build();
		return new Response.Builder()
			.request(request)
			.protocol(Protocol.HTTP_1_1)
			.code(200)
			.message("OK")
			.body(body == null ? null : ResponseBody.create(JSON, body))
			.build();
	}

	@Test
	public void parsesUpdatedCountFromAWellFormedResponse()
	{
		SyncClient.SyncResponseDto dto = newClient().parseSyncResponse(
			responseWithBody("{\"ok\":true,\"playerId\":123,\"received\":5,\"updated\":2,\"metadataChanged\":true,\"deduplicated\":false}"));

		assertNotNull(dto.updated);
		org.junit.Assert.assertEquals(2, dto.updated.intValue());
		org.junit.Assert.assertEquals(Boolean.TRUE, dto.metadataChanged);
		org.junit.Assert.assertEquals(Boolean.FALSE, dto.deduplicated);
	}

	@Test
	public void malformedNonJsonBodyFailsSafeInsteadOfThrowing()
	{
		SyncClient.SyncResponseDto dto = newClient().parseSyncResponse(
			responseWithBody("<html>not json</html>"));

		assertNotNull(dto);
		assertNull(dto.updated);
	}

	@Test
	public void missingBodyFailsSafe()
	{
		SyncClient.SyncResponseDto dto = newClient().parseSyncResponse(responseWithBody(null));

		assertNotNull(dto);
		assertNull(dto.updated);
	}
}
