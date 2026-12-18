package com.pbtracker;

import com.google.gson.Gson;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

public class GoldenClanBodyTest
{
	// Captured from 2bbd323 with plain Gson. Field order is part of the comparison.
	private static final String PREFIX = "{\"accountHash\":\"123456789\",\"displayName\":\"Maple\","
		+ "\"pbs\":{\"Vorkath\":61.2,\"Tempoross\":334.2},\"installSecret\":\"golden-install-secret-0123456789\"";
	private static final String SKIPPED = ",\"skipped\":[{\"boss\":\"Yama\",\"seconds\":5.0,\"reason\":\"phase_leak\"}]";

	@Test
	public void clanBytesMatchBase() throws Exception
	{
		String previous = System.setProperty("pbtracker.apiBaseUrl", "https://ours.invalid");
		try
		{
			check(List.of(), PREFIX + "}");
			check(List.of(new SyncClient.SkippedPb("Yama", 5d, "phase_leak")), PREFIX + SKIPPED + "}");
		}
		finally
		{
			if (previous == null) System.clearProperty("pbtracker.apiBaseUrl");
			else System.setProperty("pbtracker.apiBaseUrl", previous);
		}
	}

	private void check(List<SyncClient.SkippedPb> skipped, String expected) throws Exception
	{
		AtomicReference<Request> clan = new AtomicReference<>();
		CountDownLatch done = new CountDownLatch(2);
		OkHttpClient http = new OkHttpClient.Builder().addInterceptor(chain -> {
			Request request = chain.request();
			if (request.url().host().equals("clan.invalid"))
			{
				clan.set(request);
				done.countDown();
			}
			return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
				.message("OK").body(ResponseBody.create(MediaType.parse("application/json"), "{}")).build();
		}).build();
		try
		{
			SyncClient client = new SyncClient(http, new Gson(), new PbTrackerConfig()
			{
				public String clanServerUrl() { return "https://clan.invalid/api/webhook/pb"; }
			});
			Map<String, Double> pbs = new LinkedHashMap<>();
			pbs.put("Vorkath", 61.2);
			pbs.put("Tempoross", 334.2);
			client.sync("123456789", "Maple", pbs, skipped, "golden-install-secret-0123456789", new Callback()
			{
				public void onFailure(Call call, IOException error) { fail(error.toString()); }
				public void onResponse(Call call, Response response) { response.close(); done.countDown(); }
			});
			assertTrue(done.await(5, TimeUnit.SECONDS));
			Request request = clan.get();
			assertEquals("POST", request.method());
			assertEquals("https://clan.invalid/api/webhook/pb/api/sync", request.url().toString());
			assertEquals("application/json; charset=utf-8", request.body().contentType().toString());
			Buffer bytes = new Buffer();
			request.body().writeTo(bytes);
			assertArrayEquals(expected.getBytes(StandardCharsets.UTF_8), bytes.readByteArray());
		}
		finally
		{
			http.dispatcher().executorService().shutdown();
		}
	}
}
